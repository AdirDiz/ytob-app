# Ytob

Personal Android app: m.youtube.com in a fullscreen WebView, Android 11+.

## Download

Every push to `main` builds a signed APK in GitHub Actions and publishes it as a release.
Latest build: https://github.com/AdirDiz/ytob-app/releases/latest/download/ytob.apk
(you must be signed in to GitHub, the repository is private).

All builds are signed with the same key (`keystore/ytob-release.jks`), so a new APK installs over the old one and keeps the login.

## Structure

- `MainActivity` hosts the WebView, fullscreen video and back button.
- `web/` holds WebView settings, the User-Agent fix for Google sign-in, URL routing and the WebView clients.
- `feature/` is the extension point for later stages: each feature implements `WebFeature` and is added in `FeatureRegistry.createDefault()`.
