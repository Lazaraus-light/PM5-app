#!/usr/bin/env bash
# Project checks. CI runs this as the required "Checks" job, and you can run it
# locally before pushing. Add this repo's lint / type-check / test commands below.
# Keeping them here (instead of in ci.yml) means the required check name never
# changes, whatever language the repo uses.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

# Examples, uncomment what fits:
#   npm ci && npm run lint && npm test
#   python -m pip install -e '.[dev]' && ruff check . && mypy . && pytest
#   go vet ./... && go test ./...
#   cargo clippy -- -D warnings && cargo test

echo "No project checks configured yet: add them to scripts/check.sh."
