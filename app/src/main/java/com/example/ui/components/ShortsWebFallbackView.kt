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
internal fun ShortsWebFallbackView(
    state: ShortsPlayerState,
    videoId: String,
    coroutineScope: CoroutineScope,
    onNextShort: () -> Unit,
    onPreviousShort: () -> Unit,
    currentOnPlayingStateChanged: State<(Boolean) -> Unit>
) {
    val onPlayingChangedCb by currentOnPlayingStateChanged
            // Automatic Fallback: High-Reliability YouTube Embed for Shorts (Fix Error 153)
            AndroidView(
                factory = { ctx ->
                    val mainHandler = Handler(Looper.getMainLooper())
                    object : android.webkit.WebView(ctx) {
                        override fun onTouchEvent(event: MotionEvent?): Boolean = false
                        override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = false
                    }.apply {
                        isClickable = false
                        isFocusable = false
                        isFocusableInTouchMode = false
                        state.webViewRef = this
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false

                        // Disguise WebView as Chrome mobile browser to bypass bot checks
                        val defaultUa = settings.userAgentString
                        val cleanUa = defaultUa.replace("; wv", "").replace("Version/4.0 ", "")
                        settings.userAgentString = cleanUa

                        val cookieManager = android.webkit.CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)

                        val wvInstance = this
                        addJavascriptInterface(object {
                            @JavascriptInterface
                            fun onMetrics(posSec: Double, durSec: Double, paused: Boolean) {
                                mainHandler.post {
                                    if (state.webViewRef !== wvInstance) return@post
                                    if (!state.isScrubbing && posSec >= 0.0) {
                                        state.currentPositionMs = (posSec * 1000.0).toLong().coerceAtLeast(0L)
                                    }
                                    if (durSec > 0.0) {
                                        state.totalDurationMs = (durSec * 1000.0).toLong()
                                    }
                                    val playing = !paused
                                    if (state.isPlayingState != playing) {
                                        state.isPlayingState = playing
                                        onPlayingChangedCb(playing)
                                    }
                                }
                            }

                            @JavascriptInterface
                            fun onEnded() {
                                mainHandler.post {
                                    if (state.webViewRef !== wvInstance) return@post
                                    state.isPlayingState = false
                                    onPlayingChangedCb(false)
                                }
                            }
                        }, "VixzShortsBridge")

                        webChromeClient = object : android.webkit.WebChromeClient() {
                            override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
                                android.util.Log.d("ShortsWebPlayer", "[Console] ${consoleMessage?.message()} (${consoleMessage?.sourceId()}:${consoleMessage?.lineNumber()})")
                                return true
                            }
                        }
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                view?.evaluateJavascript("""
                                    (function() {
                                        if (typeof window.__vixzUserPaused === 'undefined') {
                                            window.__vixzUserPaused = false;
                                        }
                                        if (typeof window.__vixzEnded === 'undefined') {
                                            window.__vixzEnded = false;
                                        }
                                        window.playVideo = function() {
                                            window.__vixzEnded = false;
                                            window.__vixzUserPaused = false;
                                            var v = document.querySelector('video');
                                            if (v) {
                                                try {
                                                    v.loop = false;
                                                    if (v.hasAttribute('loop')) v.removeAttribute('loop');
                                                } catch(e) {}
                                                if (v.ended || (isFinite(v.duration) && v.duration > 0 && v.currentTime >= v.duration - 0.5)) {
                                                    v.currentTime = 0;
                                                }
                                                v.play().catch(function(){});
                                            }
                                            reportShortMetrics();
                                        };
                                        window.pauseVideo = function() {
                                            window.__vixzUserPaused = true;
                                            var v = document.querySelector('video');
                                            if (v) v.pause();
                                            reportShortMetrics();
                                        };
                                        function enforceShortAudio(v) {
                                            if (!v) return;
                                            var u = document.querySelector('.ytp-unmute');
                                            if (u) { try { u.click(); } catch(e){} }
                                            var mp = document.getElementById('movie_player');
                                            if (mp) {
                                                try { if (mp.isMuted && mp.isMuted() && mp.unMute) mp.unMute(); } catch(e){}
                                                try { if (mp.setVolume) mp.setVolume(100); } catch(e){}
                                            }
                                            if (v.muted) v.muted = false;
                                            if (v.volume < 0.99) v.volume = 1.0;
                                        }
                                        function reportShortMetrics() {
                                            try {
                                                var v = document.querySelector('video');
                                                if (!v || !window.VixzShortsBridge) return;
                                                var pos = isFinite(v.currentTime) ? v.currentTime : 0;
                                                var dur = (isFinite(v.duration) && v.duration > 0) ? v.duration : 0;
                                                var paused = !!window.__vixzUserPaused || !!window.__vixzEnded || !!v.ended || (!!v.__vixzHasStarted && v.paused);
                                                window.VixzShortsBridge.onMetrics(pos, dur, paused);
                                            } catch(e) {}
                                        }
                                        function handleShortEnded(v) {
                                            var alreadyEnded = !!window.__vixzEnded;
                                            window.__vixzEnded = true;
                                            window.__vixzUserPaused = true;
                                            if (v) {
                                                try {
                                                    v.loop = false;
                                                    if (v.hasAttribute('loop')) v.removeAttribute('loop');
                                                    v.pause();
                                                } catch(e) {}
                                            }
                                            reportShortMetrics();
                                            if (!alreadyEnded && window.VixzShortsBridge && window.VixzShortsBridge.onEnded) {
                                                window.VixzShortsBridge.onEnded();
                                            }
                                        }
                                        function applyCleanShort() {
                                            var style = document.getElementById('vixz-clean-short-css');
                                            if (!style && document.head) {
                                                style = document.createElement('style');
                                                style.id = 'vixz-clean-short-css';
                                                style.textContent = `
                                                    .ytmDrawerLayoutContainerDrawerLayout,
                                                    ytm-drawer-layout-container,
                                                    [class*="DrawerLayout"],
                                                    sc-drawer,
                                                    ytm-mobile-topbar-renderer, header, ytm-pivot-bar-renderer,
                                                    .reel-player-overlay-actions, ytm-reel-player-overlay-renderer,
                                                    .player-controls-content, .ytp-chrome-top, .ytp-chrome-bottom, .ytp-unmute {
                                                        display: none !important;
                                                        width: 0 !important;
                                                        max-width: 0 !important;
                                                        height: 0 !important;
                                                        opacity: 0 !important;
                                                        visibility: hidden !important;
                                                        pointer-events: none !important;
                                                        left: -9999px !important;
                                                    }
                                                    html, body, ytm-app, #app {
                                                        background: #000 !important;
                                                        overflow: hidden !important;
                                                        margin: 0 !important;
                                                        padding: 0 !important;
                                                        width: 100vw !important;
                                                        height: 100vh !important;
                                                    }
                                                    #player-container-id, .player-container, ytm-player, #player {
                                                        position: fixed !important;
                                                        top: 0 !important;
                                                        left: 0 !important;
                                                        width: 100vw !important;
                                                        height: 100vh !important;
                                                        margin: 0 !important;
                                                        padding: 0 !important;
                                                        background: #000 !important;
                                                    }
                                                    video {
                                                        position: fixed !important;
                                                        top: 0 !important;
                                                        left: 0 !important;
                                                        width: 100vw !important;
                                                        height: 100vh !important;
                                                        object-fit: cover !important;
                                                        background: #000 !important;
                                                        z-index: 999999 !important;
                                                    }
                                                `;
                                                document.head.appendChild(style);
                                            }
                                            var v = document.querySelector('video');
                                            if (v) {
                                                try {
                                                    v.loop = false;
                                                    if (v.hasAttribute('loop')) v.removeAttribute('loop');
                                                } catch(e) {}
                                                if (!v.__vixzShortBound) {
                                                    v.__vixzShortBound = true;
                                                    try {
                                                        Object.defineProperty(v, 'loop', {
                                                            get: function() { return false; },
                                                            set: function() {},
                                                            configurable: true
                                                        });
                                                    } catch(e) {}
                                                    v.addEventListener('volumechange', function() { enforceShortAudio(v); });
                                                    v.addEventListener('loadedmetadata', function() { enforceShortAudio(v); reportShortMetrics(); });
                                                    v.addEventListener('playing', function() { v.__vixzHasStarted = true; enforceShortAudio(v); reportShortMetrics(); });
                                                    v.addEventListener('play', function() { v.__vixzHasStarted = true; reportShortMetrics(); });
                                                    v.addEventListener('pause', reportShortMetrics);
                                                    v.addEventListener('ended', function() { handleShortEnded(v); });
                                                }
                                                enforceShortAudio(v);
                                                if (v.ended && !window.__vixzEnded) {
                                                    handleShortEnded(v);
                                                }
                                                if (window.__vixzEnded || window.__vixzUserPaused) {
                                                    if (!v.paused) {
                                                        try { v.pause(); } catch(e) {}
                                                    }
                                                } else if (v.paused && !v.ended && !window.__vixzEnded && !window.__vixzUserPaused) {
                                                    v.play().catch(function(){});
                                                }
                                                reportShortMetrics();
                                            }
                                        }
                                        applyCleanShort();
                                        if (window.__vixzShortTimer) clearInterval(window.__vixzShortTimer);
                                        window.__vixzShortTimer = setInterval(applyCleanShort, 250);
                                    })();
                                """.trimIndent(), null)
                            }
                            override fun onReceivedError(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?, error: android.webkit.WebResourceError?) {
                                android.util.Log.e("ShortsWebPlayer", "onReceivedError: ${error?.description} for ${request?.url}")
                            }
                            override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                                val u = request?.url?.toString() ?: ""
                                if ((u.contains("/shorts/") || u.contains("/watch?v=")) && !u.contains(videoId)) {
                                    return true
                                }
                                return false
                            }
                        }

                        loadUrl("https://m.youtube.com/shorts/$videoId")
                    }
                },
                update = { view ->
                    state.webViewRef = view
                },
                onRelease = { view ->
                    if (state.webViewRef === view) state.webViewRef = null
                    try {
                        view.evaluateJavascript("if (window.__vixzShortTimer) clearInterval(window.__vixzShortTimer); var v=document.querySelector('video'); if(v) v.pause();", null)
                        view.removeJavascriptInterface("VixzShortsBridge")
                        view.stopLoading()
                        view.loadUrl("about:blank")
                        view.destroy()
                    } catch (e: Exception) { }
                },
                modifier = Modifier.fillMaxSize()
            )
}

@Composable
internal fun ShortsQualityDialog(
    state: ShortsPlayerState,
    context: Context,
    exoPlayer: ExoPlayer
) {
    // Quality Selector Modal Dialog
    if (state.showQualityDialog) {
        AlertDialog(
            onDismissRequest = { state.showQualityDialog = false },
            title = {
                Text(
                    text = "Short Resolution",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Column {
                    listOf("Auto", "1080p", "720p", "480p", "360p").forEach { quality ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    state.selectedQuality = quality
                                    state.showQualityDialog = false

                                    val maxH = when (quality) {
                                        "1080p" -> 1080
                                        "720p" -> 720
                                        "480p" -> 480
                                        "360p" -> 360
                                        else -> Int.MAX_VALUE
                                    }
                                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                        .buildUpon()
                                        .setMaxVideoSize(Int.MAX_VALUE, maxH)
                                        .build()

                                    Toast.makeText(context, "Quality set to $quality", Toast.LENGTH_SHORT).show()
                                }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = quality,
                                fontSize = 14.sp,
                                fontWeight = if (state.selectedQuality == quality) FontWeight.Bold else FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (state.selectedQuality == quality) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = YouTubeRed,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { state.showQualityDialog = false }) {
                    Text("Close")
                }
            }
        )
    }
}