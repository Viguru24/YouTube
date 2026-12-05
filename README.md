<div align="center">

# 🎬 Vixz — Ad-Free YouTube Client (Android & Windows Desktop)

**SponsorBlock Auto-Skip • Hardware Audio Muxing • 5-Zone Gestures • YouTube-Style Sort & Filters • Cross-Device Sync**

<br/>

[![Stars](https://img.shields.io/github/stars/Viguru24/YouTube?style=for-the-badge&color=FFD700&logo=github)](https://github.com/Viguru24/YouTube/stargazers)
[![License](https://img.shields.io/badge/License-MIT-blue?style=for-the-badge&logo=open-source-initiative&logoColor=white)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](app/build.gradle.kts)
[![Windows](https://img.shields.io/badge/Windows-.NET%209%20WPF-0078D6?style=for-the-badge&logo=windows&logoColor=white)](windows/VixzDesktop/VixzDesktop.csproj)
[![Obtainium](https://img.shields.io/badge/⚡%20Auto--Update-Obtainium-9C27B0?style=for-the-badge&logo=android&logoColor=white)](https://apps.obtainium.imranr.dev/add?r=https://github.com/Viguru24/YouTube)
[![Buy Me a Coffee](https://img.shields.io/badge/☕%20Buy%20Me%20a%20Coffee-PayPal-0070BA?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/Louisdezouza)

<br/>

### 🚀 Downloads & Artifacts

| Platform | Target / Format | Direct File / Link |
| :--- | :--- | :--- |
| 📱 **Android** | `APK (v2.2.3)` • Universal (`arm64`, `armv7`, `x86_64`) | [**Vixz-YouTube-Player-v2.2.3.apk**](release/Vixz-YouTube-Player-v2.2.3.apk) • [**Latest APK**](release/Vixz-YouTube-Player-latest.apk) |
| 🖥️ **Windows (Desktop App)** | `.NET 9 WPF + WebView2` | [**VixzDesktop-latest.msix**](release/VixzDesktop-latest.msix) • [**VixzDesktop.csproj**](windows/VixzDesktop/VixzDesktop.csproj) |
| 🖥️ **Windows (Portable EXE)** | Standalone x64 Executable | [**VixzDesktop-latest.exe**](release/VixzDesktop-latest.exe) |

<br/>

<p align="center">
  <a href="#-quick-install--build">📥 <b>Install & Build</b></a> •
  <a href="#-youtube-style-sorting--filtering">🔀 <b>Sort & Filters</b></a> •
  <a href="#-5-zone-smart-player-gestures">🎮 <b>Gestures</b></a> •
  <a href="docs/v2.2.2_performance_architecture.md">⚡ <b>Performance Docs</b></a> •
  <a href="docs/feed_architecture_report.md">📡 <b>Feed Pipeline</b></a> •
  <a href="OTA_UPDATE_GUIDE.md">🔄 <b>OTA Guide</b></a> •
  <a href="server/README.md">☁️ <b>Sync Server</b></a>
</p>

</div>

---

## 🆕 Recent Highlights (`v2.2.3`)

- 🔀 **Unified YouTube-Style Sorting & Filtering (Android & Windows Desktop):**
  - Sort any feed, search query, or subscribed channel by **Upload Date (Newest)**, **View Count (Most Popular)**, **Duration (Longest / Shortest)**, **Oldest First**, **Rating (Top Rated)**, or **Relevance / Recommended**.
  - Filter by **Upload Date** (`Any Time`, `Last Hour`, `Today`, `This Week`, `This Month`, `This Year`), **Length / Duration** (`< 4 min`, `4–20 min`, `> 20 min`), and **Content Type** (`All`, `Videos`, `Shorts`, `Live`), mapped directly to YouTube `sp` search parameters alongside local refinement ([HomeScreen.kt](app/src/main/java/com/example/ui/screens/HomeScreen.kt), [MainWindow.xaml](windows/VixzDesktop/MainWindow.xaml)).
- 🔄 **Sovereign Over-The-Air (OTA) Updates:**
  - Startup checks (`2000ms` delay in [MainActivity.kt](app/src/main/java/com/example/MainActivity.kt#L393-L402)) plus manual check buttons in Home, Library, and Settings open [OtaUpdateDialog.kt](app/src/main/java/com/example/ui/components/OtaUpdateDialog.kt), supporting one-tap updates and rollback to the `youtube-stable` channel ([OTA_UPDATE_GUIDE.md](OTA_UPDATE_GUIDE.md)).
- 🎬 **Native Stream Engine + Clean `m.youtube.com` Fallback:**
  - Plays direct streams natively in `ExoPlayer` (`NewPipeExtractor` + [BotGuardPoTokenProvider](app/src/main/java/com/example/data/remote/BotGuardPoTokenProvider.kt)) with hardware `MediaMuxer` offline downloads.
  - When a fallback is needed, [YouTubePlayerView.kt](app/src/main/java/com/example/ui/components/YouTubePlayerView.kt#L1037-L1180) and [ShortsPlayerView.kt](app/src/main/java/com/example/ui/components/ShortsPlayerView.kt#L620-L630) load `m.youtube.com`, strip chrome via `#vixz-clean-player-css`, run `skipAds()`, and provide **Retry Native Stream Engine** in [PlayerSettingsDropdown.kt](app/src/main/java/com/example/ui/components/player/PlayerSettingsDropdown.kt#L75-L85).
- ⚡ **Main-Thread Zero-Regex Performance:**
  - Feed filtering/sorting runs in `produceState` on `Dispatchers.Default` ([HomeScreen.kt](app/src/main/java/com/example/ui/screens/HomeScreen.kt#L1276)), with all regexes and foreign-language lookup tables precompiled in [YouTubeUtils.kt](app/src/main/java/com/example/util/YouTubeUtils.kt).

---

## 🔀 YouTube-Style Sorting & Filtering

Both **Vixz Android** and **Vixz Desktop** provide YouTube-parity discovery controls without duplicate or conflicting menus:

| Control | Options Supported | Implementation |
|---|---|---|
| **Sort By** | Upload Date (`Newest`), View Count (`Most Popular`), `Longest`, `Shortest`, `Oldest`, `Top Rated`, `Recommended` | [HomeScreen.kt](app/src/main/java/com/example/ui/screens/HomeScreen.kt) • [YouTubeService.cs](windows/VixzDesktop/Services/YouTubeService.cs) |
| **Upload Date** | `Any Time`, `Last Hour`, `Today`, `This Week`, `This Month`, `This Year` | [YouTubeLiveSearchService.kt](app/src/main/java/com/example/data/remote/YouTubeLiveSearchService.kt) |
| **Duration / Length** | `Any Duration`, `Under 4 min`, `4 - 20 min`, `Over 20 min` | [YouTubeViewModel.kt](app/src/main/java/com/example/ui/viewmodel/YouTubeViewModel.kt) |
| **Content Type** | `All`, `Videos`, `Shorts`, `Live` | [HomeScreen.kt](app/src/main/java/com/example/ui/screens/HomeScreen.kt) • [MainWindow.xaml](windows/VixzDesktop/MainWindow.xaml) |

---

## 🎮 5-Zone Smart Player Gestures

Implemented in [PlayerGestureModifier.kt](app/src/main/java/com/example/ui/components/player/PlayerGestureModifier.kt) (standard player) and [ShortsPlayerView.kt](app/src/main/java/com/example/ui/components/ShortsPlayerView.kt) (Shorts):

| Screen Area | Gesture | Action |
|---|---|---|
| **Left Edge (`0%–25%`)** | Vertical Drag (unzoomed) | ☀️ **Brightness Control** (`1%–100%`) |
| **Right Edge (`75%–100%`)** | Vertical Drag (unzoomed) | 🔊 **Media Volume Control** (`0%–100%`) |
| **Left Flank (`0%–38%`)** | Single / Repeated Tap | ⏪ **Rewind 10s** (stacks `-20s`, `-30s` within `600ms`) |
| **Right Flank (`62%–100%`)** | Single / Repeated Tap | ⏩ **Fast-Forward 10s** (stacks `+20s`, `+30s` within `600ms`) |
| **Center Zone (`38%–62%`)** | Single Tap (`220ms` debounce) | ⏯️ **Play / Pause** (or wakes controls if paused & hidden) |
| **Center Zone (`38%–62%`)** | Double-Tap (`<= 320ms`) | ⛶ **Reset Zoom** (if zoomed `> 1.02x`) or **Toggle Fullscreen** |
| **Anywhere (unzoomed)** | Horizontal Drag | 🔍 **Scrub / Seek** across `min(duration, 90s)` |
| **Anywhere** | 2-Finger Pinch | 🔍 **Pinch-to-Zoom (`1.0x–5.0x`) + 2D Pan** |
| **Shorts Player** | Vertical Drag Anywhere (`±35px`) | ⏭️ / ⏮️ **Next / Previous Short** (`±5s` on double-tap) |

See [docs/SURFACE_GESTURES.md](docs/SURFACE_GESTURES.md) for the full interaction matrix.

---

## 🖥️ Repository Subsystems

- **Android Client (`app/`):** Jetpack Compose UI (`minSdk = 24`, `targetSdk = 36`, `versionName = "2.2.3"`, `versionCode = 50`), Room SQLite persistence, Media3 `ExoPlayer`, Credential Manager / Firebase Auth, and cloud AI summarization via Gemini / Groq API keys ([AiSummarizerClient.kt](app/src/main/java/com/example/data/remote/AiSummarizerClient.kt)).
- **Windows Desktop Companion (`windows/VixzDesktop/`):** .NET 9 WPF desktop application built around `Microsoft.Web.WebView2`, `YoutubeExplode`, `yt-dlp` (via `python -m yt_dlp` in [DownloadService.cs](windows/VixzDesktop/Services/DownloadService.cs)), AI Copilot voice/TTS, SponsorBlock skipping, and floating PiP ([Launch_Vixz.bat](Launch_Vixz.bat)).
- **Cross-Device Sync Server (`server/`):** Zero-dependency Python HTTP + SQLite sync backend ([sync_server.py](server/sync_server.py), [server/README.md](server/README.md)).
- **Localization & Static Analysis Tooling:** Multi-language UI strings documented in [LOCALIZATION_TABLE.md](LOCALIZATION_TABLE.md) and the local CodePulse analysis API in [static-analysis-dashboard/backend/main.py](static-analysis-dashboard/backend/main.py).

---

## 📥 Quick Install & Build

### Android
- **Prebuilt APK:** Download [Vixz-YouTube-Player-v2.2.3.apk](release/Vixz-YouTube-Player-v2.2.3.apk) or track via [Obtainium](https://apps.obtainium.imranr.dev/add?r=https://github.com/Viguru24/YouTube).
- **Build from Source:**
  ```powershell
  .\gradlew.bat :app:assembleDebug
  ```

### Windows Desktop
```powershell
dotnet build windows\VixzDesktop\VixzDesktop.csproj
# Or run via Launch_Vixz.bat
```

---

## ☕ Support Vixz

If Vixz saves you time or removes ads from your daily YouTube viewing, you can buy me a coffee to support ongoing Android & Windows updates:

- **[Support via PayPal (`paypal.me/Louisdezouza`)](https://paypal.me/Louisdezouza)**

---

## 🌐 More Projects by Viguru24

- **[CosmoWhisper](https://cosmowhisper.com)** — Local-first AI voice dictation, transcription, and smart assistant suite
- **[Westminster Systems](https://westminstersystems.co.uk)** — UK AI Voice Receptionists, Local SEO & high-converting web architecture
- **[GitHub Profile (@Viguru24)](https://github.com/Viguru24)** — Browse all open-source apps and tools
