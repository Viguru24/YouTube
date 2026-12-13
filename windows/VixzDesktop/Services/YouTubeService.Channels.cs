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
            var withEp = filtered.Select(v => new
            {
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
    }
}
