<img src="docs/icon.svg" alt="" width="64" height="64" align="left">

<p align="right">
  <a href="https://github.com/Lazaraus-light/PM5-app/actions/workflows/ci.yml"><img src="https://github.com/Lazaraus-light/PM5-app/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
</p>

# PM5

An Android app that runs the full RfidResearchGroup (Iceman) proxmark3 client on your phone
and connects it to a **Proxmark5 with the Battery Wireless Module (BWM)** over Bluetooth LE,
or over the BWM's Wi-Fi.

<br clear="left">

[Usage](docs/usage.md) · [Architecture](docs/architecture.md) · [Building](docs/building.md) · [Testing](docs/testing.md) · [Hardware checklist](docs/hardware-test-checklist.md) · [Security](SECURITY.md) · [Contributing](CONTRIBUTING.md) · [License](#license)

## Why this exists

Other mobile options either re-implement a handful of commands natively, or need Termux plus a
browser bridge. This app ships the **real Iceman client**, cross-compiled for Android, and
bridges it to the BWM's BLE link inside one APK. Every client command works the same way it
does on a laptop: `hf mf autopwn`, `hf mf hardnested`, Lua scripts, dictionaries, `pm5 bwm …`.

## Features

| Feature | Who can use it | Status |
|---|---|---|
| Full Iceman `proxmark3` client in an interactive terminal (colours, history, tab completion) | Everyone | Working, tested on emulator |
| Bluetooth LE link to the Proxmark5 BWM (GATT `AE86`/`AE88`, MTU negotiation, auto-reconnect, passkey pairing) | Proxmark5 + BWM owners | Built, needs a real-device check ([checklist](docs/hardware-test-checklist.md)) |
| Step-by-step pairing guide on first start: finds the PM5, connects, turns on passkey pairing; **Pair / re-pair** in the menu, stale-pairing detection, and a **Pairing help** screen | Proxmark5 + BWM owners | Built and tested against a simulator; needs a real-device check |
| Wi-Fi link to the BWM TCP server (`tcp:192.168.4.1:18888` or LAN IP) | Proxmark5 + BWM owners | Working against a simulator |
| Offline client (`data`, file analysis, `hf mf hardnested` on saved nonces, Lua) | Everyone | Working |
| Quick-command list, extra keys row (ESC/TAB/CTRL/arrows), pinch-to-zoom | Everyone | Working |
| Share dumps and traces, import key files | Everyone | Working |
| Keeps running in the background (foreground service + wake lock) for long attacks | Everyone | Working |

Not included: the Qt plot window (`data plot`), Python scripts (`script run *.py`), and
firmware flashing (the PM5 bootloader is USB-only).

## Install

1. Download `PM5-<version>.apk` from the [latest release](https://github.com/Lazaraus-light/PM5-app/releases/latest).
   The release notes list its SHA-256 and the signing certificate's fingerprint.
2. Open it on your phone and allow installing from that source.
3. Switch on the BWM and open **PM5**. A step-by-step guide pairs the phone with your
   Proxmark5 and protects it with a passkey. To run it again later, use ⋮ →
   **Pair / re-pair Proxmark5**. If something goes wrong, use ⋮ → **Pairing help**.

Android 8.0 or later. 64-bit ARM (almost every phone) and 32-bit ARM are supported.
Keep the PM5 firmware at the same Iceman version as the bundled client (`hw version`).
Details: [docs/usage.md](docs/usage.md).

## Layout

```text
app/                      Android app (Kotlin)
  src/main/…/             terminal screen, pairing guide, pairing help, background service
  src/main/…/ble/         BWM BLE link, scanner, GATT profile constants, pairing rules
  src/main/…/bridge/      unix-socket bridge between the client and the BLE link
  src/main/…/client/      runs the bundled client, extracts its data files
  src/main/cpp/           libtermux JNI (pty), rebuilt 16 KB-aligned
  src/sharedTest/         simulated Proxmark5 + BWM used by the tests
  src/test/               JVM unit tests + upstream protocol contract test
  src/androidTest/        on-device end-to-end tests (real client, simulated PM5)
third_party/proxmark3/    Iceman client sources (git submodule, pinned)
tools/pm3-contract/       C probe that prints the wire protocol facts from the headers
scripts/build-pm3-client.sh   cross-compiles the client with the NDK
scripts/stage-pm3-assets.sh   packs dictionaries / resources / Lua into the APK
scripts/check.sh          project checks (run by CI as "Checks")
docs/                     usage, architecture, building, testing, hardware checklist
.github/                  workflows (CI, APK), ruleset, templates, Dependabot, tool pins
```

## First-time setup

1. Clone with the submodule: `git clone --recurse-submodules https://github.com/Lazaraus-light/PM5-app.git`
2. Install the commit hooks: `pipx install pre-commit && pre-commit install`
3. Optional, for release signing only: `cp .env.example .env` and fill it in.
4. Install JDK 17 and the Android SDK, platform 36, NDK 28.2 and CMake. See [docs/building.md](docs/building.md).

## Day-to-day workflow

Issue → branch `<issue>-slug` → PR with `Closes #<issue>` → checks pass → squash auto-merge.
Details in [CONTRIBUTING.md](CONTRIBUTING.md).

## Secrets

| Name | Stored in | Used for |
|---|---|---|
| `AUTOMERGE_TOKEN` _(optional)_ | Repository secret | Lets auto-merges trigger workflows on `main` |
| `PM5_KEYSTORE_BASE64`, `PM5_KEYSTORE_PASSWORD`, `PM5_KEY_ALIAS`, `PM5_KEY_PASSWORD` | Repository secrets | Signing release APKs with the project key, so updates install over earlier versions. **Required for tagged releases** ([how to create them](docs/building.md#creating-the-release-key-once)). |
| `PM5_KEYSTORE`, `PM5_KEYSTORE_PASSWORD`, `PM5_KEY_ALIAS`, `PM5_KEY_PASSWORD` _(optional)_ | Local `.env` / shell only | Signing local release builds with the same key |

## Local development

```sh
scripts/check.sh                       # same checks as CI: unit + contract tests, lint, debug APK
./gradlew assembleDebug                # APK: app/build/outputs/apk/debug/PM5-debug.apk
./gradlew connectedDebugAndroidTest    # end-to-end tests on a connected phone or emulator
```

## License

The PM5 app is © 2026 Jøran Svartsund and released under the [MIT License](LICENSE).

The proxmark3 client, its dictionaries and its Lua scripts are **not** part of that: they are
code from the [RfidResearchGroup proxmark3](https://github.com/RfidResearchGroup/proxmark3)
project, © Proxmark3 contributors, under GPL-3.0. They are included unmodified through the
`third_party/proxmark3` submodule and run as a separate program. The APK also contains Termux
terminal code (Apache-2.0). [NOTICE.md](NOTICE.md) lists which files belong to whom.
