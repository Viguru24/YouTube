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

internal class PlayerViewState(
    val videoId: String,
    videoDurationText: String,
    isFavorite: Boolean,
    isDisliked: Boolean,
    val context: Context,
    val coroutineScope: CoroutineScope,
    val activity: Activity?,
    val audioManager: AudioManager,
    val maxAudioVolume: Int,
    val playerPrefs: SharedPreferences,
    val onPositionUpdate: (Int) -> Unit = {}
) {
    var streamUrl by mutableStateOf<String?>(null)
    var isPlayingLocalOffline by mutableStateOf(false)
    var isLoading by mutableStateOf(true)
    var isBuffering by mutableStateOf(false)
    var isSwitchingQuality by mutableStateOf<String?>(null)
    var isFirstFrameRendered by mutableStateOf(false)
    var useWebPlayerFallback by mutableStateOf(false)
    var webViewRef by mutableStateOf<android.webkit.WebView?>(null)
    var statusLog by mutableStateOf("Initializing Native ExoPlayer Engine...")
    val debugLogs = mutableStateListOf<String>()
    var showDebugConsole by mutableStateOf(false)
    var zoomScale by mutableFloatStateOf(1f)
    var panOffsetX by mutableFloatStateOf(0f)
    var panOffsetY by mutableFloatStateOf(0f)
    var savedPositionMs by mutableLongStateOf(-1L)
    var hasPreparedMedia by mutableStateOf(false)
    var streamResult by mutableStateOf<StreamExtractionResult?>(null)
    var availableQualities by mutableStateOf<List<String>>(emptyList())
    var selectedQuality by mutableStateOf("Auto")
    var isPlayingState by mutableStateOf(true)
    var isMutedState by mutableStateOf(false)
    var currentPosMs by mutableLongStateOf(0L)
    var totalDurationMs by mutableLongStateOf(YouTubeUtils.parseFormattedTimeToSeconds(videoDurationText).let { if (it > 0) it * 1000L else 0L })
    var sponsorSegments by mutableStateOf<List<SponsorSegment>>(emptyList())
    val skippedSegmentIds = mutableSetOf<String>()
    var captionsEnabled by mutableStateOf(false)
    var captionSegments by mutableStateOf<List<TranscriptSegment>>(emptyList())
    var activeCaptionText by mutableStateOf<String?>(null)
    var isCaptionsLoading by mutableStateOf(false)
    var gestureBrightness by mutableFloatStateOf(0.5f)
    var isAdjustingBrightness by mutableStateOf(false)
    var gestureVolumeFraction by mutableFloatStateOf(0.5f)
    var isAdjustingVolume by mutableStateOf(false)
    var localIsFavorite by mutableStateOf(isFavorite)
    var localIsDisliked by mutableStateOf(isDisliked)
    var isAutoplayEnabled by mutableStateOf(playerPrefs.getBoolean("autoplay_enabled", false))
    var showSleepTimerDialog by mutableStateOf(false)
    var isSleepTimerActive by mutableStateOf(false)
    var sleepTimerMinutes by mutableIntStateOf(30)
    var lastSleepDurationMinutes by mutableIntStateOf(30)
    var sleepTimerRemainingSec by mutableIntStateOf(0)
    var sleepTimerEndOfVideo by mutableStateOf(false)
    var wasPausedBySleepTimer by mutableStateOf(false)
    var playerViewRef by mutableStateOf<PlayerView?>(null)
    var activeScreenshotFolder by mutableStateOf(ScreenshotManager.getActiveFolder(context))
    var showScreenshotFolderDialog by mutableStateOf(false)
    var showSettingsMenu by mutableStateOf(false)
    var forwardRewindFeedback by mutableStateOf<String?>(null)
    var playPauseFeedbackState by mutableStateOf<Boolean?>(null)
    var speedFeedbackState by mutableStateOf<String?>(null)
    var areControlsVisible by mutableStateOf(true)
    var controlsKeepAliveTrigger by mutableLongStateOf(0L)
    var isDraggingScrubber by mutableStateOf(false)
    var dragFraction by mutableFloatStateOf(0f)
    var selectedSpeed by mutableFloatStateOf(1.0f)

    fun addLog(msg: String) {
        val entry = "[${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())}] $msg"
        debugLogs.add(entry)
    }

    fun playVideoUnified(exoPlayer: ExoPlayer, onPlayingStateChanged: (Boolean) -> Unit) {
        if (this.streamUrl != null && !this.useWebPlayerFallback) {
            if (exoPlayer.playbackState == Player.STATE_ENDED) {
                exoPlayer.seekTo(0L)
                this.currentPosMs = 0L
                savedPositionMs = 0L
            }
            exoPlayer.playWhenReady = true
            exoPlayer.play()
        } else {
            this.webViewRef?.evaluateJavascript(
                "if (window.__vixzPlay) window.__vixzPlay(); else { window.__vixzEnded = false; window.__vixzUserPaused = false; var v = document.querySelector('video'); if (v) { if (v.ended) v.currentTime = 0; v.play(); } }",
                null
            )
        }
        this.isPlayingState = true
        onPlayingStateChanged(true)
    }

    fun pauseVideoUnified(exoPlayer: ExoPlayer, onPlayingStateChanged: (Boolean) -> Unit) {
        if (this.streamUrl != null && !this.useWebPlayerFallback) {
            exoPlayer.playWhenReady = false
            exoPlayer.pause()
        } else {
            this.webViewRef?.evaluateJavascript(
                "if (window.__vixzPause) window.__vixzPause(); else { window.__vixzUserPaused = true; var v = document.querySelector('video'); if (v) v.pause(); }",
                null
            )
        }
        this.isPlayingState = false
        onPlayingStateChanged(false)
        areControlsVisible = true
        this.controlsKeepAliveTrigger = System.currentTimeMillis()
    }

    fun seekToMsUnified(exoPlayer: ExoPlayer, targetMs: Long) {
        val clampedMs = if (this.totalDurationMs > 0) targetMs.coerceIn(0L, this.totalDurationMs) else targetMs.coerceAtLeast(0L)
        this.currentPosMs = clampedMs
        savedPositionMs = clampedMs
        if (this.streamUrl != null && !this.useWebPlayerFallback) {
            exoPlayer.seekTo(clampedMs)
        } else {
            val targetSec = clampedMs / 1000.0
            this.webViewRef?.evaluateJavascript(
                "if (window.__vixzSeekTo) window.__vixzSeekTo($targetSec); else if (window.seekToSeconds) window.seekToSeconds($targetSec); else { var v = document.querySelector('video'); if (v) v.currentTime = $targetSec; }",
                null
            )
        }
        val sec = (clampedMs / 1000).toInt()
        if (sec >= 0) {
            playerPrefs.edit().putInt("resume_pos_sec_${videoId}", sec).apply()
            onPositionUpdate(sec)
        }
    }


    fun setSpeedUnified(exoPlayer: ExoPlayer, speed: Float) {
        this.selectedSpeed = speed
        exoPlayer.playbackParameters = PlaybackParameters(speed)
        if (this.useWebPlayerFallback) {
            this.webViewRef?.evaluateJavascript(
                "if (window.__vixzSetSpeed) window.__vixzSetSpeed($speed); else { window.__vixzDesiredSpeed = $speed; var v = document.querySelector('video'); if (v) v.playbackRate = $speed; }",
                null
            )
        }
    }

    fun retryNativeStream(videoId: String) {
        this.useWebPlayerFallback = false
        this.isLoading = true
        this.isFirstFrameRendered = false
        this.hasPreparedMedia = false
        coroutineScope.launch {
            val result = kotlinx.coroutines.withTimeoutOrNull(10000L) {
                YouTubeStreamExtractor.extractVideoStreams(videoId)
            }
            if (result != null && !result.primaryStreamUrl.isNullOrEmpty()) {
                streamResult = result
                availableQualities = result.availableQualities
                selectedQuality = "Auto"
                streamUrl = result.primaryStreamUrl
            } else {
                useWebPlayerFallback = true
                Toast.makeText(context, "Native stream unavailable, staying on seamless player", Toast.LENGTH_SHORT).show()
            }
            isLoading = false
        }
    }
}