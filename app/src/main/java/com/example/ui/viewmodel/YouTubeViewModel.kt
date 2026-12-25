package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.GoogleAccount
import com.example.data.model.MutedChannelEntity
import com.example.data.model.PlaylistCategoryEntity
import com.example.data.model.VideoEntity
import com.example.data.model.VideoNoteEntity
import com.example.data.repository.AlgorithmSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

class YouTubeViewModel(application: Application) : AndroidViewModel(application) {

    private val state = ViewModelSharedState(application, viewModelScope)

    private lateinit var feedActions: ViewModelFeedActionsDelegate
    private lateinit var account: ViewModelAccountDelegate

    private val algo: ViewModelAlgorithmDelegate = ViewModelAlgorithmDelegate(
        state = state,
        onRefreshTrendingFeed = { feedActions.refreshTrendingFeed() },
        onTriggerVpsSync = { account.triggerVpsSync() },
        onRefreshFeed = { feedActions.refreshFeed() },
        onCheckExpiredDownloads = { videoActions.checkAndCleanExpiredDownloads() }
    )

    init {
        account = ViewModelAccountDelegate(
            state = state,
            onSaveSubscribedCreators = { algo.saveSubscribedCreators(it) },
            onClearHistory = { algo.clearHistory() },
            onRefreshFeed = { feedActions.refreshFeed() }
        )
        feedActions = ViewModelFeedActionsDelegate(
            state = state,
            algo = algo,
            onReplenishBuffer = { feedInit.replenishFeedBufferAsync() },
            onTriggerVpsSync = { account.triggerVpsSync() }
        )
    }

    private val feedInit = ViewModelFeedInitDelegate(
        state = state,
        algo = algo,
        onSortVideos = { list, opt -> feedActions.sortVideos(list, opt) },
        onTriggerVpsSync = { account.triggerVpsSync() },
        onLoadSavedAccounts = { account.loadSavedAccounts() },
        onCheckExpiredDownloads = { videoActions.checkAndCleanExpiredDownloads() }
    )

    private val playback: ViewModelPlaybackDelegate = ViewModelPlaybackDelegate(state, algo, account, { videoActions.checkAndCleanExpiredDownloads() }, { id, cur -> videoActions.toggleFavorite(id, cur) })
    private val videoActions = ViewModelVideoActionsDelegate(state, algo, account) { id, pos, title, ch, dur, thumb ->
        playback.markVideoAsWatched(id, pos, title, ch, dur, thumb)
    }

    val mutedChannels: StateFlow<List<MutedChannelEntity>> = state.mutedChannels
    val downloadedVideos: StateFlow<List<VideoEntity>> = state.downloadedVideos
    val downloadProgressMap: StateFlow<Map<String, Int>> = state.downloadProgressMap
    val googleAccount: StateFlow<GoogleAccount> = state.googleAccount
    val savedAccounts: StateFlow<List<GoogleAccount>> = state.savedAccounts
    val searchQuery: MutableStateFlow<String> = state.searchQuery
    val selectedCategory: MutableStateFlow<String> = state.selectedCategory
    val selectedTimeFilter: MutableStateFlow<String> = state.selectedTimeFilter
    val selectedDurationFilter: MutableStateFlow<String> = state.selectedDurationFilter
    val selectedTypeFilter: MutableStateFlow<String> = state.selectedTypeFilter
    val searchSortOption: MutableStateFlow<String> = state.searchSortOption
    val areAdvertsEnabled: StateFlow<Boolean> = state.areAdvertsEnabled
    val liveSearchResults: StateFlow<List<VideoEntity>> = state.liveSearchResults
    val categoryVideos: StateFlow<List<VideoEntity>> = state.categoryVideos
    val isLoadingMore: StateFlow<Boolean> = state.isLoadingMoreFlow
    val hasMoreResults: StateFlow<Boolean> = state.hasMoreResults
    val subscribedCreators: StateFlow<List<String>> = state.subscribedCreators
    val dislikedVideoIds: StateFlow<Set<String>> = state.dislikedVideoIds
    val algorithmSettings: StateFlow<AlgorithmSettings> = state.algorithmSettings
    val selectedSubscribedChannel: MutableStateFlow<String> = state.selectedSubscribedChannel
    val categories: StateFlow<List<PlaylistCategoryEntity>> = state.categories
    val videos: StateFlow<List<VideoEntity>> = state.videos
    val favoriteVideos: StateFlow<List<VideoEntity>> = state.favoriteVideos
    val watchLaterVideos: StateFlow<List<VideoEntity>> = state.watchLaterVideos
    val watchHistory: StateFlow<List<VideoEntity>> = state.watchHistory
    val watchedVideoIds: StateFlow<Set<String>> = state.watchedVideoIds
    val activeVideoId: StateFlow<String?> = state.activeVideoId
    val isPlayingAsShort: StateFlow<Boolean?> = state.isPlayingAsShort
    val isPlayerPlaying: StateFlow<Boolean> = state.isPlayerPlaying
    val playerCommand: SharedFlow<String> = state.playerCommand
    val activeVideo: StateFlow<VideoEntity?> = state.activeVideo
    val activeNotes: StateFlow<List<VideoNoteEntity>> = state.activeNotes
    val shortsQueue: StateFlow<List<VideoEntity>> = state.shortsQueue

    fun downloadVideo(video: VideoEntity, onComplete: () -> Unit = {}, onError: (String) -> Unit = {}) =
        videoActions.downloadVideo(video, onComplete, onError)

    fun deleteDownloadedVideo(video: VideoEntity) = videoActions.deleteDownloadedVideo(video)
    fun checkAndCleanExpiredDownloads() = videoActions.checkAndCleanExpiredDownloads()

    fun permanentlyDeleteChannel(channelName: String) = algo.permanentlyDeleteChannel(channelName)
    fun muteChannel(channelName: String) = algo.muteChannel(channelName)
    fun unmuteChannel(channelName: String) = algo.unmuteChannel(channelName)
    fun updateAlgorithmSettings(newSettings: AlgorithmSettings) = algo.updateAlgorithmSettings(newSettings)
    fun isChannelBlockedInMemory(channelName: String): Boolean = algo.isChannelBlockedInMemory(channelName)
    fun addSubscribedCreator(name: String) = algo.addSubscribedCreator(name)
    fun toggleSubscribedCreator(name: String): Boolean = algo.toggleSubscribedCreator(name)
    fun removeSubscribedCreator(name: String) = algo.removeSubscribedCreator(name)
    fun renameSubscribedCreator(oldName: String, newName: String) = algo.renameSubscribedCreator(oldName, newName)
    fun resetAlgorithm() = algo.resetAlgorithm()
    fun clearHistory() = algo.clearHistory()
    fun addCategory(name: String, iconName: String, colorHex: String) = algo.addCategory(name, iconName, colorHex)
    fun renameCategory(category: PlaylistCategoryEntity, newName: String) = algo.renameCategory(category, newName)
    fun deleteCategory(category: PlaylistCategoryEntity) = algo.deleteCategory(category)

    fun deriveDisplayNameFromEmail(email: String): String = account.deriveDisplayNameFromEmail(email)
    fun deriveInitials(name: String, email: String = ""): String = account.deriveInitials(name, email)
    fun signInGoogle(name: String, email: String, avatarUrl: String = "") = account.signInGoogle(name, email, avatarUrl)
    fun switchAccount(acc: GoogleAccount) = account.switchAccount(acc)
    fun removeAccount(email: String) = account.removeAccount(email)
    fun syncGoogleAccountData() = account.syncGoogleAccountData()
    fun signOutGoogle() = account.signOutGoogle()
    fun mergeIncomingSubscriptions(incoming: List<String>) = account.mergeIncomingSubscriptions(incoming)
    fun syncWithVps(onResult: (Boolean, String) -> Unit = { _, _ -> }) = account.syncWithVps(onResult)
    fun triggerVpsSync() = account.triggerVpsSync()
    fun onOAuthTokenReceived(accessToken: String) = account.onOAuthTokenReceived(accessToken)

    fun setSearchQuery(query: String) = feedActions.setSearchQuery(query)
    fun setSearchSortOption(option: String) = feedActions.setSearchSortOption(option)
    fun sortVideos(list: List<VideoEntity>, sortOption: String): List<VideoEntity> = feedActions.sortVideos(list, sortOption)
    fun setAdvertsEnabled(enabled: Boolean) = feedActions.setAdvertsEnabled(enabled)
    fun refreshTrendingFeed() = feedActions.refreshTrendingFeed()
    fun loadMoreCategoryVideos() = feedActions.loadMoreCategoryVideos()
    fun loadMoreSubscribedChannelVideos() = feedActions.loadMoreSubscribedChannelVideos()
    fun selectSubscribedChannel(channelName: String) = feedActions.selectSubscribedChannel(channelName)
    fun refreshSubscribedChannel(channelName: String) = feedActions.refreshSubscribedChannel(channelName)
    fun loadMoreSearchResults() = feedActions.loadMoreSearchResults()
    fun refreshFeed() = feedActions.refreshFeed()
    fun refreshShortsFeed() = feedActions.refreshShortsFeed()

    fun markVideoAsWatched(
        youtubeId: String,
        positionSeconds: Int = 0,
        title: String = "",
        channel: String = "",
        duration: String = "",
        thumbnail: String = "",
        notifyVps: Boolean = true
    ) = playback.markVideoAsWatched(youtubeId, positionSeconds, title, channel, duration, thumbnail, notifyVps)

    fun markVideoAsWatched(video: VideoEntity) = playback.markVideoAsWatched(
        youtubeId = video.youtubeId,
        positionSeconds = video.lastPositionSeconds,
        title = video.title,
        channel = video.channelName,
        duration = video.durationText,
        thumbnail = video.thumbnailUrl
    )

    fun togglePlayPause() = playback.togglePlayPause()
    fun pausePlayer() = playback.pausePlayer()
    fun resumePlayer() = playback.resumePlayer()
    fun seekBy(seconds: Int) = playback.seekBy(seconds)
    fun setPlayerPlaying(playing: Boolean) = playback.setPlayerPlaying(playing)
    fun playVideo(video: VideoEntity, isShort: Boolean = false) = playback.playVideo(video, isShort)
    fun playShort(video: VideoEntity) = playback.playShort(video)
    fun thumbsUpShort(video: VideoEntity) = playback.thumbsUpShort(video)
    fun thumbsDownShort(video: VideoEntity) = playback.thumbsDownShort(video)
    fun playNextShort(currentVideoId: String) = playback.playNextShort(currentVideoId)
    fun playPreviousShort(currentVideoId: String) = playback.playPreviousShort(currentVideoId)
    fun updatePlaybackPosition(youtubeId: String, positionSeconds: Int) = playback.updatePlaybackPosition(youtubeId, positionSeconds)
    fun setActiveVideo(youtubeId: String, startSeconds: Int = 0) = playback.setActiveVideo(youtubeId, startSeconds)
    fun clearActiveVideo() = playback.clearActiveVideo()

    fun updateVideoCategory(videoId: String, newCategory: String, newTitle: String? = null) =
        videoActions.updateVideoCategory(videoId, newCategory, newTitle)

    fun toggleFavorite(video: VideoEntity) = videoActions.toggleFavorite(video)
    fun toggleFavorite(youtubeId: String, currentFavorite: Boolean) = videoActions.toggleFavorite(youtubeId, currentFavorite)
    fun clearAllFavorites() = videoActions.clearAllFavorites()
    fun toggleWatchLater(video: VideoEntity) = videoActions.toggleWatchLater(video)
    fun toggleWatchLater(youtubeId: String, currentWatchLater: Boolean) = videoActions.toggleWatchLater(youtubeId, currentWatchLater)
    fun addVideoFromUrl(
        urlOrId: String,
        title: String,
        channelName: String,
        category: String,
        durationText: String,
        initialNote: String? = null,
        onSuccess: (VideoEntity) -> Unit,
        onError: (String) -> Unit
    ) = videoActions.addVideoFromUrl(urlOrId, title, channelName, category, durationText, initialNote, onSuccess, onError)

    fun addNoteToActiveVideo(timestampSeconds: Int, timestampFormatted: String, noteText: String) =
        videoActions.addNoteToActiveVideo(timestampSeconds, timestampFormatted, noteText)

    fun deleteNote(noteId: Long) = videoActions.deleteNote(noteId)
    fun toggleDislikeVideo(video: VideoEntity, onSkipNext: (() -> Unit)? = null) = videoActions.toggleDislikeVideo(video, onSkipNext)
    fun deleteVideo(video: VideoEntity) = videoActions.deleteVideo(video)
    fun markNotInterested(video: VideoEntity) = videoActions.markNotInterested(video)
}
