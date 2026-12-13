#!/usr/bin/env bash
# Stage the proxmark3 client's runtime data (dictionaries, resources, Lua
# scripts/libs, command scripts) as APK assets. On first run (and after every
# app update) the app copies them to $HOME/.proxmark3/, which is one of the
# client's standard search paths.
#
# Usage: scripts/stage-pm3-assets.sh <out_assets_dir>
set -euo pipefail

OUT="${1:?out dir}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CLIENT="$ROOT/third_party/proxmark3/client"
DEST="$OUT/pm3"

rm -rf "$DEST"
mkdir -p "$DEST"

for d in dictionaries resources luascripts lualibs cmdscripts; do
    cp -R "$CLIENT/$d" "$DEST/$d"
done

# Generated Lua libs that the upstream Makefile/CMake build creates.
awk -f "$CLIENT/pm3_cmd_h2lua.awk" "$ROOT/third_party/proxmark3/include/pm3_cmd.h" > "$DEST/lualibs/pm3_cmd.lua"
awk -f "$CLIENT/default_keys_dic2lua.awk" "$CLIENT/dictionaries/mfc_default_keys.dic" > "$DEST/lualibs/mfc_default_keys.lua"

# Stamp: the app re-extracts when this changes.
(cd "$ROOT/third_party/proxmark3" && git rev-parse HEAD 2>/dev/null || echo unknown) > "$DEST/stamp.txt"

# Human-readable client version, shown in the app's About dialog.
(cd "$ROOT/third_party/proxmark3" && git describe --tags --always 2>/dev/null || echo unknown) > "$DEST/version.txt"

# Flat file index so the app can extract without walking AssetManager dirs.
(cd "$DEST" && find . -type f ! -name index.txt ! -name stamp.txt ! -name version.txt | sed 's|^\./||' | LC_ALL=C sort) > "$DEST/index.txt"
echo "staged $(wc -l < "$DEST/index.txt" | tr -d ' ') files into $DEST"
