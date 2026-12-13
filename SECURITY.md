# Security policy

Related documentation: [README](README.md) · [CONTRIBUTING](CONTRIBUTING.md)

## Reporting a vulnerability

Please **don't open a public issue.** Report privately through GitHub:
**[Security → Report a vulnerability](https://github.com/__OWNER__/__REPO__/security/advisories/new)**.

Include what you found, how to reproduce it, and what an attacker could do with it.
You'll get an acknowledgement as soon as possible, and a fix or mitigation plan once
the report is confirmed. Credit is given in the advisory unless you'd rather stay anonymous.

## Supported versions

Only the latest release (or the default branch, if there are no releases) gets security fixes.

## Known issues

| Issue | Impact | Status | Tracking |
|---|---|---|---|
| _None known_ | | | |

## If a token or secret leaks

Rotating the secret is what matters. Removing it from git history comes after, and is optional.

1. **Revoke or rotate it at the provider immediately.** Assume it's already been copied.
2. **Store the new value** in the right environment, piped in over stdin rather than as a
   command argument: `gh secret set NAME --env production < new-value.txt`, then delete that file.
3. **Redeploy** anything that used the old value.
4. **Check the provider's audit logs** for use of the old secret between the leak and the rotation.
5. **Find out how it leaked** (commit, log, screenshot, CI output) and close that path.
   Add a gitleaks rule in `.gitleaks.toml` if the default rules missed it.
6. **Optionally scrub history** (e.g. `git filter-repo`) once rotation is done.
7. **Record it** in the table above, or in a private security advisory if users are affected.
