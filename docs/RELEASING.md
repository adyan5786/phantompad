# Releasing PhantomPad

This guide covers Android release signing, version bumping, and building release artifacts for both Android and Windows.

## 1. Generate the Android Release Keystore (one time)

Store the keystore **outside the repository** (for example, `C:\secure\phantompad\phantompad-release.jks`). Never commit any `.jks`, `.keystore`, or `keystore.properties` file.

```powershell
New-Item -ItemType Directory -Path 'C:\secure\phantompad' -Force | Out-Null
keytool -genkeypair `
  -v `
  -keystore 'C:\secure\phantompad\phantompad-release.jks' `
  -storetype PKCS12 `
  -alias phantompad `
  -keyalg RSA `
  -keysize 4096 `
  -validity 10000
```

> **CRITICAL — Backup Warning:**
> If you lose the release keystore **or** its passwords, you **cannot** publish updates that install over existing installs of PhantomPad. Users would have to uninstall and lose their paired keys and saved layouts.
> Back up the `.jks` file and passwords immediately to **two separate offline/encrypted locations** (for example, a password manager attachment and an encrypted USB drive).

## 2. Configure Local Signing (`android/keystore.properties`)

1. Copy `android/keystore.properties.example` to `android/keystore.properties` (already gitignored).
2. Fill in `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`:

```properties
storeFile=C:/secure/phantompad/phantompad-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=phantompad
keyPassword=YOUR_KEY_PASSWORD
```

When `android/keystore.properties` is absent (and the `PHANTOMPAD_*` env vars are unset), local `./gradlew :app:assembleRelease` still succeeds with an **unsigned** APK and prints a clear log line. Passing `-PrequireReleaseSigning=true` fails loudly if signing credentials or the keystore file are missing.

## 3. GitHub Actions Secrets (for CI releases)

Add these repository secrets under **Settings -> Secrets and variables -> Actions**:

| Secret name | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Single-line base64 encoding of the `.jks` file |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password (`storePassword`) |
| `ANDROID_KEY_ALIAS` | Key alias (`keyAlias`, e.g., `phantompad`) |
| `ANDROID_KEY_PASSWORD` | Key password (`keyPassword`) |

Generate the single-line base64 string in PowerShell (no line wraps):

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes('C:\secure\phantompad\phantompad-release.jks')) | Set-Clipboard
```

At runtime, CI decodes `ANDROID_KEYSTORE_BASE64` to a temp file and passes:
- `PHANTOMPAD_STORE_FILE`
- `PHANTOMPAD_STORE_PASSWORD`
- `PHANTOMPAD_KEY_ALIAS`
- `PHANTOMPAD_KEY_PASSWORD`

along with `-PrequireReleaseSigning=true`.

The release workflow (`.github/workflows/release.yml`) triggers only on tag pushes matching `v*`, verifies the tag matches `VERSION`, stages `PhantomPad-Setup-<version>.exe`, signed `app-release.apk`, and `SHA256SUMS.txt`, marks `alpha`/`beta` tags as prereleases, and extracts release notes from `CHANGELOG.md` headings (`## [<version>]`, `## <version>`, or `## v<version>`).

## 4. Bump `VERSION` (Single Source of Truth)

Both Android (`versionName` and `versionCode = major * 10000 + minor * 100 + patch`, ignoring any `-prerelease` suffix) and Windows (`Directory.Build.props` / `publish-windows.ps1`) read the root `VERSION` file.

Update `VERSION` before tagging a release (for example, `0.11.0-beta.1` -> `1.0.0`).

## 5. Build and Verify Release Artifacts

Run from the repository root:

```powershell
# Android (runs :core:test, R8-shrunk :app:assembleRelease, apksigner verify, prints size & SHA-256)
.\scripts\build-android-release.ps1 -RequireSigned

# Windows (publishes self-contained win-x64 app, verifies ViGEmBus, builds Inno Setup installer)
.\scripts\publish-windows.ps1
```

Without `-RequireSigned` (and without `android/keystore.properties` or `PHANTOMPAD_*` env vars), `build-android-release.ps1` builds an unsigned APK, skips `apksigner verify` with a warning, and still prints the APK size and SHA-256.
