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
        #region Feed & Navigation

        private async Task LoadFeedAsync(string title, Func<Task<List<VideoItem>>> fetcher)
        {
            FeedTitleText.Text = title;
            if (ClearHistoryBtn != null) ClearHistoryBtn.Visibility = Visibility.Collapsed;
            if (ResetAlgorithmBtn != null) ResetAlgorithmBtn.Visibility = Visibility.Visible;
            LoadingSpinner.Visibility = Visibility.Visible;

            try
            {
                _rawUnfilteredFeed = await fetcher();
                ApplyCurrentFilters();
            }
            catch (Exception ex)
            {
                ShowToast($"Error loading feed: {ex.Message}");
            }
            finally
            {
                LoadingSpinner.Visibility = Visibility.Collapsed;
            }
        }

        private void ApplyCurrentFilters()
        {
            if (DateFilterCombo == null || DurationFilterCombo == null || SortByFilterCombo == null || VideoItemsControl == null)
            {
                return;
            }

            if (_rawUnfilteredFeed == null || _rawUnfilteredFeed.Count == 0)
            {
                SetFeedItems(null);
                return;
            }

            var isWatchHistory = FeedTitleText?.Text == "📜 Watch History";
            if (isWatchHistory)
            {
                // In Watch History, preserve chronological watch order (most recent first = index 0)
                // Filter by date or duration if explicitly selected by the user, but do NOT sort by YouTube upload date
                var dateTag = (DateFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();
                var durationTag = (DurationFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();

                // Passing null for sortBy maintains the exact watch-history insertion order
                var list = YouTubeService.ApplyLocalFilters(_rawUnfilteredFeed, dateTag, durationTag, sortBy: null);

                SetFeedItems(list);
                return;
            }

            var dateTagFilter = (DateFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();
            var durationTagFilter = (DurationFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();
            var sortByTag = (SortByFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();

            var filtered = YouTubeService.ApplyLocalFilters(_rawUnfilteredFeed, dateTagFilter, durationTagFilter, sortByTag);

            // On discovery feeds (Home / Subscriptions), hide already-watched videos
            if (_isDiscoveryFeed)
            {
                var watchedIds = new HashSet<string>(
                    StorageService.Settings.WatchHistory.Select(v => v.Id),
                    StringComparer.OrdinalIgnoreCase);
                filtered = filtered.Where(v => !watchedIds.Contains(v.Id)).ToList();
            }

            SetFeedItems(filtered);
        }

        private void FilterOrSort_Changed(object sender, SelectionChangedEventArgs e)
        {
            ApplyCurrentFilters();
        }

        private async void ApplyFiltersBtn_Click(object sender, RoutedEventArgs e)
        {
            var query = SearchBox.Text.Trim();
            if (!string.IsNullOrWhiteSpace(query))
            {
                await PerformSearchWithFiltersAsync();
                return;
            }

            // If we already have a loaded feed (Subscriptions, Home, Channel, etc.), apply filters directly to it!
            if (_rawUnfilteredFeed != null && _rawUnfilteredFeed.Count > 0)
            {
                ApplyCurrentFilters();
                ShowToast($"⚡ Filtered {_currentFeed.Count} videos");
                return;
            }

            var dateTag = (DateFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();
            var durationTag = (DurationFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();
            var sortByTag = (SortByFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();

            if (!string.IsNullOrWhiteSpace(dateTag) || !string.IsNullOrWhiteSpace(durationTag) || !string.IsNullOrWhiteSpace(sortByTag))
            {
                LoadingSpinner.Visibility = Visibility.Visible;
                SwitchToFeedView();
                var label = dateTag == "today" ? "Today's Newest Videos" : "Filtered Feed";
                FeedTitleText.Text = $"⚡ {label}";

                var results = await YouTubeService.GetDeepFilteredFeedAsync(dateTag, durationTag, sortByTag);
                _rawUnfilteredFeed = results;
                ApplyCurrentFilters();
                LoadingSpinner.Visibility = Visibility.Collapsed;
                ShowToast($"⚡ Found {_currentFeed.Count} videos matching filters");
            }
            else
            {
                ApplyCurrentFilters();
            }
        }

        private void ResetFiltersBtn_Click(object sender, RoutedEventArgs e)
        {
            DateFilterCombo.SelectedIndex = 0;
            DurationFilterCombo.SelectedIndex = 0;
            SortByFilterCombo.SelectedIndex = 1;
            ApplyCurrentFilters();
            ShowToast("Filters reset");
        }

        private int _feedBatchIndex = 0;

        private async void NavHome_Click(object sender, RoutedEventArgs e)
        {
            _feedBatchIndex = 0;
            _currentSearchQuery = null;
            _isDiscoveryFeed = true;
            SwitchToFeedView();
            await LoadFeedAsync("Recommended Feed", () => YouTubeService.GetHomeFeedAsync());
        }

        private async void NavSubscriptions_Click(object sender, RoutedEventArgs e)
        {
            _feedBatchIndex = 0;
            _currentSearchQuery = null;
            _isDiscoveryFeed = true;
            SwitchToFeedView();
            await LoadFeedAsync("🔔 Subscriptions Feed", () => YouTubeService.GetSubscribedFeedAsync());
        }

        private async void ChannelFilter_Click(object sender, RoutedEventArgs e)
        {
            if (sender is Button btn && btn.Content is string channelName)
            {
                await NavigateToChannelFeedAsync(channelName);
            }
        }

        private async void NavTrending_Click(object sender, RoutedEventArgs e)
        {
            SwitchToFeedView();
            await LoadFeedAsync("🔥 Trending Videos", () => YouTubeService.SearchVideosAsync("Trending Worldwide", 30));
        }

        private void NavFavorites_Click(object sender, RoutedEventArgs e)
        {
            _isDiscoveryFeed = false;
            SwitchToFeedView();
            FeedTitleText.Text = "⭐ Favorite Videos";
            if (ClearHistoryBtn != null) ClearHistoryBtn.Visibility = Visibility.Collapsed;
            if (ResetAlgorithmBtn != null) ResetAlgorithmBtn.Visibility = Visibility.Visible;
            _rawUnfilteredFeed = StorageService.Settings.Favorites.ToList();
            ApplyCurrentFilters();
        }

        private void NavWatchLater_Click(object sender, RoutedEventArgs e)
        {
            _isDiscoveryFeed = false;
            SwitchToFeedView();
            FeedTitleText.Text = "🕒 Watch Later Queue";
            if (ClearHistoryBtn != null) ClearHistoryBtn.Visibility = Visibility.Collapsed;
            if (ResetAlgorithmBtn != null) ResetAlgorithmBtn.Visibility = Visibility.Visible;
            _rawUnfilteredFeed = StorageService.Settings.WatchLater.ToList();
            ApplyCurrentFilters();
        }

        private void NavHistory_Click(object sender, RoutedEventArgs e)
        {
            _isDiscoveryFeed = false;
            SwitchToFeedView();
            FeedTitleText.Text = "📜 Watch History";
            if (ClearHistoryBtn != null) ClearHistoryBtn.Visibility = Visibility.Visible;
            if (ResetAlgorithmBtn != null) ResetAlgorithmBtn.Visibility = Visibility.Collapsed;

            // Reset filter combos to Any so watch history is displayed fully in watch order
            if (DateFilterCombo != null) DateFilterCombo.SelectedIndex = 0;
            if (DurationFilterCombo != null) DurationFilterCombo.SelectedIndex = 0;

            _rawUnfilteredFeed = StorageService.Settings.WatchHistory.ToList();
            ApplyCurrentFilters();
        }

        private void NavDownloads_Click(object sender, RoutedEventArgs e)
        {
            _isDiscoveryFeed = false;
            SwitchToFeedView();
            FeedTitleText.Text = "💾 Downloaded Videos & Audio";
            if (ClearHistoryBtn != null) ClearHistoryBtn.Visibility = Visibility.Collapsed;
            if (ResetAlgorithmBtn != null) ResetAlgorithmBtn.Visibility = Visibility.Visible;
            _rawUnfilteredFeed = SyncLocalDownloadsFeed();
            ApplyCurrentFilters();
        }

        private List<VideoItem> SyncLocalDownloadsFeed()
        {
            var result = new List<VideoItem>();
            try
            {
                CleanExpiredDownloads();
                var folder = DownloadService.GetDownloadsFolder();
                if (System.IO.Directory.Exists(folder))
                {
                    var files = System.IO.Directory.GetFiles(folder, "*.*", System.IO.SearchOption.TopDirectoryOnly)
                        .Where(f => f.EndsWith(".mp4", StringComparison.OrdinalIgnoreCase) ||
                                    f.EndsWith(".m4a", StringComparison.OrdinalIgnoreCase) ||
                                    f.EndsWith(".mp3", StringComparison.OrdinalIgnoreCase) ||
                                    f.EndsWith(".mkv", StringComparison.OrdinalIgnoreCase) ||
                                    f.EndsWith(".webm", StringComparison.OrdinalIgnoreCase))
                        .OrderByDescending(System.IO.File.GetLastWriteTime)
                        .ToList();

                    var savedDownloads = StorageService.Settings.Downloads.ToList();

                    foreach (var file in files)
                    {
                        var fileNameNoExt = System.IO.Path.GetFileNameWithoutExtension(file);
                        var ext = System.IO.Path.GetExtension(file).ToUpperInvariant().TrimStart('.');
                        var match = System.Text.RegularExpressions.Regex.Match(fileNameNoExt, @"([a-zA-Z0-9_-]{11})$");
                        var videoId = match.Success ? match.Groups[1].Value : fileNameNoExt;

                        // Check if we have rich metadata stored
                        var existing = savedDownloads.FirstOrDefault(d =>
                            d.Id.Equals(videoId, StringComparison.OrdinalIgnoreCase) ||
                            fileNameNoExt.Contains(d.Id, StringComparison.OrdinalIgnoreCase));

                        if (existing != null)
                        {
                            existing.LocalFilePath = file;
                            existing.IsDownloaded = true;
                            result.Add(existing);
                        }
                        else
                        {
                            var cleanTitle = match.Success
                                ? fileNameNoExt.Substring(0, match.Index).Trim('_', ' ', '-')
                                : fileNameNoExt;
                            if (string.IsNullOrWhiteSpace(cleanTitle)) cleanTitle = fileNameNoExt;

                            var fi = new System.IO.FileInfo(file);
                            var sizeMb = (fi.Length / (1024.0 * 1024.0)).ToString("0.1") + " MB";

                            result.Add(new VideoItem
                            {
                                Id = videoId,
                                Title = cleanTitle,
                                ChannelTitle = $"💾 Local {ext}",
                                UploadDateText = fi.LastWriteTime.ToString("yyyy-MM-dd"),
                                ViewCountText = sizeMb,
                                DurationText = ext,
                                ThumbnailUrl = match.Success ? $"https://i.ytimg.com/vi/{videoId}/hqdefault.jpg" : "",
                                LocalFilePath = file,
                                IsDownloaded = true
                            });
                        }
                    }
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"[Downloads] Error loading local files: {ex.Message}");
            }

            // Also include any other stored downloads not matched above
            foreach (var d in StorageService.Settings.Downloads)
            {
                if (!result.Any(r => r.Id.Equals(d.Id, StringComparison.OrdinalIgnoreCase)))
                {
                    result.Add(d);
                }
            }

            return result;
        }

        private void SwitchToFeedView()
        {
            PlayerView.Visibility = Visibility.Collapsed;
            FeedView.Visibility = Visibility.Visible;
            _sponsorBlockTimer?.Stop();

            // When returning to the feed, ensure the watched video is removed smoothly without rebuilding all tiles
            if (_currentVideo != null && FeedTitleText?.Text != "📜 Watch History" && FeedTitleText?.Text != "💾 Downloaded Videos & Audio" && (FeedTitleText == null || !FeedTitleText.Text.StartsWith("📺")) && (FeedTitleText == null || !FeedTitleText.Text.StartsWith("📋")))
            {
                var targetId = _currentVideo.Id;
                if (!string.IsNullOrEmpty(targetId))
                {
                    _rawUnfilteredFeed?.RemoveAll(v => v.Id == targetId);
                    RemoveFeedItem(targetId);
                }
            }

            try
            {
                if (VideoWebView?.CoreWebView2 != null)
                {
                    // Save playback position directly from in-memory tracker (0ms IPC delay)
                    if (_currentVideo != null && _currentVideoPosition > 1)
                    {
                        StorageService.SavePlaybackPosition(_currentVideo.Id, _currentVideoPosition);
                    }

                    // Immediately pause video and all media elements fire-and-forget
                    _ = VideoWebView.ExecuteScriptAsync("if (typeof pauseVideo === 'function') pauseVideo(); document.querySelectorAll('video, audio').forEach(m => { m.pause(); }); if (window.player && typeof window.player.pauseVideo === 'function') window.player.pauseVideo();");
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"Error pausing video on SwitchToFeedView: {ex.Message}");
            }
        }

        private void SwitchToPlayerView()
        {
            FeedView.Visibility = Visibility.Collapsed;
            PlayerView.Visibility = Visibility.Visible;
        }

        #endregion
    }
}
