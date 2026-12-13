package com.example.ui.components.player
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

import android.app.Activity
import android.media.AudioManager
import android.content.SharedPreferences
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.CoroutineScope

@Composable
internal fun rememberConfiguredExoPlayer(
    state: PlayerViewState,
    videoId: String,
    startSeconds: Int,
    onBack: () -> Unit,
    currentOnNextVideo: State<() -> Unit>,
    currentHasNextVideo: State<Boolean>,
    currentOnPlayingStateChanged: State<(Boolean) -> Unit>,
    currentOnPositionUpdate: State<(Int) -> Unit>,
    isDownloaded: Boolean,
    onPlayerReady: (Any) -> Unit
): ExoPlayer {
    val onNextVideoCb by currentOnNextVideo
    val hasNextVideoFlag by currentHasNextVideo
    val onPlayingStateChangedCb by currentOnPlayingStateChanged
    val onPositionUpdateCb by currentOnPositionUpdate
    val context = state.context
    val activity = state.activity
    val playerPrefs = state.playerPrefs
    val coroutineScope = state.coroutineScope
    // Keep screen on during playback
    DisposableEffect(Unit) {
        val act = (context as? android.app.Activity)
        act?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            act?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Initialize ExoPlayer with optimized buffer parameters
    val exoPlayer = remember(videoId) {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 20_000,
                /* maxBufferMs = */ 60_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 2_500
            )
            .setTargetBufferBytes(C.LENGTH_UNSET)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(30_000, true)
            .build()

        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .setSeekForwardIncrementMs(10_000)
            .setSeekBackIncrementMs(10_000)
            .build().apply {
                playWhenReady = true
                repeatMode = Player.REPEAT_MODE_OFF
                setAudioAttributes(audioAttributes, true)
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_NETWORK)
                volume = if (state.isMutedState) 0f else 1.0f
            }
    }



    fun setSpeedUnified(speed: Float) {
        state.selectedSpeed = speed
        exoPlayer.playbackParameters = PlaybackParameters(speed)
        if (state.useWebPlayerFallback) {
            state.webViewRef?.evaluateJavascript(
                "if (window.__vixzSetSpeed) window.__vixzSetSpeed($speed); else { window.__vixzDesiredSpeed = $speed; var v = document.querySelector('video'); if (v) v.playbackRate = $speed; }",
                null
            )
        }
    }

    fun retryNativeStream() {
        state.useWebPlayerFallback = false
        state.isLoading = true
        state.isFirstFrameRendered = false
        state.hasPreparedMedia = false
        coroutineScope.launch {
            val result = kotlinx.coroutines.withTimeoutOrNull(10000L) {
                YouTubeStreamExtractor.extractVideoStreams(videoId)
            }
            if (result != null && !result.primaryStreamUrl.isNullOrEmpty()) {
                state.streamResult = result
                state.availableQualities = result.availableQualities
                state.selectedQuality = "Auto"
                state.streamUrl = result.primaryStreamUrl
            } else {
                state.useWebPlayerFallback = true
                Toast.makeText(context, "Native stream unavailable, staying on seamless player", Toast.LENGTH_SHORT).show()
            }
            state.isLoading = false
        }
    }

    // ExoPlayer Listener for playback events, buffering, and auto-resume
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                state.isFirstFrameRendered = true
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        state.isFirstFrameRendered = true
                        state.isBuffering = false
                        state.isSwitchingQuality = null
                    }
                    Player.STATE_BUFFERING -> {
                        if (state.isFirstFrameRendered) {
                            state.isBuffering = true
                        }
                    }
                    Player.STATE_ENDED -> {
                        state.isBuffering = false
                        state.isSwitchingQuality = null
                        exoPlayer.playWhenReady = false
                        exoPlayer.pause()
                        state.isPlayingState = false
                        onPlayingStateChangedCb(false)
                        state.areControlsVisible = true
                        state.controlsKeepAliveTrigger = System.currentTimeMillis()
                        playerPrefs.edit().putInt("resume_pos_sec_${videoId}", 0).apply()
                        onPositionUpdateCb(0)
                        if (state.isAutoplayEnabled && hasNextVideoFlag) {
                            onNextVideoCb()
                            Toast.makeText(context, "Autoplay: Playing Next Video ⏭️", Toast.LENGTH_SHORT).show()
                        }
                    }
                    Player.STATE_IDLE -> {
                        state.isBuffering = false
                    }
                }
            }

            override fun onIsLoadingChanged(isLoadingNow: Boolean) {
                if (state.isFirstFrameRendered && !state.isLoading) {
                    state.isBuffering = isLoadingNow && (exoPlayer.playbackState == Player.STATE_BUFFERING)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                state.isPlayingState = isPlaying
                onPlayingStateChangedCb(isPlaying)
                if (!isPlaying) {
                    state.areControlsVisible = true
                    state.controlsKeepAliveTrigger = System.currentTimeMillis()
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                state.addLog("⚠️ ExoPlayer Playback Error (${error.errorCodeName}): ${error.message}")
                val isOfflineSource = state.isPlayingLocalOffline || isDownloaded || (state.streamUrl?.startsWith("file://") == true)
                if (isOfflineSource) {
                    state.addLog("⚠️ Offline local playback error. Staying offline.")
                } else {
                    state.addLog("-> Activating Web Player Fallback")
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                    state.useWebPlayerFallback = true
                }
                state.isLoading = false
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            try {
                exoPlayer.removeListener(listener)
                val pos = if (state.useWebPlayerFallback) state.currentPosMs else exoPlayer.currentPosition
                state.savedPositionMs = pos
                val sec = (pos / 1000).toInt().coerceAtLeast(0)
                playerPrefs.edit().putInt("resume_pos_sec_${videoId}", sec).apply()
                onPositionUpdateCb(sec)
            } catch (e: Exception) { }
            exoPlayer.release()
        }
    }

    return exoPlayer
}
