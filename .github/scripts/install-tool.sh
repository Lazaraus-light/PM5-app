#!/usr/bin/env bash
# Installs a CI tool at the version and SHA-256 pinned in .github/tools.lock.
# Usage (in a workflow step): .github/scripts/install-tool.sh <gitleaks|actionlint>
# The URL patterns here must match the ones in scripts/pin.sh.
set -euo pipefail

tool="${1:?usage: install-tool.sh <gitleaks|actionlint>}"
lock="$(cd "$(dirname "$0")/.." && pwd)/tools.lock"
get() { sed -n "s/^$1=//p" "$lock"; }

case "$tool" in
  gitleaks)
    version="$(get GITLEAKS_VERSION)"
    sha="$(get GITLEAKS_SHA256)"
    url="https://github.com/gitleaks/gitleaks/releases/download/v${version}/gitleaks_${version}_linux_x64.tar.gz"
    ;;
  actionlint)
    version="$(get ACTIONLINT_VERSION)"
    sha="$(get ACTIONLINT_SHA256)"
    url="https://github.com/rhysd/actionlint/releases/download/v${version}/actionlint_${version}_linux_amd64.tar.gz"
    ;;
  *)
    echo "::error::unknown tool: $tool"
    exit 2
    ;;
esac

if [[ -z "$version" || -z "$sha" || "$version" == "PIN_ME" || "$sha" == "PIN_ME" ]]; then
  echo "::error::$tool is not pinned. Run scripts/pin.sh --tools and commit .github/tools.lock."
  exit 1
fi

bin="${RUNNER_TEMP:?}/bin"
archive="${RUNNER_TEMP}/${tool}.tar.gz"
mkdir -p "$bin"
curl -fsSL --proto '=https' --retry 3 -o "$archive" "$url"
echo "${sha}  ${archive}" | sha256sum -c -
tar -xzf "$archive" -C "$bin" "$tool"
echo "$bin" >>"${GITHUB_PATH:?}"
echo "Installed $tool $version"
