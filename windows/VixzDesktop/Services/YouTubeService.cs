using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using YoutubeExplode;
using YoutubeExplode.Common;
using YoutubeExplode.Playlists;
using YoutubeExplode.Search;
using YoutubeExplode.Videos.Streams;
using VixzDesktop.Models;

using System.Net;
using System.Net.Http;
using System.Text.RegularExpressions;
using Newtonsoft.Json.Linq;

namespace VixzDesktop.Services
{
    public class YouTubeService
    {
        private static readonly YoutubeClient _client = new YoutubeClient();
        private static YoutubeClient _authenticatedClient = _client;
        private static readonly HttpClient _httpClient = new HttpClient();
        private static string? _lastContinuationToken;
        private static string _innerTubeApiKey = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8";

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

        private static string FormatViews(long views)
        {
            if (views < 0) return "";
            if (views >= 1_000_000_000) return $"{views / 1_000_000_000.0:0.#}B views";
            if (views >= 1_000_000) return $"{views / 1_000_000.0:0.#}M views";
            if (views >= 1_000) return $"{views / 1_000.0:0.#}K views";
            return $"{views} views";
        }

        static YouTubeService()
        {
            try
            {
                _httpClient.DefaultRequestHeaders.UserAgent.ParseAdd(WebViewManager.CommonUserAgent);
                _httpClient.DefaultRequestHeaders.Add("Accept-Language", "en-US,en;q=0.9");
            }
            catch { }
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
                var url = $"https://www.youtube.com/youtubei/v1/search?key={_innerTubeApiKey}&prettyPrint=false";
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

        private static void WalkJsonTree(JToken token, List<VideoItem> results, HashSet<string> seenIds, int maxResults)
        {
            if (token == null || results.Count >= maxResults) return;

            if (token is JObject obj)
            {
                // Reject secondary shelves / recommendations that inject unrelated older videos
                var shelfTitle = obj["shelfRenderer"]?["title"]?["simpleText"]?.ToString()
                    ?? obj["shelfRenderer"]?["title"]?["runs"]?[0]?["text"]?.ToString() ?? "";
                if (!string.IsNullOrEmpty(shelfTitle))
                {
                    var stLower = shelfTitle.ToLowerInvariant();
                    if (stLower.Contains("people also watched") || 
                        stLower.Contains("previously watched") || 
                        stLower.Contains("for you") || 
                        stLower.Contains("related to"))
                    {
                        return;
                    }
                }

                // Modern lockupViewModel check
                var lum = obj["lockupViewModel"] as JObject ?? (obj["contentId"] != null && obj["metadata"]?["lockupMetadataViewModel"] != null ? obj : null);
                if (lum != null)
                {
                    var item = ParseLockupViewModel(lum, seenIds);
                    if (item != null)
                    {
                        results.Add(item);
                        return;
                    }
                }

                var videoId = obj["videoId"]?.ToString();
                var titleToken = obj["title"];

                if (!string.IsNullOrEmpty(videoId) && videoId.Length == 11 && titleToken != null)
                {
                    if (!seenIds.Contains(videoId))
                    {
                        seenIds.Add(videoId);

                        // 1. Title
                        string title = "";
                        var runs = titleToken["runs"] as JArray;
                        if (runs != null && runs.Count > 0)
                        {
                            title = string.Join("", runs.Select(r => r["text"]?.ToString() ?? ""));
                        }
                        else
                        {
                            title = titleToken["simpleText"]?.ToString() ?? "";
                        }

                        // 2. Channel Title
                        string channel = "";
                        var ownerToken = obj["ownerText"] ?? obj["shortBylineText"] ?? obj["longBylineText"];
                        var ownerRuns = ownerToken?["runs"] as JArray;
                        if (ownerRuns != null && ownerRuns.Count > 0)
                        {
                            channel = string.Join("", ownerRuns.Select(r => r["text"]?.ToString() ?? ""));
                        }
                        else
                        {
                            channel = ownerToken?["simpleText"]?.ToString() ?? "";
                        }

                        // 3. Published Time
                        string pubTime = "";
                        var pubToken = obj["publishedTimeText"];
                        if (pubToken != null)
                        {
                            pubTime = pubToken["simpleText"]?.ToString() ?? "";
                            if (string.IsNullOrEmpty(pubTime))
                            {
                                var pRuns = pubToken["runs"] as JArray;
                                if (pRuns != null && pRuns.Count > 0)
                                {
                                    pubTime = string.Join("", pRuns.Select(r => r["text"]?.ToString() ?? ""));
                                }
                            }
                        }
                        pubTime = pubTime.Replace('\u00A0', ' ').Trim();

                        // 4. View Count
                        string viewCount = "";
                        var viewToken = obj["shortViewCountText"] ?? obj["viewCountText"];
                        if (viewToken != null)
                        {
                            viewCount = viewToken["simpleText"]?.ToString() ?? "";
                            if (string.IsNullOrEmpty(viewCount))
                            {
                                var vRuns = viewToken["runs"] as JArray;
                                if (vRuns != null && vRuns.Count > 0)
                                {
                                    viewCount = string.Join("", vRuns.Select(r => r["text"]?.ToString() ?? ""));
                                }
                            }
                        }
                        viewCount = viewCount.Replace('\u00A0', ' ').Trim();

                        // 5. Duration
                        string duration = obj["lengthText"]?["simpleText"]?.ToString() ?? "";
                        if (string.IsNullOrEmpty(duration))
                        {
                            var overlays = obj["thumbnailOverlays"] as JArray;
                            if (overlays != null)
                            {
                                foreach (var ov in overlays)
                                {
                                    var timeText = ov?["thumbnailOverlayTimeStatusRenderer"]?["text"]?["simpleText"]?.ToString();
                                    if (!string.IsNullOrEmpty(timeText))
                                    {
                                        duration = timeText;
                                        break;
                                    }
                                }
                            }
                        }

                        if (!string.IsNullOrWhiteSpace(title) && title != "YouTube Video")
                        {
                            results.Add(new VideoItem
                            {
                                Id = videoId,
                                Title = System.Net.WebUtility.HtmlDecode(title),
                                ChannelTitle = System.Net.WebUtility.HtmlDecode(channel),
                                ThumbnailUrl = $"https://i.ytimg.com/vi/{videoId}/hqdefault.jpg",
                                DurationText = !string.IsNullOrWhiteSpace(duration) ? duration : "Video",
                                UploadDateText = System.Net.WebUtility.HtmlDecode(pubTime),
                                ViewCountText = System.Net.WebUtility.HtmlDecode(viewCount)
                            });
                        }
                    }
                }

                foreach (var prop in obj.Properties())
                {
                    WalkJsonTree(prop.Value, results, seenIds, maxResults);
                }
            }
            else if (token is JArray arr)
            {
                foreach (var child in arr)
                {
                    WalkJsonTree(child, results, seenIds, maxResults);
                }
            }
        }

        public static readonly Dictionary<string, string> VerifiedHandles = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase)
        {
            { "veritasium", "veritasium" },
            { "cleo abram", "cleoabram" },
            { "fireship", "Fireship" },
            { "two minute papers", "TwoMinutePapers" },
            { "two bit da vinci", "twobitdavinci" },
            { "ai revolution", "theairevolution" },
            { "julian goldie seo", "JulianGoldieSEO" },
            { "sabine hossenfelder", "SabineHossenfelder" },
            { "theprimetime", "ThePrimeTimeagen" },
            { "yannic kilcher", "YannicKilcher" },
            { "digital foundry", "digitalfoundry" },
            { "gameranx", "gameranx" },
            { "ign", "IGN" },
            { "lofi girl", "LofiGirl" },
            { "ncs", "NoCopyrightSounds" },
            { "chilledcow", "LofiGirl" },
            { "xiaomanyc", "xiaomanyc" },
            { "redacted", "RedactedNews" },
            { "firstpost", "Firstpost" },
            { "valuetainment", "VALUETAINMENT" },
            { "amala ekpunobi", "AmalaEkpunobi" },
            { "turning point usa", "turningpointusa" },
            { "gbnews", "GBNewsOnline" },
            { "bestintesla", "BestInTesla" },
            { "dr. steve turley", "DrSteveTurley" },
            { "dr steve turley", "DrSteveTurley" },
            { "stephen gardner", "StephenGardner" },
            { "peter h. diamandis", "peterdiamandis" },
            { "peter diamandis", "peterdiamandis" },
            { "tina huang", "TinaHuang1" },
            { "zubair trabzada", "zubairtrabzada" },
            { "worldofai", "WorldofAI" },
            { "world of ai", "WorldofAI" },
            { "nerdy rodent", "NerdyRodent" },
            { "the robotics state", "TheRoboticsState" },
            { "warren smith - secret scholar", "SecretScholarSociety" },
            { "tousi tv", "TousiTV" },
            { "mark rober", "MarkRober" },
            { "mkbhd", "MKBHD" },
            { "marques brownlee", "MKBHD" },
            { "the joe rogan experience", "joerogan" },
            { "thejoeroganexperience", "joerogan" },
            { "joe rogan", "joerogan" },
            { "lex fridman", "lexfridman" },
            { "huberman lab", "hubermanlab" },
            { "dwarkesh patel", "DwarkeshPatel" },
            { "tucker carlson", "TuckerCarlson" },
            { "piers morgan uncensored", "piersmorganuncensored" },
            { "benny johnson", "thebennyjohnsonshow" },
            { "liberal hivemind", "liberalhivemind" },
            { "matthew berman", "matthew_berman" },
            { "the rubin report", "RubinReport" },
            { "the podcast of the lotus eaters", "thelotuseatersdotcom" },
            { "timcast irl", "TimcastIRL" },
            { "triggernometry", "triggerpod" },
            { "matt wolfe", "maboris" },
            { "alex ziskind", "AlexZiskind" },
            { "david ondrej", "DavidOndrej" },
            { "sakitech", "sakitech" },
            { "right side broadcasting network", "RSBN" },
            { "el estepario siberiano", "ElEsteparioSiberiano" },
            { "magnus midtbo", "magmidt88" },
            { "magnus midtbø", "magmidt88" },
            { "lauren jumps", "laurenjumps" },
            { "unherd", "UnHerd" },
            { "otherbarak", "OtherBarak" },
            { "julia mccoy", "JuliaMcCoy" },
            { "news24", "News24" },
            { "solving the money problem", "SolvingTheMoneyProblem" },
            { "trish regan", "TrishReganChannel" },
            { "doug in exile", "DougInExile" },
            { "professor nez", "ProfessorNez" },
            { "zoe", "ZOE" },
            { "vince dao", "VinceDao" },
            { "akstar eng", "AKSTARENG" },
            { "oriental pearl", "OrientalPearl" },
            { "nick ponte", "NickPonte" },
            { "fox news clips", "FoxNews" },
            { "logically answered", "LogicallyAnswered" },
            { "brandon lehman", "BrandonLehman" },
            { "better stack", "BetterStack" },
            { "house of el", "HouseofEl" },
            { "ai news & strategy", "AINewsandStrategy" },
            { "okayrickk", "OkayRickk" },
            { "doctor alekseev", "DoctorAlekseev" },
            { "iampauljames", "iampauljames" },
            { "thee sama sama", "TheeSamaSama" },
            { "nerk news", "NERKNEWS" },
            { "heelvsbabyface", "HeelvsBabyface" },
            { "metricsmule", "metricsmule" },
            { "disturbed", "Disturbed" },
            { "lusciousgarden", "lusciousgarden" },
            { "ghl wizard", "GHLWizard" },
            { "angela rose", "AngelaRoseHome" },
            { "melle baby music", "MelleBabyMusic" },
            { "tinalei", "Tinalei" },
            { "parried", "Parried" },
            { "daily dose of internet", "DailyDoseOfInternet" }
        };

        private static readonly System.Collections.Concurrent.ConcurrentDictionary<string, (List<VideoItem> Videos, DateTime Timestamp)> _channelCache = new();

        public static string ResolveChannelHandle(string channelName)
        {
            if (string.IsNullOrWhiteSpace(channelName)) return "";
            var trimmed = channelName.Trim();
            if (trimmed.StartsWith("@")) return trimmed.Substring(1);
            if (VerifiedHandles.TryGetValue(trimmed, out var exactHandle))
            {
                return exactHandle;
            }
            // Strip common noise words like (Show, Podcast, Official, etc.)
            var cleaned = Regex.Replace(trimmed, @"(?i)\b(show|tv|channel|podcast|official|media|news|network)\b", "").Trim();
            if (VerifiedHandles.TryGetValue(cleaned, out var cleanedHandle))
            {
                return cleanedHandle;
            }
            // Fallback: strip punctuation and spaces to form @handle
            var alphanumeric = Regex.Replace(trimmed, @"[^\w]", "");
            return alphanumeric;
        }

        public static async Task<List<VideoItem>> GetChannelVideosFeedAsync(string channelNameOrId, bool forceRefresh = false)
        {
            if (string.IsNullOrWhiteSpace(channelNameOrId)) return new List<VideoItem>();

            var channelQuery = channelNameOrId.Trim();
            var cacheKey = $"channel:{channelQuery.ToLowerInvariant()}";

            if (!forceRefresh && _channelCache.TryGetValue(cacheKey, out var cached) && (DateTime.UtcNow - cached.Timestamp).TotalMinutes < 10)
            {
                return cached.Videos;
            }

            var results = new List<VideoItem>();
            var seenIds = new HashSet<string>();

            try
            {
                var targetUrls = new List<string>();
                if (channelQuery.StartsWith("UC") && channelQuery.Length == 24)
                {
                    targetUrls.Add($"https://www.youtube.com/channel/{channelQuery}/videos?hl=en&gl=US");
                    targetUrls.Add($"https://www.youtube.com/channel/{channelQuery}/streams?hl=en&gl=US");
                }
                else if (channelQuery.StartsWith("@"))
                {
                    targetUrls.Add($"https://www.youtube.com/{channelQuery}/videos?hl=en&gl=US");
                    targetUrls.Add($"https://www.youtube.com/{channelQuery}/streams?hl=en&gl=US");
                }
                else
                {
                    var handle = ResolveChannelHandle(channelQuery);
                    if (!string.IsNullOrWhiteSpace(handle))
                    {
                        targetUrls.Add($"https://www.youtube.com/@{handle}/videos?hl=en&gl=US");
                        targetUrls.Add($"https://www.youtube.com/@{handle}/streams?hl=en&gl=US");
                    }
                }

                if (targetUrls.Count > 0)
                {
                    var fetchTasks = targetUrls.Select(async url =>
                    {
                        try
                        {
                            using var cts = new System.Threading.CancellationTokenSource(TimeSpan.FromSeconds(5));
                            var req = new HttpRequestMessage(HttpMethod.Get, url);
                            req.Headers.Add("Cookie", "PREF=hl=en&gl=US; SOCS=CAI");
                            var resp = await _httpClient.SendAsync(req, cts.Token);
                            if (resp.IsSuccessStatusCode)
                            {
                                var html = await resp.Content.ReadAsStringAsync(cts.Token);
                                var vm = Regex.Match(html, @"(?:var\s+ytInitialData\s*=\s*|ytInitialData\s*=\s*)(\{.+?\});(?:</script>|\n)", RegexOptions.Singleline);
                                if (vm.Success)
                                {
                                    var vObj = JObject.Parse(vm.Groups[1].Value);
                                    string channelTitle = vObj?["metadata"]?["channelMetadataRenderer"]?["title"]?.ToString() ?? channelQuery;
                                    lock (results)
                                    {
                                        ExtractChannelVideosFromToken(vObj, results, seenIds, channelTitle);
                                    }
                                }
                            }
                        }
                        catch { }
                    });

                    await Task.WhenAll(fetchTasks);
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"Channel feed extraction error for '{channelNameOrId}': {ex.Message}");
            }

            // Fallback: If direct handle returned nothing, try date-sorted search
            if (results.Count == 0)
            {
                try
                {
                    results = await SearchVideosAsync(channelQuery, 30, sortByUploadDate: true);
                }
                catch { }
            }

            var filtered = results
                .Where(v => !StorageService.IsDisliked(v.Id) && !StorageService.IsDeleted(v.Id))
                .OrderBy(v => ParsePublishedTimeToSeconds(v.UploadDateText))
                .ToList();

            if (filtered.Count > 0)
            {
                _channelCache[cacheKey] = (filtered, DateTime.UtcNow);
            }
            return filtered;
        }

        public static async Task<List<VideoItem>> GetChannelSeriesVideosAsync(string? channelNameOrId, string seriesQuery, string? seasonFilter = null)
        {
            if (string.IsNullOrWhiteSpace(seriesQuery))
            {
                return new List<VideoItem>();
            }

            var cleanChannel = channelNameOrId?.Trim() ?? "";
            var cleanSeries = seriesQuery.Trim();
            var combinedQuery = !string.IsNullOrWhiteSpace(seasonFilter) ? $"{cleanSeries} {seasonFilter}".Trim() : cleanSeries;
            var results = new List<VideoItem>();
            var seenIds = new HashSet<string>();

            if (!string.IsNullOrWhiteSpace(cleanChannel))
            {
                // 1. Direct Channel-Scoped Search Endpoint
                try
                {
                    var targetUrls = new List<string>();
                    if (cleanChannel.StartsWith("UC") && cleanChannel.Length == 24)
                    {
                        targetUrls.Add($"https://www.youtube.com/channel/{cleanChannel}/search?query={Uri.EscapeDataString(combinedQuery)}&hl=en&gl=US");
                    }
                    else if (cleanChannel.StartsWith("@"))
                    {
                        targetUrls.Add($"https://www.youtube.com/{cleanChannel}/search?query={Uri.EscapeDataString(combinedQuery)}&hl=en&gl=US");
                    }
                    else
                    {
                        var handle = ResolveChannelHandle(cleanChannel);
                        if (!string.IsNullOrWhiteSpace(handle))
                        {
                            targetUrls.Add($"https://www.youtube.com/@{handle}/search?query={Uri.EscapeDataString(combinedQuery)}&hl=en&gl=US");
                        }
                    }

                    if (targetUrls.Count > 0)
                    {
                        var searchTasks = targetUrls.Select(async url =>
                        {
                            try
                            {
                                using var cts = new System.Threading.CancellationTokenSource(TimeSpan.FromSeconds(6));
                                var req = new HttpRequestMessage(HttpMethod.Get, url);
                                req.Headers.Add("Cookie", "PREF=hl=en&gl=US; SOCS=CAI");
                                var resp = await _httpClient.SendAsync(req, cts.Token);
                                if (resp.IsSuccessStatusCode)
                                {
                                    var html = await resp.Content.ReadAsStringAsync(cts.Token);
                                    var vm = Regex.Match(html, @"(?:var\s+ytInitialData\s*=\s*|ytInitialData\s*=\s*)(\{.+?\});(?:</script>|\n)", RegexOptions.Singleline);
                                    if (vm.Success)
                                    {
                                        var vObj = JObject.Parse(vm.Groups[1].Value);
                                        string channelTitle = vObj?["metadata"]?["channelMetadataRenderer"]?["title"]?.ToString() ?? cleanChannel;
                                        lock (results)
                                        {
                                            ExtractChannelVideosFromToken(vObj, results, seenIds, channelTitle);
                                        }
                                    }
                                }
                            }
                            catch { }
                        });
                        await Task.WhenAll(searchTasks);
                    }
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine($"Channel series search error: {ex.Message}");
                }

                // 2. Scoped Global YouTube Search targeting channel + series
                try
                {
                    var globalQuery = $"\"{cleanChannel}\" {combinedQuery}";
                    var searchResults = await SearchVideosAsync(globalQuery, 40);
                    foreach (var item in searchResults)
                    {
                        if (seenIds.Add(item.Id))
                        {
                            var isChannelMatch = item.ChannelTitle.IndexOf(cleanChannel, StringComparison.OrdinalIgnoreCase) >= 0 ||
                                                 cleanChannel.IndexOf(item.ChannelTitle, StringComparison.OrdinalIgnoreCase) >= 0;
                            if (isChannelMatch || item.Title.IndexOf(cleanSeries, StringComparison.OrdinalIgnoreCase) >= 0)
                            {
                                results.Add(item);
                            }
                        }
                    }
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine($"Global series search fallback error: {ex.Message}");
                }

                // 3. Channel upload feed keyword filter fallback if results are low
                if (results.Count < 6)
                {
                    try
                    {
                        var channelUploads = await GetChannelVideosFeedAsync(cleanChannel);
                        var words = cleanSeries.Split(new[] { ' ' }, StringSplitOptions.RemoveEmptyEntries)
                                               .Where(w => w.Length > 2)
                                               .ToList();

                        foreach (var up in channelUploads)
                        {
                            if (seenIds.Add(up.Id))
                            {
                                var titleMatch = words.Count > 0 && words.All(w => up.Title.IndexOf(w, StringComparison.OrdinalIgnoreCase) >= 0);
                                var seasonMatch = string.IsNullOrWhiteSpace(seasonFilter) || up.Title.IndexOf(seasonFilter, StringComparison.OrdinalIgnoreCase) >= 0;
                                if (titleMatch && seasonMatch)
                                {
                                    results.Add(up);
                                }
                            }
                        }
                    }
                    catch { }
                }
            }
            else
            {
                // Global Series Search Across All of YouTube
                try
                {
                    var searchQueries = new List<string>
                    {
                        $"{combinedQuery} full episode",
                        $"{combinedQuery} episode 1",
                        combinedQuery
                    };

                    foreach (var sq in searchQueries)
                    {
                        var searchResults = await SearchVideosAsync(sq, 30);
                        foreach (var item in searchResults)
                        {
                            if (seenIds.Add(item.Id))
                            {
                                results.Add(item);
                            }
                        }
                        if (results.Count >= 40) break;
                    }
                }
                catch (Exception ex)
                {
                    System.Diagnostics.Debug.WriteLine($"Broad series search error: {ex.Message}");
                }
            }

            // 4. Clean & Filter Dislikes/Deleted
            var filtered = results
                .Where(v => !StorageService.IsDisliked(v.Id) && !StorageService.IsDeleted(v.Id))
                .ToList();

            // 5. Intelligent Ordering: If episode numbers are detected, sort in natural episodic order!
            var withEp = filtered.Select(v => new {
                Video = v,
                Ep = SeriesDetectionService.ExtractEpisodeNumber(v.Title),
                PubSec = ParsePublishedTimeToSeconds(v.UploadDateText)
            }).ToList();

            if (withEp.Count(x => x.Ep.HasValue) >= Math.Min(3, Math.Max(1, withEp.Count / 3)))
            {
                return withEp.OrderBy(x => x.Ep ?? int.MaxValue).ThenBy(x => x.PubSec).Select(x => x.Video).ToList();
            }

            return withEp.OrderBy(x => x.PubSec).Select(x => x.Video).ToList();
        }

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

        private static void ExtractPlaylistsFromToken(JToken? token, List<VideoItem> results, HashSet<string> seenIds, string channelTitle, string? filterQuery = null)
        {
            if (token == null) return;
            if (token is JObject jo)
            {
                var lum = jo["lockupViewModel"] as JObject;
                if (lum != null)
                {
                    var cid = lum["contentId"]?.ToString();
                    if (!string.IsNullOrWhiteSpace(cid) && (cid.StartsWith("PL") || cid.StartsWith("OLAK5uy_")) && seenIds.Add(cid))
                    {
                        var meta = lum["metadata"]?["lockupMetadataViewModel"];
                        var title = meta?["title"]?["content"]?.ToString() ?? "";
                        if (!string.IsNullOrWhiteSpace(title))
                        {
                            bool isMatch = string.IsNullOrWhiteSpace(filterQuery) || title.IndexOf(filterQuery, StringComparison.OrdinalIgnoreCase) >= 0;
                            if (!isMatch && !string.IsNullOrWhiteSpace(filterQuery))
                            {
                                var qTokens = filterQuery.Split(new[] { ' ' }, StringSplitOptions.RemoveEmptyEntries)
                                                         .Where(w => w.Length > 2 && !w.Equals("series", StringComparison.OrdinalIgnoreCase) && !w.Equals("tv", StringComparison.OrdinalIgnoreCase) && !w.Equals("playlist", StringComparison.OrdinalIgnoreCase))
                                                         .ToList();
                                if (qTokens.Count > 0 && qTokens.Any(w => title.IndexOf(w, StringComparison.OrdinalIgnoreCase) >= 0))
                                {
                                    isMatch = true;
                                }
                            }

                            if (isMatch)
                            {
                                var sources = lum["contentImage"]?.SelectTokens("..sources[*].url")
                                    .Concat(lum.SelectTokens("..thumbnails[*].url"))
                                    .Select(t => t.ToString())
                                    .Where(u => !string.IsNullOrWhiteSpace(u))
                                    .ToList();
                                var thumbUrl = sources?.LastOrDefault() ?? "";

                                var channelFromMeta = meta?["metadata"]?["content"]?.ToString();
                                var displayAuthor = !string.IsNullOrWhiteSpace(channelTitle) ? channelTitle : (!string.IsNullOrWhiteSpace(channelFromMeta) ? channelFromMeta : "YouTube");

                                results.Add(new VideoItem
                                {
                                    Id = cid,
                                    Title = System.Net.WebUtility.HtmlDecode(title),
                                    ChannelTitle = displayAuthor,
                                    ThumbnailUrl = thumbUrl,
                                    DurationText = "📋 Playlist",
                                    UploadDateText = "Official Playlist",
                                    ViewCountText = "Series Collection"
                                });
                            }
                        }
                    }
                }
                foreach (var prop in jo.Properties()) ExtractPlaylistsFromToken(prop.Value, results, seenIds, channelTitle, filterQuery);
            }
            else if (token is JArray ja)
            {
                foreach (var it in ja) ExtractPlaylistsFromToken(it, results, seenIds, channelTitle, filterQuery);
            }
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

        public static VideoItem? ParseLockupViewModel(JObject lum, HashSet<string> seenIds, string fallbackChannelTitle = "")
        {
            var vid = lum["contentId"]?.ToString();
            if (string.IsNullOrWhiteSpace(vid) || vid.Length != 11 || !seenIds.Add(vid)) return null;

            var meta = lum["metadata"]?["lockupMetadataViewModel"];
            var title = meta?["title"]?["content"]?.ToString() ?? "";
            var rows = meta?["metadata"]?["contentMetadataViewModel"]?["metadataRows"] as JArray;
            string views = "";
            string pub = "";
            string channel = "";

            if (rows != null)
            {
                foreach (var row in rows)
                {
                    var parts = row?["metadataParts"] as JArray;
                    if (parts == null) continue;
                    foreach (var part in parts)
                    {
                        var rawTxt = part?["text"]?["content"]?.ToString() ?? "";
                        var txt = rawTxt.Replace('\u00A0', ' ').Trim();
                        if (string.IsNullOrWhiteSpace(txt)) continue;

                        if (txt.Contains("view", StringComparison.OrdinalIgnoreCase) ||
                            txt.Contains("watching", StringComparison.OrdinalIgnoreCase))
                        {
                            views = txt;
                        }
                        else if (txt.Contains("ago", StringComparison.OrdinalIgnoreCase) || 
                                 txt.Contains("stream", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("Premier", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("today", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("yesterday", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("hour", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("minute", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("second", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("day", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("week", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("month", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("year", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("just now", StringComparison.OrdinalIgnoreCase) ||
                                 txt.Contains("moment", StringComparison.OrdinalIgnoreCase) ||
                                 Regex.IsMatch(txt, @"^\d+\s*(s|sec|m|min|h|hr|d|w|wk|mo|y)\b", RegexOptions.IgnoreCase))
                        {
                            pub = txt;
                        }
                        else if (parts.Count == 2)
                        {
                            if (part == parts[0] && string.IsNullOrEmpty(views))
                                views = txt.EndsWith("views", StringComparison.OrdinalIgnoreCase) ? txt : $"{txt} views";
                            else if (part == parts[1] && string.IsNullOrEmpty(pub))
                                pub = txt;
                        }
                        else if (string.IsNullOrEmpty(channel) && !txt.Contains("•") && !txt.Contains("subscribe", StringComparison.OrdinalIgnoreCase))
                        {
                            channel = txt;
                        }
                    }
                }
            }

            string dur = "Video";
            var tov = lum["contentImage"]?["thumbnailViewModel"]?["overlays"] as JArray;
            if (tov != null)
            {
                foreach (var ov in tov)
                {
                    var tText = ov?["thumbnailOverlayTimeStatusViewModel"]?["text"]?["content"]?.ToString()
                        ?? ov?["thumbnailOverlayTimeStatusViewModel"]?["text"]?["simpleText"]?.ToString();
                    if (!string.IsNullOrWhiteSpace(tText)) { dur = tText; break; }

                    var badges = ov?["thumbnailBottomOverlayViewModel"]?["badges"] as JArray;
                    if (badges != null)
                    {
                        foreach (var badge in badges)
                        {
                            var badgeText = badge?["thumbnailBadgeViewModel"]?["text"]?.ToString();
                            if (!string.IsNullOrWhiteSpace(badgeText))
                            {
                                dur = badgeText;
                                break;
                            }
                        }
                    }
                    if (dur != "Video") break;
                }
            }

            if (string.IsNullOrWhiteSpace(title)) return null;

            var finalChannel = !string.IsNullOrWhiteSpace(channel) ? channel : fallbackChannelTitle;

            return new VideoItem
            {
                Id = vid,
                Title = System.Net.WebUtility.HtmlDecode(title),
                ChannelTitle = System.Net.WebUtility.HtmlDecode(finalChannel),
                ThumbnailUrl = $"https://i.ytimg.com/vi/{vid}/hqdefault.jpg",
                DurationText = dur,
                UploadDateText = System.Net.WebUtility.HtmlDecode(pub),
                ViewCountText = System.Net.WebUtility.HtmlDecode(views)
            };
        }

        public static void ExtractChannelVideosFromToken(JToken? token, List<VideoItem> results, HashSet<string> seenIds, string fallbackChannelTitle, int maxResults = 100)
        {
            if (token == null || results.Count >= maxResults) return;

            if (token is JObject jo)
            {
                // Modern lockupViewModel
                var lum = jo["lockupViewModel"] as JObject ?? (jo["contentId"] != null && jo["metadata"]?["lockupMetadataViewModel"] != null ? jo : null);
                if (lum != null)
                {
                    var item = ParseLockupViewModel(lum, seenIds, fallbackChannelTitle);
                    if (item != null)
                    {
                        results.Add(item);
                        return;
                    }
                }
                // Traditional videoRenderer
                else if (jo["videoRenderer"] is JObject vr)
                {
                    var vid = vr["videoId"]?.ToString();
                    if (!string.IsNullOrWhiteSpace(vid) && vid.Length == 11 && seenIds.Add(vid))
                    {
                        var title = "";
                        var titleRuns = vr["title"]?["runs"] as JArray;
                        if (titleRuns != null && titleRuns.Count > 0)
                            title = string.Join("", titleRuns.Select(r => r["text"]?.ToString() ?? ""));
                        else
                            title = vr["title"]?["simpleText"]?.ToString() ?? "";

                        var pub = vr["publishedTimeText"]?["simpleText"]?.ToString()
                               ?? (vr["publishedTimeText"]?["runs"] as JArray)?.FirstOrDefault()?["text"]?.ToString()
                               ?? "";
                        pub = pub.Replace('\u00A0', ' ').Trim();

                        var views = vr["shortViewCountText"]?["simpleText"]?.ToString()
                                 ?? (vr["shortViewCountText"]?["runs"] as JArray)?.FirstOrDefault()?["text"]?.ToString()
                                 ?? "";
                        views = views.Replace('\u00A0', ' ').Trim();

                        var chanText = vr["ownerText"]?["runs"]?[0]?["text"]?.ToString()
                                    ?? vr["shortBylineText"]?["runs"]?[0]?["text"]?.ToString()
                                    ?? vr["longBylineText"]?["runs"]?[0]?["text"]?.ToString();
                        var channelTitle = !string.IsNullOrWhiteSpace(chanText) ? chanText : fallbackChannelTitle;

                        var dur = vr["lengthText"]?["simpleText"]?.ToString() ?? "Video";

                        if (!string.IsNullOrWhiteSpace(title))
                        {
                            results.Add(new VideoItem
                            {
                                Id = vid,
                                Title = System.Net.WebUtility.HtmlDecode(title),
                                ChannelTitle = System.Net.WebUtility.HtmlDecode(channelTitle),
                                ThumbnailUrl = $"https://i.ytimg.com/vi/{vid}/hqdefault.jpg",
                                DurationText = dur,
                                UploadDateText = System.Net.WebUtility.HtmlDecode(pub),
                                ViewCountText = System.Net.WebUtility.HtmlDecode(views)
                            });
                        }
                    }
                }

                foreach (var prop in jo.Properties()) ExtractChannelVideosFromToken(prop.Value, results, seenIds, fallbackChannelTitle);
            }
            else if (token is JArray ja)
            {
                foreach (var it in ja) ExtractChannelVideosFromToken(it, results, seenIds, fallbackChannelTitle);
            }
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

            var results = new System.Collections.Concurrent.ConcurrentBag<VideoItem>();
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

        public static async Task<string?> GetStreamUrlAsync(string videoId, IEnumerable<Cookie>? cookies = null)
        {
            try
            {
                var client = _authenticatedClient;
                if (cookies != null && cookies.Any())
                {
                    client = new YoutubeClient(cookies.ToList());
                }

                var streamManifest = await client.Videos.Streams.GetManifestAsync(videoId);

                // 1. Try muxed streams (combined video + audio)
                var muxedStreamInfo = streamManifest.GetMuxedStreams().GetWithHighestVideoQuality();
                if (muxedStreamInfo != null && !string.IsNullOrEmpty(muxedStreamInfo.Url))
                {
                    return muxedStreamInfo.Url;
                }

                // 2. Fallback to highest quality video-only stream
                var videoOnly = streamManifest.GetVideoOnlyStreams().GetWithHighestVideoQuality();
                if (!string.IsNullOrEmpty(videoOnly?.Url))
                {
                    return videoOnly.Url;
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"[Vixz] GetStreamUrlAsync error: {ex.Message}");
                // If authenticated client failed, try default client as final YoutubeExplode effort
                if (_authenticatedClient != _client)
                {
                    try
                    {
                        var streamManifest = await _client.Videos.Streams.GetManifestAsync(videoId);
                        var muxed = streamManifest.GetMuxedStreams().GetWithHighestVideoQuality();
                        if (muxed != null && !string.IsNullOrEmpty(muxed.Url)) return muxed.Url;
                        var videoOnly = streamManifest.GetVideoOnlyStreams().GetWithHighestVideoQuality();
                        if (!string.IsNullOrEmpty(videoOnly?.Url)) return videoOnly.Url;
                    }
                    catch { }
                }
            }

            // 3. Fallback to yt-dlp direct muxed stream extraction (handles JS challenges / signature cipher)
            return await TryGetStreamUrlWithYtDlpAsync(videoId, cookies);
        }

        private static async Task<string?> TryGetStreamUrlWithYtDlpAsync(string videoId, IEnumerable<Cookie>? cookies = null)
        {
            if (string.IsNullOrWhiteSpace(videoId)) return null;

            string? tempCookieFile = null;
            try
            {
                if (cookies != null && cookies.Any())
                {
                    tempCookieFile = DownloadService.WriteNetscapeCookieFile(cookies);
                }

                if (!string.IsNullOrWhiteSpace(tempCookieFile))
                {
                    var withCookies = await RunYtDlpGetStreamUrlOnceAsync(videoId, tempCookieFile);
                    if (!string.IsNullOrEmpty(withCookies))
                    {
                        return withCookies;
                    }
                }

                return await RunYtDlpGetStreamUrlOnceAsync(videoId, null);
            }
            catch (Exception ex)
            {
                Debug.WriteLine($"[Vixz] TryGetStreamUrlWithYtDlpAsync error: {ex.Message}");
                return null;
            }
            finally
            {
                try
                {
                    if (!string.IsNullOrWhiteSpace(tempCookieFile) && File.Exists(tempCookieFile))
                    {
                        File.Delete(tempCookieFile);
                    }
                }
                catch { }
            }
        }

        private static async Task<string?> RunYtDlpGetStreamUrlOnceAsync(string videoId, string? cookieFile)
        {
            var cookiesArg = (!string.IsNullOrWhiteSpace(cookieFile) && File.Exists(cookieFile))
                ? $"--cookies \"{cookieFile}\" "
                : "";

            var startInfo = new ProcessStartInfo
            {
                FileName = "python",
                Arguments = $"-m yt_dlp --js-runtimes node --remote-components ejs:github --no-playlist --no-warnings -f \"b[ext=mp4]/b\" -g {cookiesArg}\"https://www.youtube.com/watch?v={videoId}\"",
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false,
                CreateNoWindow = true
            };

            using var process = new Process { StartInfo = startInfo };
            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(15));

            try
            {
                process.Start();
                var stdoutTask = process.StandardOutput.ReadToEndAsync(cts.Token);
                var stderrTask = process.StandardError.ReadToEndAsync(cts.Token);
                await process.WaitForExitAsync(cts.Token);

                var stdout = await stdoutTask;
                _ = await stderrTask;

                if (process.ExitCode != 0 || string.IsNullOrWhiteSpace(stdout))
                {
                    return null;
                }

                foreach (var rawLine in stdout.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
                {
                    var line = rawLine.Trim();
                    if (line.StartsWith("https://", StringComparison.OrdinalIgnoreCase) ||
                        line.StartsWith("http://", StringComparison.OrdinalIgnoreCase))
                    {
                        return line;
                    }
                }

                return null;
            }
            catch (OperationCanceledException)
            {
                try
                {
                    if (!process.HasExited)
                    {
                        process.Kill(entireProcessTree: true);
                    }
                }
                catch { }
                Debug.WriteLine($"[Vixz] yt-dlp stream extraction timed out for {videoId}");
                return null;
            }
            catch (Exception ex)
            {
                Debug.WriteLine($"[Vixz] RunYtDlpGetStreamUrlOnceAsync error: {ex.Message}");
                return null;
            }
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

        private static string FormatDuration(TimeSpan duration)
        {
            return duration.Hours > 0
                ? $"{duration.Hours}:{duration.Minutes:D2}:{duration.Seconds:D2}"
                : $"{duration.Minutes}:{duration.Seconds:D2}";
        }

        public static List<VideoItem> ApplyLocalFilters(
            IEnumerable<VideoItem> videos,
            string? dateFilter,
            string? durationFilter,
            string? sortBy)
        {
            var list = videos.Where(v => !StorageService.IsDisliked(v.Id) && !StorageService.IsDeleted(v.Id)).ToList();

            // 1. Duration & Type Filter
            if (!string.IsNullOrWhiteSpace(durationFilter))
            {
                list = durationFilter switch
                {
                    "shorts" => list.Where(v => v.IsShort || (ParseDurationSeconds(v.DurationText) is > 0 and <= 60)).ToList(),
                    "short" => list.Where(v => ParseDurationSeconds(v.DurationText) is > 0 and < 240).ToList(),
                    "medium" => list.Where(v => ParseDurationSeconds(v.DurationText) is >= 240 and <= 1200).ToList(),
                    "long" => list.Where(v => ParseDurationSeconds(v.DurationText) > 1200).ToList(),
                    "live" => list.Where(v =>
                        string.Equals(v.DurationText, "Live", StringComparison.OrdinalIgnoreCase) ||
                        (!string.IsNullOrEmpty(v.UploadDateText) && v.UploadDateText.Contains("live", StringComparison.OrdinalIgnoreCase) && !v.UploadDateText.Contains("streamed", StringComparison.OrdinalIgnoreCase)) ||
                        (!string.IsNullOrEmpty(v.ViewCountText) && v.ViewCountText.Contains("watching", StringComparison.OrdinalIgnoreCase))).ToList(),
                    _ => list
                };
            }

            // 2. Date Filter
            if (!string.IsNullOrWhiteSpace(dateFilter))
            {
                long? maxAgeSeconds = dateFilter switch
                {
                    "hour" => 3600,
                    "today" => 86400,
                    "week" => 604800,
                    "month" => 2592000,
                    "year" => 31536000,
                    _ => null
                };
                if (maxAgeSeconds.HasValue)
                {
                    list = list.Where(v => ParsePublishedTimeToSeconds(v.UploadDateText) <= maxAgeSeconds.Value).ToList();
                }
            }

            // 3. Sort By
            if (!string.IsNullOrWhiteSpace(sortBy))
            {
                list = sortBy switch
                {
                    "latest" => list.OrderBy(v => ParsePublishedTimeToSeconds(v.UploadDateText)).ToList(),
                    "oldest" => list.OrderByDescending(v => ParsePublishedTimeToSeconds(v.UploadDateText)).ToList(),
                    "views" or "rating" => list.OrderByDescending(v => ParseViewsToNumber(v.ViewCountText))
                                               .ThenBy(v => ParsePublishedTimeToSeconds(v.UploadDateText)).ToList(),
                    "longest" => list.OrderByDescending(v => ParseDurationSeconds(v.DurationText))
                                     .ThenByDescending(v => ParseViewsToNumber(v.ViewCountText)).ToList(),
                    "shortest" => list.OrderBy(v =>
                    {
                        var sec = ParseDurationSeconds(v.DurationText);
                        return sec > 0 ? sec : int.MaxValue;
                    }).ThenBy(v => ParsePublishedTimeToSeconds(v.UploadDateText)).ToList(),
                    _ => list
                };
            }

            return list;
        }

        public static string? BuildYouTubeSearchSpParam(string? dateFilter, string? durationFilter, string? sortBy)
        {
            if (sortBy == "latest") return "CAISAhAB";
            if (sortBy == "views") return "CAM%3D";
            if (sortBy == "rating") return "CAE%3D";
            if (dateFilter == "hour") return "EgIIAQ%3D%3D";
            if (dateFilter == "today") return "EgIIAg%3D%3D";
            if (dateFilter == "week") return "EgIIAw%3D%3D";
            if (dateFilter == "month") return "EgIIBA%3D%3D";
            if (dateFilter == "year") return "EgIIBQ%3D%3D";
            if (durationFilter == "shorts" || durationFilter == "short" || sortBy == "shortest") return "EgQQARgB";
            if (durationFilter == "medium") return "EgQQARgD";
            if (durationFilter == "long" || sortBy == "longest") return "EgQQARgC";
            if (durationFilter == "live") return "EgJAAQ%3D%3D";
            return null;
        }

        public static async Task<List<VideoItem>> GetDeepFilteredFeedAsync(string? dateFilter, string? durationFilter, string? sortBy)
        {
            var seenIds = new HashSet<string>();
            var spParam = BuildYouTubeSearchSpParam(dateFilter, durationFilter, sortBy);

            var subVideosTask = FetchSubscribedProfileFeedAsync(UserProfileData.SubscribedChannels, batchIndex: 0, batchSize: 150);

            var searchQueries = new[] { "breaking news", "trending today", "latest podcast", "technology news" };
            var searchTasks = searchQueries.Select(q => SearchVideosAsync(q, 20, spFilter: spParam)).ToList();

            var allTasks = new List<Task<List<VideoItem>>>(searchTasks) { subVideosTask };

            var aggregated = new List<VideoItem>();
            try
            {
                var batches = await Task.WhenAll(allTasks);
                foreach (var batch in batches)
                {
                    foreach (var video in batch)
                    {
                        if (seenIds.Add(video.Id))
                        {
                            aggregated.Add(video);
                        }
                    }
                }
            }
            catch { }

            return ApplyLocalFilters(aggregated, dateFilter, durationFilter, sortBy);
        }

        public static int ParseDurationSeconds(string dur)
        {
            if (string.IsNullOrWhiteSpace(dur)) return 0;
            var parts = dur.Trim().Split(':');
            if (parts.Length == 2 && int.TryParse(parts[0], out var m) && int.TryParse(parts[1], out var s))
            {
                return (m * 60) + s;
            }
            if (parts.Length == 3 && int.TryParse(parts[0], out var h) && int.TryParse(parts[1], out var m2) && int.TryParse(parts[2], out var s2))
            {
                return (h * 3600) + (m2 * 60) + s2;
            }
            return 0;
        }

        public static double ParseDurationMinutes(string dur)
        {
            var sec = ParseDurationSeconds(dur);
            return sec > 0 ? sec / 60.0 : 10;
        }

        public static long ParsePublishedTimeToSeconds(string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return 100_000_000;
            var clean = text.Replace('\u00A0', ' ').Trim();
            var lower = clean.ToLowerInvariant();

            if (lower.Contains("live") || lower.Contains("watching") || lower.Contains("moment") || lower.Contains("just now")) return 0;
            if (lower.Contains("today")) return 1800;
            if (lower.Contains("yesterday")) return 86400;

            // Matches: "5h ago", "12d ago", "2mo ago", "22m ago", "35s ago", "2 hours ago", "1 day ago", "3 weeks ago", "1 year ago", "55 min ago", "55m ago", "11 min ago"
            var match = Regex.Match(lower, @"(\d+)\s*(s|sec|seconds?|m|min|minutes?|h|hr|hours?|d|days?|w|wk|weeks?|mo|mth|months?|y|yr|years?)\b");
            if (match.Success && int.TryParse(match.Groups[1].Value, out var val))
            {
                var unit = match.Groups[2].Value;
                if (unit.StartsWith("s")) return Math.Max(val, 15);
                if ((unit.StartsWith("m") && !unit.StartsWith("mo") && !unit.StartsWith("mth")) || unit == "min") return val * 60;
                if (unit.StartsWith("h")) return val * 3600;
                if (unit.StartsWith("d")) return val * 86400;
                if (unit.StartsWith("w") || unit == "wk") return val * 604800;
                if (unit.StartsWith("mo") || unit.StartsWith("mth")) return val * 2592000;
                if (unit.StartsWith("y") || unit == "yr") return val * 31536000;
            }

            if (DateTime.TryParse(clean, out var dt))
            {
                var diff = (DateTime.UtcNow - dt.ToUniversalTime()).TotalSeconds;
                return diff > 0 ? (long)diff : 86400;
            }

            return 100_000_000;
        }

        public static long ParseViewsToNumber(string text)
        {
            if (string.IsNullOrWhiteSpace(text)) return 0;
            var match = Regex.Match(text, @"([\d\.]+)\s*([KkMmBb]?)");
            if (!match.Success) return 0;
            if (!double.TryParse(match.Groups[1].Value, out var num)) return 0;
            var mult = match.Groups[2].Value.ToUpperInvariant();
            if (mult == "K") return (long)(num * 1000);
            if (mult == "M") return (long)(num * 1000000);
            if (mult == "B") return (long)(num * 1000000000);
            return (long)num;
        }
    }
}
