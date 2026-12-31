# Haier Ambilight Diagnostic 0.4 — low-load capture

This version keeps the most recent 160x90 frame and 138 RGB values in RAM while YouTube is running. It does not encode or write PNG files per frame. When the app returns and freezes capture, it writes one snapshot to app cache.

## Build
Open this folder in Android Studio, install SDK 35 if prompted, wait for Gradle sync, then Build > Build APK(s). Install the debug APK on the Haier TV. This is source code, not a prebuilt APK, and has not been compiled or tested on the physical TV.

## Test
1. Open the app and tap "Начать новый тест"; approve screen capture.
2. Press Home and play YouTube for 15–20 seconds.
3. Return to this app. It freezes capture and displays the saved last frame and zones.
4. Check whether YouTube remains smooth during capture.

This build reduces disk I/O and zone-sampling work, but MediaProjection still consumes CPU/memory bandwidth. If YouTube still stutters, stop capture and report it; we should reduce capture resolution/rate further or consider a different capture path.
