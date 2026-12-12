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

class YouTubeViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val repository = YouTubeRepository(db.videoDao(), db.videoNoteDao(), db.playlistCategoryDao(), db.mutedChannelDao())

    private val prefs = application.getSharedPreferences("google_accounts_prefs", android.content.Context.MODE_PRIVATE)

    val mutedChannels: StateFlow<List<com.example.data.model.MutedChannelEntity>> = repository.mutedChannels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadedVideos: StateFlow<List<VideoEntity>> = repository.downloadedVideos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadProgressMap: StateFlow<Map<String, Int>> = com.example.data.remote.VideoDownloadManager.downloadProgressMap

    fun downloadVideo(video: VideoEntity, onComplete: () -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            repository.saveVideo(video)
            com.example.data.remote.VideoDownloadManager.downloadVideo(
                context = getApplication(),
                video = video,
                targetResolution = _algorithmSettings.value.downloadResolution,
                onSuccess = { localPath, sizeMb ->
                    viewModelScope.launch {
                        repository.updateDownloadStatus(video.youtubeId, true, localPath, sizeMb)
                        if (_activeVideo.value?.youtubeId == video.youtubeId) {
                            _activeVideo.value = _activeVideo.value?.copy(
                                isDownloaded = true,
                                localFilePath = localPath,
                                downloadSizeMb = sizeMb
                            )
                        }
                        onComplete()
                    }
                },
                onError = { err ->
                    viewModelScope.launch { onError(err) }
                }
            )
        }
    }

    fun deleteDownloadedVideo(video: VideoEntity) {
        viewModelScope.launch {
            com.example.data.remote.VideoDownloadManager.deleteDownloadedVideo(getApplication(), video.youtubeId, video.localFilePath)
            repository.updateDownloadStatus(video.youtubeId, false, "", 0.0f)
            if (_activeVideo.value?.youtubeId == video.youtubeId) {
                _activeVideo.value = _activeVideo.value?.copy(
                    isDownloaded = false,
                    localFilePath = "",
                    downloadSizeMb = 0.0f
                )
            }
        }
    }

    fun checkAndCleanExpiredDownloads() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val list = repository.downloadedVideos.first()
            com.example.data.remote.VideoDownloadManager.cleanExpiredDownloads(
                context = getApplication(),
                autoDeleteSetting = _algorithmSettings.value.autoDeleteDownloads,
                downloadedVideos = list,
                onVideoDeleted = { deletedId ->
                    repository.updateDownloadStatus(deletedId, false, "", 0.0f)
                }
            )
        }
    }

    fun permanentlyDeleteChannel(channelName: String) {
        val trimmed = channelName.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // 1. Persist to Room muted_channels and delete all videos from Room videos table
            repository.permanentlyDeleteChannel(trimmed)

            // 2. Add to algorithm blocked keywords if not present
            val currentSettings = _algorithmSettings.value
            val currentBlocked = currentSettings.blockedKeywords.toMutableList()
            if (!currentBlocked.any { it.equals(trimmed, ignoreCase = true) }) {
                currentBlocked.add(trimmed)
                updateAlgorithmSettings(currentSettings.copy(blockedKeywords = currentBlocked))
            }

            // 3. Remove from subscribed creators and profile
            removeSubscribedCreator(trimmed)

            // 4. Reset selectedSubscribedChannel if it was this channel
            if (selectedSubscribedChannel.value.equals(trimmed, ignoreCase = true)) {
                selectedSubscribedChannel.value = ""
            }

            // 5. Instantly purge from in-memory video lists
            val lowerTrimmed = trimmed.lowercase()
            _categoryVideos.value = _categoryVideos.value.filter {
                val chan = it.channelName.trim().lowercase()
                chan != lowerTrimmed && !chan.contains(lowerTrimmed)
            }
            _liveSearchResults.value = _liveSearchResults.value.filter {
                val chan = it.channelName.trim().lowercase()
                chan != lowerTrimmed && !chan.contains(lowerTrimmed)
            }
            _shortsQueue.value = _shortsQueue.value.filter {
                val chan = it.channelName.trim().lowercase()
                chan != lowerTrimmed && !chan.contains(lowerTrimmed)
            }
            _feedBuffer.value = _feedBuffer.value.filter {
                val chan = it.channelName.trim().lowercase()
                chan != lowerTrimmed && !chan.contains(lowerTrimmed)
            }
            _searchCache.clear()
        }
    }

    fun muteChannel(channelName: String) {
        permanentlyDeleteChannel(channelName)
    }

    fun unmuteChannel(channelName: String) {
        val trimmed = channelName.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            repository.unmuteChannel(trimmed)
            val currentSettings = _algorithmSettings.value
            val currentBlocked = currentSettings.blockedKeywords.filter { !it.equals(trimmed, ignoreCase = true) }
            updateAlgorithmSettings(currentSettings.copy(blockedKeywords = currentBlocked))
            refreshFeed()
        }
    }

    // Google Auth Account state & Saved Multi-Account List
    private val _googleAccount = MutableStateFlow(GoogleAccount(isSignedIn = false))
    val googleAccount: StateFlow<GoogleAccount> = _googleAccount.asStateFlow()

    private val _savedAccounts = MutableStateFlow<List<GoogleAccount>>(emptyList())
    val savedAccounts: StateFlow<List<GoogleAccount>> = _savedAccounts.asStateFlow()

    init {
        loadSavedAccounts()
        viewModelScope.launch {
            repository.cleanupStaleRecommendations()
            try {
                repository.deleteVideoById("RTWDJ1tUPKs")
            } catch (e: Exception) { }
        }
    }

    fun deriveDisplayNameFromEmail(email: String): String {
        if (email.isBlank() || !email.contains("@")) return ""
        val rawUsername = email.substringBefore("@")
        // Remove trailing digits e.g. "Joeblack10810" -> "Joeblack"
        val withoutDigits = rawUsername.replace(Regex("\\d+$"), "")
        val base = if (withoutDigits.isNotBlank()) withoutDigits else rawUsername
        // Replace separators (., _, -, +) with space
        var spaced = base.replace(Regex("[._\\-+]+"), " ")
        // Split camelCase e.g. "JoeBlack" -> "Joe Black"
        spaced = spaced.replace(Regex("([a-z])([A-Z])"), "$1 $2")
        val words = spaced.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return base
        return words.joinToString(" ") { word ->
            word.lowercase().replaceFirstChar { if (it.isJavaIdentifierStart()) it.titlecase() else it.toString() }
        }
    }

    fun deriveInitials(name: String, email: String = ""): String {
        val cleanName = name.trim()
        val isGenericName = cleanName.isBlank() ||
                cleanName.equals("Guest User", ignoreCase = true) ||
                cleanName.equals("Google User", ignoreCase = true) ||
                cleanName.equals("Local User", ignoreCase = true) ||
                cleanName.equals("Guest", ignoreCase = true) ||
                cleanName.equals("User", ignoreCase = true)

        if (!isGenericName) {
            val parts = cleanName.split(Regex("[\\s._\\-]+")).filter { it.isNotBlank() }
            if (parts.size >= 2) {
                val first = parts[0].firstOrNull()?.uppercaseChar() ?: ""
                val second = parts[1].firstOrNull()?.uppercaseChar() ?: ""
                val res = "$first$second"
                if (res.isNotBlank()) return res
            } else if (parts.size == 1) {
                val word = parts[0]
                val caps = word.filter { it.isUpperCase() }
                if (caps.length >= 2) {
                    return caps.take(2)
                }
                return word.take(2).uppercase()
            }
        }

        if (email.isNotBlank() && email != "local@vixz.app") {
            val derived = deriveDisplayNameFromEmail(email)
            if (derived.isNotBlank()) {
                val parts = derived.split(Regex("\\s+")).filter { it.isNotBlank() }
                if (parts.size >= 2) {
                    val first = parts[0].firstOrNull()?.uppercaseChar() ?: ""
                    val second = parts[1].firstOrNull()?.uppercaseChar() ?: ""
                    return "$first$second"
                } else if (parts.size == 1) {
                    return parts[0].take(2).uppercase()
                }
            }
        }

        return if (!isGenericName) cleanName.take(1).uppercase() else ""
    }

    private fun loadSavedAccounts() {
        val savedJson = prefs.getString("accounts_list", "") ?: ""
        val accountsList = mutableListOf<GoogleAccount>()

        if (savedJson.isNotBlank()) {
            try {
                val lines = savedJson.split(";")
                for (line in lines) {
                    val parts = line.split("|")
                    if (parts.size >= 2) {
                        var name = parts[0].trim()
                        val email = parts[1].trim()
                        val avatarUrl = if (parts.size >= 3) parts[2].trim() else ""

                        val isGeneric = name.isBlank() ||
                                name.equals("Guest User", ignoreCase = true) ||
                                name.equals("Google User", ignoreCase = true) ||
                                name.equals("Local User", ignoreCase = true) ||
                                name.equals("Guest", ignoreCase = true)

                        if (isGeneric && email.isNotBlank() && email != "local@vixz.app") {
                            val derived = deriveDisplayNameFromEmail(email)
                            if (derived.isNotBlank()) name = derived
                        }

                        val initials = deriveInitials(name, email)
                        val isValidEmail = email.isNotBlank() && email != "local@vixz.app"
                        accountsList.add(
                            GoogleAccount(
                                name = name,
                                email = email,
                                avatarInitials = initials,
                                avatarUrl = avatarUrl,
                                isSignedIn = isValidEmail
                            )
                        )
                    }
                }
            } catch (e: Exception) {}
        }

        // Filter out any dummy account if real accounts exist
        val realAccounts = accountsList.filter { it.email.isNotBlank() && it.email != "local@vixz.app" }
        val finalList = if (realAccounts.isNotEmpty()) realAccounts else accountsList

        _savedAccounts.value = finalList

        // Restore last signed-in account automatically
        val lastEmail = prefs.getString("last_email", "") ?: ""
        val activeAccount = finalList.find { it.email == lastEmail }
            ?: finalList.firstOrNull { it.isSignedIn }
            ?: GoogleAccount(isSignedIn = false)

        _googleAccount.value = activeAccount

        // Persist sanitized accounts list
        if (finalList.isNotEmpty()) {
            val encoded = finalList.joinToString(";") { "${it.name}|${it.email}|${it.avatarUrl}" }
            prefs.edit().putString("accounts_list", encoded).apply()
        }
    }

    fun signInGoogle(name: String, email: String, avatarUrl: String = "") {
        val cleanEmail = email.trim()
        var cleanName = name.trim()

        val isGeneric = cleanName.isBlank() ||
                cleanName.equals("Guest User", ignoreCase = true) ||
                cleanName.equals("Google User", ignoreCase = true) ||
                cleanName.equals("Local User", ignoreCase = true) ||
                cleanName.equals("Guest", ignoreCase = true)

        if (isGeneric && cleanEmail.isNotBlank() && cleanEmail != "local@vixz.app") {
            val derived = deriveDisplayNameFromEmail(cleanEmail)
            if (derived.isNotBlank()) cleanName = derived
        }
        if (cleanName.isBlank()) cleanName = "User"

        val initials = deriveInitials(cleanName, cleanEmail)

        val newAcc = GoogleAccount(
            name = cleanName,
            email = cleanEmail,
            avatarInitials = initials,
            avatarUrl = avatarUrl,
            isSignedIn = cleanEmail.isNotBlank()
        )

        _googleAccount.value = newAcc

        // Update persistent accounts list
        val currentList = _savedAccounts.value.toMutableList()
        currentList.removeAll { it.email.equals(cleanEmail, ignoreCase = true) }
        currentList.add(0, newAcc)
        _savedAccounts.value = currentList

        // Persist to SharedPreferences
        val encoded = currentList.joinToString(";") { "${it.name}|${it.email}|${it.avatarUrl}" }
        prefs.edit()
            .putString("accounts_list", encoded)
            .putString("last_email", cleanEmail)
            .apply()

        // Automatically trigger Google Account Real Playlists & Channel Subscriptions Sync!
        syncGoogleAccountData()
    }

    fun switchAccount(acc: GoogleAccount) {
        _googleAccount.value = acc
        prefs.edit().putString("last_email", acc.email).apply()
        syncGoogleAccountData()
    }

    fun removeAccount(email: String) {
        val currentList = _savedAccounts.value.toMutableList()
        currentList.removeAll { it.email.equals(email, ignoreCase = true) }
        _savedAccounts.value = currentList
        val encoded = currentList.joinToString(";") { "${it.name}|${it.email}|${it.avatarUrl}" }
        prefs.edit().putString("accounts_list", encoded).apply()

        if (_googleAccount.value.email.equals(email, ignoreCase = true)) {
            if (currentList.isNotEmpty()) {
                switchAccount(currentList.first())
            } else {
                signOutGoogle()
            }
        }
    }

    fun syncGoogleAccountData() {
        val current = _googleAccount.value
        if (!current.isSignedIn || current.email.isBlank()) return

        viewModelScope.launch {
            com.example.data.remote.GoogleAccountSyncService.syncUserAccountData(
                email = current.email,
                videoDao = db.videoDao(),
                categoryDao = db.playlistCategoryDao(),
                onSubscriptionsFetched = { fetchedSubs ->
                    mergeIncomingSubscriptions(fetchedSubs)
                }
            )
            refreshFeed()
        }
    }

    fun signOutGoogle() {
        _googleAccount.value = GoogleAccount(
            name = "Guest",
            email = "",
            avatarInitials = "",
            avatarUrl = "",
            isSignedIn = false
        )
        prefs.edit().remove("last_email").apply()
    }

    // Search query & Category filter state
    val searchQuery = MutableStateFlow("")
    val selectedCategory = MutableStateFlow("⚡ Latest") // Default is strictly "Latest"
    val selectedTimeFilter = MutableStateFlow("Any Time")
    val selectedDurationFilter = MutableStateFlow("Any Duration")
    val selectedTypeFilter = MutableStateFlow("All")
    val searchSortOption = MutableStateFlow("Latest") // "Latest" (Default), "Most Viewed", "Longest", "Shortest", "Oldest", "Top Rated", "Relevance"

    fun setSearchQuery(query: String) {
        searchQuery.value = query
        if (query.isNotBlank()) {
            selectedSubscribedChannel.value = ""
        }
    }

    fun setSearchSortOption(option: String) {
        val normalized = com.example.data.remote.YouTubeLiveSearchService.normalizeSortOption(option)
        if (searchSortOption.value == normalized) return
        searchSortOption.value = normalized
        val current = _liveSearchResults.value
        if (current.isNotEmpty()) {
            _liveSearchResults.value = sortVideos(current, normalized)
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

    private var currentSearchBatchIndex = 0

    // Adverts (Ads ON / OFF) Settings state
    private val _areAdvertsEnabled = MutableStateFlow(false) // Default AdBlock Active (Adverts OFF)
    val areAdvertsEnabled: StateFlow<Boolean> = _areAdvertsEnabled.asStateFlow()

    fun setAdvertsEnabled(enabled: Boolean) {
        _areAdvertsEnabled.value = enabled
    }

    // Real Live YouTube Search & Category Results state
    private val _liveSearchResults = MutableStateFlow<List<VideoEntity>>(emptyList())
    val liveSearchResults: StateFlow<List<VideoEntity>> = _liveSearchResults.asStateFlow()

    private val _categoryVideos = MutableStateFlow<List<VideoEntity>>(emptyList())
    val categoryVideos: StateFlow<List<VideoEntity>> = _categoryVideos.asStateFlow()

    private fun saveAlgorithmSettings(settings: com.example.data.repository.AlgorithmSettings) {
        val algoPrefs = getApplication<android.app.Application>().getSharedPreferences("algo_prefs", android.content.Context.MODE_PRIVATE)
        algoPrefs.edit()
            .putFloat("creator_weight", settings.creatorWeight)
            .putFloat("discovery_ratio", settings.discoveryRatio)
            .putString("shorts_mode", settings.shortsMode)
            .putInt("min_duration", settings.minDurationMinutes)
            .putString("freshness_decay", settings.freshnessDecay)
            .putString("auto_delete", settings.autoDeleteDownloads)
            .putString("download_resolution", settings.downloadResolution)
            .putStringSet("blocked_keywords", settings.blockedKeywords.toSet())
            .putStringSet("boosted_topics", settings.boostedTopics.toSet())
            .putStringSet("demoted_creators", settings.demotedCreators.toSet())
            .putInt("subscription_limit", settings.subscriptionLimit)
            .apply()
    }

    private fun loadAlgorithmSettings(): com.example.data.repository.AlgorithmSettings {
        val algoPrefs = getApplication<android.app.Application>().getSharedPreferences("algo_prefs", android.content.Context.MODE_PRIVATE)
        return com.example.data.repository.AlgorithmSettings(
            creatorWeight = algoPrefs.getFloat("creator_weight", 0.7f),
            discoveryRatio = algoPrefs.getFloat("discovery_ratio", 0.2f),
            shortsMode = algoPrefs.getString("shorts_mode", "Carousel") ?: "Carousel",
            minDurationMinutes = algoPrefs.getInt("min_duration", 0),
            freshnessDecay = algoPrefs.getString("freshness_decay", "Medium") ?: "Medium",
            autoDeleteDownloads = algoPrefs.getString("auto_delete", "Never") ?: "Never",
            downloadResolution = algoPrefs.getString("download_resolution", "720p") ?: "720p",
            blockedKeywords = algoPrefs.getStringSet("blocked_keywords", emptySet())?.toList() ?: emptyList(),
            boostedTopics = algoPrefs.getStringSet("boosted_topics", emptySet())?.toList() ?: emptyList(),
            demotedCreators = algoPrefs.getStringSet("demoted_creators", emptySet())?.toList() ?: emptyList(),
            subscriptionLimit = algoPrefs.getInt("subscription_limit", 20)
        )
    }

    // Subscribed Creators Management (Add, Remove, Rename)
    private val DEFAULT_CREATORS = listOf<String>()

    private fun loadDefaultSubscriptionsFromAssets(): List<String> {
        return try {
            val context = getApplication<android.app.Application>()
            context.assets.open("default_subscriptions.json").bufferedReader().use { reader ->
                val jsonArray = org.json.JSONArray(reader.readText())
                val result = mutableListOf<String>()
                for (i in 0 until jsonArray.length()) {
                    val s = jsonArray.optString(i, "").trim()
                    if (s.isNotBlank()) result.add(s)
                }
                result
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveSubscribedCreators(creators: List<String>) {
        val prefs = getApplication<android.app.Application>().getSharedPreferences("creator_prefs", android.content.Context.MODE_PRIVATE)
        prefs.edit().putStringSet("subscribed_creators", creators.toSet()).apply()
    }

    private fun loadSubscribedCreators(): List<String> {
        val prefs = getApplication<android.app.Application>().getSharedPreferences("creator_prefs", android.content.Context.MODE_PRIVATE)

        val saved = prefs.getStringSet("subscribed_creators", null)
        val ordered = mutableListOf<String>()

        if (saved != null && saved.isNotEmpty()) {
            saved.forEach { ch ->
                val trimmed = ch.trim()
                if (trimmed.isNotBlank() && !ordered.any { it.equals(trimmed, ignoreCase = true) }) {
                    ordered.add(trimmed)
                }
            }
        }

        if (ordered.isEmpty()) {
            val assetDefaults = loadDefaultSubscriptionsFromAssets()
            assetDefaults.forEach { ch ->
                val trimmed = ch.trim()
                if (trimmed.isNotBlank() && !ordered.any { it.equals(trimmed, ignoreCase = true) }) {
                    ordered.add(trimmed)
                }
            }
        }

        com.example.data.model.UserProfileData.clearAllSubscribedChannels()
        ordered.forEach { com.example.data.model.UserProfileData.addSubscribedChannel(it) }
        saveSubscribedCreators(ordered)
        return ordered
    }

    private val _subscribedCreators = MutableStateFlow<List<String>>(loadSubscribedCreators())
    val subscribedCreators: StateFlow<List<String>> = _subscribedCreators.asStateFlow()

    private fun saveDislikedVideoIds(ids: Set<String>) {
        val prefs = getApplication<android.app.Application>().getSharedPreferences("algo_prefs", android.content.Context.MODE_PRIVATE)
        prefs.edit().putStringSet("disliked_video_ids", ids).apply()
    }

    private fun loadDislikedVideoIds(): Set<String> {
        val prefs = getApplication<android.app.Application>().getSharedPreferences("algo_prefs", android.content.Context.MODE_PRIVATE)
        return prefs.getStringSet("disliked_video_ids", emptySet()) ?: emptySet()
    }

    private val _dislikedVideoIds = MutableStateFlow<Set<String>>(loadDislikedVideoIds())
    val dislikedVideoIds: StateFlow<Set<String>> = _dislikedVideoIds.asStateFlow()

    private val _algorithmSettings = MutableStateFlow(loadAlgorithmSettings())
    val algorithmSettings: StateFlow<com.example.data.repository.AlgorithmSettings> = _algorithmSettings.asStateFlow()

    fun updateAlgorithmSettings(newSettings: com.example.data.repository.AlgorithmSettings) {
        val limitChanged = _algorithmSettings.value.subscriptionLimit != newSettings.subscriptionLimit
        _algorithmSettings.value = newSettings
        saveAlgorithmSettings(newSettings)
        checkAndCleanExpiredDownloads()
        if (limitChanged) {
            _subscribedCreators.value = loadSubscribedCreators()
            refreshTrendingFeed()
        }
    }

    // Background continuous feed buffer for seamless, instant infinite scrolling
    private val _feedBuffer = MutableStateFlow<List<VideoEntity>>(emptyList())
    private val MIN_BUFFER_THRESHOLD = 16

    private var feedBatchIndex = 0

    fun isChannelBlockedInMemory(channelName: String): Boolean {
        val trimmed = channelName.trim().lowercase()
        if (trimmed.isBlank()) return false
        val blockedNames = mutedChannels.value.map { it.channelName.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val algoBlocked = _algorithmSettings.value.blockedKeywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        return trimmed in blockedNames ||
               blockedNames.any { it == trimmed || (it.length >= 3 && trimmed.contains(it)) } ||
               trimmed in algoBlocked ||
               algoBlocked.any { it == trimmed || (it.length >= 3 && trimmed.contains(it)) }
    }

    private fun replenishFeedBufferAsync() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val profileBatch = com.example.data.remote.YouTubeLiveSearchService.fetchSubscribedProfileFeed(
                    subscribedChannels = _subscribedCreators.value,
                    batchIndex = 0,
                    batchSize = 30,
                    forceRefresh = false
                )
                val discoveryBatch = com.example.data.remote.YouTubeLiveSearchService.fetchIntelligentDiscoveryVideos(_subscribedCreators.value)
                val combined = (profileBatch + discoveryBatch)

                val disliked = _dislikedVideoIds.value
                val watched = watchedVideoIds.value
                val fresh = combined
                    .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    .filter { !isChannelBlockedInMemory(it.channelName) }
                    .filter { it.youtubeId !in disliked && it.youtubeId !in watched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                    .distinctBy { it.youtubeId }

                if (fresh.isNotEmpty()) {
                    val latestWatched = watchedVideoIds.value
                    val currentIds = _categoryVideos.value.map { it.youtubeId }.toSet()
                    val newUnique = fresh.filter { it.youtubeId !in currentIds && it.youtubeId !in latestWatched }
                    if (newUnique.isNotEmpty()) {
                        _categoryVideos.value = (_categoryVideos.value + newUnique)
                            .filter { it.youtubeId !in latestWatched }
                            .distinctBy { it.youtubeId }
                            .take(150)
                        repository.saveVideos(newUnique)
                    }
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
        // 0. Seed default topic categories into Room DB on first run if not already present
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val topicPrefs = getApplication<android.app.Application>().getSharedPreferences("topic_prefs", android.content.Context.MODE_PRIVATE)
                val seeded = topicPrefs.getBoolean("has_seeded_topics_v3", false)
                val currentCats = repository.categories.first()
                if (!seeded && currentCats.isEmpty()) {
                    val defaultCategories = listOf(
                        PlaylistCategoryEntity(name = "Tech & Code", iconName = "Code", colorHex = "#2196F3"),
                        PlaylistCategoryEntity(name = "Music", iconName = "MusicNote", colorHex = "#E91E63"),
                        PlaylistCategoryEntity(name = "Tutorials", iconName = "School", colorHex = "#4CAF50"),
                        PlaylistCategoryEntity(name = "Gaming", iconName = "Gamepad", colorHex = "#FF9800"),
                        PlaylistCategoryEntity(name = "Focus & Ambient", iconName = "Headphones", colorHex = "#9C27B0")
                    )
                    defaultCategories.forEach { repository.addCategory(it) }
                }
                topicPrefs.edit().putBoolean("has_seeded_topics_v3", true).apply()
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "Topic seeding error: ${e.message}")
            }
        }

        // 1. Instant 0ms Cache Load on Startup & Thorough Database Purge of Unsubscribed/Foreign Content
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val cached = repository.getAllVideosDirect()
            if (cached.isNotEmpty()) {
                val subscribedSet = _subscribedCreators.value.map { it.lowercase().trim() }.toSet()
                // Only filter by subscription when the user actually has subscriptions set up.
                // With an empty subscription list (fresh install / no creators added yet) we keep
                // everything in the DB so the feed isn't erroneously wiped on first launch.
                val hasSubscriptions = subscribedSet.isNotEmpty()

                val (keepVideos, junkVideos) = cached.partition { video ->
                    !YouTubeUtils.isForeignLanguageContent(video.title, video.channelName)
                }

                val watched = watchedVideoIds.value
                val valid = keepVideos.filter {
                    it.youtubeId !in _dislikedVideoIds.value &&
                    it.youtubeId !in watched &&
                    it.lastWatchedTimestamp == 0L &&
                    it.lastPositionSeconds == 0
                }.sortedWith(
                    compareByDescending<VideoEntity> { video ->
                        val ch = video.channelName.lowercase().trim()
                        hasSubscriptions && subscribedSet.any { sub -> ch.contains(sub) || sub.contains(ch) }
                    }.thenBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                ).take(150)
                if (valid.isNotEmpty()) {
                    _categoryVideos.value = valid
                    valid.firstOrNull()?.let { top ->
                        com.example.data.remote.YouTubeStreamExtractor.prewarmStream(top.youtubeId, viewModelScope)
                    }
                }

                if (junkVideos.isNotEmpty()) {
                    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        kotlinx.coroutines.delay(2500L)
                        junkVideos.take(200).forEach { junk ->
                            try { repository.deleteVideo(junk) } catch (e: Exception) { }
                        }
                    }
                }
            }
            checkAndCleanExpiredDownloads()
        }

        // 2. Continuous background updater: keeps the feed buffer refreshed with subscribed creator content
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            while (coroutineContext.isActive) {
                try {
                    if ((selectedCategory.value == "All" || selectedCategory.value.contains("Latest", ignoreCase = true)) && searchQuery.value.isBlank() && selectedSubscribedChannel.value.isBlank()) {
                        if (_categoryVideos.value.size < MIN_BUFFER_THRESHOLD) {
                            replenishFeedBufferAsync()
                        }
                    }
                } catch (e: Exception) { }
                kotlinx.coroutines.delay(60_000L) // check every 60s in background
            }
        }

        // 3. Search: SWR Flow (Instant In-Memory Cache -> Instant Local DB Matches -> Smooth Background Network Search)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            kotlinx.coroutines.flow.combine(
                searchQuery.debounce(100L),
                searchSortOption,
                selectedTimeFilter,
                selectedDurationFilter,
                selectedTypeFilter
            ) { query, sort, timeFilter, durationFilter, typeFilter ->
                SearchFilterRequest(query, sort, timeFilter, durationFilter, typeFilter)
            }
                .collectLatest { (query, sort, timeFilter, durationFilter, typeFilter) ->
                    val trimmed = query.trim()
                    if (trimmed.isNotBlank()) {
                        currentSearchBatchIndex = 0
                        val cacheKey = "${trimmed.lowercase()}:$sort:$timeFilter:$durationFilter:$typeFilter"

                        // Step 0: Check Instant In-Memory Cache first (<1ms)
                        val memoryCached = _searchCache[cacheKey]
                        if (!memoryCached.isNullOrEmpty()) {
                            _liveSearchResults.value = memoryCached
                        } else {
                            // Step A: Instant cached search results from Room DB
                            val cachedMatches = repository.searchVideosDirect(trimmed)
                            if (cachedMatches.isNotEmpty()) {
                                _liveSearchResults.value = sortVideos(cachedMatches, sort)
                            }
                        }

                        // Step B: Live Network Search in background without blocking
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
                                val sorted = sortVideos(realVideos.distinctBy { it.youtubeId }, normalizedSort)
                                _liveSearchResults.value = sorted
                                _searchCache[cacheKey] = sorted
                                repository.saveVideos(sorted)
                                sorted.firstOrNull()?.let { top ->
                                    com.example.data.remote.YouTubeStreamExtractor.prewarmStream(top.youtubeId, viewModelScope)
                                }
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("YouTubeViewModel", "Search error: ${e.message}")
                        }
                    } else {
                        _liveSearchResults.value = emptyList()
                    }
                }
        }

        // 4. Category / Home: Live Network First with Freshness Guarantee
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            selectedCategory.collectLatest { category ->
                feedBatchIndex = 0
                if (category.contains("Watch Later", ignoreCase = true) ||
                    category.contains("Favorite", ignoreCase = true) ||
                    category.contains("Star", ignoreCase = true)) {
                    return@collectLatest
                }
                try {
                    // Step A: Instant Local DB Cache (<1ms)
                    val cached = if (category == "All" || category.contains("Latest", ignoreCase = true)) {
                        repository.getAllVideosDirect()
                    } else {
                        val byCat = repository.getVideosByCategoryDirect(category)
                        if (byCat.isNotEmpty()) {
                            byCat
                        } else {
                            repository.searchVideosDirect(category)
                        }
                    }
                    val watched = watchedVideoIds.value
                    val validCached = cached.filter {
                        it.youtubeId !in _dislikedVideoIds.value &&
                        it.youtubeId !in watched &&
                        it.lastWatchedTimestamp == 0L &&
                        it.lastPositionSeconds == 0 &&
                        !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName)
                    }.sortedWith(compareBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) })
                    val isHomeFeed = category == "All" || category.contains("Latest", ignoreCase = true)
                    if (!isHomeFeed || validCached.isNotEmpty()) {
                        _categoryVideos.value = validCached
                    }
                    if (validCached.isNotEmpty()) {
                        validCached.firstOrNull()?.let { top ->
                            com.example.data.remote.YouTubeStreamExtractor.prewarmStream(top.youtubeId, viewModelScope)
                        }
                    }

                    // Step B: Parallel Live Network Sync with Progressive First-Wave Emission
                    val fetched = if (category == "All" || category.contains("Latest", ignoreCase = true)) {
                        kotlinx.coroutines.coroutineScope {
                            val profileDeferred = async {
                                try {
                                    com.example.data.remote.YouTubeLiveSearchService.fetchSubscribedProfileFeed(
                                        subscribedChannels = _subscribedCreators.value,
                                        batchIndex = 0,
                                        batchSize = 30,
                                        forceRefresh = true,
                                        onBatchUpdate = { wave1 ->
                                            val latestWatched = watchedVideoIds.value
                                            val quickFiltered = wave1
                                                .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                                                .filter { it.youtubeId !in _dislikedVideoIds.value && it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                                            if (quickFiltered.isNotEmpty()) {
                                                val merged = (quickFiltered + _categoryVideos.value)
                                                    .filter { it.youtubeId !in latestWatched }
                                                    .distinctBy { it.youtubeId }
                                                    .sortedWith(compareBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) })
                                                _categoryVideos.value = merged
                                            }
                                        }
                                    )
                                } catch (e: Exception) { emptyList() }
                            }

                            val discoveryDeferred = async {
                                try {
                                    val disc = com.example.data.remote.YouTubeLiveSearchService.fetchIntelligentDiscoveryVideos(_subscribedCreators.value, forceRefresh = true)
                                    val latestWatched = watchedVideoIds.value
                                    val quickDisc = disc
                                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                                        .filter { it.youtubeId !in _dislikedVideoIds.value && it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                                    if (quickDisc.isNotEmpty()) {
                                        val merged = (_categoryVideos.value + quickDisc)
                                            .filter { it.youtubeId !in latestWatched }
                                            .distinctBy { it.youtubeId }
                                            .sortedWith(compareBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) })
                                        _categoryVideos.value = merged
                                    }
                                    disc
                                } catch (e: Exception) { emptyList() }
                            }

                            (profileDeferred.await() + discoveryDeferred.await()).distinctBy { it.youtubeId }
                        }
                    } else {
                        com.example.data.remote.YouTubeLiveSearchService.fetchCategoryFeed(category, forceRefresh = true)
                    }
                    val latestWatched = watchedVideoIds.value
                    val filtered = fetched
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                        .filter { it.youtubeId !in _dislikedVideoIds.value && it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                        .sortedWith(compareBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) })

                    if (filtered.isNotEmpty()) {
                        _categoryVideos.value = filtered
                        repository.saveVideos(filtered)
                        filtered.firstOrNull()?.let { top ->
                            com.example.data.remote.YouTubeStreamExtractor.prewarmStream(top.youtubeId, viewModelScope)
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.e("YouTubeViewModel", "Category fetch error: ${e.message}")
                }
            }
        }

        // 5. VPS Cross-Device Cloud Sync on Startup & Background Periodic Sync
        triggerVpsSync()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            while (isActive) {
                kotlinx.coroutines.delay(180_000L) // Auto-sync every 3 minutes
                triggerVpsSync()
            }
        }

        // 6. Clean up any leftover foreign or non-subscription shorts from database & pre-populate with user's subscriptions (deferred so initial feed renders first)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(2500L)
            try {
                val existing = repository.getAllVideosDirect()
                for (v in existing) {
                    val isStaleShort = v.category == "Shorts" && com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(v.publishedTimeText) > 180L * 86400L
                    val hasBogusLatest = v.publishedTimeText.equals("Latest", ignoreCase = true)
                    if (hasBogusLatest) {
                        if (v.isFavorite || v.isWatchLater || v.isDownloaded) {
                            repository.saveVideo(v.copy(publishedTimeText = ""))
                        } else {
                            repository.deleteVideoById(v.youtubeId)
                        }
                    } else if (!v.isFavorite && !v.isWatchLater && !v.isDownloaded &&
                        (isStaleShort ||
                         com.example.util.YouTubeUtils.isForeignLanguageContent(v.title, v.channelName) ||
                         (v.category == "Shorts" && _subscribedCreators.value.isNotEmpty() && _subscribedCreators.value.none { v.channelName.contains(it, ignoreCase = true) || v.title.contains(it, ignoreCase = true) }))
                    ) {
                        repository.deleteVideoById(v.youtubeId)
                    }
                }

                val initialShorts = com.example.data.remote.YouTubeLiveSearchService.fetchShortsFeed(_subscribedCreators.value)
                val unDisliked = initialShorts.filter { it.youtubeId !in _dislikedVideoIds.value }
                if (unDisliked.isNotEmpty()) {
                    _shortsQueue.value = unDisliked
                    repository.saveVideos(unDisliked)
                }
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "Initial Shorts feed fetch error: ${e.message}")
            }
        }
    }

    fun refreshTrendingFeed() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                feedBatchIndex = 0
                channelBatchIndex = 0
                currentSearchBatchIndex = 0
                selectedSubscribedChannel.value = ""
                searchQuery.value = ""
                selectedCategory.value = "⚡ Latest"
                selectedTimeFilter.value = "Any Time"
                selectedDurationFilter.value = "Any Duration"
                selectedTypeFilter.value = "All"

                com.example.data.remote.YouTubeLiveSearchService.clearCache()

                // 1 & 2. Fetch latest uploads from subscribed channels + discovery in parallel with progressive first-wave UI update
                val watched = watchedVideoIds.value
                val (profileFeed, discoveryFeed) = kotlinx.coroutines.coroutineScope {
                    val profileDeferred = async {
                        try {
                            com.example.data.remote.YouTubeLiveSearchService.fetchSubscribedProfileFeed(
                                subscribedChannels = _subscribedCreators.value,
                                batchIndex = 0,
                                batchSize = 30,
                                forceRefresh = true,
                                onBatchUpdate = { wave1 ->
                                    val latestWatched = watchedVideoIds.value
                                    val quickList = wave1
                                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                                        .filter { it.youtubeId !in _dislikedVideoIds.value && it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                                        .distinctBy { it.youtubeId }
                                        .sortedWith(compareBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) })
                                    if (quickList.isNotEmpty()) {
                                        _categoryVideos.value = quickList
                                    }
                                }
                            )
                        } catch (e: Exception) { emptyList() }
                    }
                    val discoveryDeferred = async {
                        try {
                            com.example.data.remote.YouTubeLiveSearchService.fetchIntelligentDiscoveryVideos(_subscribedCreators.value, forceRefresh = true)
                        } catch (e: Exception) { emptyList() }
                    }
                    profileDeferred.await() to discoveryDeferred.await()
                }
                val combined = (profileFeed + discoveryFeed)
                    .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    .filter { it.youtubeId !in _dislikedVideoIds.value && it.youtubeId !in watched }
                    .distinctBy { it.youtubeId }

                val allCached = try { repository.getAllVideosDirect() } catch (e: Exception) { emptyList() }
                val favList = allCached.filter { it.isFavorite }
                val histList = allCached.filter { it.lastWatchedTimestamp > 0L }

                val latestWatched = watchedVideoIds.value
                val ranked = com.example.data.repository.RecommendationEngine.scoreAndRankVideos(
                    videos = combined,
                    favorites = favList,
                    watchHistory = histList,
                    mutedChannels = mutedChannels.value,
                    dislikedVideoIds = _dislikedVideoIds.value,
                    settings = _algorithmSettings.value
                ).filter { it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }

                if (ranked.isNotEmpty()) {
                    _categoryVideos.value = ranked
                    ranked.forEach { v -> repository.saveVideo(v) }
                }

                // Continuously top up the background buffer
                replenishFeedBufferAsync()
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "Feed refresh error: ${e.message}")
            }
        }
    }

    private var channelBatchIndex = 0
    private var isLoadingMore = false

    fun loadMoreCategoryVideos() {
        val channel = selectedSubscribedChannel.value.trim()
        if (channel.isNotBlank()) {
            loadMoreSubscribedChannelVideos()
            return
        }
        val currentCategory = selectedCategory.value
        val currentQuery = searchQuery.value
        if (currentQuery.isNotBlank()) {
            loadMoreSearchResults()
            return
        }
        if (isLoadingMore) return
        isLoadingMore = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val watched = watchedVideoIds.value
                if (currentCategory == "All") {
                    feedBatchIndex++
                    val profileBatch = try {
                        com.example.data.remote.YouTubeLiveSearchService.fetchSubscribedProfileFeed(subscribedChannels = _subscribedCreators.value, batchIndex = feedBatchIndex, batchSize = 30, forceRefresh = false)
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
                        .filter { it.youtubeId !in _dislikedVideoIds.value && it.youtubeId !in watched }
                        .distinctBy { it.youtubeId }

                    if (combined.isNotEmpty()) {
                        _categoryVideos.value = (_categoryVideos.value + combined).distinctBy { it.youtubeId }
                        combined.forEach { v -> repository.saveVideo(v) }
                    }
                } else {
                    feedBatchIndex++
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
                        .filter { it.youtubeId !in _dislikedVideoIds.value && it.youtubeId !in watched }

                    if (unDisliked.isNotEmpty()) {
                        val updated = (_categoryVideos.value + unDisliked).distinctBy { it.youtubeId }
                        _categoryVideos.value = updated
                        unDisliked.forEach { v -> repository.saveVideo(v) }
                    }
                }
            } finally {
                isLoadingMore = false
            }
        }
    }

    fun loadMoreSubscribedChannelVideos() {
        val channel = selectedSubscribedChannel.value.trim()
        if (channel.isBlank() || isLoadingMore) return
        isLoadingMore = true
        viewModelScope.launch {
            try {
                channelBatchIndex++
                val watched = watchedVideoIds.value
                val newBatch = com.example.data.remote.YouTubeLiveSearchService.fetchChannelVideosBatch(channel, channelBatchIndex)
                    .filter { it.youtubeId !in watched }
                if (newBatch.isNotEmpty()) {
                    val updated = (_categoryVideos.value + newBatch)
                        .distinctBy { it.youtubeId }
                        .sortedWith(
                            compareBy<VideoEntity> { com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                        )
                    _categoryVideos.value = updated
                    newBatch.forEach { v -> repository.saveVideo(v) }
                }
            } finally {
                isLoadingMore = false
            }
        }
    }

    val selectedSubscribedChannel = MutableStateFlow("")

    fun selectSubscribedChannel(channelName: String) {
        selectedSubscribedChannel.value = channelName
        channelBatchIndex = 0
        if (channelName.isNotBlank()) {
            searchQuery.value = ""
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val watched = watchedVideoIds.value
                // Step A: Instant 0ms cached channel videos from local DB
                val cached = repository.getVideosByChannelDirect(channelName)
                    .filter { it.youtubeId !in watched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                if (cached.isNotEmpty()) {
                    _categoryVideos.value = cached.sortedWith(
                        compareBy<VideoEntity> { com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                    )
                }

                // Step B: Parallel Live Channel Fetch from YouTube (Always live & forced fresh)
                val fetchedLatest = com.example.data.remote.YouTubeLiveSearchService.fetchChannelLatestVideos(channelName, forceRefresh = true)
                val latestWatched = watchedVideoIds.value
                val latestVideos = fetchedLatest
                    .filter { it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                if (latestVideos.isNotEmpty()) {
                    val merged = (latestVideos + _categoryVideos.value)
                        .filter { it.youtubeId !in latestWatched }
                        .distinctBy { it.youtubeId }
                        .sortedWith(
                            compareBy<VideoEntity> { com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                        )
                    _categoryVideos.value = merged
                    latestVideos.forEach { v -> repository.saveVideo(v) }
                }
            }
        }
    }

    fun refreshSubscribedChannel(channelName: String) {
        selectSubscribedChannel(channelName)
    }

    fun updateVideoCategory(videoId: String, newCategory: String, newTitle: String? = null) {
        viewModelScope.launch {
            repository.updateVideoCategory(videoId, newCategory, newTitle)
            if (_activeVideo.value?.youtubeId == videoId) {
                val current = _activeVideo.value
                if (current != null) {
                    _activeVideo.value = current.copy(
                        category = newCategory,
                        title = if (!newTitle.isNullOrBlank()) newTitle.trim() else current.title
                    )
                }
            }
        }
    }

    fun loadMoreSearchResults() {
        val currentQuery = searchQuery.value.trim()
        if (currentQuery.isBlank() || isLoadingMore) return
        isLoadingMore = true
        viewModelScope.launch {
            try {
                currentSearchBatchIndex++
                val newBatch = com.example.data.remote.YouTubeLiveSearchService.searchRealYouTubeVideosBatch(
                    query = currentQuery,
                    batchIndex = currentSearchBatchIndex,
                    sortOption = searchSortOption.value,
                    timeFilter = selectedTimeFilter.value,
                    durationFilter = selectedDurationFilter.value,
                    typeFilter = selectedTypeFilter.value
                )
                if (newBatch.isNotEmpty()) {
                    val updated = (_liveSearchResults.value + newBatch).distinctBy { it.youtubeId }
                    _liveSearchResults.value = sortVideos(updated, searchSortOption.value)
                    newBatch.forEach { v -> repository.saveVideo(v) }
                }
            } finally {
                isLoadingMore = false
            }
        }
    }

    // Video streams
    val categories: StateFlow<List<PlaylistCategoryEntity>> = repository.categories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
    val videos: StateFlow<List<VideoEntity>> = combine(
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
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoriteVideos: StateFlow<List<VideoEntity>> = repository.favoriteVideos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val watchLaterVideos: StateFlow<List<VideoEntity>> = repository.watchLaterVideos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val watchHistory: StateFlow<List<VideoEntity>> = repository.watchHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Immediate in-memory watched IDs (synced synchronously on play / pause / exit / end)
    private val _inMemoryWatchedIds = MutableStateFlow<Set<String>>(emptySet())

    val watchedVideoIds: StateFlow<Set<String>> = kotlinx.coroutines.flow.combine(
        repository.watchHistory,
        _inMemoryWatchedIds
    ) { history, inMemory ->
        val historyIds = history.filter { it.lastWatchedTimestamp > 0L || it.lastPositionSeconds > 0 }.map { it.youtubeId }.toSet()
        historyIds + inMemory
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private val lastVpsNotifyTimeMap = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun markVideoAsWatched(
        youtubeId: String,
        positionSeconds: Int = 0,
        title: String = "",
        channel: String = "",
        duration: String = "",
        thumbnail: String = "",
        notifyVps: Boolean = true
    ) {
        if (youtubeId.isBlank()) return
        val cleanId = youtubeId.trim()
        _inMemoryWatchedIds.value = _inMemoryWatchedIds.value + cleanId
        _categoryVideos.value = _categoryVideos.value.filter { it.youtubeId != cleanId }
        _feedBuffer.value = _feedBuffer.value.filter { it.youtubeId != cleanId }
        _shortsQueue.value = _shortsQueue.value.filter { it.youtubeId != cleanId }
        _liveSearchResults.value = _liveSearchResults.value.filter { it.youtubeId != cleanId }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                repository.updatePlaybackPosition(cleanId, positionSeconds)
                if (notifyVps) {
                    val vid = repository.getVideoDirect(cleanId)
                    val finalTitle = title.ifBlank { vid?.title ?: "" }
                    val finalChannel = channel.ifBlank { vid?.channelName ?: "" }
                    val finalDuration = duration.ifBlank { vid?.durationText ?: "" }
                    val finalThumb = thumbnail.ifBlank { vid?.thumbnailUrl ?: "" }
                    lastVpsNotifyTimeMap[cleanId] = System.currentTimeMillis()
                    com.example.data.remote.VpsSyncManager.notifyWatched(
                        context = getApplication(),
                        youtubeId = cleanId,
                        title = finalTitle,
                        channel = finalChannel,
                        duration = finalDuration,
                        thumbnail = finalThumb,
                        positionSeconds = positionSeconds
                    )
                }
                if (_algorithmSettings.value.autoDeleteDownloads.equals("Watched", ignoreCase = true)) {
                    checkAndCleanExpiredDownloads()
                }
            } catch (e: Exception) { }
        }
    }

    fun mergeIncomingSubscriptions(incoming: List<String>) {
        if (incoming.isEmpty()) return

        val current = _subscribedCreators.value
        val ordered = mutableListOf<String>()
        current.forEach { ch -> if (!ordered.any { it.equals(ch, ignoreCase = true) }) ordered.add(ch) }
        incoming.forEach { ch -> if (!ordered.any { it.equals(ch, ignoreCase = true) }) ordered.add(ch) }

        if (ordered != current) {
            _subscribedCreators.value = ordered
            saveSubscribedCreators(ordered)
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                com.example.data.model.UserProfileData.clearAllSubscribedChannels()
                ordered.forEach { com.example.data.model.UserProfileData.addSubscribedChannel(it) }
            }
        }
    }

    fun syncWithVps(onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val res = com.example.data.remote.VpsSyncManager.syncWithServer(
                context = getApplication(),
                videoDao = db.videoDao(),
                subscribedChannels = _subscribedCreators.value,
                onSubscriptionsUpdated = { mergeIncomingSubscriptions(it) },
                onWatchedIdsMerged = { mergedIds ->
                    if (mergedIds.isNotEmpty()) {
                        _inMemoryWatchedIds.value = _inMemoryWatchedIds.value + mergedIds
                        _categoryVideos.value = _categoryVideos.value.filter { it.youtubeId !in mergedIds }
                        _feedBuffer.value = _feedBuffer.value.filter { it.youtubeId !in mergedIds }
                        _shortsQueue.value = _shortsQueue.value.filter { it.youtubeId !in mergedIds }
                        _liveSearchResults.value = _liveSearchResults.value.filter { it.youtubeId !in mergedIds }
                    }
                }
            )
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onResult(res.first, res.second)
            }
        }
    }

    fun triggerVpsSync() {
        syncWithVps()
    }

    // Active playing video state & Shorts mode tracking
    private val _activeVideoId = MutableStateFlow<String?>(null)
    val activeVideoId: StateFlow<String?> = _activeVideoId.asStateFlow()

    private val _isPlayingAsShort = MutableStateFlow<Boolean?>(null)
    val isPlayingAsShort: StateFlow<Boolean?> = _isPlayingAsShort.asStateFlow()

    private val _isPlayerPlaying = MutableStateFlow<Boolean>(true)
    val isPlayerPlaying: StateFlow<Boolean> = _isPlayerPlaying.asStateFlow()

    private val _playerCommand = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 5)
    val playerCommand: kotlinx.coroutines.flow.SharedFlow<String> = _playerCommand.asSharedFlow()

    fun togglePlayPause() {
        _playerCommand.tryEmit("TOGGLE_PLAY_PAUSE")
    }

    fun pausePlayer() {
        _playerCommand.tryEmit("PAUSE")
    }

    fun resumePlayer() {
        _playerCommand.tryEmit("PLAY")
    }

    fun seekBy(seconds: Int) {
        if (seconds > 0) {
            _playerCommand.tryEmit("SEEK_FORWARD_$seconds")
        } else {
            _playerCommand.tryEmit("SEEK_BACKWARD_${-seconds}")
        }
    }

    fun setPlayerPlaying(playing: Boolean) {
        _isPlayerPlaying.value = playing
    }

    private val _activeVideo = MutableStateFlow<VideoEntity?>(null)
    val activeVideo: StateFlow<VideoEntity?> = _activeVideo.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val activeNotes: StateFlow<List<VideoNoteEntity>> = _activeVideoId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList())
        else repository.getNotesForVideo(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _shortsQueue = MutableStateFlow<List<VideoEntity>>(emptyList())
    val shortsQueue: StateFlow<List<VideoEntity>> = _shortsQueue.asStateFlow()

    // Non-repeating Shorts Session History:
    // Tracks every Short played in session order so scroll-down NEVER repeats a short,
    // while scroll-up steps backward through the exact history stack.
    private val _watchedShortsHistory = mutableListOf<VideoEntity>()
    private var _currentShortHistoryIndex = -1
    private val _seenShortIds = mutableSetOf<String>()

    fun playVideo(video: VideoEntity, isShort: Boolean = false) {
        android.util.Log.d("YouTubeViewModel", "playVideo called: id=${video.youtubeId}, isShort=$isShort, title=${video.title}")
        _isPlayerPlaying.value = true
        _isPlayingAsShort.value = isShort
        _activeVideoId.value = video.youtubeId
        _activeVideo.value = video

        val isOffline = video.isDownloaded ||
                com.example.data.remote.VideoDownloadManager.isVideoDownloadedLocally(getApplication(), video.youtubeId, video.localFilePath)

        if (!isOffline) {
            // Only pre-warm remote stream extraction if the video is not downloaded locally
            com.example.data.remote.YouTubeStreamExtractor.prewarmStream(video.youtubeId, viewModelScope)
            val allVideos = _categoryVideos.value
            val currentIndex = allVideos.indexOfFirst { it.youtubeId == video.youtubeId }
            if (currentIndex != -1 && currentIndex + 1 < allVideos.size) {
                val nextVid = allVideos[currentIndex + 1]
                val nextIsOffline = nextVid.isDownloaded ||
                        com.example.data.remote.VideoDownloadManager.isVideoDownloadedLocally(getApplication(), nextVid.youtubeId, nextVid.localFilePath)
                if (!nextIsOffline) {
                    com.example.data.remote.YouTubeStreamExtractor.prewarmStream(nextVid.youtubeId, viewModelScope)
                }
            }
        } else {
            android.util.Log.d("YouTubeViewModel", "playVideo: ${video.youtubeId} is downloaded offline. Skipping remote prewarm.")
        }

        // Immediately filter out from active feed lists and background buffer so returning to feed shows it removed
        val cleanId = video.youtubeId.trim()
        _inMemoryWatchedIds.value = _inMemoryWatchedIds.value + cleanId
        _categoryVideos.value = _categoryVideos.value.filter { it.youtubeId != cleanId }
        _feedBuffer.value = _feedBuffer.value.filter { it.youtubeId != cleanId }
        _shortsQueue.value = _shortsQueue.value.filter { it.youtubeId != cleanId }
        _liveSearchResults.value = _liveSearchResults.value.filter { it.youtubeId != cleanId }

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val existing = repository.getVideoDirect(cleanId)
            val posToKeep = if (video.lastPositionSeconds > 0) {
                video.lastPositionSeconds
            } else {
                existing?.lastPositionSeconds ?: 0
            }
            val watchLaterToKeep = existing?.isWatchLater ?: video.isWatchLater
            val isDownloadedState = (existing?.isDownloaded == true) || video.isDownloaded || isOffline
            val localPathToKeep = existing?.localFilePath?.ifBlank { null } ?: video.localFilePath
            val sizeMbToKeep = if ((existing?.downloadSizeMb ?: 0f) > 0f) existing?.downloadSizeMb ?: 0f else video.downloadSizeMb

            if (_activeVideo.value?.youtubeId == cleanId) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    _activeVideo.value = _activeVideo.value?.copy(
                        lastPositionSeconds = posToKeep,
                        lastWatchedTimestamp = now,
                        isWatchLater = watchLaterToKeep,
                        isDownloaded = isDownloadedState,
                        localFilePath = localPathToKeep,
                        downloadSizeMb = sizeMbToKeep,
                        viewCountText = YouTubeUtils.formatViewCountText(video.viewCountText.ifBlank { existing?.viewCountText.orEmpty() }),
                        publishedTimeText = video.publishedTimeText.ifBlank { existing?.publishedTimeText.orEmpty() }
                    )
                }
            }
            val updated = (existing ?: video).copy(
                lastWatchedTimestamp = now,
                lastPositionSeconds = posToKeep,
                isWatchLater = watchLaterToKeep,
                isDownloaded = isDownloadedState,
                localFilePath = localPathToKeep,
                downloadSizeMb = sizeMbToKeep,
                viewCountText = YouTubeUtils.formatViewCountText(video.viewCountText.ifBlank { existing?.viewCountText.orEmpty() }),
                publishedTimeText = video.publishedTimeText.ifBlank { existing?.publishedTimeText.orEmpty() }
            )
            repository.saveVideo(updated)
            repository.updateWatchHistory(cleanId, posToKeep)
            lastVpsNotifyTimeMap[cleanId] = now
            com.example.data.remote.VpsSyncManager.notifyWatched(
                context = getApplication(),
                youtubeId = cleanId,
                title = updated.title,
                channel = updated.channelName,
                duration = updated.durationText,
                thumbnail = updated.thumbnailUrl,
                positionSeconds = posToKeep
            )
            if (_algorithmSettings.value.autoDeleteDownloads.equals("Watched", ignoreCase = true)) {
                checkAndCleanExpiredDownloads()
            }
        }
    }

    fun playShort(video: VideoEntity) {
        android.util.Log.d("YouTubeViewModel", "playShort called: id=${video.youtubeId}, title=${video.title}")
        markVideoAsWatched(
            youtubeId = video.youtubeId,
            positionSeconds = 0,
            title = video.title,
            channel = video.channelName,
            duration = video.durationText,
            thumbnail = video.thumbnailUrl
        )
        val shortVid = video.copy(category = "Shorts")

        // Record in session history
        if (_currentShortHistoryIndex in _watchedShortsHistory.indices && _watchedShortsHistory[_currentShortHistoryIndex].youtubeId == shortVid.youtubeId) {
            // Already at current position in history
        } else {
            val existingIndex = _watchedShortsHistory.indexOfFirst { it.youtubeId == shortVid.youtubeId }
            if (existingIndex != -1) {
                _currentShortHistoryIndex = existingIndex
            } else {
                _watchedShortsHistory.add(shortVid)
                _seenShortIds.add(shortVid.youtubeId)
                _currentShortHistoryIndex = _watchedShortsHistory.size - 1
            }
        }

        val currentList = _shortsQueue.value
        if (!currentList.any { it.youtubeId == shortVid.youtubeId }) {
            _shortsQueue.value = (currentList + shortVid).distinctBy { it.youtubeId }
        }
        _categoryVideos.value = _categoryVideos.value.filter { it.youtubeId != video.youtubeId }
        
        // 1. Immediately launch video with 0ms delay
        playVideo(shortVid, isShort = true)

        // 2. Pre-fetch more unique shorts in background asynchronously
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val unplayedInQueue = _shortsQueue.value.count { it.youtubeId !in _seenShortIds && it.youtubeId !in _dislikedVideoIds.value }
            if (unplayedInQueue < 10) {
                try {
                    val freshShorts = com.example.data.remote.YouTubeLiveSearchService.fetchShortsFeed(_subscribedCreators.value)
                    val unDisliked = freshShorts.filter { it.youtubeId !in _dislikedVideoIds.value && it.youtubeId !in _seenShortIds }
                    _shortsQueue.value = (_shortsQueue.value + unDisliked).distinctBy { it.youtubeId }
                    unDisliked.forEach { repository.saveVideo(it) }
                } catch (e: Exception) { }
            }
        }
    }

    fun thumbsUpShort(video: VideoEntity) {
        toggleFavorite(video.youtubeId, video.isFavorite)
        // Boost creator in algorithm settings if not already present
        if (!video.isFavorite) {
            val currentBoosted = _algorithmSettings.value.boostedTopics.toMutableList()
            if (!currentBoosted.any { it.equals(video.channelName, ignoreCase = true) }) {
                currentBoosted.add(0, video.channelName)
                updateAlgorithmSettings(_algorithmSettings.value.copy(boostedTopics = currentBoosted))
            }
        }
    }

    fun thumbsDownShort(video: VideoEntity) {
        val newDisliked = _dislikedVideoIds.value + video.youtubeId
        _dislikedVideoIds.value = newDisliked
        saveDislikedVideoIds(newDisliked)

        // Lower channel in algorithm without disconnecting subscription
        val chanName = video.channelName.trim()
        val currentDemoted = _algorithmSettings.value.demotedCreators.toMutableList()
        if (chanName.isNotBlank() && !currentDemoted.any { it.equals(chanName, ignoreCase = true) }) {
            currentDemoted.add(chanName)
            updateAlgorithmSettings(_algorithmSettings.value.copy(demotedCreators = currentDemoted))
        }

        // If favorited, unfavorite
        if (video.isFavorite) {
            toggleFavorite(video.youtubeId, true)
        }

        // Remove from shorts queue
        val currentQueue = _shortsQueue.value.filter { it.youtubeId != video.youtubeId }
        _shortsQueue.value = currentQueue

        // Remove from category videos / feed
        _categoryVideos.value = _categoryVideos.value.filter { it.youtubeId != video.youtubeId }

        // Immediately skip to next short
        playNextShort(video.youtubeId)
    }

    fun playNextShort(currentVideoId: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // 1. If user previously scrolled UP into history, scrolling DOWN returns forward through history
            if (_currentShortHistoryIndex >= 0 && _currentShortHistoryIndex < _watchedShortsHistory.size - 1) {
                _currentShortHistoryIndex++
                val nextInHistory = _watchedShortsHistory[_currentShortHistoryIndex]
                playVideo(nextInHistory, isShort = true)
                return@launch
            }

            // 2. User is at the frontier: select a 100% BRAND NEW UNSEEN SHORT (NEVER REPEATS)
            val disliked = _dislikedVideoIds.value
            val watched = watchedVideoIds.value
            var candidate = _shortsQueue.value.firstOrNull { it.youtubeId !in _seenShortIds && it.youtubeId !in disliked && it.youtubeId !in watched }

            // If no unplayed shorts remaining in queue, fetch fresh batch immediately
            if (candidate == null) {
                try {
                    val freshShorts = com.example.data.remote.YouTubeLiveSearchService.fetchShortsFeed(_subscribedCreators.value)
                    val unDisliked = freshShorts.filter { it.youtubeId !in disliked && it.youtubeId !in _seenShortIds && it.youtubeId !in watched }
                    _shortsQueue.value = (_shortsQueue.value + unDisliked).distinctBy { it.youtubeId }
                    unDisliked.forEach { repository.saveVideo(it) }
                    candidate = unDisliked.firstOrNull()
                } catch (e: Exception) { }
            }

            // Fallback: Check category videos for any unplayed Short from subscribed creators
            if (candidate == null) {
                val subs = _subscribedCreators.value
                candidate = _categoryVideos.value.firstOrNull { 
                    com.example.util.YouTubeUtils.isShortVideo(it) &&
                    it.youtubeId !in _seenShortIds &&
                    it.youtubeId !in disliked &&
                    it.youtubeId !in watched &&
                    (subs.isEmpty() || subs.any { s -> it.channelName.contains(s, ignoreCase = true) || s.contains(it.channelName, ignoreCase = true) })
                }
            }

            if (candidate != null) {
                _seenShortIds.add(candidate.youtubeId)
                _watchedShortsHistory.add(candidate)
                _currentShortHistoryIndex = _watchedShortsHistory.size - 1
                playVideo(candidate, isShort = true)

                // Background refill when buffer gets low
                if (_shortsQueue.value.count { it.youtubeId !in _seenShortIds && it.youtubeId !in watched } < 8) {
                    try {
                        val fresh = com.example.data.remote.YouTubeLiveSearchService.fetchShortsFeed(_subscribedCreators.value)
                        val valid = fresh.filter { it.youtubeId !in disliked && it.youtubeId !in _seenShortIds && it.youtubeId !in watched }
                        _shortsQueue.value = (_shortsQueue.value + valid).distinctBy { it.youtubeId }
                        valid.forEach { repository.saveVideo(it) }
                    } catch (e: Exception) { }
                }
            }
        }
    }

    fun playPreviousShort(currentVideoId: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Scrolling UP: Step backwards in chronological watched history
            if (_currentShortHistoryIndex > 0) {
                _currentShortHistoryIndex--
                val prevInHistory = _watchedShortsHistory[_currentShortHistoryIndex]
                playVideo(prevInHistory, isShort = true)
            }
        }
    }

    fun updatePlaybackPosition(youtubeId: String, positionSeconds: Int) {
        if (positionSeconds >= 0) {
            val cleanId = youtubeId.trim()
            val now = System.currentTimeMillis()
            val lastNotified = lastVpsNotifyTimeMap[cleanId] ?: 0L
            val shouldNotifyVps = (now - lastNotified) >= 15_000L
            markVideoAsWatched(youtubeId, positionSeconds, notifyVps = shouldNotifyVps)
        }
    }

    fun setActiveVideo(youtubeId: String, startSeconds: Int = 0) {
        _isPlayingAsShort.value = false
        _activeVideoId.value = youtubeId
        val cleanId = youtubeId.trim()
        _inMemoryWatchedIds.value = _inMemoryWatchedIds.value + cleanId
        _categoryVideos.value = _categoryVideos.value.filter { it.youtubeId != cleanId }
        _feedBuffer.value = _feedBuffer.value.filter { it.youtubeId != cleanId }
        _shortsQueue.value = _shortsQueue.value.filter { it.youtubeId != cleanId }
        _liveSearchResults.value = _liveSearchResults.value.filter { it.youtubeId != cleanId }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val existing = repository.getVideoDirect(cleanId)
            val posToKeep = if (startSeconds > 0) {
                startSeconds
            } else {
                existing?.lastPositionSeconds ?: 0
            }
            val video = (existing ?: VideoEntity(
                youtubeId = cleanId,
                title = "YouTube Video ($cleanId)",
                channelName = "Personal YouTube",
                thumbnailUrl = YouTubeUtils.getThumbnailUrl(cleanId),
                durationText = "10:00",
                category = "General",
                lastPositionSeconds = posToKeep
            )).copy(lastPositionSeconds = posToKeep, lastWatchedTimestamp = System.currentTimeMillis())
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                _activeVideo.value = video
            }
            repository.saveVideo(video)
            repository.updateWatchHistory(cleanId, posToKeep)
            lastVpsNotifyTimeMap[cleanId] = System.currentTimeMillis()
            com.example.data.remote.VpsSyncManager.notifyWatched(
                context = getApplication(),
                youtubeId = cleanId,
                title = video.title,
                channel = video.channelName,
                duration = video.durationText,
                thumbnail = video.thumbnailUrl,
                positionSeconds = posToKeep
            )
        }
    }

    fun clearActiveVideo() {
        val current = _activeVideo.value
        if (current != null) {
            markVideoAsWatched(current.youtubeId, current.lastPositionSeconds)
        }
        _activeVideoId.value = null
        _activeVideo.value = null
        _isPlayingAsShort.value = null
    }

    fun onOAuthTokenReceived(accessToken: String) {
        viewModelScope.launch {
            try {
                // Save token to SharedPreferences for reuse
                val prefs = getApplication<android.app.Application>().getSharedPreferences("yt_prefs", android.content.Context.MODE_PRIVATE)
                prefs.edit().putString("oauth_access_token", accessToken).apply()

                // Fetch Google profile user email/name from token
                val client = okhttp3.OkHttpClient()
                val req = okhttp3.Request.Builder()
                    .url("https://www.googleapis.com/oauth2/v3/userinfo")
                    .addHeader("Authorization", "Bearer $accessToken")
                    .build()

                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        val response = client.newCall(req).execute()
                        if (response.isSuccessful) {
                            val body = response.body?.string() ?: ""
                            val json = org.json.JSONObject(body)
                            val email = json.optString("email")
                            val name = json.optString("name").ifEmpty { email.substringBefore("@") }
                            if (email.isNotBlank()) {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    signInGoogle(name, email)
                                }
                            }
                        }
                    } catch (e: Exception) {}
                }

                // Trigger real YouTube Cloud history + playlists sync asynchronously in background
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        com.example.data.remote.GoogleAccountSyncService.syncOAuthCloudHistoryAndPlaylists(
                            accessToken = accessToken,
                            videoDao = db.videoDao(),
                            categoryDao = db.playlistCategoryDao()
                        )
                    } catch (e: Exception) {}
                }
            } catch (e: Exception) {
                // Log but don't crash
            }
        }
    }

    fun toggleFavorite(video: VideoEntity) {
        val target = !video.isFavorite
        _categoryVideos.value = _categoryVideos.value.map {
            if (it.youtubeId == video.youtubeId) it.copy(isFavorite = target) else it
        }
        _liveSearchResults.value = _liveSearchResults.value.map {
            if (it.youtubeId == video.youtubeId) it.copy(isFavorite = target) else it
        }
        val current = _activeVideo.value
        if (current != null && current.youtubeId == video.youtubeId) {
            _activeVideo.value = current.copy(isFavorite = target)
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            repository.toggleFavorite(video.copy(isFavorite = target))
        }
    }

    fun toggleFavorite(youtubeId: String, currentFavorite: Boolean) {
        val found = _categoryVideos.value.find { it.youtubeId == youtubeId }
            ?: _liveSearchResults.value.find { it.youtubeId == youtubeId }
            ?: _activeVideo.value?.takeIf { it.youtubeId == youtubeId }
        if (found != null) {
            toggleFavorite(found)
        } else {
            val target = !currentFavorite
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val current = _activeVideo.value
                if (current != null && current.youtubeId == youtubeId) {
                    val updated = current.copy(isFavorite = target)
                    _activeVideo.value = updated
                    repository.saveVideo(updated)
                }
                repository.toggleFavorite(youtubeId, currentFavorite)
            }
        }
    }

    fun toggleWatchLater(video: VideoEntity) {
        val target = !video.isWatchLater
        _categoryVideos.value = _categoryVideos.value.map {
            if (it.youtubeId == video.youtubeId) it.copy(isWatchLater = target) else it
        }
        _liveSearchResults.value = _liveSearchResults.value.map {
            if (it.youtubeId == video.youtubeId) it.copy(isWatchLater = target) else it
        }
        val current = _activeVideo.value
        if (current != null && current.youtubeId == video.youtubeId) {
            _activeVideo.value = current.copy(isWatchLater = target)
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            repository.toggleWatchLater(video.copy(isWatchLater = target))
        }
    }

    fun toggleWatchLater(youtubeId: String, currentWatchLater: Boolean) {
        val found = _categoryVideos.value.find { it.youtubeId == youtubeId }
            ?: _liveSearchResults.value.find { it.youtubeId == youtubeId }
            ?: _feedBuffer.value.find { it.youtubeId == youtubeId }
            ?: watchLaterVideos.value.find { it.youtubeId == youtubeId }
            ?: watchHistory.value.find { it.youtubeId == youtubeId }
            ?: videos.value.find { it.youtubeId == youtubeId }
            ?: _activeVideo.value?.takeIf { it.youtubeId == youtubeId }
        if (found != null) {
            toggleWatchLater(found)
        } else {
            val target = !currentWatchLater
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val current = _activeVideo.value
                if (current != null && current.youtubeId == youtubeId) {
                    val updated = current.copy(isWatchLater = target)
                    _activeVideo.value = updated
                    repository.saveVideo(updated)
                }
                repository.toggleWatchLater(youtubeId, currentWatchLater)
            }
        }
    }

    fun addVideoFromUrl(
        urlOrId: String,
        title: String,
        channelName: String,
        category: String,
        durationText: String,
        initialNote: String? = null,
        onSuccess: (VideoEntity) -> Unit,
        onError: (String) -> Unit
    ) {
        val extractedId = YouTubeUtils.extractVideoId(urlOrId)
        if (extractedId == null) {
            onError("Invalid YouTube URL or Video ID. Please check the link and try again.")
            return
        }

        viewModelScope.launch {
            val videoTitle = if (title.isBlank()) "YouTube Video ($extractedId)" else title.trim()
            val channel = if (channelName.isBlank()) "Personal YouTube" else channelName.trim()
            val thumbnailUrl = YouTubeUtils.getThumbnailUrl(extractedId)

            val newVideo = VideoEntity(
                youtubeId = extractedId,
                title = videoTitle,
                channelName = channel,
                thumbnailUrl = thumbnailUrl,
                durationText = if (durationText.isBlank()) "10:00" else durationText.trim(),
                category = category,
                addedTimestamp = System.currentTimeMillis()
            )

            repository.saveVideo(newVideo)

            if (!initialNote.isNullOrBlank()) {
                val note = VideoNoteEntity(
                    youtubeId = extractedId,
                    timestampSeconds = 0,
                    timestampFormatted = "00:00",
                    noteText = initialNote.trim()
                )
                repository.addNote(note)
            }

            _activeVideo.value = newVideo
            _activeVideoId.value = extractedId
            _isPlayingAsShort.value = YouTubeUtils.isShortVideo(newVideo)
            markVideoAsWatched(
                youtubeId = extractedId,
                positionSeconds = 0,
                title = videoTitle,
                channel = channel,
                duration = newVideo.durationText,
                thumbnail = thumbnailUrl
            )

            onSuccess(newVideo)
        }
    }

    fun refreshFeed() {
        triggerVpsSync()
        val cat = selectedCategory.value
        if (cat == "All" || cat.contains("Latest", ignoreCase = true)) {
            refreshTrendingFeed()
        } else {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    com.example.data.remote.YouTubeLiveSearchService.clearCache()
                    val fetched = com.example.data.remote.YouTubeLiveSearchService.fetchCategoryFeed(cat, forceRefresh = true)
                    val watched = watchedVideoIds.value
                    val latestWatched = watchedVideoIds.value
                    val filtered = fetched
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                        .filter { it.youtubeId !in _dislikedVideoIds.value && it.youtubeId !in latestWatched && it.lastWatchedTimestamp == 0L && it.lastPositionSeconds == 0 }
                        .sortedWith(compareBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) })
                    if (filtered.isNotEmpty()) {
                        _categoryVideos.value = filtered
                        filtered.forEach { repository.saveVideo(it) }
                    }
                } catch (e: Exception) {
                    android.util.Log.e("YouTubeViewModel", "Category refresh error: ${e.message}")
                }
            }
        }
        refreshShortsFeed()
    }

    fun refreshShortsFeed() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val freshShorts = com.example.data.remote.YouTubeLiveSearchService.fetchShortsFeed(_subscribedCreators.value)
                val unDisliked = freshShorts.filter { it.youtubeId !in _dislikedVideoIds.value }
                if (unDisliked.isNotEmpty()) {
                    _shortsQueue.value = (unDisliked + _shortsQueue.value).distinctBy { it.youtubeId }
                    unDisliked.forEach { repository.saveVideo(it) }
                }
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "Refresh Shorts feed error: ${e.message}")
            }
        }
    }

    fun addNoteToActiveVideo(timestampSeconds: Int, timestampFormatted: String, noteText: String) {
        val videoId = _activeVideoId.value ?: return
        if (noteText.isBlank()) return

        viewModelScope.launch {
            val note = VideoNoteEntity(
                youtubeId = videoId,
                timestampSeconds = timestampSeconds,
                timestampFormatted = timestampFormatted,
                noteText = noteText.trim()
            )
            repository.addNote(note)
        }
    }

    fun deleteNote(noteId: Long) {
        val videoId = _activeVideoId.value ?: return
        viewModelScope.launch {
            repository.deleteNote(noteId, videoId)
        }
    }

    fun toggleDislikeVideo(video: VideoEntity, onSkipNext: (() -> Unit)? = null) {
        val current = _dislikedVideoIds.value
        val isDisliked = video.youtubeId in current
        val chanName = video.channelName.trim()
        val currentDemoted = _algorithmSettings.value.demotedCreators.toMutableList()

        if (isDisliked) {
            val next = current - video.youtubeId
            _dislikedVideoIds.value = next
            saveDislikedVideoIds(next)

            // Untoggling dislike: remove creator from demoted list
            if (chanName.isNotBlank() && currentDemoted.any { it.equals(chanName, ignoreCase = true) }) {
                currentDemoted.removeAll { it.equals(chanName, ignoreCase = true) }
                updateAlgorithmSettings(_algorithmSettings.value.copy(demotedCreators = currentDemoted))
            }
        } else {
            val next = current + video.youtubeId
            _dislikedVideoIds.value = next
            saveDislikedVideoIds(next)

            // Lower channel in algorithm ranking without disconnecting subscription
            if (chanName.isNotBlank() && !currentDemoted.any { it.equals(chanName, ignoreCase = true) }) {
                currentDemoted.add(chanName)
                updateAlgorithmSettings(_algorithmSettings.value.copy(demotedCreators = currentDemoted))
            }

            // If it was favorited, unfavorite
            if (video.isFavorite) {
                toggleFavorite(video.youtubeId, true)
            }

            onSkipNext?.invoke()
        }
    }

    fun deleteVideo(video: VideoEntity) {
        val newDisliked = _dislikedVideoIds.value + video.youtubeId
        _dislikedVideoIds.value = newDisliked
        saveDislikedVideoIds(newDisliked)

        _categoryVideos.value = _categoryVideos.value.filter { it.youtubeId != video.youtubeId }
        _feedBuffer.value = _feedBuffer.value.filter { it.youtubeId != video.youtubeId }
        _liveSearchResults.value = _liveSearchResults.value.filter { it.youtubeId != video.youtubeId }
        _shortsQueue.value = _shortsQueue.value.filter { it.youtubeId != video.youtubeId }

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            repository.deleteVideo(video)
            if (_activeVideoId.value == video.youtubeId) {
                _activeVideoId.value = null
            }
        }
    }

    fun markNotInterested(video: VideoEntity) {
        deleteVideo(video)
    }

    fun addCategory(name: String, iconName: String, colorHex: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repository.addCategory(
                PlaylistCategoryEntity(
                    name = name.trim(),
                    iconName = iconName,
                    colorHex = colorHex
                )
            )
        }
    }

    fun renameCategory(category: PlaylistCategoryEntity, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            repository.updateCategory(category.copy(name = trimmed))
        }
    }

    fun deleteCategory(category: PlaylistCategoryEntity) {
        viewModelScope.launch {
            repository.deleteCategory(category.id)
            repository.deleteCategoryByName(category.name)
            if (selectedCategory.value.equals(category.name, ignoreCase = true)) {
                selectedCategory.value = "⚡ Latest"
            }
        }
    }

    // Subscribed Creators Management (Add, Remove, Rename)

    fun addSubscribedCreator(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val current = _subscribedCreators.value.toMutableList()
        if (!current.any { it.equals(trimmed, ignoreCase = true) }) {
            current.add(0, trimmed)
            _subscribedCreators.value = current
            saveSubscribedCreators(current)
            com.example.data.model.UserProfileData.addSubscribedChannel(trimmed)
            refreshTrendingFeed()
        }
    }

    fun toggleSubscribedCreator(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return false
        val isSubbed = _subscribedCreators.value.any { it.equals(trimmed, ignoreCase = true) }
        if (isSubbed) {
            removeSubscribedCreator(trimmed)
            return false
        } else {
            addSubscribedCreator(trimmed)
            return true
        }
    }

    fun removeSubscribedCreator(name: String) {
        val current = _subscribedCreators.value.filter { !it.equals(name.trim(), ignoreCase = true) }
        _subscribedCreators.value = current
        saveSubscribedCreators(current)
        com.example.data.model.UserProfileData.subscribedChannels.removeIf { it.equals(name.trim(), ignoreCase = true) }
        if (selectedSubscribedChannel.value.equals(name.trim(), ignoreCase = true)) {
            selectedSubscribedChannel.value = ""
        }
        refreshTrendingFeed()
    }

    fun renameSubscribedCreator(oldName: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return
        val current = _subscribedCreators.value.map {
            if (it.equals(oldName.trim(), ignoreCase = true)) trimmed else it
        }
        _subscribedCreators.value = current
        saveSubscribedCreators(current)
        val idx = com.example.data.model.UserProfileData.subscribedChannels.indexOfFirst { it.equals(oldName.trim(), ignoreCase = true) }
        if (idx >= 0) {
            com.example.data.model.UserProfileData.subscribedChannels[idx] = trimmed
        }
        if (selectedSubscribedChannel.value.equals(oldName.trim(), ignoreCase = true)) {
            selectedSubscribedChannel.value = trimmed
        }
        refreshTrendingFeed()
    }

    fun resetAlgorithm() {
        val algoPrefs = getApplication<android.app.Application>().getSharedPreferences("algo_prefs", android.content.Context.MODE_PRIVATE)
        algoPrefs.edit().clear().apply()
        val defaultSettings = com.example.data.repository.AlgorithmSettings()
        _algorithmSettings.value = defaultSettings
        _dislikedVideoIds.value = emptySet()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            repository.clearHistory()
            repository.clearUnsavedRecommendations()
            refreshTrendingFeed()
        }
    }

    fun clearHistory() {
        _inMemoryWatchedIds.value = emptySet()
        lastVpsNotifyTimeMap.clear()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            repository.clearHistory()
            com.example.data.remote.VpsSyncManager.clearWatchedHistory(getApplication())
        }
    }
}
