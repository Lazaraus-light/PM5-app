#!/usr/bin/env bash
# Pins everything CI downloads, so a template starts fully pinned:
#   --actions  every `uses: owner/repo@tag` -> `owner/repo@<commit-sha> # tag`
#   --tools    gitleaks + actionlint (version + SHA-256 in .github/tools.lock)
#              and zizmor (version + PyPI hashes in .github/tools/zizmor-requirements.txt)
#   --hooks    pre-commit hooks -> commit SHAs (`pre-commit autoupdate --freeze`)
# No flags = all three. Safe to re-run.
#
# Tool versions default to the latest release. Override with
# GITLEAKS_VERSION / ACTIONLINT_VERSION / ZIZMOR_VERSION (without a leading "v").
# To bump an action, change its pin back to a tag (e.g. @v5) and re-run --actions.
# Dependabot keeps SHA-pinned actions up to date after that.
#
# Needs: gh (logged in), curl, perl, python3; pre-commit for --hooks.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

do_actions=false do_tools=false do_hooks=false
[[ $# -eq 0 ]] && do_actions=true && do_tools=true && do_hooks=true
for arg in "$@"; do
  case "$arg" in
    --actions) do_actions=true ;;
    --tools) do_tools=true ;;
    --hooks) do_hooks=true ;;
    -h | --help) sed -n '2,16p' "$0"; exit 0 ;;
    *) echo "unknown option: $arg" >&2; exit 2 ;;
  esac
done

info() { printf '\033[1;34m==>\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33mwarning:\033[0m %s\n' "$*" >&2; }
die() { printf '\033[1;31merror:\033[0m %s\n' "$*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || die "'$1' is required."; }
sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# --- actions ---------------------------------------------------------------
pin_actions() {
  need gh
  need perl
  info "Pinning GitHub Actions to commit SHAs"
  local f ref action version repo sha
  for f in .github/workflows/*.y*ml .github/actions/*/action.y*ml; do
    [[ -f "$f" ]] || continue
    while IFS= read -r ref; do
      action="${ref%@*}"
      version="${ref#*@}"
      [[ "$version" =~ ^[0-9a-f]{40}$ ]] && continue
      repo="$(cut -d/ -f1-2 <<<"$action")"
      sha="$(gh api "repos/$repo/commits/$version" --jq .sha)" || die "could not resolve $ref"
      REF="$ref" ACTION="$action" SHA="$sha" VER="$version" \
        perl -pi -e 's{(uses:\s*)\Q$ENV{REF}\E(?:\s+#.*)?$}{$1$ENV{ACTION}\@$ENV{SHA} # $ENV{VER}}' "$f"
      echo "  $f: $ref -> $sha"
    done < <(grep -oE 'uses:[[:space:]]*[A-Za-z0-9_.-]+/[A-Za-z0-9_./-]+@[^[:space:]#"'"'"']+' "$f" \
      | sed -E 's/^uses:[[:space:]]*//' | sort -u)
  done
}

# --- tools -----------------------------------------------------------------
latest_github() { gh api "repos/$1/releases/latest" --jq .tag_name | sed 's/^v//'; }

# pin_release_asset <VAR_PREFIX> <owner/repo> <version> <asset> <checksums-file>
pin_release_asset() {
  local prefix="$1" repo="$2" version="$3" asset="$4" sums="$5"
  local base="https://github.com/$repo/releases/download/v$version"
  curl -fsSL --proto '=https' --retry 3 -o "$tmp/$asset" "$base/$asset" || die "download failed: $base/$asset"
  curl -fsSL --proto '=https' --retry 3 -o "$tmp/$sums" "$base/$sums" || die "download failed: $base/$sums"
  local actual published
  actual="$(sha256 "$tmp/$asset")"
  published="$(awk -v f="$asset" '$2 == f || $2 == "*" f { print $1 }' "$tmp/$sums")"
  [[ -n "$published" ]] || die "$asset not listed in $sums"
  [[ "$actual" == "$published" ]] || die "$asset: checksum mismatch ($actual vs published $published)"
  printf '%s_VERSION=%s\n%s_SHA256=%s\n' "$prefix" "$version" "$prefix" "$actual" >>"$tmp/lock"
  echo "  $repo $version  sha256:$actual"
}

pin_tools() {
  need gh
  need curl
  need python3
  info "Pinning CI tools"
  local gl al zz
  gl="${GITLEAKS_VERSION:-$(latest_github gitleaks/gitleaks)}"
  al="${ACTIONLINT_VERSION:-$(latest_github rhysd/actionlint)}"

  printf '# CI tool pins, read by .github/scripts/install-tool.sh.\n# Written by scripts/pin.sh. Don'"'"'t edit by hand; re-run it to bump.\n' >"$tmp/lock"
  # URL patterns must match .github/scripts/install-tool.sh
  pin_release_asset GITLEAKS gitleaks/gitleaks "$gl" "gitleaks_${gl}_linux_x64.tar.gz" "gitleaks_${gl}_checksums.txt"
  pin_release_asset ACTIONLINT rhysd/actionlint "$al" "actionlint_${al}_linux_amd64.tar.gz" "actionlint_${al}_checksums.txt"
  cp "$tmp/lock" .github/tools.lock

  zz="${ZIZMOR_VERSION:-$(curl -fsSL https://pypi.org/pypi/zizmor/json | python3 -c 'import json,sys; print(json.load(sys.stdin)["info"]["version"])')}"
  curl -fsSL "https://pypi.org/pypi/zizmor/$zz/json" | python3 -c '
import json, sys
d = json.load(sys.stdin)
hashes = sorted({f["digests"]["sha256"] for f in d["urls"] if f["packagetype"] == "bdist_wheel"})
if not hashes:
    sys.exit("no wheels published for zizmor " + d["info"]["version"])
print("# Written by scripts/pin.sh --tools. Installed with pip --require-hashes.")
print("zizmor==" + d["info"]["version"] + " \\")
print(" \\\n".join("    --hash=sha256:" + h for h in hashes))
' >.github/tools/zizmor-requirements.txt
  echo "  zizmor $zz (PyPI wheel hashes)"
}

# --- pre-commit hooks ------------------------------------------------------
pin_hooks() {
  if ! command -v pre-commit >/dev/null 2>&1; then
    warn "pre-commit not installed; skipping hook pinning (pipx install pre-commit)."
    return
  fi
  info "Pinning pre-commit hooks to commit SHAs"
  pre-commit autoupdate --freeze
}

$do_actions && pin_actions
$do_tools && pin_tools
$do_hooks && pin_hooks
info "Done. Review with 'git diff' and commit the result."
