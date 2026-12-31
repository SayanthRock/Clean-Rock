# Clean Rock

Real phone cleaning app for Android, made by **Sayanth Rock**.

## What really works
- **Clean up screen:** Junk files detected ring with the real safe-to-clean total and a Clean button
- **Safe to Clean:** Cache Junk per app (icon, size, System Cache detail, checkboxes),
  Installation packages (real APK label/version/size, checkboxes), temp & thumbnails —
  group expand/collapse, selected/total, sticky Clear button; ticked files are deleted after
  confirmation and ticked app cache goes through the guided clear (root one-tap in Apps)
- **Storage screen:** used/total with a segmented bar and real categories — Apps, Images,
  Videos, Audio, Documents, APKs, Archives, Recently deleted, Other files, Other user data,
  System and Other (measured or calculated remainder, labelled honestly)
- Storage overview with real used/free percentages, all storage volumes (SD card too)
- Percentages everywhere real: storage, RAM, cache share, junk share, category breakdown
- Top storage apps (all time) and top apps today, with real sizes and percentages
- **Clear cache automatically (default, one tap on Home/Apps):** the phone itself
  opens each app (largest cache first), goes to Storage, taps Clear cache, then the
  next app — scrolling when the label is below the fold, verifying the cache really
  dropped. Needs Shizuku (free, no root; one Start + Allow step, shown in-app) or
  root. Stop / Pause / Skip app stay in the ongoing notification and in-app;
  excluded apps are skipped, a stopped run can be resumed, progress + real freed
  size are shown. Only exact "Clear cache" is tapped, never Clear storage/data
- **Quick trim:** own cache + safe junk instantly, and every app's cache through
  root or Shizuku (`pm trim-caches` in the shell process) when ready
- **Clear all app cache easily inside Clean Rock:**
  - Root/Shizuku: one tap, Android's own `pm trim-caches`
  - No root/Shizuku, guided: Clean Rock opens each app, you tap Storage → Clear cache,
    it measures the real freed size and opens the next app
- Storage clean options: junk, APK files, temp/log, thumbnails, large files (50 MB+),
  duplicates (full-file hash, first copy kept), empty folders — search + filters,
  you select, you confirm
- Real per-app cache/data/app sizes (Usage access), search and sort
- **Real performance boost, no fake RAM boost:** storage/RAM/cache/battery/uptime check,
  boost clean, unused apps (90+ days) with uninstall, software update and battery settings
- **Automatic system clear (priority, top of Home):** one switch + Clean system now;
  daily/weekly schedule at your chosen time; own cache +
  safe junk, root/Shizuku trim of all app caches when ready, notification with real freed size
- Image cleaning: screenshots, WhatsApp/camera/download images, large (5 MB+) and old (1 year+) images with thumbnails and percentages
- RAM free (real only): stops background processes, measured before/after, no fake boost numbers
- Home-screen widget: real storage % used and free space
- Newest Material 3 UI: gradient hero with real quick stats, floating pill navigation,
  large rounded cards, animated storage ring and tab transitions, dynamic colour
- Theme: System / Light / Dark, dynamic colour, proper scaling

## Honest limits
- Android does not let a normal app clear another app's cache directly. No honest app can.
  Clean Rock's real automatic routes are root and Shizuku (shell `pm trim-caches`,
  plus shell auto-touch); otherwise the guided queue.
  (1.1.0 had an accessibility auto-tap helper; Google Play Protect blocked installing it,
  so it was removed completely and is not coming back — no screen-reading permission at all.
  Auto-touch now goes through root/Shizuku shell, which installs cleanly.)
- RAM "boosters" are fake; Clean Rock shows real RAM and does not kill apps.
- Auto clean never deletes APK, large or duplicate files, and without root/Shizuku it cannot
  clear other apps' cache in the background.

## Build
JDK 17 + Android SDK 35, Gradle 8.9: `gradle assembleRelease`
Release APK is debug-signed for testing; add a real keystore before publishing.

License: Apache-2.0. Copyright 2026 Sayanth Rock.
