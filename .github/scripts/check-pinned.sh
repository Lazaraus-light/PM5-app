#!/usr/bin/env bash
# Fails if any `uses:` in a workflow or local action is not pinned to a full
# commit SHA (or a docker image digest). Local actions (./path) are allowed.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

dirs=()
for d in .github/workflows .github/actions; do
  [[ -d "$d" ]] && dirs+=("$d")
done
[[ ${#dirs[@]} -gt 0 ]] || exit 0

bad="$(grep -rnE '^[[:space:]-]*uses:[[:space:]]*[^.[:space:]]' "${dirs[@]}" \
  | grep -vE 'uses:[[:space:]]*("|'"'"')?([^[:space:]@]+@[0-9a-f]{40}|docker://[^[:space:]]+@sha256:[0-9a-f]{64})' \
  || true)"

if [[ -n "$bad" ]]; then
  while IFS= read -r line; do
    echo "::error::Not pinned to a commit SHA: $line"
  done <<<"$bad"
  echo "Run scripts/pin.sh --actions to pin them."
  exit 1
fi
echo "All actions are pinned to commit SHAs."
