# Snowfall Launcher3 (Vector / LSPosed)

LSPosed/Vector module that adds soft snowfall to the Launcher3 desktop (crDroid 12 / AOSP 16 target).

## Features
- Soft snowfall on Launcher3 desktop: many small white flakes of different sizes, smoothly falling.
- Snow accumulates as light drifts on background, on top of widgets, on top of the Google/QSB bar, and on the dock bar (with thickness limits).
- Swipe erases snow where the finger passes.
- When swiping launcher pages, widget snowdrifts are refreshed to match the active page.
- **1st shake:** accumulated snow on widgets/Google bar/background breaks loose and, together with falling flakes, pours to the side the phone is tilted.
- **2nd shake:** snow does **not** return upward; it falls down to the dock/bottom, then normal snowfall resumes and accumulates again.
- No hook-time UI tree scans on normal `onResume` (surfaces are refreshed on attach/page change/touch-driven updates).

## Build (GitHub Actions)
This repo is built by GitHub Actions workflow (`.github/workflows/build.yml`) using `gradle/actions/setup-gradle` and Android SDK setup on the runner. No Gradle wrapper JAR is committed.

## Install / Activate
1. Download APK artifact from Actions (`snowfall-launcher3-debug`).
2. Install APK on device.
3. In Vector / LSPosed Manager enable module **Snowfall Launcher3**.
4. Scope: `com.android.launcher3` (and `com.google.android.apps.nexuslauncher` if present).
5. Force stop launcher and reopen home screen.

## Logs
```bash
adb logcat -s SnowfallHook
```

Expected messages include module load, `SnowView attached to decor`, shake detection, mode switches (`BLOW` / `NORMAL`).

## Notes
- Package: `com.snowfall.launcher`
- Hook entry: `com.snowfall.launcher.SnowfallHook`
- Uses Xposed API 82 (`compileOnly`).
