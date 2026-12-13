package com.example.ui.components

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import com.example.ui.theme.YouTubeRed
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.data.remote.YouTubeStreamExtractor
import com.example.service.MediaPlaybackService
import com.example.ui.theme.GoldStar
import com.example.ui.theme.YouTubeRed
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun ShortsPlayerView(
    videoId: String,
    videoTitle: String,
    channelName: String,
    viewCountText: String = "",
    publishedTimeText: String = "",
    isFavorite: Boolean = false,
    isWatchLater: Boolean = false,
    isDisliked: Boolean = false,
    isInPipMode: Boolean = false,
    onEnterPip: () -> Unit = {},
    playerCommandFlow: kotlinx.coroutines.flow.SharedFlow<String>? = null,
    onPlayingStateChanged: (Boolean) -> Unit = {},
    onBackClick: () -> Unit,
    onNextShort: () -> Unit,
    onPreviousShort: () -> Unit,
    onThumbsUp: () -> Unit = {},
    onThumbsDown: () -> Unit = {},
    onFavoriteToggle: () -> Unit = onThumbsUp,
    onWatchLaterToggle: () -> Unit,
    onPositionUpdate: (seconds: Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val currentOnPlayingStateChanged by rememberUpdatedState(onPlayingStateChanged)
    val currentOnPositionUpdate by rememberUpdatedState(onPositionUpdate)
    var streamUrl by remember { mutableStateOf<String?>(null) }
    val state = remember(videoId) { ShortsPlayerState() }
    // Use a single persistent ExoPlayer instance across Shorts swipes to avoid hardware codec exhaustion
    val exoPlayer = remember {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 8_000,
                /* maxBufferMs = */ 25_000,
                /* bufferForPlaybackMs = */ 200,
                /* bufferForPlaybackAfterRebufferMs = */ 400
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(8_000, true)
            .build()

        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build().apply {
            playWhenReady = true
            setAudioAttributes(audioAttributes, true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_NETWORK)
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }



    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                state.isFirstFrameRendered = true
                state.isLoading = false
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        state.isFirstFrameRendered = true
                        state.isLoading = false
                    }
                    Player.STATE_ENDED -> {
                        exoPlayer.playWhenReady = false
                        exoPlayer.pause()
                        state.isPlayingState = false
                        currentOnPlayingStateChanged(false)
                    }
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                state.isPlayingState = isPlaying
                currentOnPlayingStateChanged(isPlaying)
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                state.addLog("⚠️ ExoPlayer Playback Error (${error.errorCodeName}): ${error.message} -> activating fallback")
                exoPlayer.stop()
                exoPlayer.clearMediaItems()
                state.useWebPlayerFallback = true
                state.isLoading = false
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            try {
                exoPlayer.removeListener(listener)
                val finalSec = (exoPlayer.currentPosition / 1000).toInt().coerceAtLeast(0)
                currentOnPositionUpdate(finalSec)
            } catch (e: Exception) { }
            exoPlayer.release()
            MediaPlaybackService.stop(context)
        }
    }

    ShortsPlayerEffects(
        state = state, context = context, videoId = videoId, exoPlayer = exoPlayer,
        playerCommandFlow = playerCommandFlow, onNextShort = onNextShort,
        currentOnPlayingStateChanged = rememberUpdatedState(onPlayingStateChanged),
        onPositionUpdate = onPositionUpdate
    )
    var totalDragAmount by remember(videoId) { mutableFloatStateOf(0f) }
    var hasTriggered by remember(videoId) { mutableStateOf(false) }
    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        // 1. Full-Screen Vertical Player Surface
        if (!state.useWebPlayerFallback) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = false
                        keepScreenOn = true
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                },
                update = { view ->
                    if (view.player != exoPlayer) {
                        view.player = exoPlayer
                    }
                    view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    view.onResume()
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            ShortsWebFallbackView(
                state = state, videoId = videoId, coroutineScope = coroutineScope,
                onNextShort = onNextShort, onPreviousShort = onPreviousShort,
                currentOnPlayingStateChanged = rememberUpdatedState(onPlayingStateChanged)
            )
        }
        // Gesture Layer: Intercepts Tap (Play/Pause), Double-Tap (Seek +/-5s), and Vertical Drag Swipes (Next/Previous Short)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(videoId) {
                    detectTapGestures(
                        onTap = {
                            val willPlay = !state.isPlayingState
                            state.isPlayingState = willPlay
                            if (state.useWebPlayerFallback) {
                                val js = if (willPlay) {
                                    "if (window.playVideo) window.playVideo(); else { window.__vixzEnded=false; window.__vixzUserPaused=false; var v=document.querySelector('video'); if(v){ if(v.ended) v.currentTime=0; v.play(); } }"
                                } else {
                                    "if (window.pauseVideo) window.pauseVideo(); else { window.__vixzUserPaused=true; var v=document.querySelector('video'); if(v) v.pause(); }"
                                }
                                state.webViewRef?.evaluateJavascript(js, null)
                            } else {
                                if (willPlay) {
                                    if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                        exoPlayer.seekTo(0L)
                                        state.currentPositionMs = 0L
                                    }
                                    exoPlayer.playWhenReady = true
                                    exoPlayer.play()
                                } else {
                                    exoPlayer.playWhenReady = false
                                    exoPlayer.pause()
                                }
                            }
                            currentOnPlayingStateChanged(willPlay)
                        },
                        onDoubleTap = { offset ->
                            val w = size.width
                            if (state.useWebPlayerFallback) {
                                val deltaSec = if (offset.x < w / 2f) -5 else 5
                                state.webViewRef?.evaluateJavascript(
                                    "(function(){ var v=document.querySelector('video'); if(v){ var t=Math.max(0, v.currentTime + ($deltaSec)); if(!isFinite(v.duration) || v.duration <= 0 || t < v.duration - 0.5) window.__vixzEnded=false; v.currentTime = t; } })();",
                                    null
                                )
                            } else if (offset.x < w / 2f) {
                                val target = (exoPlayer.currentPosition - 5000L).coerceAtLeast(0L)
                                exoPlayer.seekTo(target)
                            } else {
                                val dur = if (exoPlayer.duration > 0) exoPlayer.duration else Long.MAX_VALUE
                                val target = (exoPlayer.currentPosition + 5000L).coerceAtMost(dur)
                                exoPlayer.seekTo(target)
                            }
                        }
                    )
                }
                .pointerInput(videoId) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            totalDragAmount = 0f
                            hasTriggered = false
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            totalDragAmount += dragAmount
                            if (!hasTriggered) {
                                if (totalDragAmount < -35f) {
                                    hasTriggered = true
                                    onNextShort()
                                } else if (totalDragAmount > 35f) {
                                    hasTriggered = true
                                    onPreviousShort()
                                }
                            }
                        }
                    )
                }
        )

        ShortsOverlayControls(
            state = state, context = context, videoId = videoId, videoTitle = videoTitle,
            channelName = channelName, viewCountText = viewCountText, publishedTimeText = publishedTimeText,
            isInPipMode = isInPipMode, isFavorite = isFavorite, isWatchLater = isWatchLater,
            isDisliked = isDisliked, exoPlayer = exoPlayer, onBackClick = onBackClick,
            onEnterPip = onEnterPip, onThumbsUp = onThumbsUp, onThumbsDown = onThumbsDown,
            onFavoriteToggle = onFavoriteToggle, onWatchLaterToggle = onWatchLaterToggle,
            onNextShort = onNextShort
        )
        ShortsQualityDialog(state = state, context = context, exoPlayer = exoPlayer)
    }
}
