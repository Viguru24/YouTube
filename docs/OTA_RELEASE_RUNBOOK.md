# Vixz Android APK Build & OTA Release Runbook

> **READ THIS FIRST.** Never tell the user you cannot build an Android APK because this Windows laptop lacks Java/JDK or the Android SDK. **Android builds run remotely on VPS `ra` over SSH.**

## 1. Where Builds & OTA Live
- **Build Host (SSH):** `ssh ra` (Tailscale IP `100.74.188.94`, user `viguru`, passwordless `sudo` available)
- **JDK:** `/usr/bin/java` (OpenJDK 21)
- **Android SDK:** `~/android-sdk` (`/home/viguru/android-sdk`)
- **Build Workspace:** `~/youtube-build` (`/home/viguru/youtube-build`)
- **Signing Keystore:** `~/debug.keystore` (`/home/viguru/debug.keystore`) — **MUST** be copied into `~/youtube-build/debug.keystore` so the signature matches installed APKs (otherwise Android rejects the OTA upgrade).
- **OTA Update Directory (on `ra`):** `/opt/kintracker-sync/updates/youtube/` (owner `ra-sync:ra-sync`)
  - Live APK: `/opt/kintracker-sync/updates/youtube/app-latest.apk`
  - Metadata: `/opt/kintracker-sync/updates/youtube/version.json`
  - Backups: `/opt/kintracker-sync/updates/youtube/backups/`
- **Public OTA URL:** `https://api.cosmowhisper.com/updates/youtube/` (proxied by Nginx from `127.0.0.1:3000`)
- **GitHub Actions Fallback:** `.github/workflows/android-ota-build.yml` (workflow_dispatch; requires repo secrets `OTA_ADMIN_KEY` and `ANDROID_DEBUG_KEYSTORE_B64`).

## 2. Exact Step-by-Step Release Process

### Step 1: Bump `versionCode` in `app/build.gradle.kts`
- Read the current live version from `https://api.cosmowhisper.com/updates/youtube/version.json?token=81e5632c_pin_group` (or `ssh ra "cat /opt/kintracker-sync/updates/youtube/version.json"`).
- Increment `versionCode` by `+1` in local `app/build.gradle.kts` (e.g., `65` -> `66`). Keep `versionName` updated as needed.

### Step 2: Sync Modified Files to `ra:~/youtube-build/`
Copy every modified source/asset/Gradle file with `scp`, for example:
```powershell
scp app/build.gradle.kts ra:~/youtube-build/app/build.gradle.kts
scp <path/to/changed/file> ra:~/youtube-build/<path/to/changed/file>
```
> Always verify `~/youtube-build/app/src/main/assets/default_subscriptions.json` is `[]` and `VpsSyncManager.kt` has NO hardcoded personal VPS URL, API key, or default-ON sync before building a public/shared release.

### Step 3: Build the Debug APK on `ra`
```powershell
ssh ra "cd ~/youtube-build && cp ~/debug.keystore ./debug.keystore && chmod +x gradlew && export ANDROID_HOME=~/android-sdk && export ANDROID_SDK_ROOT=~/android-sdk && rm -rf app/build/outputs/apk/debug && ./gradlew assembleDebug --no-daemon && ls -lh app/build/outputs/apk/debug/*.apk"
```
- The built APK will be at `~/youtube-build/app/build/outputs/apk/debug/Vixz-YouTube-Player-v<versionName>.apk`.

### Step 4: Back Up Previous Release & Publish to OTA on `ra`
```powershell
ssh ra '
  set -e
  OTA_DIR="/opt/kintracker-sync/updates/youtube"
  APK_SRC=$(find ~/youtube-build/app/build/outputs/apk/debug -maxdepth 1 -name "*.apk" -type f | head -n 1)
  TS=$(date +%s)
  sudo mkdir -p "$OTA_DIR/backups"
  [ -f "$OTA_DIR/app-latest.apk" ] && sudo cp "$OTA_DIR/app-latest.apk" "$OTA_DIR/backups/app-backup-$TS.apk"
  [ -f "$OTA_DIR/version.json" ] && sudo cp "$OTA_DIR/version.json" "$OTA_DIR/backups/version-backup-$TS.json"
  sudo cp "$APK_SRC" "$OTA_DIR/app-latest.apk"
  sudo chown ra-sync:ra-sync "$OTA_DIR/app-latest.apk"
  sudo chmod 644 "$OTA_DIR/app-latest.apk"
'
```
Then write the updated `version.json` with the matching `versionCode`, `versionName`, `apkUrl`, `releaseNotes`, and `publishedAt` (epoch ms), owned by `ra-sync:ra-sync` (`chmod 644`).

### Step 5: Verify Live OTA Endpoint
```powershell
Invoke-RestMethod -Uri "https://api.cosmowhisper.com/updates/youtube/version.json?token=81e5632c_pin_group" -TimeoutSec 10 | ConvertTo-Json
```
Confirm `versionCode` matches the new build and `Content-Length` of `app-latest.apk` matches the built APK size.

### Step 6: Commit & Push Code Changes (Only When Requested)
Commit the updated source files and bumped `app/build.gradle.kts` to GitHub (`main`).

### Step 7: Optional USB Install on Connected Device (Only When Requested)
- ADB path on this laptop: `$env:LOCALAPPDATA\Microsoft\WinGet\Packages\Google.PlatformTools_Microsoft.Winget.Source_8wekyb3d8bbwe\platform-tools\adb.exe`
- Note: On Windows, keep `adb nodaemon server` running as a daemon if the authorization prompt disappears between shells.
- Pull APK from `ra` with `scp` and install with `adb install -r <apk>`.
- To wipe an app cleanly without triggering auto-sync on older APKs, run `adb shell pm clear com.aistudio.youtubeplayer.vixz` and relaunch.
