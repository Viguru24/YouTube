using System;
using System.Collections.Generic;
using System.Linq;
using System.Net.Http;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using Newtonsoft.Json.Linq;
using VixzDesktop.Models;

namespace VixzDesktop.Services
{
    public partial class YouTubeService
    {
        private static string? FindContinuationToken(JToken? token)
        {
            if (token == null) return null;
            if (token is JObject obj)
            {
                if (obj["continuationCommand"]?["token"] != null)
                {
                    return obj["continuationCommand"]?["token"]?.ToString();
                }
                foreach (var prop in obj.Properties())
                {
                    var found = FindContinuationToken(prop.Value);
                    if (!string.IsNullOrEmpty(found)) return found;
                }
            }
            else if (token is JArray arr)
            {
                foreach (var item in arr)
                {
                    var found = FindContinuationToken(item);
                    if (!string.IsNullOrEmpty(found)) return found;
                }
            }
            return null;
        }

        public static async Task<List<VideoItem>> SearchVideosAsync(string query, int maxResults = 50, string? spFilter = null, bool sortByUploadDate = false)
        {
            var results = new List<VideoItem>();
            var seenIds = new HashSet<string>();

            // 1. High-fidelity extraction via ytInitialData JSON
            try
            {
                var encoded = Uri.EscapeDataString(query);
                string sortParam = "";
                if (!string.IsNullOrWhiteSpace(spFilter))
                {
                    sortParam = $"&sp={spFilter}";
                }
                else if (sortByUploadDate)
                {
                    sortParam = "&sp=CAISAhAB";
                }

                var url = $"https://www.youtube.com/results?search_query={encoded}{sortParam}&hl=en&gl=US";

                var request = new HttpRequestMessage(HttpMethod.Get, url);
                request.Headers.Add("Cookie", "PREF=hl=en&gl=US; SOCS=CAI");

                var response = await _httpClient.SendAsync(request);
                var html = await response.Content.ReadAsStringAsync();

                var match = Regex.Match(html, @"(?:var\s+ytInitialData\s*=\s*|ytInitialData\s*=\s*)(\{.+?\});(?:</script>|\n)", RegexOptions.Singleline);
                var keyMatch = Regex.Match(html, @"""INNERTUBE_API_KEY"":\s*""([^""]+)""");
                if (keyMatch.Success)
                {
                    _innerTubeApiKey = keyMatch.Groups[1].Value;
                }

                if (match.Success)
                {
                    var jsonStr = match.Groups[1].Value;
                    var jObj = JObject.Parse(jsonStr);
                    _lastContinuationToken = FindContinuationToken(jObj);
                    WalkJsonTree(jObj, results, seenIds, maxResults);
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"ytInitialData parse error: {ex.Message}");
            }

            // 2. High-fidelity continuation to fill up to maxResults if needed
            if (results.Count < maxResults && !string.IsNullOrEmpty(_lastContinuationToken))
            {
                try
                {
                    var continuationResults = await FetchContinuationBatchAsync(_lastContinuationToken, seenIds, maxResults - results.Count);
                    results.AddRange(continuationResults);
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine($"Continuation search error: {ex.Message}");
                }
            }

            // 3. YoutubeExplode stream pagination fallback to fill up to maxResults
            if (results.Count < maxResults)
            {
                try
                {
                    var searchResults = _client.Search.GetVideosAsync(query);
                    await foreach (var video in searchResults)
                    {
                        if (!seenIds.Contains(video.Id.Value))
                        {
                            seenIds.Add(video.Id.Value);
                            results.Add(new VideoItem
                            {
                                Id = video.Id.Value,
                                Title = video.Title,
                                ChannelTitle = video.Author.ChannelTitle,
                                ChannelId = video.Author.ChannelId.Value,
                                ThumbnailUrl = video.Thumbnails.OrderByDescending(t => t.Resolution.Area).FirstOrDefault()?.Url ?? $"https://i.ytimg.com/vi/{video.Id.Value}/hqdefault.jpg",
                                Duration = video.Duration,
                                DurationText = video.Duration.HasValue ? FormatDuration(video.Duration.Value) : "Live",
                                UploadDateText = "",
                                ViewCountText = ""
                            });
                        }

                        if (results.Count >= maxResults) break;
                    }
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine($"YoutubeExplode search fallback error: {ex.Message}");
                }
            }

            // 4. Background enrichment for any videos lacking upload date or views
            var missingMeta = results.Where(v => string.IsNullOrEmpty(v.UploadDateText)).Take(15).ToList();
            if (missingMeta.Count > 0)
            {
                _ = Task.Run(async () =>
                {
                    foreach (var v in missingMeta)
                    {
                        try
                        {
                            var details = await GetVideoDetailsAsync(v.Id);
                            if (details != null)
                            {
                                if (!string.IsNullOrWhiteSpace(details.UploadDateText)) v.UploadDateText = details.UploadDateText;
                                if (!string.IsNullOrWhiteSpace(details.ViewCountText)) v.ViewCountText = details.ViewCountText;
                            }
                        }
                        catch { }
                    }
                });
            }

            return results.Where(v => !StorageService.IsDisliked(v.Id) && !StorageService.IsDeleted(v.Id)).ToList();
        }

        public static async Task<List<VideoItem>> FetchNextSearchBatchAsync(string query, HashSet<string> existingIds, int takeCount = 35)
        {
            var results = new List<VideoItem>();

            // 1. Try high-fidelity InnerTube continuation (contains publishedTimeText and shortViewCountText)
            if (!string.IsNullOrEmpty(_lastContinuationToken))
            {
                var contResults = await FetchContinuationBatchAsync(_lastContinuationToken, existingIds, takeCount);
                if (contResults.Count > 0)
                {
                    results.AddRange(contResults);
                }
            }

            // 2. Fallback to YoutubeExplode if continuation was not available or didn't return enough
            if (results.Count < takeCount)
            {
                try
                {
                    var searchResults = _client.Search.GetVideosAsync(query);
                    await foreach (var video in searchResults)
                    {
                        if (!existingIds.Contains(video.Id.Value))
                        {
                            existingIds.Add(video.Id.Value);
                            results.Add(new VideoItem
                            {
                                Id = video.Id.Value,
                                Title = video.Title,
                                ChannelTitle = video.Author.ChannelTitle,
                                ChannelId = video.Author.ChannelId.Value,
                                ThumbnailUrl = video.Thumbnails.OrderByDescending(t => t.Resolution.Area).FirstOrDefault()?.Url ?? $"https://i.ytimg.com/vi/{video.Id.Value}/hqdefault.jpg",
                                Duration = video.Duration,
                                DurationText = video.Duration.HasValue ? FormatDuration(video.Duration.Value) : "Live",
                                UploadDateText = "",
                                ViewCountText = ""
                            });

                            if (results.Count >= takeCount) break;
                        }
                    }
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine($"Error fetching next search batch: {ex.Message}");
                }
            }

            // 3. Background enrichment for any videos lacking upload date or views
            var missing = results.Where(v => string.IsNullOrEmpty(v.UploadDateText)).Take(15).ToList();
            if (missing.Count > 0)
            {
                _ = Task.Run(async () =>
                {
                    foreach (var v in missing)
                    {
                        try
                        {
                            var details = await GetVideoDetailsAsync(v.Id);
                            if (details != null)
                            {
                                if (!string.IsNullOrWhiteSpace(details.UploadDateText)) v.UploadDateText = details.UploadDateText;
                                if (!string.IsNullOrWhiteSpace(details.ViewCountText)) v.ViewCountText = details.ViewCountText;
                            }
                        }
                        catch { }
                    }
                });
            }

            return results.Where(v => !StorageService.IsDisliked(v.Id) && !StorageService.IsDeleted(v.Id)).ToList();
        }

        private static async Task<List<VideoItem>> FetchContinuationBatchAsync(string continuationToken, HashSet<string> existingIds, int takeCount = 35)
        {
            var results = new List<VideoItem>();
            try
            {
                var apiKey = await EnsureInnerTubeApiKeyAsync();
                if (string.IsNullOrWhiteSpace(apiKey))
                {
                    return results;
                }

                var url = $"https://www.youtube.com/youtubei/v1/search?key={apiKey}&prettyPrint=false";
                var bodyObj = new
                {
                    context = new
                    {
                        client = new
                        {
                            clientName = "WEB",
                            clientVersion = "2.20240901.01.00",
                            hl = "en",
                            gl = "US"
                        }
                    },
                    continuation = continuationToken
                };
                var jsonBody = Newtonsoft.Json.JsonConvert.SerializeObject(bodyObj);
                var content = new StringContent(jsonBody, System.Text.Encoding.UTF8, "application/json");
                var request = new HttpRequestMessage(HttpMethod.Post, url) { Content = content };
                request.Headers.Add("X-YouTube-Client-Name", "1");
                request.Headers.Add("X-YouTube-Client-Version", "2.20240901.01.00");

                var response = await _httpClient.SendAsync(request);
                if (response.IsSuccessStatusCode)
                {
                    var responseString = await response.Content.ReadAsStringAsync();
                    var cObj = JObject.Parse(responseString);
                    _lastContinuationToken = FindContinuationToken(cObj);
                    WalkJsonTree(cObj, results, existingIds, takeCount);
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"Error fetching continuation batch: {ex.Message}");
            }
            return results;
        }
    }
}
