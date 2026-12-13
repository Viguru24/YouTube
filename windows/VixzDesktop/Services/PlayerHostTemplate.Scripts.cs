namespace VixzDesktop.Services
{
    internal static partial class PlayerHostTemplate
    {
        private const string PlayerScriptsPart = @"
                if (lvid) { lvid.pause(); lvid.style.display = 'none'; lvid.src = ''; }
                var pdiv = document.getElementById('player');
                if (pdiv) pdiv.style.display = 'block';
            }

            if (player && typeof player.loadVideoById === 'function') {
                try {
                    player.loadVideoById({
                        videoId: vid,
                        startSeconds: targetSec,
                        suggestedQuality: preferredQuality
                    });
                    applyHighQuality();
                    setTimeout(applyHighQuality, 400);
                    setTimeout(applyHighQuality, 1200);
                } catch(e) {
                    fallbackToDirectIframe(vid, targetSec);
                }
            } else {
                fallbackToDirectIframe(vid, targetSec);
            }
        }

        function resumeVideo(vid, seekTime, quality) {
            var targetSec = parseFloat(seekTime || '0') || 0;
            if (quality) preferredQuality = quality;
            if (isLocalMode) {
                var lvid = getLocalVideo();
                if (lvid) {
                    lvid.currentTime = targetSec;
                    lvid.play().catch(function(e) {});
                    return;
                }
            }
            if (player && typeof player.seekTo === 'function' && typeof player.playVideo === 'function') {
                if (currentVideoId === vid) {
                    try {
                        player.seekTo(targetSec, true);
                        player.unMute();
                        player.playVideo();
                        applyHighQuality();
                        return;
                    } catch(e) {}
                }
            }
            loadVideo(vid, seekTime, quality);
        }

        function setQuality(quality) {
            preferredQuality = quality || 'hd1080';
            applyHighQuality();
            setTimeout(applyHighQuality, 300);
            if (window.chrome && window.chrome.webview) {
                window.chrome.webview.postMessage('QUALITY:' + preferredQuality);
            }
        }

        function setAmbientGlow(isEnabled, colorHex) {
            try {
                var container = document.getElementById('ambient-glow-container');
                if (!container) return;
                if (isEnabled) {
                    container.style.opacity = '0.9';
                    if (colorHex) {
                        document.documentElement.style.setProperty('--glow-color', colorHex);
                    }
                } else {
                    container.style.opacity = '0.0';
                }
            } catch(e) {}
        }

        var sponsorSegments = [];
        function setSponsorSegments(segs) {
            sponsorSegments = segs || [];
        }

        // High-precision SponsorBlock In-Video Ad Skipper (200ms tick)
        setInterval(() => {
            try {
                if (player && typeof player.getCurrentTime === 'function' && typeof player.getPlayerState === 'function') {
                    if (player.getPlayerState() === 1) { // Playing
                        var cur = player.getCurrentTime();
                        for (var i = 0; i < sponsorSegments.length; i++) {
                            var seg = sponsorSegments[i];
                            if (cur >= seg.start && cur < (seg.end - 0.25)) {
                                player.seekTo(seg.end + 0.1, true);
                                if (window.chrome && window.chrome.webview) {
                                    window.chrome.webview.postMessage('SPONSOR_SKIPPED:' + (seg.category || 'sponsor'));
                                }
                                break;
                            }
                        }
                    }
                }
            } catch(e) {}
        }, 200);

        // Progress memory tracker - sends current position and duration
        setInterval(() => {
            try {
                if (isLocalMode) return;
                if (player && typeof player.getDuration === 'function') {
                    var dur = player.getDuration();
                    if (dur > 0 && Math.abs(dur - _lastReportedDur) > 0.4 && window.chrome && window.chrome.webview) {
                        _lastReportedDur = dur;
                        window.chrome.webview.postMessage('DUR:' + dur.toFixed(1));
                    }
                }
                if (player && typeof player.getCurrentTime === 'function' && typeof player.getPlayerState === 'function') {
                    if (player.getPlayerState() === 1) { // Playing
                        var cur = player.getCurrentTime();
                        if (cur >= 0 && currentVideoId && window.chrome && window.chrome.webview) {
                            window.chrome.webview.postMessage('POS:' + currentVideoId + ':' + cur.toFixed(1));
                        }
                    }
                }
            } catch(e) {}
        }, 500);

        function stopVideo() {
            if (isLocalMode) {
                var vid = getLocalVideo();
                if (vid) { vid.pause(); vid.currentTime = 0; }
                return;
            }
            try {
                if (player && typeof player.stopVideo === 'function') player.stopVideo();
                if (player && typeof player.pauseVideo === 'function') player.pauseVideo();
            } catch(e) {}
        }

        function unMuteVideo() {
            if (isLocalMode) {
                var vid = getLocalVideo();
                if (vid) vid.muted = false;
                return;
            }
            try {
                if (player && typeof player.unMute === 'function') player.unMute();
            } catch(e) {}
        }

        function sendFrameCommand(func, args) {
            try {
                var f = document.getElementById('fallback-yt-frame') || document.querySelector('iframe');
                if (f && f.contentWindow) {
                    f.contentWindow.postMessage(JSON.stringify({
                        event: 'command',
                        func: func,
                        args: args || []
                    }), '*');
                }
            } catch(e) {}
        }

        function pauseVideo() {
            if (isLocalMode) {
                var vid = getLocalVideo();
                if (vid) vid.pause();
                return;
            }
            if (player && typeof player.pauseVideo === 'function') {
                try { player.pauseVideo(); } catch(e) {}
            }
            sendFrameCommand('pauseVideo');
        }

        function playVideo() {
            if (isLocalMode) {
                var vid = getLocalVideo();
                if (vid) { vid.muted = false; vid.play(); }
                return;
            }
            if (player && typeof player.playVideo === 'function') {
                try { player.unMute(); player.playVideo(); } catch(e) {}
            }
            sendFrameCommand('unMute');
            sendFrameCommand('playVideo');
        }

        function togglePlay() {
            if (isLocalMode) {
                var vid = getLocalVideo();
                if (vid) {
                    if (vid.paused) vid.play(); else vid.pause();
                }
                return;
            }
            if (!player || typeof player.getPlayerState !== 'function') return;
            var s = player.getPlayerState();
            if (s === 1) pauseVideo();
            else playVideo();
        }

        function seek(sec) {
            if (isLocalMode) {
                var vid = getLocalVideo();
                if (vid) {
                    var target = Math.max(0, vid.currentTime + sec);
                    vid.currentTime = target;
                    if (window.chrome && window.chrome.webview && currentVideoId) {
                        window.chrome.webview.postMessage('POS:' + currentVideoId + ':' + target.toFixed(1));
                    }
                }
                return;
            }
            if (!player || typeof player.getCurrentTime !== 'function') return;
            var cur = player.getCurrentTime();
            var target = Math.max(0, cur + sec);
            player.seekTo(target, true);
            if (window.chrome && window.chrome.webview && currentVideoId) {
                window.chrome.webview.postMessage('POS:' + currentVideoId + ':' + target.toFixed(1));
            }
        }

        function seekTo(sec) {
            var target = Math.max(0, sec);
            if (isLocalMode) {
                var vid = getLocalVideo();
                if (vid) {
                    vid.currentTime = target;
                    if (window.chrome && window.chrome.webview && currentVideoId) {
                        window.chrome.webview.postMessage('POS:' + currentVideoId + ':' + target.toFixed(1));
                    }
                }
                return;
            }
            if (!player || typeof player.seekTo !== 'function') return;
            player.seekTo(target, true);
            if (window.chrome && window.chrome.webview && currentVideoId) {
                window.chrome.webview.postMessage('POS:' + currentVideoId + ':' + target.toFixed(1));
            }
        }

        function toggleMute() {
            if (isLocalMode) {
                var vid = getLocalVideo();
                if (vid) vid.muted = !vid.muted;
                return;
            }
            if (!player || typeof player.isMuted !== 'function') return;
            if (player.isMuted()) player.unMute();
            else player.mute();
        }

        function getCurrentTime() {
            if (isLocalMode) {
                var vid = getLocalVideo();
                return vid ? vid.currentTime : 0;
            }
            if (!player || typeof player.getCurrentTime !== 'function') return 0;
            return player.getCurrentTime() || 0;
        }

        function getDuration() {
            if (isLocalMode) {
                var vid = getLocalVideo();
                return (vid && vid.duration > 0) ? vid.duration : 0;
            }
            if (!player || typeof player.getDuration !== 'function') return 0;
            return player.getDuration() || 0;
        }

        async function fetchTranscript(vid) {
            try {
                var targetId = vid || currentVideoId;
                if (!targetId) return '';

                function extractCaptions(evts) {
                    var t = '';
                    for (var i = 0; i < evts.length; i++) {
                        var ev = evts[i];
                        if (ev.segs) for (var j = 0; j < ev.segs.length; j++) {
                            var s = ev.segs[j].utf8;
                            if (s && s !== '\n') t += s + ' ';
                        }
                    }
                    return t.trim();
                }

                async function fetchCapUrl(baseUrl) {
                    var r = await fetch(baseUrl + '&fmt=json3', {credentials:'include'});
                    var j = await r.json();
                    return j && j.events ? extractCaptions(j.events) : '';
                }

                function pickEnTrack(tracks) {
                    return tracks.find(function(t){return t.languageCode&&t.languageCode.indexOf('en')===0;}) || tracks[0];
                }

                // Strategy 1: Innertube WEB player API (sends YouTube session cookies from WebView2)
                try {
                    var pr = await fetch('https://www.youtube.com/youtubei/v1/player', {
                        method: 'POST',
                        headers: {'Content-Type':'application/json','X-YouTube-Client-Name':'1','X-YouTube-Client-Version':'2.20240101.00.00'},
                        credentials: 'include',
                        body: JSON.stringify({context:{client:{clientName:'WEB',clientVersion:'2.20240101.00.00',hl:'en',gl:'US'}},videoId:targetId})
                    });
                    var pd = await pr.json();
                    var ct1 = pd&&pd.captions&&pd.captions.playerCaptionsTracklistRenderer&&pd.captions.playerCaptionsTracklistRenderer.captionTracks;
                    if (ct1 && ct1.length > 0) {
                        var t1 = await fetchCapUrl(pickEnTrack(ct1).baseUrl);
                        if (t1.length > 80) return t1;
                    }
                } catch(e1) {}

                // Strategy 2: Parse ytInitialPlayerResponse from watch page HTML (with auth cookies)
                try {
                    var res = await fetch('https://www.youtube.com/watch?v=' + targetId + '&hl=en', {credentials:'include'});
                    var html = await res.text();

                    // Brace-count parse of ytInitialPlayerResponse
                    var iprIdx = html.indexOf('ytInitialPlayerResponse');
                    if (iprIdx !== -1) {
                        var bStart = html.indexOf('{', iprIdx);
                        if (bStart !== -1) {
                            var depth = 0, bEnd = bStart;
                            for (var ci = bStart; ci < Math.min(bStart + 800000, html.length); ci++) {
                                if (html[ci] === '{') depth++; else if (html[ci] === '}') { depth--; if (depth === 0) { bEnd = ci; break; } }
                            }
                            try {
                                var ipr = JSON.parse(html.substring(bStart, bEnd + 1));
                                var ct2 = ipr&&ipr.captions&&ipr.captions.playerCaptionsTracklistRenderer&&ipr.captions.playerCaptionsTracklistRenderer.captionTracks;
                                if (ct2 && ct2.length > 0) {
                                    var t2 = await fetchCapUrl(pickEnTrack(ct2).baseUrl);
                                    if (t2.length > 80) return t2;
                                }
                            } catch(pe) {}
                        }
                    }

                    // Strategy 3: Bracket-count extraction of captionTracks array
                    var ctIdx = html.indexOf('""captionTracks""');
                    if (ctIdx !== -1) {
                        var aStart = html.indexOf('[', ctIdx);
                        if (aStart !== -1) {
                            var ad = 0, aEnd = aStart;
                            for (var ci2 = aStart; ci2 < Math.min(aStart + 80000, html.length); ci2++) {
                                if (html[ci2] === '[') ad++; else if (html[ci2] === ']') { ad--; if (ad === 0) { aEnd = ci2; break; } }
                            }
                            try {
                                var ct3 = JSON.parse(html.substring(aStart, aEnd + 1));
                                if (ct3 && ct3.length > 0) {
                                    var enT3 = ct3.find(function(t){return t.languageCode==='en'||(t.vssId&&t.vssId.indexOf('en')!==-1);}) || ct3[0];
                                    if (enT3 && enT3.baseUrl) {
                                        var t3 = await fetchCapUrl(enT3.baseUrl);
                                        if (t3.length > 80) return t3;
                                    }
                                }
                            } catch(pe3) {}
                        }
                    }
                } catch(e2) {}

                return '';
            } catch (e) {
                return '';
            }
        }

    </script>
</body>
</html>";
    }
}
