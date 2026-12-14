# Building

Related documentation: [README](../README.md) · [Architecture](architecture.md) · [Testing](testing.md)

## Requirements

| Tool | Version | Notes |
|---|---|---|
| JDK | 17 | `JAVA_HOME` must point to it |
| Android SDK | platform `android-36`, build-tools 36 | |
| Android NDK | `28.2.13676358` | pinned in `app/build.gradle.kts` (`ndkVersion`) |
| CMake | 3.22+ from the SDK (`cmake;3.31.6` tested) | the build script picks the newest one in the SDK |
| git, make, awk, a host C compiler | any | client deps build with `make`; the contract test uses `cc` |

### macOS (Homebrew)

```sh
brew install openjdk@17
brew install --cask android-commandlinetools
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
SDK="$HOME/Library/Android/sdk"
sdkmanager --sdk_root="$SDK" "platform-tools" "platforms;android-36" "build-tools;36.0.0" \
  "ndk;28.2.13676358" "cmake;3.31.6"
echo "sdk.dir=$SDK" > local.properties
```

### Linux / CI

GitHub's `ubuntu-latest` image already has JDK 17 and the SDK. Gradle installs the pinned NDK
on first use.

## Build

```sh
git submodule update --init           # third_party/proxmark3
./gradlew assembleDebug               # app/build/outputs/apk/debug/PM5-debug.apk
./gradlew assembleRelease             # app/build/outputs/apk/release/PM5-release.apk
```

The first build cross-compiles the client for each ABI (a few minutes each). Later builds
reuse it until the client sources change.

| Gradle property | Default | Meaning |
|---|---|---|
| `pm3.abis` | `arm64-v8a,armeabi-v7a` | ABIs to build the client for. Add `x86_64` for x86 emulators. |

Example: `./gradlew assembleDebug -Ppm3.abis=arm64-v8a` for a faster single-ABI build.

## Versioning

The app version is set in one place: `app.version` in `gradle.properties`, as
`MAJOR.MINOR.PATCH` ([Semantic Versioning](https://semver.org)):

| Bump | When |
|---|---|
| MAJOR | A change that breaks something users rely on: dropping an Android version, a transport or a feature |
| MINOR | New features, a newer bundled proxmark3 client |
| PATCH | Bug fixes only |

`versionName` is `app.version`, and `versionCode` is `MAJOR*10000 + MINOR*100 + PATCH`
(1.0.0 → 10000, 1.2.3 → 10203), so every release has a higher code than the one before. MINOR
and PATCH must stay below 100. The release workflow refuses a tag that doesn't match
`app.version`, a version that is not newer than the latest release, a changed `applicationId`,
and a missing or debug signing key. Any of these would stop the APK from installing as an
update over an existing install. How to cut a release: [CONTRIBUTING.md](../CONTRIBUTING.md#releasing).

## Signing

Android only installs an update over an installed app if both APKs are signed with the **same
key**. Release APKs from CI are signed with the project's release key, which is stored in the
repository secrets. Tag builds fail without it, so a release can never be debug-signed by
accident. PR and `main` builds use the release key when the secrets are available, and a
throw-away debug key otherwise (fine for testing, but such an APK cannot update a release).

### Creating the release key (once)

Run this on your own computer, not in CI. Keep the keystore file and its password in a password
manager or another safe place: **if the key is lost, no future release can update installed
apps**, and users would have to uninstall and lose their data.

```sh
keytool -genkeypair -v -keystore ~/pm5-release.jks -alias pm5 \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=PM5"
```

On macOS, if this fails with "Unable to locate a Java Runtime", the Homebrew JDK is not on
your `PATH` (it is keg-only). Run it as `/opt/homebrew/opt/openjdk@17/bin/keytool …` instead.

`keytool` asks for a password. The keystore is PKCS12, so the key password is the same as the
keystore password. Then store it as repository secrets with the GitHub CLI. `gh` prompts for
each password, so it never appears in your shell history:

```sh
test -s ~/pm5-release.jks && base64 -i ~/pm5-release.jks | gh secret set PM5_KEYSTORE_BASE64 -R Lazaraus-light/PM5-app
gh secret set PM5_KEY_ALIAS -R Lazaraus-light/PM5-app --body pm5
gh secret set PM5_KEYSTORE_PASSWORD -R Lazaraus-light/PM5-app   # paste the password
gh secret set PM5_KEY_PASSWORD -R Lazaraus-light/PM5-app        # same password again
```

Show the certificate fingerprint. It is public, and every release's notes print it, so users
can check an APK with `apksigner verify --print-certs PM5-<version>.apk`:

```sh
keytool -list -v -keystore ~/pm5-release.jks -alias pm5 | grep SHA256   # same full path on macOS if needed
```

### Signing locally

To sign a local release build with the same key, set the variables from `.env.example` in your
shell (never commit them or the keystore):

```sh
export PM5_KEYSTORE=/absolute/path/to/pm5-release.jks PM5_KEY_ALIAS=pm5
read -rs PM5_KEYSTORE_PASSWORD; export PM5_KEYSTORE_PASSWORD
read -rs PM5_KEY_PASSWORD; export PM5_KEY_PASSWORD
./gradlew assembleRelease
```

## Updating the proxmark3 client

The client must match the firmware on your Proxmark5.

```sh
cd third_party/proxmark3 && git fetch && git checkout <commit-or-tag> && cd -
./gradlew testDebugUnitTest           # UpstreamContractTest flags PM5/BWM protocol changes
./gradlew assembleDebug
git add third_party/proxmark3 && git commit -m "Bump proxmark3 client to <version>"
```

Then flash the PM5 with firmware built from the same commit, and run the
[hardware checklist](hardware-test-checklist.md).

## CI

| Workflow | Job | What it does |
|---|---|---|
| `ci.yml` | **Checks** (required) | `scripts/check.sh`: script syntax, unit + contract tests, lint, arm64 debug APK |
| `apk.yml` | Build APK | Release APK for arm64 + armv7, signed with the release key, uploaded as the `pm5-apk` artifact (`PM5-<version>-dev.<sha>.apk`). On a `v<app.version>` tag it is published as `PM5-<version>.apk` in a GitHub release, with its SHA-256 and the signing certificate fingerprint in the notes |
