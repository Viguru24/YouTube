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

internal class ViewModelAlgorithmDelegate(
    private val state: ViewModelSharedState,
    private val onRefreshTrendingFeed: () -> Unit,
    private val onTriggerVpsSync: () -> Unit,
    private val onRefreshFeed: () -> Unit,
    private val onCheckExpiredDownloads: () -> Unit
) {
    init {
        state._subscribedCreators.value = loadSubscribedCreators()
        state._dislikedVideoIds.value = loadDislikedVideoIds()
        state._algorithmSettings.value = loadAlgorithmSettings()
    }
    fun permanentlyDeleteChannel(channelName: String) {
        val trimmed = channelName.trim()
        if (trimmed.isBlank()) return
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // 1. Persist to Room muted_channels and delete all state.videos from Room state.videos table
            state.repository.permanentlyDeleteChannel(trimmed)

            // 2. Add to algorithm blocked keywords if not present
            val currentSettings = state._algorithmSettings.value
            val currentBlocked = currentSettings.blockedKeywords.toMutableList()
            if (!currentBlocked.any { it.equals(trimmed, ignoreCase = true) }) {
                currentBlocked.add(trimmed)
                updateAlgorithmSettings(currentSettings.copy(blockedKeywords = currentBlocked))
            }

            // 3. Remove from subscribed creators and profile
            removeSubscribedCreator(trimmed)

            // 4. Reset state.selectedSubscribedChannel if it was this channel
            if (state.selectedSubscribedChannel.value.equals(trimmed, ignoreCase = true)) {
                state.selectedSubscribedChannel.value = ""
            }

            // 5. Instantly purge from in-memory video lists
            val lowerTrimmed = trimmed.lowercase()
            state._categoryVideos.value = state._categoryVideos.value.filter {
                val chan = it.channelName.trim().lowercase()
                chan != lowerTrimmed && !chan.contains(lowerTrimmed)
            }
            state._liveSearchResults.value = state._liveSearchResults.value.filter {
                val chan = it.channelName.trim().lowercase()
                chan != lowerTrimmed && !chan.contains(lowerTrimmed)
            }
            state._shortsQueue.value = state._shortsQueue.value.filter {
                val chan = it.channelName.trim().lowercase()
                chan != lowerTrimmed && !chan.contains(lowerTrimmed)
            }
            state._feedBuffer.value = state._feedBuffer.value.filter {
                val chan = it.channelName.trim().lowercase()
                chan != lowerTrimmed && !chan.contains(lowerTrimmed)
            }
            state._searchCache.clear()
        }
    }

    fun muteChannel(channelName: String) {
        permanentlyDeleteChannel(channelName)
    }

    fun unmuteChannel(channelName: String) {
        val trimmed = channelName.trim()
        if (trimmed.isBlank()) return
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            state.repository.unmuteChannel(trimmed)
            val currentSettings = state._algorithmSettings.value
            val currentBlocked = currentSettings.blockedKeywords.filter { !it.equals(trimmed, ignoreCase = true) }
            updateAlgorithmSettings(currentSettings.copy(blockedKeywords = currentBlocked))
            onRefreshFeed()
        }
    }

    fun saveAlgorithmSettings(settings: com.example.data.repository.AlgorithmSettings) {
        val algoPrefs = state.application.getSharedPreferences("algo_prefs", android.content.Context.MODE_PRIVATE)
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

    fun loadAlgorithmSettings(): com.example.data.repository.AlgorithmSettings {
        val algoPrefs = state.application.getSharedPreferences("algo_prefs", android.content.Context.MODE_PRIVATE)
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
    

    fun loadDefaultSubscriptionsFromAssets(): List<String> {
        return try {
            val context = state.application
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

    fun saveSubscribedCreators(creators: List<String>) {
        val localPrefs = state.application.getSharedPreferences("creator_prefs", android.content.Context.MODE_PRIVATE)
        localPrefs.edit().putStringSet("subscribed_creators", creators.toSet()).apply()
    }

    fun loadSubscribedCreators(): List<String> {
        val localPrefs = state.application.getSharedPreferences("creator_prefs", android.content.Context.MODE_PRIVATE)

        val saved = localPrefs.getStringSet("subscribed_creators", null)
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



    fun saveDislikedVideoIds(ids: Set<String>) {
        val localPrefs = state.application.getSharedPreferences("algo_prefs", android.content.Context.MODE_PRIVATE)
        localPrefs.edit().putStringSet("disliked_video_ids", ids).apply()
    }

    fun loadDislikedVideoIds(): Set<String> {
        val localPrefs = state.application.getSharedPreferences("algo_prefs", android.content.Context.MODE_PRIVATE)
        return localPrefs.getStringSet("disliked_video_ids", emptySet()) ?: emptySet()
    }





    fun updateAlgorithmSettings(newSettings: com.example.data.repository.AlgorithmSettings) {
        val limitChanged = state._algorithmSettings.value.subscriptionLimit != newSettings.subscriptionLimit
        state._algorithmSettings.value = newSettings
        saveAlgorithmSettings(newSettings)
        onCheckExpiredDownloads()
        if (limitChanged) {
            state._subscribedCreators.value = loadSubscribedCreators()
            onRefreshTrendingFeed()
        }
    }

    fun isChannelBlockedInMemory(channelName: String): Boolean {
        val trimmed = channelName.trim().lowercase()
        if (trimmed.isBlank()) return false
        val blockedNames = state.mutedChannels.value.map { it.channelName.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val algoBlocked = state._algorithmSettings.value.blockedKeywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        return trimmed in blockedNames ||
               blockedNames.any { it == trimmed || (it.length >= 3 && trimmed.contains(it)) } ||
               trimmed in algoBlocked ||
               algoBlocked.any { it == trimmed || (it.length >= 3 && trimmed.contains(it)) }
    }

    fun addCategory(name: String, iconName: String, colorHex: String) {
        if (name.isBlank()) return
        state.scope.launch {
            state.repository.addCategory(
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
        state.scope.launch {
            state.repository.updateCategory(category.copy(name = trimmed))
        }
    }

    fun deleteCategory(category: PlaylistCategoryEntity) {
        state.scope.launch {
            state.repository.deleteCategory(category.id)
            state.repository.deleteCategoryByName(category.name)
            if (state.selectedCategory.value.equals(category.name, ignoreCase = true)) {
                state.selectedCategory.value = "⚡ Latest"
            }
        }
    }

    // Subscribed Creators Management (Add, Remove, Rename)

    fun addSubscribedCreator(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val current = state._subscribedCreators.value.toMutableList()
        if (!current.any { it.equals(trimmed, ignoreCase = true) }) {
            current.add(0, trimmed)
            state._subscribedCreators.value = current
            saveSubscribedCreators(current)
            com.example.data.model.UserProfileData.addSubscribedChannel(trimmed)
            onRefreshTrendingFeed()
        }
    }

    fun toggleSubscribedCreator(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return false
        val isSubbed = state._subscribedCreators.value.any { it.equals(trimmed, ignoreCase = true) }
        if (isSubbed) {
            removeSubscribedCreator(trimmed)
            return false
        } else {
            addSubscribedCreator(trimmed)
            return true
        }
    }

    fun removeSubscribedCreator(name: String) {
        val current = state._subscribedCreators.value.filter { !it.equals(name.trim(), ignoreCase = true) }
        state._subscribedCreators.value = current
        saveSubscribedCreators(current)
        com.example.data.model.UserProfileData.subscribedChannels.removeIf { it.equals(name.trim(), ignoreCase = true) }
        if (state.selectedSubscribedChannel.value.equals(name.trim(), ignoreCase = true)) {
            state.selectedSubscribedChannel.value = ""
        }
        onRefreshTrendingFeed()
    }

    fun renameSubscribedCreator(oldName: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return
        val current = state._subscribedCreators.value.map {
            if (it.equals(oldName.trim(), ignoreCase = true)) trimmed else it
        }
        state._subscribedCreators.value = current
        saveSubscribedCreators(current)
        val idx = com.example.data.model.UserProfileData.subscribedChannels.indexOfFirst { it.equals(oldName.trim(), ignoreCase = true) }
        if (idx >= 0) {
            com.example.data.model.UserProfileData.subscribedChannels[idx] = trimmed
        }
        if (state.selectedSubscribedChannel.value.equals(oldName.trim(), ignoreCase = true)) {
            state.selectedSubscribedChannel.value = trimmed
        }
        onRefreshTrendingFeed()
    }

    fun resetAlgorithm() {
        val algoPrefs = state.application.getSharedPreferences("algo_prefs", android.content.Context.MODE_PRIVATE)
        algoPrefs.edit().clear().apply()
        val defaultSettings = com.example.data.repository.AlgorithmSettings()
        state._algorithmSettings.value = defaultSettings
        state._dislikedVideoIds.value = emptySet()
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            state.repository.clearHistory()
            state.repository.clearUnsavedRecommendations()
            onRefreshTrendingFeed()
        }
    }

    fun clearHistory() {
        state._inMemoryWatchedIds.value = emptySet()
        state.lastVpsNotifyTimeMap.clear()
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            state.repository.clearHistory()
            com.example.data.remote.VpsSyncManager.clearWatchedHistory(state.application)
        }
    }
}
