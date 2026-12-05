# Snowfall Launcher3 (Vector / LSPosed)

Simple LSPosed/Vector module that adds snowfall to the Launcher3 desktop (crDroid 12 / AOSP 16 target).

## Behavior (current simplified version)
- Snow (small white dots/circles of different sizes) falls **only downward**.
- Snow accumulates **only at the bottom** as a drift under/near the dock bar area (with a height limit).
- Swipe/finger movement erases snow where the finger passes:
  - clears/lowers bottom drift in touched area
  - removes nearby falling flakes in finger radius
- No shake/tilt logic, no widget/QSB accumulation.

## How touch erase is implemented
- Hooks `dispatchTouchEvent` on Launcher Activity and also on launcher classes (including `BaseDragLayer`) as a fallback.
- Touch coordinates are converted to overlay-local coordinates and used to wipe the bottom snow pile and nearby flakes on `ACTION_DOWN/ACTION_MOVE`.
- Touch is never consumed; launcher gestures continue to work.

## Build (GitHub Actions)
Built by `.github/workflows/build.yml` on GitHub Actions (no local Gradle/SDK build required).

## Install / Activate
1. Download artifact `snowfall-launcher3-debug` from Actions.
2. Install APK.
3. Enable module in Vector / LSPosed.
4. Scope: `com.android.launcher3` (and `com.google.android.apps.nexuslauncher` if present).
5. Force stop launcher and reopen home screen.

## Logs
```bash
adb logcat -s SnowfallHook
```
