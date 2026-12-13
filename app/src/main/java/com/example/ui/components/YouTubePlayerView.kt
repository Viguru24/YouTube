package com.example.ui.components

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.example.data.remote.SponsorBlockService
import com.example.data.remote.SponsorSegment
import com.example.data.remote.StreamExtractionResult
import com.example.data.remote.VideoDownloadManager
import com.example.data.remote.YouTubeCaptionService
import com.example.data.remote.YouTubeStreamExtractor
import com.example.ui.components.player.*
import com.example.ui.theme.YouTubeRed
import com.example.util.ScreenshotManager
import com.example.util.TranscriptSegment
import com.example.util.YouTubeUtils
import com.example.util.findActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun YouTubePlayerView(
    videoId: String,
    startSeconds: Int = 0,
    areAdvertsEnabled: Boolean = false,
    showDebugConsole: Boolean = false,
    onToggleDebugConsole: () -> Unit = {},
    playerCommandFlow: SharedFlow<String>? = null,
    onPlayingStateChanged: (Boolean) -> Unit = {},
    onNextVideo: () -> Unit = {},
    hasNextVideo: Boolean = false,
    onPreviousVideo: () -> Unit = {},
    isFavorite: Boolean = false,
    isWatchLater: Boolean = false,
    onFavoriteToggle: () -> Unit = {},
    onWatchLaterToggle: () -> Unit = {},
    onSaveToSubject: () -> Unit = {},
    isDisliked: Boolean = false,
    onDislikeToggle: () -> Unit = {},
    onAiSummaryClick: () -> Unit = {},
    isDownloaded: Boolean = false,
    downloadProgress: Int = 0,
    localFilePath: String = "",
    onDownloadClick: () -> Unit = {},
    onDeleteDownloadClick: () -> Unit = {},
    videoTitle: String = "Video",
    videoDurationText: String = "",
    viewCountText: String = "",
    publishedTimeText: String = "",
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onEnterPip: () -> Unit = {},
    isInPipMode: Boolean = false,
    onRotate180: () -> Unit = {},
    onPositionUpdate: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
    onPlayerReady: (Any) -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val currentOnNextVideo by rememberUpdatedState(onNextVideo)
    val currentHasNextVideo by rememberUpdatedState(hasNextVideo)
    val currentOnPlayingStateChanged by rememberUpdatedState(onPlayingStateChanged)
    val currentOnPositionUpdate by rememberUpdatedState(onPositionUpdate)

    var streamUrl by remember(videoId) { mutableStateOf<String?>(null) }
    var isPlayingLocalOffline by remember(videoId) { mutableStateOf(false) }
    var isLoading by remember(videoId) { mutableStateOf(true) }
    var isBuffering by remember(videoId) { mutableStateOf(false) }
    var isSwitchingQuality by remember(videoId) { mutableStateOf<String?>(null) }
    var isFirstFrameRendered by remember(videoId) { mutableStateOf(false) }
    var useWebPlayerFallback by remember(videoId) { mutableStateOf(false) }
    var webViewRef by remember(videoId) { mutableStateOf<android.webkit.WebView?>(null) }
    var statusLog by remember(videoId) { mutableStateOf("Initializing Native ExoPlayer Engine...") }
    val debugLogs = remember(videoId) { mutableStateListOf<String>() }
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager }
    val maxAudioVolume = remember(audioManager) { audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    val playerPrefs = remember(context) { context.getSharedPreferences("vixz_player_prefs", Context.MODE_PRIVATE) }
    val state = remember(videoId) {
        PlayerViewState(videoId, videoDurationText, isFavorite, isDisliked, context, coroutineScope, activity, audioManager, maxAudioVolume, playerPrefs, onPositionUpdate)
    }
    LaunchedEffect(isFavorite) { state.localIsFavorite = isFavorite }
    LaunchedEffect(isDisliked) { state.localIsDisliked = isDisliked }

    fun takeScreenshot() {
        coroutineScope.launch {
            val bmp = ScreenshotManager.capturePlayerFrame(
                playerView = if (state.useWebPlayerFallback) null else state.playerViewRef,
                activity = activity,
                fallbackView = if (state.useWebPlayerFallback) state.webViewRef else null
            )
            delay(100)
            if (bmp != null) {
                val (uri, _) = ScreenshotManager.saveScreenshot(context, bmp, videoTitle, state.currentPosMs, state.activeScreenshotFolder)
                val msg = if (uri != null) "📸 Screenshot saved" else "⚠️ Failed to save screenshot"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "⚠️ Could not capture video frame", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val exoPlayer = rememberConfiguredExoPlayer(
        state = state, videoId = videoId, startSeconds = startSeconds, onBack = {},
        currentOnNextVideo = rememberUpdatedState(onNextVideo),
        currentHasNextVideo = rememberUpdatedState(hasNextVideo),
        currentOnPlayingStateChanged = rememberUpdatedState(onPlayingStateChanged),
        currentOnPositionUpdate = rememberUpdatedState(onPositionUpdate),
        isDownloaded = isDownloaded,
        onPlayerReady = onPlayerReady
    )

    PlayerStreamEffects(
        state = state, exoPlayer = exoPlayer, videoId = videoId, startSeconds = startSeconds,
        localFilePath = localFilePath, playerCommandFlow = playerCommandFlow,
        currentHasNextVideo = rememberUpdatedState(hasNextVideo),
        currentOnNextVideo = rememberUpdatedState(onNextVideo),
        currentOnPositionUpdate = rememberUpdatedState(onPositionUpdate),
        isInPipMode = isInPipMode,
        onPlayingStateChanged = onPlayingStateChanged,
        onPositionUpdate = onPositionUpdate,
        onPlayerReady = onPlayerReady,
        onBack = {}
    )

    val shouldShowControls = !isInPipMode && (state.streamUrl != null || state.useWebPlayerFallback) && !state.isLoading && state.areControlsVisible

    // Main Player Composables Tree
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clipToBounds()
            .playerGestureEngine(
                context = context,
                videoId = videoId,
                exoPlayer = exoPlayer,
                streamUrl = state.streamUrl,
                useWebPlayerFallback = state.useWebPlayerFallback,
                webViewRef = state.webViewRef,
                totalDurationMs = state.totalDurationMs,
                currentPosMs = state.currentPosMs,
                zoomScale = state.zoomScale,
                panOffsetX = state.panOffsetX,
                panOffsetY = state.panOffsetY,
                onZoomChange = { scale, x, y ->
                    state.zoomScale = scale
                    state.panOffsetX = x
                    state.panOffsetY = y
                },
                onToggleFullscreen = onToggleFullscreen,
                isPlayingState = state.isPlayingState,
                onPlayingStateChange = { state.isPlayingState = it },
                areControlsVisible = state.areControlsVisible,
                onControlsVisibilityChange = { visible ->
                    state.areControlsVisible = visible
                    if (visible) state.controlsKeepAliveTrigger = System.currentTimeMillis()
                },
                onPlayPauseFeedback = { state.playPauseFeedbackState = it },
                onSeekFeedback = { state.forwardRewindFeedback = it },
                onAdjustingBrightness = { state.isAdjustingBrightness = it },
                onBrightnessChange = { state.gestureBrightness = it },
                onAdjustingVolume = { state.isAdjustingVolume = it },
                onVolumeFractionChange = { state.gestureVolumeFraction = it },
                activity = activity,
                audioManager = audioManager,
                maxAudioVolume = maxAudioVolume,
                coroutineScope = coroutineScope,
                onSeekToMs = { targetMs -> state.seekToMsUnified(exoPlayer, targetMs) },
                onPlayPauseToggle = { willPlay ->
                    if (willPlay) state.playVideoUnified(exoPlayer, onPlayingStateChanged) else state.pauseVideoUnified(exoPlayer, onPlayingStateChanged)
                },
                onInteraction = { state.controlsKeepAliveTrigger = System.currentTimeMillis() }
            )
    ) {
        // 1. Video Surface Layer (ExoPlayer texture or fallback WebView)
        if (state.streamUrl != null && !state.useWebPlayerFallback) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = exoPlayer
                        useController = false
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        state.playerViewRef = this
                    }
                },
                update = { pv ->
                    pv.player = exoPlayer
                    state.playerViewRef = pv
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = state.zoomScale
                        scaleY = state.zoomScale
                        translationX = state.panOffsetX
                        translationY = state.panOffsetY
                    }
            )
        } else if (state.useWebPlayerFallback || (state.streamUrl == null && !state.isLoading)) {
            val cachedResumeSec = playerPrefs.getInt("resume_pos_sec_${videoId}", -1)
            val initialStartSec = when {
                state.savedPositionMs > 0L -> (state.savedPositionMs / 1000L).toInt()
                startSeconds > 0 -> startSeconds
                cachedResumeSec > 0 -> cachedResumeSec
                else -> 0
            }
        } else {
            PlayerWebFallbackView(
                state = state, videoId = videoId, startSeconds = startSeconds,
                areAdvertsEnabled = areAdvertsEnabled,
                currentOnPlayingStateChanged = rememberUpdatedState(onPlayingStateChanged),
                currentHasNextVideo = rememberUpdatedState(hasNextVideo),
                currentOnNextVideo = rememberUpdatedState(onNextVideo),
                currentOnPositionUpdate = rememberUpdatedState(onPositionUpdate),
                onPlayerReady = onPlayerReady
            )
        }

        PlayerOverlaysContainer(
            state = state, exoPlayer = exoPlayer, videoId = videoId, videoTitle = videoTitle,
            viewCountText = viewCountText, publishedTimeText = publishedTimeText,
            isFullscreen = isFullscreen, isInPipMode = isInPipMode, hasNextVideo = hasNextVideo,
            isDownloaded = isDownloaded, downloadProgress = downloadProgress,
            onBackClick = {}, onToggleFullscreen = onToggleFullscreen, onEnterPip = onEnterPip,
            onNextVideo = onNextVideo, onPreviousVideo = onPreviousVideo, onDownloadClick = onDownloadClick,
            onDeleteDownloadClick = onDeleteDownloadClick, isFavorite = isFavorite, isWatchLater = isWatchLater, isDisliked = isDisliked,
            onFavoriteToggle = onFavoriteToggle, onWatchLaterToggle = onWatchLaterToggle, onSaveToSubject = onSaveToSubject,
            onDislikeToggle = onDislikeToggle, onAiSummaryClick = onAiSummaryClick, onToggleDebugConsole = onToggleDebugConsole, onRotate180 = onRotate180,
            shouldShowControls = shouldShowControls,
            onTakeScreenshot = ::takeScreenshot
        )
    }
}

