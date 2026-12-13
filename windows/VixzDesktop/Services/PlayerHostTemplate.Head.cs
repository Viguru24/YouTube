namespace VixzDesktop.Services
{
    internal static partial class PlayerHostTemplate
    {
        private const string HeadAndCore = @"<!DOCTYPE html>
<html lang=""en"">
<head>
    <meta charset=""utf-8"">
    <meta name=""viewport"" content=""width=device-width, initial-scale=1.0"">
    <meta name=""referrer"" content=""strict-origin-when-cross-origin"">
    <link rel=""icon"" href=""data:,"">
    <style>
        * { margin: 0; padding: 0; box-sizing: border-box; }
        html, body { width: 100vw; height: 100vh; background: #000; overflow: hidden; position: relative; display: flex; align-items: center; justify-content: center; }
        
        #ambient-glow-container {
            position: absolute;
            top: -12%;
            left: -12%;
            width: 124%;
            height: 124%;
            pointer-events: none;
            z-index: 1;
            opacity: 0.9;
            transition: opacity 0.5s ease;
            filter: blur(60px) saturate(2.5) brightness(1.3);
            display: flex;
            align-items: center;
            justify-content: center;
        }

        .ambient-orb {
            position: absolute;
            width: 75%;
            height: 75%;
            border-radius: 50%;
            background: radial-gradient(circle, var(--glow-color, #FF0055) 0%, rgba(255, 120, 0, 0.45) 45%, transparent 75%);
            animation: pulseGlow 5s ease-in-out infinite alternate;
        }

        @keyframes pulseGlow {
            0% { transform: scale(0.92); opacity: 0.75; }
            100% { transform: scale(1.10); opacity: 1.0; }
        }

        #player-wrapper {
            position: relative;
            z-index: 2;
            width: 100%;
            height: 100%;
            display: flex;
            align-items: center;
            justify-content: center;
            box-shadow: 0 0 60px rgba(0,0,0,0.85);
        }

        #player { width: 100%; height: 100%; position: absolute; top: 0; left: 0; border: none; }
    </style>
</head>
<body>
    <div id=""ambient-glow-container"">
        <div class=""ambient-orb""></div>
    </div>
    <div id=""player-wrapper"">
        <div id=""player""></div>
    </div>
    <script>
        var tag = document.createElement('script');
        tag.src = 'https://www.youtube.com/iframe_api';
        var firstScriptTag = document.getElementsByTagName('script')[0];
        firstScriptTag.parentNode.insertBefore(tag, firstScriptTag);

        var player;
        var urlParams = new URLSearchParams(window.location.search);
        var currentVideoId = urlParams.get('v') || '';
        var startSec = parseFloat(urlParams.get('t') || '0') || 0;
        var preferredQuality = urlParams.get('vq') || 'hd1080';
        var _fallbackFired = false; // guard: only one fallback message per video load
        var _lastReportedDur = 0;

        function reportDurationIfReady() {
            try {
                var dur = getDuration();
                if (dur > 0 && Math.abs(dur - _lastReportedDur) > 0.4 && window.chrome && window.chrome.webview) {
                    _lastReportedDur = dur;
                    window.chrome.webview.postMessage('DUR:' + dur.toFixed(1));
                }
            } catch(e) {}
        }

        function applyHighQuality() {
            try {
                if (player) {
                    if (typeof player.setPlaybackQuality === 'function') {
                        player.setPlaybackQuality(preferredQuality);
                    }
                    if (typeof player.setPlaybackQualityRange === 'function') {
                        player.setPlaybackQualityRange(preferredQuality);
                    }
                }
            } catch(e) {}
        }

        function onYouTubeIframeAPIReady() {
            if (!currentVideoId) return;
            try {
                player = new YT.Player('player', {
                    videoId: currentVideoId,
                    host: 'https://www.youtube.com',
                    playerVars: {
                        'autoplay': 1,
                        'playsinline': 1,
                        'controls': 0,
                        'rel': 0,
                        'fs': 1,
                        'modestbranding': 1,
                        'iv_load_policy': 3,
                        'enablejsapi': 1,
                        'origin': 'https://www.youtube.com',
                        'widget_referrer': 'https://www.youtube.com/',
                        'start': Math.floor(startSec),
                        'vq': preferredQuality,
                        'hd': 1
                    },
                    events: {
                        'onReady': function(e) {
                            try { e.target.unMute(); } catch(err) {}
                            reportDurationIfReady();
                            if (startSec > 3) {
                                try { e.target.seekTo(startSec, true); } catch(err) {}
                            }
                            applyHighQuality();
                            try { e.target.playVideo(); } catch(err) {}
                            setTimeout(function() { try { e.target.unMute(); applyHighQuality(); e.target.playVideo(); reportDurationIfReady(); } catch(err) {} }, 250);
                            setTimeout(function() { try { e.target.unMute(); applyHighQuality(); if (e.target.getPlayerState() !== 1) e.target.playVideo(); reportDurationIfReady(); } catch(err) {} }, 750);
                            setTimeout(applyHighQuality, 1500);
                            setTimeout(applyHighQuality, 3000);
                            // Detect unstarted/blocked video (age-gate or sign-in wall): if still unstarted (-1) after 2.5s
                            var _readyVideoId = currentVideoId;
                            setTimeout(function() {
                                try {
                                    if (_fallbackFired) return; // onError already handled it
                                    var state = e.target.getPlayerState();
                                    // state -1=unstarted means age restriction or sign-in wall blocking.
                                    // 1=playing, 2=paused, 3=buffering, 5=cued are all OK.
                                    if (state === -1 && _readyVideoId && window.chrome && window.chrome.webview) {
                                        _fallbackFired = true;
                                        console.warn('[Vixz] Player stuck unstarted at 2.5s — age restriction or sign-in wall detected for', _readyVideoId);
                                        window.chrome.webview.postMessage('PLAYER_UNSTARTED:' + _readyVideoId);
                                    }
                                } catch(err) {}
                            }, 2500);
                        },
                        'onStateChange': onPlayerStateChange,
                        'onPlaybackQualityChange': function(e) {
                            if (window.chrome && window.chrome.webview) {
                                window.chrome.webview.postMessage('QUALITY:' + (e.data || ''));
                            }
                        },
                        'onError': function(e) {
                            if (_fallbackFired) return; // prevent looping
                            _fallbackFired = true;
                            console.warn('[Vixz Player] YT.Player error code:', e.data);
                            if (window.chrome && window.chrome.webview) {
                                window.chrome.webview.postMessage('PLAYER_ERROR:' + e.data);
                                window.chrome.webview.postMessage('PLAYER_STREAM_FALLBACK:' + (currentVideoId || ''));
                            }
                        }
                    }
                });
            } catch(e) {
                console.error('[Vixz Player] YT.Player init exception:', e);
                fallbackToDirectIframe(currentVideoId, startSec);
            }
        }

        function fallbackToDirectIframe(vid, sec) {
            if (_fallbackFired) return;
            _fallbackFired = true;
            if (window.chrome && window.chrome.webview) {
                window.chrome.webview.postMessage('PLAYER_STREAM_FALLBACK:' + (vid || currentVideoId || ''));
            }
        }

        // F12 key listener to open DevTools from within player iframe/page
        window.addEventListener('keydown', function(e) {
            if (e.key === 'F12' || e.keyCode === 123) {
                if (window.chrome && window.chrome.webview) {
                    window.chrome.webview.postMessage('OPEN_DEVTOOLS');
                }
            }
        });

        // Safe timeout: if API doesn't initialize player within 4s, fallback
        setTimeout(function() {
            if (!player && currentVideoId && !isLocalMode) {
                console.warn('[Vixz Player] YouTube iframe API timed out - activating fallback');
                fallbackToDirectIframe(currentVideoId, startSec);
            }
        }, 4000);




        function onPlayerStateChange(event) {
            if (event.data === 1 || event.data === 2 || event.data === 5) {
                reportDurationIfReady();
            }
            if (event.data === 1) { // Playing
                if (window.chrome && window.chrome.webview) {
                    window.chrome.webview.postMessage('PLAY_STATE:1');
                }
                applyHighQuality();
                setTimeout(applyHighQuality, 400);
                try {
                    if (player && typeof player.getPlaybackQuality === 'function') {
                        var q = player.getPlaybackQuality();
                        if (window.chrome && window.chrome.webview) {
                            window.chrome.webview.postMessage('QUALITY:' + q);
                        }
                    }
                } catch(e) {}
            }
            if (event.data === 2) { // Paused
                if (window.chrome && window.chrome.webview) {
                    window.chrome.webview.postMessage('PLAY_STATE:0');
                }
            }
            if (event.data === 0) { // Ended
                if (window.chrome && window.chrome.webview) {
                    window.chrome.webview.postMessage('VIDEO_ENDED');
                }
            }
        }

        // Notify WPF host of mouse movement over the WebView2 canvas (throttled)
        var _lastMouseReport = 0;
        document.addEventListener('mousemove', function() {
            var now = Date.now();
            if (now - _lastMouseReport > 400) {
                _lastMouseReport = now;
                if (window.chrome && window.chrome.webview) {
                    window.chrome.webview.postMessage('USER_ACTIVITY');
                }
            }
        }, { passive: true });

        var isLocalMode = false;
        var localVideoElement = null;

        function getLocalVideo() {
            if (!localVideoElement) {
                localVideoElement = document.getElementById('local-video-player');
            }
            return localVideoElement;
        }

        function loadLocalVideo(mediaUrl, seekTime, videoId) {
            isLocalMode = true;
            _lastReportedDur = 0;
            if (videoId) currentVideoId = videoId;
            var targetSec = parseFloat(seekTime || '0') || 0;

            // Pause and hide remote YouTube iframe
            try {
                if (player && typeof player.pauseVideo === 'function') player.pauseVideo();
            } catch(e) {}
            var playerDiv = document.getElementById('player');
            if (playerDiv) playerDiv.style.display = 'none';

            var vid = getLocalVideo();
            if (!vid) {
                vid = document.createElement('video');
                vid.id = 'local-video-player';
                vid.style.position = 'absolute';
                vid.style.top = '0';
                vid.style.left = '0';
                vid.style.width = '100%';
                vid.style.height = '100%';
                vid.style.objectFit = 'contain';
                vid.style.backgroundColor = '#000';
                vid.style.zIndex = '999';
                vid.style.cursor = 'pointer';
                vid.controls = false;
                vid.autoplay = true;

                vid.addEventListener('click', function() {
                    togglePlay();
                });

                vid.addEventListener('loadedmetadata', function() {
                    if (window.chrome && window.chrome.webview && vid.duration > 0) {
                        _lastReportedDur = vid.duration;
                        window.chrome.webview.postMessage('DUR:' + vid.duration.toFixed(1));
                    }
                });

                vid.addEventListener('timeupdate', function() {
                    if (window.chrome && window.chrome.webview && currentVideoId) {
                        window.chrome.webview.postMessage('POS:' + currentVideoId + ':' + vid.currentTime.toFixed(1));
                        if (vid.duration > 0 && Math.abs(vid.duration - _lastReportedDur) > 0.4) {
                            _lastReportedDur = vid.duration;
                            window.chrome.webview.postMessage('DUR:' + vid.duration.toFixed(1));
                        }
                    }
                });

                vid.addEventListener('ended', function() {
                    if (window.chrome && window.chrome.webview) {
                        window.chrome.webview.postMessage('VIDEO_ENDED');
                    }
                });

                vid.addEventListener('play', function() {
                    if (window.chrome && window.chrome.webview) {
                        window.chrome.webview.postMessage('PLAY_STATE:1');
                        window.chrome.webview.postMessage('QUALITY:Offline MP4');
                    }
                });

                vid.addEventListener('pause', function() {
                    if (!vid.ended && window.chrome && window.chrome.webview) {
                        window.chrome.webview.postMessage('PLAY_STATE:0');
                    }
                });

                document.body.appendChild(vid);
                localVideoElement = vid;
            }

            vid.style.display = 'block';
            vid.src = mediaUrl;
            if (targetSec > 0) {
                vid.currentTime = targetSec;
            }
            vid.play().catch(function(e) { console.log('Autoplay error', e); });
            if (window.chrome && window.chrome.webview) {
                window.chrome.webview.postMessage('QUALITY:Offline MP4');
            }
        }

        function loadVideo(vid, seekTime, quality) {
            currentVideoId = vid;
            _fallbackFired = false; // reset for each new video load
            _lastReportedDur = 0;
            if (quality) preferredQuality = quality;
            var targetSec = parseFloat(seekTime || '0') || 0;

            if (isLocalMode) {
                isLocalMode = false;
                var lvid = getLocalVideo();
";
    }
}
