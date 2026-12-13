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

import android.content.Context
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import kotlinx.coroutines.CoroutineScope

@Composable
internal fun ShortsPlayerEffects(
    state: ShortsPlayerState,
    context: Context,
    videoId: String,
    exoPlayer: ExoPlayer,
    playerCommandFlow: kotlinx.coroutines.flow.SharedFlow<String>?,
    onNextShort: () -> Unit,
    currentOnPlayingStateChanged: State<(Boolean) -> Unit>,
    onPositionUpdate: (Int) -> Unit
) {
    val onPlayingChangedCb by currentOnPlayingStateChanged
    LaunchedEffect(playerCommandFlow) {
        playerCommandFlow?.collect { cmd ->
            when {
                cmd == "PAUSE" -> {
                    if (!state.useWebPlayerFallback) {
                        exoPlayer.playWhenReady = false
                        exoPlayer.pause()
                    } else {
                        state.webViewRef?.evaluateJavascript("if (window.pauseVideo) window.pauseVideo(); else { window.__vixzUserPaused = true; var v = document.querySelector('video'); if (v) v.pause(); }", null)
                    }
                    state.isPlayingState = false
                    onPlayingChangedCb(false)
                }
                cmd == "PLAY" -> {
                    if (!state.useWebPlayerFallback) {
                        if (exoPlayer.playbackState == Player.STATE_ENDED) {
                            exoPlayer.seekTo(0L)
                            state.currentPositionMs = 0L
                        }
                        exoPlayer.playWhenReady = true
                        exoPlayer.play()
                    } else {
                        state.webViewRef?.evaluateJavascript("if (window.playVideo) window.playVideo(); else { window.__vixzEnded = false; window.__vixzUserPaused = false; var v = document.querySelector('video'); if (v) { if (v.ended) v.currentTime = 0; v.play(); } }", null)
                    }
                    state.isPlayingState = true
                    onPlayingChangedCb(true)
                }
                cmd == "TOGGLE_PLAY_PAUSE" -> {
                    val isPlayingNow = if (!state.useWebPlayerFallback) {
                        exoPlayer.playWhenReady || exoPlayer.isPlaying
                    } else {
                        state.isPlayingState
                    }
                    if (isPlayingNow) {
                        if (!state.useWebPlayerFallback) {
                            exoPlayer.playWhenReady = false
                            exoPlayer.pause()
                        } else {
                            state.webViewRef?.evaluateJavascript("if (window.pauseVideo) window.pauseVideo(); else { window.__vixzUserPaused = true; var v = document.querySelector('video'); if (v) v.pause(); }", null)
                        }
                        state.isPlayingState = false
                        onPlayingChangedCb(false)
                    } else {
                        if (!state.useWebPlayerFallback) {
                            if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                exoPlayer.seekTo(0L)
                                state.currentPositionMs = 0L
                            }
                            exoPlayer.playWhenReady = true
                            exoPlayer.play()
                        } else {
                            state.webViewRef?.evaluateJavascript("if (window.playVideo) window.playVideo(); else { window.__vixzEnded = false; window.__vixzUserPaused = false; var v = document.querySelector('video'); if (v) { if (v.ended) v.currentTime = 0; v.play(); } }", null)
                        }
                        state.isPlayingState = true
                        onPlayingChangedCb(true)
                    }
                }
                cmd.startsWith("SEEK_FORWARD_") -> {
                    val sec = cmd.substringAfter("SEEK_FORWARD_").toIntOrNull() ?: 10
                    if (!state.useWebPlayerFallback) {
                        exoPlayer.seekTo(exoPlayer.currentPosition + sec * 1000L)
                    } else {
                        state.webViewRef?.evaluateJavascript("(function(){ var v=document.querySelector('video'); if(v) v.currentTime = v.currentTime + $sec; })();", null)
                    }
                }
                cmd.startsWith("SEEK_BACKWARD_") -> {
                    val sec = cmd.substringAfter("SEEK_BACKWARD_").toIntOrNull() ?: 10
                    if (!state.useWebPlayerFallback) {
                        exoPlayer.seekTo((exoPlayer.currentPosition - sec * 1000L).coerceAtLeast(0L))
                    } else {
                        state.webViewRef?.evaluateJavascript("(function(){ var v=document.querySelector('video'); if(v){ window.__vixzEnded=false; v.currentTime = Math.max(0, v.currentTime - $sec); } })();", null)
                    }
                }
            }
        }
    }

    LaunchedEffect(state.isPlayingState, state.useWebPlayerFallback) {
        if (!state.useWebPlayerFallback) {
            if (state.isPlayingState) {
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
    }

    LaunchedEffect(exoPlayer, state.useWebPlayerFallback) {
        var lastSavedSec = 0
        while (isActive) {
            try {
                if (!state.useWebPlayerFallback) {
                    if (!state.isScrubbing) {
                        state.currentPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        val d = exoPlayer.duration
                        if (d > 0) state.totalDurationMs = d
                    }
                    if (exoPlayer.isPlaying) {
                        val posSec = (exoPlayer.currentPosition / 1000).toInt()
                        if (posSec > 0 && Math.abs(posSec - lastSavedSec) >= 3) {
                            lastSavedSec = posSec
                            onPositionUpdate(posSec)
                        }
                    }
                } else if (state.isPlayingState && state.currentPositionMs > 0L) {
                    val posSec = (state.currentPositionMs / 1000).toInt()
                    if (posSec > 0 && Math.abs(posSec - lastSavedSec) >= 3) {
                        lastSavedSec = posSec
                        onPositionUpdate(posSec)
                    }
                }
            } catch (e: Exception) { }
            delay(200)
        }
    }

    // Real-time position ticker to update Closed Captions in Shorts
    LaunchedEffect(exoPlayer, state.useWebPlayerFallback, state.captionsEnabled, state.captionSegments) {
        while (isActive) {
            try {
                val pos = if (state.useWebPlayerFallback) state.currentPositionMs else exoPlayer.currentPosition
                val currentSec = (pos / 1000).toInt()
                if (state.captionsEnabled && state.captionSegments.isNotEmpty() && (state.useWebPlayerFallback || exoPlayer.isPlaying)) {
                    val matching = state.captionSegments
                        .filter { it.timestampSeconds <= currentSec }
                        .lastOrNull { (currentSec - it.timestampSeconds) <= 5 }
                    state.activeCaptionText = matching?.text?.trim()
                } else {
                    state.activeCaptionText = null
                }
            } catch (e: Exception) { }
            delay(100)
        }
    }

    // Background fetch of real subtitles when CC is enabled
    LaunchedEffect(videoId, state.captionsEnabled) {
        if (state.captionsEnabled && state.captionSegments.isEmpty()) {
            try {
                val segments = com.example.data.remote.YouTubeCaptionService.fetchTimedCaptions(videoId)
                state.captionSegments = segments
                if (segments.isNotEmpty()) {
                    state.addLog("✅ CC Subtitles Enabled: Loaded ${segments.size} lines")
                }
            } catch (e: Exception) {
                state.addLog("⚠️ Subtitle fetch error: ${e.message}")
            }
        }
    }

    // Extract direct MP4 stream for vertical full-screen playback
    LaunchedEffect(videoId, state.selectedQuality) {
        state.isLoading = true
        state.isFirstFrameRendered = false
        state.useWebPlayerFallback = false
        state.streamUrl = null
        state.isPlayingState = true
        state.logs.clear()
        state.addLog("Extracting stream for videoId=$videoId")

        // Safely stop previous short before preparing next one
        try {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
        } catch (e: Exception) { }

        try {
            // Check offline storage first
            val localUri = com.example.data.remote.VideoDownloadManager.getLocalVideoUriString(context, videoId)
            if (!localUri.isNullOrBlank()) {
                state.streamUrl = localUri
                val dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(context)
                val mediaSource = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(localUri))
                exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
                exoPlayer.setMediaSource(mediaSource)
                exoPlayer.playWhenReady = true
                exoPlayer.prepare()
                exoPlayer.play()
                state.addLog("⚡ Playing from offline storage")
                return@LaunchedEffect
            }

            val result = kotlinx.coroutines.withTimeoutOrNull(9000L) {
                YouTubeStreamExtractor.extractVideoStreams(videoId)
            }
            val directUrl = if (state.selectedQuality != "Auto" && result?.qualityUrlMap?.containsKey(state.selectedQuality) == true) {
                result.qualityUrlMap[state.selectedQuality]
            } else {
                result?.primaryStreamUrl ?: YouTubeStreamExtractor.getDirectStreamUrl(videoId)
            }

            if (!directUrl.isNullOrEmpty()) {
                state.streamUrl = directUrl
                val audioUrl = result?.audioStreamUrl
                val isVideoOnly = result?.isVideoOnlyStream(directUrl, state.selectedQuality) == true ||
                        (!audioUrl.isNullOrBlank() && directUrl != result?.combinedMuxedUrl && !directUrl.contains(".m3u8") && !directUrl.startsWith("file://") && !directUrl.startsWith("/"))

                val liveCookies = com.example.util.CookieHelper.getAggregatedCookies().ifBlank {
                    com.example.data.remote.NPDownloader.savedCookies
                }

                val effectiveUa = result?.clientUserAgent ?: when {
                    directUrl.contains("c=VISIONOS", ignoreCase = true) -> "com.google.visionos.youtube/1.4(RealityDevice14,1; U; CPU visionOS 2_0 like Mac OS X; GB)"
                    directUrl.contains("c=IOS", ignoreCase = true) -> "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
                    else -> "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
                }
                val isNativeMobileClient = effectiveUa.startsWith("com.google.")

                val requestProps = mutableMapOf<String, String>()
                if (!isNativeMobileClient) {
                    requestProps["Referer"] = "https://www.youtube.com/"
                    requestProps["Origin"] = "https://www.youtube.com"
                    requestProps["Sec-Fetch-Dest"] = "video"
                    requestProps["Sec-Fetch-Mode"] = "cors"
                    requestProps["Sec-Fetch-Site"] = "cross-site"
                    if (liveCookies.isNotBlank()) {
                        requestProps["Cookie"] = liveCookies
                    }
                }

                val okHttpClient = com.example.data.remote.NetworkClient.client
                val httpDataSourceFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(okHttpClient)
                    .setUserAgent(effectiveUa)
                    .setDefaultRequestProperties(requestProps)

                val dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(context, httpDataSourceFactory)

                val isHls = directUrl.contains(".m3u8") || directUrl.contains("manifest/hls_variant") || state.selectedQuality == "HLS" || directUrl == result?.qualityUrlMap?.get("HLS")

                if (isHls) {
                    val hlsSource = androidx.media3.exoplayer.hls.HlsMediaSource.Factory(dataSourceFactory)
                        .setAllowChunklessPreparation(true)
                        .createMediaSource(MediaItem.fromUri(directUrl))
                    exoPlayer.setMediaSource(hlsSource)
                } else if (isVideoOnly && !audioUrl.isNullOrBlank()) {
                    val videoSource = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(directUrl))
                    val audioSource = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(audioUrl))
                    val mergingSource = androidx.media3.exoplayer.source.MergingMediaSource(true, true, videoSource, audioSource)
                    exoPlayer.setMediaSource(mergingSource)
                } else {
                    val mediaSource = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(MediaItem.fromUri(directUrl))
                    exoPlayer.setMediaSource(mediaSource)
                }

                exoPlayer.repeatMode = Player.REPEAT_MODE_OFF
                exoPlayer.volume = 1.0f
                exoPlayer.playWhenReady = true
                exoPlayer.prepare()
                exoPlayer.play()
                state.addLog("Stream extracted & ExoPlayer prepared (isHls=$isHls, videoOnly=$isVideoOnly): $directUrl")
            } else {
                state.addLog("⚠️ Stream extraction timed out -> activating Shorts Web Player fallback")
                state.useWebPlayerFallback = true
                state.isLoading = false
            }
        } catch (e: Exception) {
            state.addLog("❌ Exception: ${e.javaClass.simpleName}: ${e.message} -> activating fallback")
            state.useWebPlayerFallback = true
            state.isLoading = false
        }
    }
}