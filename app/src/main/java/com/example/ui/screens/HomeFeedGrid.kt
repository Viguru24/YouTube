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
@Composable
internal fun ColumnScope.HomeFeedGrid(
    feedResult: HomeFeedFilterResult,
    searchQuery: String,
    selectedCategory: String,
    selectedTypeFilter: String,
    selectedSubscribedChannel: String,
    hasActiveFilter: Boolean,
    shortsQueue: List<VideoEntity>,
    videos: List<VideoEntity>,
    historyVideos: List<VideoEntity>,
    algorithmSettings: com.example.data.repository.AlgorithmSettings,
    gridState: LazyGridState,
    coroutineScope: CoroutineScope,
    categories: List<com.example.data.model.PlaylistCategoryEntity>,
    onLoadMore: () -> Unit,
    isLoadingMore: Boolean = false,
    hasMoreResults: Boolean = true,
    onRefreshFeed: () -> Unit,
    onRefreshSubscribedChannel: (String) -> Unit,
    onSubscribedChannelSelected: (String) -> Unit,
    onCategorySelected: (String) -> Unit,
    resetAllSortAndFilters: () -> Unit,
    onOpenAddVideoDialog: () -> Unit,
    onVideoClick: (VideoEntity) -> Unit,
    onShortClick: (VideoEntity) -> Unit,
    onFavoriteToggle: (VideoEntity) -> Unit,
    onWatchLaterToggle: (VideoEntity) -> Unit,
    onSaveToSubjectClick: (VideoEntity) -> Unit,
    onNotInterested: (VideoEntity) -> Unit,
    onMuteChannel: (String) -> Unit,
    onDeleteVideo: (VideoEntity) -> Unit,
    dismissKeyboard: () -> Unit
) {
    val displayList = feedResult.displayList
    val candidateList = feedResult.candidateList
    val isVideoHidden = feedResult.isVideoHidden
    var isRefreshing by remember { mutableStateOf(false) }
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    isRefreshing = true
                    coroutineScope.launch {
                        onRefreshFeed()
                        kotlinx.coroutines.delay(1200L)
                        isRefreshing = false
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
            ) {
                if (displayList.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { dismissKeyboard() })
                            }
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VideoLibrary,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(72.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        val isFilteredEmpty = hasActiveFilter && searchQuery.isEmpty() && candidateList.isNotEmpty()
                        Text(
                            text = when {
                                isFilteredEmpty -> "No videos match your current filters"
                                searchQuery.isNotEmpty() -> "Searching YouTube for '$searchQuery'..."
                                selectedSubscribedChannel.isNotBlank() -> "Fetching latest videos for '$selectedSubscribedChannel'..."
                                else -> "Loading $selectedCategory videos..."
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (isFilteredEmpty) "Try adjusting Length, Upload Date, or Type filters, or reset to see all videos." else "Discover endless videos by scrolling or searching any topic!",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp)
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        if (isFilteredEmpty) {
                            Button(
                                onClick = { resetAllSortAndFilters() },
                                colors = ButtonDefaults.buttonColors(containerColor = YouTubeRed)
                            ) {
                                Icon(imageVector = Icons.Filled.Refresh, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Reset Filters")
                            }
                        } else {
                            Button(
                                onClick = onOpenAddVideoDialog,
                                colors = ButtonDefaults.buttonColors(containerColor = YouTubeRed)
                            ) {
                                Icon(imageVector = Icons.Filled.Add, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (searchQuery.isNotEmpty()) "Add '$searchQuery' as Custom Video" else "Add Video")
                            }
                        }
                    }
                }
                } else {
                // Automatically prefetch more videos if unwatched count is low
                LaunchedEffect(displayList.size) {
                    if (displayList.size < 6 && searchQuery.isBlank()) {
                        onLoadMore()
                    }
                }

                val shortsList = remember(displayList, shortsQueue, algorithmSettings.shortsMode, selectedTypeFilter, hasActiveFilter) {
                    if (algorithmSettings.shortsMode == "Hidden" ||
                        selectedTypeFilter == "Videos" ||
                        selectedTypeFilter == "Live" ||
                        selectedTypeFilter == "Shorts"
                    ) {
                        emptyList()
                    } else if (hasActiveFilter) {
                        displayList.filter {
                            com.example.util.YouTubeUtils.isShortVideo(it) &&
                            !isVideoHidden(it, false) &&
                            !com.example.util.YouTubeUtils.isForeignLanguageContent(it.title, it.channelName)
                        }
                    } else {
                        val fromQueue = shortsQueue.filter {
                            com.example.util.YouTubeUtils.isShortVideo(it) &&
                            !isVideoHidden(it, false) &&
                            !com.example.util.YouTubeUtils.isForeignLanguageContent(it.title, it.channelName)
                        }
                        if (fromQueue.isNotEmpty()) {
                            fromQueue
                        } else {
                            displayList.filter {
                                com.example.util.YouTubeUtils.isShortVideo(it) &&
                                !isVideoHidden(it, false) &&
                                !com.example.util.YouTubeUtils.isForeignLanguageContent(it.title, it.channelName)
                            }
                        }
                    }
                }
                val mainVideosList = remember(displayList, selectedTypeFilter) {
                    if (selectedTypeFilter == "Shorts") {
                        displayList
                    } else {
                        displayList.filter { !com.example.util.YouTubeUtils.isShortVideo(it) }
                    }
                }
                val recommendationReasons by produceState(
                    initialValue = emptyMap<String, String>(),
                    mainVideosList,
                    videos,
                    historyVideos
                ) {
                    value = withContext(Dispatchers.Default) {
                        val favs = videos.filter { it.isFavorite }
                        com.example.data.repository.RecommendationEngine.getRecommendationReasons(mainVideosList, favs, historyVideos)
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(1),
                        state = gridState,
                        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 88.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                    if (selectedSubscribedChannel.isNotBlank() && searchQuery.isBlank()) {
                        item(span = { GridItemSpan(1) }) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Latest Uploads: $selectedSubscribedChannel",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = YouTubeRed
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { onRefreshSubscribedChannel(selectedSubscribedChannel) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Refresh,
                                            contentDescription = "Refresh Channel",
                                            tint = YouTubeRed,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            onSubscribedChannelSelected("")
                                            onCategorySelected("All")
                                        }
                                    ) {
                                        Text("Clear ✖", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    } else if (searchQuery.isNotEmpty()) {
                        item(span = { GridItemSpan(1) }) {
                            Text(
                                text = "Search Results for '$searchQuery'",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = YouTubeRed
                            )
                        }
                    } else if (selectedCategory != "All") {
                        item(span = { GridItemSpan(1) }) {
                            Text(
                                text = "$selectedCategory Videos",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = YouTubeRed
                            )
                        }
                    }

                    // 1. Horizontal Shorts Reel Section (If Shorts exist)
                    if (shortsList.isNotEmpty()) {
                        item(span = { GridItemSpan(1) }) {
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FlashOn,
                                        contentDescription = null,
                                        tint = YouTubeRed,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Shorts",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    items(shortsList, key = { it.youtubeId }) { shortVideo ->
                                        ShortsReelCard(
                                            video = shortVideo,
                                            onClick = {
                                                dismissKeyboard()
                                                android.util.Log.d("ShortsReel", "ShortsReelCard CLICKED: ${shortVideo.youtubeId} - ${shortVideo.title}")
                                                onShortClick(shortVideo)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. Main Videos Section (2-Column Grid)
                    itemsIndexed(
                        items = mainVideosList,
                        key = { _, video -> video.youtubeId },
                        contentType = { _, _ -> "video_card" }
                    ) { index, video ->
                        // Infinite scroll trigger: prefetch when within last 4 items of current batch
                        if (index >= (mainVideosList.size - 4).coerceAtLeast(0)) {
                            LaunchedEffect(index, mainVideosList.size) {
                                onLoadMore()
                            }
                        }

                        val reason = recommendationReasons[video.youtubeId].orEmpty()

                        VideoCard(
                            video = video,
                            onVideoClick = { v ->
                                dismissKeyboard()
                                onVideoClick(v)
                            },
                            onFavoriteToggle = onFavoriteToggle,
                            onWatchLaterToggle = onWatchLaterToggle,
                            onDeleteClick = onDeleteVideo,
                            recommendationReason = reason,
                            onMuteChannel = onMuteChannel,
                            onSaveToSubject = { v -> onSaveToSubjectClick(video) },
                            onNotInterested = onDeleteVideo,
                            onChannelClick = { ch ->
                                dismissKeyboard()
                                onSubscribedChannelSelected(ch)
                            },
                            modifier = Modifier.animateItem()
                        )
                    }

                    // Bottom loading indicator & infinite scroll anchor
                    if (mainVideosList.isNotEmpty()) {
                        item(span = { GridItemSpan(1) }) {
                            LaunchedEffect(mainVideosList.size, searchQuery, hasMoreResults, isLoadingMore) {
                                if (hasMoreResults && !isLoadingMore) {
                                    onLoadMore()
                                }
                            }
                            if (isLoadingMore) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        color = YouTubeRed,
                                        strokeWidth = 2.5.dp
                                    )
                                }
                            } else if (!hasMoreResults) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "No more results",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    )
                                }
                            }
                        }
                    }
                }

                // Floating "Back to Top" Action Button
                val showScrollToTop by remember {
                    derivedStateOf { gridState.firstVisibleItemIndex > 3 }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showScrollToTop,
                    enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(),
                    exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 96.dp, end = 16.dp)
                ) {
                    FloatingActionButton(
                        onClick = {
                            coroutineScope.launch {
                                gridState.animateScrollToItem(0)
                            }
                        },
                        containerColor = YouTubeRed,
                        contentColor = Color.White,
                        modifier = Modifier.size(46.dp),
                        shape = androidx.compose.foundation.shape.CircleShape
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ArrowUpward,
                            contentDescription = "Scroll to top",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
}
    }
}
