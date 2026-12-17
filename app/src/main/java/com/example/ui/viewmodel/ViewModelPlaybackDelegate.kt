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

internal class ViewModelPlaybackDelegate(
    private val state: ViewModelSharedState,
    private val algo: ViewModelAlgorithmDelegate,
    private val account: ViewModelAccountDelegate,
    private val onCheckExpiredDownloads: () -> Unit,
    private val onToggleFavorite: (String, Boolean) -> Unit
) {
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
        state._inMemoryWatchedIds.value = state._inMemoryWatchedIds.value + cleanId
        state._categoryVideos.value = state._categoryVideos.value.filter { it.youtubeId != cleanId }
        state._feedBuffer.value = state._feedBuffer.value.filter { it.youtubeId != cleanId }
        state._shortsQueue.value = state._shortsQueue.value.filter { it.youtubeId != cleanId }
        state._liveSearchResults.value = state._liveSearchResults.value.filter { it.youtubeId != cleanId }
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                state.repository.updatePlaybackPosition(cleanId, positionSeconds)
                if (notifyVps) {
                    val vid = state.repository.getVideoDirect(cleanId)
                    val finalTitle = title.ifBlank { vid?.title ?: "" }
                    val finalChannel = channel.ifBlank { vid?.channelName ?: "" }
                    val finalDuration = duration.ifBlank { vid?.durationText ?: "" }
                    val finalThumb = thumbnail.ifBlank { vid?.thumbnailUrl ?: "" }
                    state.lastVpsNotifyTimeMap[cleanId] = System.currentTimeMillis()
                    com.example.data.remote.VpsSyncManager.notifyWatched(
                        context = state.application,
                        youtubeId = cleanId,
                        title = finalTitle,
                        channel = finalChannel,
                        duration = finalDuration,
                        thumbnail = finalThumb,
                        positionSeconds = positionSeconds
                    )
                }
                if (state._algorithmSettings.value.autoDeleteDownloads.equals("Watched", ignoreCase = true)) {
                    onCheckExpiredDownloads()
                }
            } catch (e: Exception) { }
        }
    }


    fun togglePlayPause() {
        state._playerCommand.tryEmit("TOGGLE_PLAY_PAUSE")
    }

    fun pausePlayer() {
        state._playerCommand.tryEmit("PAUSE")
    }

    fun resumePlayer() {
        state._playerCommand.tryEmit("PLAY")
    }

    fun seekBy(seconds: Int) {
        if (seconds > 0) {
            state._playerCommand.tryEmit("SEEK_FORWARD_$seconds")
        } else {
            state._playerCommand.tryEmit("SEEK_BACKWARD_${-seconds}")
        }
    }

    fun setPlayerPlaying(playing: Boolean) {
        state._isPlayerPlaying.value = playing
    }


    fun playVideo(video: VideoEntity, isShort: Boolean = false) {
        android.util.Log.d("YouTubeViewModel", "playVideo called: id=${video.youtubeId}, isShort=$isShort, title=${video.title}")
        state._isPlayerPlaying.value = true
        state._isPlayingAsShort.value = isShort
        state._activeVideoId.value = video.youtubeId
        state._activeVideo.value = video

        val isOffline = video.isDownloaded ||
                com.example.data.remote.VideoDownloadManager.isVideoDownloadedLocally(state.application, video.youtubeId, video.localFilePath)

        if (!isOffline) {
            // Only pre-warm remote stream extraction if the video is not downloaded locally
            com.example.data.remote.YouTubeStreamExtractor.prewarmStream(video.youtubeId, state.scope)
            val allVideos = state._categoryVideos.value
            val currentIndex = allVideos.indexOfFirst { it.youtubeId == video.youtubeId }
            if (currentIndex != -1 && currentIndex + 1 < allVideos.size) {
                val nextVid = allVideos[currentIndex + 1]
                val nextIsOffline = nextVid.isDownloaded ||
                        com.example.data.remote.VideoDownloadManager.isVideoDownloadedLocally(state.application, nextVid.youtubeId, nextVid.localFilePath)
                if (!nextIsOffline) {
                    com.example.data.remote.YouTubeStreamExtractor.prewarmStream(nextVid.youtubeId, state.scope)
                }
            }
        } else {
            android.util.Log.d("YouTubeViewModel", "playVideo: ${video.youtubeId} is downloaded offline. Skipping remote prewarm.")
        }

        // Immediately filter out from active feed lists and background buffer so returning to feed shows it removed
        val cleanId = video.youtubeId.trim()
        state._inMemoryWatchedIds.value = state._inMemoryWatchedIds.value + cleanId
        state._categoryVideos.value = state._categoryVideos.value.filter { it.youtubeId != cleanId }
        state._feedBuffer.value = state._feedBuffer.value.filter { it.youtubeId != cleanId }
        state._shortsQueue.value = state._shortsQueue.value.filter { it.youtubeId != cleanId }
        state._liveSearchResults.value = state._liveSearchResults.value.filter { it.youtubeId != cleanId }

        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val existing = state.repository.getVideoDirect(cleanId)
            val posToKeep = if (video.lastPositionSeconds > 0) {
                video.lastPositionSeconds
            } else {
                existing?.lastPositionSeconds ?: 0
            }
            val watchLaterToKeep = existing?.isWatchLater ?: video.isWatchLater
            val isDownloadedState = (existing?.isDownloaded == true) || video.isDownloaded || isOffline
            val localPathToKeep = existing?.localFilePath?.ifBlank { null } ?: video.localFilePath
            val sizeMbToKeep = if ((existing?.downloadSizeMb ?: 0f) > 0f) existing?.downloadSizeMb ?: 0f else video.downloadSizeMb

            val candidateVideo = existing ?: video
            var resolvedTitle = if (!com.example.data.remote.YouTubeLiveSearchService.isGenericVideoTitle(video.title, cleanId)) {
                video.title
            } else {
                candidateVideo.title
            }
            var resolvedChannel = if (!com.example.data.remote.YouTubeLiveSearchService.isGenericChannelName(video.channelName)) {
                video.channelName
            } else {
                candidateVideo.channelName
            }
            if (com.example.data.remote.YouTubeLiveSearchService.isGenericChannelName(resolvedChannel) ||
                com.example.data.remote.YouTubeLiveSearchService.isGenericVideoTitle(resolvedTitle, cleanId)
            ) {
                val meta = kotlinx.coroutines.withTimeoutOrNull(2500L) {
                    com.example.data.remote.YouTubeLiveSearchService.fetchOEmbedMetadata(cleanId)
                }
                if (meta != null) {
                    if (com.example.data.remote.YouTubeLiveSearchService.isGenericVideoTitle(resolvedTitle, cleanId) && meta.first.isNotBlank()) {
                        resolvedTitle = meta.first
                    }
                    if (com.example.data.remote.YouTubeLiveSearchService.isGenericChannelName(resolvedChannel) && meta.second.isNotBlank()) {
                        resolvedChannel = meta.second
                    }
                }
            }

            if (state._activeVideo.value?.youtubeId == cleanId) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    state._activeVideo.value = state._activeVideo.value?.copy(
                        title = resolvedTitle,
                        channelName = resolvedChannel,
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
                title = resolvedTitle,
                channelName = resolvedChannel,
                lastWatchedTimestamp = now,
                lastPositionSeconds = posToKeep,
                isWatchLater = watchLaterToKeep,
                isDownloaded = isDownloadedState,
                localFilePath = localPathToKeep,
                downloadSizeMb = sizeMbToKeep,
                viewCountText = YouTubeUtils.formatViewCountText(video.viewCountText.ifBlank { existing?.viewCountText.orEmpty() }),
                publishedTimeText = video.publishedTimeText.ifBlank { existing?.publishedTimeText.orEmpty() }
            )
            state.repository.saveVideo(updated)
            state.repository.updateWatchHistory(cleanId, posToKeep)
            state.lastVpsNotifyTimeMap[cleanId] = now
            com.example.data.remote.VpsSyncManager.notifyWatched(
                context = state.application,
                youtubeId = cleanId,
                title = updated.title,
                channel = updated.channelName,
                duration = updated.durationText,
                thumbnail = updated.thumbnailUrl,
                positionSeconds = posToKeep
            )
            if (state._algorithmSettings.value.autoDeleteDownloads.equals("Watched", ignoreCase = true)) {
                onCheckExpiredDownloads()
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
        if (state._currentShortHistoryIndex in state._watchedShortsHistory.indices && state._watchedShortsHistory[state._currentShortHistoryIndex].youtubeId == shortVid.youtubeId) {
            // Already at current position in history
        } else {
            val existingIndex = state._watchedShortsHistory.indexOfFirst { it.youtubeId == shortVid.youtubeId }
            if (existingIndex != -1) {
                state._currentShortHistoryIndex = existingIndex
            } else {
                state._watchedShortsHistory.add(shortVid)
                state._seenShortIds.add(shortVid.youtubeId)
                state._currentShortHistoryIndex = state._watchedShortsHistory.size - 1
            }
        }

        val currentList = state._shortsQueue.value
        if (!currentList.any { it.youtubeId == shortVid.youtubeId }) {
            state._shortsQueue.value = (currentList + shortVid).distinctBy { it.youtubeId }
        }
        state._categoryVideos.value = state._categoryVideos.value.filter { it.youtubeId != video.youtubeId }
        
        // 1. Immediately launch video with 0ms delay
        playVideo(shortVid, isShort = true)

        // 2. Pre-fetch more unique shorts in background asynchronously
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val unplayedInQueue = state._shortsQueue.value.count { it.youtubeId !in state._seenShortIds && it.youtubeId !in state._dislikedVideoIds.value }
            if (unplayedInQueue < 10) {
                try {
                    val freshShorts = com.example.data.remote.YouTubeLiveSearchService.fetchShortsFeed(state._subscribedCreators.value)
                    val unDisliked = freshShorts.filter { it.youtubeId !in state._dislikedVideoIds.value && it.youtubeId !in state._seenShortIds }
                    state._shortsQueue.value = (state._shortsQueue.value + unDisliked).distinctBy { it.youtubeId }
                    unDisliked.forEach { state.repository.saveVideo(it) }
                } catch (e: Exception) { }
            }
        }
    }

    fun thumbsUpShort(video: VideoEntity) {
        onToggleFavorite(video.youtubeId, video.isFavorite)
        // Boost creator in algorithm settings if not already present
        if (!video.isFavorite) {
            val currentBoosted = state._algorithmSettings.value.boostedTopics.toMutableList()
            if (!currentBoosted.any { it.equals(video.channelName, ignoreCase = true) }) {
                currentBoosted.add(0, video.channelName)
                algo.updateAlgorithmSettings(state._algorithmSettings.value.copy(boostedTopics = currentBoosted))
            }
        }
    }

    fun thumbsDownShort(video: VideoEntity) {
        val newDisliked = state._dislikedVideoIds.value + video.youtubeId
        state._dislikedVideoIds.value = newDisliked
        algo.saveDislikedVideoIds(newDisliked)

        // Lower channel in algorithm without disconnecting subscription
        val chanName = video.channelName.trim()
        val currentDemoted = state._algorithmSettings.value.demotedCreators.toMutableList()
        if (chanName.isNotBlank() && !currentDemoted.any { it.equals(chanName, ignoreCase = true) }) {
            currentDemoted.add(chanName)
            algo.updateAlgorithmSettings(state._algorithmSettings.value.copy(demotedCreators = currentDemoted))
        }

        // If favorited, unfavorite
        if (video.isFavorite) {
            onToggleFavorite(video.youtubeId, true)
        }

        // Remove from shorts queue
        val currentQueue = state._shortsQueue.value.filter { it.youtubeId != video.youtubeId }
        state._shortsQueue.value = currentQueue

        // Remove from category state.videos / feed
        state._categoryVideos.value = state._categoryVideos.value.filter { it.youtubeId != video.youtubeId }

        // Immediately skip to next short
        playNextShort(video.youtubeId)
    }

    fun playNextShort(currentVideoId: String) {
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // 1. If user previously scrolled UP into history, scrolling DOWN returns forward through history
            if (state._currentShortHistoryIndex >= 0 && state._currentShortHistoryIndex < state._watchedShortsHistory.size - 1) {
                state._currentShortHistoryIndex++
                val nextInHistory = state._watchedShortsHistory[state._currentShortHistoryIndex]
                playVideo(nextInHistory, isShort = true)
                return@launch
            }

            // 2. User is at the frontier: select a 100% BRAND NEW UNSEEN SHORT (NEVER REPEATS)
            val disliked = state._dislikedVideoIds.value
            val watched = state.watchedVideoIds.value
            var candidate = state._shortsQueue.value.firstOrNull { it.youtubeId !in state._seenShortIds && it.youtubeId !in disliked && it.youtubeId !in watched }

            // If no unplayed shorts remaining in queue, fetch fresh batch immediately
            if (candidate == null) {
                try {
                    val freshShorts = com.example.data.remote.YouTubeLiveSearchService.fetchShortsFeed(state._subscribedCreators.value)
                    val unDisliked = freshShorts.filter { it.youtubeId !in disliked && it.youtubeId !in state._seenShortIds && it.youtubeId !in watched }
                    state._shortsQueue.value = (state._shortsQueue.value + unDisliked).distinctBy { it.youtubeId }
                    unDisliked.forEach { state.repository.saveVideo(it) }
                    candidate = unDisliked.firstOrNull()
                } catch (e: Exception) { }
            }

            // Fallback: Check category state.videos for any unplayed Short from subscribed creators
            if (candidate == null) {
                val subs = state._subscribedCreators.value
                candidate = state._categoryVideos.value.firstOrNull { 
                    com.example.util.YouTubeUtils.isShortVideo(it) &&
                    it.youtubeId !in state._seenShortIds &&
                    it.youtubeId !in disliked &&
                    it.youtubeId !in watched &&
                    (subs.isEmpty() || subs.any { s -> it.channelName.contains(s, ignoreCase = true) || s.contains(it.channelName, ignoreCase = true) })
                }
            }

            if (candidate != null) {
                state._seenShortIds.add(candidate.youtubeId)
                state._watchedShortsHistory.add(candidate)
                state._currentShortHistoryIndex = state._watchedShortsHistory.size - 1
                playVideo(candidate, isShort = true)

                // Background refill when buffer gets low
                if (state._shortsQueue.value.count { it.youtubeId !in state._seenShortIds && it.youtubeId !in watched } < 8) {
                    try {
                        val fresh = com.example.data.remote.YouTubeLiveSearchService.fetchShortsFeed(state._subscribedCreators.value)
                        val valid = fresh.filter { it.youtubeId !in disliked && it.youtubeId !in state._seenShortIds && it.youtubeId !in watched }
                        state._shortsQueue.value = (state._shortsQueue.value + valid).distinctBy { it.youtubeId }
                        valid.forEach { state.repository.saveVideo(it) }
                    } catch (e: Exception) { }
                }
            }
        }
    }

    fun playPreviousShort(currentVideoId: String) {
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Scrolling UP: Step backwards in chronological watched history
            if (state._currentShortHistoryIndex > 0) {
                state._currentShortHistoryIndex--
                val prevInHistory = state._watchedShortsHistory[state._currentShortHistoryIndex]
                playVideo(prevInHistory, isShort = true)
            }
        }
    }

    fun updatePlaybackPosition(youtubeId: String, positionSeconds: Int) {
        if (positionSeconds >= 0) {
            val cleanId = youtubeId.trim()
            val now = System.currentTimeMillis()
            val lastNotified = state.lastVpsNotifyTimeMap[cleanId] ?: 0L
            val shouldNotifyVps = (now - lastNotified) >= 15_000L
            markVideoAsWatched(youtubeId, positionSeconds, notifyVps = shouldNotifyVps)
        }
    }

    fun setActiveVideo(youtubeId: String, startSeconds: Int = 0) {
        state._isPlayingAsShort.value = false
        state._activeVideoId.value = youtubeId
        val cleanId = youtubeId.trim()
        state._inMemoryWatchedIds.value = state._inMemoryWatchedIds.value + cleanId
        state._categoryVideos.value = state._categoryVideos.value.filter { it.youtubeId != cleanId }
        state._feedBuffer.value = state._feedBuffer.value.filter { it.youtubeId != cleanId }
        state._shortsQueue.value = state._shortsQueue.value.filter { it.youtubeId != cleanId }
        state._liveSearchResults.value = state._liveSearchResults.value.filter { it.youtubeId != cleanId }
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val existing = state.repository.getVideoDirect(cleanId)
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
                state._activeVideo.value = video
            }
            state.repository.saveVideo(video)
            state.repository.updateWatchHistory(cleanId, posToKeep)
            state.lastVpsNotifyTimeMap[cleanId] = System.currentTimeMillis()
            com.example.data.remote.VpsSyncManager.notifyWatched(
                context = state.application,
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
        val current = state._activeVideo.value
        if (current != null) {
            markVideoAsWatched(current.youtubeId, current.lastPositionSeconds)
        }
        state._activeVideoId.value = null
        state._activeVideo.value = null
        state._isPlayingAsShort.value = null
    }

}
