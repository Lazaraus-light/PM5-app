# Copyright and third-party software

Related documentation: [README](README.md) · [LICENSE](LICENSE)

This repository and the APK it builds contain code by different authors. This file lists who
owns what and which license applies to each part.

## The PM5 App: © 2026 Jøran Svartsund, MIT License

The app itself is written by Jøran Svartsund and released under the [MIT License](LICENSE).
That covers only the files written for this project:

| Part | Files |
|---|---|
| Android app | `app/src/main/java/`, `app/src/main/res/`, `app/src/main/AndroidManifest.xml`, `app/src/main/cpp/CMakeLists.txt` |
| Tests and the PM5/BWM simulator | `app/src/test/`, `app/src/sharedTest/`, `app/src/androidTest/` |
| Build and release tooling | `scripts/`, `tools/`, `build.gradle.kts`, `settings.gradle.kts`, `app/build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `.github/` |
| Documentation and artwork | `README.md`, `docs/`, the app icon |

The simulator and protocol code (`app/src/sharedTest/…/sim/`, `app/src/main/…/ble/`) re-implement
the Proxmark3 wire format and the BWM Bluetooth profile from the public RRG headers, for
interoperability. They contain no RRG source code.

`tools/pm3-contract/contract.c` is the app author's code. When the tests compile it, it is
linked with two RRG files (`common/crc16.c`, `common/commonutil.c`). That test binary is
GPL-3.0, is built only on the developer's machine or in CI, and is never shipped.

## Code from the RfidResearchGroup (RRG) proxmark3 project: not the app author's work

The proxmark3 client and everything that comes from it are **not written by the app author**,
and the app author claims no copyright in them. They belong to their authors:

> Copyright (C) Proxmark3 contributors. See [AUTHORS.md](https://github.com/RfidResearchGroup/proxmark3/blob/master/AUTHORS.md)
> for details. Original Proxmark3 code Copyright (C) 2005-2007 Jonathan Westhues.
> Maintained by the RfidResearchGroup and Iceman. Licensed under the GNU General Public
> License, version 3 or (at your option) any later version.

| What | Where in this repository | Where in the APK |
|---|---|---|
| The complete proxmark3 source tree, unmodified | `third_party/proxmark3` (git submodule, commit `7c53d465498beaead1ce0bf901bb8d2ae577e29e`, 2026-12-13) | n/a |
| The proxmark3 client program, compiled from that source by `scripts/build-pm3-client.sh` | n/a (built output) | `lib/<abi>/libproxmark3.so` |
| Dictionaries, resources, Lua scripts and libraries, and command scripts, copied by `scripts/stage-pm3-assets.sh` | n/a (copied at build time) | `assets/pm3/` |
| `pm3_cmd.lua` and `mfc_default_keys.lua`, generated from RRG files by `scripts/stage-pm3-assets.sh` | n/a (generated at build time) | `assets/pm3/lualibs/` |
| Libraries bundled in the client (Lua, jansson, mbedTLS, cliparser, hardnested tables, whereami, …) and linenoise-ng (fetched by RRG's `get_linenoise.sh`) | inside `third_party/proxmark3` | inside `libproxmark3.so` |
| bzip2 and lz4, fetched from AOSP by the client build | n/a | statically linked into `libproxmark3.so` |

The bundled libraries keep their own licenses (MIT, BSD and similar), as listed in the RRG
source tree. This project is not affiliated with or endorsed by the RfidResearchGroup.

### Getting the source of the GPL-3.0 client

The proxmark3 client runs as a **separate program**: the app starts it as its own process and
talks to it through a pseudo-terminal and a local socket. It is not linked into the app's own
code, so the app's code can stay MIT.

The complete source of the client is the submodule `third_party/proxmark3`, an unmodified
upstream commit, together with the build scripts in `scripts/`. Anyone who receives the APK can
rebuild that exact binary with `scripts/build-pm3-client.sh`. If you distribute the APK, include
this notice and tell recipients where to get that source.

## Other third-party code

| Component | Copyright | Where | License |
|---|---|---|---|
| Termux terminal-emulator and terminal-view v0.118.3 | © Termux developers | Java/Kotlin classes in the APK; `app/src/main/cpp/termux.c` is vendored from it unchanged and rebuilt as `lib/<abi>/libtermux.so` | Apache-2.0 ([termux/termux-app](https://github.com/termux/termux-app)) |
| AndroidX, Material Components | © The Android Open Source Project / Google | Java/Kotlin classes in the APK | Apache-2.0 |
| Gradle wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) | © the original Gradle authors | Build tooling only, not in the APK | Apache-2.0 |
