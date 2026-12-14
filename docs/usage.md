# Using the PM5 app

Related documentation: [README](../README.md) · [Hardware checklist](hardware-test-checklist.md)

## Before you start

- A **Proxmark5 with the BWM** (battery/wireless module) fitted and switched on.
- BLE enabled on the BWM. It is on by default. If it was turned off, enable it from a
  computer over USB with `pm5 bwm ble on`.
- PM5 firmware built from the **same Iceman version** as the client in the app. Check it
  under ⋮ → About and with `hw version` after connecting. If they differ, the client may
  refuse to talk ("Capabilities structure version … is not the one expected"): flash a
  matching firmware from a computer.

## First start: the pairing guide

The first time you open the app, a step-by-step guide pairs it with your Proxmark5:

1. **Welcome.** A checklist: the BWM is charged, the PM5 is on and nearby, and nothing else
   is connected to it.
2. **Bluetooth access.** Allow "Nearby devices" (called "Location" before Android 12) and
   notifications. If Bluetooth is off, the guide asks to turn it on.
3. **Choose your Proxmark5.** The guide lists nearby devices. A BWM renamed with
   `pm5 bwm name --set …` still shows up, because devices are found by the BWM's service UUID.
4. **Connect.** If the PM5 already requires pairing, Android asks for its passkey. The factory
   passkey is `123456` unless it was changed.
5. **Protect your Proxmark5.** The BWM ships with **Bluetooth pairing off**: anyone in radio
   range can connect and run commands. The guide suggests a random 6-digit passkey (you can
   type your own) and sends `pm5 bwm ble pairing --on -k <passkey>`. The PM5 restarts its
   Bluetooth, the app reconnects, and Android asks for the passkey: enter it. Write the
   passkey down. The app does not store it. You can skip this step, but it is not recommended.
6. **Done.** The terminal opens with the client's `pm3 -->` prompt.

You can **Skip for now** on the first screen and run the guide later from the menu.

### Pair again, or pair another Proxmark5

Open ⋮ → **Pair / re-pair Proxmark5** (the padlock icon in the toolbar), or tap **Pair a
Proxmark5** on the start screen. The same guide runs. If you pick a device this phone is
already paired with, the guide first asks you to remove that old pairing in Android's
Bluetooth settings (**Forget** / **Unpair**). Skip that step if the PM5 still accepts this
phone. When the PM5 is already secured, the last step also offers **Change passkey**.

### When the pairing stops working

If the PM5 has forgotten this phone, the phone's saved pairing no longer works. That happens
after `pm5 bwm ble forget`, or after a BWM firmware update or reset. The app notices
(the connection is refused, or drops repeatedly right after connecting), stops retrying,
and shows **Bluetooth pairing problem → Re-pair**. Re-pairing walks you through:

1. removing the old pairing on the phone (Bluetooth settings → Proxmark5 → Forget),
2. connecting again,
3. entering the passkey when Android asks.

If it still fails, the PM5 may still hold a stale entry for this phone. Connect another way
(over USB to a computer running the proxmark3 client, or over Wi-Fi), list the paired devices
with `pm5 bwm ble status`, and remove this phone with `pm5 bwm ble forget -i <index>` (or
`pm5 bwm ble forget --all`). Then re-pair.

⋮ → **Pairing help** covers this and the other common problems: the device isn't found, no
passkey prompt appears, a forgotten passkey, too many paired devices, and a link that keeps
dropping. It also has shortcuts to start re-pairing, open Bluetooth settings, and show the
PM5's Bluetooth settings (`pm5 bwm ble status`).

## Updating the app

Install the new `PM5-<version>.apk` from the [releases](https://github.com/Lazaraus-light/PM5-app/releases)
over the installed app. You don't need to uninstall first, and you don't have to pair again:

- Android keeps the Bluetooth pairing with the PM5 itself, outside the app.
- An update keeps the app's settings (the remembered PM5, Wi-Fi address, text size) and your
  files (dumps, traces, keys).
- After updating, open the app and tap **Reconnect to …** as usual.

Every release since 1.0.0 is signed with the same key, which is what lets Android update in
place. **v0.1.0** was a test build signed with a temporary key: uninstall it once before
installing 1.0.0. Share any dumps you want to keep first. Your Bluetooth pairing survives the
uninstall: in the pairing guide your PM5 shows as "paired" and connects without the passkey.

## Connect over Bluetooth

After pairing, **Reconnect to …** on the start screen goes straight to the last device. To
pick another device that is already paired, use **Connect (Bluetooth)…**. If the link drops,
the app reconnects by itself and the client resumes in the same session.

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

The app stays connected in the background while a client is running, so long attacks
(`hf mf hardnested`, `autopwn`) are not cut off. A notification shows the link state and has a
**Disconnect** button.

### Battery and heat

The app runs at full power only while something is happening: data moving over the link,
output in the terminal, or the client computing (for example `hf mf hardnested`). Then it uses
the fastest Bluetooth connection, keeps the phone awake, and keeps the screen on.

| After the last activity | What the app does |
|---|---|
| Less than 15 s | Fast Bluetooth connection, phone kept awake, screen kept on |
| 15 s to 3 min | Normal Bluetooth connection; the phone may sleep and the screen turns off as usual |
| More than 3 min | Low-power Bluetooth connection |

The connection stays up at every level, and the next command brings it back to full speed at
once. The first reply after a long pause may take a fraction of a second longer.

To change when the screen stays on, use ⋮ → **Keep screen on…**:

- **While a command is running** (default): on while busy, normal timeout otherwise.
- **Always while the client runs**: the behaviour of version 1.0.0 and earlier.
- **Never**: always the normal screen timeout.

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
| "Bluetooth pairing problem" / worked before, no longer connects | Tap **Re-pair**, or ⋮ → **Pair / re-pair Proxmark5**. See [When the pairing stops working](#when-the-pairing-stops-working). |
| No passkey prompt | Pull down the notification shade; Android sometimes shows the request there. |
| Forgot the passkey | Factory passkey is `123456`. From any device that is still paired (or over USB/Wi-Fi), set a new one: `pm5 bwm ble pairing -k <6 digits>`. |
| "PM3 did not answer the startup ping" | The link is up but the PM5 is not answering: power-cycle the PM5, then **Restart client**. |
| Capabilities / version mismatch | Flash PM5 firmware matching `hw version`'s client line. |
| Slow large transfers | Use the Wi-Fi link. |
