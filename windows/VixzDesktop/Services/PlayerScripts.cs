namespace VixzDesktop.Services
{
    public static class PlayerScripts
    {
            public const string WatchPageCleanerScript = @"
    (function() {
        if (typeof window._vixzUserPaused === 'undefined') window._vixzUserPaused = false;
        if (typeof window._vixzInitialPlayDone === 'undefined') window._vixzInitialPlayDone = false;

        function getVid() {
            try {
                return new URLSearchParams(window.location.search).get('v') || '';
            } catch(e) { return ''; }
        }

        function postMsg(m) {
            try {
                if (window.chrome && window.chrome.webview) {
                    window.chrome.webview.postMessage(m);
                }
            } catch(e) {}
        }

        function cleanWatchPage() {
            if (!document.getElementById('vixz-watch-cleaner-style')) {
                var style = document.createElement('style');
                style.id = 'vixz-watch-cleaner-style';
                style.innerHTML = `
                    header, #masthead-container, ytd-masthead, #masthead,
                    #below, #secondary, #related, #comments, #chat, #chat-container,
                    .ytp-chrome-top, .ytp-chrome-bottom, .ytp-gradient-bottom, .ytp-bezel,
                    .ytp-bezel-text-wrapper, .ytp-watermark, .ytp-youtube-button, .ytp-pause-overlay,
                    ytd-banner-promo-renderer, ytd-merch-shelf-renderer,
                    tp-yt-app-drawer, #guide-wrapper, ytd-miniplayer,
                    #cinematics, #ticket-shelf,
                    .video-ads, .ytp-ad-module, .ytp-ad-player-overlay, .ytp-ad-player-overlay-layout,
                    .ytp-ad-image-overlay, .ytp-ad-text, .ytp-ad-action-interstitial,
                    .ytp-ad-overlay-container, ytd-ad-slot-renderer, ytd-in-feed-ad-layout-renderer,
                    ytd-promoted-video-renderer, ytd-compact-promoted-video-renderer,
                    ytd-player-legacy-desktop-watch-ads-renderer, .ytp-ad-preview-container,
                    .ytp-ad-message-container, .ad-container, .ad-div {
                        display: none !important;
                    }
                    html, body {
                        margin: 0 !important;
                        padding: 0 !important;
                        overflow: hidden !important;
                        background: #000 !important;
                        width: 100vw !important;
                        height: 100vh !important;
                    }
                    #content, ytd-watch-flexy, #page-manager, #columns, #primary, #primary-inner,
                    #player-theater-container, #full-bleed-container, #player-container, #player-container-outer,
                    #ytd-player, #movie_player, .html5-video-player, video {
                        position: fixed !important;
                        top: 0 !important;
                        left: 0 !important;
                        width: 100vw !important;
                        height: 100vh !important;
                        max-width: 100vw !important;
                        max-height: 100vh !important;
                        z-index: 2147483640 !important;
                        object-fit: contain !important;
                        background: #000 !important;
                        margin: 0 !important;
                        padding: 0 !important;
                    }
                `;
                document.head.appendChild(style);
            }
    
            function skipVideoAds() {
                var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                var isAd = false;
                if (player) {
                    isAd = player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting');
                }
                if (!isAd && document.querySelector('.ad-showing, .ad-interrupting, .ytp-ad-player-overlay, .video-ads .ytp-ad-text')) {
                    isAd = true;
                }
    
                var skipSelectors = [
                    '.ytp-ad-skip-button',
                    '.ytp-ad-skip-button-modern',
                    '.ytp-skip-ad-button',
                    '.ytp-ad-skip-button-container button',
                    'button[id^=""skip-button:""]',
                    '.ytp-ad-overlay-close-button',
                    'button.ytp-ad-skip-button-modern',
                    '.ytp-skip-ad-button__text',
                    '.ytp-ad-survey-answer'
                ];
                for (var s = 0; s < skipSelectors.length; s++) {
                    var btns = document.querySelectorAll(skipSelectors[s]);
                    for (var b = 0; b < btns.length; b++) {
                        try { btns[b].click(); } catch(e) {}
                    }
                }
    
                var adVid = document.querySelector('video');
                if (isAd && adVid) {
                    try {
                        adVid.muted = true;
                        adVid.playbackRate = 16.0;
                        if (isFinite(adVid.duration) && adVid.duration > 0) {
                            adVid.currentTime = adVid.duration - 0.1;
                        }
                    } catch(e) {}
                } else if (!isAd && adVid && adVid.playbackRate > 2.0) {
                    try {
                        adVid.playbackRate = 1.0;
                        adVid.muted = false;
                    } catch(e) {}
                }
            }
    
            var v = document.querySelector('video');
            if (v) {
                v.muted = false;
                if (v.paused && !window._vixzUserPaused && !window._vixzInitialPlayDone) {
                    window._vixzInitialPlayDone = true;
                    try { v.play(); } catch(e) {}
                }
                if (!v._vixzHooked) {
                    v._vixzHooked = true;
                    v.addEventListener('loadedmetadata', function() {
                        if (isFinite(v.duration) && v.duration > 0) {
                            postMsg('DUR:' + v.duration.toFixed(1));
                        }
                    });
                    v.addEventListener('durationchange', function() {
                        if (isFinite(v.duration) && v.duration > 0) {
                            postMsg('DUR:' + v.duration.toFixed(1));
                        }
                    });
                    v.addEventListener('play', function() {
                        window._vixzUserPaused = false;
                        window._vixzInitialPlayDone = true;
                        postMsg('PLAY_STATE:1');
                    });
                    v.addEventListener('playing', function() {
                        window._vixzUserPaused = false;
                        window._vixzInitialPlayDone = true;
                        postMsg('PLAY_STATE:1');
                    });
                    v.addEventListener('pause', function() {
                        if (!v.ended) {
                            window._vixzUserPaused = true;
                            postMsg('PLAY_STATE:0');
                        }
                    });
                    v.addEventListener('ended', function() {
                        postMsg('VIDEO_ENDED');
                    });
                    v.addEventListener('timeupdate', function() {
                        skipVideoAds();
                        var vid = getVid();
                        if (isFinite(v.duration) && v.duration > 0) {
                            postMsg('DUR:' + v.duration.toFixed(1));
                        }
                        if (vid) {
                            postMsg('POS:' + vid + ':' + v.currentTime.toFixed(1));
                        }
                    });
                }
            }

            if (!window._vixzMouseHooked) {
                window._vixzMouseHooked = true;
                var lastMove = 0;
                document.addEventListener('mousemove', function() {
                    var now = Date.now();
                    if (now - lastMove > 400) {
                        lastMove = now;
                        postMsg('USER_ACTIVITY');
                    }
                }, { passive: true });
            }
    
            var playerElem = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
            if (playerElem && !playerElem._vixzAdObserver) {
                playerElem._vixzAdObserver = true;
                try {
                    var obs = new MutationObserver(function() {
                        skipVideoAds();
                    });
                    obs.observe(playerElem, { attributes: true, attributeFilter: ['class'] });
                } catch(e) {}
            }
    
            skipVideoAds();
    
            var confirmBtn = document.querySelector('button[aria-label*=""proceed"" i], button#confirm-button, ytd-button-renderer#confirm-button button');
            if (confirmBtn) {
                try { confirmBtn.click(); } catch(e) {}
            }
        }
    
        window.playVideo = function() {
            window._vixzUserPaused = false;
            window._vixzInitialPlayDone = true;
            var v = document.querySelector('video');
            if (v) { v.muted = false; v.play().catch(function(){}); }
            postMsg('PLAY_STATE:1');
        };
        window.pauseVideo = function() {
            window._vixzUserPaused = true;
            var v = document.querySelector('video');
            if (v) v.pause();
            postMsg('PLAY_STATE:0');
        };
        window.togglePlay = function() {
            var v = document.querySelector('video');
            if (v) {
                if (v.paused) window.playVideo();
                else window.pauseVideo();
            }
        };
        window.seek = function(delta) {
            var v = document.querySelector('video');
            if (v) {
                v.currentTime = Math.max(0, v.currentTime + delta);
            }
        };
        window.seekTo = function(sec) {
            var v = document.querySelector('video');
            if (v) {
                v.currentTime = Math.max(0, sec);
            }
        };
        window.setQuality = function(q) {
            try {
                var mp = document.getElementById('movie_player');
                if (mp && typeof mp.setPlaybackQualityRange === 'function') {
                    mp.setPlaybackQualityRange(q, q);
                }
            } catch(e) {}
        };
        window.toggleMute = function() {
            var v = document.querySelector('video');
            if (v) {
                v.muted = !v.muted;
            }
        };
        window.getCurrentTime = function() {
            var v = document.querySelector('video');
            return v ? v.currentTime : 0;
        };
        window.getDuration = function() {
            var v = document.querySelector('video');
            return (v && isFinite(v.duration) && v.duration > 0) ? v.duration : 0;
        };
    
        cleanWatchPage();
        if (window._vixzWatchTimer) clearInterval(window._vixzWatchTimer);
        window._vixzWatchTimer = setInterval(cleanWatchPage, 250);
    })();
    ";
    }
}
