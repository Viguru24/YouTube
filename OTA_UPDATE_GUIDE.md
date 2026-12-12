# Sovereign Over-The-Air (OTA) Updates Guide - YouTube for Android (Vixz)

This application receives Over-The-Air (OTA) APK updates directly from the self-hosted update server via [AppUpdateManager.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/data/AppUpdateManager.kt).

## Server Endpoints & Authentication
- **Base Host:** `https://api.cosmowhisper.com`
- **Primary Application Slug:** `youtube`
- **Stable Rollback Channel Slug:** `youtube-stable`
- **Metadata Endpoints:**
  - `GET https://api.cosmowhisper.com/updates/youtube/version.json`
  - `GET https://api.cosmowhisper.com/updates/youtube-stable/version.json`
- **Authentication:** Client requests include `x-group-token` + `x-app-id` headers and `?token=...` query parameter configured in [AppUpdateManager.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/data/AppUpdateManager.kt#L40-L128); uploads authenticate via the `x-admin-key` header in [publish-update.ps1](file:///e:/Documents/GitHub/Youtube/publish-update.ps1#L11-L158).
- **Upload Endpoint:** `POST https://api.cosmowhisper.com/updates/youtube/upload`
- **Live Stats & Global Status:** `GET https://api.cosmowhisper.com/updates/youtube/stats` and `GET https://api.cosmowhisper.com/updates/status`

## Monitoring Downloads (GitHub + Sovereign VPS OTA)
Use the in-repo stats checker [check-stats.ps1](file:///e:/Documents/GitHub/Youtube/check-stats.ps1):

```powershell
.\check-stats.ps1
```

This reconciles GitHub Releases download counts with the live OTA counter at `https://api.cosmowhisper.com/updates/youtube/stats`.

## In-App Update Mechanism
1. **Launch Check (`MainActivity`):** On initial composition (`LaunchedEffect(Unit)` in [MainActivity.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/MainActivity.kt#L393-L402)), after a `2000ms` delay, `AppUpdateManager(context, "youtube").checkForUpdates()` checks if a newer `versionCode` exists on the server. *(Note: `onResume()` runs `viewModel.triggerVpsSync()` for watch-history sync, not OTA update polling.)*
2. **Compose Update & Rollback Dialog:** [OtaUpdateDialog.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/components/OtaUpdateDialog.kt#L82-L406) renders a custom Compose `Dialog` displaying `"Install Update Now (v...)"` when an update is available, plus `"Go Back to Stable (v... • Build ...)"` if the `youtube-stable` channel hosts an older build.
3. **Manual Triggers:** Users can open the OTA dialog manually via:
   - The top-bar Rocket icon on [HomeScreen.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/screens/HomeScreen.kt#L737-L746) (`top_ota_update_btn`) and Profile menu -> **Check for Updates**.
   - The top-bar Rocket icon on [LibraryScreen.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/screens/LibraryScreen.kt#L74-L83) (`library_ota_update_btn`).
   - **Settings** -> top **🚀 Sovereign OTA Updates** banner or bottom **Sovereign Over-The-Air Updates** -> **Check for Updates Now** ([SettingsDialog.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/components/SettingsDialog.kt#L294-L322, L1562-L1587)).

## Publishing or Rolling Back a Release
From PowerShell in `e:\Documents\GitHub\Youtube` (or via [PUBLISH_UPDATE.bat](file:///e:/Documents/GitHub/Youtube/PUBLISH_UPDATE.bat) / [ROLLBACK_TO_STABLE.bat](file:///e:/Documents/GitHub/Youtube/ROLLBACK_TO_STABLE.bat)):

```powershell
# Standard publish: bumps versionCode in app/build.gradle.kts, runs .\gradlew.bat assembleDebug,
# mirrors to release/, and uploads APK + metadata
.\publish-update.ps1 -Notes "Your release notes"

# Optional flags supported by publish-update.ps1:
#   -InstallOnDevice    Install the freshly compiled APK over ADB
#   -MarkStable         Promote current release to release/stable/ and youtube-stable
#   -RollbackToStable   Bump versionCode and re-upload release/stable/Vixz-YouTube-Player-stable.apk
```

Under the hood, [publish-update.ps1](file:///e:/Documents/GitHub/Youtube/publish-update.ps1#L77-L158):
1. Increments `versionCode` in [app/build.gradle.kts](file:///e:/Documents/GitHub/Youtube/app/build.gradle.kts#L32).
2. Builds with `.\gradlew.bat assembleDebug`, outputting `Vixz-YouTube-Player-v${defaultConfig.versionName}.apk`.
3. Mirrors the APK to `release/Vixz-YouTube-Player-v<versionName>.apk` and `release/Vixz-YouTube-Player-latest.apk` and uploads it to `POST /updates/youtube/upload`.
