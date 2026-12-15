# Contributing

Related documentation: [README](README.md) · [SECURITY](SECURITY.md)

This is the single process document for the repo: how changes get from an idea to `main`.

## Workflow: issue → branch → PR → auto-merge

1. **Open an issue** describing the change (bug or feature form).
2. **Branch from `main`** named `<issue-number>-short-slug`:
   ```sh
   git switch main && git pull
   git switch -c 42-fix-login-redirect
   ```
3. **Open a PR** whose description contains `Closes #42`. The PR template already has the line.
4. **Checks run.** Once all required checks pass and the branch is up to date with `main`,
   the PR is squash-merged automatically and the branch is deleted.
5. **The issue closes and the branch goes away** within the hour. GitHub doesn't reliably
   apply `Closes #42`, or delete the branch, for merges made by auto-merge. `after-merge.yml`
   closes the issue with a "Fixed in #PR" comment and deletes the branch, unless commits
   were pushed to it after the merge. To do it right away: Actions → After merge → Run
   workflow.

Nothing can be pushed to `main` directly, and `main` can't be force-pushed or deleted. The
`protect-main` ruleset enforces this, with no bypass, not even for admins. Merges wait for the
required checks: `automerge.yml` only turns on GitHub's auto-merge, and if that can't be turned
on it leaves the PR open instead of merging it.

### Stopping auto-merge

Any of these stops a PR from merging by itself: the `no-automerge` label, a title starting
with `WIP:` or `[WIP]`, or marking the PR as a draft. Undo it to turn auto-merge back on.

### Dependabot

Dependabot PRs are exempt from the branch-name and issue rules. They auto-merge like any
other PR once checks pass, so add `no-automerge` to any update you want to review first.

Dependabot covers three ecosystems (`.github/dependabot.yml`): GitHub Actions and Gradle
weekly, and the proxmark3 submodule monthly. Updates wait 7 days after a release. On top of
that, **Dependabot alerts** and **security updates** report and fix vulnerable or malicious
packages. GitHub can't read Gradle files by itself, so the **Dependencies** workflow
(`dependencies.yml`) resolves the Gradle build and submits the full dependency list,
transitive packages included, daily and on every PR. Without it the alerts would only cover
the Actions. Once the repo is public, the same workflow also runs **dependency review** on PRs
and fails one that adds a package with a known vulnerability of moderate severity or higher.

Some vulnerable packages come in through the build tools (AGP and the Kotlin Gradle plugin),
not through anything the app declares. Dependabot can't update those itself
(`security_update_dependency_not_found`). The root `build.gradle.kts` therefore raises them with
Gradle dependency constraints, which only change versions on the build classpath. The versions
are the `buildfix-*` entries in `gradle/libs.versions.toml`, which Dependabot keeps current.
`app/build.gradle.kts` applies the same `buildfix` bundle to AGP's lint classpath
(`androidLintTool`), which the root constraints don't reach. To handle a new alert of this
kind, add a `buildfix-*` version and library and add it to the `buildfix` bundle. Check with
`./gradlew buildEnvironment` and `./gradlew :app:dependencies` that every configuration
resolves to the fixed version. **Dependency review** on the PR shows any that still don't.

The Kotlin Gradle plugin stays below 2.4.30, because CodeQL can't analyse newer Kotlin yet
(#26). `dependabot.yml` ignores those versions; lift the ignore once CodeQL supports them. Remove an entry once AGP itself depends on a fixed version. None of these
packages ships in the APK.

A version bump also changes the README's dependency badges, which **Checks** verifies with
`scripts/update-badges.sh --check`. When a Dependabot PR fails there, check out its branch, run
`scripts/update-badges.sh`, and push the README change to the PR. The same applies when you
change a version by hand (`app.version`, SDK levels, NDK, Gradle, the proxmark3 submodule).

## Required checks

These names are listed in `.github/rulesets/protect-main.json` and must match the job names.

| Check | Workflow | What it does |
|---|---|---|
| PR policy | `pr-policy.yml` | Branch is `<issue>-slug`, the issue is open, the PR says `Closes #<issue>` |
| Checks | `ci.yml` | Runs `scripts/check.sh`: unit + PM5/BWM contract tests, Android lint, debug APK build (see [docs/testing.md](docs/testing.md)) |
| Secret scan | `ci.yml` | gitleaks over the full git history |
| Workflow lint | `ci.yml` | Actions pinned to SHAs, `actionlint`, `zizmor` |
| Dependency review | `dependencies.yml` | The PR adds no package with a known vulnerability of moderate severity or higher, on any Gradle classpath (needs the Gradle submission job before it) |
| Analyze (java-kotlin), Analyze (actions) | `codeql.yml` | CodeQL can build and analyse the Kotlin and the workflows (a Kotlin version CodeQL doesn't support fails here) |

On top of these, the ruleset's **code scanning** rule stops a PR that adds a CodeQL alert of
high or critical severity. **CodeQL** (`codeql.yml`) analyses the Kotlin, the workflows and
`tools/` on every PR, on `main` and weekly. It uses GitHub's *advanced* setup, because the
one-click default setup can't install the NDK that the Android build needs to configure
(#22). Leave default setup off: GitHub rejects advanced results while it is on. The Kotlin
job caches Gradle's downloads (saved by `main`, read by PRs), because Maven Central answers
shared runners with *429 Too Many Requests*. If a download still fails, the compile step
retries once after 90 s (#36). If it fails anyway, rerun the failed job.

To add a required check: add the job, add its `name` to the ruleset file, then run
`scripts/setup-github.sh --settings-only`.

## Repository settings

`scripts/setup-github.sh --settings-only` applies every setting this process relies on: merge
options, the read-only workflow token, Dependabot, the ruleset, security features and labels.
`scripts/setup-github.sh --check` changes nothing; it lists what is on and exits 1 if anything
is missing.

### Before and after making the repo public

GitHub Free turns some protections on only for public repositories. Do this in order:

1. `scripts/setup-github.sh --check`: everything under "Workflow" and "Dependencies" passes.
   "Gradle dependencies in the dependency graph" turns green after the first **Dependencies**
   run on `main` (Actions → Dependencies → Run workflow).
2. Run gitleaks over the whole history, and read the README, docs and issues as a stranger would.
3. Make the repository public (Settings → General → Danger Zone).
4. Right away, `scripts/setup-github.sh --settings-only`. This turns on secret scanning, push
   protection and private vulnerability reporting, and adds the ruleset's CodeQL rule.
5. In Settings → Advanced Security, turn on **Dependabot malware alerts**. There is no API
   for it.
6. `scripts/setup-github.sh --check` again: now everything must pass.

## Running checks locally

```sh
pipx install pre-commit && pre-commit install   # once per clone
pre-commit run --all-files                       # same hooks as on commit
scripts/check.sh                                 # same as the "Checks" job
```

The pre-commit hooks refuse commits on `main` and catch private keys, secrets, large
files, merge-conflict markers and whitespace problems.

## Rules for workflows

Every workflow in `.github/workflows/` follows these, and **Workflow lint** enforces most of them:

- **Pinned actions:** each `uses:` is pinned to a full commit SHA with the version in a comment.
  Run `scripts/pin.sh --actions` after adding one.
- **Least privilege:** top-level `permissions: {}`, each job asks only for what it needs, and
  checkouts use `persist-credentials: false`.
- **Limits:** every job has `timeout-minutes`, and `concurrency` stops overlapping runs and deploys.
- **Untrusted text:** PR titles, bodies and branch names reach scripts only through `env:`,
  never directly inside `${{ }}` in a `run:` block.
- **Downloaded tools:** pinned to a version and verified against a SHA-256 (`.github/tools.lock`).
- **Secrets:** kept in environments that only the default branch can deploy from, and passed to
  servers over stdin, never as command-line arguments.

## Documentation

The README and any guides are updated **in the same PR** as the change they describe.
Guides live in [`docs/`](docs/): [usage](docs/usage.md), [architecture](docs/architecture.md),
[building](docs/building.md), [testing](docs/testing.md) and the
[hardware checklist](docs/hardware-test-checklist.md).

## Changes that touch the Proxmark5 link

- Run the end-to-end tests on an emulator or phone (`./gradlew connectedDebugAndroidTest`) as
  well as `scripts/check.sh`. CI does not run them.
- Bumping `third_party/proxmark3`: follow [docs/building.md](docs/building.md#updating-the-proxmark3-client),
  and run the [hardware checklist](docs/hardware-test-checklist.md) with a real PM5 + BWM before merging.

## Releasing

1. In a PR, bump `app.version` in `gradle.properties` following
   [the versioning rules](docs/building.md#versioning), and merge it.
2. Tag the merge commit on `main` and push the tag:
   `git tag -a v<app.version> -m "PM5 <app.version>" && git push origin v<app.version>`.
3. The **APK** workflow checks that the tag matches `app.version`, builds and signs
   `PM5-<version>.apk` with the release key, and publishes the GitHub release. It fails if the
   signing secrets are missing.
4. Install the APK over the previous version on a real phone, and run the
   [hardware checklist](docs/hardware-test-checklist.md) for anything that touches the link.

## Troubleshooting

- **PR policy fails:** check the branch name (`42-some-slug`, lowercase), that issue #42 is open,
  and that the description says `Closes #42`. Editing the description re-runs the check.
- **PR doesn't merge:** check for `no-automerge`, a `WIP` title or draft status, and that the
  branch is up to date with `main` (use the "Update branch" button). If the **Auto-merge** job
  failed with "Could not enable auto-merge", run `scripts/setup-github.sh --check`.
- **Workflows didn't run on `main` after an auto-merge:** merges made with the built-in token
  don't trigger other workflows. Set an `AUTOMERGE_TOKEN` secret (see `automerge.yml`).
- **"Not pinned" or "PIN_ME" errors:** run `scripts/pin.sh` and commit the result.
