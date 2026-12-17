# LarpCode Android (proot + Bun ARM64)

Android host app (`targetSdk 28`) modeled after `antigravity-android`, designed to run `LarpCode-1.0.2` via `proot` + `bun` (`linux-arm64`) inside a Foreground Service (`LarpCodeService`) with a WebView UI (`MainActivity`).

## Build APK via GitHub Actions

1. Push this directory to a GitHub repository.
2. Open the **Actions** tab on GitHub and run **Build LarpCode Android APK** (or push to `main`).
3. Download `larpcode-android-debug-apk` from the workflow artifacts.
