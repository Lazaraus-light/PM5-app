# Using this template

A language-agnostic GitHub template for the issue → branch → PR → green checks →
auto-merge workflow. **Delete this file** in repos created from the template.

## Where it lives

[`Lazaraus-light/github-repo-template`](https://github.com/Lazaraus-light/github-repo-template),
marked as a template repository. It's protected like any repo made from it, so changes to
the template go through the same issue → branch → PR flow.

`scripts/pin.sh` needs `gh` (logged in), `curl`, `perl` and `python3`, plus `pre-commit`
for the hooks. If a pin file is missing or says `PIN_ME`, CI fails on purpose.

## For each new repo

```sh
gh repo create Lazaraus-light/<name> --template Lazaraus-light/github-repo-template --private --clone
cd <name>
gh issue create --title "Initial setup" --body "Fill in template placeholders."   # -> #1
git switch -c 1-initial-setup
scripts/setup-github.sh        # asks for name, description, license, environments
git rm TEMPLATE.md
git add -A && git commit -m "Initial setup"
git push -u origin HEAD
gh pr create --fill --body "Closes #1"
```

The first PR doubles as a smoke test: it should pass all four required checks and
auto-merge. Then make it the repo's own:

- **Checks:** put the language's lint, type-check and test commands in `scripts/check.sh`.
- **Dependabot:** add the repo's ecosystems to `.github/dependabot.yml`.
- **Secrets:** add a `.gitleaks.toml` rule for each token type the repo uses.
- **Settings:** list them in `.env.example` and the README's Secrets table.
- **Sponsor button:** `.github/FUNDING.yml` has the Patreon and Ko-fi links. Delete it if
  the project shouldn't show one.

## What `setup-github.sh` sets

| Area | Setting |
|---|---|
| Merging | Squash only (title + body, so `Closes #N` stays in history), auto-merge on, branches deleted after merge, "Update branch" button on |
| Actions | Workflow token read-only by default, can't approve PRs |
| Security | Dependabot alerts + security fixes, private vulnerability reporting, secret scanning + push protection where available |
| Labels | `bug`, `enhancement`, `security`, `dependencies`, `github-actions`, `no-automerge` |
| `main` | Ruleset `protect-main`: PRs only, no force-push or deletion, linear history, the 4 required checks with an up-to-date branch, 0 approvals, stale approvals dismissed, no bypass |
| Environments | Created (default `production`) and limited to deploys from the default branch |

Everything is re-runnable. A setting your plan doesn't allow is reported and skipped,
and the script carries on.

## Plan limits

- **Rulesets and environment branch rules on private repos** need GitHub Pro, Team or
  Enterprise. On a free plan they only apply to public repos.
- **Secret scanning on private repos** needs GitHub Secret Protection. The gitleaks CI
  job and pre-commit hook cover this either way.

## Keeping pins fresh

- **Actions:** Dependabot bumps the SHA pins and their version comments weekly.
- **CI tools:** run `scripts/pin.sh --tools` now and then. It fetches the latest gitleaks,
  actionlint and zizmor, verifies the published checksums, and rewrites the pin files.
- **Hooks:** `scripts/pin.sh --hooks`.

Do this in the template repo, and new repos start with fresh pins.

## Deliberately not included

These depend on the language or stack, so add them per repo: language CI steps,
Docker build and deploy, an upstream-fix watcher, publishing to another repo, and
privacy/terms pages.
