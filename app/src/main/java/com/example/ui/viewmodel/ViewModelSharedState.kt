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

internal class ViewModelSharedState(
    val application: Application,
    val scope: CoroutineScope
) {
    internal val db = AppDatabase.getInstance(application)
    internal val repository = YouTubeRepository(db.videoDao(), db.videoNoteDao(), db.playlistCategoryDao(), db.mutedChannelDao())

    internal val prefs = application.getSharedPreferences("google_accounts_prefs", android.content.Context.MODE_PRIVATE)

    internal val mutedChannels: StateFlow<List<com.example.data.model.MutedChannelEntity>> = repository.mutedChannels
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    internal val downloadedVideos: StateFlow<List<VideoEntity>> = repository.downloadedVideos
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    internal val downloadProgressMap: StateFlow<Map<String, Int>> = com.example.data.remote.VideoDownloadManager.downloadProgressMap

    internal val _googleAccount = MutableStateFlow(GoogleAccount(isSignedIn = false))
    internal val googleAccount: StateFlow<GoogleAccount> = _googleAccount.asStateFlow()

    internal val _savedAccounts = MutableStateFlow<List<GoogleAccount>>(emptyList())
    internal val savedAccounts: StateFlow<List<GoogleAccount>> = _savedAccounts.asStateFlow()
    internal val searchQuery = MutableStateFlow("")
    internal val selectedCategory = MutableStateFlow("⚡ Latest") // Default is strictly "Latest"
    internal val selectedTimeFilter = MutableStateFlow("Any Time")
    internal val selectedDurationFilter = MutableStateFlow("Any Duration")
    internal val selectedTypeFilter = MutableStateFlow("All")
    internal val searchSortOption = MutableStateFlow("Latest") // "Latest" (Default), "Most Viewed", "Longest", "Shortest", "Oldest", "Top Rated", "Relevance"
    internal var currentSearchBatchIndex = 0

    // Adverts (Ads ON / OFF) Settings state
    internal val _areAdvertsEnabled = MutableStateFlow(false) // Default AdBlock Active (Adverts OFF)
    internal val areAdvertsEnabled: StateFlow<Boolean> = _areAdvertsEnabled.asStateFlow()

    fun setAdvertsEnabled(enabled: Boolean) {
        _areAdvertsEnabled.value = enabled
    }

    // Real Live YouTube Search & Category Results state
    internal val _liveSearchResults = MutableStateFlow<List<VideoEntity>>(emptyList())
    internal val liveSearchResults: StateFlow<List<VideoEntity>> = _liveSearchResults.asStateFlow()

    internal val _categoryVideos = MutableStateFlow<List<VideoEntity>>(emptyList())
    internal val categoryVideos: StateFlow<List<VideoEntity>> = _categoryVideos.asStateFlow()

    internal val DEFAULT_CREATORS = listOf<String>()
    internal val _subscribedCreators = MutableStateFlow<List<String>>(emptyList())
    internal val subscribedCreators: StateFlow<List<String>> = _subscribedCreators.asStateFlow()
    internal val _dislikedVideoIds = MutableStateFlow<Set<String>>(emptySet())
    internal val dislikedVideoIds: StateFlow<Set<String>> = _dislikedVideoIds.asStateFlow()

    internal val _algorithmSettings = MutableStateFlow(AlgorithmSettings())
    internal val algorithmSettings: StateFlow<com.example.data.repository.AlgorithmSettings> = _algorithmSettings.asStateFlow()

    internal val _feedBuffer = MutableStateFlow<List<VideoEntity>>(emptyList())
    internal val MIN_BUFFER_THRESHOLD = 16

    internal var feedBatchIndex = 0

    internal val _searchCache = java.util.concurrent.ConcurrentHashMap<String, List<VideoEntity>>()
    internal var channelBatchIndex = 0
    internal val _isLoadingMore = MutableStateFlow(false)
    internal val isLoadingMoreFlow: StateFlow<Boolean> = _isLoadingMore.asStateFlow()
    internal var isLoadingMore: Boolean
        get() = _isLoadingMore.value
        set(value) { _isLoadingMore.value = value }
    internal val _hasMoreResults = MutableStateFlow(true)
    internal val hasMoreResults: StateFlow<Boolean> = _hasMoreResults.asStateFlow()
    internal val selectedSubscribedChannel = MutableStateFlow("")
    internal val categories: StateFlow<List<PlaylistCategoryEntity>> = repository.categories
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
    internal val videos: StateFlow<List<VideoEntity>> = combine(
        repository.allVideos.debounce(150L),
        repository.mutedChannels,
        searchQuery,
        selectedCategory
    ) { all, mutedList, query, category ->
        val mutedSet = mutedList.map { it.channelName.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        var filtered = all.filter { video ->
            val chan = video.channelName.trim().lowercase()
            chan !in mutedSet &&
            mutedSet.none { it == chan || (it.length >= 3 && chan.contains(it)) } &&
            !YouTubeUtils.isForeignLanguageContent(video.title, video.channelName)
        }
        val isSpecialFilter = category == "All" ||
            category.contains("Latest", ignoreCase = true) ||
            category.contains("Watch Later", ignoreCase = true) ||
            category.contains("Favorite", ignoreCase = true) ||
            category.contains("Star", ignoreCase = true) ||
            category == "🔔 Subscriptions" ||
            category.contains("24h", ignoreCase = true) ||
            category.contains("24 hours", ignoreCase = true) ||
            category.contains("Last 24", ignoreCase = true) ||
            category.equals("Today", ignoreCase = true) ||
            category.contains("hour", ignoreCase = true) ||
            category.contains("week", ignoreCase = true) ||
            category.contains("month", ignoreCase = true)
        if (!isSpecialFilter) {
            filtered = filtered.filter { it.category.equals(category, ignoreCase = true) }
        }
        if (query.isNotBlank()) {
            val trimmedQuery = query.trim()
            val extractedId = YouTubeUtils.extractVideoId(trimmedQuery)
            filtered = filtered.filter {
                it.title.contains(trimmedQuery, ignoreCase = true) ||
                it.channelName.contains(trimmedQuery, ignoreCase = true) ||
                it.category.contains(trimmedQuery, ignoreCase = true) ||
                it.youtubeId.equals(trimmedQuery, ignoreCase = true) ||
                (extractedId != null && it.youtubeId.equals(extractedId, ignoreCase = true))
            }
        }
        filtered
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)
    .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    internal val favoriteVideos: StateFlow<List<VideoEntity>> = repository.favoriteVideos
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    internal val watchLaterVideos: StateFlow<List<VideoEntity>> = repository.watchLaterVideos
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    internal val watchHistory: StateFlow<List<VideoEntity>> = repository.watchHistory
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Immediate in-memory watched IDs (synced synchronously on play / pause / exit / end)
    internal val _inMemoryWatchedIds = MutableStateFlow<Set<String>>(emptySet())

    internal val watchedVideoIds: StateFlow<Set<String>> = kotlinx.coroutines.flow.combine(
        repository.watchHistory,
        _inMemoryWatchedIds
    ) { history, inMemory ->
        val historyIds = history.filter { it.lastWatchedTimestamp > 0L || it.lastPositionSeconds > 0 }.map { it.youtubeId }.toSet()
        historyIds + inMemory
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    internal val lastVpsNotifyTimeMap = java.util.concurrent.ConcurrentHashMap<String, Long>()

    internal val _activeVideoId = MutableStateFlow<String?>(null)
    internal val activeVideoId: StateFlow<String?> = _activeVideoId.asStateFlow()

    internal val _isPlayingAsShort = MutableStateFlow<Boolean?>(null)
    internal val isPlayingAsShort: StateFlow<Boolean?> = _isPlayingAsShort.asStateFlow()

    internal val _isPlayerPlaying = MutableStateFlow<Boolean>(true)
    internal val isPlayerPlaying: StateFlow<Boolean> = _isPlayerPlaying.asStateFlow()

    internal val _playerCommand = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 5)
    internal val playerCommand: kotlinx.coroutines.flow.SharedFlow<String> = _playerCommand.asSharedFlow()

    internal val _activeVideo = MutableStateFlow<VideoEntity?>(null)
    internal val activeVideo: StateFlow<VideoEntity?> = _activeVideo.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val activeNotes: StateFlow<List<VideoNoteEntity>> = _activeVideoId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList())
        else repository.getNotesForVideo(id)
    }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    internal val _shortsQueue = MutableStateFlow<List<VideoEntity>>(emptyList())
    internal val shortsQueue: StateFlow<List<VideoEntity>> = _shortsQueue.asStateFlow()

    // Non-repeating Shorts Session History:
    // Tracks every Short played in session order so scroll-down NEVER repeats a short,
    // while scroll-up steps backward through the exact history stack.
    internal val _watchedShortsHistory = mutableListOf<VideoEntity>()
    internal var _currentShortHistoryIndex = -1
    internal val _seenShortIds = mutableSetOf<String>()

}
