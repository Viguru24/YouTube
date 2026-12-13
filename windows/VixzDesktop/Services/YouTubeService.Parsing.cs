using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.RegularExpressions;
using Newtonsoft.Json.Linq;
using VixzDesktop.Models;

namespace VixzDesktop.Services
{
    public partial class YouTubeService
    {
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
    }
}
