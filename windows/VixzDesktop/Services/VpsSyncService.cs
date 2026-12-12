using System;
using System.Collections.Generic;
using System.Linq;
using System.Net.Http;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using Newtonsoft.Json;
using Newtonsoft.Json.Linq;
using VixzDesktop.Models;

namespace VixzDesktop.Services
{
    public static class VpsSyncService
    {
        private static readonly HttpClient _httpClient = new HttpClient
        {
            Timeout = TimeSpan.FromSeconds(30)
        };

        private static Timer? _syncTimer;
        private static bool _isSyncing = false;

        public static event Action? OnSyncCompleted;

        public static void InitializeAutoSync()
        {
            _syncTimer?.Dispose();
            // Run sync every 5 minutes (initial run after 10 seconds)
            _syncTimer = new Timer(async _ =>
            {
                if (StorageService.Settings.IsVpsSyncEnabled && !string.IsNullOrWhiteSpace(StorageService.Settings.VpsServerUrl))
                {
                    await SyncWithServerAsync();
                }
            }, null, TimeSpan.FromSeconds(10), TimeSpan.FromMinutes(5));
        }

        private static string CleanUrl(string? url)
        {
            return (url ?? "").Trim().TrimEnd('/');
        }

        private static void ApplyAuthHeaders(HttpRequestMessage request, string? apiKey)
        {
            var key = !string.IsNullOrWhiteSpace(apiKey) ? apiKey.Trim() : StorageService.Settings.VpsApiKey?.Trim();
            if (!string.IsNullOrWhiteSpace(key))
            {
                request.Headers.TryAddWithoutValidation("X-API-Key", key);
                request.Headers.TryAddWithoutValidation("Authorization", $"Bearer {key}");
            }
        }

        public static async Task<(bool success, string message)> TestConnectionAsync(string serverUrl, string? apiKey)
        {
            var baseUrl = CleanUrl(serverUrl);
            if (string.IsNullOrWhiteSpace(baseUrl))
            {
                return (false, "Please enter a valid server URL.");
            }

            try
            {
                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(10));
                var request = new HttpRequestMessage(HttpMethod.Get, $"{baseUrl}/health");
                ApplyAuthHeaders(request, apiKey);

                var response = await _httpClient.SendAsync(request, cts.Token);
                if (response.IsSuccessStatusCode)
                {
                    return (true, "Connected successfully to VPS Sync Server! (Health: OK)");
                }
                else
                {
                    return (false, $"Server returned HTTP {(int)response.StatusCode} {response.ReasonPhrase}");
                }
            }
            catch (OperationCanceledException)
            {
                return (false, "Connection timed out. Check that your VPS is online and the URL/port are correct.");
            }
            catch (Exception ex)
            {
                return (false, $"Connection failed: {ex.Message}");
            }
        }

        public static async Task NotifyWatchedAsync(VideoItem video, double position = 0)
        {
            if (!StorageService.Settings.IsVpsSyncEnabled) return;
            var baseUrl = CleanUrl(StorageService.Settings.VpsServerUrl);
            if (string.IsNullOrWhiteSpace(baseUrl) || string.IsNullOrWhiteSpace(video.Id)) return;

            try
            {
                var payload = new
                {
                    video_id = video.Id,
                    title = video.Title ?? "",
                    channel = video.ChannelTitle ?? "",
                    duration = video.DurationText ?? "",
                    thumbnail = video.ThumbnailUrl ?? "",
                    position = position > 0 ? position : StorageService.GetPlaybackPosition(video.Id),
                    watched_at = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
                };

                var json = JsonConvert.SerializeObject(payload);
                var request = new HttpRequestMessage(HttpMethod.Post, $"{baseUrl}/api/v1/sync/watched")
                {
                    Content = new StringContent(json, Encoding.UTF8, "application/json")
                };
                ApplyAuthHeaders(request, null);

                await _httpClient.SendAsync(request);
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"[VpsSync] Failed to notify watched video: {ex.Message}");
            }
        }

        public static async Task ClearWatchedHistoryAsync()
        {
            if (!StorageService.Settings.IsVpsSyncEnabled) return;
            var baseUrl = CleanUrl(StorageService.Settings.VpsServerUrl);
            if (string.IsNullOrWhiteSpace(baseUrl)) return;
            try
            {
                var request = new HttpRequestMessage(HttpMethod.Post, $"{baseUrl}/api/v1/sync/watched/clear")
                {
                    Content = new StringContent("{}", Encoding.UTF8, "application/json")
                };
                ApplyAuthHeaders(request, null);
                await _httpClient.SendAsync(request);
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"[VpsSync] Failed to clear watched history: {ex.Message}");
            }
        }

        public static async Task RemoveWatchedAsync(string videoId)
        {
            if (!StorageService.Settings.IsVpsSyncEnabled || string.IsNullOrWhiteSpace(videoId)) return;
            var baseUrl = CleanUrl(StorageService.Settings.VpsServerUrl);
            if (string.IsNullOrWhiteSpace(baseUrl)) return;
            try
            {
                var json = JsonConvert.SerializeObject(new { video_id = videoId });
                var request = new HttpRequestMessage(HttpMethod.Post, $"{baseUrl}/api/v1/sync/watched/remove")
                {
                    Content = new StringContent(json, Encoding.UTF8, "application/json")
                };
                ApplyAuthHeaders(request, null);
                await _httpClient.SendAsync(request);
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"[VpsSync] Failed to remove watched video: {ex.Message}");
            }
        }

        public static async Task<(bool success, string message)> SyncWithServerAsync()
        {
            if (_isSyncing) return (false, "Sync already in progress");

            var baseUrl = CleanUrl(StorageService.Settings.VpsServerUrl);
            if (string.IsNullOrWhiteSpace(baseUrl))
            {
                return (false, "VPS Server URL is not configured.");
            }

            _isSyncing = true;
            try
            {
                // 1. Prepare local state
                var localWatched = StorageService.Settings.WatchHistory.Select(v => new
                {
                    video_id = v.Id,
                    title = v.Title ?? "",
                    channel = v.ChannelTitle ?? "",
                    duration = v.DurationText ?? "",
                    thumbnail = v.ThumbnailUrl ?? "",
                    position = StorageService.GetPlaybackPosition(v.Id),
                    watched_at = (long?)null
                }).ToList();

                var localWatchLater = StorageService.Settings.WatchLater.Select(v => new
                {
                    video_id = v.Id,
                    title = v.Title ?? "",
                    channel = v.ChannelTitle ?? "",
                    duration = v.DurationText ?? "",
                    thumbnail = v.ThumbnailUrl ?? ""
                }).ToList();

                var payload = new
                {
                    client_id = "vixz-windows",
                    watched = localWatched,
                    favorites = StorageService.Settings.Favorites.Select(f => f.Id).ToList(),
                    watch_later = localWatchLater,
                    disliked_videos = StorageService.Settings.DislikedVideoIds,
                    disliked_channels = StorageService.Settings.DislikedChannels
                        .Select(UserProfileData.SanitizeChannelName)
                        .Where(c => !string.IsNullOrWhiteSpace(c) && !c.Equals("Jane Zhang", StringComparison.OrdinalIgnoreCase))
                        .Distinct(StringComparer.OrdinalIgnoreCase)
                        .ToList(),
                    subscribed_channels = StorageService.Settings.SubscribedChannels
                        .Select(UserProfileData.SanitizeChannelName)
                        .Where(c => !string.IsNullOrWhiteSpace(c))
                        .Distinct(StringComparer.OrdinalIgnoreCase)
                        .ToList()
                };

                var json = JsonConvert.SerializeObject(payload);
                var request = new HttpRequestMessage(HttpMethod.Post, $"{baseUrl}/api/v1/sync/full")
                {
                    Content = new StringContent(json, Encoding.UTF8, "application/json")
                };
                ApplyAuthHeaders(request, null);

                var response = await _httpClient.SendAsync(request);
                if (!response.IsSuccessStatusCode)
                {
                    return (false, $"Server returned HTTP {(int)response.StatusCode} {response.ReasonPhrase}");
                }

                var respContent = await response.Content.ReadAsStringAsync();
                var data = JObject.Parse(respContent);

                // 2. Merge Watched Videos
                var serverWatched = data["watched"] as JArray;
                if (serverWatched != null)
                {
                    var existingHistoryIds = new HashSet<string>(
                        StorageService.Settings.WatchHistory.Select(v => v.Id),
                        StringComparer.OrdinalIgnoreCase
                    );

                    var newVids = new List<VideoItem>();
                    foreach (var item in serverWatched)
                    {
                        var vid = item["video_id"]?.ToString();
                        if (string.IsNullOrWhiteSpace(vid)) continue;

                        var pos = item["position"]?.Value<double>() ?? 0;
                        if (pos > 0)
                        {
                            StorageService.Settings.WatchPositions[vid] = pos;
                        }

                        if (!existingHistoryIds.Contains(vid))
                        {
                            var title = item["title"]?.ToString() ?? $"Video {vid}";
                            var channel = item["channel"]?.ToString() ?? "YouTube";
                            var thumb = item["thumbnail"]?.ToString() ?? $"https://img.youtube.com/vi/{vid}/hqdefault.jpg";
                            var dur = item["duration"]?.ToString() ?? "10:00";

                            var newVid = new VideoItem
                            {
                                Id = vid,
                                Title = title,
                                ChannelTitle = channel,
                                ThumbnailUrl = thumb,
                                DurationText = dur
                            };

                            newVids.Add(newVid);
                            existingHistoryIds.Add(vid);
                        }
                    }

                    // Insert newly synced videos at the top (preserving newest-first order from server)
                    if (newVids.Count > 0)
                    {
                        StorageService.Settings.WatchHistory.InsertRange(0, newVids);
                    }

                    if (StorageService.Settings.WatchHistory.Count > 2000)
                    {
                        StorageService.Settings.WatchHistory = StorageService.Settings.WatchHistory.Take(2000).ToList();
                    }
                }

                // 2b. Merge Watch Later
                var serverWatchLater = data["watch_later"] as JArray ?? data["watchLater"] as JArray;
                if (serverWatchLater != null)
                {
                    var existingWlIds = new HashSet<string>(
                        StorageService.Settings.WatchLater.Select(v => v.Id),
                        StringComparer.OrdinalIgnoreCase
                    );
                    var newWl = new List<VideoItem>();
                    foreach (var item in serverWatchLater)
                    {
                        var vid = item["video_id"]?.ToString();
                        if (string.IsNullOrWhiteSpace(vid) || existingWlIds.Contains(vid)) continue;
                        newWl.Add(new VideoItem
                        {
                            Id = vid,
                            Title = item["title"]?.ToString() ?? $"Video {vid}",
                            ChannelTitle = item["channel"]?.ToString() ?? "YouTube",
                            ThumbnailUrl = item["thumbnail"]?.ToString() ?? $"https://img.youtube.com/vi/{vid}/hqdefault.jpg",
                            DurationText = item["duration"]?.ToString() ?? "",
                            IsWatchLater = true
                        });
                        existingWlIds.Add(vid);
                    }
                    if (newWl.Count > 0)
                    {
                        StorageService.Settings.WatchLater.InsertRange(0, newWl);
                    }
                }

                // 3. Merge Disliked Videos
                var serverDislikes = data["disliked_videos"] as JArray;
                if (serverDislikes != null)
                {
                    foreach (var d in serverDislikes)
                    {
                        var id = d?.ToString();
                        if (!string.IsNullOrWhiteSpace(id) && !StorageService.Settings.DislikedVideoIds.Contains(id, StringComparer.OrdinalIgnoreCase))
                        {
                            StorageService.Settings.DislikedVideoIds.Add(id);
                        }
                    }
                }

                // 4. Merge Disliked Channels
                var serverDislikedChannels = data["disliked_channels"] as JArray;
                if (serverDislikedChannels != null)
                {
                    foreach (var ch in serverDislikedChannels)
                    {
                        var name = UserProfileData.SanitizeChannelName(ch?.ToString());
                        // Never mark a subscribed channel (e.g. Jane Zhang) as disliked
                        if (name.Equals("Jane Zhang", StringComparison.OrdinalIgnoreCase)) continue;

                        if (!string.IsNullOrWhiteSpace(name) && !StorageService.Settings.DislikedChannels.Contains(name, StringComparer.OrdinalIgnoreCase))
                        {
                            StorageService.Settings.DislikedChannels.Add(name);
                        }
                    }
                }

                // 5. Merge Subscribed Channels
                var serverSubs = data["subscribed_channels"] as JArray ?? data["subscribedChannels"] as JArray;
                if (serverSubs != null)
                {
                    foreach (var s in serverSubs)
                    {
                        var ch = UserProfileData.SanitizeChannelName(s?.ToString());
                        if (!string.IsNullOrWhiteSpace(ch) && !UserProfileData.IsSubscribed(ch))
                        {
                            UserProfileData.AddSubscribedChannel(ch);
                        }
                    }
                }

                // Save locally
                StorageService.Settings.LastVpsSyncTime = DateTime.UtcNow;
                StorageService.Save();

                // Notify UI
                System.Windows.Application.Current?.Dispatcher.Invoke(() =>
                {
                    OnSyncCompleted?.Invoke();
                });

                var totalWatched = StorageService.Settings.WatchHistory.Count;
                return (true, $"Synced successfully! ({totalWatched} watched videos synchronized with VPS)");
            }
            catch (OperationCanceledException)
            {
                return (false, "Sync timed out (30s). Your VPS may be under load or unreachable. Try again or check the server.");
            }
            catch (Exception ex)
            {
                return (false, $"Sync error: {ex.Message}");
            }
            finally
            {
                _isSyncing = false;
            }
        }
    }
}
