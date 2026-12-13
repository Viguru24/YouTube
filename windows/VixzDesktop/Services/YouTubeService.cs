using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using VixzDesktop.Models;
using YoutubeExplode;

namespace VixzDesktop.Services
{
    public partial class YouTubeService
    {
        private static readonly YoutubeClient _client = new YoutubeClient();
        private static YoutubeClient _authenticatedClient = _client;
        private static readonly HttpClient _httpClient = new HttpClient();
        private static string? _lastContinuationToken;
        private static string _innerTubeApiKey = Environment.GetEnvironmentVariable("VIXZ_INNERTUBE_API_KEY") ?? "";
        private static readonly ConcurrentDictionary<string, (List<VideoItem> Videos, DateTime Timestamp)> _channelCache = new();

        static YouTubeService()
        {
            try
            {
                _httpClient.DefaultRequestHeaders.UserAgent.ParseAdd(WebViewManager.CommonUserAgent);
                _httpClient.DefaultRequestHeaders.Add("Accept-Language", "en-US,en;q=0.9");
            }
            catch { }
        }

        public static void SetAuthCookies(IEnumerable<Cookie> cookies)
        {
            try
            {
                var list = cookies?.ToList();
                if (list != null && list.Count > 0)
                {
                    _authenticatedClient = new YoutubeClient(list);
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"[Vixz] SetAuthCookies error: {ex.Message}");
            }
        }

        private static async Task<string> EnsureInnerTubeApiKeyAsync()
        {
            if (!string.IsNullOrWhiteSpace(_innerTubeApiKey))
            {
                return _innerTubeApiKey;
            }

            try
            {
                var request = new HttpRequestMessage(HttpMethod.Get, "https://www.youtube.com/?hl=en&gl=US");
                request.Headers.Add("Cookie", "PREF=hl=en&gl=US; SOCS=CAI");
                var response = await _httpClient.SendAsync(request);
                if (response.IsSuccessStatusCode)
                {
                    var html = await response.Content.ReadAsStringAsync();
                    var keyMatch = Regex.Match(html, @"""INNERTUBE_API_KEY"":\s*""([^""]+)""");
                    if (keyMatch.Success && !string.IsNullOrWhiteSpace(keyMatch.Groups[1].Value))
                    {
                        _innerTubeApiKey = keyMatch.Groups[1].Value;
                    }
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"[Vixz] EnsureInnerTubeApiKeyAsync error: {ex.Message}");
            }

            return _innerTubeApiKey;
        }

        public static async Task<List<VideoItem>> FetchSubscribedProfileFeedAsync(
            List<string>? subscribedChannels = null,
            int batchIndex = 0,
            int batchSize = 150,
            bool forceRefresh = false)
        {
            var channels = subscribedChannels ?? UserProfileData.SubscribedChannels;
            if (channels == null || channels.Count == 0)
            {
                return new List<VideoItem>();
            }

            var targetChannels = channels;
            if (channels.Count > batchSize && batchSize > 0)
            {
                var startIndex = (batchIndex * batchSize) % channels.Count;
                var count = Math.Min(batchSize, channels.Count);
                targetChannels = Enumerable.Range(0, count)
                    .Select(i => channels[(startIndex + i) % channels.Count])
                    .ToList();
            }

            var results = new ConcurrentBag<VideoItem>();
            using var semaphore = new System.Threading.SemaphoreSlim(20);

            var tasks = targetChannels.Select(async ch =>
            {
                await semaphore.WaitAsync();
                try
                {
                    var videos = await GetChannelVideosFeedAsync(ch, forceRefresh: forceRefresh);
                    foreach (var v in videos.Take(6))
                    {
                        results.Add(v);
                    }
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine($"Error fetching subscribed channel '{ch}': {ex.Message}");
                }
                finally
                {
                    semaphore.Release();
                }
            }).ToList();

            await Task.WhenAll(tasks);

            return results
                .GroupBy(v => v.Id)
                .Select(g => g.First())
                .ToList();
        }

        public static async Task<List<VideoItem>> GetSubscribedFeedAsync(string? channelName = null, int batchIndex = 0, bool forceRefresh = false)
        {
            var channels = UserProfileData.SubscribedChannels;
            if (!string.IsNullOrWhiteSpace(channelName))
            {
                return await GetChannelVideosFeedAsync(channelName, forceRefresh: forceRefresh);
            }

            // Always fetch ALL channels subscribed by user (batchSize = Math.Max(channels.Count, 150))
            var uniqueVideos = await FetchSubscribedProfileFeedAsync(channels, batchIndex: 0, batchSize: Math.Max(channels.Count, 150), forceRefresh: forceRefresh);

            // Default Subscriptions Feed order: chronological by upload recency (newest first)!
            return uniqueVideos
                .Where(v => !StorageService.IsDisliked(v.Id) && !StorageService.IsDeleted(v.Id))
                .OrderBy(v => ParsePublishedTimeToSeconds(v.UploadDateText))
                .ToList();
        }

        public static async Task<List<VideoItem>> GetHomeFeedAsync(int batchIndex = 0)
        {
            var channels = UserProfileData.SubscribedChannels;
            var subVideosTask = FetchSubscribedProfileFeedAsync(channels, batchIndex: batchIndex, batchSize: 25);

            // Also query discovery topic in parallel
            var topics = new[] { "Tech AI News 2026", "Breakthrough Technology", "World News Today" };
            var rand = new Random();
            var topicTask = SearchVideosAsync(topics[rand.Next(topics.Length)], 15, sortByUploadDate: true);

            await Task.WhenAll(subVideosTask, topicTask);

            var combined = new List<VideoItem>();
            combined.AddRange(await subVideosTask);
            combined.AddRange(await topicTask);

            var uniqueVideos = combined.GroupBy(v => v.Id).Select(g => g.First()).ToList();

            // Run exact recommendation engine scoring & ranking with dominant recency bonus
            return RecommendationEngine.ScoreAndRankVideos(
                uniqueVideos,
                StorageService.Settings.Favorites,
                StorageService.Settings.WatchHistory,
                channels
            );
        }

        public static async Task<VideoItem?> GetVideoDetailsAsync(string videoId)
        {
            try
            {
                var video = await _client.Videos.GetAsync(videoId);
                return new VideoItem
                {
                    Id = video.Id.Value,
                    Title = video.Title,
                    ChannelTitle = video.Author.ChannelTitle,
                    ChannelId = video.Author.ChannelId.Value,
                    ThumbnailUrl = video.Thumbnails.OrderByDescending(t => t.Resolution.Area).FirstOrDefault()?.Url ?? "",
                    Duration = video.Duration,
                    DurationText = video.Duration.HasValue ? FormatDuration(video.Duration.Value) : "Live",
                    Description = video.Description,
                    UploadDateText = video.UploadDate.ToString("MMM dd, yyyy"),
                    ViewCountText = FormatViews(video.Engagement.ViewCount)
                };
            }
            catch
            {
                return null;
            }
        }
    }
}
