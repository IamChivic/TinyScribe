# Contributing to TinyScribe

Thank you for helping improve TinyScribe — a free, privacy-first, offline Speech-to-Text app for Android powered by the TinyASR architecture.

## Ground Rules
- **Offline-first & private**: Do not add analytics, ad SDKs, mandatory accounts, or cloud transcription APIs.
- **No fabricated data**: Never mock transcription results or invent word timestamps. SRT/VTT exports must stay disabled unless genuine segment timestamps are emitted by the recognition engine.
- **Minimal permissions**: Do not add broad storage permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_AUDIO`). Use Android's Storage Access Framework (SAF).
- **Accessibility & Material 3**: Keep interactive touch targets at least `48.dp` and provide meaningful `contentDescription` labels.

## Local Development

### Prerequisites
- Android Studio with JDK 21+
- Android SDK (compileSdk / targetSdk 37, minSdk 24)
- *(Optional, for native TinyASR)* Rust (`rustc`, `cargo-ndk`) and Android NDK — see [`docs/TINYASR_INTEGRATION.md`](docs/TINYASR_INTEGRATION.md)

### Build & Test
```bash
./gradlew assembleDebug
./gradlew :app:testDebugUnitTest
```

If `debug.keystore` is missing locally, generate one:
```bash
keytool -genkeypair -v \
  -keystore debug.keystore \
  -storepass android \
  -alias androiddebugkey \
  -keypass android \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Android Debug,O=Android,C=US"
```

## Cutting a Release

1. Update `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Commit and push to your default branch.
3. Push a version tag (e.g. `v1.0.0`) — or manually run the **Release Android App** workflow from the **Actions** tab on GitHub:
   ```bash
   git tag v1.0.0
   git push origin v1.0.0
   ```

### Optional: Signed Release APKs in GitHub Actions
To publish a release-signed APK (recommended for public installs & updates), add these repository secrets under **Settings → Secrets and variables → Actions**:

| Secret | Description |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | Base64-encoded contents of your upload keystore (`.jks`) |
| `RELEASE_STORE_PASSWORD` | Keystore password |
| `RELEASE_KEY_PASSWORD` | Key password (alias must be `upload` to match `app/build.gradle.kts`) |

Without those secrets, the release workflow automatically falls back to building and publishing a `debug`-signed APK so you can test the release pipeline right away.

## Submitting Pull Requests
- Keep PRs focused and small.
- Run `./gradlew :app:testDebugUnitTest` before opening a PR.
- Add unit or Robolectric tests for changes to audio processing, downloads, or export formats.
