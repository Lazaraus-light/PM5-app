#!/usr/bin/env bash
# Cross-compile the Iceman/RRG proxmark3 client for Android with the NDK and
# stage it as an APK native library (lib*.so) so Android extracts it to
# nativeLibraryDir, the only place an app may exec() a binary from.
#
# Usage: scripts/build-pm3-client.sh <abi> <out_jnilibs_dir> [api_level]
#   abi:   arm64-v8a | armeabi-v7a | x86_64
#   env:   ANDROID_NDK_HOME (or ANDROID_HOME/ANDROID_SDK_ROOT with ndk/<ver>)
#          CMAKE_BIN, NINJA_BIN (optional; default to the SDK's cmake package)
set -euo pipefail

ABI="${1:?abi}"
OUT_DIR="${2:?out dir}"
API="${3:-26}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PM3="$ROOT/third_party/proxmark3"
BUILD="$ROOT/build/pm3-client/$ABI"

if [ ! -f "$PM3/client/CMakeLists.txt" ]; then
    echo "error: $PM3 is missing; run: git submodule update --init" >&2
    exit 1
fi

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
NDK="${ANDROID_NDK_HOME:-}"
if [ -z "$NDK" ]; then
    NDK="$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -1)"
fi
[ -f "$NDK/build/cmake/android.toolchain.cmake" ] || { echo "error: NDK not found (set ANDROID_NDK_HOME)" >&2; exit 1; }

CMAKE_BIN="${CMAKE_BIN:-$(ls -d "$SDK"/cmake/*/bin/cmake 2>/dev/null | sort -V | tail -1)}"
NINJA_BIN="${NINJA_BIN:-$(dirname "$CMAKE_BIN")/ninja}"
[ -x "$CMAKE_BIN" ] || CMAKE_BIN="$(command -v cmake)"
[ -x "$NINJA_BIN" ] || NINJA_BIN="$(command -v ninja)"

echo "pm3 client: abi=$ABI api=$API ndk=$NDK"

# Line editing: use the bundled linenoise-ng (the embedded GNU readline/ncurses
# build does not configure on macOS hosts). The zip ships in the submodule;
# extraction is idempotent and its output is ignored via .gitmodules.
if [ ! -f "$PM3/client/deps/linenoise/linenoise.cpp" ]; then
    (cd "$PM3/client/deps" && bash ./get_linenoise.sh >/dev/null)
fi

# Upstream builds with -Werror; newer NDK clang versions add diagnostics the
# upstream CI compiler does not emit yet. Keep them as warnings (a specific
# -Wno-error=X wins over the target's later -Werror).
NOERR="-Wno-error=unused-but-set-variable -Wno-error=unused-function -Wno-error=deprecated-declarations -Wno-error=unknown-warning-option -Wno-error=strict-prototypes -Wno-error=unused-variable"

# Never let the cross build see the host's pkg-config libraries.
export PKG_CONFIG_PATH="" PKG_CONFIG_LIBDIR="/nonexistent"

"$CMAKE_BIN" -S "$PM3/client" -B "$BUILD" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$NINJA_BIN" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" \
    -DANDROID_PLATFORM="android-$API" \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_C_FLAGS="$NOERR" -DCMAKE_CXX_FLAGS="$NOERR" \
    -DSKIPBT=1 -DSKIPPYTHON=1 -DSKIPQT=1 -DSKIPGD=1 -DSKIPPTHREAD=1 -DSKIPREADLINE=1 \
    -DSKIPJANSSONSYSTEM=1 -DSKIPWHEREAMISYSTEM=1

# Upstream's version stamp runs `git describe` in the build directory, which is
# not the proxmark3 checkout. Generate it from inside the submodule instead so
# `hw version` reports the real Iceman revision. Ninja keeps this file because
# it is newer than its only dependency.
FORCED_DATE="$(cd "$PM3" && git log -1 --format=%cd --date=format:'%Y-%m-%d %H:%M:%S' 2>/dev/null || true)"
(cd "$PM3" && FORCED_DATE="$FORCED_DATE" sh tools/mkversion.sh "$BUILD/version_pm3.c")

"$CMAKE_BIN" --build "$BUILD" --target proxmark3 -j "$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 4)"

mkdir -p "$OUT_DIR/$ABI"
"$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip -o "$OUT_DIR/$ABI/libproxmark3.so" "$BUILD/proxmark3"
echo "staged $OUT_DIR/$ABI/libproxmark3.so"
