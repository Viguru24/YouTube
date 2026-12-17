using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using VixzDesktop.Models;

namespace VixzDesktop.Services
{
    public enum DuplicateMatchKind
    {
        Exact,
        DifferentRendition,
        CoverOrSimilar
    }

    public sealed class DuplicateMatchItem
    {
        public string FilePath { get; set; } = "";
        public string FileName { get; set; } = "";
        public string FolderName { get; set; } = "";
        public string Extension { get; set; } = "";
        public string FileSizeText { get; set; } = "";
        public DuplicateMatchKind MatchKind { get; set; }
        public string MatchBadgeText { get; set; } = "";
        public bool DetectedByJev { get; set; }
        public double Score { get; set; }
    }

    public sealed class DuplicateCheckResult
    {
        public bool HasMatches => Matches.Count > 0;
        public bool UsedJev { get; set; }
        public string CleanIncomingName { get; set; } = "";
        public List<DuplicateMatchItem> Matches { get; set; } = new();
    }

    public static class DuplicateMediaDetector
    {
        private static readonly HashSet<string> MediaExtensions = new(StringComparer.OrdinalIgnoreCase)
        {
            ".mp4", ".mkv", ".webm", ".mov", ".avi", ".mp3", ".m4a", ".opus", ".flac", ".wav"
        };

        private static readonly HashSet<string> StopWords = new(StringComparer.OrdinalIgnoreCase)
        {
            "the", "a", "an", "of", "to", "in", "on", "and", "or", "for", "by",
            "ft", "feat", "featuring", "with", "at", "from", "is", "my", "you", "me", "it"
        };

        private static readonly Regex ParensOrBracketsRegex = new(@"[\(\[【][^()\[\]【】]*[\)\]】]", RegexOptions.Compiled);
        private static readonly Regex TrailingFeatRegex = new(@"\s+(?:ft\.?|feat\.?|featuring)\s+.*$", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex TrailingRenditionWordsRegex = new(
            @"\b(?:live|acoustic|remix|cover|extended|full\s+version|unplugged|remastered|remaster|version\s*\d*|19\d{2}|20\d{2})\b",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);
        private static readonly Regex MultiSpaceRegex = new(@"\s{2,}", RegexOptions.Compiled);

        public static List<string> GetLibraryRootDirectories()
        {
            var raw = new List<string?>
            {
                DownloadService.GetDownloadsFolder(),
                StorageService.Settings.CustomScreenshotPath
            };

            if (StorageService.Settings.CustomFolderPaths != null)
            {
                raw.AddRange(StorageService.Settings.CustomFolderPaths.Values);
            }

            try
            {
                var picVixz = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyPictures), "Vixz");
                raw.Add(picVixz);
            }
            catch { }

            var normalized = new List<string>();
            foreach (var dir in raw)
            {
                if (string.IsNullOrWhiteSpace(dir)) continue;
                try
                {
                    var full = Path.GetFullPath(dir).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
                    if (Directory.Exists(full) && !normalized.Contains(full, StringComparer.OrdinalIgnoreCase))
                    {
                        normalized.Add(full);
                    }
                }
                catch { }
            }

            // Sort shortest-first and drop subdirectories already covered by an ancestor root
            normalized.Sort((a, b) => a.Length.CompareTo(b.Length));
            var roots = new List<string>();
            foreach (var dir in normalized)
            {
                bool isSubdir = roots.Any(r => dir.StartsWith(r + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase));
                if (!isSubdir)
                {
                    roots.Add(dir);
                }
            }

            return roots;
        }

        public static List<string> GetLibraryMediaFiles()
        {
            var files = new List<string>();
            var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

            foreach (var root in GetLibraryRootDirectories())
            {
                CollectMediaFilesSafe(root, files, seen);
            }

            return files;
        }

        private static void CollectMediaFilesSafe(string directory, List<string> output, HashSet<string> seen)
        {
            try
            {
                foreach (var file in Directory.EnumerateFiles(directory))
                {
                    if (file.EndsWith(".part", StringComparison.OrdinalIgnoreCase) ||
                        file.EndsWith(".ytdl", StringComparison.OrdinalIgnoreCase))
                    {
                        continue;
                    }

                    var ext = Path.GetExtension(file);
                    if (!MediaExtensions.Contains(ext)) continue;

                    if (seen.Add(file))
                    {
                        output.Add(file);
                    }
                }
            }
            catch { }

            try
            {
                foreach (var subDir in Directory.EnumerateDirectories(directory))
                {
                    CollectMediaFilesSafe(subDir, output, seen);
                }
            }
            catch { }
        }

        public static string NormalizeKey(string? input)
        {
            if (string.IsNullOrWhiteSpace(input)) return string.Empty;

            var decomposed = input.Normalize(NormalizationForm.FormD);
            var sb = new StringBuilder(decomposed.Length);
            foreach (var ch in decomposed)
            {
                var cat = CharUnicodeInfo.GetUnicodeCategory(ch);
                if (cat == UnicodeCategory.NonSpacingMark) continue;

                if (ch == '&' || ch == '+')
                {
                    sb.Append(" and ");
                }
                else if (char.IsLetterOrDigit(ch))
                {
                    sb.Append(char.ToLowerInvariant(ch));
                }
                else
                {
                    sb.Append(' ');
                }
            }

            return MultiSpaceRegex.Replace(sb.ToString(), " ").Trim();
        }

        private static string StripLeadingThe(string norm)
        {
            if (norm.StartsWith("the ", StringComparison.Ordinal) && norm.Length > 4)
            {
                return norm.Substring(4).Trim();
            }
            return norm;
        }

        private static string StripRenditionModifiers(string song)
        {
            if (string.IsNullOrWhiteSpace(song)) return string.Empty;
            var s = song;
            for (int i = 0; i < 3; i++)
            {
                var next = ParensOrBracketsRegex.Replace(s, " ");
                if (next == s) break;
                s = next;
            }
            s = TrailingFeatRegex.Replace(s, " ");
            s = TrailingRenditionWordsRegex.Replace(s, " ");
            s = MultiSpaceRegex.Replace(s, " ").Trim(' ', '-', '_');
            return string.IsNullOrWhiteSpace(s) ? song : s;
        }

        private static (string ArtistNorm, string CoreSongNorm, string FullNorm) ExtractArtistAndCoreSong(string cleanBaseName)
        {
            var fullNorm = NormalizeKey(cleanBaseName);
            var dashIdx = cleanBaseName.IndexOf(" - ", StringComparison.Ordinal);

            string artistRaw = "";
            string songRaw = cleanBaseName;
            if (dashIdx > 0)
            {
                artistRaw = cleanBaseName.Substring(0, dashIdx);
                songRaw = cleanBaseName.Substring(dashIdx + 3);
            }

            var artistNorm = StripLeadingThe(NormalizeKey(artistRaw));
            var coreSongNorm = StripLeadingThe(NormalizeKey(StripRenditionModifiers(songRaw)));
            if (string.IsNullOrWhiteSpace(coreSongNorm))
            {
                coreSongNorm = StripLeadingThe(NormalizeKey(songRaw));
            }

            return (artistNorm, coreSongNorm, fullNorm);
        }

        private static List<string> MeaningfulTokens(string norm)
        {
            if (string.IsNullOrWhiteSpace(norm)) return new List<string>();
            return norm.Split(' ', StringSplitOptions.RemoveEmptyEntries)
                .Where(t => !StopWords.Contains(t))
                .Distinct(StringComparer.Ordinal)
                .ToList();
        }

        private static double LevenshteinSimilarity(string a, string b)
        {
            if (string.IsNullOrEmpty(a) || string.IsNullOrEmpty(b)) return 0.0;
            if (string.Equals(a, b, StringComparison.Ordinal)) return 1.0;

            int n = a.Length;
            int m = b.Length;
            var prev = new int[m + 1];
            var curr = new int[m + 1];

            for (int j = 0; j <= m; j++) prev[j] = j;

            for (int i = 1; i <= n; i++)
            {
                curr[0] = i;
                for (int j = 1; j <= m; j++)
                {
                    int cost = a[i - 1] == b[j - 1] ? 0 : 1;
                    curr[j] = Math.Min(Math.Min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                }
                (prev, curr) = (curr, prev);
            }

            int dist = prev[m];
            return 1.0 - (double)dist / Math.Max(n, m);
        }

        private static bool ArtistsMatch(string a, string b)
        {
            if (string.IsNullOrEmpty(a) || string.IsNullOrEmpty(b)) return true;
            if (string.Equals(a, b, StringComparison.Ordinal)) return true;

            var aCompact = a.Replace(" ", "", StringComparison.Ordinal);
            var bCompact = b.Replace(" ", "", StringComparison.Ordinal);
            if (string.Equals(aCompact, bCompact, StringComparison.Ordinal)) return true;

            if ((a.Length >= 4 && b.Contains(a, StringComparison.Ordinal)) ||
                (b.Length >= 4 && a.Contains(b, StringComparison.Ordinal)))
            {
                return true;
            }

            return LevenshteinSimilarity(a, b) >= 0.80;
        }

        private static (double Score, DuplicateMatchKind Kind) ScoreCandidate(
            (string ArtistNorm, string CoreSongNorm, string FullNorm) incoming,
            (string ArtistNorm, string CoreSongNorm, string FullNorm) existing)
        {
            var inFullCompact = incoming.FullNorm.Replace(" ", "", StringComparison.Ordinal);
            var exFullCompact = existing.FullNorm.Replace(" ", "", StringComparison.Ordinal);

            if (!string.IsNullOrEmpty(incoming.FullNorm) &&
                (string.Equals(incoming.FullNorm, existing.FullNorm, StringComparison.Ordinal) ||
                 string.Equals(inFullCompact, exFullCompact, StringComparison.Ordinal)))
            {
                return (100.0, DuplicateMatchKind.Exact);
            }

            bool artistMatch = ArtistsMatch(incoming.ArtistNorm, existing.ArtistNorm);
            bool bothHaveArtists = !string.IsNullOrEmpty(incoming.ArtistNorm) && !string.IsNullOrEmpty(existing.ArtistNorm);
            bool sameArtist = bothHaveArtists && artistMatch;

            var inSong = incoming.CoreSongNorm;
            var exSong = existing.CoreSongNorm;

            bool exactSongMatch = !string.IsNullOrEmpty(inSong) && !string.IsNullOrEmpty(exSong) &&
                (string.Equals(inSong, exSong, StringComparison.Ordinal) ||
                 string.Equals(inSong.Replace(" ", "", StringComparison.Ordinal), exSong.Replace(" ", "", StringComparison.Ordinal), StringComparison.Ordinal));

            double songSim = (!string.IsNullOrEmpty(inSong) && !string.IsNullOrEmpty(exSong))
                ? LevenshteinSimilarity(inSong, exSong)
                : 0.0;

            bool songContainment = artistMatch &&
                inSong.Length >= 8 && exSong.Length >= 8 &&
                (inSong.Contains(exSong, StringComparison.Ordinal) || exSong.Contains(inSong, StringComparison.Ordinal));

            if (artistMatch && (exactSongMatch || (inSong.Length >= 5 && exSong.Length >= 5 && songSim >= 0.88) || songContainment))
            {
                return (92.0, DuplicateMatchKind.DifferentRendition);
            }

            bool distinctiveSong = inSong.Length >= 6 && (inSong.Contains(' ') || inSong.Length >= 8);
            if (distinctiveSong && (exactSongMatch || (exSong.Length >= 6 && songSim >= 0.90)))
            {
                return (78.0, DuplicateMatchKind.CoverOrSimilar);
            }

            // Soft candidate signals for Jev review (foreign/alternate titles by same artist, medleys, mashups)
            if (sameArtist)
            {
                return (55.0, DuplicateMatchKind.DifferentRendition);
            }

            var inTokens = MeaningfulTokens(inSong);
            var exTokens = MeaningfulTokens(exSong);
            if (inTokens.Count > 0 && exTokens.Count > 0)
            {
                var shared = inTokens.Intersect(exTokens, StringComparer.Ordinal).ToList();
                bool hasStrongToken = shared.Any(t => t.Length >= 4);
                if (shared.Count >= 2 || hasStrongToken)
                {
                    double overlapRatio = (double)shared.Count / Math.Min(inTokens.Count, exTokens.Count);
                    double score = Math.Clamp(25.0 + overlapRatio * 40.0 + (shared.Count >= 2 ? 10.0 : 0.0), 25.0, 70.0);
                    return (score, DuplicateMatchKind.CoverOrSimilar);
                }
            }

            return (0.0, DuplicateMatchKind.CoverOrSimilar);
        }

        private static string FormatBadge(DuplicateMatchKind kind) => kind switch
        {
            DuplicateMatchKind.Exact => "EXACT MATCH",
            DuplicateMatchKind.DifferentRendition => "DIFFERENT RENDITION",
            DuplicateMatchKind.CoverOrSimilar => "SIMILAR / COVER",
            _ => "MATCH"
        };

        private static string FormatFileSize(string filePath)
        {
            try
            {
                if (!File.Exists(filePath)) return "In Queue";
                var len = new FileInfo(filePath).Length;
                if (len >= 1024L * 1024L * 1024L) return $"{len / (1024.0 * 1024.0 * 1024.0):0.00} GB";
                if (len >= 1024L * 1024L) return $"{len / (1024.0 * 1024.0):0.0} MB";
                if (len >= 1024L) return $"{len / 1024.0:0} KB";
                return $"{len} B";
            }
            catch
            {
                return "";
            }
        }

        private static DuplicateMatchItem BuildMatchItem(string filePath, DuplicateMatchKind kind, double score, bool byJev, string? overrideSizeText = null)
        {
            var fileName = Path.GetFileName(filePath);
            var dir = Path.GetDirectoryName(filePath) ?? "";
            var folderName = Path.GetFileName(dir);
            if (string.IsNullOrWhiteSpace(folderName)) folderName = dir;

            return new DuplicateMatchItem
            {
                FilePath = filePath,
                FileName = fileName,
                FolderName = folderName,
                Extension = Path.GetExtension(filePath).TrimStart('.').ToUpperInvariant(),
                FileSizeText = overrideSizeText ?? FormatFileSize(filePath),
                MatchKind = kind,
                MatchBadgeText = FormatBadge(kind),
                DetectedByJev = byJev,
                Score = score
            };
        }

        public static async Task<DuplicateCheckResult> AnalyzeAsync(VideoItem video, bool useJev = true)
        {
            var cleanIncoming = MediaFilenameHelper.BuildCleanMediaBaseName(
                video?.Title,
                channelTitle: video?.ChannelTitle,
                fallback: "Media");

            var result = new DuplicateCheckResult
            {
                CleanIncomingName = cleanIncoming
            };

            if (video == null) return result;

            var localAnalysis = await Task.Run(() =>
            {
                var incomingKey = ExtractArtistAndCoreSong(cleanIncoming);
                var candidates = new List<(string FilePath, string DisplayName, DuplicateMatchKind Kind, double Score, bool IsExactId)>();
                var seenPaths = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

                // 1. Check active queue & tracked downloaded videos by exact VideoId
                try
                {
                    foreach (var t in DownloadQueueService.Instance.Tasks)
                    {
                        if (!string.Equals(t.VideoId, video.Id, StringComparison.OrdinalIgnoreCase)) continue;
                        if (t.Status == DownloadStatus.Queued || t.Status == DownloadStatus.Downloading)
                        {
                            var qPath = !string.IsNullOrWhiteSpace(t.FilePath)
                                ? t.FilePath
                                : Path.Combine(DownloadService.GetDownloadsFolder(), cleanIncoming + (t.IsVideo ? ".mp4" : ".mp3"));
                            if (seenPaths.Add(qPath))
                            {
                                candidates.Add((qPath, Path.GetFileName(qPath) + " [In Queue]", DuplicateMatchKind.Exact, 100.0, true));
                            }
                        }
                        else if (t.Status == DownloadStatus.Completed && !string.IsNullOrWhiteSpace(t.FilePath) && File.Exists(t.FilePath))
                        {
                            if (seenPaths.Add(t.FilePath))
                            {
                                candidates.Add((t.FilePath, Path.GetFileName(t.FilePath), DuplicateMatchKind.Exact, 100.0, true));
                            }
                        }
                    }
                }
                catch { }

                try
                {
                    var tracked = StorageService.Settings.Downloads?
                        .FirstOrDefault(v => string.Equals(v.Id, video.Id, StringComparison.OrdinalIgnoreCase));
                    if (tracked != null && !string.IsNullOrWhiteSpace(tracked.LocalFilePath) && File.Exists(tracked.LocalFilePath))
                    {
                        if (seenPaths.Add(tracked.LocalFilePath))
                        {
                            candidates.Add((tracked.LocalFilePath, Path.GetFileName(tracked.LocalFilePath), DuplicateMatchKind.Exact, 100.0, true));
                        }
                    }
                }
                catch { }

                // 2. Scan library media files on disk
                foreach (var filePath in GetLibraryMediaFiles())
                {
                    if (!seenPaths.Add(filePath)) continue;

                    var fileName = Path.GetFileName(filePath);
                    var cleanExisting = MediaFilenameHelper.BuildCleanMediaBaseName(Path.GetFileNameWithoutExtension(filePath));
                    var existingKey = ExtractArtistAndCoreSong(cleanExisting);

                    var (score, kind) = ScoreCandidate(incomingKey, existingKey);
                    if (score >= 25.0)
                    {
                        candidates.Add((filePath, fileName, kind, score, false));
                    }
                }

                return candidates
                    .OrderByDescending(c => c.Score)
                    .ThenBy(c => c.DisplayName, StringComparer.OrdinalIgnoreCase)
                    .ToList();
            });

            if (localAnalysis.Count == 0)
            {
                return result;
            }

            if (useJev && JevService.IsConfiguredAndEnabled)
            {
                var jevInputs = localAnalysis
                    .Take(24)
                    .Select(c => (c.FilePath, c.DisplayName))
                    .ToList();

                var jevDecision = await JevService.CheckDuplicateDownloadAsync(
                    video.Title ?? "",
                    video.ChannelTitle ?? "",
                    cleanIncoming,
                    jevInputs);

                if (jevDecision != null)
                {
                    result.UsedJev = true;

                    if (jevDecision.Verdict.Equals("unique_new", StringComparison.OrdinalIgnoreCase))
                    {
                        // Jev suppressed fuzzy false positives, but never override deterministic 100% file/ID matches
                        foreach (var c in localAnalysis.Where(x => x.IsExactId || x.Score >= 100.0).Take(6))
                        {
                            var sizeOverride = c.DisplayName.EndsWith("[In Queue]", StringComparison.Ordinal) ? "In Queue" : null;
                            result.Matches.Add(BuildMatchItem(c.FilePath, DuplicateMatchKind.Exact, c.Score, byJev: false, sizeOverride));
                        }
                        return result;
                    }

                    var verdictLower = jevDecision.Verdict.ToLowerInvariant();
                    var jevKind = verdictLower == "exact_duplicate"
                        ? DuplicateMatchKind.Exact
                        : (verdictLower == "different_rendition" ? DuplicateMatchKind.DifferentRendition : DuplicateMatchKind.CoverOrSimilar);

                    var addedPaths = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                    if (!string.IsNullOrWhiteSpace(jevDecision.MatchedFilePath))
                    {
                        var matchedCand = localAnalysis.FirstOrDefault(c =>
                            string.Equals(c.FilePath, jevDecision.MatchedFilePath, StringComparison.OrdinalIgnoreCase));
                        var sizeOverride = matchedCand.DisplayName != null && matchedCand.DisplayName.EndsWith("[In Queue]", StringComparison.Ordinal)
                            ? "In Queue"
                            : null;
                        result.Matches.Add(BuildMatchItem(jevDecision.MatchedFilePath, jevKind, Math.Max(matchedCand.Score, 85.0), byJev: true, sizeOverride));
                        addedPaths.Add(jevDecision.MatchedFilePath);
                    }

                    foreach (var c in localAnalysis.Where(x => x.IsExactId || x.Score >= 78.0))
                    {
                        if (result.Matches.Count >= 6) break;
                        if (addedPaths.Add(c.FilePath))
                        {
                            var sizeOverride = c.DisplayName.EndsWith("[In Queue]", StringComparison.Ordinal) ? "In Queue" : null;
                            result.Matches.Add(BuildMatchItem(c.FilePath, c.Kind, c.Score, byJev: false, sizeOverride));
                        }
                    }

                    return result;
                }
            }

            // Deterministic local fallback (used when Jev is disabled, offline, or during fast hover/play badge checks)
            foreach (var c in localAnalysis.Where(x => x.IsExactId || x.Score >= 78.0).Take(6))
            {
                var sizeOverride = c.DisplayName.EndsWith("[In Queue]", StringComparison.Ordinal) ? "In Queue" : null;
                result.Matches.Add(BuildMatchItem(c.FilePath, c.Kind, c.Score, byJev: false, sizeOverride));
            }

            return result;
        }

        private static string ComputeDeterministicLocalId(string filePath)
        {
            var bytes = SHA256.HashData(Encoding.UTF8.GetBytes(filePath.ToLowerInvariant()));
            return "local_" + Convert.ToHexString(bytes).Substring(0, 12);
        }

        private static string ResolveLocalThumbnail(string filePath, List<VideoItem> savedDownloads)
        {
            foreach (var imgExt in new[] { ".jpg", ".jpeg", ".png", ".webp" })
            {
                var sibling = Path.ChangeExtension(filePath, imgExt);
                if (!string.IsNullOrEmpty(sibling) && File.Exists(sibling))
                {
                    return sibling;
                }
            }

            var tracked = savedDownloads.FirstOrDefault(d =>
                !string.IsNullOrWhiteSpace(d.LocalFilePath) &&
                string.Equals(d.LocalFilePath, filePath, StringComparison.OrdinalIgnoreCase) &&
                !string.IsNullOrWhiteSpace(d.ThumbnailUrl));
            return tracked?.ThumbnailUrl ?? string.Empty;
        }

        public static List<VideoItem> SearchLocalLibrary(string query, int maxResults = 12)
        {
            var results = new List<VideoItem>();
            var normQuery = NormalizeKey(query);
            if (string.IsNullOrWhiteSpace(normQuery)) return results;

            var queryTokens = MeaningfulTokens(normQuery);
            if (queryTokens.Count == 0)
            {
                queryTokens = normQuery.Split(' ', StringSplitOptions.RemoveEmptyEntries)
                    .Distinct(StringComparer.Ordinal)
                    .ToList();
            }
            if (queryTokens.Count == 0) return results;

            var savedDownloads = new List<VideoItem>();
            try
            {
                if (StorageService.Settings.Downloads != null)
                {
                    savedDownloads = StorageService.Settings.Downloads.ToList();
                }
            }
            catch { }

            var scored = new List<(string FilePath, string FileName, double Score)>();

            foreach (var filePath in GetLibraryMediaFiles())
            {
                var baseName = Path.GetFileNameWithoutExtension(filePath);
                var normName = NormalizeKey(baseName);
                if (string.IsNullOrEmpty(normName)) continue;

                double score = 0;
                if (normName.Contains(normQuery, StringComparison.Ordinal))
                {
                    score = string.Equals(normName, normQuery, StringComparison.Ordinal) ? 105.0 : 100.0;
                }
                else
                {
                    var fileTokens = normName.Split(' ', StringSplitOptions.RemoveEmptyEntries)
                        .ToHashSet(StringComparer.Ordinal);
                    int matched = 0;
                    bool hasStrongMatch = false;

                    foreach (var qt in queryTokens)
                    {
                        bool tokenHit = fileTokens.Contains(qt) ||
                            (qt.Length >= 4 && normName.Contains(qt, StringComparison.Ordinal));
                        if (tokenHit)
                        {
                            matched++;
                            if (qt.Length >= 4) hasStrongMatch = true;
                        }
                    }

                    if (matched == queryTokens.Count)
                    {
                        score = 85.0 + (10.0 * matched / Math.Max(1, fileTokens.Count));
                    }
                    else if (queryTokens.Count > 1 && matched > 0 && hasStrongMatch)
                    {
                        double overlap = (double)matched / queryTokens.Count;
                        if (overlap >= 0.5)
                        {
                            score = 40.0 + 35.0 * overlap;
                        }
                    }
                }

                if (score >= 50.0)
                {
                    scored.Add((filePath, Path.GetFileName(filePath), score));
                }
            }

            foreach (var item in scored
                .OrderByDescending(x => x.Score)
                .ThenBy(x => x.FileName, StringComparer.OrdinalIgnoreCase)
                .Take(maxResults))
            {
                var dir = Path.GetDirectoryName(item.FilePath) ?? "";
                var folderName = Path.GetFileName(dir);
                if (string.IsNullOrWhiteSpace(folderName)) folderName = dir;
                var ext = Path.GetExtension(item.FilePath).TrimStart('.').ToUpperInvariant();
                var uploadDate = "";
                try
                {
                    uploadDate = File.GetLastWriteTime(item.FilePath).ToString("yyyy-MM-dd");
                }
                catch { }

                results.Add(new VideoItem
                {
                    Id = ComputeDeterministicLocalId(item.FilePath),
                    Title = Path.GetFileNameWithoutExtension(item.FilePath),
                    ChannelTitle = $"💾 Local Library • {folderName}",
                    DurationText = ext,
                    UploadDateText = uploadDate,
                    ViewCountText = FormatFileSize(item.FilePath),
                    ThumbnailUrl = ResolveLocalThumbnail(item.FilePath, savedDownloads),
                    LocalFilePath = item.FilePath,
                    IsDownloaded = true,
                    LibraryBadgeText = "✓ In Library",
                    IsSimilarLibraryMatch = false,
                    LibraryMatchTooltip = $"Play local file: {item.FilePath}"
                });
            }

            return results;
        }

        public static void AnnotateSearchResults(IEnumerable<VideoItem> onlineVideos)
        {
            if (onlineVideos == null) return;

            var mediaFiles = GetLibraryMediaFiles();
            if (mediaFiles.Count == 0) return;

            var indexed = new List<(string FilePath, string FileName, (string ArtistNorm, string CoreSongNorm, string FullNorm) Key)>(mediaFiles.Count);
            foreach (var filePath in mediaFiles)
            {
                var fileName = Path.GetFileName(filePath);
                var cleanExisting = MediaFilenameHelper.BuildCleanMediaBaseName(Path.GetFileNameWithoutExtension(filePath));
                indexed.Add((filePath, fileName, ExtractArtistAndCoreSong(cleanExisting)));
            }

            foreach (var v in onlineVideos)
            {
                if (v == null || v.IsDownloaded || !string.IsNullOrWhiteSpace(v.LocalFilePath))
                    continue;

                var cleanIncoming = MediaFilenameHelper.BuildCleanMediaBaseName(v.Title, channelTitle: v.ChannelTitle, fallback: "Media");
                var incomingKey = ExtractArtistAndCoreSong(cleanIncoming);

                double bestScore = 0;
                string bestFileName = "";

                foreach (var entry in indexed)
                {
                    var (score, _) = ScoreCandidate(incomingKey, entry.Key);
                    if (score > bestScore)
                    {
                        bestScore = score;
                        bestFileName = entry.FileName;
                        if (bestScore >= 100.0) break;
                    }
                }

                if (bestScore >= 92.0)
                {
                    v.LibraryBadgeText = "✓ In Library";
                    v.IsSimilarLibraryMatch = false;
                    v.LibraryMatchTooltip = $"Already in library: {bestFileName}";
                }
                else if (bestScore >= 78.0)
                {
                    v.LibraryBadgeText = "≈ Similar";
                    v.IsSimilarLibraryMatch = true;
                    v.LibraryMatchTooltip = $"Similar song in library: {bestFileName}";
                }
            }
        }
    }
}
