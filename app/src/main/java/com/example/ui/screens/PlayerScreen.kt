package com.example.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.*
import com.example.util.findActivity
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.model.GoogleAccount
import com.example.data.model.VideoEntity
import com.example.data.model.VideoNoteEntity
import com.example.ui.components.YouTubePlayerView
import com.example.ui.theme.GoldStar
import com.example.ui.theme.YouTubeRed


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    video: VideoEntity,
    notes: List<VideoNoteEntity>,
    playlistVideos: List<VideoEntity>,
    googleAccount: GoogleAccount,
    isInPipMode: Boolean = false,
    onEnterPip: () -> Unit = {},
    playerCommandFlow: kotlinx.coroutines.flow.SharedFlow<String>? = null,
    onPlayingStateChanged: (Boolean) -> Unit = {},
    onBackClick: () -> Unit,
    onFavoriteToggle: (VideoEntity) -> Unit,
    onWatchLaterToggle: (VideoEntity) -> Unit,
    isDisliked: Boolean = false,
    onDislikeToggle: (VideoEntity) -> Unit = {},
    onAddNote: (timestampSeconds: Int, timestampFormatted: String, noteText: String) -> Unit,
    onDeleteNote: (noteId: Long) -> Unit,
    onSelectOtherVideo: (VideoEntity) -> Unit,
    onOpenGoogleAuth: () -> Unit,
    areAdvertsEnabled: Boolean = false,
    onNotInterested: (VideoEntity) -> Unit = {},
    onSaveToSubject: (video: VideoEntity, subject: String) -> Unit = { _, _ -> },
    isDownloaded: Boolean = false,
    downloadProgress: Int = 0,
    onDownloadClick: () -> Unit = {},
    onDeleteDownloadClick: () -> Unit = {},
    subscribedCreators: List<String> = emptyList(),
    onToggleSubscribe: (String) -> Unit = {},
    onPermanentlyDeleteChannel: (String) -> Unit = {},
    onSelectChannel: (String) -> Unit = {},
    onPositionUpdate: (Int) -> Unit = {},
    onLoadMore: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var webViewInstance by remember { mutableStateOf<Any?>(null) }
    var showDebugConsole by remember { mutableStateOf(false) }
    var showSaveToSubjectDialog by remember { mutableStateOf(false) }
    var showAiSummaryModal by remember { mutableStateOf(false) }
    var showDeleteChannelDialog by remember { mutableStateOf(false) }
    var localIsFavorite by remember(video.youtubeId, video.isFavorite) { mutableStateOf(video.isFavorite) }
    var localIsDisliked by remember(video.youtubeId, isDisliked) { mutableStateOf(isDisliked) }
    var liveSubscriberCount by remember(video.channelName) {
        mutableStateOf(com.example.data.remote.YouTubeLiveSearchService.getChannelSubscribers(video.channelName) ?: "")
    }
    var liveViewCountText by remember(video.youtubeId, video.viewCountText) {
        mutableStateOf(video.viewCountText)
    }

    LaunchedEffect(video.youtubeId, video.channelName) {
        // 1. Asynchronously resolve live channel subscriber count if not yet in cache
        if (liveSubscriberCount.isBlank() && video.channelName.isNotBlank()) {
            val cached = com.example.data.remote.YouTubeLiveSearchService.getChannelSubscribers(video.channelName)
            if (!cached.isNullOrBlank()) {
                liveSubscriberCount = cached
            } else {
                val fetched = com.example.data.remote.YouTubeLiveSearchService.fetchChannelSubscriberCount(video.channelName)
                if (fetched.isNotBlank()) {
                    liveSubscriberCount = fetched
                }
            }
        }
        // 2. Asynchronously resolve views if missing from video entity
        if (liveViewCountText.isBlank()) {
            val stats = com.example.data.remote.YouTubeLiveSearchService.fetchVideoStats(video.youtubeId)
            if (stats != null) {
                if (liveSubscriberCount.isBlank() && stats.first.isNotBlank()) {
                    liveSubscriberCount = stats.first
                    com.example.data.remote.YouTubeLiveSearchService.putChannelSubscribers(video.channelName, stats.first)
                }
                if (liveViewCountText.isBlank() && stats.second.isNotBlank()) {
                    liveViewCountText = stats.second
                }
            }
        }
    }

    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val isTablet = remember {
        val dm = context.resources.displayMetrics
        val wDp = dm.widthPixels / dm.density
        val hDp = dm.heightPixels / dm.density
        minOf(wDp, hDp) >= 600f
    }
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var isMaximized by remember { mutableStateOf(false) }
    // On tablets, landscape is the default normal orientation -> only enter fullscreen when explicitly maximized
    val isFullscreen = if (isTablet) (isMaximized || isInPipMode) else (isLandscape || isMaximized || isInPipMode)

    val otherVideos = remember(video.youtubeId, playlistVideos) {
        playlistVideos
            .filter { it.youtubeId != video.youtubeId && it.lastPositionSeconds == 0 && it.lastWatchedTimestamp == 0L }
            .sortedWith(compareBy<VideoEntity> {
                com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText)
            })
    }

    // Automatically manage immersive system bars when phone is physically rotated 90 degrees or maximized
    LaunchedEffect(isLandscape, isMaximized, isInPipMode) {
        val act = context.findActivity()
        if (act != null) {
            val window = act.window
            val insetsController = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            if (isFullscreen) {
                insetsController.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                insetsController.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else if (!isInPipMode) {
                insetsController.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    var manualOrientationLock by remember { mutableStateOf<Int?>(null) }

    PlayerOrientationEffects(
        context = context,
        isTablet = isTablet,
        getManualOrientationLock = { manualOrientationLock },
        onClearManualOrientationLock = { manualOrientationLock = null }
    )

    // When in fullscreen landscape, intercept Back gesture/button to return directly to portrait
    androidx.activity.compose.BackHandler(enabled = isFullscreen && !isInPipMode) {
        val act = context.findActivity()
        isMaximized = false
        manualOrientationLock = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        act?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    val toggleFullscreen: () -> Unit = {
        val act = context.findActivity()
        if (act != null) {
            if (isFullscreen) {
                // Return directly to portrait mode instantly (0ms delay)
                isMaximized = false
                manualOrientationLock = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                act.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                android.widget.Toast.makeText(context, "📱 Portrait Mode", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                // Enter fullscreen landscape instantly
                isMaximized = true
                manualOrientationLock = null
                act.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                android.widget.Toast.makeText(context, "📺 Fullscreen Landscape", android.widget.Toast.LENGTH_SHORT).show()
            }
        } else {
            isMaximized = !isMaximized
        }
    }

    val rotate180: () -> Unit = {
        val act = context.findActivity()
        if (act != null) {
            val currentOrientation = act.requestedOrientation
            val target = if (currentOrientation == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE) {
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            }
            isMaximized = true
            act.requestedOrientation = target
            android.widget.Toast.makeText(context, "🔄 Flipped 180°", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    val nextCandidateVideo = remember(video.youtubeId, playlistVideos, otherVideos) {
        val distinctPlaylist = playlistVideos.distinctBy { it.youtubeId }
        val currentIndex = distinctPlaylist.indexOfFirst { it.youtubeId == video.youtubeId }
        when {
            currentIndex != -1 && currentIndex < distinctPlaylist.size - 1 -> {
                distinctPlaylist.drop(currentIndex + 1).firstOrNull { it.youtubeId != video.youtubeId }
            }
            otherVideos.isNotEmpty() -> {
                otherVideos.firstOrNull { it.youtubeId != video.youtubeId }
            }
            else -> {
                distinctPlaylist.firstOrNull { it.youtubeId != video.youtubeId }
            }
        }?.takeIf { it.youtubeId != video.youtubeId }
    }

    val handleNextVideo: () -> Unit = {
        val distinctPlaylist = playlistVideos.distinctBy { it.youtubeId }
        val currentIndex = distinctPlaylist.indexOfFirst { it.youtubeId == video.youtubeId }
        val next = nextCandidateVideo?.takeIf { it.youtubeId != video.youtubeId }
        if (next != null) {
            if (currentIndex >= distinctPlaylist.size - 3 || distinctPlaylist.size <= 2) {
                onLoadMore()
            }
            onSelectOtherVideo(next)
        } else {
            onLoadMore()
            android.widget.Toast.makeText(context, "Fetching next videos...", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    val handleDislikeAndNext: () -> Unit = {
        localIsDisliked = true
        localIsFavorite = false
        onDislikeToggle(video)
        android.widget.Toast.makeText(context, "👎 I don't like • Next video", android.widget.Toast.LENGTH_SHORT).show()
        handleNextVideo()
    }

    Scaffold(
        topBar = {
            if (!isFullscreen && !isInPipMode) {
                TopAppBar(
                    title = {
                        Text(
                            text = "Now Playing",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBackClick) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = onEnterPip) {
                            Icon(
                                imageVector = Icons.Filled.PictureInPictureAlt,
                                contentDescription = "Pop-Out Floating Player (PiP)",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(onClick = { showDebugConsole = !showDebugConsole }) {
                            Icon(
                                imageVector = Icons.Filled.BugReport,
                                contentDescription = "Debug Logs",
                                tint = if (showDebugConsole) YouTubeRed else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        },
        modifier = modifier
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (isFullscreen || isInPipMode) PaddingValues(0.dp) else innerPadding)
                .background(Color.Black)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Video Player Area - Single persistent ExoPlayer instance across rotation & fullscreen
                Box(
                    modifier = (if (isFullscreen || isInPipMode) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                    })
                    .clipToBounds()
                    .background(Color.Black)
                ) {
                    YouTubePlayerView(
                        videoId = video.youtubeId,
                        startSeconds = video.lastPositionSeconds,
                        areAdvertsEnabled = areAdvertsEnabled,
                        showDebugConsole = showDebugConsole && !isInPipMode,
                        onToggleDebugConsole = { showDebugConsole = !showDebugConsole },
                        onEnterPip = onEnterPip,
                        isInPipMode = isInPipMode,
                        onRotate180 = rotate180,
                        onPositionUpdate = onPositionUpdate,
                        playerCommandFlow = playerCommandFlow,
                        onPlayingStateChanged = onPlayingStateChanged,
                        onNextVideo = handleNextVideo,
                        hasNextVideo = nextCandidateVideo != null,
                        onPreviousVideo = {
                            val currentIndex = playlistVideos.indexOfFirst { it.youtubeId == video.youtubeId }
                            val prev = if (currentIndex > 0) {
                                playlistVideos[currentIndex - 1]
                            } else {
                                playlistVideos.takeWhile { it.youtubeId != video.youtubeId }.lastOrNull()
                            }
                            if (prev != null) {
                                onSelectOtherVideo(prev)
                            } else {
                                android.widget.Toast.makeText(context, "No previous video", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        isFavorite = localIsFavorite,
                        isWatchLater = video.isWatchLater,
                        isDisliked = localIsDisliked,
                        onDislikeToggle = {
                            handleDislikeAndNext()
                        },
                        onFavoriteToggle = {
                            localIsFavorite = !localIsFavorite
                            if (localIsFavorite) localIsDisliked = false
                            onFavoriteToggle(video)
                            val msg = if (localIsFavorite) "Liked 👍" else "Unliked"
                            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                        },
                        onWatchLaterToggle = { onWatchLaterToggle(video) },
                        onSaveToSubject = { showSaveToSubjectDialog = true },
                        isDownloaded = isDownloaded,
                        downloadProgress = downloadProgress,
                        localFilePath = video.localFilePath,
                        onDownloadClick = onDownloadClick,
                        onDeleteDownloadClick = onDeleteDownloadClick,
                        onAiSummaryClick = { showAiSummaryModal = true },
                        videoTitle = video.title,
                        videoDurationText = video.durationText,
                        viewCountText = com.example.util.YouTubeUtils.formatViewCountText(liveViewCountText.ifBlank { video.viewCountText }),
                        publishedTimeText = video.publishedTimeText,
                        isFullscreen = isFullscreen,
                        onToggleFullscreen = toggleFullscreen,
                        onPlayerReady = { wv -> webViewInstance = wv },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Below-video content (portrait non-PiP only)
                if (!isFullscreen && !isInPipMode) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .background(MaterialTheme.colorScheme.surface),
                        contentPadding = PaddingValues(bottom = 32.dp)
                    ) {
                        item {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                PlayerChannelHeader(
                                    video = video,
                                    currentLang = com.example.util.LocalAppLanguage.current,
                                    liveViewCountText = liveViewCountText,
                                    liveSubscriberCount = liveSubscriberCount,
                                    subscribedCreators = subscribedCreators,
                                    showDeleteChannelDialog = showDeleteChannelDialog,
                                    onShowDeleteChannelDialogChange = { showDeleteChannelDialog = it },
                                    onSelectChannel = onSelectChannel,
                                    onToggleSubscribe = onToggleSubscribe,
                                    onPermanentlyDeleteChannel = onPermanentlyDeleteChannel,
                                    onBackClick = onBackClick,
                                    context = context
                                )
                                PlayerActionRow(
                                    video = video,
                                    localIsFavorite = localIsFavorite,
                                    localIsDisliked = localIsDisliked,
                                    onLocalFavoriteChange = { localIsFavorite = it },
                                    onLocalDislikedChange = { localIsDisliked = it },
                                    onFavoriteToggle = onFavoriteToggle,
                                    handleDislikeAndNext = handleDislikeAndNext,
                                    onOpenAiSummaryModal = { showAiSummaryModal = true },
                                    onWatchLaterToggle = onWatchLaterToggle,
                                    onOpenSaveToSubject = { showSaveToSubjectDialog = true },
                                    isDownloaded = isDownloaded,
                                    downloadProgress = downloadProgress,
                                    onDownloadClick = onDownloadClick,
                                    onDeleteDownloadClick = onDeleteDownloadClick,
                                    context = context
                                )
                            }
                        }
                        // Up Next Queue
                        if (otherVideos.isNotEmpty()) {
                            item {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                                )
                                Text(
                                    text = "Up Next",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                            items(otherVideos, key = { "q_${it.youtubeId}" }) { other ->
                                PlaylistQueueItem(
                                    video = other,
                                    onClick = { onSelectOtherVideo(other) },
                                    onDeleteClick = { onNotInterested(other) },
                                    onNotInterested = { onNotInterested(other) },
                                    onSelectChannel = { onSelectChannel(other.channelName) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAiSummaryModal) {
        com.example.ui.components.AiSummaryModal(
            video = video,
            onDismiss = { showAiSummaryModal = false },
            onSeekTo = { seekSec ->
                // Seek player to timestamp (supports both native ExoPlayer and WebView fallback)
                try {
                    (webViewInstance as? androidx.media3.exoplayer.ExoPlayer)?.seekTo((seekSec * 1000L))
                    (webViewInstance as? android.webkit.WebView)?.evaluateJavascript(
                        "if (window.__vixzSeekTo) window.__vixzSeekTo($seekSec); else if (window.player && player.seekTo) player.seekTo($seekSec, true); else { var v=document.querySelector('video'); if(v) v.currentTime=$seekSec; }",
                        null
                    )
                } catch (e: Exception) {}
            },
            onSaveToNotes = { summaryText ->
                onAddNote(0, "00:00", summaryText)
            }
        )
    }

    if (showSaveToSubjectDialog) {
        com.example.ui.components.SaveToSubjectDialog(
            video = video,
            onDismiss = { showSaveToSubjectDialog = false },
            onSaveToSubject = { selectedSubject ->
                showSaveToSubjectDialog = false
                onSaveToSubject(video, selectedSubject)
            },
            onSaveWithTitle = { selectedSubject, updatedTitle ->
                showSaveToSubjectDialog = false
                val updated = video.copy(title = updatedTitle, category = selectedSubject)
                onSaveToSubject(updated, selectedSubject)
            }
        )
    }
}

