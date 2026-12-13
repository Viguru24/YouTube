using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Microsoft.Web.WebView2.Core;
using Newtonsoft.Json.Linq;
using VixzDesktop.Models;
using VixzDesktop.Services;

namespace VixzDesktop
{
    public partial class MainWindow : Window
    {
        #region Video Player

        private async void VideoCard_MouseDown(object sender, MouseButtonEventArgs e)
        {
            if (e.ChangedButton != MouseButton.Left) return;

            // Prevent video playback if click originated from interactive child buttons (Like, Dislike, Delete, etc.)
            if (e.OriginalSource is DependencyObject dep)
            {
                DependencyObject? current = dep;
                while (current != null && current != sender)
                {
                    if (current is Button)
                    {
                        return;
                    }
                    current = VisualTreeHelper.GetParent(current);
                }
            }

            if (sender is FrameworkElement elem && elem.DataContext is VideoItem video)
            {
                if (video.DurationText.Contains("Playlist") || video.Id.StartsWith("PL") || video.Id.StartsWith("OLAK5uy_"))
                {
                    await LoadPlaylistFeedAsync(video.Id, video.Title);
                    return;
                }
                _currentVideoIndex = _currentFeed.IndexOf(video);
                await PlayVideoAsync(video);
            }
        }

        private async Task PlayLocalVideoInWebViewAsync(string filePath, string videoId, double startSec = 0)
        {
            if (VideoWebView.CoreWebView2 == null)
            {
                await InitializeWebViewAsync();
            }

            var dir = System.IO.Path.GetDirectoryName(filePath);
            var fileName = System.IO.Path.GetFileName(filePath);
            if (!string.IsNullOrEmpty(dir) && System.IO.Directory.Exists(dir))
            {
                try
                {
                    VideoWebView.CoreWebView2?.SetVirtualHostNameToFolderMapping(
                        "downloads.vixz",
                        dir,
                        Microsoft.Web.WebView2.Core.CoreWebView2HostResourceAccessKind.Allow
                    );
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine($"[WebView2] Host mapping error: {ex.Message}");
                }
            }

            var currentSrc = VideoWebView.Source?.ToString() ?? "";
            if (!currentSrc.Contains("vixz.app/player.html"))
            {
                VideoWebView.CoreWebView2?.Navigate("https://vixz.app/player.html");
                for (int i = 0; i < 20; i++)
                {
                    await Task.Delay(100);
                    var ready = await VideoWebView.ExecuteScriptAsync("document.readyState");
                    if (ready != null && ready.Contains("complete")) break;
                }
            }

            var mediaUrl = $"https://downloads.vixz/{Uri.EscapeDataString(fileName)}";
            await VideoWebView.ExecuteScriptAsync($"loadLocalVideo('{mediaUrl}', {startSec.ToString(System.Globalization.CultureInfo.InvariantCulture)}, '{videoId}')");
            UpdateQualityButtonText("Offline MP4");
        }

        public async Task PlayDirectWatchPageAsync(string videoId, double startSec)
        {
            if (VideoWebView.CoreWebView2 == null)
            {
                await InitializeWebViewAsync();
            }

            _isDirectWatchMode = true;
            _knownDirectWatchVideos.Add(videoId);

            FeedView.Visibility = Visibility.Collapsed;
            PlayerView.Visibility = Visibility.Visible;
            SetPlayerPausedState(false);

            ShowToast("🛡️ Restriction bypassed: Playing stream");

            var secInt = Math.Max(0, (int)startSec);
            var targetUrl = $"https://www.youtube.com/watch?v={videoId}" + (secInt > 3 ? $"&t={secInt}" : "");
            VideoWebView.CoreWebView2?.Navigate(targetUrl);
        }

        private async Task PlayVideoAsync(VideoItem video, double? resumePos = null)
        {
            SpeechService.Instance.StopSpeaking();
            // Check if this is a local downloaded file
            string? localFilePath = null;
            try
            {
                if (!string.IsNullOrWhiteSpace(video.LocalFilePath) && System.IO.File.Exists(video.LocalFilePath))
                {
                    localFilePath = video.LocalFilePath;
                }
                else
                {
                    var savedDl = StorageService.Settings.Downloads.FirstOrDefault(d => d.Id.Equals(video.Id, StringComparison.OrdinalIgnoreCase));
                    if (savedDl != null && !string.IsNullOrWhiteSpace(savedDl.LocalFilePath) && System.IO.File.Exists(savedDl.LocalFilePath))
                    {
                        localFilePath = savedDl.LocalFilePath;
                    }
                }

                if (string.IsNullOrWhiteSpace(localFilePath))
                {
                    var folder = DownloadService.GetDownloadsFolder();
                    if (System.IO.Directory.Exists(folder))
                    {
                        var matchingFiles = System.IO.Directory.GetFiles(folder, $"*{video.Id}*.*")
                            .Where(f => f.EndsWith(".mp4", StringComparison.OrdinalIgnoreCase) ||
                                        f.EndsWith(".m4a", StringComparison.OrdinalIgnoreCase) ||
                                        f.EndsWith(".mp3", StringComparison.OrdinalIgnoreCase) ||
                                        f.EndsWith(".webm", StringComparison.OrdinalIgnoreCase) ||
                                        f.EndsWith(".mkv", StringComparison.OrdinalIgnoreCase))
                            .ToArray();
                        if (matchingFiles.Length > 0 && System.IO.File.Exists(matchingFiles[0]))
                        {
                            localFilePath = matchingFiles[0];
                        }
                    }
                }
            }
            catch { }

            _currentVideo = video;
            StorageService.AddHistory(video);

            // Update feed items
            if (FeedTitleText?.Text == "📜 Watch History")
            {
                // Move video to top of current Watch History feed
                _rawUnfilteredFeed?.RemoveAll(v => v.Id == video.Id);
                _rawUnfilteredFeed?.Insert(0, video);
                RemoveFeedItem(video.Id);
                _currentFeed.Insert(0, video);
            }
            else if (FeedTitleText?.Text != "💾 Downloaded Videos & Audio" && (FeedTitleText == null || !FeedTitleText.Text.StartsWith("📺")) && (FeedTitleText == null || !FeedTitleText.Text.StartsWith("📋")))
            {
                // Drop the video from the discovery/recommendation feed smoothly
                _rawUnfilteredFeed?.RemoveAll(v => v.Id == video.Id);
                RemoveFeedItem(video.Id);
            }

            CurrentVideoTitle.Text = video.Title;
            CurrentVideoChannel.Text = video.ChannelTitle;
            CurrentVideoDate.Text = !string.IsNullOrWhiteSpace(video.DisplayTimestamp) ? $" • {video.DisplayTimestamp}" : (!string.IsNullOrWhiteSpace(video.UploadDateText) ? $" • {video.UploadDateText}" : "");
            CurrentVideoViews.Text = !string.IsNullOrWhiteSpace(video.DisplayViews) ? $" • {video.DisplayViews}" : "";
            UpdateSubscribeToggleBtn();

            // If date is missing, fetch full details asynchronously
            if (string.IsNullOrWhiteSpace(video.UploadDateText))
            {
                _ = Task.Run(async () =>
                {
                    var details = await YouTubeService.GetVideoDetailsAsync(video.Id);
                    if (details != null && !string.IsNullOrWhiteSpace(details.UploadDateText))
                    {
                        Dispatcher.Invoke(() =>
                        {
                            if (_currentVideo?.Id == video.Id)
                            {
                                video.UploadDateText = details.UploadDateText;
                                CurrentVideoDate.Text = $" • {video.DisplayTimestamp}";
                                if (!string.IsNullOrWhiteSpace(details.ViewCountText))
                                {
                                    video.ViewCountText = details.ViewCountText;
                                    CurrentVideoViews.Text = $" • {video.DisplayViews}";
                                }
                            }
                        });
                    }
                });
            }

            var isDisliked = StorageService.IsDisliked(video.Id);
            ThumbsUpBtn.Foreground = video.IsFavorite ? (System.Windows.Media.Brush)FindResource("AccentGold") : System.Windows.Media.Brushes.White;
            ThumbsDownBtn.Foreground = isDisliked ? (System.Windows.Media.Brush)FindResource("AccentRed") : System.Windows.Media.Brushes.White;
            FavBtn.Foreground = video.IsFavorite ? (System.Windows.Media.Brush)FindResource("AccentGold") : System.Windows.Media.Brushes.White;
            WatchLaterBtn.Foreground = video.IsWatchLater ? (System.Windows.Media.Brush)FindResource("AccentRed") : System.Windows.Media.Brushes.White;

            FeedView.Visibility = Visibility.Collapsed;
            PlayerView.Visibility = Visibility.Visible;
            UpdateAmbientGlowFromVideo(video);
            SetPlayerPausedState(false);

            if (VideoWebView.CoreWebView2 == null)
            {
                await InitializeWebViewAsync();
            }

            if (VideoWebView.CoreWebView2 != null)
            {
                VideoWebView.CoreWebView2.IsMuted = false;
            }

            var savedPos = resumePos ?? StorageService.GetPlaybackPosition(video.Id);

            // Reset player timeline & scrubber
            _currentVideoDuration = video.Duration?.TotalSeconds ?? ParseDurationTextSeconds(video.DurationText);
            _currentVideoPosition = savedPos;
            _seekIgnoreUntilUtc = DateTime.MinValue;
            if (PlayerDurationText != null) PlayerDurationText.Text = _currentVideoDuration > 0 ? FormatSeconds(_currentVideoDuration) : "0:00";
            if (PlayerCurrentTimeText != null) PlayerCurrentTimeText.Text = FormatSeconds(savedPos);
            UpdateScrubberVisual(_currentVideoDuration > 0 ? (savedPos / _currentVideoDuration) * 100.0 : 0.0);
            _ = RefreshDownloadLibraryIndicatorAsync(video);

            // Reset Binge mode overlay
            _isBingeCardDismissedForCurrentVideo = false;
            _bingeTimer?.Stop();
            if (NextEpisodeCard != null) NextEpisodeCard.Visibility = Visibility.Collapsed;

            // Load SponsorBlock segments in background
            _activeSponsorSegments = await SponsorBlockService.GetSegmentsAsync(video.Id);
            RenderSponsorBlockSegments(SponsorBlockCanvas?.ActualWidth ?? 0);

            // Reset transcript state
            _allTranscriptCues.Clear();
            _filteredTranscriptCues.Clear();
            _currentActiveCue = null;
            if (TranscriptDrawer != null && TranscriptDrawer.Visibility == Visibility.Visible)
            {
                _ = LoadTranscriptForCurrentVideoAsync();
            }

            if (savedPos > 3)
            {
                var ts = TimeSpan.FromSeconds(savedPos);
                var timeFormatted = ts.Hours > 0 ? $"{ts.Hours}:{ts.Minutes:D2}:{ts.Seconds:D2}" : $"{ts.Minutes:D2}:{ts.Seconds:D2}";
                ShowToast($"▶ Resuming from {timeFormatted}");
            }

            if (!string.IsNullOrWhiteSpace(localFilePath))
            {
                video.LocalFilePath = localFilePath;
                video.IsDownloaded = true;
                _isDirectWatchMode = false;
                await PlayLocalVideoInWebViewAsync(localFilePath, video.Id, savedPos);
                ShowToast($"⚡ Playing offline download: {video.Title}");
                return;
            }

            if (_knownDirectWatchVideos.Contains(video.Id))
            {
                await PlayDirectWatchPageAsync(video.Id, savedPos);
                return;
            }

            _isDirectWatchMode = false;

            var prefQuality = StorageService.Settings.PreferredQuality ?? "hd1080";

            // If Jev is enabled, dynamically arbitrate optimal quality based on player viewport size
            if (JevService.IsConfiguredAndEnabled)
            {
                try
                {
                    var w = (int)Math.Max(ActualWidth, 640);
                    var h = (int)Math.Max(ActualHeight, 360);
                    var available = new List<string> { "hd1080", "hd720", "large", "medium" };
                    var jevQuality = await JevService.DecideOptimalQualityAsync(w, h, prefQuality, available);
                    if (!string.IsNullOrEmpty(jevQuality))
                    {
                        prefQuality = jevQuality;
                    }
                }
                catch { }
            }

            UpdateQualityButtonText(prefQuality);

            var currentSrc = VideoWebView.Source?.ToString() ?? "";
            var targetUrl = $"https://vixz.app/player.html?v={video.Id}&t={savedPos.ToString(System.Globalization.CultureInfo.InvariantCulture)}&vq={prefQuality}";
            if (currentSrc.Contains("vixz.app/player.html"))
            {
                var canLoad = await VideoWebView.ExecuteScriptAsync("typeof window.loadVideo === 'function'");
                if (canLoad == "true")
                {
                    await VideoWebView.ExecuteScriptAsync($"loadVideo('{video.Id}', {savedPos.ToString(System.Globalization.CultureInfo.InvariantCulture)}, '{prefQuality}')");
                }
                else
                {
                    VideoWebView.CoreWebView2?.Navigate(targetUrl);
                }
            }
            else
            {
                VideoWebView.CoreWebView2?.Navigate(targetUrl);
            }

            // Inject SponsorBlock segments directly into player engine
            if (_activeSponsorSegments != null && _activeSponsorSegments.Count > 0)
            {
                var segsList = _activeSponsorSegments.Select(s => new { start = s.StartTime, end = s.EndTime, category = s.Category }).ToList();
                var json = Newtonsoft.Json.JsonConvert.SerializeObject(segsList);
                await VideoWebView.ExecuteScriptAsync($"setSponsorSegments({json})");
            }
            else
            {
                await VideoWebView.ExecuteScriptAsync("setSponsorSegments([])");
            }

            // Start SponsorBlock monitor
            StartSponsorBlockMonitor();
        }

        private async void PlayPauseBtn_Click(object sender, RoutedEventArgs e)
        {
            await VideoWebView.ExecuteScriptAsync("togglePlay();");
        }

        private async void SeekMinus10_Click(object sender, RoutedEventArgs e)
        {
            await VideoWebView.ExecuteScriptAsync("seek(-10);");
            ShowToast("⏪ -10s");
        }

        private async void SeekMinus5_Click(object sender, RoutedEventArgs e)
        {
            await VideoWebView.ExecuteScriptAsync("seek(-5);");
            ShowToast("⏪ -5s");
        }

        private async void SeekPlus5_Click(object sender, RoutedEventArgs e)
        {
            await VideoWebView.ExecuteScriptAsync("seek(5);");
            ShowToast("⏩ +5s");
        }

        private async void SeekPlus10_Click(object sender, RoutedEventArgs e)
        {
            await VideoWebView.ExecuteScriptAsync("seek(10);");
            ShowToast("⏩ +10s");
        }

        private async void PopOutPlayer_Click(object sender, RoutedEventArgs e)
        {
            if (_currentVideo == null)
            {
                ShowToast("No video currently loaded");
                return;
            }

            // 1. Synchronously mute main window WebView2 audio stream on line 1 before any async calls
            if (VideoWebView.CoreWebView2 != null)
            {
                VideoWebView.CoreWebView2.IsMuted = true;
            }

            double curSec = 0;
            try
            {
                var timeStr = await VideoWebView.ExecuteScriptAsync("getCurrentTime()");
                double.TryParse(timeStr, System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out curSec);
                await VideoWebView.ExecuteScriptAsync("if (typeof pauseVideo === 'function') pauseVideo(); document.querySelectorAll('video, audio').forEach(m => { m.pause(); m.muted = true; }); if (window.player && typeof window.player.pauseVideo === 'function') window.player.pauseVideo();");
            }
            catch { }

            // Mute Main WebView2 natively at Chromium host level to guarantee 0 duplicate sound
            if (VideoWebView.CoreWebView2 != null)
            {
                VideoWebView.CoreWebView2.IsMuted = true;
            }

            _popOutWindow?.ForceCloseWithoutDocking();
            _popOutWindow = new PopOutPlayerWindow(this, _currentVideo, curSec);

            var workArea = SystemParameters.WorkArea;
            _popOutWindow.Left = workArea.Right - _popOutWindow.Width - 30;
            _popOutWindow.Top = workArea.Bottom - _popOutWindow.Height - 30;

            _popOutWindow.Show();
            SwitchToFeedView();
            ShowToast("⧉ Floating Pop-Out Player Launched (Always on Top)");
        }

        public void ReturnFromPopOut(VideoItem video, double positionSeconds)
        {
            _popOutWindow = null;
            if (WindowState == WindowState.Minimized)
            {
                WindowState = WindowState.Normal;
            }
            Show();
            Activate();
            Topmost = true;
            Topmost = _isAlwaysOnTop;
            Focus();

            if (VideoWebView.CoreWebView2 != null)
            {
                VideoWebView.CoreWebView2.IsMuted = false;
            }
            VideoWebView.Visibility = Visibility.Visible;
            SwitchToPlayerView();
            _ = PlayVideoAsync(video, positionSeconds);
            ShowToast($"⧉ Restored to main player at {TimeSpan.FromSeconds(positionSeconds):mm\\:ss}");
        }

        #endregion
    }
}
