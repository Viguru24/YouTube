using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using VixzDesktop.Models;

namespace VixzDesktop.Services
{
    public partial class YouTubeService
    {
        private static string FormatViews(long views)
        {
            if (views < 0) return "";
            if (views >= 1_000_000_000) return $"{views / 1_000_000_000.0:0.#}B views";
            if (views >= 1_000_000) return $"{views / 1_000_000.0:0.#}M views";
            if (views >= 1_000) return $"{views / 1_000.0:0.#}K views";
            return $"{views} views";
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
