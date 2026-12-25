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
import kotlinx.coroutines.CoroutineScope

@Composable
internal fun BoxScope.PlayerOverlaysContainer(
    state: PlayerViewState,
    exoPlayer: ExoPlayer,
    videoId: String,
    videoTitle: String,
    viewCountText: String,
    publishedTimeText: String,
    isFullscreen: Boolean,
    isInPipMode: Boolean,
    hasNextVideo: Boolean,
    isDownloaded: Boolean,
    downloadProgress: Int,
    isFavorite: Boolean,
    isWatchLater: Boolean,
    isDisliked: Boolean,
    shouldShowControls: Boolean,
    onBackClick: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onEnterPip: () -> Unit,
    onNextVideo: () -> Unit,
    onPreviousVideo: () -> Unit,
    onDownloadClick: () -> Unit,
    onDeleteDownloadClick: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onWatchLaterToggle: () -> Unit,
    onSaveToSubject: () -> Unit,
    onDislikeToggle: () -> Unit,
    onAiSummaryClick: () -> Unit,
    onToggleDebugConsole: () -> Unit,
    onRotate180: () -> Unit,
    onTakeScreenshot: () -> Unit
) {
    val context = state.context
    val coroutineScope = state.coroutineScope
    val playerPrefs = state.playerPrefs
        // 2. Initial Preview Thumbnail Poster (prevents initial black flash)
        if ((state.isLoading || (!state.isFirstFrameRendered && !state.useWebPlayerFallback && state.streamUrl != null)) && state.streamResult?.isMembersOnly != true) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = YouTubeUtils.getThumbnailUrl(videoId),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = YouTubeRed)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (state.isLoading) "Extracting Video Stream..." else "Loading Video...",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 3. Mid-Playback Buffering & Quality Switching Glassmorphic HUD
        PlayerBufferingOverlay(
            isBuffering = state.isBuffering,
            isFirstFrameRendered = state.isFirstFrameRendered,
            isLoading = state.isLoading,
            useWebPlayerFallback = state.useWebPlayerFallback,
            isSwitchingQuality = state.isSwitchingQuality
        )

        // 4. Top-Right Sleep Timer Countdown Badge
        PlayerSleepTimerBadge(
            isActive = state.isSleepTimerActive,
            isInPipMode = isInPipMode,
            endOfVideo = state.sleepTimerEndOfVideo,
            remainingSec = state.sleepTimerRemainingSec,
            onClick = { state.showSleepTimerDialog = true },
            modifier = Modifier.align(Alignment.TopEnd)
        )

        // 5. Fullscreen Top Header Bar (Back button + Video title + Views + Publish date)
        PlayerTopHeader(
            isFullscreen = isFullscreen,
            shouldShowControls = shouldShowControls,
            videoTitle = videoTitle,
            onToggleFullscreen = onToggleFullscreen,
            viewCountText = viewCountText,
            publishedTimeText = publishedTimeText,
            modifier = Modifier.align(Alignment.TopStart)
        )

        // 6. Real-Time Closed Captions (CC) Subtitle Overlay
        PlayerCaptionsOverlay(
            captionsEnabled = state.captionsEnabled,
            activeCaptionText = state.activeCaptionText,
            isInPipMode = isInPipMode,
            shouldShowControls = shouldShowControls,
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        // 7. Center Play / Pause Animated Bubble
        PlayerPlayPauseBubble(
            state = state.playPauseFeedbackState,
            modifier = Modifier.align(Alignment.Center)
        )

        // 8. Persistent Thin Bottom Scrubber Line when controls auto-hide (like YouTube)
        if (!shouldShowControls && !isInPipMode && state.totalDurationMs > 0) {
            val progress = (state.currentPosMs.toFloat() / state.totalDurationMs.toFloat()).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .align(Alignment.BottomCenter)
                    .background(Color.White.copy(alpha = 0.25f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .background(YouTubeRed)
                )
            }
        }

        // 9. Bottom Utility Bar: Scrubber + Time + Action Buttons + Settings Anchor
        PlayerBottomBar(
            shouldShowControls = shouldShowControls,
            exoPlayer = exoPlayer,
            context = context,
            videoId = videoId,
            videoTitle = videoTitle,
            totalDurationMs = state.totalDurationMs,
            currentPosMs = state.currentPosMs,
            isDraggingScrubber = state.isDraggingScrubber,
            dragFraction = state.dragFraction,
            onScrubberDragChange = { fraction ->
                state.isDraggingScrubber = true
                state.dragFraction = fraction
                state.currentPosMs = (fraction * state.totalDurationMs).toLong()
                state.controlsKeepAliveTrigger = System.currentTimeMillis()
            },
            onScrubberDragFinished = { targetMs ->
                state.seekToMsUnified(exoPlayer, targetMs)
                state.isDraggingScrubber = false
                state.controlsKeepAliveTrigger = System.currentTimeMillis()
            },
            isPlayingState = state.isPlayingState,
            onPlayPauseClick = {
                if (state.isPlayingState) {
                    state.pauseVideoUnified(exoPlayer) {}
                    state.playPauseFeedbackState = false
                } else {
                    state.playVideoUnified(exoPlayer) {}
                    state.playPauseFeedbackState = true
                    state.controlsKeepAliveTrigger = System.currentTimeMillis()
                }
                coroutineScope.launch {
                    delay(650)
                    state.playPauseFeedbackState = null
                }
            },
            isFavorite = isFavorite,
            onFavoriteToggle = onFavoriteToggle,
            onSaveToSubject = onSaveToSubject,
            isWatchLater = isWatchLater,
            onWatchLaterToggle = onWatchLaterToggle,
            selectedSpeed = state.selectedSpeed,
            onSpeedChange = { s ->
                state.setSpeedUnified(exoPlayer, s)
            },
            onSpeedFeedback = { state.speedFeedbackState = it },
            onTakeScreenshot = { onTakeScreenshot() },
            onOpenScreenshotFolder = { state.showScreenshotFolderDialog = true },
            isAutoplayEnabled = state.isAutoplayEnabled,
            onToggleAutoplay = {
                val next = !state.isAutoplayEnabled
                state.isAutoplayEnabled = next
                playerPrefs.edit().putBoolean("autoplay_enabled", next).apply()
                val msg = if (next) "▶️ Autoplay is ON" else "⏸️ Autoplay is OFF"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            },
            isRepeatEnabled = state.isRepeatEnabled,
            onToggleRepeat = {
                val next = !state.isRepeatEnabled
                state.isRepeatEnabled = next
                playerPrefs.edit().putBoolean("repeat_enabled", next).apply()
                exoPlayer.repeatMode = if (next) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                val msg = if (next) {
                    if (!state.isPlayingLocalOffline && com.example.data.remote.RepeatCacheManager.isAutoCacheEnabled(context)) {
                        "🔂 Repeat ON — caching locally to save data"
                    } else {
                        "🔂 Repeat Video ON"
                    }
                } else {
                    "Repeat Video OFF"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            },
            isSleepTimerActive = state.isSleepTimerActive,
            wasPausedBySleepTimer = state.wasPausedBySleepTimer,
            onSleepTimerClick = {
                if (state.wasPausedBySleepTimer) {
                    state.wasPausedBySleepTimer = false
                    state.sleepTimerRemainingSec = state.lastSleepDurationMinutes * 60
                    state.isSleepTimerActive = true
                    state.playVideoUnified(exoPlayer) {}
                    Toast.makeText(context, "🌙 Resumed for ${state.lastSleepDurationMinutes}m", Toast.LENGTH_SHORT).show()
                } else {
                    state.showSleepTimerDialog = !state.showSleepTimerDialog
                }
            },
            captionsEnabled = state.captionsEnabled,
            onToggleCaptions = {
                val next = !state.captionsEnabled
                state.captionsEnabled = next
                val msg = if (next) "Subtitles (CC) Enabled 💬" else "Subtitles (CC) Turned Off"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            },
            streamResult = state.streamResult,
            availableQualities = state.availableQualities,
            selectedQuality = state.selectedQuality,
            onQualitySelected = { state.selectedQuality = it },
            onEnterPip = onEnterPip,
            onRotate180 = onRotate180,
            onToggleDebugConsole = onToggleDebugConsole,
            onSwitchStreamUrl = { targetUrl, quality ->
                val currentPos = if (state.useWebPlayerFallback) state.currentPosMs else exoPlayer.currentPosition
                state.savedPositionMs = currentPos
                state.useWebPlayerFallback = false
                state.controlsKeepAliveTrigger = System.currentTimeMillis()
                if (state.streamUrl != targetUrl) {
                    state.isSwitchingQuality = quality
                    state.streamUrl = targetUrl
                }
            },
            showSettingsMenu = state.showSettingsMenu,
            onSettingsMenuChange = { state.showSettingsMenu = it },
            onInteraction = { state.controlsKeepAliveTrigger = System.currentTimeMillis() },
            useWebPlayerFallback = state.useWebPlayerFallback,
            onRetryNativeStream = { state.retryNativeStream(videoId) },
            isFullscreen = isFullscreen,
            onToggleFullscreen = onToggleFullscreen,
            coroutineScope = coroutineScope,
            modifier = Modifier.align(Alignment.BottomCenter)
        )


        // 12. Left Side Brightness HUD
        PlayerBrightnessHUD(
            isAdjustingBrightness = state.isAdjustingBrightness,
            brightnessFraction = state.gestureBrightness,
            modifier = Modifier.align(Alignment.CenterStart)
        )

        // 13. Right Side Volume HUD
        PlayerVolumeHUD(
            isAdjustingVolume = state.isAdjustingVolume,
            volumeFraction = state.gestureVolumeFraction,
            modifier = Modifier.align(Alignment.CenterEnd)
        )

        // 13. Center Seek / Scrub Feedback Pill (or Speed feedback)
        PlayerSeekFeedbackHUD(
            feedback = state.forwardRewindFeedback ?: state.speedFeedbackState,
            modifier = Modifier.align(Alignment.Center)
        )

        // 14. Native Extractor Debug Console Overlay
        PlayerDebugConsole(
            visible = state.showDebugConsole,
            debugLogs = state.debugLogs,
            onClose = onToggleDebugConsole,
            context = context
        )

        // 15. Screenshot Folder Chooser Dialog
        PlayerScreenshotFolderDialog(
            visible = state.showScreenshotFolderDialog,
            onDismissRequest = { state.showScreenshotFolderDialog = false },
            context = context,
            activeFolder = state.activeScreenshotFolder,
            onFolderSelected = { state.activeScreenshotFolder = it }
        )

        // 16. Sleep Timer Setup Dialog
        PlayerSleepTimerDialog(
            visible = state.showSleepTimerDialog,
            onDismissRequest = { state.showSleepTimerDialog = false },
            context = context,
            sleepTimerMinutes = state.sleepTimerMinutes,
            sleepTimerEndOfVideo = state.sleepTimerEndOfVideo,
            isSleepTimerActive = state.isSleepTimerActive,
            onStartTimer = { mins, endOfVideo ->
                state.sleepTimerMinutes = mins
                state.lastSleepDurationMinutes = mins
                state.sleepTimerEndOfVideo = endOfVideo
                if (endOfVideo) {
                    state.isSleepTimerActive = true
                } else {
                    state.sleepTimerRemainingSec = mins * 60
                    state.isSleepTimerActive = true
                }
                state.showSleepTimerDialog = false
            },
            onTurnOffTimer = {
                state.isSleepTimerActive = false
                state.sleepTimerRemainingSec = 0
                state.sleepTimerEndOfVideo = false
                state.showSleepTimerDialog = false
            }
        )
}

internal fun formatMs(ms: Long): String {
    if (ms <= 0) return "00:00"
    val totalSec = ms / 1000
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format("%02d:%02d", mins, secs)
}

