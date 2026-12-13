package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import com.example.data.model.GoogleAccount
import com.example.data.model.PlaylistCategoryEntity
import com.example.data.model.VideoEntity
import com.example.ui.components.VideoCard
import com.example.ui.theme.YouTubeRed

import androidx.compose.foundation.lazy.grid.LazyGridState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
internal data class HomeFeedFilterResult(
    val displayList: List<VideoEntity>,
    val candidateList: List<VideoEntity>,
    val isVideoHidden: (VideoEntity, Boolean) -> Boolean
)

@Composable
internal fun rememberHomeFeedFilterResult(
    searchQuery: String,
    extractedVideoId: String?,
    liveSearchResults: List<VideoEntity>,
    shortsQueue: List<VideoEntity>,
    selectedCategory: String,
    categoryVideos: List<VideoEntity>,
    videos: List<VideoEntity>,
    watchLaterVideos: List<VideoEntity>,
    historyVideos: List<VideoEntity>,
    watchedVideoIds: Set<String>,
    dislikedVideoIds: Set<String>,
    mutedChannels: List<com.example.data.model.MutedChannelEntity>,
    selectedSubscribedChannel: String,
    subscribedChannelsList: List<String>,
    selectedTimeFilter: String,
    selectedDurationFilter: String,
    selectedTypeFilter: String,
    normalizedSort: String,
    algorithmSettings: com.example.data.repository.AlgorithmSettings
): HomeFeedFilterResult {
            // Main Feed Video 2-Column Grid & Real Live Search Results & Subscribed Channel Filtering
            // Automatically remove any video that has been watched, disliked, or muted from the feed
            val watchedIds = remember(historyVideos, watchedVideoIds) {
                val histSet = historyVideos.filter { it.lastWatchedTimestamp > 0L || it.lastPositionSeconds > 0 }.map { it.youtubeId }.toSet()
                histSet + watchedVideoIds
            }

            val mutedChannelNames = remember(mutedChannels) {
                mutedChannels.map { it.channelName.lowercase().trim() }.filter { it.isNotEmpty() }.toSet()
            }

            fun isVideoHidden(video: VideoEntity, isSearch: Boolean = false): Boolean {
                val isWatched = if (isSearch) false else video.youtubeId in watchedIds
                val isDisliked = video.youtubeId in dislikedVideoIds
                val chName = video.channelName.lowercase().trim()
                val isMuted = chName in mutedChannelNames || mutedChannelNames.any { it == chName || (it.length >= 3 && chName.contains(it)) }
                return isWatched || isDisliked || isMuted
            }

            val candidateList = categoryVideos.ifEmpty { videos }

            val displayList by produceState(
                initialValue = candidateList,
                candidateList,
                liveSearchResults,
                shortsQueue,
                selectedSubscribedChannel,
                subscribedChannelsList,
                searchQuery,
                extractedVideoId,
                selectedCategory,
                selectedTimeFilter,
                selectedDurationFilter,
                selectedTypeFilter,
                normalizedSort,
                watchedIds,
                dislikedVideoIds,
                mutedChannelNames,
                mutedChannels,
                historyVideos,
                watchLaterVideos,
                algorithmSettings
            ) {
                value = withContext(Dispatchers.Default) {
                val baseCandidates = if (selectedTypeFilter == "Shorts" && searchQuery.isBlank() && selectedSubscribedChannel.isBlank()) {
                    (candidateList + shortsQueue).distinctBy { it.youtubeId }
                } else {
                    candidateList
                }
                val rawDisplayList = if (searchQuery.isNotBlank() && extractedVideoId == null) {
                    val searchList = if (liveSearchResults.isNotEmpty()) {
                        liveSearchResults
                    } else {
                        baseCandidates.filter {
                            it.title.contains(searchQuery, ignoreCase = true) ||
                            it.channelName.contains(searchQuery, ignoreCase = true)
                        }
                    }
                    val historyMap = historyVideos.associateBy { it.youtubeId }
                    searchList
                        .filter { !isVideoHidden(it, isSearch = true) }
                        .map { video ->
                            historyMap[video.youtubeId]?.let { hist ->
                                video.copy(
                                    lastWatchedTimestamp = hist.lastWatchedTimestamp,
                                    lastPositionSeconds = hist.lastPositionSeconds,
                                    isFavorite = hist.isFavorite,
                                    isWatchLater = hist.isWatchLater
                                )
                            } ?: video
                        }
                        .distinctBy { it.youtubeId }
                } else if (selectedSubscribedChannel.isNotBlank()) {
                    val targetCh = selectedSubscribedChannel.lowercase().trim()
                    baseCandidates.filter { video ->
                        val vCh = video.channelName.lowercase().trim()
                        (vCh.contains(targetCh) || targetCh.contains(vCh) || vCh.replace(" ", "") == targetCh.replace(" ", "") ||
                        (vCh.contains("youtube") && video.title.lowercase().contains(targetCh))) && !isVideoHidden(video)
                    }.distinctBy { it.youtubeId }
                } else if (selectedCategory == "🔔 Subscriptions") {
                    val subSet = subscribedChannelsList.map { it.lowercase().trim() }.filter { it.isNotBlank() }
                    baseCandidates.filter { video ->
                        val vCh = video.channelName.lowercase().trim()
                        val vTitle = video.title.lowercase().trim()
                        (subSet.any { sub -> vCh.contains(sub) || sub.contains(vCh) || vCh.replace(" ", "") == sub.replace(" ", "") } ||
                         (vCh.contains("youtube") && subSet.any { sub -> vTitle.contains(sub) })) &&
                        !isVideoHidden(video)
                    }.distinctBy { it.youtubeId }
                } else if (selectedCategory.contains("Favorite", ignoreCase = true) || selectedCategory.contains("Star", ignoreCase = true)) {
                    val allCandidate = (baseCandidates + videos).distinctBy { it.youtubeId }
                    allCandidate.filter { it.isFavorite && !isVideoHidden(it) }
                } else if (selectedCategory.contains("Watch Later", ignoreCase = true)) {
                    (watchLaterVideos + (baseCandidates + videos).filter { it.isWatchLater })
                        .distinctBy { it.youtubeId }
                        .filter { it.youtubeId !in dislikedVideoIds }
                } else if (selectedCategory.contains("24h", ignoreCase = true) || selectedCategory.contains("24 hours", ignoreCase = true) || selectedCategory.contains("Last 24", ignoreCase = true) || selectedCategory.equals("Today", ignoreCase = true)) {
                    val allCandidate = (baseCandidates + videos).distinctBy { it.youtubeId }
                    val within24h = allCandidate
                        .filter {
                            val timeLower = it.publishedTimeText.lowercase()
                            val sec = com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText)
                            (sec <= 86400L || timeLower.contains("min") || timeLower.contains("hour") || timeLower.contains("today") || timeLower.contains("1 day") || timeLower.contains("just now")) &&
                            !isVideoHidden(it)
                        }
                        .distinctBy { it.youtubeId }
                    if (within24h.isNotEmpty()) within24h else allCandidate.filter { !isVideoHidden(it) }.take(25)
                } else if (selectedCategory.contains("hour", ignoreCase = true)) {
                    val allCandidate = (baseCandidates + videos).distinctBy { it.youtubeId }
                    val withinHour = allCandidate
                        .filter {
                            val sec = com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText)
                            (sec <= 3600L || it.publishedTimeText.lowercase().contains("min") || it.publishedTimeText.lowercase().contains("just now")) && !isVideoHidden(it)
                        }
                        .distinctBy { it.youtubeId }
                    if (withinHour.isNotEmpty()) withinHour else allCandidate.filter { !isVideoHidden(it) }.take(25)
                } else if (selectedCategory.contains("week", ignoreCase = true)) {
                    val allCandidate = (baseCandidates + videos).distinctBy { it.youtubeId }
                    val withinWeek = allCandidate
                        .filter {
                            val sec = com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText)
                            sec <= 604800L && !isVideoHidden(it)
                        }
                        .distinctBy { it.youtubeId }
                    if (withinWeek.isNotEmpty()) withinWeek else allCandidate.filter { !isVideoHidden(it) }.take(25)
                } else if (selectedCategory.contains("month", ignoreCase = true)) {
                    val allCandidate = (baseCandidates + videos).distinctBy { it.youtubeId }
                    val withinMonth = allCandidate
                        .filter {
                            val sec = com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText)
                            sec <= 2592000L && !isVideoHidden(it)
                        }
                        .distinctBy { it.youtubeId }
                    if (withinMonth.isNotEmpty()) withinMonth else allCandidate.filter { !isVideoHidden(it) }.take(25)
                } else if (selectedCategory.contains("Latest", ignoreCase = true) || selectedCategory == "All") {
                    val allCandidate = (baseCandidates + videos).distinctBy { it.youtubeId }
                    allCandidate.filter { !isVideoHidden(it) }
                } else {
                    val primaryMatches = baseCandidates
                        .filter { (it.category.equals(selectedCategory, ignoreCase = true) ||
                                   it.title.contains(selectedCategory, ignoreCase = true) ||
                                   it.channelName.contains(selectedCategory, ignoreCase = true)) && !isVideoHidden(it) }
                        .distinctBy { it.youtubeId }
                    if (primaryMatches.isNotEmpty()) {
                        primaryMatches
                    } else if (categoryVideos.isNotEmpty()) {
                        categoryVideos.filter { !isVideoHidden(it) }.distinctBy { it.youtubeId }
                    } else {
                        emptyList()
                    }
                }

                // 1. Upload Date Filter
                val timeFilteredList = if (selectedTimeFilter != "Any Time") {
                    val maxSeconds = when (selectedTimeFilter.lowercase().trim()) {
                        "last hour", "1 hour" -> 3600L
                        "today", "last 24h", "last 24 hours", "24 hours", "24h" -> 86400L
                        "this week", "week" -> 604800L
                        "this month", "month" -> 2592000L
                        "this year", "year" -> 31536000L
                        else -> Long.MAX_VALUE
                    }
                    rawDisplayList.filter { video ->
                        val sec = com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(video.publishedTimeText)
                        val tLower = video.publishedTimeText.lowercase()
                        sec <= maxSeconds || (maxSeconds == 86400L && (tLower.contains("min") || tLower.contains("hour") || tLower.contains("today") || tLower.contains("1 day") || tLower.contains("just now")))
                    }
                } else {
                    rawDisplayList
                }

                // 2. Length (Duration) Filter
                val durationFilteredList = when {
                    selectedDurationFilter.equals("Under 4 min", ignoreCase = true) ||
                    selectedDurationFilter.equals("< 4 min", ignoreCase = true) -> timeFilteredList.filter {
                        val sec = com.example.util.YouTubeUtils.parseFormattedTimeToSeconds(it.durationText)
                        sec in 1..239
                    }
                    selectedDurationFilter.equals("4 - 20 min", ignoreCase = true) ||
                    selectedDurationFilter.equals("4–20 min", ignoreCase = true) -> timeFilteredList.filter {
                        val sec = com.example.util.YouTubeUtils.parseFormattedTimeToSeconds(it.durationText)
                        sec in 240..1200
                    }
                    selectedDurationFilter.equals("Over 20 min", ignoreCase = true) ||
                    selectedDurationFilter.equals("> 20 min", ignoreCase = true) -> timeFilteredList.filter {
                        val sec = com.example.util.YouTubeUtils.parseFormattedTimeToSeconds(it.durationText)
                        sec > 1200
                    }
                    else -> timeFilteredList
                }

                // 3. Content Type Filter (All / Videos / Shorts / Live)
                val typeFilteredList = when (selectedTypeFilter) {
                    "Shorts" -> durationFilteredList.filter {
                        val sec = com.example.util.YouTubeUtils.parseFormattedTimeToSeconds(it.durationText)
                        com.example.util.YouTubeUtils.isShortVideo(it) || sec in 1..60
                    }
                    "Videos" -> durationFilteredList.filter {
                        !com.example.util.YouTubeUtils.isShortVideo(it) &&
                        !it.publishedTimeText.contains("live", ignoreCase = true) &&
                        !it.viewCountText.contains("watching", ignoreCase = true)
                    }
                    "Live" -> durationFilteredList.filter {
                        (it.publishedTimeText.contains("live", ignoreCase = true) && !it.publishedTimeText.contains("streamed", ignoreCase = true)) ||
                        it.viewCountText.contains("watching", ignoreCase = true) ||
                        it.durationText.equals("LIVE", ignoreCase = true)
                    }
                    else -> durationFilteredList
                }

                fun applyVideoSort(source: List<VideoEntity>, sortMode: String): List<VideoEntity> {
                    val canonicalSort = com.example.data.remote.YouTubeLiveSearchService.normalizeSortOption(sortMode)
                    if (canonicalSort == "Relevance") return source
                    val pubSecMap = source.associate { it.youtubeId to com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                    val viewCountMap = source.associate { it.youtubeId to com.example.util.YouTubeUtils.parseViewCount(it.viewCountText) }
                    val durationMap = source.associate { it.youtubeId to com.example.util.YouTubeUtils.parseFormattedTimeToSeconds(it.durationText) }
                    return when (canonicalSort) {
                        "Most Viewed", "Top Rated" -> source.sortedWith(
                            compareByDescending<VideoEntity> { viewCountMap[it.youtubeId] ?: 0L }
                                .thenBy { pubSecMap[it.youtubeId] ?: Long.MAX_VALUE }
                        )
                        "Oldest" -> source.sortedWith(
                            compareByDescending<VideoEntity> { pubSecMap[it.youtubeId] ?: 0L }
                                .thenBy { it.addedTimestamp }
                        )
                        "Longest" -> source.sortedWith(
                            compareByDescending<VideoEntity> { durationMap[it.youtubeId] ?: 0 }
                                .thenByDescending { viewCountMap[it.youtubeId] ?: 0L }
                        )
                        "Shortest" -> source.sortedWith(
                            compareBy<VideoEntity> {
                                val sec = durationMap[it.youtubeId] ?: 0
                                if (sec > 0) sec else Int.MAX_VALUE
                            }.thenBy { pubSecMap[it.youtubeId] ?: Long.MAX_VALUE }
                        )
                        else -> source.sortedWith( // "Latest"
                            compareBy<VideoEntity> { pubSecMap[it.youtubeId] ?: Long.MAX_VALUE }
                                .thenByDescending { it.addedTimestamp }
                        )
                    }
                }

                if (searchQuery.isNotBlank()) {
                    applyVideoSort(typeFilteredList, normalizedSort)
                } else if (selectedSubscribedChannel.isNotBlank()) {
                    applyVideoSort(typeFilteredList, normalizedSort)
                } else {
                    val rankedDisplayList = com.example.data.repository.RecommendationEngine.scoreAndRankVideos(
                        videos = typeFilteredList,
                        favorites = videos.filter { it.isFavorite },
                        watchHistory = historyVideos,
                        mutedChannels = mutedChannels,
                        dislikedVideoIds = dislikedVideoIds,
                        settings = algorithmSettings
                    )
                    applyVideoSort(rankedDisplayList, normalizedSort)
                }
            }
            }

            var isRefreshing by remember { mutableStateOf(false) }
    return HomeFeedFilterResult(
        displayList = displayList,
        candidateList = candidateList,
        isVideoHidden = ::isVideoHidden
    )
}
