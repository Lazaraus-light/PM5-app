# Hardware test checklist: Proxmark5 + BWM

Related documentation: [Testing](testing.md) · [Usage](usage.md)

Run this with a real Proxmark5 and its Battery Wireless Module after installing a new APK or
bumping the proxmark3 client. Record the result in the PR or the release notes.

**Setup:** PM5 firmware from the same Iceman commit as the app (`third_party/proxmark3`). BWM
charged. Phone with Bluetooth on. A known MIFARE Classic 1K card and an EM410x / HID fob if
available.

Tip: plug the phone into a computer and keep `adb logcat -s BwmBleLink Pm5Service ClientBridge`
running to see link events.

## 1. First start: pairing guide (BLE)

Start with the PM5's pairing **off** (`pm5 bwm ble pairing --off`), and the PM5 removed from
the phone's Bluetooth settings.

| # | Step | Expected | ✓ |
|---|---|---|---|
| 1.1 | Fresh install, open the app | The pairing guide opens at "Step 1 of 6" | |
| 1.2 | **Start** | Permission prompts appear (Nearby devices; notifications on Android 13+). With Bluetooth off, the guide offers to turn it on | |
| 1.3 | Device list | The PM5 appears with its BLE name and RSSI within ~5 s | |
| 1.4 | Tap it | "Connecting" step; then "Protect your Proxmark5" with a random 6-digit passkey | |
| 1.5 | **Turn on pairing** | The PM5 restarts Bluetooth, the link drops and comes back, and Android asks for the pairing code | |
| 1.6 | Enter the passkey shown | "All set", saying pairing is required; **Open terminal** shows the `pm3 -->` prompt | |
| 1.7 | `pm5 bwm ble status` | Pairing required with your passkey; this phone listed under bonded devices | |
| 1.8 | Rename it (`pm5 bwm name --set PM5Test`, BWM reboots), ⋮ → Pair / re-pair, scan | It is still listed as `PM5Test` (found by service UUID). Rename it back afterwards | |
| 1.9 | Status after a normal connect | "connecting" → "ready (MTU n)", green strip | |
| 1.10 | `hw version` | Client and firmware lines show the same Iceman revision; no capabilities-version error | |
| 1.11 | `hw status` | BWM battery telemetry (SoC %, voltage, charge state) is shown | |

Note the MTU from step 1.9: ______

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

## 3a. Power when idle

Leave the phone unplugged. Watch the levels with `adb logcat -s Pm5Service:I BwmBleLink:I`
(lines `power ACTIVE/IDLE/DORMANT` and `connection priority …`).

| # | Step | Expected | ✓ |
|---|---|---|---|
| 3a.1 | Connect, then leave the prompt untouched for 20 s | Log shows `power IDLE`; the screen turns off at the phone's normal timeout | |
| 3a.2 | Wait 3 more minutes | Log shows `power DORMANT` and `connection priority LOW` | |
| 3a.3 | Type `hw ping` | Answers at once (at most a short delay); log shows `power ACTIVE` | |
| 3a.4 | Run `hf mf hardnested` on saved nonces (offline is fine) and lock the screen | Keeps running to the end; log stays at `ACTIVE` until it finishes | |
| 3a.5 | ⋮ → **Keep screen on…** → **Always**; idle 1 min | Screen stays on | |
| 3a.6 | Idle connected for 30 min with the screen off; then `adb shell dumpsys batterystats io.github.lazaraus.pm5app` | No partial wake lock held for most of the 30 min; the phone is not warm | |
| 3a.7 | 30 min of `hf search` in a loop | Note how warm the phone gets, for comparison with 1.0.0 | |

## 4. Link robustness

| # | Step | Expected | ✓ |
|---|---|---|---|
| 4.1 | Walk out of range until the link drops, come back | Status shows "link lost … retrying", then "ready"; `hw ping` works again in the same client session | |
| 4.2 | Power-cycle the PM5 while connected | Reconnects within ~20 s; `hw ping` OK | |
| 4.3 | Notification → **Disconnect** | Link and client stop, notification goes away | |
| 4.4 | Reopen the app → **Reconnect to …** | Connects without scanning | |
| 4.5 | Turn phone Bluetooth off while connected | Status shows not connected; no crash | |

## 5. Re-pairing and pairing problems

| # | Step | Expected | ✓ |
|---|---|---|---|
| 5.1 | While connected, run `pm5 bwm ble forget --all`, then disconnect and **Reconnect** | After at most a few attempts the app stops retrying and shows "Bluetooth pairing problem" with **Re-pair** | |
| 5.2 | **Re-pair** | Guide opens at "Remove the old pairing"; **Open Bluetooth settings** → Forget → back to the app continues by itself | |
| 5.3 | Enter the passkey when asked | "All set"; client prompt works | |
| 5.4 | ⋮ → Pair / re-pair → pick the PM5 → Skip → connect → enter a **wrong** passkey | "Pairing failed or was cancelled" with **Try again**; app keeps working | |
| 5.5 | Cancel the Android pairing prompt | Same "Pairing failed or was cancelled" message, no endless retry loop | |
| 5.6 | Finish the guide on a secured PM5 → **Change passkey** → new passkey | PM5 restarts Bluetooth, phone reconnects **without** a prompt; `pm5 bwm ble status` shows the new passkey | |
| 5.7 | ⋮ → Pairing help → **Show the PM5's Bluetooth settings** while connected | Terminal opens and runs `pm5 bwm ble status` | |
| 5.8 | Switch the PM5 off, tap **Reconnect** | Status keeps retrying "connect failed", **no** pairing-problem dialog (off ≠ stale pairing) | |

## 6. Wi-Fi link

| # | Step | Expected | ✓ |
|---|---|---|---|
| 6.1 | Join the BWM's access point (or `pm5 bwm wifi on` to your LAN) | | |
| 6.2 | ⋮ → Connect over Wi-Fi → `192.168.4.1:18888` (or the LAN IP) | Prompt shows a tcp: connection; `hw version` OK | |
| 6.3 | `hw ping --len 2000` | OK, noticeably faster than BLE | |

## 7. Updating keeps the pairing

Needs two signed releases, e.g. the current one and the next.

| # | Step | Expected | ✓ |
|---|---|---|---|
| 7.1 | With version N installed, paired (pairing on) and a dump saved, install version N+1 over it | Android offers **Update**, not a conflict; no uninstall needed | |
| 7.2 | Open the app | No pairing guide; the start screen offers **Reconnect to …** | |
| 7.3 | **Reconnect** | Connects with **no** passkey prompt; `hw version` shows the new client | |
| 7.4 | ⋮ → Files | The dump from 7.1 is still there | |
| 7.5 | Uninstall, reinstall, run the guide and pick the PM5 | Listed as "paired"; connects without the passkey | |

## 8. Check for updates

| # | Step | Expected | ✓ |
|---|---|---|---|
| 8.1 | On mobile data or home Wi-Fi: ⋮ → **Check for updates** with the latest release installed | "PM5 is up to date" with your version | |
| 8.2 | Same, with an older release installed | "Update available" with version, date and notes; **Download** opens the APK in the browser, and it installs over the old version without re-pairing | |
| 8.3 | Airplane mode, then check | "Couldn't check for updates" (no connection) after at most ~10 s; **Open releases page** opens the browser | |
| 8.4 | About → **Check for updates** | Same as 8.1 | |
| 8.5 | Use the app for a while without tapping the check | No connections to GitHub (e.g. the phone's per-app data usage stays at 0) | |

## Result

| Phone / Android version | PM5 firmware (`hw version`) | App version | Date | Result |
|---|---|---|---|---|
| | | | | |
