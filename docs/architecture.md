# Architecture

Related documentation: [README](../README.md) · [Building](building.md) · [Testing](testing.md)

## The idea

The Iceman client does all the RFID work on the host side. The Proxmark firmware only
executes binary commands. So "full functionality" means running **the real client**, not
re-implementing commands. The app cross-compiles the client for Android and gives it a
transport to the Proxmark5's Battery Wireless Module.

```text
 ┌──────────────────────────── Android app ────────────────────────────┐
 │                                                                      │
 │  TerminalView ◄──pty──► proxmark3 client process (libproxmark3.so)   │
 │  (Termux libs)            │  -p socket:pm5app.<random>               │
 │                           ▼                                          │
 │                    ClientBridge  (abstract unix socket, peer-uid      │
 │                           │       checked: only our own process)     │
 │                           ▼                                          │
 │                    BwmBleLink  (GATT client)                         │
 └───────────────────────────┼──────────────────────────────────────────┘
                             │ BLE: service 0xAE86, characteristic 0xAE88
                             │ write-without-response → PM5, notify ← PM5
                             ▼
                 Proxmark5 BWM (ESP32) ──FPC UART──► Proxmark5 MCU
```

Wi-Fi mode skips the bridge: the client connects straight to the BWM's TCP server
(`-p tcp:<host>:18888`). Offline mode starts the client with no port.

## Components

| Piece | File | Notes |
|---|---|---|
| BWM GATT profile | `ble/BwmProtocol.kt` | UUIDs, MTU → write size, scan matching. Checked against upstream by `UpstreamContractTest`. |
| BLE link | `ble/BwmBleLink.kt` | Connect (LE transport), MTU 517 request, notifications via CCCD, connection priority set by the service (`setPower`: high, balanced or low power), bonding on auth errors, auto-reconnect with backoff, one GATT write in flight at a time. Stops retrying and reports a `Problem` (`STALE_BOND`, `PAIRING_FAILED`) when only the user can fix the pairing. |
| Pairing rules | `ble/Pairing.kt` | Pure Kotlin: passkey checks and generation, the `pm5 bwm ble …` commands the app types, the stale-bond decision, and parsing the client's reply. Unit-tested, and checked against `cmdbwm.c` by `UpstreamContractTest`. |
| Scanner | `ble/BwmScanner.kt` | Unfiltered low-latency scan, matched on service UUID or "Proxmark…" name, plus bonded devices. |
| Bridge | `bridge/ClientBridge.kt` | `LocalServerSocket` on a random abstract name, which is what the client's `socket:` port type expects. Rejects peers with another uid. |
| Client runtime | `client/ClientRuntime.kt` | Extracts dictionaries/resources/Lua to `$HOME/.proxmark3/` (re-done after each app update) and builds the client's argv/env. |
| Service | `Pm5Service.kt` | Foreground service (`connectedDevice`) that owns the link, bridge and terminal session. Applies the power level (see below). |
| Power policy | `power/PowerPolicy.kt` | Pure Kotlin: activity → level (active, idle, dormant), the keep-screen-on rule, and CPU use from `/proc/<pid>/stat`. Unit-tested. |
| UI | `MainActivity.kt` | Terminal, extra keys, scan dialog, Wi-Fi dialog, quick commands, file share/import. Opens the pairing guide on first start and offers **Re-pair** when the link reports a pairing problem. |
| Pairing guide | `PairingActivity.kt` | Six steps: welcome → permissions → choose device (→ remove the stale bond) → connect → turn pairing on with a passkey → done. Watches `Pm5Service` status and the client's transcript to know when the PM5 accepted `pm5 bwm ble pairing` and when Android finished bonding. |
| Update check | `update/UpdateCheck.kt`, `update/GitHubFetch.kt` | Manual only (#10). `UpdateCheck` is pure Kotlin. It parses SemVer and the `releases/latest` JSON, skips drafts and pre-releases, accepts only links into this repository's releases, and maps HTTP status to a result. `GitHubFetch` is the app's only HTTP call: HTTPS, 10 s timeouts, generic User-Agent, no token, body capped at 1 MiB. Installing goes through the browser and Android's package installer, so the app doesn't need `REQUEST_INSTALL_PACKAGES`. |
| Pairing help | `PairingHelpActivity.kt` | Troubleshooting text, plus shortcuts: start re-pairing, open Bluetooth settings, run `pm5 bwm ble status`. |

### Detecting a stale pairing

When the PM5 forgets the phone (`pm5 bwm ble forget`, or a BWM firmware reset), the phone still
holds a bond whose keys the PM5 rejects. Android then keeps failing to encrypt the link, and
an endless reconnect loop would never fix it. `BwmBleLink` treats it as a stale bond when the
phone is bonded **and** either the link fails with an authentication status (HCI/GATT 5, 6,
15, 61 or 137), or it drops twice right after connecting, before the data pipe is ready. Only
connections that were actually established count, so a PM5 that is off or out of range never
looks like a stale bond. Android offers no public API to delete a bond, so the guide sends the
user to Bluetooth settings to **Forget** the device, and continues once the bond is gone.

### Power when idle

An open BLE link at the highest connection priority, a held wake lock and a screen that never
turns off make the phone warm even when nothing happens. `Pm5Service` records activity from
four sources: bytes from the PM5 (`onLinkData`), bytes to it (the bridge), terminal output
(which includes the echo of typing), and the client process using at least 10 % of a core,
sampled every 2 s from `/proc/<pid>/stat`. The last source catches local computations that send
nothing, such as `hf mf hardnested`. `PowerPolicy` turns the time since the last activity into
a level:

| Level | When | BLE priority | Wake lock | Screen (default setting) |
|---|---|---|---|---|
| `ACTIVE` | < 15 s | `HIGH` | held, renewed every 2 s with a 60 s timeout | kept on |
| `IDLE` | 15 s – 3 min | `BALANCED` | released | normal timeout |
| `DORMANT` | ≥ 3 min | `LOW_POWER` | released | normal timeout |

The first activity after a quiet period raises the level at once instead of waiting for the
next poll. While the phone sleeps the poll does not run, but incoming BLE data wakes the CPU
and counts as activity. Connecting always starts at `ACTIVE`.

## Why these choices

- **The binary ships as `libproxmark3.so`.** Since Android 10, apps can only `exec()` files
  that the package manager extracted to `nativeLibraryDir`. Naming it as a library, with
  `useLegacyPackaging = true`, gets it extracted and executable.
- **`socket:` instead of `tcp:` for the bridge.** An abstract unix socket needs no INTERNET
  permission and is not reachable over the network. Checking peer credentials keeps other
  apps from driving the Proxmark through it.
- **The client handles the protocol, the app just moves bytes.** The bridge never parses
  frames, so new firmware commands work without app changes. The only coupling is the
  client ↔ firmware version match, as on a PC.
- **A pty via Termux's JNI.** The client's line editor (linenoise), colours and progress output
  need a real terminal. `libtermux.so` is rebuilt in-tree because the prebuilt one is not
  16 KB page-aligned, which Android 15+ devices with 16 KB pages require.
- **Ctrl-C sends Enter.** The client has no SIGINT handler, so a real ^C would kill it. Iceman
  aborts long operations on Enter.

## The client build

`scripts/build-pm3-client.sh <abi>` runs the client's own CMake build with the NDK toolchain:

- `SKIPQT` (no plot window), `SKIPPYTHON`, `SKIPBT` (Linux BlueZ), `SKIPGD`, `SKIPREADLINE`.
  Line editing uses the bundled linenoise-ng, because GNU readline/ncurses don't configure
  on macOS hosts.
- bzip2/lz4 are fetched from AOSP and linked statically; libc++ is static. The binary needs
  only `libc`, `libm`, `libdl`, `libz` from the system.
- `version_pm3.c` is generated inside the submodule, so `hw version` shows the real Iceman revision.
- arm64 builds are 16 KB-aligned (NDK r28 default).

Gradle runs this through the `buildPm3Client` task (cached on the client sources) and adds the
output as a generated `jniLibs` source. `stagePm3Assets` does the same for the data files.
