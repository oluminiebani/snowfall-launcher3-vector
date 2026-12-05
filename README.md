# Snowfall Launcher3 (Vector / LSPosed)

Simple LSPosed/Vector module that adds a clean snowfall overlay to Launcher3 desktop.

## Behavior
- Only falling snowflakes (small white circles, different sizes, light transparency).
- Smooth downward motion with gentle side-to-side sway.
- No accumulation/drifts/piles.
- When a flake reaches the bottom edge, it fades out and respawns at the top with a new random X position.
- Finger movement lightly scatters nearby flakes (non-blocking, no touch interception).

## Build
Built by GitHub Actions (`.github/workflows/build.yml`).

## Install / Activate
1. Install APK.
2. Enable module in Vector / LSPosed.
3. Scope: `com.android.launcher3` (and `com.google.android.apps.nexuslauncher` if present).
4. Force stop launcher.

## Logs
```bash
adb logcat -s SnowfallHook
```
