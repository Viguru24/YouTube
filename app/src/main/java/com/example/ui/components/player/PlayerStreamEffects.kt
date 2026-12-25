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
internal fun PlayerStreamEffects(
    state: PlayerViewState,
    exoPlayer: ExoPlayer,
    videoId: String,
    startSeconds: Int,
    localFilePath: String,
    playerCommandFlow: SharedFlow<String>?,
    currentHasNextVideo: State<Boolean>,
    currentOnNextVideo: State<() -> Unit>,
    currentOnPositionUpdate: State<(Int) -> Unit>,
    isInPipMode: Boolean,
    onPlayingStateChanged: (Boolean) -> Unit,
    onPositionUpdate: (Int) -> Unit,
    onPlayerReady: (Any) -> Unit,
    onBack: () -> Unit
) {
    val hasNextVideoFlag by currentHasNextVideo
    val onNextVideoCb by currentOnNextVideo
    val onPositionUpdateCb by currentOnPositionUpdate
    val context = state.context
    val coroutineScope = state.coroutineScope
    val playerPrefs = state.playerPrefs
    // Remote PiP and external commands (Play/Pause, Seek)
    LaunchedEffect(playerCommandFlow) {
        playerCommandFlow?.collect { cmd ->
            when {
                cmd == "PAUSE" -> state.pauseVideoUnified(exoPlayer, onPlayingStateChanged)
                cmd == "PLAY" -> state.playVideoUnified(exoPlayer, onPlayingStateChanged)
                cmd == "TOGGLE_PLAY_PAUSE" -> {
                    val isPlayingNow = if (state.streamUrl != null && !state.useWebPlayerFallback) {
                        exoPlayer.playWhenReady || exoPlayer.isPlaying
                    } else {
                        state.isPlayingState
                    }
                    if (isPlayingNow) state.pauseVideoUnified(exoPlayer, onPlayingStateChanged) else state.playVideoUnified(exoPlayer, onPlayingStateChanged)
                }
                cmd.startsWith("SEEK_FORWARD_") -> {
                    val sec = cmd.substringAfter("SEEK_FORWARD_").toIntOrNull() ?: 10
                    val basePos = if (state.streamUrl != null && !state.useWebPlayerFallback) exoPlayer.currentPosition else state.currentPosMs
                    state.seekToMsUnified(exoPlayer, basePos + sec * 1000L)
                }
                cmd.startsWith("SEEK_BACKWARD_") -> {
                    val sec = cmd.substringAfter("SEEK_BACKWARD_").toIntOrNull() ?: 10
                    val basePos = if (state.streamUrl != null && !state.useWebPlayerFallback) exoPlayer.currentPosition else state.currentPosMs
                    state.seekToMsUnified(exoPlayer, (basePos - sec * 1000L).coerceAtLeast(0L))
                }
            }
        }
    }

    // SponsorBlock fetch
    LaunchedEffect(videoId) {
        val segments = SponsorBlockService.getSponsorSegments(videoId)
        if (segments.isNotEmpty()) {
            state.sponsorSegments = segments
            state.addLog("SponsorBlock: Loaded ${segments.size} in-video sponsor skip segment(s) ⏭️")
        }
    }

    // Auto-hide utility controls and pause options: auto-hide after 3 seconds of inactivity whether playing or paused.
    // When a dialog or menu is open, the timer is suspended until dismissed.
    LaunchedEffect(state.areControlsVisible, state.isPlayingState, state.isDraggingScrubber, state.showSleepTimerDialog, state.showScreenshotFolderDialog, state.showDebugConsole, state.showSettingsMenu, state.controlsKeepAliveTrigger) {
        if (state.areControlsVisible && !state.isDraggingScrubber && !state.showSleepTimerDialog && !state.showScreenshotFolderDialog && !state.showDebugConsole && !state.showSettingsMenu) {
            delay(3000L)
            state.areControlsVisible = false
        }
    }

    // Position ticker: updates playback position, checks SponsorBlock, and matches CC lines across native & fallback modes
    LaunchedEffect(exoPlayer, state.hasPreparedMedia, state.useWebPlayerFallback, state.sponsorSegments, state.isDraggingScrubber, state.captionsEnabled, state.captionSegments) {
        if (state.hasPreparedMedia || state.useWebPlayerFallback) {
            var lastSavedSec = -1
            while (isActive) {
                try {
                    if (!state.useWebPlayerFallback && state.hasPreparedMedia) {
                        val nativePos = exoPlayer.currentPosition
                        if (nativePos > 0 && !state.isDraggingScrubber) {
                            state.savedPositionMs = nativePos
                            state.currentPosMs = nativePos
                        }
                        val dur = exoPlayer.duration
                        if (dur > 0) {
                            state.totalDurationMs = dur
                        }
                        state.isPlayingState = exoPlayer.isPlaying
                    }

                    val pos = state.currentPosMs
                    if (pos > 0 && !state.isDraggingScrubber) {
                        val currentSec = (pos / 1000).toInt()
                        if (currentSec > 0 && (currentSec - lastSavedSec >= 5 || lastSavedSec == -1)) {
                            lastSavedSec = currentSec
                            playerPrefs.edit().putInt("resume_pos_sec_${videoId}", currentSec).apply()
                            onPositionUpdate(currentSec)
                        }

                        // Real-time Closed Captions (CC) Matcher
                        if (state.captionsEnabled && state.captionSegments.isNotEmpty()) {
                            val matching = state.captionSegments
                                .filter { it.timestampSeconds <= currentSec }
                                .lastOrNull { (currentSec - it.timestampSeconds) <= 5 }
                            state.activeCaptionText = matching?.text?.trim()
                        } else {
                            state.activeCaptionText = null
                        }

                        // Automatic SponsorBlock In-Video Segment Skip
                        if (state.isPlayingState && state.sponsorSegments.isNotEmpty()) {
                            val segment = state.sponsorSegments.firstOrNull { seg ->
                                val key = "${seg.startMs}_${seg.endMs}"
                                key !in state.skippedSegmentIds && pos >= seg.startMs && pos < (seg.endMs - 500)
                            }
                            if (segment != null) {
                                val key = "${segment.startMs}_${segment.endMs}"
                                state.skippedSegmentIds.add(key)
                                val targetSeek = (segment.endMs + 100).coerceAtMost(if (state.totalDurationMs > 0) state.totalDurationMs else (segment.endMs + 100))
                                state.seekToMsUnified(exoPlayer, targetSeek)
                                val startFormatted = formatMs(segment.startMs)
                                val endFormatted = formatMs(segment.endMs)
                                val message = "⏭️ Skipped ${segment.category.replaceFirstChar { it.uppercase() }} ($startFormatted → $endFormatted)"
                                state.addLog(message)
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                } catch (e: Exception) { }
                delay(if (state.useWebPlayerFallback) 250L else 100L)
            }
        }
    }

    // Sleep Timer Countdown Engine
    LaunchedEffect(state.isSleepTimerActive, state.sleepTimerEndOfVideo) {
        if (state.isSleepTimerActive) {
            if (state.sleepTimerEndOfVideo) {
                while (state.isSleepTimerActive && isActive) {
                    if (state.totalDurationMs > 0 && state.currentPosMs >= (state.totalDurationMs - 1500L)) {
                        state.pauseVideoUnified(exoPlayer, onPlayingStateChanged)
                        state.isSleepTimerActive = false
                        state.sleepTimerEndOfVideo = false
                        state.wasPausedBySleepTimer = true
                        Toast.makeText(context, "🌙 Sleep Timer: End of video reached. Tap 🌙 to resume.", Toast.LENGTH_LONG).show()
                        break
                    }
                    delay(500L)
                }
            } else {
                while (state.isSleepTimerActive && state.sleepTimerRemainingSec > 0 && isActive) {
                    delay(1000L)
                    state.sleepTimerRemainingSec -= 1
                    if (state.sleepTimerRemainingSec <= 0) {
                        state.pauseVideoUnified(exoPlayer, onPlayingStateChanged)
                        state.isSleepTimerActive = false
                        state.wasPausedBySleepTimer = true
                        Toast.makeText(context, "🌙 Sleep Timer finished. Tap 🌙 to resume for ${state.lastSleepDurationMinutes}m.", Toast.LENGTH_LONG).show()
                        break
                    }
                }
            }
        }
    }

    // Background fetch of real subtitles when CC is enabled
    LaunchedEffect(videoId, state.captionsEnabled) {
        if (state.captionsEnabled && state.captionSegments.isEmpty()) {
            state.isCaptionsLoading = true
            try {
                val segments = YouTubeCaptionService.fetchTimedCaptions(videoId)
                state.captionSegments = segments
                if (segments.isEmpty()) {
                    state.addLog("ℹ️ No English captions found for this video.")
                } else {
                    state.addLog("✅ CC Subtitles Enabled: Loaded ${segments.size} timed lines")
                }
            } catch (e: Exception) {
                state.addLog("⚠️ Subtitle fetch error: ${e.message}")
            } finally {
                state.isCaptionsLoading = false
            }
        }
    }

    // Main Stream Extraction
    LaunchedEffect(videoId) {
        state.isLoading = true
        state.isFirstFrameRendered = false
        state.useWebPlayerFallback = false
        state.hasPreparedMedia = false
        state.isPlayingLocalOffline = false
        state.streamUrl = null
        state.zoomScale = 1f
        state.panOffsetX = 0f
        state.panOffsetY = 0f

        // 1. Check if video is downloaded locally
        val localUri = VideoDownloadManager.getLocalVideoUriString(
            context = context,
            youtubeId = videoId,
            knownPath = localFilePath.ifBlank { null }
        )
        if (!localUri.isNullOrBlank()) {
            state.isPlayingLocalOffline = true
            state.streamUrl = localUri
            state.availableQualities = listOf("Offline Ready")
            state.selectedQuality = "Offline Ready"
            state.isLoading = false
            state.addLog("⚡ Playing from Local Offline Storage - Offline Ready!")
            return@LaunchedEffect
        }

        // 1b. Check if video is cached in temporary repeat cache (and not expired)
        val repeatCachedUri = com.example.data.remote.RepeatCacheManager.getCachedUriString(context, videoId)
        if (!repeatCachedUri.isNullOrBlank()) {
            state.isPlayingLocalOffline = true
            state.streamUrl = repeatCachedUri
            state.availableQualities = listOf("Repeat Cache")
            state.selectedQuality = "Repeat Cache"
            state.isLoading = false
            state.addLog("🔂 Playing from local Repeat Cache (0 data used)")
            return@LaunchedEffect
        }

        // 2. Otherwise extract online stream & all available resolutions
        state.addLog("Extracting direct stream URL & available qualities for videoId: $videoId")
        val result = kotlinx.coroutines.withTimeoutOrNull(10000L) {
            YouTubeStreamExtractor.extractVideoStreams(videoId)
        }
        if (result != null && result.isMembersOnly) {
            state.streamResult = result
            state.isLoading = false
            state.useWebPlayerFallback = false
            state.statusLog = "🔒 Members-Only Video: Channel membership required."
            state.addLog("🔒 Members-Only Video: ${result.errorMessage}")
            return@LaunchedEffect
        }

        if (result != null && !result.primaryStreamUrl.isNullOrEmpty()) {
            state.streamResult = result
            state.availableQualities = result.availableQualities
            state.selectedQuality = "Auto"
            state.streamUrl = result.primaryStreamUrl
            state.isLoading = false
            state.addLog("Streams Extracted! Available: ${result.availableQualities.joinToString(", ")}")
        } else {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            state.isLoading = false
            state.useWebPlayerFallback = true
            state.statusLog = "Direct stream timed out or restricted. Activating Web Player."
            state.addLog("Direct stream timeout -> Activating Web Player Fallback")
        }
    }

    // Seamless in-place switch to local offline file if download completes while watching
    LaunchedEffect(localFilePath) {
        if (localFilePath.isNotBlank() && !state.isPlayingLocalOffline) {
            val localUri = VideoDownloadManager.getLocalVideoUriString(
                context = context,
                youtubeId = videoId,
                knownPath = localFilePath
            )
            if (!localUri.isNullOrBlank()) {
                val currentPos = exoPlayer.currentPosition
                state.savedPositionMs = currentPos
                state.isPlayingLocalOffline = true
                state.streamUrl = localUri
                state.availableQualities = listOf("Offline Ready")
                state.selectedQuality = "Offline Ready"
                state.addLog("⚡ Seamless switch to downloaded offline file at ${currentPos / 1000}s")
            }
        }
    }

    // Auto-cache video into temporary .repeat_cache when Repeat is enabled
    LaunchedEffect(videoId, state.isRepeatEnabled, state.streamUrl) {
        val activeUrl = state.streamUrl ?: return@LaunchedEffect
        if (!state.isRepeatEnabled || state.isPlayingLocalOffline || state.useWebPlayerFallback) return@LaunchedEffect
        val isLocal = activeUrl.startsWith("file://") || activeUrl.startsWith("content://") || activeUrl.startsWith("/")
        if (isLocal || exoPlayer.isCurrentMediaItemLive) return@LaunchedEffect
        if (!com.example.data.remote.RepeatCacheManager.isAutoCacheEnabled(context)) return@LaunchedEffect

        val cachedUri = com.example.data.remote.RepeatCacheManager.cacheVideoForRepeat(
            context = context,
            youtubeId = videoId,
            activeStreamUrl = activeUrl,
            streamResult = state.streamResult
        )
        if (!cachedUri.isNullOrBlank() && state.isRepeatEnabled && !state.isPlayingLocalOffline) {
            val currentPos = try { exoPlayer.currentPosition } catch (_: Exception) { state.currentPosMs }
            state.savedPositionMs = currentPos
            state.isPlayingLocalOffline = true
            state.streamUrl = cachedUri
            state.availableQualities = listOf("Repeat Cache")
            state.selectedQuality = "Repeat Cache"
            state.addLog("🔂 Repeat video cached locally at ${currentPos / 1000}s (subsequent loops use 0 data)")
            Toast.makeText(context, "🔂 Cached locally for data-free looping", Toast.LENGTH_SHORT).show()
        }
    }

    // ExoPlayer MediaSource Preparation
    LaunchedEffect(state.streamUrl) {
        state.streamUrl?.let { url ->
            val isLocalFile = url.startsWith("file://") || url.startsWith("/") || url.startsWith("content://")

            if (isLocalFile) {
                val dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(context)
                val mediaSource = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(url))
                exoPlayer.setMediaSource(mediaSource)
            } else {
                val audioUrl = state.streamResult?.audioStreamUrl
                val isVideoOnly = state.streamResult?.isVideoOnlyStream(url, state.selectedQuality) == true ||
                        (!audioUrl.isNullOrBlank() && url != state.streamResult?.combinedMuxedUrl && !url.contains(".m3u8"))

                val effectiveCookies = com.example.util.CookieHelper.getAggregatedCookies().ifBlank {
                    playerPrefs.getString("youtube_cookies", "") ?: ""
                }

                val effectiveUa = state.streamResult?.clientUserAgent ?: when {
                    url.contains("c=VISIONOS", ignoreCase = true) -> "com.google.visionos.youtube/1.4(RealityDevice14,1; U; CPU visionOS 2_0 like Mac OS X; GB)"
                    url.contains("c=IOS", ignoreCase = true) -> "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
                    else -> "com.google.android.youtube/20.10.38 (Linux; U; Android 15; US) gzip"
                }
                val isNativeMobileClient = effectiveUa.startsWith("com.google.")

                val requestProps = mutableMapOf<String, String>()
                if (!isNativeMobileClient) {
                    requestProps["Referer"] = "https://www.youtube.com/"
                    requestProps["Origin"] = "https://www.youtube.com"
                    requestProps["Sec-Fetch-Dest"] = "video"
                    requestProps["Sec-Fetch-Mode"] = "cors"
                    requestProps["Sec-Fetch-Site"] = "cross-site"
                    if (effectiveCookies.isNotBlank()) {
                        requestProps["Cookie"] = effectiveCookies
                    }
                }

                val okHttpClient = com.example.data.remote.NetworkClient.client
                val httpDataSourceFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(okHttpClient)
                    .setUserAgent(effectiveUa)
                    .setDefaultRequestProperties(requestProps)

                val dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(context, httpDataSourceFactory)

                val isHls = url.contains(".m3u8") || url.contains("manifest/hls_variant") || state.selectedQuality == "HLS" || url == state.streamResult?.qualityUrlMap?.get("HLS")
                if (isHls) {
                    val hlsSource = androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSourceFactory)
                        .setAllowChunklessPreparation(true)
                        .createMediaSource(MediaItem.fromUri(url))
                    exoPlayer.setMediaSource(hlsSource)
                } else if (isVideoOnly && !audioUrl.isNullOrBlank()) {
                    val videoSource = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(url))
                    val audioSource = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(audioUrl))
                    val mergingSource = androidx.media3.exoplayer.source.MergingMediaSource(
                        /* adjustPeriodTimeOffsets = */ true,
                        /* clipDurations = */ true,
                        videoSource,
                        audioSource
                    )
                    exoPlayer.setMediaSource(mergingSource)
                } else {
                    val mediaSource = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(url))
                    exoPlayer.setMediaSource(mediaSource)
                }
            }

            val cachedResumeSec = playerPrefs.getInt("resume_pos_sec_${videoId}", -1)
            val effectiveStartSec = if (startSeconds > 0) {
                startSeconds
            } else if (cachedResumeSec > 0) {
                cachedResumeSec
            } else {
                0
            }
            val targetSeekMs = if (state.savedPositionMs > 0) {
                state.savedPositionMs
            } else if (effectiveStartSec > 0) {
                (effectiveStartSec * 1000).toLong()
            } else 0L

            if (targetSeekMs > 0) {
                exoPlayer.seekTo(targetSeekMs)
            }
            exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
            exoPlayer.volume = if (state.isMutedState) 0f else 1.0f
            exoPlayer.prepare()
            if (!state.hasPreparedMedia || state.isPlayingState) {
                exoPlayer.playWhenReady = true
                exoPlayer.play()
                state.isPlayingState = true
            } else {
                exoPlayer.playWhenReady = false
                exoPlayer.pause()
            }
            state.hasPreparedMedia = true
            onPlayerReady(exoPlayer)
            state.addLog("ExoPlayer Prepared (playing=$state.isPlayingState, isLocal=$isLocalFile) at ${targetSeekMs / 1000}s")
        }
    }

    // Safety timeout for quality switching indicator
    LaunchedEffect(state.isSwitchingQuality) {
        if (state.isSwitchingQuality != null) {
            delay(5000L)
            state.isSwitchingQuality = null
        }
    }

    // Sync mute and playback speed to fallback WebView only when those settings change
    LaunchedEffect(state.isMutedState, state.selectedSpeed, state.useWebPlayerFallback) {
        if (state.useWebPlayerFallback) {
            state.webViewRef?.evaluateJavascript(
                "(function(){ window.__vixzDesiredMuted = $state.isMutedState; window.__vixzDesiredSpeed = $state.selectedSpeed; var v=document.querySelector('video'); if(v){ v.muted = $state.isMutedState; if(!$state.isMutedState) v.volume = 1.0; if(Math.abs(v.playbackRate - $state.selectedSpeed) > 0.01) v.playbackRate = $state.selectedSpeed; } })();",
                null
            )
        }
    }

    val shouldShowControls = !isInPipMode && (state.streamUrl != null || state.useWebPlayerFallback) && !state.isLoading && state.areControlsVisible

}
