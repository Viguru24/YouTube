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
internal fun PlayerWebFallbackView(
    state: PlayerViewState,
    videoId: String,
    startSeconds: Int,
    areAdvertsEnabled: Boolean,
    currentOnPlayingStateChanged: State<(Boolean) -> Unit>,
    currentHasNextVideo: State<Boolean>,
    currentOnNextVideo: State<() -> Unit>,
    currentOnPositionUpdate: State<(Int) -> Unit>,
    onPlayerReady: (Any) -> Unit
) {
    val onPlayingStateChangedCb by currentOnPlayingStateChanged
    val onPositionUpdateCb by currentOnPositionUpdate
    val hasNextVideoFlag by currentHasNextVideo
    val onNextVideoCb by currentOnNextVideo
    val coroutineScope = state.coroutineScope
    val playerPrefs = state.playerPrefs
    val initialStartSec = if (startSeconds > 0) startSeconds else playerPrefs.getInt("resume_pos_sec_", 0)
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
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false

                        // Modern Chrome User-Agent without WebView tags
                        val defaultUa = settings.userAgentString
                        val cleanUa = defaultUa.replace("; wv", "").replace("Version/4.0 ", "")
                        settings.userAgentString = cleanUa

                        // Enable cookies so authenticated sessions pass through seamlessly
                        val cookieManager = android.webkit.CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)
                        val aggregatedCookies = com.example.util.CookieHelper.getAggregatedCookies()
                        if (aggregatedCookies.isNotBlank()) {
                            for (cookie in aggregatedCookies.split(";")) {
                                val trimmed = cookie.trim()
                                if (trimmed.isNotEmpty()) {
                                    cookieManager.setCookie("https://www.youtube.com", trimmed)
                                    cookieManager.setCookie("https://youtube.com", trimmed)
                                }
                            }
                            cookieManager.flush()
                        }

                        val wvInstance = this
                        addJavascriptInterface(object {
                            @JavascriptInterface
                            fun onMetrics(posSec: Double, durSec: Double, paused: Boolean, buffering: Boolean) {
                                mainHandler.post {
                                    if (state.webViewRef !== wvInstance) return@post
                                    if (!state.isDraggingScrubber && posSec >= 0.0) {
                                        val newPosMs = (posSec * 1000.0).toLong().coerceAtLeast(0L)
                                        state.currentPosMs = newPosMs
                                        state.savedPositionMs = newPosMs
                                    }
                                    if (durSec > 0.0) {
                                        state.totalDurationMs = (durSec * 1000.0).toLong()
                                    }
                                    val playing = !paused
                                    if (state.isPlayingState != playing) {
                                        state.isPlayingState = playing
                                        onPlayingStateChangedCb(playing)
                                        if (!playing) {
                                            state.areControlsVisible = true
                                            state.controlsKeepAliveTrigger = System.currentTimeMillis()
                                        }
                                    }
                                    state.isBuffering = buffering
                                }
                            }

                            @JavascriptInterface
                            fun onEnded() {
                                mainHandler.post {
                                    if (state.webViewRef !== wvInstance) return@post
                                    state.isBuffering = false
                                    state.isPlayingState = false
                                    onPlayingStateChangedCb(false)
                                    state.areControlsVisible = true
                                    state.controlsKeepAliveTrigger = System.currentTimeMillis()
                                    wvInstance.evaluateJavascript(
                                        "if (window.__vixzPause) window.__vixzPause(); else { window.__vixzEnded = true; window.__vixzUserPaused = true; var v = document.querySelector('video'); if (v) v.pause(); }",
                                        null
                                    )
                                    playerPrefs.edit().putInt("resume_pos_sec_${videoId}", 0).apply()
                                    onPositionUpdateCb(0)
                                    if (state.isAutoplayEnabled && hasNextVideoFlag) {
                                        onNextVideoCb()
                                        Toast.makeText(context, "Autoplay: Playing Next Video ⏭️", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }, "VixzBridge")

                        webChromeClient = object : android.webkit.WebChromeClient() {
                            override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
                                android.util.Log.d("WebViewPlayer", "[Console] ${consoleMessage?.message()}")
                                return true
                            }
                        }
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun onReceivedError(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?, error: android.webkit.WebResourceError?) {
                                android.util.Log.e("WebViewPlayer", "onReceivedError: ${error?.description} for ${request?.url}")
                            }

                            override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                view?.evaluateJavascript("""
                                    (function() {
                                        if (typeof window.__vixzDesiredMuted === 'undefined') {
                                            window.__vixzDesiredMuted = $state.isMutedState;
                                        }
                                        if (typeof window.__vixzDesiredSpeed === 'undefined') {
                                            window.__vixzDesiredSpeed = $state.selectedSpeed;
                                        }
                                        if (typeof window.__vixzUserPaused === 'undefined') {
                                            window.__vixzUserPaused = false;
                                        }
                                        if (typeof window.__vixzEnded === 'undefined') {
                                            window.__vixzEnded = false;
                                        }
                                        var initialStartSec = $initialStartSec;

                                        window.__vixzPlay = function() {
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
                                                if (window.__vixzDesiredSpeed) v.playbackRate = window.__vixzDesiredSpeed;
                                                v.play().catch(function(){});
                                            }
                                            reportMetrics();
                                        };
                                        window.__vixzPause = function() {
                                            window.__vixzUserPaused = true;
                                            var v = document.querySelector('video');
                                            if (v) v.pause();
                                            reportMetrics();
                                        };
                                        window.__vixzSeekTo = function(sec) {
                                            var v = document.querySelector('video');
                                            if (v) {
                                                var target = Math.max(0, sec);
                                                if (isFinite(v.duration) && v.duration > 0) target = Math.min(target, v.duration);
                                                if (!isFinite(v.duration) || v.duration <= 0 || target < v.duration - 0.5) {
                                                    window.__vixzEnded = false;
                                                }
                                                v.currentTime = target;
                                            }
                                            reportMetrics();
                                        };
                                        window.__vixzSeekBy = function(delta) {
                                            var v = document.querySelector('video');
                                            if (v) window.__vixzSeekTo((v.currentTime || 0) + delta);
                                        };
                                        window.__vixzSetSpeed = function(spd) {
                                            window.__vixzDesiredSpeed = spd;
                                            var v = document.querySelector('video');
                                            if (v) v.playbackRate = spd;
                                        };
                                        window.playVideo = window.__vixzPlay;
                                        window.pauseVideo = window.__vixzPause;
                                        window.seekToSeconds = window.__vixzSeekTo;

                                        function enforceAudio(v) {
                                            if (!v) return;
                                            var wantMuted = !!window.__vixzDesiredMuted;
                                            if (!wantMuted) {
                                                var u = document.querySelector('.ytp-unmute');
                                                if (u) { try { u.click(); } catch(e){} }
                                                var mp = document.getElementById('movie_player');
                                                if (mp) {
                                                    try { if (mp.isMuted && mp.isMuted() && mp.unMute) mp.unMute(); } catch(e){}
                                                    try { if (mp.setVolume) mp.setVolume(100); } catch(e){}
                                                }
                                                if (v.muted) v.muted = false;
                                                if (v.volume < 0.99) v.volume = 1.0;
                                            } else {
                                                if (!v.muted) v.muted = true;
                                            }
                                        }

                                        function reportMetrics() {
                                            try {
                                                var v = document.querySelector('video');
                                                if (!v || !window.VixzBridge) return;
                                                var pos = isFinite(v.currentTime) ? v.currentTime : 0;
                                                var dur = (isFinite(v.duration) && v.duration > 0) ? v.duration : 0;
                                                var paused = !!window.__vixzUserPaused || !!window.__vixzEnded || !!v.ended || (!!v.__vixzHasStarted && v.paused);
                                                var buffering = !paused && !v.paused && !v.ended && v.readyState < 3;
                                                window.VixzBridge.onMetrics(pos, dur, paused, buffering);
                                            } catch(e) {}
                                        }

                                        function handleVideoEnded(v) {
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
                                            try {
                                                var cancelBtn = document.querySelector('.ytm-autonav-cancel-button, .ytp-autonav-endscreen-upnext-cancel-button');
                                                if (cancelBtn) cancelBtn.click();
                                            } catch(e) {}
                                            reportMetrics();
                                            if (!alreadyEnded && window.VixzBridge) {
                                                window.VixzBridge.onEnded();
                                            }
                                        }

                                        function skipAds() {
                                            try {
                                                var skipBtns = document.querySelectorAll('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
                                                for (var i = 0; i < skipBtns.length; i++) {
                                                    try { skipBtns[i].click(); } catch(e) {}
                                                }
                                                var v = document.querySelector('video');
                                                if (v && document.querySelector('.ad-showing, .ad-interrupting')) {
                                                    v.muted = true;
                                                    v.playbackRate = 16.0;
                                                    if (isFinite(v.duration) && v.duration > 0) v.currentTime = v.duration - 0.1;
                                                }
                                            } catch(e) {}
                                        }

                                        function applyCleanPlayer() {
                                            var style = document.getElementById('vixz-clean-player-css');
                                            if (!style && document.head) {
                                                style = document.createElement('style');
                                                style.id = 'vixz-clean-player-css';
                                                style.textContent = `
                                                    .ytmDrawerLayoutContainerDrawerLayout,
                                                    ytm-drawer-layout-container,
                                                    [class*="DrawerLayout"],
                                                    sc-drawer,
                                                    ytm-mobile-topbar-renderer, header, .mobile-topbar-header,
                                                    ytm-single-column-watch-next-results-renderer,
                                                    ytm-item-section-renderer, ytm-comments-entry-point-header-renderer,
                                                    ytm-engagement-panel-section-list-renderer, .watch-below-the-player,
                                                    #below, #related, #comments, ytm-pivot-bar-renderer,
                                                    .player-controls-content, .player-controls-background, .player-controls-pb,
                                                    .ytp-chrome-top, .ytp-chrome-bottom, .ytp-unmute, .ytp-pause-overlay,
                                                    ytm-custom-control, .ytm-autonav-bar, .ytm-endscreen-overlay,
                                                    .ytp-autonav-endscreen-upnext-container {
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
                                                    #player-container-id, .player-container, ytm-player,
                                                    #player, #movie_player, .html5-video-player, .html5-video-container {
                                                        position: fixed !important;
                                                        top: 0 !important;
                                                        left: 0 !important;
                                                        right: 0 !important;
                                                        bottom: 0 !important;
                                                        width: 100vw !important;
                                                        height: 100vh !important;
                                                        margin: 0 !important;
                                                        padding: 0 !important;
                                                        transform: none !important;
                                                        background: #000 !important;
                                                    }
                                                    video, video.html5-main-video {
                                                        position: fixed !important;
                                                        top: 0 !important;
                                                        left: 0 !important;
                                                        right: 0 !important;
                                                        bottom: 0 !important;
                                                        width: 100vw !important;
                                                        height: 100vh !important;
                                                        margin: 0 !important;
                                                        padding: 0 !important;
                                                        transform: none !important;
                                                        object-fit: contain !important;
                                                        background: #000 !important;
                                                        z-index: 999999 !important;
                                                    }
                                                `;
                                                document.head.appendChild(style);
                                            }
                                            skipAds();
                                            try {
                                                var mp = document.getElementById('movie_player');
                                                if (mp && mp.setAutonavState) mp.setAutonavState(1);
                                            } catch(e) {}
                                            var isAd = !!document.querySelector('.ad-showing, .ad-interrupting');
                                            var v = document.querySelector('video');
                                            if (v) {
                                                try {
                                                    v.loop = false;
                                                    if (v.hasAttribute('loop')) v.removeAttribute('loop');
                                                } catch(e) {}
                                                if (!v.__vixzBound) {
                                                    v.__vixzBound = true;
                                                    try {
                                                        Object.defineProperty(v, 'loop', {
                                                            get: function() { return false; },
                                                            set: function() {},
                                                            configurable: true
                                                        });
                                                    } catch(e) {}
                                                    v.addEventListener('volumechange', function() { enforceAudio(v); });
                                                    v.addEventListener('loadedmetadata', function() {
                                                        enforceAudio(v);
                                                        if (initialStartSec > 0 && !v.__vixzInitialSeekDone) {
                                                            v.__vixzInitialSeekDone = true;
                                                            if (v.currentTime < 2) v.currentTime = initialStartSec;
                                                        }
                                                        reportMetrics();
                                                    });
                                                    v.addEventListener('durationchange', reportMetrics);
                                                    v.addEventListener('playing', function() {
                                                        v.__vixzHasStarted = true;
                                                        enforceAudio(v);
                                                        if (window.__vixzDesiredSpeed) v.playbackRate = window.__vixzDesiredSpeed;
                                                        reportMetrics();
                                                    });
                                                    v.addEventListener('play', function() {
                                                        v.__vixzHasStarted = true;
                                                        reportMetrics();
                                                    });
                                                    v.addEventListener('pause', reportMetrics);
                                                    v.addEventListener('waiting', reportMetrics);
                                                    v.addEventListener('ended', function() {
                                                        if (document.querySelector('.ad-showing, .ad-interrupting')) return;
                                                        handleVideoEnded(v);
                                                    });
                                                }
                                                enforceAudio(v);
                                                if (!isAd && window.__vixzDesiredSpeed && Math.abs(v.playbackRate - window.__vixzDesiredSpeed) > 0.01) {
                                                    v.playbackRate = window.__vixzDesiredSpeed;
                                                }
                                                if (!isAd && v.ended && !window.__vixzEnded) {
                                                    handleVideoEnded(v);
                                                }
                                                if (!isAd && (window.__vixzEnded || window.__vixzUserPaused)) {
                                                    if (!v.paused) {
                                                        try { v.pause(); } catch(e) {}
                                                    }
                                                } else if (v.paused && !v.ended && !window.__vixzEnded && !window.__vixzUserPaused) {
                                                    v.play().catch(function(){});
                                                }
                                                reportMetrics();
                                            }
                                        }
                                        applyCleanPlayer();
                                        if (window.__vixzCleanTimer) clearInterval(window.__vixzCleanTimer);
                                        window.__vixzCleanTimer = setInterval(applyCleanPlayer, 250);
                                    })();
                                """.trimIndent(), null)
                                state.isFirstFrameRendered = true
                            }

                            override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                                val u = request?.url?.toString() ?: ""
                                if (u.contains("/watch?v=") && !u.contains("v=$videoId")) {
                                    return true
                                }
                                if (u.contains("youtube.com") || u.contains("youtube-nocookie.com") || u.contains("youtu.be") || u.startsWith("data:")) {
                                    return false
                                }
                                return true
                            }
                        }

                        // Load mobile YouTube watch page directly (bypasses embed X-Frame-Options & playback restrictions)
                        val watchUrl = "https://m.youtube.com/watch?v=$videoId${if (initialStartSec > 0) "&t=${initialStartSec}s" else ""}"
                        loadUrl(watchUrl)
                        state.webViewRef = this
                        onPlayerReady(this)
                    }
                },
                update = { view ->
                    state.webViewRef = view
                },
                onRelease = { view ->
                    if (state.webViewRef === view) state.webViewRef = null
                    try {
                        view.evaluateJavascript("if (window.__vixzCleanTimer) clearInterval(window.__vixzCleanTimer); var v=document.querySelector('video'); if(v) v.pause();", null)
                        view.removeJavascriptInterface("VixzBridge")
                        view.stopLoading()
                        view.loadUrl("about:blank")
                        view.destroy()
                    } catch (e: Exception) { }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (state.zoomScale != 1f || state.panOffsetX != 0f || state.panOffsetY != 0f) {
                            Modifier.graphicsLayer {
                                scaleX = state.zoomScale
                                scaleY = state.zoomScale
                                translationX = state.panOffsetX
                                translationY = state.panOffsetY
                            }
                        } else {
                            Modifier
                        }
                    )
                    .testTag("fallback_webview_player")
            )
}

