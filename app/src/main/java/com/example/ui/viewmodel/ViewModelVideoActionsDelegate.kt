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

internal class ViewModelVideoActionsDelegate(
    private val state: ViewModelSharedState,
    private val algo: ViewModelAlgorithmDelegate,
    private val account: ViewModelAccountDelegate,
    private val onMarkVideoAsWatched: (String, Int, String, String, String, String) -> Unit
) {
    fun downloadVideo(video: VideoEntity, onComplete: () -> Unit = {}, onError: (String) -> Unit = {}) {
        state.scope.launch {
            state.repository.saveVideo(video)
            com.example.data.remote.VideoDownloadManager.downloadVideo(
                context = state.application,
                video = video,
                targetResolution = state._algorithmSettings.value.downloadResolution,
                onSuccess = { localPath, sizeMb ->
                    state.scope.launch {
                        state.repository.updateDownloadStatus(video.youtubeId, true, localPath, sizeMb)
                        if (state._activeVideo.value?.youtubeId == video.youtubeId) {
                            state._activeVideo.value = state._activeVideo.value?.copy(
                                isDownloaded = true,
                                localFilePath = localPath,
                                downloadSizeMb = sizeMb
                            )
                        }
                        onComplete()
                    }
                },
                onError = { err ->
                    state.scope.launch { onError(err) }
                }
            )
        }
    }

    fun deleteDownloadedVideo(video: VideoEntity) {
        state.scope.launch {
            com.example.data.remote.VideoDownloadManager.deleteDownloadedVideo(state.application, video.youtubeId, video.localFilePath)
            state.repository.updateDownloadStatus(video.youtubeId, false, "", 0.0f)
            if (state._activeVideo.value?.youtubeId == video.youtubeId) {
                state._activeVideo.value = state._activeVideo.value?.copy(
                    isDownloaded = false,
                    localFilePath = "",
                    downloadSizeMb = 0.0f
                )
            }
        }
    }

    fun checkAndCleanExpiredDownloads() {
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val list = state.repository.downloadedVideos.first()
            com.example.data.remote.VideoDownloadManager.cleanExpiredDownloads(
                context = state.application,
                autoDeleteSetting = state._algorithmSettings.value.autoDeleteDownloads,
                downloadedVideos = list,
                onVideoDeleted = { deletedId ->
                    state.repository.updateDownloadStatus(deletedId, false, "", 0.0f)
                }
            )
        }
    }


    fun updateVideoCategory(videoId: String, newCategory: String, newTitle: String? = null) {
        state.scope.launch {
            state.repository.updateVideoCategory(videoId, newCategory, newTitle)
            if (state._activeVideo.value?.youtubeId == videoId) {
                val current = state._activeVideo.value
                if (current != null) {
                    state._activeVideo.value = current.copy(
                        category = newCategory,
                        title = if (!newTitle.isNullOrBlank()) newTitle.trim() else current.title
                    )
                }
            }
        }
    }


    fun toggleFavorite(video: VideoEntity) {
        val target = !video.isFavorite
        state._categoryVideos.value = state._categoryVideos.value.map {
            if (it.youtubeId == video.youtubeId) it.copy(isFavorite = target) else it
        }
        state._liveSearchResults.value = state._liveSearchResults.value.map {
            if (it.youtubeId == video.youtubeId) it.copy(isFavorite = target) else it
        }
        val current = state._activeVideo.value
        if (current != null && current.youtubeId == video.youtubeId) {
            state._activeVideo.value = current.copy(isFavorite = target)
        }
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            state.repository.toggleFavorite(video.copy(isFavorite = target))
        }
    }

    fun toggleFavorite(youtubeId: String, currentFavorite: Boolean) {
        val found = state._categoryVideos.value.find { it.youtubeId == youtubeId }
            ?: state._liveSearchResults.value.find { it.youtubeId == youtubeId }
            ?: state._activeVideo.value?.takeIf { it.youtubeId == youtubeId }
        if (found != null) {
            toggleFavorite(found)
        } else {
            val target = !currentFavorite
            state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val current = state._activeVideo.value
                if (current != null && current.youtubeId == youtubeId) {
                    val updated = current.copy(isFavorite = target)
                    state._activeVideo.value = updated
                    state.repository.saveVideo(updated)
                }
                state.repository.toggleFavorite(youtubeId, currentFavorite)
            }
        }
    }

    fun clearAllFavorites() {
        state._categoryVideos.value = state._categoryVideos.value.map { if (it.isFavorite) it.copy(isFavorite = false) else it }
        state._liveSearchResults.value = state._liveSearchResults.value.map { if (it.isFavorite) it.copy(isFavorite = false) else it }
        state._activeVideo.value?.let { active ->
            if (active.isFavorite) {
                state._activeVideo.value = active.copy(isFavorite = false)
            }
        }
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                state.repository.clearAllFavorites()
            } catch (e: Exception) {
                android.util.Log.e("YouTubeViewModel", "clearAllFavorites error: ${e.message}")
            }
        }
    }

    fun toggleWatchLater(video: VideoEntity) {
        val target = !video.isWatchLater
        state._categoryVideos.value = state._categoryVideos.value.map {
            if (it.youtubeId == video.youtubeId) it.copy(isWatchLater = target) else it
        }
        state._liveSearchResults.value = state._liveSearchResults.value.map {
            if (it.youtubeId == video.youtubeId) it.copy(isWatchLater = target) else it
        }
        val current = state._activeVideo.value
        if (current != null && current.youtubeId == video.youtubeId) {
            state._activeVideo.value = current.copy(isWatchLater = target)
        }
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            state.repository.toggleWatchLater(video.copy(isWatchLater = target))
        }
    }

    fun toggleWatchLater(youtubeId: String, currentWatchLater: Boolean) {
        val found = state._categoryVideos.value.find { it.youtubeId == youtubeId }
            ?: state._liveSearchResults.value.find { it.youtubeId == youtubeId }
            ?: state._feedBuffer.value.find { it.youtubeId == youtubeId }
            ?: state.watchLaterVideos.value.find { it.youtubeId == youtubeId }
            ?: state.watchHistory.value.find { it.youtubeId == youtubeId }
            ?: state.videos.value.find { it.youtubeId == youtubeId }
            ?: state._activeVideo.value?.takeIf { it.youtubeId == youtubeId }
        if (found != null) {
            toggleWatchLater(found)
        } else {
            val target = !currentWatchLater
            state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val current = state._activeVideo.value
                if (current != null && current.youtubeId == youtubeId) {
                    val updated = current.copy(isWatchLater = target)
                    state._activeVideo.value = updated
                    state.repository.saveVideo(updated)
                }
                state.repository.toggleWatchLater(youtubeId, currentWatchLater)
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

        state.scope.launch {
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

            state.repository.saveVideo(newVideo)

            if (!initialNote.isNullOrBlank()) {
                val note = VideoNoteEntity(
                    youtubeId = extractedId,
                    timestampSeconds = 0,
                    timestampFormatted = "00:00",
                    noteText = initialNote.trim()
                )
                state.repository.addNote(note)
            }

            state._activeVideo.value = newVideo
            state._activeVideoId.value = extractedId
            state._isPlayingAsShort.value = YouTubeUtils.isShortVideo(newVideo)
            onMarkVideoAsWatched(
                extractedId, 0, videoTitle, channel, newVideo.durationText, thumbnailUrl
            )

            onSuccess(newVideo)
        }
    }


    fun addNoteToActiveVideo(timestampSeconds: Int, timestampFormatted: String, noteText: String) {
        val videoId = state._activeVideoId.value ?: return
        if (noteText.isBlank()) return

        state.scope.launch {
            val note = VideoNoteEntity(
                youtubeId = videoId,
                timestampSeconds = timestampSeconds,
                timestampFormatted = timestampFormatted,
                noteText = noteText.trim()
            )
            state.repository.addNote(note)
        }
    }

    fun deleteNote(noteId: Long) {
        val videoId = state._activeVideoId.value ?: return
        state.scope.launch {
            state.repository.deleteNote(noteId, videoId)
        }
    }

    fun toggleDislikeVideo(video: VideoEntity, onSkipNext: (() -> Unit)? = null) {
        val current = state._dislikedVideoIds.value
        val isDisliked = video.youtubeId in current
        val chanName = video.channelName.trim()
        val currentDemoted = state._algorithmSettings.value.demotedCreators.toMutableList()

        if (isDisliked) {
            val next = current - video.youtubeId
            state._dislikedVideoIds.value = next
            algo.saveDislikedVideoIds(next)

            // Untoggling dislike: remove creator from demoted list
            if (chanName.isNotBlank() && currentDemoted.any { it.equals(chanName, ignoreCase = true) }) {
                currentDemoted.removeAll { it.equals(chanName, ignoreCase = true) }
                algo.updateAlgorithmSettings(state._algorithmSettings.value.copy(demotedCreators = currentDemoted))
            }
        } else {
            val next = current + video.youtubeId
            state._dislikedVideoIds.value = next
            algo.saveDislikedVideoIds(next)

            // Lower channel in algorithm ranking without disconnecting subscription
            if (chanName.isNotBlank() && !currentDemoted.any { it.equals(chanName, ignoreCase = true) }) {
                currentDemoted.add(chanName)
                algo.updateAlgorithmSettings(state._algorithmSettings.value.copy(demotedCreators = currentDemoted))
            }

            // If it was favorited, unfavorite
            if (video.isFavorite) {
                toggleFavorite(video.youtubeId, true)
            }

            onSkipNext?.invoke()
        }
    }

    fun deleteVideo(video: VideoEntity) {
        val newDisliked = state._dislikedVideoIds.value + video.youtubeId
        state._dislikedVideoIds.value = newDisliked
        algo.saveDislikedVideoIds(newDisliked)

        state._categoryVideos.value = state._categoryVideos.value.filter { it.youtubeId != video.youtubeId }
        state._feedBuffer.value = state._feedBuffer.value.filter { it.youtubeId != video.youtubeId }
        state._liveSearchResults.value = state._liveSearchResults.value.filter { it.youtubeId != video.youtubeId }
        state._shortsQueue.value = state._shortsQueue.value.filter { it.youtubeId != video.youtubeId }

        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            state.repository.deleteVideo(video)
            if (state._activeVideoId.value == video.youtubeId) {
                state._activeVideoId.value = null
            }
        }
    }

    fun markNotInterested(video: VideoEntity) {
        deleteVideo(video)
    }

}
