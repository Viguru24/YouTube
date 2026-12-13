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
        private async void SearchButton_Click(object sender, RoutedEventArgs e)
        {
            await PerformSearchAsync();
        }

        private void ClearSearchBtn_Click(object sender, RoutedEventArgs e)
        {
            SearchBox.Text = "";
            SearchBox.Focus();
        }

        private void SearchHistoryToggle_Click(object sender, RoutedEventArgs e)
        {
            ToggleSearchHistoryPopup();
        }

        private void ToggleSearchHistoryPopup()
        {
            if (SearchHistoryPopup == null) return;
            if (SearchHistoryPopup.IsOpen)
            {
                SearchHistoryPopup.IsOpen = false;
            }
            else
            {
                UpdateSearchHistoryList();
                SearchHistoryPopup.IsOpen = true;
            }
        }

        private void UpdateSearchHistoryList()
        {
            if (SearchHistoryItemsControl == null) return;
            var history = StorageService.Settings.SearchHistory;
            SearchHistoryItemsControl.ItemsSource = null;
            SearchHistoryItemsControl.ItemsSource = history.ToList();

            if (SearchHistoryEmptyText != null)
            {
                SearchHistoryEmptyText.Visibility = history.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
            }
        }

        private async void SearchHistoryItem_MouseDown(object sender, MouseButtonEventArgs e)
        {
            if (sender is FrameworkElement elem && elem.DataContext is string query)
            {
                if (SearchHistoryPopup != null) SearchHistoryPopup.IsOpen = false;
                SearchBox.Text = query;
                await PerformSearchAsync();
            }
        }

        private void RemoveSearchHistoryItem_Click(object sender, RoutedEventArgs e)
        {
            e.Handled = true;
            if (sender is Button btn && btn.Tag is string query)
            {
                StorageService.RemoveSearchHistoryItem(query);
                UpdateSearchHistoryList();
            }
        }

        private void ClearAllSearchHistory_Click(object sender, RoutedEventArgs e)
        {
            StorageService.ClearSearchHistory();
            UpdateSearchHistoryList();
            ShowToast("🗑️ Search history cleared");
        }

        private async void SearchBox_KeyDown(object sender, KeyEventArgs e)
        {
            if (e.Key == Key.Enter)
            {
                await PerformSearchAsync();
            }
        }

        private async Task PerformSearchAsync()
        {
            var query = SearchBox.Text.Trim();
            if (string.IsNullOrWhiteSpace(query)) return;

            if (SearchHistoryPopup != null) SearchHistoryPopup.IsOpen = false;
            StorageService.AddSearchHistory(query);

            // Direct YouTube URL or Video ID detection -> play instantly!
            var extractedId = ExtractYouTubeVideoId(query);
            if (!string.IsNullOrEmpty(extractedId))
            {
                var video = await YouTubeService.GetVideoDetailsAsync(extractedId) ?? new VideoItem
                {
                    Id = extractedId,
                    Title = "YouTube Video (" + extractedId + ")",
                    ChannelTitle = "YouTube",
                    ThumbnailUrl = $"https://i.ytimg.com/vi/{extractedId}/hqdefault.jpg"
                };
                await PlayVideoAsync(video);
                return;
            }

            await PerformSearchWithFiltersAsync();
        }

        private string? _currentSearchQuery = null;
        private bool _isLoadingMore = false;

        private async Task PerformSearchWithFiltersAsync()
        {
            var query = SearchBox.Text.Trim();
            if (string.IsNullOrWhiteSpace(query)) return;

            _currentSearchQuery = query;

            var dateTag = (DateFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();
            var durationTag = (DurationFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();
            var sortByTag = (SortByFilterCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();

            string? spParam = YouTubeService.BuildYouTubeSearchSpParam(dateTag, durationTag, sortByTag);

            LoadingSpinner.Visibility = Visibility.Visible;
            _isDiscoveryFeed = false;
            SwitchToFeedView();
            FeedTitleText.Text = $"🔍 Search: \"{query}\"";

            // If query matches a creator or subscribed channel (or is 1-3 words), also query channel directly in parallel
            var isCreator = UserProfileData.IsSubscribed(query) ||
                            YouTubeService.VerifiedHandles.ContainsKey(query) ||
                            query.Split(new[] { ' ' }, StringSplitOptions.RemoveEmptyEntries).Length <= 3;

            Task<List<VideoItem>>? channelTask = null;
            if (isCreator)
            {
                channelTask = YouTubeService.GetChannelVideosFeedAsync(query);
            }

            var localSearchTask = Task.Run(() => DuplicateMediaDetector.SearchLocalLibrary(query, 12));
            var searchTask = YouTubeService.SearchVideosAsync(query, 50, spFilter: spParam, sortByUploadDate: sortByTag == "latest");

            var tasks = channelTask != null ? new[] { searchTask, channelTask } : new[] { searchTask };
            await Task.WhenAll(tasks);

            var combined = new List<VideoItem>();
            if (channelTask != null && channelTask.Result != null)
            {
                combined.AddRange(channelTask.Result);
            }
            if (searchTask.Result != null)
            {
                combined.AddRange(searchTask.Result);
            }

            var uniqueVideos = combined.GroupBy(v => v.Id).Select(g => g.First()).ToList();

            // Rank with dominant recency scoring so fresh uploads from minutes/hours ago appear at top!
            var ranked = RecommendationEngine.ScoreAndRankVideos(
                uniqueVideos,
                StorageService.Settings.Favorites,
                StorageService.Settings.WatchHistory,
                UserProfileData.SubscribedChannels
            );

            var filteredOnline = YouTubeService.ApplyLocalFilters(ranked, dateTag, durationTag, sortByTag);
            await Task.Run(() => DuplicateMediaDetector.AnnotateSearchResults(filteredOnline));
            var localMatches = await localSearchTask;

            var finalFeed = new List<VideoItem>(localMatches.Count + filteredOnline.Count);
            finalFeed.AddRange(localMatches);
            finalFeed.AddRange(filteredOnline);

            FeedTitleText.Text = localMatches.Count > 0
                ? $"🔍 Search: \"{query}\" ({localMatches.Count} in library)"
                : $"🔍 Search: \"{query}\"";

            _rawUnfilteredFeed = finalFeed;
            SetFeedItems(finalFeed);
            LoadingSpinner.Visibility = Visibility.Collapsed;
        }

        private async void FeedScrollViewer_ScrollChanged(object sender, ScrollChangedEventArgs e)
        {
            if (FeedView.Visibility != Visibility.Visible || _isLoadingMore) return;

            // Trigger when scrolled to bottom 85%
            if (e.VerticalChange > 0 && e.VerticalOffset >= e.ExtentHeight - e.ViewportHeight - 350)
            {
                await LoadNextPageOfVideosAsync();
            }
        }

        private async void LoadMoreVideosBtn_Click(object sender, RoutedEventArgs e)
        {
            await LoadNextPageOfVideosAsync();
        }

        private async Task LoadNextPageOfVideosAsync()
        {
            if (_isLoadingMore || _rawUnfilteredFeed == null || _rawUnfilteredFeed.Count == 0) return;
            _isLoadingMore = true;

            if (InfiniteScrollSpinner != null) InfiniteScrollSpinner.Visibility = Visibility.Visible;
            if (LoadMoreVideosBtn != null) LoadMoreVideosBtn.IsEnabled = false;

            try
            {
                var existingIds = new HashSet<string>(_rawUnfilteredFeed.Select(v => v.Id));
                List<VideoItem> moreVideos = new List<VideoItem>();

                if (!string.IsNullOrWhiteSpace(_currentSearchQuery))
                {
                    moreVideos = await YouTubeService.FetchNextSearchBatchAsync(_currentSearchQuery, existingIds, 35);
                    if (moreVideos.Count > 0)
                    {
                        await Task.Run(() => DuplicateMediaDetector.AnnotateSearchResults(moreVideos));
                    }
                }
                else if (_isDiscoveryFeed)
                {
                    _feedBatchIndex++;
                    var nextBatch = await YouTubeService.FetchSubscribedProfileFeedAsync(batchIndex: _feedBatchIndex, batchSize: 25);
                    var ranked = RecommendationEngine.ScoreAndRankVideos(
                        nextBatch,
                        StorageService.Settings.Favorites,
                        StorageService.Settings.WatchHistory,
                        UserProfileData.SubscribedChannels
                    );
                    moreVideos = ranked.Where(v => !existingIds.Contains(v.Id)).ToList();
                }
                else
                {
                    moreVideos = await YouTubeService.FetchNextSearchBatchAsync("Trending Worldwide", existingIds, 35);
                }

                if (moreVideos.Count > 0)
                {
                    _rawUnfilteredFeed.AddRange(moreVideos);
                    ApplyCurrentFilters();
                    ShowToast($"✨ Loaded {moreVideos.Count} more videos (Total: {_currentFeed.Count})");
                }
                else
                {
                    ShowToast("ℹ️ All available videos loaded");
                }
            }
            catch (Exception ex)
            {
                ShowToast($"⚠️ Could not load more: {ex.Message}");
            }
            finally
            {
                _isLoadingMore = false;
                if (InfiniteScrollSpinner != null) InfiniteScrollSpinner.Visibility = Visibility.Collapsed;
                if (LoadMoreVideosBtn != null) LoadMoreVideosBtn.IsEnabled = true;
            }
        }

        public static string? ExtractYouTubeVideoId(string input)
        {
            if (string.IsNullOrWhiteSpace(input)) return null;

            input = input.Trim();

            // 1. Check if it's already an 11-character video ID
            if (System.Text.RegularExpressions.Regex.IsMatch(input, @"^[a-zA-Z0-9_-]{11}$"))
            {
                return input;
            }

            // 2. youtu.be/ID (e.g. https://youtu.be/u0JVCVOIePo?si=...)
            var matchShort = System.Text.RegularExpressions.Regex.Match(input, @"youtu\.be\/([a-zA-Z0-9_-]{11})");
            if (matchShort.Success)
            {
                return matchShort.Groups[1].Value;
            }

            // 3. youtube.com/watch?v=ID or /embed/ID or /shorts/ID or /live/ID
            var matchStandard = System.Text.RegularExpressions.Regex.Match(input, @"(?:v=|embed\/|shorts\/|live\/)([a-zA-Z0-9_-]{11})");
            if (matchStandard.Success)
            {
                return matchStandard.Groups[1].Value;
            }

            return null;
        }

        /// <summary>
        /// Extracts a YouTube channel handle or ID from a URL.
        /// Returns the handle (e.g. "@MrBeast"), channel ID ("UCxxxxxx"), or name for /c/ and /user/ paths.
        /// Returns null if the URL is not a channel URL.
        /// </summary>
        public static string? ExtractYouTubeChannelHandle(string input)
        {
            if (string.IsNullOrWhiteSpace(input)) return null;

            // /@handle  e.g. https://www.youtube.com/@MrBeast
            var matchHandle = System.Text.RegularExpressions.Regex.Match(
                input, @"youtube\.com\/@([a-zA-Z0-9_\-\.]+)");
            if (matchHandle.Success)
                return "@" + matchHandle.Groups[1].Value;

            // /channel/UCxxxxxx
            var matchChannel = System.Text.RegularExpressions.Regex.Match(
                input, @"youtube\.com\/channel\/(UC[a-zA-Z0-9_\-]{22})");
            if (matchChannel.Success)
                return matchChannel.Groups[1].Value;

            // /c/ChannelName  or  /user/Username
            var matchCOrUser = System.Text.RegularExpressions.Regex.Match(
                input, @"youtube\.com\/(?:c|user)\/([a-zA-Z0-9_\-\.]+)");
            if (matchCOrUser.Success)
                return matchCOrUser.Groups[1].Value;

            return null;
        }
    }
}
