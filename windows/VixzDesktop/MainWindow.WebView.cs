using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using System.Text.RegularExpressions;
using Microsoft.Web.WebView2.Core;
using Newtonsoft.Json.Linq;
using VixzDesktop.Models;
using VixzDesktop.Services;

namespace VixzDesktop
{
    public partial class MainWindow : Window
    {
        private async Task InitializeWebViewAsync()
        {
            try
            {
                var appData = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "VixzDesktop");
                var env = await WebViewManager.GetEnvironmentAsync();
                SharedWebView2Environment = env; // expose for backwards compatibility
                await VideoWebView.EnsureCoreWebView2Async(env);
                _frameTracker.Attach(VideoWebView.CoreWebView2);
                await WebViewManager.MaskWebViewIndicatorsAsync(VideoWebView.CoreWebView2);

                // Enable F12 DevTools and modern desktop capabilities
                VideoWebView.CoreWebView2.Settings.AreDevToolsEnabled = true;
                VideoWebView.CoreWebView2.Settings.IsStatusBarEnabled = false;
                VideoWebView.CoreWebView2.Settings.IsWebMessageEnabled = true;
                VideoWebView.CoreWebView2.Settings.UserAgent = WebViewManager.CommonUserAgent;

                // Inject GDPR/consent cookies so YouTube never shows "Before you continue to YouTube"
                // The sync log shows consent.youtube.com?gl=GB intercepting every navigation in this GB session.
                // SOCS=CAI = "consent accepted, no personalisation". Must be set on both youtube.com and google.com.
                WebViewManager.EnsureConsentCookiesAsync(VideoWebView.CoreWebView2);

                // Map virtual host https://vixz.app to local WebAssets for valid secure origin
                var webAssets = Path.Combine(appData, "WebAssets");
                Directory.CreateDirectory(webAssets);

                var playerHtmlPath = Path.Combine(webAssets, "player.html");
                var htmlContent = PlayerHostTemplate.BuildPlayerHtml();
                File.WriteAllText(playerHtmlPath, htmlContent);

                VideoWebView.CoreWebView2.SetVirtualHostNameToFolderMapping(
                    "vixz.app",
                    webAssets,
                    CoreWebView2HostResourceAccessKind.Allow
                );

                // Intercept and mock ad requests with 200 OK to prevent ERR_CONNECTION_REFUSED
                VideoWebView.CoreWebView2.AddWebResourceRequestedFilter("*", CoreWebView2WebResourceContext.All);

                VideoWebView.CoreWebView2.WebResourceRequested += (s, args) =>
                {
                    try
                    {
                        var uri = args.Request.Uri.ToLowerInvariant();
                        // Only intercept external tracking ad domains, never tamper with youtube.com internal integrity/pagead scripts
                        if (!uri.Contains("youtube.com") && (uri.Contains("doubleclick") || uri.Contains("googleads") || uri.Contains("viewthroughconversion") || uri.Contains("ad_status") || uri.Contains("favicon.ico")))
                        {
                            string origin = "*";
                            try
                            {
                                if (args.Request.Headers.Contains("Origin"))
                                {
                                    origin = args.Request.Headers.GetHeader("Origin");
                                    if (string.IsNullOrWhiteSpace(origin)) origin = "*";
                                }
                            }
                            catch { }

                            string contentType = "text/plain";
                            byte[] bodyBytes = Array.Empty<byte>();

                            if (uri.Contains(".js") || uri.Contains("ad_status"))
                            {
                                contentType = "application/javascript";
                                bodyBytes = System.Text.Encoding.UTF8.GetBytes("/* mock ad script */\nwindow.google_ad_status = 1;\n");
                            }
                            else if (uri.Contains("favicon.ico"))
                            {
                                contentType = "image/x-icon";
                                bodyBytes = new byte[] { 0, 0, 1, 0, 1, 0, 1, 1, 0, 0, 1, 0, 32, 0, 68, 0, 0, 0, 22, 0, 0, 0, 40, 0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 1, 0, 32, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 };
                            }
                            else
                            {
                                contentType = "application/json";
                                bodyBytes = System.Text.Encoding.UTF8.GetBytes("{\"status\":\"ok\",\"id\":\"0\"}");
                            }

                            var headers = $"Content-Type: {contentType}\r\nAccess-Control-Allow-Origin: {origin}\r\nAccess-Control-Allow-Credentials: true\r\nAccess-Control-Allow-Methods: GET, POST, OPTIONS, PUT, DELETE\r\nAccess-Control-Allow-Headers: *";
                            var emptyStream = new MemoryStream(bodyBytes);
                            args.Response = VideoWebView.CoreWebView2.Environment.CreateWebResourceResponse(
                                emptyStream,
                                200,
                                "OK",
                                headers
                            );
                        }
                        else if (uri.Contains("youtube.com"))
                        {
                            try
                            {
                                if (!args.Request.Headers.Contains("Referer") || string.IsNullOrWhiteSpace(args.Request.Headers.GetHeader("Referer")))
                                {
                                    args.Request.Headers.SetHeader("Referer", "https://www.youtube.com/");
                                }
                            }
                            catch { }
                        }
                    }
                    catch { }
                };

                VideoWebView.CoreWebView2.WebMessageReceived += CoreWebView2_WebMessageReceived;
                VideoWebView.PreviewKeyDown += Window_PreviewKeyDown;

                // Intercept 'More videos', external links, and in-player Sign In prompts
                VideoWebView.CoreWebView2.NewWindowRequested += async (s, args) =>
                {
                    args.Handled = true;
                    if (args.Uri.Contains("accounts.google.com") || args.Uri.Contains("/signin") || args.Uri.Contains("ServiceLogin"))
                    {
                        Dispatcher.Invoke(() => OpenSignInWindow_Click(this, new RoutedEventArgs()));
                        return;
                    }

                    // Intercept channel links inside the player → navigate within Vixz
                    var channelHandle = ExtractYouTubeChannelHandle(args.Uri);
                    if (!string.IsNullOrEmpty(channelHandle))
                    {
                        await Dispatcher.InvokeAsync(async () => await NavigateToChannelFeedAsync(channelHandle));
                        return;
                    }

                    var vid = ExtractYouTubeVideoId(args.Uri);
                    if (!string.IsNullOrEmpty(vid))
                    {
                        // If user clicked "Watch on YouTube" on the currently playing/blocked video, open direct watch page inside Vixz
                        if (_currentVideo != null && vid == _currentVideo.Id)
                        {
                            await Dispatcher.InvokeAsync(async () => await PlayDirectWatchPageAsync(vid, 0));
                            return;
                        }

                        var video = await YouTubeService.GetVideoDetailsAsync(vid) ?? new VideoItem
                        {
                            Id = vid,
                            Title = "YouTube Video",
                            ChannelTitle = "YouTube",
                            ThumbnailUrl = $"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"
                        };
                        await PlayVideoAsync(video);
                        return;
                    }

                    // For external informational links (e.g. YouTube Learn More), open in system browser
                    if (args.Uri.StartsWith("http://", StringComparison.OrdinalIgnoreCase) || args.Uri.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                    {
                        try
                        {
                            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                            {
                                FileName = args.Uri,
                                UseShellExecute = true
                            });
                        }
                        catch { }
                    }
                };

                VideoWebView.CoreWebView2.NavigationStarting += async (s, args) =>
                {
                    if (args.Uri.StartsWith("https://vixz.app", StringComparison.OrdinalIgnoreCase))
                    {
                        return;
                    }

                    if (_isDirectWatchMode && args.Uri.Contains("youtube.com/watch"))
                    {
                        var targetVid = ExtractYouTubeVideoId(args.Uri);
                        if (string.IsNullOrEmpty(targetVid) || targetVid == _currentVideo?.Id)
                        {
                            return; // Allow the current direct watch video to load!
                        }
                    }

                    args.Cancel = true;
                    if (args.Uri.Contains("accounts.google.com") || args.Uri.Contains("/signin") || args.Uri.Contains("ServiceLogin"))
                    {
                        Dispatcher.Invoke(() => OpenSignInWindow_Click(this, new RoutedEventArgs()));
                        return;
                    }

                    // Intercept channel links (e.g. clicking channel name/avatar in player)
                    var channelHandle = ExtractYouTubeChannelHandle(args.Uri);
                    if (!string.IsNullOrEmpty(channelHandle))
                    {
                        await Dispatcher.InvokeAsync(async () => await NavigateToChannelFeedAsync(channelHandle));
                        return;
                    }

                    var vid = ExtractYouTubeVideoId(args.Uri);
                    if (!string.IsNullOrEmpty(vid))
                    {
                        if (_currentVideo != null && vid == _currentVideo.Id)
                        {
                            await Dispatcher.InvokeAsync(async () => await PlayDirectWatchPageAsync(vid, 0));
                            return;
                        }

                        var video = await YouTubeService.GetVideoDetailsAsync(vid) ?? new VideoItem
                        {
                            Id = vid,
                            Title = "YouTube Video",
                            ChannelTitle = "YouTube",
                            ThumbnailUrl = $"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"
                        };
                        await PlayVideoAsync(video);
                    }
                    // All other navigations are cancelled (args.Cancel = true above)
                };

                VideoWebView.CoreWebView2.DOMContentLoaded += async (s, args) =>
                {
                    if (_isDirectWatchMode && VideoWebView.Source?.ToString().Contains("youtube.com/watch") == true)
                    {
                        await VideoWebView.ExecuteScriptAsync(WatchPageCleanerScript);
                    }
                };

                VideoWebView.CoreWebView2.NavigationCompleted += async (s, args) =>
                {
                    if (_isDirectWatchMode && VideoWebView.Source?.ToString().Contains("youtube.com/watch") == true)
                    {
                        await VideoWebView.ExecuteScriptAsync(WatchPageCleanerScript);
                    }
                };

                // Sub-frame challenge interceptor — catches YouTube's bot-check / age-gate page
                // when it navigates INSIDE the embed iframe (cross-origin, so JS can't see it).
                // FrameNavigationStarting fires in C# before any content is rendered, giving us
                // a clean opportunity to trigger the stream fallback instead.
                VideoWebView.CoreWebView2.FrameCreated += (s, frameArgs) =>
                {
                    frameArgs.Frame.NavigationStarting += (frameSender, navArgs) =>
                    {
                        try
                        {
                            var uri = navArgs.Uri ?? string.Empty;
                            bool isChallenge =
                                uri.Contains("accounts.google.com") ||
                                uri.Contains("consent.youtube.com") ||
                                uri.Contains("/verify") ||
                                uri.Contains("challenge") ||
                                (uri.Contains("youtube.com") && uri.Contains("signin"));

                            if (isChallenge && _currentVideo != null)
                            {
                                var videoId = _currentVideo.Id;
                                System.Diagnostics.Debug.WriteLine($"[Vixz] Sub-frame challenge detected for {videoId}: {uri}");
                                Dispatcher.InvokeAsync(() =>
                                {
                                    VideoWebView.CoreWebView2?.PostWebMessageAsString($"PLAYER_STREAM_FALLBACK:{videoId}");
                                });
                            }
                        }
                        catch { }
                    };
                };
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"WebView2 init error: {ex.Message}");
            }
        }

        private void CoreWebView2_WebMessageReceived(object? sender, CoreWebView2WebMessageReceivedEventArgs e)
        {
            try
            {
                var msg = e.TryGetWebMessageAsString();
                if (string.IsNullOrEmpty(msg)) return;

                if (msg == "OPEN_DEVTOOLS")
                {
                    Dispatcher.Invoke(() => VideoWebView.CoreWebView2?.OpenDevToolsWindow());
                    return;
                }
                else if (msg.StartsWith("PLAYER_ERROR:"))
                {
                    var errCode = msg.Substring("PLAYER_ERROR:".Length);
                    System.Diagnostics.Debug.WriteLine($"[Vixz] Player error code: {errCode}");
                }
                else if (msg.StartsWith("PLAYER_STREAM_FALLBACK:") || msg.StartsWith("PLAYER_UNSTARTED:"))
                {
                    var vid = msg.StartsWith("PLAYER_STREAM_FALLBACK:") 
                        ? msg.Substring("PLAYER_STREAM_FALLBACK:".Length) 
                        : msg.Substring("PLAYER_UNSTARTED:".Length);
                    System.Diagnostics.Debug.WriteLine($"[Vixz] PLAYER_STREAM_FALLBACK / UNSTARTED triggered for: {vid}");
                    if (!string.IsNullOrEmpty(vid))
                    {
                        _ = Dispatcher.InvokeAsync(async () =>
                        {
                            try
                            {
                                ShowToast("⚙️ Embed restricted — authenticating stream engine…");

                                // 1. Pass current WebView2 session cookies to YouTubeService
                                List<System.Net.Cookie>? netCookies = null;
                                try
                                {
                                    if (VideoWebView?.CoreWebView2 != null)
                                    {
                                        var wvCookies = await VideoWebView.CoreWebView2.CookieManager.GetCookiesAsync("https://www.youtube.com");
                                        netCookies = wvCookies.Select(c => new System.Net.Cookie(c.Name, c.Value, c.Path, c.Domain)).ToList();
                                        YouTubeService.SetAuthCookies(netCookies);
                                    }
                                }
                                catch (Exception exCookie)
                                {
                                    System.Diagnostics.Debug.WriteLine($"[Vixz] Cookie extraction failed: {exCookie.Message}");
                                }

                                // 2. Try stream extraction with authenticated cookies
                                var streamUrl = await YouTubeService.GetStreamUrlAsync(vid, netCookies);
                                if (!string.IsNullOrEmpty(streamUrl))
                                {
                                    var timeStr = VideoWebView != null ? await VideoWebView.ExecuteScriptAsync("getCurrentTime()") : "0";
                                    double.TryParse(timeStr, System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out double curSec);
                                    if (VideoWebView != null)
                                    {
                                        await VideoWebView.ExecuteScriptAsync($"loadLocalVideo({System.Text.Json.JsonSerializer.Serialize(streamUrl)}, {curSec.ToString(System.Globalization.CultureInfo.InvariantCulture)}, {System.Text.Json.JsonSerializer.Serialize(vid)})");
                                    }
                                    ShowToast("🛡️ Restriction bypassed: Playing stream");
                                    return;
                                }

                                // 3. If stream engine cannot extract (YouTube hard age-gate on embeds, or DRM movie like Dune 1984):
                                // Seamlessly switch to First-Party Clean Watch Page Player directly inside Vixz!
                                var curSecStr = VideoWebView != null ? await VideoWebView.ExecuteScriptAsync("getCurrentTime()") : "0";
                                double.TryParse(curSecStr, System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out double currentSec);
                                var secInt = Math.Max(0, (int)currentSec);

                                await PlayDirectWatchPageAsync(vid, secInt);
                            }
                            catch (Exception ex)
                            {
                                System.Diagnostics.Debug.WriteLine($"[Vixz] Stream fallback exception: {ex.Message}");
                                await PlayDirectWatchPageAsync(vid, 0);
                            }
                        });
                    }
                }
                else if (msg.StartsWith("PLAYER_SIGNINWALL:"))
                {
                    // 5-6s timeout detected sign-in wall (session expired, not an embed-disabled video).
                    var vid = msg.Substring("PLAYER_SIGNINWALL:".Length);
                    System.Diagnostics.Debug.WriteLine($"[Vixz] PLAYER_SIGNINWALL detected for: {vid}");
                    _ = Dispatcher.InvokeAsync(() =>
                    {
                        if (StorageService.Settings.UserAccount?.IsSignedIn == true)
                        {
                            // User is already signed in; this is an age restriction or embed block, not a missing login!
                            VideoWebView.CoreWebView2?.PostWebMessageAsString($"PLAYER_STREAM_FALLBACK:{vid}");
                            return;
                        }

                        ShowToast("⚠️ YouTube session expired — please sign in again");
                        var t = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(800) };
                        t.Tick += (ts, te) =>
                        {
                            t.Stop();
                            OpenSignInWindow_Click(this, new RoutedEventArgs());
                        };
                        t.Start();
                    });
                }
                else if (msg == "VIDEO_ENDED")
                {
                    if (StorageService.Settings.IsAutoplayEnabled)
                    {
                        PlayNextVideo();
                    }
                }
                else if (msg.StartsWith("SPONSOR_SKIPPED:"))
                {
                    var cat = msg.Substring("SPONSOR_SKIPPED:".Length);
                    ShowToast($"⏭️ Skipped {cat} (in-video ad)");
                }
                else if (msg.StartsWith("QUALITY:"))
                {
                    var q = msg.Substring("QUALITY:".Length);
                    Dispatcher.Invoke(() => UpdateQualityButtonText(q));
                }
                else if (msg == "DOUBLE_CLICK_VIDEO")
                {
                    Dispatcher.Invoke(() =>
                    {
                        MaximizeToggle();
                    });
                }
                else if (msg == "USER_ACTIVITY")
                {
                    Dispatcher.Invoke(() =>
                    {
                        if (PlayerView.Visibility == Visibility.Visible)
                        {
                            AnimateBottomBar(1.0);
                            _bottomBarHideTimer?.Stop();
                            if (!_isMouseOverBottomBar && !_isPlayerPaused)
                            {
                                _bottomBarHideTimer?.Start();
                            }
                        }
                    });
                }
                else if (msg.StartsWith("PLAY_STATE:"))
                {
                    var isPlaying = msg.EndsWith("1");
                    Dispatcher.Invoke(() => SetPlayerPausedState(!isPlaying));
                }
                else if (msg.StartsWith("DUR:"))
                {
                    if (double.TryParse(msg.Substring(4), System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out double dur))
                    {
                        Dispatcher.Invoke(() => UpdateVideoDuration(dur));
                    }
                }
                else if (msg.StartsWith("POS:"))
                {
                    var parts = msg.Split(':');
                    if (parts.Length == 3 && double.TryParse(parts[2], System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out double pos))
                    {
                        StorageService.SavePlaybackPosition(parts[1], pos);
                        Dispatcher.Invoke(() => UpdatePlaybackTimeline(pos));
                    }
                }
            }
            catch { }
        }

    }
}
