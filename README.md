<img src="docs/icon.svg" alt="" width="64" height="64" align="left">

<p align="right">
  <a href="https://github.com/__OWNER__/__REPO__/actions/workflows/ci.yml"><img src="https://github.com/__OWNER__/__REPO__/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
</p>

# __PROJECT_NAME__

__DESCRIPTION__

<br clear="left">

[Security](SECURITY.md) · [Contributing](CONTRIBUTING.md) · [License](#license)
<!-- Add links to Privacy, Terms, the public site and any plain-language guides if the project has them. -->

## Features

| Feature | Who can use it | Status |
|---|---|---|
| _Example feature_ | Everyone | Planned |

## Layout

```text
.github/            workflows, ruleset, issue/PR templates, Dependabot, CI tool pins
docs/               documentation and assets
scripts/check.sh    project checks (run by CI as "Checks")
scripts/pin.sh      pins actions, CI tools and pre-commit hooks
scripts/setup-github.sh   one-time GitHub repo setup
```

## First-time setup

1. Clone the repo: `git clone https://github.com/__OWNER__/__REPO__.git`
2. Install the commit hooks: `pipx install pre-commit && pre-commit install`
3. Copy the settings file and fill it in: `cp .env.example .env`
4. _Add project-specific steps here._

## Day-to-day workflow

Issue → branch `<issue>-slug` → PR with `Closes #<issue>` → checks pass → squash auto-merge.
Details in [CONTRIBUTING.md](CONTRIBUTING.md).

## Secrets

| Name | Stored in | Used for |
|---|---|---|
| `AUTOMERGE_TOKEN` _(optional)_ | Repository secret | Lets auto-merges trigger workflows on `main` |
| _Example_ | `production` environment | _What it's for_ |

## Local development

```sh
scripts/check.sh   # same checks as CI
```

_Add how to run, build and test the project here._

## License

__LICENSE_LINE__
