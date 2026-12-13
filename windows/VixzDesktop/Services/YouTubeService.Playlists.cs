using System;
using System.Collections.Generic;
using System.Linq;
using System.Net.Http;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using Newtonsoft.Json.Linq;
using VixzDesktop.Models;
using YoutubeExplode.Common;

namespace VixzDesktop.Services
{
    public partial class YouTubeService
    {
        public static async Task<List<VideoItem>> GetChannelPlaylistsAsync(string? channelNameOrId, string? filterQuery = null)
        {
            var results = new List<VideoItem>();
            var seenIds = new HashSet<string>();
            var cleanChannel = channelNameOrId?.Trim() ?? "";

            if (!string.IsNullOrWhiteSpace(cleanChannel))
            {
                try
                {
                    var handle = ResolveChannelHandle(cleanChannel);
                    var targetUrl = !string.IsNullOrWhiteSpace(handle)
                        ? $"https://www.youtube.com/@{handle}/playlists?hl=en&gl=US"
                        : $"https://www.youtube.com/results?search_query={Uri.EscapeDataString($"{cleanChannel} {filterQuery} playlist")}&sp=EgIQAw%253D%253D&hl=en&gl=US";

                    using var cts = new System.Threading.CancellationTokenSource(TimeSpan.FromSeconds(6));
                    var req = new HttpRequestMessage(HttpMethod.Get, targetUrl);
                    req.Headers.Add("Cookie", "PREF=hl=en&gl=US; SOCS=CAI");
                    var resp = await _httpClient.SendAsync(req, cts.Token);
                    if (resp.IsSuccessStatusCode)
                    {
                        var html = await resp.Content.ReadAsStringAsync(cts.Token);
                        var vm = Regex.Match(html, @"(?:var\s+ytInitialData\s*=\s*|ytInitialData\s*=\s*)(\{.+?\});(?:</script>|\n)", RegexOptions.Singleline);
                        if (vm.Success)
                        {
                            var data = JObject.Parse(vm.Groups[1].Value);
                            ExtractPlaylistsFromToken(data, results, seenIds, cleanChannel, filterQuery);
                        }
                    }
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine($"Channel playlists extraction error: {ex.Message}");
                }
            }

            // Also fallback or search YouTube playlists if results are 0
            if (results.Count == 0 && !string.IsNullOrWhiteSpace(filterQuery))
            {
                try
                {
                    var q = !string.IsNullOrWhiteSpace(cleanChannel) ? $"{cleanChannel} {filterQuery} playlist" : $"{filterQuery} playlist";
                    var searchUrl = $"https://www.youtube.com/results?search_query={Uri.EscapeDataString(q)}&sp=EgIQAw%253D%253D&hl=en&gl=US";
                    using var cts = new System.Threading.CancellationTokenSource(TimeSpan.FromSeconds(6));
                    var req = new HttpRequestMessage(HttpMethod.Get, searchUrl);
                    req.Headers.Add("Cookie", "PREF=hl=en&gl=US; SOCS=CAI");
                    var resp = await _httpClient.SendAsync(req, cts.Token);
                    if (resp.IsSuccessStatusCode)
                    {
                        var html = await resp.Content.ReadAsStringAsync(cts.Token);
                        var vm = Regex.Match(html, @"(?:var\s+ytInitialData\s*=\s*|ytInitialData\s*=\s*)(\{.+?\});(?:</script>|\n)", RegexOptions.Singleline);
                        if (vm.Success)
                        {
                            var data = JObject.Parse(vm.Groups[1].Value);
                            ExtractPlaylistsFromToken(data, results, seenIds, cleanChannel, filterQuery);
                        }
                    }
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine($"Playlists search fallback error: {ex.Message}");
                }
            }

            return results;
        }

        public static async Task<List<VideoItem>> GetPlaylistVideosFeedAsync(string playlistId)
        {
            if (string.IsNullOrWhiteSpace(playlistId)) return new List<VideoItem>();

            var results = new List<VideoItem>();
            var seenIds = new HashSet<string>();

            try
            {
                var videos = _client.Playlists.GetVideosAsync(playlistId);
                await foreach (var video in videos)
                {
                    if (seenIds.Add(video.Id.Value))
                    {
                        results.Add(new VideoItem
                        {
                            Id = video.Id.Value,
                            Title = video.Title,
                            ChannelTitle = video.Author.ChannelTitle,
                            ChannelId = video.Author.ChannelId.Value,
                            ThumbnailUrl = video.Thumbnails.OrderByDescending(t => t.Resolution.Area).FirstOrDefault()?.Url ?? $"https://i.ytimg.com/vi/{video.Id.Value}/hqdefault.jpg",
                            Duration = video.Duration,
                            DurationText = video.Duration.HasValue ? FormatDuration(video.Duration.Value) : "Video",
                            UploadDateText = "",
                            ViewCountText = ""
                        });
                    }
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"Error fetching playlist {playlistId}: {ex.Message}");
            }

            return results
                .Where(v => !StorageService.IsDisliked(v.Id) && !StorageService.IsDeleted(v.Id))
                .ToList();
        }
    }
}
