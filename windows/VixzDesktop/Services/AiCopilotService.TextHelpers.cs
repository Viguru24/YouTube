using System;
using System.IO;
using System.Collections.Generic;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using Newtonsoft.Json.Linq;
using YoutubeExplode;
using YoutubeExplode.Videos.ClosedCaptions;
using VixzDesktop.Models;

namespace VixzDesktop.Services
{
    public partial class AiCopilotService
    {
        private static string CleanTopicQuery(string title)
        {
            var cleaned = Regex.Replace(title, @"(?i)\b(breaking|alert|exclusive|must watch|live|update|warning|shocking|urgent|dc rocked|watch|official)\b", " ");
            cleaned = Regex.Replace(cleaned, @"[🚨🔥💥⚠️📢🎬🔴]+", " ");
            cleaned = Regex.Replace(cleaned, @"[-—:|.]+", " ");
            cleaned = Regex.Replace(cleaned, @"\s+", " ").Trim();
            return cleaned.Length > 5 ? cleaned : title;
        }

        private static List<string> CleanAndExtractSentences(string text, VideoItem video)
        {
            if (string.IsNullOrWhiteSpace(text)) return new List<string>();

            // Fix notorious YouTube speech-to-text audio corruptions
            text = Regex.Replace(text, @"\bEnthropic\b", "Anthropic", RegexOptions.IgnoreCase);
            text = Regex.Replace(text, @"\bOpen\s*Eye\b", "OpenAI", RegexOptions.IgnoreCase);
            text = Regex.Replace(text, @"\bGBT\s*([0-9]+)\b", "GPT-$1", RegexOptions.IgnoreCase);
            text = Regex.Replace(text, @"\bGBT\b", "GPT", RegexOptions.IgnoreCase);
            text = Regex.Replace(text, @"\bLOD\s+Opus\b", "Claude Opus", RegexOptions.IgnoreCase);
            text = Regex.Replace(text, @"\bDeep\s*Seek\b", "DeepSeek", RegexOptions.IgnoreCase);

            // Strip [annotations] like [music], [laughter], [applause], [inaudible]
            text = Regex.Replace(text, @"\[[^\]]{1,30}\]", " ", RegexOptions.IgnoreCase);

            // Strip >> speaker markers used in auto-captions
            text = Regex.Replace(text, @">>+\s*", " ", RegexOptions.IgnoreCase);

            // Strip URLs and web handles
            text = Regex.Replace(text, @"https?://\S+", " ", RegexOptions.IgnoreCase);
            text = Regex.Replace(text, @"\b[\w\-]+\.(?:com|org|net|io|gov|edu|co|tv|app|me|be|yt|link)/\S*", " ", RegexOptions.IgnoreCase);
            text = Regex.Replace(text, @"@[\w\-]+", " ", RegexOptions.IgnoreCase);

            // Strip filler sounds and transcript artifacts
            text = Regex.Replace(text, @"\b(uh|um|uh-huh|hmm|ugh|ahh?|ohh?|laughter|applause|inaudible|crosstalk)\b", " ", RegexOptions.IgnoreCase);

            // Blacklist: ads, promos, copyright boilerplate, social plugs, affiliate links, and creator gear
            var blacklistRegex = new Regex(
                @"(?i)\b(cashapp|\$|venmo|paypal|donate|donations|patreon|gofundme|crypto|bitcoin|btc|eth|wallet|zelle|" +
                @"copyright disclaimer|section 107|copyright act|fair use|criticism|commentary|news reporting|scholarship|research|" +
                @"non-profit|personal use|no copyright infringement|all rights belong|all rights reserved|respective owners|disclaimer:|the views and opinions|" +
                @"support the channel|support my brand|road to|subscribers?|sub count|hit the bell|leave a comment|like and subscribe|thanks for watching|" +
                @"see you next time|follow me on|follow us on|social media|instagram|twitter|tiktok|facebook|discord|telegram|discount|promo code|sponsored by|" +
                @"affiliate|my affiliate|merch|store|t-shirt|purevpn|expressvpn|nordvpn|surfshark|betterhelp|" +
                @"canon|sony zv|sennheiser|scarlett|rode|shure|camera|microphone|audio interface|tripod)\b"
            );

            // Filler openers that make for useless takeaways
            var fillerOpeners = new Regex(
                @"^(now,?\s*obviously|obviously|all right|alright|okay so|so yeah|yeah so|you know|i mean|right so|well so|now back|back to|" +
                @"and so|but so|so basically|basically|i think|i feel|kind of|sort of|like i said|as i said|" +
                @"and then|and now|and we|so we|so i|so it|so this|so that|so there|so here|" +
                @"now i|now we|now this|now that|in this video|today we|today's video|we've actually got|we have got|welcome back|hey guys|what's up guys)\b",
                RegexOptions.IgnoreCase
            );

            // Split on semicolons, newlines, and sentence boundary punctuation
            var rawSentences = Regex.Split(text, @"[;\n\r]+|[.!?](?:\s+|$)")
                                   .Select(s => s.Trim())
                                   .Where(s => !string.IsNullOrWhiteSpace(s))
                                   .ToList();

            var cleanSentences = new List<string>();
            var seenPrefixes = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

            foreach (var s in rawSentences)
            {
                if (blacklistRegex.IsMatch(s)) continue;

                var cleaned = Regex.Replace(s, @"\s+", " ").Trim();

                // Trim leading conjunctions like "and ", "or ", "why ", "how " if needed
                cleaned = Regex.Replace(cleaned, @"^(?:and|or|plus|also)\s+", "", RegexOptions.IgnoreCase).Trim();

                // Must be at least 6 words
                var wordCount = cleaned.Split(' ', StringSplitOptions.RemoveEmptyEntries).Length;
                if (wordCount < 6) continue;

                // Skip if > 40% of words are single characters
                var singleCharWords = cleaned.Split(' ').Count(w => w.Length == 1);
                if (singleCharWords > wordCount * 0.4) continue;

                if (cleaned.Equals(video.Title, StringComparison.OrdinalIgnoreCase)) continue;

                // Skip ALL CAPS spam
                if (cleaned.Length > 15 && cleaned.ToUpperInvariant() == cleaned && !cleaned.Contains(" ")) continue;

                // Skip pipe-delimited gear and spec lists (e.g. "Canon EOS R | Sony ZV-1 | Sennheiser")
                if (cleaned.Contains("|")) continue;

                // Skip filler openers
                if (fillerOpeners.IsMatch(cleaned)) continue;

                // Strip trailing boilerplate phrases like "and much more"
                cleaned = Regex.Replace(cleaned, @"(?i),?\s*and much more\.?$", "").Trim();

                // Capitalize first letter
                if (char.IsLower(cleaned[0]))
                    cleaned = char.ToUpper(cleaned[0]) + cleaned.Substring(1);

                // Deduplicate by prefix (first 28 chars) to avoid repetitive sentences
                var prefixKey = new string(cleaned.ToLowerInvariant().Where(char.IsLetterOrDigit).Take(28).ToArray());
                if (prefixKey.Length >= 10 && seenPrefixes.Contains(prefixKey))
                    continue;

                seenPrefixes.Add(prefixKey);

                if (!cleanSentences.Contains(cleaned, StringComparer.OrdinalIgnoreCase))
                    cleanSentences.Add(cleaned);
            }

            return cleanSentences;
        }

        private static List<string> DistributeKeyPoints(List<string> cleanSentences, int maxCount)
        {
            var points = new List<string>();
            if (cleanSentences.Count <= maxCount)
            {
                points.AddRange(cleanSentences);
            }
            else
            {
                var step = cleanSentences.Count / (double)maxCount;
                for (int i = 0; i < maxCount; i++)
                {
                    int index = Math.Min(cleanSentences.Count - 1, (int)(i * step));
                    var pt = cleanSentences[index];
                    if (!points.Contains(pt)) points.Add(pt);
                }
            }
            return points;
        }

        private static string FormatTime(TimeSpan ts)
        {
            return ts.Hours > 0
                ? $"{ts.Hours}:{ts.Minutes:D2}:{ts.Seconds:D2}"
                : $"{ts.Minutes:D2}:{ts.Seconds:D2}";
        }
    }
}
