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
./gradlew assembleDebug               # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease             # app/build/outputs/apk/release/app-release.apk
```

The first build cross-compiles the client for each ABI (a few minutes each). Later builds
reuse it until the client sources change.

| Gradle property | Default | Meaning |
|---|---|---|
| `pm3.abis` | `arm64-v8a,armeabi-v7a` | ABIs to build the client for. Add `x86_64` for x86 emulators. |

Example: `./gradlew assembleDebug -Ppm3.abis=arm64-v8a` for a faster single-ABI build.

## Signing

Without configuration, release APKs are signed with the local debug key. That's fine for
sideloading onto your own phone, but updates only install over an APK signed with the same key.
To use your own key, set the variables from `.env.example` in your shell (never commit them or
the keystore):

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
| `apk.yml` | Build APK | Release APK for arm64 + armv7, uploaded as the `pm5-app-apk` artifact; on a `v*` tag also published as a GitHub release |
