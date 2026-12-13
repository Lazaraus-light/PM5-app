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
| BLE link | `ble/BwmBleLink.kt` | Connect (LE transport), MTU 517 request, notifications via CCCD, high connection priority, bonding on auth errors, auto-reconnect with backoff, one GATT write in flight at a time. |
| Scanner | `ble/BwmScanner.kt` | Unfiltered low-latency scan, matched on service UUID or "Proxmark…" name, plus bonded devices. |
| Bridge | `bridge/ClientBridge.kt` | `LocalServerSocket` on a random abstract name, which is what the client's `socket:` port type expects. Rejects peers with another uid. |
| Client runtime | `client/ClientRuntime.kt` | Extracts dictionaries/resources/Lua to `$HOME/.proxmark3/` (re-done after each app update) and builds the client's argv/env. |
| Service | `Pm5Service.kt` | Foreground service (`connectedDevice`) that owns the link, bridge and terminal session; partial wake lock while connected. |
| UI | `MainActivity.kt` | Terminal, extra keys, scan dialog, Wi-Fi dialog, quick commands, file share/import. |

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
