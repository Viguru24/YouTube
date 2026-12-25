package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.db.AppDatabase
import com.example.data.model.GoogleAccount
import com.example.data.model.PlaylistCategoryEntity
import com.example.data.model.VideoEntity
import com.example.data.model.VideoNoteEntity
import com.example.data.repository.YouTubeRepository
import com.example.util.YouTubeUtils
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

import android.content.Context
import com.example.data.model.MutedChannelEntity
import com.example.data.repository.AlgorithmSettings
import kotlinx.coroutines.CoroutineScope

internal class ViewModelFeedInitDelegate(
    private val state: ViewModelSharedState,
    private val algo: ViewModelAlgorithmDelegate,
    private val onSortVideos: (List<VideoEntity>, String) -> List<VideoEntity>,
    private val onTriggerVpsSync: () -> Unit,
    private val onLoadSavedAccounts: () -> Unit,
    private val onCheckExpiredDownloads: () -> Unit
) {
    init {
        onLoadSavedAccounts()
        state.scope.launch {
            state.repository.cleanupStaleRecommendations()
            try { state.repository.deleteVideoById("RTWDJ1tUPKs") } catch (e: Exception) { }
        }
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(1500L)
            repairGenericChannelNamesInDb()
        }
    }

    private suspend fun repairGenericChannelNamesInDb() {
        try {
            val all = state.repository.getAllVideosDirect()
            val broken = all
                .filter {
                    com.example.data.remote.YouTubeLiveSearchService.isGenericChannelName(it.channelName) &&
                        it.youtubeId.length == 11
                }
                .sortedWith(
                    compareByDescending<VideoEntity> { it.isFavorite || it.isWatchLater }
                        .thenByDescending { it.lastWatchedTimestamp > 0L }
                        .thenByDescending { it.addedTimestamp }
                )
                .take(30)
            if (broken.isEmpty()) return

            val sem = kotlinx.coroutines.sync.Semaphore(6)
            val updates = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
            kotlinx.coroutines.withTimeoutOrNull(8000L) {
                kotlinx.coroutines.coroutineScope {
                    broken.map { v ->
                        async {
                            sem.acquire()
                            try {
                                com.example.data.remote.YouTubeLiveSearchService.fetchOEmbedMetadata(v.youtubeId)?.let { (resTitle, resAuthor) ->
                                    val finalTitle = if (
                                        com.example.data.remote.YouTubeLiveSearchService.isGenericVideoTitle(v.title, v.youtubeId) &&
                                        resTitle.isNotBlank()
                                    ) resTitle else v.title
                                    state.repository.updateVideoMetadata(v.youtubeId, finalTitle, resAuthor)
                                    updates[v.youtubeId] = Pair(finalTitle, resAuthor)
                                }
                            } finally {
                                sem.release()
                            }
                        }
                    }.awaitAll()
                }
            }

            if (updates.isNotEmpty()) {
                fun applyUpdates(list: List<VideoEntity>): List<VideoEntity> = list.map { item ->
                    val u = updates[item.youtubeId]
                    if (u != null) item.copy(title = u.first, channelName = u.second) else item
                }
                state._categoryVideos.value = applyUpdates(state._categoryVideos.value)
                state._liveSearchResults.value = applyUpdates(state._liveSearchResults.value)
                state._shortsQueue.value = applyUpdates(state._shortsQueue.value)
            }
        } catch (e: Exception) {
            android.util.Log.w("YouTubeViewModel", "repairGenericChannelNamesInDb error: ${e.message}")
        }
    }
    @Volatile private var lastLiveFeedRefreshMs: Long = 0L

    fun replenishFeedBufferAsync(forceRefresh: Boolean = false) {
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                lastLiveFeedRefreshMs = System.currentTimeMillis()
                val profileBatch = com.example.data.remote.YouTubeLiveSearchService.fetchSubscribedProfileFeed(
                    subscribedChannels = state._subscribedCreators.value,
                    batchIndex = 0,
                    batchSize = 24,
                    forceRefresh = forceRefresh,
                    maxChannels = state._algorithmSettings.value.subscriptionLimit,
                    onBatchUpdate = { waveVideos ->
                        val disliked = state._dislikedVideoIds.value
                        val watched = state.watchedVideoIds.value
                        val nowMs = System.currentTimeMillis()
                        val freshWave = waveVideos
                            .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                            .filter { !algo.isChannelBlockedInMemory(it.channelName) }
                            .filter { it.youtubeId !in disliked && it.youtubeId !in watched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                            .distinctBy { it.youtubeId }
                        if (freshWave.isNotEmpty()) {
                            state._categoryVideos.value = (freshWave + state._categoryVideos.value)
                                .filter { it.youtubeId !in watched && it.youtubeId !in disliked }
                                .distinctBy { it.youtubeId }
                                .sortedBy { YouTubeUtils.getEffectiveAgeSeconds(it, nowMs) }
                                .take(300)
                            state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                try {
                                    state.repository.saveVideos(freshWave)
                                } catch (e: Exception) {
                                    android.util.Log.w("YouTubeViewModel", "Wave save error: ${e.message}")
                                }
                            }
                        }
                    }
                )
                val discoveryBatch = com.example.data.remote.YouTubeLiveSearchService.fetchIntelligentDiscoveryVideos(
                    state._subscribedCreators.value,
                    forceRefresh = forceRefresh
                )
                val combined = (profileBatch + discoveryBatch)

                val disliked = state._dislikedVideoIds.value
                val watched = state.watchedVideoIds.value
                val nowMs = System.currentTimeMillis()
                val fresh = combined
                    .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    .filter { !algo.isChannelBlockedInMemory(it.channelName) }
                    .filter { it.youtubeId !in disliked && it.youtubeId !in watched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                    .distinctBy { it.youtubeId }

                if (fresh.isNotEmpty()) {
                    val latestWatched = state.watchedVideoIds.value
                    // Put fresh videos FIRST so updated timestamps/metadata replace stale cached copies
                    // and new uploads never get truncated off the end by .take(200).
                    state._categoryVideos.value = (fresh + state._categoryVideos.value)
                        .filter { it.youtubeId !in latestWatched && it.youtubeId !in disliked }
                        .distinctBy { it.youtubeId }
                        .sortedBy { YouTubeUtils.getEffectiveAgeSeconds(it, nowMs) }
                        .take(300)
                    state.repository.saveVideos(fresh)
                }
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "Buffer replenishment error: ${e.message}")
            }
        }
    }

    private data class SearchFilterRequest(
        val query: String,
        val sort: String,
        val timeFilter: String,
        val durationFilter: String,
        val typeFilter: String
    )

    // In-memory instant search cache to speed up back-and-forth navigation
    private val _searchCache = java.util.concurrent.ConcurrentHashMap<String, List<VideoEntity>>()

    init {
        // 0. Seed default topic state.categories into Room DB on first run if not already present
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val topicPrefs = state.application.getSharedPreferences("topic_prefs", android.content.Context.MODE_PRIVATE)
                val seeded = topicPrefs.getBoolean("has_seeded_topics_v3", false)
                val currentCats = state.repository.categories.first()
                if (!seeded && currentCats.isEmpty()) {
                    val defaultCategories = listOf(
                        PlaylistCategoryEntity(name = "Tech & Code", iconName = "Code", colorHex = "#2196F3"),
                        PlaylistCategoryEntity(name = "Music", iconName = "MusicNote", colorHex = "#E91E63"),
                        PlaylistCategoryEntity(name = "Tutorials", iconName = "School", colorHex = "#4CAF50"),
                        PlaylistCategoryEntity(name = "Gaming", iconName = "Gamepad", colorHex = "#FF9800"),
                        PlaylistCategoryEntity(name = "Focus & Ambient", iconName = "Headphones", colorHex = "#9C27B0")
                    )
                    defaultCategories.forEach { state.repository.addCategory(it) }
                }
                topicPrefs.edit().putBoolean("has_seeded_topics_v3", true).apply()
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "Topic seeding error: ${e.message}")
            }
        }

        // 1. Instant 0ms Cache Load on Startup & Thorough Database Purge of Unsubscribed/Foreign Content
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val cached = state.repository.getAllVideosDirect()
            if (cached.isNotEmpty()) {
                val subscribedSet = state._subscribedCreators.value.map { it.lowercase().trim() }.toSet()
                // Only filter by subscription when the user actually has subscriptions set up.
                // With an empty subscription list (fresh install / no creators added yet) we keep
                // everything in the DB so the feed isn't erroneously wiped on first launch.
                val hasSubscriptions = subscribedSet.isNotEmpty()

                val (keepVideos, junkVideos) = cached.partition { video ->
                    !YouTubeUtils.isForeignLanguageContent(video.title, video.channelName)
                }

                val watched = state.watchedVideoIds.value
                val nowMs = System.currentTimeMillis()
                val valid = keepVideos.filter {
                    it.youtubeId !in state._dislikedVideoIds.value &&
                    it.youtubeId !in watched &&
                    it.lastWatchedTimestamp == 0L &&
                    it.lastPositionSeconds == 0 &&
                    !YouTubeUtils.isShortVideo(it)
                }.sortedWith(
                    compareByDescending<VideoEntity> { video ->
                        val ch = video.channelName.lowercase().trim()
                        hasSubscriptions && subscribedSet.any { sub -> ch.contains(sub) || sub.contains(ch) }
                    }.thenBy { YouTubeUtils.getEffectiveAgeSeconds(it, nowMs) }
                ).take(300)
                if (valid.isNotEmpty()) {
                    state._categoryVideos.value = valid
                    valid.firstOrNull()?.let { top ->
                        com.example.data.remote.YouTubeStreamExtractor.prewarmStream(top.youtubeId, state.scope)
                    }
                }

                if (junkVideos.isNotEmpty()) {
                    state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        kotlinx.coroutines.delay(2500L)
                        junkVideos.take(200).forEach { junk ->
                            try { state.repository.deleteVideo(junk) } catch (e: Exception) { }
                        }
                    }
                }
            }
            onCheckExpiredDownloads()
            // Live refresh is executed once by block 4 (selectedCategory.collectLatest) on startup
            // to avoid duplicate parallel 116-channel fetches racing to overwrite _categoryVideos.
        }

        // 2. Continuous background updater: refreshes feed when buffer is low OR cache is older than 10 minutes
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            while (coroutineContext.isActive) {
                try {
                    val isHomeFeed = (state.selectedCategory.value == "All" || state.selectedCategory.value.contains("Latest", ignoreCase = true)) &&
                        state.searchQuery.value.isBlank() &&
                        state.selectedSubscribedChannel.value.isBlank()
                    val isStale = (System.currentTimeMillis() - lastLiveFeedRefreshMs) >= 10 * 60_000L
                    if (isHomeFeed && (state._categoryVideos.value.size < state.MIN_BUFFER_THRESHOLD || isStale)) {
                        replenishFeedBufferAsync(forceRefresh = isStale)
                    }
                } catch (e: Exception) { }
                kotlinx.coroutines.delay(60_000L) // check every 60s in background
            }
        }

        // 3. Search: SWR Flow (Instant In-Memory Cache -> Instant Local DB Matches -> Smooth Background Network Search)
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            kotlinx.coroutines.flow.combine(
                state.searchQuery.debounce(100L),
                state.searchSortOption,
                state.selectedTimeFilter,
                state.selectedDurationFilter,
                state.selectedTypeFilter
            ) { query, sort, timeFilter, durationFilter, typeFilter ->
                SearchFilterRequest(query, sort, timeFilter, durationFilter, typeFilter)
            }
                .collectLatest { (query, sort, timeFilter, durationFilter, typeFilter) ->
                    val trimmed = query.trim()
                    if (trimmed.isNotBlank()) {
                        state.currentSearchBatchIndex = 0
                        state._hasMoreResults.value = true
                        val cacheKey = "${trimmed.lowercase()}:$sort:$timeFilter:$durationFilter:$typeFilter"

                        // Step 0: Check Instant In-Memory Cache first (<1ms)
                        val memoryCached = state._searchCache[cacheKey]
                        if (!memoryCached.isNullOrEmpty()) {
                            state._liveSearchResults.value = memoryCached
                        } else {
                            // Step A: Instant cached search results from Room DB
                            val cachedMatches = state.repository.searchVideosDirect(trimmed)
                            if (cachedMatches.isNotEmpty()) {
                                state._liveSearchResults.value = onSortVideos(cachedMatches, sort)
                            }
                        }

                        // Step B: Live Network Search in background without blocking
                        state._isLoadingMore.value = true
                        try {
                            val normalizedSort = com.example.data.remote.YouTubeLiveSearchService.normalizeSortOption(sort)
                            val realVideos = com.example.data.remote.YouTubeLiveSearchService.searchRealYouTubeVideos(
                                query = trimmed,
                                sortByUploadDate = (normalizedSort == "Latest"),
                                forceRefresh = false,
                                sortOption = normalizedSort,
                                timeFilter = timeFilter,
                                durationFilter = durationFilter,
                                typeFilter = typeFilter
                            )
                            if (realVideos.isNotEmpty()) {
                                val sorted = onSortVideos(realVideos.distinctBy { it.youtubeId }, normalizedSort)
                                state._liveSearchResults.value = sorted
                                state._searchCache[cacheKey] = sorted
                                state.repository.saveVideos(sorted)
                                sorted.firstOrNull()?.let { top ->
                                    com.example.data.remote.YouTubeStreamExtractor.prewarmStream(top.youtubeId, state.scope)
                                }
                            } else {
                                android.util.Log.w("YouTubeViewModel", "Live search returned 0 results for '$trimmed' (sort=$normalizedSort)")
                                state._hasMoreResults.value = false
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.e("YouTubeViewModel", "Search error: ${e.message}")
                            state._hasMoreResults.value = false
                        } finally {
                            state._isLoadingMore.value = false
                        }
                    } else {
                        state._liveSearchResults.value = emptyList()
                        state._isLoadingMore.value = false
                        state._hasMoreResults.value = true
                    }
                }
        }

        // 4. Category / Home: Live Network First with Freshness Guarantee
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            state.selectedCategory.collectLatest { category ->
                state.feedBatchIndex = 0
                if (category.contains("Watch Later", ignoreCase = true) ||
                    category.contains("Favorite", ignoreCase = true) ||
                    category.contains("Star", ignoreCase = true)) {
                    return@collectLatest
                }
                try {
                    // Step A: Instant Local DB Cache (<1ms)
                    val cached = if (category == "All" || category.contains("Latest", ignoreCase = true)) {
                        state.repository.getAllVideosDirect()
                    } else {
                        val byCat = state.repository.getVideosByCategoryDirect(category)
                        if (byCat.isNotEmpty()) {
                            byCat
                        } else {
                            state.repository.searchVideosDirect(category)
                        }
                    }
                    val watched = state.watchedVideoIds.value
                    val cacheNowMs = System.currentTimeMillis()
                    val validCached = cached.filter {
                        it.youtubeId !in state._dislikedVideoIds.value &&
                        it.youtubeId !in watched &&
                        it.lastWatchedTimestamp == 0L &&
                        it.lastPositionSeconds == 0 &&
                        !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) &&
                        !YouTubeUtils.isShortVideo(it)
                    }.sortedWith(compareBy { YouTubeUtils.getEffectiveAgeSeconds(it, cacheNowMs) })
                    val isHomeFeed = category == "All" || category.contains("Latest", ignoreCase = true)
                    if (!isHomeFeed || validCached.isNotEmpty()) {
                        state._categoryVideos.value = validCached
                    }
                    if (validCached.isNotEmpty()) {
                        validCached.firstOrNull()?.let { top ->
                            com.example.data.remote.YouTubeStreamExtractor.prewarmStream(top.youtubeId, state.scope)
                        }
                    }

                    // Step B: Parallel Live Network Sync with Progressive First-Wave Emission
                    val fetched = if (category == "All" || category.contains("Latest", ignoreCase = true)) {
                        val subLimit = state._algorithmSettings.value.subscriptionLimit
                        kotlinx.coroutines.coroutineScope {
                            val profileDeferred = state.scope.async {
                                try {
                                    com.example.data.remote.YouTubeLiveSearchService.fetchSubscribedProfileFeed(
                                        subscribedChannels = state._subscribedCreators.value,
                                        batchIndex = 0,
                                        batchSize = 24,
                                        forceRefresh = true,
                                        maxChannels = subLimit,
                                        onBatchUpdate = { wave1 ->
                                            val latestWatched = state.watchedVideoIds.value
                                            val waveNowMs = System.currentTimeMillis()
                                            val quickFiltered = wave1
                                                .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) && !YouTubeUtils.isShortVideo(it) }
                                                .filter { it.youtubeId !in state._dislikedVideoIds.value && it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                                            if (quickFiltered.isNotEmpty()) {
                                                val merged = (quickFiltered + state._categoryVideos.value)
                                                    .filter { it.youtubeId !in latestWatched }
                                                    .distinctBy { it.youtubeId }
                                                    .sortedWith(compareBy { YouTubeUtils.getEffectiveAgeSeconds(it, waveNowMs) })
                                                    .take(300)
                                                state._categoryVideos.value = merged
                                            }
                                        }
                                    )
                                } catch (e: Exception) { emptyList() }
                            }

                            val discoveryDeferred = state.scope.async {
                                try {
                                    val disc = com.example.data.remote.YouTubeLiveSearchService.fetchIntelligentDiscoveryVideos(state._subscribedCreators.value, forceRefresh = true)
                                    val latestWatched = state.watchedVideoIds.value
                                    val discNowMs = System.currentTimeMillis()
                                    val quickDisc = disc
                                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) && !YouTubeUtils.isShortVideo(it) }
                                        .filter { it.youtubeId !in state._dislikedVideoIds.value && it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                                    if (quickDisc.isNotEmpty()) {
                                        val merged = (state._categoryVideos.value + quickDisc)
                                            .filter { it.youtubeId !in latestWatched }
                                            .distinctBy { it.youtubeId }
                                            .sortedWith(compareBy { YouTubeUtils.getEffectiveAgeSeconds(it, discNowMs) })
                                            .take(300)
                                        state._categoryVideos.value = merged
                                    }
                                    disc
                                } catch (e: Exception) { emptyList() }
                            }

                            (profileDeferred.await() + discoveryDeferred.await()).distinctBy { it.youtubeId }
                        }
                    } else {
                        com.example.data.remote.YouTubeLiveSearchService.fetchCategoryFeed(category, forceRefresh = true)
                    }
                    lastLiveFeedRefreshMs = System.currentTimeMillis()
                    val latestWatched = state.watchedVideoIds.value
                    val finalNowMs = System.currentTimeMillis()
                    val filtered = fetched
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) && !YouTubeUtils.isShortVideo(it) }
                        .filter { it.youtubeId !in state._dislikedVideoIds.value && it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                        .sortedWith(compareBy { YouTubeUtils.getEffectiveAgeSeconds(it, finalNowMs) })

                    if (filtered.isNotEmpty()) {
                        state._categoryVideos.value = filtered
                        state.repository.saveVideos(filtered)
                        filtered.firstOrNull()?.let { top ->
                            com.example.data.remote.YouTubeStreamExtractor.prewarmStream(top.youtubeId, state.scope)
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.e("YouTubeViewModel", "Category fetch error: ${e.message}")
                }
            }
        }

        // 5. VPS Cross-Device Cloud Sync on Startup & Background Periodic Sync
        onTriggerVpsSync()
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            while (isActive) {
                kotlinx.coroutines.delay(180_000L) // Auto-sync every 3 minutes
                onTriggerVpsSync()
            }
        }

        // 6. Clean up any leftover foreign or non-subscription shorts from database & pre-populate with user's subscriptions (deferred so initial feed renders first)
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(2500L)
            try {
                val existing = state.repository.getAllVideosDirect()
                for (v in existing) {
                    val isStaleShort = v.category == "Shorts" && com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(v.publishedTimeText) > 180L * 86400L
                    val hasBogusLatest = v.publishedTimeText.equals("Latest", ignoreCase = true)
                    if (hasBogusLatest) {
                        if (v.isFavorite || v.isWatchLater || v.isDownloaded) {
                            state.repository.saveVideo(v.copy(publishedTimeText = ""))
                        } else {
                            state.repository.deleteVideoById(v.youtubeId)
                        }
                    } else if (!v.isFavorite && !v.isWatchLater && !v.isDownloaded &&
                        (isStaleShort ||
                         com.example.util.YouTubeUtils.isForeignLanguageContent(v.title, v.channelName) ||
                         (v.category == "Shorts" && state._subscribedCreators.value.isNotEmpty() && state._subscribedCreators.value.none { v.channelName.contains(it, ignoreCase = true) || v.title.contains(it, ignoreCase = true) }))
                    ) {
                        state.repository.deleteVideoById(v.youtubeId)
                    }
                }

                val initialShorts = com.example.data.remote.YouTubeLiveSearchService.fetchShortsFeed(state._subscribedCreators.value)
                val unDisliked = initialShorts.filter { it.youtubeId !in state._dislikedVideoIds.value }
                if (unDisliked.isNotEmpty()) {
                    state._shortsQueue.value = unDisliked
                    state.repository.saveVideos(unDisliked)
                }
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "Initial Shorts feed fetch error: ${e.message}")
            }
        }
    }
}
