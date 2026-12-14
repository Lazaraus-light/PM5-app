# Testing

Related documentation: [README](../README.md) · [Hardware checklist](hardware-test-checklist.md) · [Architecture](architecture.md)

Three layers, from fastest to closest to the real hardware:

| Layer | Runs on | Command | Covers |
|---|---|---|---|
| Unit + contract tests | JVM (CI and local) | `./gradlew testDebugUnitTest` | BWM GATT profile, MTU chunking, scan matching, the PM5 wire protocol, pairing rules, and the app's assumptions against the pinned upstream sources |
| End-to-end tests | Android device or emulator | `./gradlew connectedDebugAndroidTest` | The real bundled client, started like the app starts it, through the real `ClientBridge`, against a simulated Proxmark5 + BWM |
| Hardware checklist | Your phone + a real PM5 with BWM | manual, [checklist](hardware-test-checklist.md) | The Android GATT link itself, pairing, reconnects, real RFID operations |

## The simulated Proxmark5 + BWM

`app/src/sharedTest/…/sim/` holds a byte-level simulator shared by both test layers:

- `Pm5Wire`: the NG frame format (`PM3a`/`PM3b` magic, 15-bit length + NG flag, CRC_14443_A
  postamble or `a3`/`b3` placeholder) with an incremental decoder that copes with BLE
  fragmentation.
- `Pm5Capabilities`: the 18-byte `capabilities_t` (version 13) a PM5 with BWM reports:
  `via_fpc`, `is_pm5`, `compiled_with_bwm`, max payload 2048 (`PM3_FPC_MAX_DATA`), …
- `FakePm5Bwm`: answers the client's handshake (`CMD_PING`, `CMD_CAPABILITIES`) and the BWM
  commands `CMD_PM5_BWM_BLE_NAME`, `CMD_PM5_BWM_POWERSAVE` and `CMD_PM5_BWM_BLE` (status, on/off,
  pairing, passkey, forget), with CRC-protected replies like the BWM's FPC link. Unknown
  commands get `PM3_ENOTIMPL`.
- `BwmBleStatus`: the 90-byte `bwm_ble_status_t` reply (pairing flag, passkey, bonded devices).

## Unit and contract tests (`app/src/test`)

- `BwmProtocolTest`: UUIDs, payload size per MTU (23/185/247/517), lossless chunking up to a
  full 4074-byte frame, matching of default and renamed BWMs.
- `PairingTest`: passkey validation, weak-passkey rules, random passkey generation, the
  `pairing --on -k` command (nothing else can be injected), the stale-bond decision (a PM5 that
  is off is never mistaken for one), and parsing the client's reply.
- `UpdateCheckTest`:
  - SemVer parsing and ordering (1.10 > 1.9, rc < release); `app.version` must be plain X.Y.Z.
  - Parsing a GitHub-shaped release; drafts, pre-releases and odd tags are skipped.
  - Links are accepted only into this repository (a tampered or lookalike URL falls back to
    the release page), and long notes are cut.
  - Every result from a fake HTTP response: newer, same, a build newer than the release,
    offline, 403 or 429, 404, 500, oversized or broken bodies.
- `PowerPolicyTest`: the 15 s / 3 min level boundaries, waking on the first activity, reset on
  disconnect, the CPU threshold, the keep-screen-on rule for each setting, parsing
  `/proc/<pid>/stat` (including process names with spaces and parentheses) and the CPU percentage.
- `AppPrefsKeysTest`: the settings file and keys and the application ID never change. Changing
  them would make an update forget the paired Proxmark5.
- `Pm5SimulatorTest`: CRC_A against the ISO 14443-3 vectors, frame reassembly from 20/244/514-byte
  fragments, CRC error rejection, simulator replies.
- `UpstreamContractTest`: reads `third_party/proxmark3` and fails if any of these change:
  - the GATT UUIDs and default name (`ble_posix.h`, `ble_macos.m`, `pm5_ble_bridge.py`);
  - `socket:` abstract-socket support in the client;
  - the `pm5 → bwm` command tree and its `IfBwm` gate on `compiled_with_bwm`;
  - the `pm5 bwm ble pairing / forget / status` options, the factory passkey and the output
    lines the pairing guide relies on (`cmdbwm.c`);
  - and, by compiling `tools/pm3-contract/contract.c` with the host C compiler, the
    `capabilities_t` and `bwm_ble_status_t` layouts, frame sizes and magics, command IDs and
    CRC outputs, compared
    **byte for byte** with the Kotlin simulator. (Skipped if no C compiler is installed.)

## End-to-end tests (`app/src/androidTest`)

`Pm5BwmEndToEndTest` runs `hw ping; hw ping --len 1000; pm5 bwm name; pm5 bwm powersave` in the
bundled client and checks the handshake, both ping payloads, the BWM name/powersave replies,
zero CRC/framing errors and exit code 0.

| Test | Transport |
|---|---|
| `bleMtu23`, `bleMtu247`, `bleMtu517` | Through `ClientBridge`. Device replies are cut into BLE-notification-sized pieces for that MTU, as the BWM's GATT characteristic delivers them. |
| `wifiTcp` | `tcp:127.0.0.1:<port>`, the same path as the BWM's Wi-Fi server |
| `pm5WithoutBwmHidesBwmCommands` | A PM5 reporting no BWM must not receive BWM commands |
| `pairingWizardCommandsAgainstRealClient` | The exact commands the pairing guide types (`pm5 bwm ble status`, `pairing --on -k …`, `forget --all`) through the real client: the simulated BWM ends with pairing on, the new passkey and no bonds, its BLE stack "restarts" once, and the guide's output parser sees success |
| `pairingWizardSeesFirmwareWithoutBleCommands` | Older BWM firmware without the BLE commands: the guide's parser reports a failure it can show |

Run them on an arm64 emulator (native speed on Apple Silicon) or a phone:

```sh
sdkmanager "emulator" "system-images;android-35;google_apis;arm64-v8a"
avdmanager create avd -n pm5test -k "system-images;android-35;google_apis;arm64-v8a" -d pixel_6
emulator -avd pm5test -no-window -no-audio -partition-size 3072 &
./gradlew connectedDebugAndroidTest -Ppm3.abis=arm64-v8a
```

Last run: 7/7 passed on an Android 15 arm64 emulator; 49/49 unit and contract tests passed.

## What only real hardware can show

The emulator has no BLE peripheral, so `BwmBleLink`'s GATT calls (connect, MTU, CCCD,
bonding, write flow control, reconnect, connection-priority changes), power use and real RF operations are checked with the
[hardware checklist](hardware-test-checklist.md).
