# Hardware test checklist: Proxmark5 + BWM

Related documentation: [Testing](testing.md) · [Usage](usage.md)

Run this with a real Proxmark5 and its Battery Wireless Module after installing a new APK or
bumping the proxmark3 client. Record the result in the PR or the release notes.

**Setup:** PM5 firmware from the same Iceman commit as the app (`third_party/proxmark3`). BWM
charged. Phone with Bluetooth on. A known MIFARE Classic 1K card and an EM410x / HID fob if
available.

Tip: plug the phone into a computer and keep `adb logcat -s BwmBleLink Pm5Service ClientBridge`
running to see link events.

## 1. Discovery and connection (BLE)

| # | Step | Expected | ✓ |
|---|---|---|---|
| 1.1 | Fresh install, tap **Connect (Bluetooth)** | Permission prompts appear (Bluetooth; notifications on Android 13+) | |
| 1.2 | Scan | The PM5 appears with its BLE name and RSSI within ~5 s | |
| 1.3 | Rename it (`pm5 bwm name --set PM5Test`, BWM reboots), scan again | It is still listed as `PM5Test` (found by service UUID) | |
| 1.4 | Pick it | Status goes "connecting" → "ready (MTU n)", green strip, the client prints the `pm3 -->` prompt | |
| 1.5 | `hw version` | Client and firmware lines show the same Iceman revision; no capabilities-version error | |
| 1.6 | `hw status` | BWM battery telemetry (SoC %, voltage, charge state) is shown | |

Note the MTU from step 1.4: ______

## 2. BWM commands over BLE

| # | Step | Expected | ✓ |
|---|---|---|---|
| 2.1 | `pm5 bwm ble status` | BLE on, pairing setting, bonded devices, TX power | |
| 2.2 | `pm5 bwm name` | Prints the current name | |
| 2.3 | `pm5 bwm powersave` | Prints on/off | |
| 2.4 | `pm5 bwm idle` | Prints the idle power-off setting | |
| 2.5 | `pm5 bwm wifi status` | Prints Wi-Fi state | |

## 3. Throughput and long operations

| # | Step | Expected | ✓ |
|---|---|---|---|
| 3.1 | `hw ping --len 2000` | "Ping response received", no CRC warnings | |
| 3.2 | `hf search` / `lf search` with a card | Card identified | |
| 3.3 | `hf mf autopwn` on a 1K card | Keys recovered, dump saved; it appears in ⋮ → Files | |
| 3.4 | Share that dump from Files | Share sheet opens with the file | |
| 3.5 | Start `hf mf hardnested …` (or `autopwn` on a hardened card), switch to another app for 5 min, come back | Still running / finished; the notification stayed visible | |
| 3.6 | **ABORT ⏎** during `lf hid reader -@` (continuous) | The loop stops, prompt returns, client still running | |

## 4. Link robustness

| # | Step | Expected | ✓ |
|---|---|---|---|
| 4.1 | Walk out of range until the link drops, come back | Status shows "link lost … retrying", then "ready"; `hw ping` works again in the same client session | |
| 4.2 | Power-cycle the PM5 while connected | Reconnects within ~20 s; `hw ping` OK | |
| 4.3 | Notification → **Disconnect** | Link and client stop, notification goes away | |
| 4.4 | Reopen the app → **Reconnect to …** | Connects without scanning | |
| 4.5 | Turn phone Bluetooth off while connected | Status shows not connected; no crash | |

## 5. Pairing (passkey)

| # | Step | Expected | ✓ |
|---|---|---|---|
| 5.1 | Enable pairing with a passkey of your choice: `pm5 bwm ble pairing --on -k <6 digits>`, then disconnect | | |
| 5.2 | Remove the PM5 from Android Bluetooth settings, connect from the app | Android shows the passkey prompt; after entry the link reaches "ready" | |
| 5.3 | Wrong passkey | Status reports pairing failed; app keeps working | |

## 6. Wi-Fi link

| # | Step | Expected | ✓ |
|---|---|---|---|
| 6.1 | Join the BWM's access point (or `pm5 bwm wifi on` to your LAN) | | |
| 6.2 | ⋮ → Connect over Wi-Fi → `192.168.4.1:18888` (or the LAN IP) | Prompt shows a tcp: connection; `hw version` OK | |
| 6.3 | `hw ping --len 2000` | OK, noticeably faster than BLE | |

## Result

| Phone / Android version | PM5 firmware (`hw version`) | App version | Date | Result |
|---|---|---|---|---|
| | | | | |
