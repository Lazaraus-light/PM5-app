# Third-party software

Related documentation: [README](README.md) · [LICENSE](LICENSE)

This repository's own code is MIT-licensed. The APK it builds also contains the following
third-party components, each under its own license.

| Component | Where | License | Source |
|---|---|---|---|
| proxmark3 client (RfidResearchGroup / Iceman), incl. its bundled deps (Lua, jansson, mbedTLS, cliparser, hardnested tables, linenoise-ng, …), dictionaries, resources and Lua scripts | `lib/*/libproxmark3.so`, `assets/pm3/` | GPL-3.0 (client); bundled deps under their own licenses, listed upstream | [RfidResearchGroup/proxmark3](https://github.com/RfidResearchGroup/proxmark3) at the commit pinned in `third_party/proxmark3` |
| bzip2, lz4 (statically linked into the client) | `lib/*/libproxmark3.so` | BSD-style | fetched from AOSP by the client build |
| Termux terminal-emulator / terminal-view | Java/Kotlin classes, `lib/*/libtermux.so` (rebuilt from `app/src/main/cpp/termux.c`) | Apache-2.0 | [termux/termux-app](https://github.com/termux/termux-app) v0.118.3 |
| AndroidX, Material Components | Java/Kotlin classes | Apache-2.0 | Google Maven |

## The GPL-3.0 client

The proxmark3 client is a **separate program**. The app starts it as its own process and
talks to it over a pseudo-terminal and a local socket. It is not linked into the app's code.

Its complete corresponding source is the git submodule `third_party/proxmark3` (an
unmodified upstream commit), plus the build scripts in `scripts/`. Anyone who receives the
APK can rebuild that exact binary with `scripts/build-pm3-client.sh`. If you distribute the
APK, pass on this notice and a way to get that source.
