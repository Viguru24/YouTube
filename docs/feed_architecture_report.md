# Architecture Report: Subscription Feed Pipeline, Ranking & YouTube-Style Sorting

---

## 1. Executive Summary

This document accurately reflects the current Android feed pipeline across [HomeScreen.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/screens/HomeScreen.kt), [YouTubeViewModel.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/viewmodel/YouTubeViewModel.kt), [YouTubeLiveSearchService.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/data/remote/YouTubeLiveSearchService.kt), and [RecommendationEngine.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/data/repository/RecommendationEngine.kt), including the unified YouTube-style Sort & Filter controls.

---

## 2. Historical Root Causes Resolved

```mermaid
graph TD
    A["Channel Handle Mismatches"] -->|Verified handle map + NFD fallback| B["Parallel Channel Fetch (Semaphore 12)"]
    B -->|First wave <=12, remaining <=16 channels| C["WalkJsonTree Shelf Filtering"]
    C -->|Skips 'For you', 'People also watched', etc.| D["Room Cache Instant Seed -> Live Network Update"]
    D -->|Piecewise recency scoring & user sort/filter| E["HomeScreen displayList (Dispatchers.Default)"]
```

Key historical fixes and how each layer operates today:
1. **Verified Handles & Fallback ([YouTubeLiveSearchService.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/data/remote/YouTubeLiveSearchService.kt#L74-L169, L863-L920)):** `VERIFIED_HANDLES` maps 95 channel keys directly (out of 116 creators in [default_subscriptions.json](file:///e:/Documents/GitHub/Youtube/app/src/main/assets/default_subscriptions.json)). Unmapped channels fall back to canonical handle search / NFD normalization and `searchWebHtml(..., sortByUploadDate = true)` if `< 5` videos are returned.
2. **Parallel Wave Fetching ([YouTubeLiveSearchService.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/data/remote/YouTubeLiveSearchService.kt#L339-L445, L909)):** `fetchSubscribedProfileFeed` bounds concurrency with `Semaphore(12)`, running a fast first wave (`take(12)` uncached creators) with a `3000ms` per-channel timeout, followed by `remainingWave` (`take(16)`). Intake is capped at `fetched.take(15)` per creator (and `fetchChannelLatestVideos` stops handle retries once `accumulated.size >= 8`). *(Note: `AlgorithmSettings.subscriptionLimit` exists in settings at `default = 20` without truncating the channel fetch waves.)*
3. **JSON Shelf Filtering:** `walkJsonTree` skips `shelfRenderer` blocks titled `"people also watched"`, `"previously watched"`, `"for you"`, or `"related to"` when parsing `ytInitialData` (`videoRenderer` / `lockupViewModel`). *(Note: the secondary regex HTML parser does not inspect shelf containers.)*
4. **SWR Cache + Live Merge ([YouTubeViewModel.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/viewmodel/YouTubeViewModel.kt#L650-L680, L761-L855)):** On startup and category switches, the ViewModel loads cached videos from Room SQLite first for instant rendering, then merges progressive waves from `fetchSubscribedProfileFeed` and `fetchIntelligentDiscoveryVideos()` into `_categoryVideos`.

---

## 3. Scoring, Filtering & YouTube-Style Sorting Pipeline

```mermaid
sequenceDiagram
    autonumber
    participant UI as HomeScreen (Compose)
    participant VM as YouTubeViewModel
    participant Service as YouTubeLiveSearchService
    participant Engine as RecommendationEngine

    UI->>VM: App Launch / Search / Filter Selection
    VM->>Service: fetchSubscribedProfileFeed & discovery (or searchRealYouTubeVideos with sp params)
    Service-->>VM: Deduplicated VideoEntities -> _categoryVideos / _liveSearchResults
    VM-->>UI: Emits state flows into HomeScreen
    UI->>Engine: produceState (Dispatchers.Default) applies Date, Length, Type filters & scoreAndRankVideos
    Engine-->>UI: Applies unified sort mode (Newest, Most Popular, Longest, Shortest, Oldest, Top Rated, Recommended)
```

### Piecewise-Linear Recency Decay ([RecommendationEngine.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/data/repository/RecommendationEngine.kt#L217-L223))
- `0..3600s` (first hour): `1200.0f - (ageSeconds / 60.0f) * 8.0f` (`+1200` down to `+720`)
- `3600..86400s` (1–24 hours): `720.0f - ((ageSeconds - 3600L) / 3600.0f) * 20.0f`
- `1–2d`: `+120.0f`, `2–7d`: `+40.0f`, `> 7d`: `0.0f`

### Unified YouTube-Style Sort & Filters ([HomeScreen.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/screens/HomeScreen.kt), Windows [MainWindow.xaml](file:///e:/Documents/GitHub/Youtube/windows/VixzDesktop/MainWindow.xaml))
- **Sort By:** `Upload Date (Newest)`, `View Count (Most Popular)`, `Duration (Longest)`, `Duration (Shortest)`, `Oldest First`, `Rating (Top Rated)`, and `Relevance / Recommended`.
- **Upload Date:** `Any Time`, `Last Hour`, `Today`, `This Week`, `This Month`, `This Year` (mapped to YouTube `sp` search parameters when searching live).
- **Length (Duration):** `Any Duration`, `Under 4 min`, `4 - 20 min`, `Over 20 min` (`Short`/`Med`/`Long` on Windows).
- **Content Type:** `All`, `Videos`, `Shorts`, `Live`.
- Both **Feed Sort** (Profile Menu / Filter Deck) and **Search Sort** synchronize through one unified sort pipeline without duplicate dropdowns, and work identically across Home Feed, Search Results, and Subscribed Channel views.
