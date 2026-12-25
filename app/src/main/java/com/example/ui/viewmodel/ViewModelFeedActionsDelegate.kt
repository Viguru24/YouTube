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

internal class ViewModelFeedActionsDelegate(
    private val state: ViewModelSharedState,
    private val algo: ViewModelAlgorithmDelegate,
    private val onReplenishBuffer: () -> Unit,
    private val onTriggerVpsSync: () -> Unit
) {
    fun setSearchQuery(query: String) {
        state.searchQuery.value = query
        if (query.isNotBlank()) {
            state.selectedSubscribedChannel.value = ""
        }
    }

    fun setSearchSortOption(option: String) {
        val normalized = com.example.data.remote.YouTubeLiveSearchService.normalizeSortOption(option)
        if (state.searchSortOption.value == normalized) return
        state.searchSortOption.value = normalized
        val current = state._liveSearchResults.value
        if (current.isNotEmpty()) {
            state._liveSearchResults.value = sortVideos(current, normalized)
        }
    }

    fun sortVideos(list: List<VideoEntity>, sortOption: String): List<VideoEntity> {
        val normalized = com.example.data.remote.YouTubeLiveSearchService.normalizeSortOption(sortOption)
        return when (normalized) {
            "Most Viewed", "Top Rated" -> list.sortedWith(
                compareByDescending<VideoEntity> { YouTubeUtils.parseViewCount(it.viewCountText) }
                    .thenBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
            )
            "Oldest" -> list.sortedWith(
                compareByDescending<VideoEntity> { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                    .thenBy { it.addedTimestamp }
            )
            "Longest" -> list.sortedWith(
                compareByDescending<VideoEntity> { YouTubeUtils.parseFormattedTimeToSeconds(it.durationText) }
                    .thenByDescending { YouTubeUtils.parseViewCount(it.viewCountText) }
            )
            "Shortest" -> list.sortedWith(
                compareBy<VideoEntity> {
                    val sec = YouTubeUtils.parseFormattedTimeToSeconds(it.durationText)
                    if (sec > 0) sec else Int.MAX_VALUE
                }.thenBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
            )
            "Relevance" -> list
            else -> list.sortedWith( // "Latest" (Default)
                compareBy<VideoEntity> { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                    .thenByDescending { it.addedTimestamp }
            )
        }
    }



    fun setAdvertsEnabled(enabled: Boolean) {
        state._areAdvertsEnabled.value = enabled
    }


    fun refreshTrendingFeed() {
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                state.feedBatchIndex = 0
                state.channelBatchIndex = 0
                state.currentSearchBatchIndex = 0
                state._hasMoreResults.value = true
                state.selectedSubscribedChannel.value = ""
                state.searchQuery.value = ""
                state.selectedCategory.value = "⚡ Latest"
                state.selectedTimeFilter.value = "Any Time"
                state.selectedDurationFilter.value = "Any Duration"
                state.selectedTypeFilter.value = "All"

                com.example.data.remote.YouTubeLiveSearchService.clearCache()

                // 0. Instant 0ms first-paint from local Room DB (prioritizing subscribed channels & recency)
                val watched = state.watchedVideoIds.value
                val nowMs = System.currentTimeMillis()
                val allCached = try { state.repository.getAllVideosDirect() } catch (e: Exception) { emptyList() }
                if (state._categoryVideos.value.isEmpty() && allCached.isNotEmpty()) {
                    val subSet = state._subscribedCreators.value.mapTo(mutableSetOf()) { it.lowercase().trim() }
                    val instantList = allCached
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                        .filter { it.youtubeId !in state._dislikedVideoIds.value && it.youtubeId !in watched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                        .distinctBy { it.youtubeId }
                        .sortedWith(
                            compareByDescending<VideoEntity> { subSet.contains(it.channelName.lowercase().trim()) }
                                .thenBy { YouTubeUtils.getEffectiveAgeSeconds(it, nowMs) }
                        )
                        .take(60)
                    if (instantList.isNotEmpty()) {
                        state._categoryVideos.value = instantList
                    }
                }

                // 1 & 2. Fetch latest uploads from subscribed channels + discovery in parallel with progressive wave UI updates
                val subLimit = state._algorithmSettings.value.subscriptionLimit
                val (profileFeed, discoveryFeed) = kotlinx.coroutines.coroutineScope {
                    val profileDeferred = async {
                        try {
                            com.example.data.remote.YouTubeLiveSearchService.fetchSubscribedProfileFeed(
                                subscribedChannels = state._subscribedCreators.value,
                                batchIndex = 0,
                                batchSize = 24,
                                forceRefresh = true,
                                maxChannels = subLimit,
                                onBatchUpdate = { wave ->
                                    val latestWatched = state.watchedVideoIds.value
                                    val waveNowMs = System.currentTimeMillis()
                                    val quickList = wave
                                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                                        .filter { it.youtubeId !in state._dislikedVideoIds.value && it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                                    if (quickList.isNotEmpty()) {
                                        val merged = (quickList + state._categoryVideos.value)
                                            .filter { it.youtubeId !in latestWatched && it.youtubeId !in state._dislikedVideoIds.value }
                                            .distinctBy { it.youtubeId }
                                            .sortedBy { YouTubeUtils.getEffectiveAgeSeconds(it, waveNowMs) }
                                            .take(300)
                                        state._categoryVideos.value = merged
                                    }
                                }
                            )
                        } catch (e: Exception) { emptyList() }
                    }
                    val discoveryDeferred = async {
                        try {
                            com.example.data.remote.YouTubeLiveSearchService.fetchIntelligentDiscoveryVideos(state._subscribedCreators.value, forceRefresh = true)
                        } catch (e: Exception) { emptyList() }
                    }
                    profileDeferred.await() to discoveryDeferred.await()
                }
                val combined = (profileFeed + discoveryFeed)
                    .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    .filter { it.youtubeId !in state._dislikedVideoIds.value && it.youtubeId !in watched }
                    .distinctBy { it.youtubeId }

                val favList = allCached.filter { it.isFavorite }
                val histList = allCached.filter { it.lastWatchedTimestamp > 0L }

                val latestWatched = state.watchedVideoIds.value
                val ranked = com.example.data.repository.RecommendationEngine.scoreAndRankVideos(
                    videos = combined,
                    favorites = favList,
                    watchHistory = histList,
                    mutedChannels = state.mutedChannels.value,
                    dislikedVideoIds = state._dislikedVideoIds.value,
                    settings = state._algorithmSettings.value
                ).filter { it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }

                if (ranked.isNotEmpty()) {
                    state._categoryVideos.value = ranked
                    ranked.forEach { v -> state.repository.saveVideo(v) }
                }
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "Feed refresh error: ${e.message}")
            }
        }
    }



    fun loadMoreCategoryVideos() {
        val channel = state.selectedSubscribedChannel.value.trim()
        if (channel.isNotBlank()) {
            loadMoreSubscribedChannelVideos()
            return
        }
        val currentCategory = state.selectedCategory.value
        val currentQuery = state.searchQuery.value
        if (currentQuery.isNotBlank()) {
            loadMoreSearchResults()
            return
        }
        if (state.isLoadingMore) return
        state.isLoadingMore = true
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val watched = state.watchedVideoIds.value
                if (currentCategory == "All") {
                    state.feedBatchIndex++
                    val profileBatch = try {
                        com.example.data.remote.YouTubeLiveSearchService.fetchSubscribedProfileFeed(subscribedChannels = state._subscribedCreators.value, batchIndex = state.feedBatchIndex, batchSize = 30, forceRefresh = false)
                    } catch (e: Exception) { emptyList() }

                    val discoveryQueries = listOf(
                        "breakthrough tech AI 2026",
                        "science documentary discovery",
                        "space exploration discovery",
                        "fascinating podcast full",
                        "technology future innovations"
                    )
                    val discoveryBatch = try {
                        com.example.data.remote.YouTubeLiveSearchService.searchRealYouTubeVideos(discoveryQueries.random())
                    } catch (e: Exception) { emptyList() }

                    val combined = (profileBatch + discoveryBatch)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                        .filter { it.youtubeId !in state._dislikedVideoIds.value && it.youtubeId !in watched }
                        .distinctBy { it.youtubeId }

                    if (combined.isNotEmpty()) {
                        state._categoryVideos.value = (state._categoryVideos.value + combined).distinctBy { it.youtubeId }
                        combined.forEach { v -> state.repository.saveVideo(v) }
                    }
                } else {
                    state.feedBatchIndex++
                    val searchTerm = currentCategory
                    val additionalQueries = listOf(
                        "best $searchTerm 2026",
                        "$searchTerm full playlist",
                        "new $searchTerm review",
                        "$searchTerm 4K",
                        "top $searchTerm highlights"
                    )
                    val newBatch = com.example.data.remote.YouTubeLiveSearchService.searchRealYouTubeVideos(additionalQueries.random())
                    val unDisliked = newBatch
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                        .filter { it.youtubeId !in state._dislikedVideoIds.value && it.youtubeId !in watched }

                    if (unDisliked.isNotEmpty()) {
                        val updated = (state._categoryVideos.value + unDisliked).distinctBy { it.youtubeId }
                        state._categoryVideos.value = updated
                        unDisliked.forEach { v -> state.repository.saveVideo(v) }
                    } else {
                        state._hasMoreResults.value = false
                    }
                }
            } finally {
                state.isLoadingMore = false
            }
        }
    }

    fun loadMoreSubscribedChannelVideos() {
        val channel = state.selectedSubscribedChannel.value.trim()
        if (channel.isBlank() || state.isLoadingMore) return
        state.isLoadingMore = true
        state.scope.launch {
            try {
                state.channelBatchIndex++
                val watched = state.watchedVideoIds.value
                val newBatch = com.example.data.remote.YouTubeLiveSearchService.fetchChannelVideosBatch(channel, state.channelBatchIndex)
                    .filter { it.youtubeId !in watched }
                if (newBatch.isNotEmpty()) {
                    val updated = (state._categoryVideos.value + newBatch)
                        .distinctBy { it.youtubeId }
                        .sortedWith(
                            compareBy<VideoEntity> { com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                        )
                    state._categoryVideos.value = updated
                    newBatch.forEach { v -> state.repository.saveVideo(v) }
                } else {
                    state._hasMoreResults.value = false
                }
            } finally {
                state.isLoadingMore = false
            }
        }
    }

    val selectedSubscribedChannel = MutableStateFlow("")

    fun selectSubscribedChannel(channelName: String) {
        state.selectedSubscribedChannel.value = channelName
        state.channelBatchIndex = 0
        state._hasMoreResults.value = true
        if (channelName.isNotBlank()) {
            state.searchQuery.value = ""
            state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val watched = state.watchedVideoIds.value
                // Step A: Instant 0ms cached channel state.videos from local DB
                val cached = state.repository.getVideosByChannelDirect(channelName)
                    .filter { it.youtubeId !in watched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                if (cached.isNotEmpty()) {
                    state._categoryVideos.value = cached.sortedWith(
                        compareBy<VideoEntity> { com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                    )
                }

                // Step B: Parallel Live Channel Fetch from YouTube (Always live & forced fresh)
                val fetchedLatest = com.example.data.remote.YouTubeLiveSearchService.fetchChannelLatestVideos(channelName, forceRefresh = true)
                val latestWatched = state.watchedVideoIds.value
                val latestVideos = fetchedLatest
                    .filter { it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                if (latestVideos.isNotEmpty()) {
                    val merged = (latestVideos + state._categoryVideos.value)
                        .filter { it.youtubeId !in latestWatched }
                        .distinctBy { it.youtubeId }
                        .sortedWith(
                            compareBy<VideoEntity> { com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                        )
                    state._categoryVideos.value = merged
                    latestVideos.forEach { v -> state.repository.saveVideo(v) }
                }
            }
        }
    }

    fun refreshSubscribedChannel(channelName: String) {
        selectSubscribedChannel(channelName)
    }


    fun loadMoreSearchResults() {
        val currentQuery = state.searchQuery.value.trim()
        if (currentQuery.isBlank() || state.isLoadingMore || !state._hasMoreResults.value) return
        state.isLoadingMore = true
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                state.currentSearchBatchIndex++
                val existingIds = state._liveSearchResults.value.mapTo(mutableSetOf()) { it.youtubeId }
                val newBatch = com.example.data.remote.YouTubeLiveSearchService.searchRealYouTubeVideosBatch(
                    query = currentQuery,
                    batchIndex = state.currentSearchBatchIndex,
                    sortOption = state.searchSortOption.value,
                    timeFilter = state.selectedTimeFilter.value,
                    durationFilter = state.selectedDurationFilter.value,
                    typeFilter = state.selectedTypeFilter.value,
                    existingIds = existingIds
                )
                val fresh = newBatch.filter { it.youtubeId !in existingIds }.distinctBy { it.youtubeId }
                if (fresh.isNotEmpty()) {
                    // Append freshly loaded videos cleanly at the bottom so infinite scroll advances visibly
                    state._liveSearchResults.value = (state._liveSearchResults.value + fresh).distinctBy { it.youtubeId }
                    fresh.forEach { v -> state.repository.saveVideo(v) }
                } else {
                    state._hasMoreResults.value = false
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "loadMoreSearchResults error: ${e.message}")
                state._hasMoreResults.value = false
            } finally {
                state.isLoadingMore = false
            }
        }
    }

    fun refreshFeed() {
        onTriggerVpsSync()
        state._hasMoreResults.value = true
        val cat = state.selectedCategory.value
        if (cat == "All" || cat.contains("Latest", ignoreCase = true)) {
            refreshTrendingFeed()
        } else {
            state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    com.example.data.remote.YouTubeLiveSearchService.clearCache()
                    val fetched = com.example.data.remote.YouTubeLiveSearchService.fetchCategoryFeed(cat, forceRefresh = true)
                    val watched = state.watchedVideoIds.value
                    val latestWatched = state.watchedVideoIds.value
                    val filtered = fetched
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                        .filter { it.youtubeId !in state._dislikedVideoIds.value && it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                        .sortedWith(compareBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) })
                    if (filtered.isNotEmpty()) {
                        state._categoryVideos.value = filtered
                        filtered.forEach { state.repository.saveVideo(it) }
                    }
                } catch (e: Exception) {
                    android.util.Log.e("YouTubeViewModel", "Category refresh error: ${e.message}")
                }
            }
        }
        // Defer Shorts fetch so /shorts never competes with Wave 1 of the main feed
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(1500L)
            refreshShortsFeed()
        }
    }

    fun refreshShortsFeed() {
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val freshShorts = com.example.data.remote.YouTubeLiveSearchService.fetchShortsFeed(state._subscribedCreators.value)
                val unDisliked = freshShorts.filter { it.youtubeId !in state._dislikedVideoIds.value }
                if (unDisliked.isNotEmpty()) {
                    state._shortsQueue.value = (unDisliked + state._shortsQueue.value).distinctBy { it.youtubeId }
                    unDisliked.forEach { state.repository.saveVideo(it) }
                }
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "Refresh Shorts feed error: ${e.message}")
            }
        }
    }

}
