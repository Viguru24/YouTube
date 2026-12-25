package com.example.data.repository

import com.example.data.dao.PlaylistCategoryDao
import com.example.data.dao.VideoDao
import com.example.data.dao.VideoNoteDao
import com.example.data.model.PlaylistCategoryEntity
import com.example.data.model.VideoEntity
import com.example.data.model.VideoNoteEntity
import com.example.util.YouTubeUtils
import kotlinx.coroutines.flow.Flow

class YouTubeRepository(
    private val videoDao: VideoDao,
    private val videoNoteDao: VideoNoteDao,
    private val categoryDao: PlaylistCategoryDao,
    private val mutedChannelDao: com.example.data.db.MutedChannelDao
) {
    val allVideos: Flow<List<VideoEntity>> = videoDao.getAllVideos()
    val favoriteVideos: Flow<List<VideoEntity>> = videoDao.getFavoriteVideos()
    val watchLaterVideos: Flow<List<VideoEntity>> = videoDao.getWatchLaterVideos()
    val watchHistory: Flow<List<VideoEntity>> = videoDao.getWatchHistory()
    val downloadedVideos: Flow<List<VideoEntity>> = videoDao.getDownloadedVideos()
    val categories: Flow<List<PlaylistCategoryEntity>> = categoryDao.getAllCategories()
    val mutedChannels: Flow<List<com.example.data.model.MutedChannelEntity>> = mutedChannelDao.getAllMutedChannels()

    suspend fun muteChannel(channelName: String) {
        val trimmed = channelName.trim()
        if (trimmed.isBlank()) return
        mutedChannelDao.muteChannel(com.example.data.model.MutedChannelEntity(trimmed))
        videoDao.deleteVideosByChannel(trimmed)
    }

    suspend fun permanentlyDeleteChannel(channelName: String) {
        muteChannel(channelName)
    }

    suspend fun unmuteChannel(channelName: String) {
        val trimmed = channelName.trim()
        if (trimmed.isBlank()) return
        mutedChannelDao.deleteByName(trimmed)
    }

    suspend fun isChannelBlocked(channelName: String): Boolean {
        val trimmed = channelName.trim()
        if (trimmed.isBlank()) return false
        return mutedChannelDao.isChannelMuted(trimmed)
    }

    suspend fun cleanupStaleRecommendations() {
        val sevenDaysAgo = System.currentTimeMillis() - (7 * 24 * 60 * 60 * 1000L)
        videoDao.deleteStaleUnsavedVideos(sevenDaysAgo)
    }

    suspend fun clearUnsavedRecommendations() {
        videoDao.clearUnsavedVideos()
    }

    fun getVideosByCategory(category: String): Flow<List<VideoEntity>> {
        return videoDao.getVideosByCategory(category)
    }

    suspend fun getAllVideosDirect(): List<VideoEntity> {
        return videoDao.getAllVideosDirect()
    }

    suspend fun getVideosByCategoryDirect(category: String): List<VideoEntity> {
        return videoDao.getVideosByCategoryDirect(category)
    }

    fun getVideosByChannel(channelName: String): Flow<List<VideoEntity>> {
        return videoDao.getVideosByChannel(channelName)
    }

    suspend fun getVideosByChannelDirect(channelName: String): List<VideoEntity> {
        return videoDao.getVideosByChannelDirect(channelName)
    }

    fun getVideoById(youtubeId: String): Flow<VideoEntity?> {
        return videoDao.getVideoByIdFlow(youtubeId)
    }

    suspend fun getVideoDirect(youtubeId: String): VideoEntity? {
        return videoDao.getVideoById(youtubeId)
    }

    fun searchVideos(query: String): Flow<List<VideoEntity>> {
        return videoDao.searchVideos(query)
    }

    suspend fun searchVideosDirect(query: String): List<VideoEntity> {
        return videoDao.searchVideosDirect(query)
    }

    suspend fun updateVideoMetadata(youtubeId: String, title: String, channelName: String) {
        videoDao.updateVideoMetadata(youtubeId, title, channelName)
    }

    suspend fun saveVideo(video: VideoEntity) {
        if (isChannelBlocked(video.channelName)) return
        val existing = videoDao.getVideoById(video.youtubeId)
        if (existing != null) {
            val resolvedChannel = if (
                com.example.data.remote.YouTubeLiveSearchService.isGenericChannelName(video.channelName) &&
                !com.example.data.remote.YouTubeLiveSearchService.isGenericChannelName(existing.channelName)
            ) existing.channelName else video.channelName
            val resolvedTitle = if (
                com.example.data.remote.YouTubeLiveSearchService.isGenericVideoTitle(video.title, video.youtubeId) &&
                !com.example.data.remote.YouTubeLiveSearchService.isGenericVideoTitle(existing.title, existing.youtubeId)
            ) existing.title else video.title
            val updated = video.copy(
                title = resolvedTitle,
                channelName = resolvedChannel,
                lastPositionSeconds = if (video.lastPositionSeconds > 0) video.lastPositionSeconds else existing.lastPositionSeconds,
                lastWatchedTimestamp = if (video.lastWatchedTimestamp > 0) video.lastWatchedTimestamp else existing.lastWatchedTimestamp,
                isFavorite = existing.isFavorite,
                isWatchLater = existing.isWatchLater,
                isDownloaded = existing.isDownloaded,
                localFilePath = existing.localFilePath,
                downloadSizeMb = existing.downloadSizeMb
            )
            videoDao.insertVideo(updated)
        } else {
            videoDao.insertVideo(video)
        }
    }

    suspend fun saveVideos(videos: List<VideoEntity>) {
        if (videos.isEmpty()) return
        val filtered = videos.filter { !isChannelBlocked(it.channelName) }
        if (filtered.isEmpty()) return
        val ids = filtered.map { it.youtubeId }
        val existingMap = try {
            videoDao.getVideosByIds(ids).associateBy { it.youtubeId }
        } catch (e: Exception) {
            emptyMap()
        }
        val toInsert = filtered.map { video ->
            val existing = existingMap[video.youtubeId]
            if (existing != null) {
                val resolvedChannel = if (
                    com.example.data.remote.YouTubeLiveSearchService.isGenericChannelName(video.channelName) &&
                    !com.example.data.remote.YouTubeLiveSearchService.isGenericChannelName(existing.channelName)
                ) existing.channelName else video.channelName
                val resolvedTitle = if (
                    com.example.data.remote.YouTubeLiveSearchService.isGenericVideoTitle(video.title, video.youtubeId) &&
                    !com.example.data.remote.YouTubeLiveSearchService.isGenericVideoTitle(existing.title, existing.youtubeId)
                ) existing.title else video.title
                video.copy(
                    title = resolvedTitle,
                    channelName = resolvedChannel,
                    lastPositionSeconds = if (video.lastPositionSeconds > 0) video.lastPositionSeconds else existing.lastPositionSeconds,
                    lastWatchedTimestamp = if (video.lastWatchedTimestamp > 0) video.lastWatchedTimestamp else existing.lastWatchedTimestamp,
                    isFavorite = existing.isFavorite,
                    isWatchLater = existing.isWatchLater,
                    isDownloaded = existing.isDownloaded,
                    localFilePath = existing.localFilePath,
                    downloadSizeMb = existing.downloadSizeMb
                )
            } else {
                video
            }
        }
        videoDao.insertVideos(toInsert)
    }

    suspend fun updatePlaybackPosition(youtubeId: String, positionSeconds: Int) {
        if (positionSeconds >= 0) {
            val existing = videoDao.getVideoById(youtubeId)
            if (existing != null) {
                videoDao.updateWatchHistory(youtubeId, System.currentTimeMillis(), positionSeconds)
            } else {
                videoDao.insertVideo(
                    VideoEntity(
                        youtubeId = youtubeId,
                        title = "YouTube Video ($youtubeId)",
                        channelName = "YouTube",
                        thumbnailUrl = com.example.util.YouTubeUtils.getThumbnailUrl(youtubeId),
                        lastPositionSeconds = positionSeconds,
                        lastWatchedTimestamp = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    suspend fun toggleFavorite(video: VideoEntity) {
        val existing = videoDao.getVideoById(video.youtubeId)
        val target = if (existing != null) !existing.isFavorite else !video.isFavorite
        val toSave = (existing ?: video).copy(isFavorite = target)
        videoDao.insertVideo(toSave)
    }

    suspend fun toggleFavorite(youtubeId: String, currentFavorite: Boolean) {
        val target = !currentFavorite
        val existing = videoDao.getVideoById(youtubeId)
        if (existing != null) {
            videoDao.insertVideo(existing.copy(isFavorite = target))
        } else {
            videoDao.insertVideo(
                VideoEntity(
                    youtubeId = youtubeId,
                    title = "YouTube Video",
                    channelName = "YouTube",
                    thumbnailUrl = YouTubeUtils.getThumbnailUrl(youtubeId),
                    durationText = "",
                    category = "YouTube",
                    isFavorite = target
                )
            )
        }
    }

    suspend fun clearAllFavorites() {
        videoDao.clearAllFavorites()
    }

    suspend fun toggleWatchLater(video: VideoEntity) {
        val existing = videoDao.getVideoById(video.youtubeId)
        val target = if (existing != null) !existing.isWatchLater else !video.isWatchLater
        val toSave = (existing ?: video).copy(isWatchLater = target)
        videoDao.insertVideo(toSave)
    }

    suspend fun toggleWatchLater(youtubeId: String, currentWatchLater: Boolean) {
        val target = !currentWatchLater
        val existing = videoDao.getVideoById(youtubeId)
        if (existing != null) {
            videoDao.insertVideo(existing.copy(isWatchLater = target))
        } else {
            videoDao.insertVideo(
                VideoEntity(
                    youtubeId = youtubeId,
                    title = "YouTube Video",
                    channelName = "YouTube",
                    thumbnailUrl = YouTubeUtils.getThumbnailUrl(youtubeId),
                    durationText = "",
                    category = "YouTube",
                    isWatchLater = target
                )
            )
        }
    }

    suspend fun updateWatchLater(youtubeId: String, isWatchLater: Boolean) {
        val existing = videoDao.getVideoById(youtubeId)
        if (existing != null) {
            videoDao.insertVideo(existing.copy(isWatchLater = isWatchLater))
        } else {
            videoDao.updateWatchLater(youtubeId, isWatchLater)
        }
    }

    suspend fun updateWatchHistory(youtubeId: String, lastPosSeconds: Int) {
        val existing = videoDao.getVideoById(youtubeId)
        val posToSave = if (lastPosSeconds > 0) lastPosSeconds else (existing?.lastPositionSeconds ?: 0)
        if (existing != null) {
            videoDao.updateWatchHistory(youtubeId, System.currentTimeMillis(), posToSave)
        } else {
            videoDao.insertVideo(
                VideoEntity(
                    youtubeId = youtubeId,
                    title = "YouTube Video ($youtubeId)",
                    channelName = "YouTube",
                    thumbnailUrl = com.example.util.YouTubeUtils.getThumbnailUrl(youtubeId),
                    lastPositionSeconds = posToSave,
                    lastWatchedTimestamp = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun updateDownloadStatus(youtubeId: String, isDownloaded: Boolean, localFilePath: String, downloadSizeMb: Float) {
        videoDao.updateDownloadStatus(youtubeId, isDownloaded, localFilePath, downloadSizeMb)
    }

    suspend fun deleteVideo(video: VideoEntity) {
        videoDao.deleteVideo(video)
    }

    suspend fun deleteVideoById(youtubeId: String) {
        videoDao.deleteVideoById(youtubeId)
    }

    suspend fun clearHistory() {
        videoDao.clearWatchHistory()
    }

    // Notes
    fun getNotesForVideo(youtubeId: String): Flow<List<VideoNoteEntity>> {
        return videoNoteDao.getNotesForVideo(youtubeId)
    }

    suspend fun addNote(note: VideoNoteEntity) {
        videoNoteDao.insertNote(note)
        // update video note count
        val count = videoNoteDao.getNotesCount(note.youtubeId)
        val video = videoDao.getVideoById(note.youtubeId)
        video?.let {
            videoDao.updateVideo(it.copy(notesCount = count))
        }
    }

    suspend fun deleteNote(noteId: Long, youtubeId: String) {
        videoNoteDao.deleteNote(noteId)
        val count = videoNoteDao.getNotesCount(youtubeId)
        val video = videoDao.getVideoById(youtubeId)
        video?.let {
            videoDao.updateVideo(it.copy(notesCount = count))
        }
    }

    // Categories
    suspend fun updateVideoCategory(youtubeId: String, newCategory: String, newTitle: String? = null) {
        val existing = videoDao.getVideoById(youtubeId)
        if (existing != null) {
            val updated = if (!newTitle.isNullOrBlank()) {
                existing.copy(category = newCategory, title = newTitle.trim())
            } else {
                existing.copy(category = newCategory)
            }
            videoDao.insertVideo(updated)
        }
    }

    suspend fun addCategory(category: PlaylistCategoryEntity) {
        categoryDao.insertCategory(category)
    }

    suspend fun updateCategory(category: PlaylistCategoryEntity) {
        categoryDao.updateCategory(category)
    }

    suspend fun deleteCategory(categoryId: Long) {
        categoryDao.deleteCategory(categoryId)
    }

    suspend fun deleteCategoryByName(name: String) {
        categoryDao.deleteCategoryByName(name)
    }
}
