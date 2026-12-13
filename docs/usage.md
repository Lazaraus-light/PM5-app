# Using PM5 App

Related documentation: [README](../README.md) · [Hardware checklist](hardware-test-checklist.md)

## Before you start

- A **Proxmark5 with the BWM** (battery/wireless module) fitted and switched on.
- BLE enabled on the BWM. It is on by default. If it was turned off, enable it from a
  computer over USB with `pm5 bwm ble on`.
- PM5 firmware built from the **same Iceman version** as the client in the app. Check it
  under ⋮ → About and with `hw version` after connecting. If they differ, the client may
  refuse to talk ("Capabilities structure version … is not the one expected"): flash a
  matching firmware from a computer.

## Secure the BWM first

The BWM ships with **BLE pairing off**: anyone in radio range can connect and run commands
on your Proxmark. Once connected (over USB or from this app), turn it on with a passkey only
you know:

```text
pm5 bwm ble pairing --on -k <6-digit passkey>
```

Android asks for the passkey the next time you connect.

## Connect over Bluetooth

1. Tap **Connect (Bluetooth)** and allow the Bluetooth (and notification) permissions.
2. Pick your Proxmark5 from the list. Devices are found by the BWM's service UUID, so a BWM
   renamed with `pm5 bwm name --set …` still shows up.
3. If the BWM requires pairing (`pm5 bwm ble pairing`), Android asks for the passkey. Enter it.
4. The status strip turns green, and the client starts and prints the `pm3 -->` prompt.

Next time, **Reconnect to …** on the start screen goes straight to the last device. If the
link drops, the app reconnects by itself and the client resumes over the same session.

## Connect over Wi-Fi

The BWM can also run a TCP server.

- Join the BWM's own access point, then use `192.168.4.1:18888` (the default), or
- put the BWM on your network (`pm5 bwm wifi on`), read its IP with `pm5 bwm wifi status`, and
  use `<ip>:18888`.

⋮ → **Connect over Wi-Fi…**, enter `host:port`. Wi-Fi is faster than BLE for big transfers
such as `hf mf esave`/`eload` and trace downloads.

## Offline client

**Offline client** starts the client without a device: file conversion, `data` commands on
loaded traces, `hf mf hardnested` on saved nonce files, Lua scripts, and so on.

## Working in the terminal

| Action | How |
|---|---|
| Type commands | Tap the terminal to open the keyboard |
| Abort a running command | **ABORT ⏎** key, or Ctrl-C (both send Enter, which is how Iceman stops long loops) |
| History / completion | ↑ ↓ keys, **TAB** |
| Common commands | **CMDS** key, or ⋮ → Quick commands |
| Text size | Pinch, or ⋮ → Larger/Smaller text |
| Copy text | Long-press and select |

The app keeps the screen on and stays connected in the background while a client is running,
so long attacks (`hf mf hardnested`, `autopwn`) are not cut off. A notification shows the link
state and has a **Disconnect** button.

## Files

Dumps, traces, key files and logs are written to the client's home folder inside the app.

- ⋮ → **Files** lists them, newest first. Tap one to **Share** (email, Drive, …) or **Delete**.
- ⋮ → **Import files…** copies files (dictionaries, dumps to restore, nonce files) into the home
  folder so client commands can load them by name.

## Useful PM5 / BWM commands

| Command | What it does |
|---|---|
| `hw version` | Client and firmware versions (they should match) |
| `hw status` | Device status, including BWM battery telemetry |
| `pm5 bwm ble status` | BLE on/off, pairing, bonded devices, TX power |
| `pm5 bwm name` | Show or set the advertised BLE name |
| `pm5 bwm idle` | Power-off after idle on battery |
| `pm5 bwm powersave` | BWM power-save (slower advertising, lower power) |
| `pm5 bwm wifi status` | Wi-Fi state and IP |

## Troubleshooting

| Symptom | Fix |
|---|---|
| Proxmark5 not in the scan list | Check the BWM is on and BLE is enabled; move closer; close other apps/PCs connected to it (one central at a time). |
| Stuck on "pairing" | Remove the PM5 from Android's Bluetooth settings and from the BWM (`pm5 bwm ble forget`), then reconnect. |
| "PM3 did not answer the startup ping" | The link is up but the PM5 is not answering: power-cycle the PM5, then **Restart client**. |
| Capabilities / version mismatch | Flash PM5 firmware matching `hw version`'s client line. |
| Slow large transfers | Use the Wi-Fi link. |
