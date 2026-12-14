# Security policy

Related documentation: [README](README.md) · [CONTRIBUTING](CONTRIBUTING.md)

## Reporting a vulnerability

Please **don't open a public issue.** Report privately through GitHub:
**[Security → Report a vulnerability](https://github.com/Lazaraus-light/PM5-app/security/advisories/new)**.

Include what you found, how to reproduce it, and what an attacker could do with it.
You'll get an acknowledgement as soon as possible, and a fix or mitigation plan once
the report is confirmed. Credit is given in the advisory unless you'd rather stay anonymous.

## Supported versions

Only the latest release (or the default branch, if there are no releases) gets security fixes.

## Known issues

| Issue | Impact | Status | Tracking |
|---|---|---|---|
| BWM BLE pairing is off by default (upstream firmware), so anyone in range can connect to the PM5 | Unauthorised use of the Proxmark nearby | The first-start pairing guide turns it on with a random passkey (`pm5 bwm ble pairing --on -k <passkey>`); skipping is possible but flagged as not recommended ([usage](docs/usage.md#first-start-the-pairing-guide)). The passkey is never stored by the app | Upstream default, mitigated in app |
| v0.1.0 was signed with a throw-away CI debug key | It cannot be updated in place: uninstall it before installing 1.0.0 or later | From 1.0.0, releases are signed with the project release key from repository secrets; tag builds fail without it, and the certificate fingerprint is in each release's notes ([building](docs/building.md#signing)) | Fixed in 1.0.0 |
| The bridge between the client and BLE is a local abstract socket | Other apps could try to connect to it | Name is random per connection and peers with another uid are rejected (`ClientBridge`) | Mitigated |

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
