# Clean Rock

Real phone cleaning app for Android, made by **Sayanth Rock**.

## What really works
- Storage overview with real used/free percentage
- Clear Clean Rock's own cache
- Junk scan: APK files, temp/log files, thumbnails (you select, you confirm)
- Large files (50 MB+) review
- Duplicate files review (size + hash check, first copy kept)
- Real per-app cache sizes (Usage access), tap opens App info to clear
- Root: `pm trim-caches` clears all app caches (rooted phones only)
- Auto clean schedule (daily/weekly, 3 AM): own cache + safe junk only, with notification
- Theme: System / Light / Dark, dynamic colour, proper scaling

## Honest limits
- Android does not let a normal app clear another app's cache. No honest app can.
  Use App info per app, or root trim-caches.
- Shizuku alone does not give a cache-clear API for other apps.
- RAM "boosters" are fake; Clean Rock shows real RAM and does not kill apps.
- Auto clean never deletes APK, large or duplicate files.

## Build
JDK 17 + Android SDK 35, Gradle 8.9: `gradle assembleRelease`
Release APK is debug-signed for testing; add a real keystore before publishing.

License: Apache-2.0. Copyright 2026 Sayanth Rock.
