# Clean Rock

Real phone cleaning app for Android, made by **Sayanth Rock**.

## What really works
- Storage overview with real used/free percentages, all storage volumes (SD card too)
- Percentages everywhere real: storage, RAM, cache share, junk share, category breakdown
- Top storage apps (all time) and top apps today, with real sizes and percentages
- **Clear all app cache easily inside Clean Rock:**
  - Root: one tap, Android's own `pm trim-caches`
  - No root, auto: optional accessibility helper taps Storage → Clear cache for each app
    (exact "Clear cache" only, never Clear storage/data, only while cleaning runs)
  - No root, guided: Clean Rock opens each app, you tap, it measures real freed size
- Storage clean options: junk, APK files, temp/log, thumbnails, large files (50 MB+),
  duplicates (full-file hash, first copy kept), empty folders — search + filters,
  you select, you confirm
- Real per-app cache/data/app sizes (Usage access), search and sort
- **Real performance boost, no fake RAM boost:** storage/RAM/cache/battery/uptime check,
  boost clean, unused apps (90+ days) with uninstall, software update and battery settings
- **Automatic cache cleaning schedule:** daily/weekly at your chosen time; own cache +
  safe junk, root trim of all app caches on rooted phones, notification with real freed size
- Image cleaning: screenshots, WhatsApp/camera/download images, large (5 MB+) and old (1 year+) images with thumbnails and percentages
- RAM free (real only): stops background processes, measured before/after, no fake boost numbers
- Home-screen widget: real storage % used and free space
- Theme: System / Light / Dark, dynamic colour, proper scaling

## Honest limits
- Android does not let a normal app clear another app's cache directly. No honest app can.
  Clean Rock's real routes are root, the guided queue, and the optional helper that taps
  the system's own Clear cache button for you.
- Shizuku alone does not give a cache-clear API for other apps on stock Android.
- RAM "boosters" are fake; Clean Rock shows real RAM and does not kill apps.
- Auto clean never deletes APK, large or duplicate files, and without root it cannot
  clear other apps' cache in the background.

## Build
JDK 17 + Android SDK 35, Gradle 8.9: `gradle assembleRelease`
Release APK is debug-signed for testing; add a real keystore before publishing.

License: Apache-2.0. Copyright 2026 Sayanth Rock.
