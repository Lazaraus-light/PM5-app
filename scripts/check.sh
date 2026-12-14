#!/usr/bin/env bash
# Project checks. CI runs this as the required "Checks" job, and you can run it
# locally before pushing. Keeping them here (instead of in ci.yml) means the
# required check name never changes.
#
# What runs:
#   1. shell syntax of the build scripts
#   2. JVM unit tests, including UpstreamContractTest, which compiles
#      tools/pm3-contract/contract.c against the pinned proxmark3 headers and
#      checks the PM5/BWM protocol assumptions byte for byte
#   3. Android lint
#   4. a debug APK build (cross-compiles the proxmark3 client, arm64 only to keep CI fast)
#
# On-device end-to-end tests need an emulator or phone: see docs/testing.md.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

if [[ ! -f third_party/proxmark3/client/CMakeLists.txt ]]; then
  echo "Fetching the proxmark3 submodule..."
  git submodule update --init --depth 1 third_party/proxmark3
fi

echo "== shell syntax"
for f in scripts/*.sh; do bash -n "$f"; done

echo "== README badges"
scripts/update-badges.sh --check

echo "== unit tests, lint, debug build"
./gradlew --no-daemon --console=plain \
  -Ppm3.abis="${PM3_ABIS:-arm64-v8a}" \
  testDebugUnitTest lintDebug assembleDebug

apk=app/build/outputs/apk/debug/PM5-debug.apk
echo "== APK sanity: $apk"
listing="$(unzip -l "$apk")"   # captured first: grep -q + pipefail would SIGPIPE unzip
for f in lib/arm64-v8a/libproxmark3.so lib/arm64-v8a/libtermux.so assets/pm3/index.txt assets/pm3/version.txt; do
  grep -qF "$f" <<<"$listing" || { echo "missing from APK: $f"; exit 1; }
done
echo "All checks passed."
