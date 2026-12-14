#!/usr/bin/env bash
# One-time setup for a repository created from this template. Safe to re-run.
#
#   1. Files:    fills in the __PLACEHOLDERS__ (name, owner, license, ...).
#   2. Settings: squash-only merges, auto-merge, delete branches after merge,
#                read-only workflow token, Dependabot alerts + fixes, secret
#                scanning (where your plan allows), private vulnerability
#                reporting, code scanning (CodeQL default setup), labels, the
#                protect-main ruleset, and deployment environments restricted to
#                the default branch.
#   --check:     changes nothing; lists which of those settings are on, and exits 1
#                if one is missing. Run it before and right after making the repo
#                public (secret scanning, vulnerability reporting and code scanning
#                need a public repo on GitHub Free; re-run --settings-only then).
#
# Usage: scripts/setup-github.sh [--files-only | --settings-only | --check] [--yes]
#   --yes  don't prompt; use environment values or defaults
#
# Prompts can be pre-answered with environment variables:
#   REPO (owner/name), PROJECT_NAME, DESCRIPTION, COPYRIGHT_HOLDER,
#   LICENSE_CHOICE (mit|none), ENVIRONMENTS (space-separated, or "none")
#
# Needs: git, perl, gh (logged in: gh auth login).
set -euo pipefail

do_files=true do_settings=true do_check=false interactive=true
for arg in "$@"; do
  case "$arg" in
    --files-only) do_settings=false ;;
    --settings-only) do_files=false ;;
    --check) do_check=true do_files=false do_settings=false ;;
    --yes | -y) interactive=false ;;
    -h | --help) sed -n '2,25p' "$0"; exit 0 ;;
    *) echo "unknown option: $arg" >&2; exit 2 ;;
  esac
done
[[ -t 0 ]] || interactive=false

info() { printf '\033[1;34m==>\033[0m %s\n' "$*"; }
ok() { printf '    \033[32m✓\033[0m %s\n' "$*"; }
warn() { printf '    \033[1;33m!\033[0m %s\n' "$*" >&2; }
die() { printf '\033[1;31merror:\033[0m %s\n' "$*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || die "'$1' is required but not installed."; }

# ask VAR "Prompt" "default": keeps an existing env value, else prompts, else default.
ask() {
  local var="$1" prompt="$2" default="$3" reply=""
  if [[ -n "${!var:-}" ]]; then return 0; fi
  if $interactive; then read -r -p "$prompt [$default]: " reply; fi
  printf -v "$var" '%s' "${reply:-$default}"
  export "${var?}"
}

need git
need perl
cd "$(git rev-parse --show-toplevel)"

err="$(mktemp)"
trap 'rm -f "$err"' EXIT
# try "description" command...: reports instead of aborting (plan limits etc.)
try() {
  local what="$1"
  shift
  if "$@" >/dev/null 2>"$err"; then
    ok "$what"
  else
    warn "$what: not applied ($(head -c 300 "$err" | tr '\n' ' '))"
  fi
}

default_repo=""
if command -v gh >/dev/null 2>&1; then
  default_repo="$(gh repo view --json nameWithOwner --jq .nameWithOwner 2>/dev/null || true)"
fi
ask REPO "GitHub repository (owner/name)" "${default_repo:-owner/name}"
[[ "$REPO" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || die "REPO must look like owner/name (got '$REPO')."
OWNER="${REPO%%/*}"
REPO_NAME="${REPO##*/}"
export OWNER REPO_NAME

# --- 1. Files ---------------------------------------------------------------
if $do_files; then
  info "Filling in placeholders"
  ask PROJECT_NAME "Project name" "$REPO_NAME"
  ask DESCRIPTION "One-line description" "TODO: one-line description"
  ask COPYRIGHT_HOLDER "Copyright holder" "$(git config user.name || echo "$OWNER")"
  ask LICENSE_CHOICE "License: mit (open source) or none (all rights reserved)" "mit"
  YEAR="$(date +%Y)"
  export YEAR

  case "$(tr '[:upper:]' '[:lower:]' <<<"$LICENSE_CHOICE")" in
    mit) LICENSE_LINE="Released under the [MIT License](LICENSE)." ;;
    none)
      LICENSE_LINE="Copyright © $YEAR $COPYRIGHT_HOLDER. All rights reserved."
      rm -f LICENSE
      ;;
    *) die "LICENSE_CHOICE must be 'mit' or 'none'." ;;
  esac
  export LICENSE_LINE

  placeholders='__(PROJECT_NAME|DESCRIPTION|OWNER|REPO|COPYRIGHT_HOLDER|YEAR|LICENSE_LINE)__'
  count=0
  while IFS= read -r f; do
    perl -pi -e '
      s/__PROJECT_NAME__/$ENV{PROJECT_NAME}/g;
      s/__DESCRIPTION__/$ENV{DESCRIPTION}/g;
      s/__OWNER__/$ENV{OWNER}/g;
      s/__REPO__/$ENV{REPO_NAME}/g;
      s/__COPYRIGHT_HOLDER__/$ENV{COPYRIGHT_HOLDER}/g;
      s/__YEAR__/$ENV{YEAR}/g;
      s/__LICENSE_LINE__/$ENV{LICENSE_LINE}/g;
    ' "$f"
    ok "$f"
    count=$((count + 1))
  done < <(grep -rlIE --exclude-dir=.git --exclude=setup-github.sh --exclude=TEMPLATE.md "$placeholders" . || true)
  [[ $count -gt 0 ]] || ok "nothing left to fill in"
fi

# --- 2. GitHub settings -----------------------------------------------------
if $do_settings; then
  need gh
  gh auth status >/dev/null 2>&1 || die "Run 'gh auth login' first."
  gh api "repos/$REPO" --silent 2>/dev/null || die "Repository $REPO not found (or no access)."
  default_branch="$(gh api "repos/$REPO" --jq .default_branch)"

  info "Merge settings: squash only, auto-merge on, delete branches after merge"
  try "merge settings" gh api -X PATCH "repos/$REPO" \
    -F allow_squash_merge=true -F allow_merge_commit=false -F allow_rebase_merge=false \
    -F allow_auto_merge=true -F delete_branch_on_merge=true -F allow_update_branch=true \
    -f squash_merge_commit_title=PR_TITLE -f squash_merge_commit_message=PR_BODY

  info "Actions: read-only token by default, can't approve PRs"
  try "workflow token permissions" gh api -X PUT "repos/$REPO/actions/permissions/workflow" \
    -f default_workflow_permissions=read -F can_approve_pull_request_reviews=false

  info "Security features"
  try "Dependabot alerts" gh api -X PUT "repos/$REPO/vulnerability-alerts"
  try "Dependabot security updates" gh api -X PUT "repos/$REPO/automated-security-fixes"
  try "private vulnerability reporting" gh api -X PUT "repos/$REPO/private-vulnerability-reporting"
  try "secret scanning + push protection" gh api -X PATCH "repos/$REPO" --input - <<'JSON'
{"security_and_analysis": {"secret_scanning": {"status": "enabled"}, "secret_scanning_push_protection": {"status": "enabled"}}}
JSON
  if [[ -f .github/workflows/codeql.yml ]]; then
    # Advanced setup (the build needs the NDK); GitHub rejects its results while default setup is on.
    try "code scanning: default setup off (codeql.yml runs CodeQL)" \
      gh api -X PATCH "repos/$REPO/code-scanning/default-setup" -f state=not-configured
  else
    try "code scanning (CodeQL default setup)" gh api -X PATCH "repos/$REPO/code-scanning/default-setup" \
      -f state=configured -f query_suite=extended
  fi
  warn "Dependabot malware alerts have no API: turn them on in Settings > Advanced Security."

  info "Labels"
  label() { try "label: $1" gh label create "$1" --color "$2" --description "$3" --force -R "$REPO"; }
  label bug d73a4a "Something isn't working"
  label enhancement a2eeef "New feature or request"
  label security ee0701 "Security-related change"
  label dependencies 0366d6 "Dependency updates"
  label github-actions 000000 "GitHub Actions workflow changes"
  label no-automerge b60205 "Don't auto-merge this PR"

  info "Ruleset: protect the default branch ($default_branch)"
  ruleset=.github/rulesets/protect-main.json
  rs_name="$(sed -n 's/^  "name": *"\([^"]*\)".*/\1/p' "$ruleset" | head -n1)"
  rs_id="$(gh api "repos/$REPO/rulesets" --jq ".[] | select(.name == \"$rs_name\") | .id" 2>/dev/null || true)"
  if [[ -n "$rs_id" ]]; then
    try "ruleset '$rs_name' updated" gh api -X PUT "repos/$REPO/rulesets/$rs_id" --input "$ruleset"
  else
    try "ruleset '$rs_name' created" gh api -X POST "repos/$REPO/rulesets" --input "$ruleset"
  fi

  info "Deployment environments (secrets usable only from $default_branch)"
  ask ENVIRONMENTS "Environments, space-separated ('none' to skip)" "production"
  for env in $ENVIRONMENTS; do
    [[ "$env" == "none" ]] && break
    try "environment '$env'" gh api -X PUT "repos/$REPO/environments/$env" --input - <<'JSON'
{"deployment_branch_policy": {"protected_branches": false, "custom_branch_policies": true}}
JSON
    if ! grep -qx "$default_branch" <<<"$(gh api "repos/$REPO/environments/$env/deployment-branch-policies" \
      --jq '.branch_policies[].name' 2>/dev/null || true)"; then
      try "environment '$env' limited to $default_branch" \
        gh api -X POST "repos/$REPO/environments/$env/deployment-branch-policies" \
        -f name="$default_branch" -f type=branch
    else
      ok "environment '$env' already limited to $default_branch"
    fi
  done

  if $interactive; then
    reply=""
    read -r -p "Store an AUTOMERGE_TOKEN secret now? (needed only if workflows must run after auto-merge) [y/N]: " reply
    if [[ "$reply" =~ ^[Yy] ]]; then
      gh secret set AUTOMERGE_TOKEN -R "$REPO" # prompts without echoing; never passed as an argument
    fi
  fi
fi

# --- 3. Check (read-only) ---------------------------------------------------
if $do_check; then
  need gh
  gh auth status >/dev/null 2>&1 || die "Run 'gh auth login' first."
  missing=0
  pass() { ok "$1"; }
  fail() { warn "$1"; missing=$((missing + 1)); }
  # check "description" <command that prints true/false>
  check() {
    local what="$1" got
    shift
    got="$("$@" 2>/dev/null || echo false)"
    if [[ "$got" == "true" ]]; then pass "$what"; else fail "$what (off)"; fi
  }
  api() { gh api "repos/$REPO$1" "${@:2}"; }
  status_ok() { gh api --silent "repos/$REPO$1" 2>/dev/null && echo true || echo false; }

  private="$(api "" --jq .private)"
  default_branch="$(api "" --jq .default_branch)"
  info "Repository $REPO ($([[ "$private" == "true" ]] && echo private || echo public))"

  info "Workflow: issue -> branch -> PR -> checks -> squash merge"
  check "squash merge only" api "" --jq '.allow_squash_merge and (.allow_merge_commit | not) and (.allow_rebase_merge | not)'
  check "auto-merge allowed" api "" --jq .allow_auto_merge
  check "branches deleted after merge" api "" --jq .delete_branch_on_merge
  check "workflow token read-only, can't approve PRs" api /actions/permissions/workflow \
    --jq '.default_workflow_permissions == "read" and (.can_approve_pull_request_reviews | not)'
  rules="$(api "/rules/branches/$default_branch" --jq '[.[].type] | join(" ")' 2>/dev/null || true)"
  for r in pull_request required_status_checks non_fast_forward deletion required_linear_history; do
    if [[ " $rules " == *" $r "* ]]; then pass "$default_branch enforces $r"; else fail "$default_branch does not enforce $r"; fi
  done
  # Every check the ruleset file lists must be required on the live branch.
  want="$(sed -n 's/.*"context": *"\([^"]*\)".*/\1/p' .github/rulesets/protect-main.json | paste -sd, -)"
  check "ruleset requires: $want" api "/rules/branches/$default_branch" \
    --jq "[.[] | select(.type == \"required_status_checks\") | .parameters.required_status_checks[].context] as \$have
          | (\"$want\" | split(\",\")) | all(. as \$w | \$have | index(\$w) != null)"
  if [[ "$private" != "true" ]]; then
    check "PRs blocked by new high/critical CodeQL alerts (ruleset)" api "/rules/branches/$default_branch" \
      --jq 'any(.[]; .type == "code_scanning")'
  fi
  check "PRs squash-merged only (ruleset)" api "/rules/branches/$default_branch" \
    --jq '[.[] | select(.type == "pull_request") | .parameters.allowed_merge_methods] == [["squash"]]'

  info "Dependencies"
  check "Dependabot alerts" status_ok /vulnerability-alerts
  check "Dependabot security updates" api /automated-security-fixes --jq '.enabled and (.paused | not)'
  check "Dependabot version updates (.github/dependabot.yml)" bash -c '[[ -f .github/dependabot.yml ]] && echo true'
  check "Gradle dependencies in the dependency graph (Dependencies workflow)" api /dependency-graph/sbom \
    --jq '[.sbom.packages[].externalRefs[]?.referenceLocator | select(startswith("pkg:maven/"))] | length > 0'
  warn "Dependabot malware alerts: not readable through the API; check Settings > Advanced Security."

  info "Public-only features"
  if [[ "$private" == "true" ]]; then
    for f in "secret scanning + push protection" "private vulnerability reporting" "code scanning (CodeQL)" "dependency review on PRs"; do
      warn "$f: needs the repo to be public; run '$0 --settings-only' right after."
    done
  else
    check "secret scanning" api "" --jq '.security_and_analysis.secret_scanning.status == "enabled"'
    check "push protection" api "" --jq '.security_and_analysis.secret_scanning_push_protection.status == "enabled"'
    check "private vulnerability reporting" api /private-vulnerability-reporting --jq .enabled
    if [[ -f .github/workflows/codeql.yml ]]; then
      check "code scanning: default setup off (codeql.yml is used)" api /code-scanning/default-setup --jq '.state == "not-configured"'
      for lang in java-kotlin actions; do
        check "code scanning: latest $lang analysis succeeded" api "/code-scanning/analyses?ref=refs/heads/$default_branch&per_page=30" \
          --jq "[.[] | select(.category == \"/language:$lang\")][0] | . != null and .error == \"\""
      done
    else
      check "code scanning (CodeQL default setup)" api /code-scanning/default-setup --jq '.state == "configured"'
    fi
  fi

  if [[ $missing -gt 0 ]]; then
    printf '\033[1;31m%s item(s) missing.\033[0m Settings: run %s --settings-only. Gradle graph: run the Dependencies workflow on %s.\n' "$missing" "$0" "$default_branch"
    exit 1
  fi
fi

info "Done."
if $do_files; then
  echo "    Review with 'git diff', then commit through the normal flow (issue -> branch -> PR)."
fi
