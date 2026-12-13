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
        private static readonly YoutubeClient _client = new YoutubeClient();
        private static readonly HttpClient _httpClient = CreateHttpClient(timeoutSeconds: 10);
        private static readonly HttpClient _llmHttpClient = CreateHttpClient(timeoutSeconds: 30);

        // Cache: videoId → summary, so switching videos doesn't re-fetch
        private static readonly Dictionary<string, VideoSummaryResult> _summaryCache = new();

        private static HttpClient CreateHttpClient(int timeoutSeconds = 10)
        {
            var handler = new HttpClientHandler
            {
                AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate | DecompressionMethods.Brotli
            };
            var client = new HttpClient(handler);
            client.DefaultRequestHeaders.Add("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36");
            client.DefaultRequestHeaders.Add("Accept-Language", "en-US,en;q=0.9");
            client.Timeout = TimeSpan.FromSeconds(timeoutSeconds);
            return client;
        }

        public static async Task<AiCommandResult> ProcessCommandAsync(
            string prompt, 
            VideoItem? currentPlayingVideo, 
            Func<string, Task<string>>? webViewTranscriptFetcher = null)
        {
            if (string.IsNullOrWhiteSpace(prompt))
            {
                return new AiCommandResult
                {
                    Type = AiCommandType.GeneralAnswer,
                    ResponseMessage = "Please type or speak anything! Ask me about the current video, search the web, ask general knowledge, or control playback."
                };
            }

            var cleanPrompt = prompt.Trim();
            var lower = cleanPrompt.ToLowerInvariant();

            // 1. Playback Controls (Pause / Resume / Seek / Sleep Timer)
            if (lower == "pause" || lower == "stop" || lower == "stop video" || lower == "pause video" || lower == "freeze")
            {
                return new AiCommandResult { Type = AiCommandType.ControlPause, ResponseMessage = "⏸️ Playback paused." };
            }

            if (lower == "play" || lower == "resume" || lower == "unpause" || lower == "continue")
            {
                return new AiCommandResult { Type = AiCommandType.ControlPlay, ResponseMessage = "▶️ Playback resumed." };
            }

            var timerMatch = Regex.Match(lower, @"(?:sleep\s*timer|stop|turn\s*off|sleep)\s*(?:in|for)?\s*(\d+)\s*(?:min|minutes|m)?", RegexOptions.IgnoreCase);
            if (timerMatch.Success && int.TryParse(timerMatch.Groups[1].Value, out int minutes))
            {
                return new AiCommandResult
                {
                    Type = AiCommandType.SetSleepTimer,
                    TimerMinutes = minutes,
                    ResponseMessage = $"🌙 Sleep timer armed for **{minutes} minutes**."
                };
            }

            var seekForwardMatch = Regex.Match(lower, @"(?:skip|forward|jump)\s*(?:ahead)?\s*(\d+)\s*(?:s|sec|seconds)?", RegexOptions.IgnoreCase);
            if (seekForwardMatch.Success && double.TryParse(seekForwardMatch.Groups[1].Value, out double fwdSec))
            {
                return new AiCommandResult
                {
                    Type = AiCommandType.ControlSeek,
                    SeekSeconds = fwdSec,
                    ResponseMessage = $"⏩ Skipped forward **+{fwdSec}s**."
                };
            }

            var seekBackMatch = Regex.Match(lower, @"(?:rewind|back|go back)\s*(\d+)\s*(?:s|sec|seconds)?", RegexOptions.IgnoreCase);
            if (seekBackMatch.Success && double.TryParse(seekBackMatch.Groups[1].Value, out double backSec))
            {
                return new AiCommandResult
                {
                    Type = AiCommandType.ControlSeek,
                    SeekSeconds = -backSec,
                    ResponseMessage = $"⏪ Jumped back **-{backSec}s**."
                };
            }

            // 2. Video Summarization / Transcription Command
            if (lower.Contains("summar") || lower.Contains("tl;dr") || lower.Contains("explain this video") || lower.Contains("tldr")
                || lower.Contains("transcript") || lower.Contains("transcri") || lower.Contains("full text") || lower.Contains("give me the full"))
            {
                if (currentPlayingVideo == null)
                {
                    return new AiCommandResult
                    {
                        Type = AiCommandType.GeneralAnswer,
                        ResponseMessage = "⚠️ No video is currently playing to summarize. Play a video first, then ask me to summarize it!"
                    };
                }

                var sum = await GenerateSummaryAsync(currentPlayingVideo, webViewTranscriptFetcher);
                return new AiCommandResult
                {
                    Type = AiCommandType.Summarize,
                    TargetVideo = currentPlayingVideo,
                    Summary = sum,
                    ResponseMessage = $"✨ Summarizing **{currentPlayingVideo.Title}**..."
                };
            }

            // 3. Video Q&A ("Chat with Video")
            bool isVideoQuestion = currentPlayingVideo != null && (
                lower.Contains("in this video") || lower.Contains("this video") || 
                lower.Contains("he say") || lower.Contains("she say") || lower.Contains("they say") || 
                lower.Contains("did he") || lower.Contains("did she") || lower.Contains("speaker") ||
                lower.Contains("mention") || lower.Contains("timestamp") || lower.Contains("where does") ||
                lower.StartsWith("what does") || lower.StartsWith("why does") || lower.StartsWith("how does")
            );

            if (isVideoQuestion && currentPlayingVideo != null)
            {
                var videoQna = await AnswerVideoQuestionAsync(cleanPrompt, currentPlayingVideo, webViewTranscriptFetcher);
                if (videoQna != null)
                {
                    return videoQna;
                }
            }

            // 4. Play Specific Video Query (e.g. "play latest lo-fi beats", "watch tech news")
            var playMatch = Regex.Match(lower, @"^(?:play|watch|open|start)\s*(?:the)?\s*(?:latest|newest|today's)?\s*(.+)", RegexOptions.IgnoreCase);
            if (playMatch.Success && !lower.Contains("?"))
            {
                var target = playMatch.Groups[1].Value.Trim();
                if (target.Length >= 2 && target != "this" && target != "video")
                {
                    var results = await YouTubeService.SearchVideosAsync(target, 15, sortByUploadDate: true);
                    if (results.Count > 0)
                    {
                        var sortedResults = YouTubeService.ApplyLocalFilters(results, null, null, "latest");
                        var topVideo = sortedResults.FirstOrDefault() ?? results[0];

                        return new AiCommandResult
                        {
                            Type = AiCommandType.PlayVideo,
                            TargetVideo = topVideo,
                            ResponseMessage = $"▶️ Playing the latest video from **{topVideo.ChannelTitle}**:\n*{topVideo.Title}* ({topVideo.UploadDateText})"
                        };
                    }
                }
            }

            // 5. Search Feed / Video Lookup Command
            var explicitSearchMatch = Regex.Match(lower, @"^(?:search|find|show me|look for)\s+(.+)", RegexOptions.IgnoreCase);
            if (explicitSearchMatch.Success && !lower.Contains("who") && !lower.Contains("what") && !lower.Contains("why") && !lower.Contains("is there"))
            {
                var q = explicitSearchMatch.Groups[1].Value.Trim();
                string? sp = null;
                if (lower.Contains("today")) sp = "EgIIAg%3D%3D";
                else if (lower.Contains("this week")) sp = "EgIIAw%3D%3D";
                else if (lower.Contains("short")) sp = "EgQQARgB";
                else if (lower.Contains("long")) sp = "EgQQARgC";

                return new AiCommandResult
                {
                    Type = AiCommandType.SearchFeed,
                    SearchQuery = q,
                    SpFilter = sp,
                    ResponseMessage = $"🔍 Searching for **\"{q}\"**..."
                };
            }

            // 6. Real Conversational LLM Brain (Groq / Gemini / OpenAI)
            var apiKey = StorageService.Settings.GeminiApiKey;
            if (!string.IsNullOrWhiteSpace(apiKey))
            {
                var llmResult = await QueryLlmBrainAsync(cleanPrompt, currentPlayingVideo, apiKey);
                if (llmResult != null)
                {
                    return llmResult;
                }
            }

            // 7. Live Web Knowledge Engine (Zero-Config Built-In Chatbot)
            var webResult = await QueryLiveWebKnowledgeAsync(cleanPrompt);
            if (webResult != null)
            {
                return webResult;
            }

            // 8. Conversational Fallback
            return new AiCommandResult
            {
                Type = AiCommandType.ChatAnswer,
                ResponseMessage = $"🤖 I'm your Vixz AI Assistant! You can ask me questions about current events, search for topics, ask about the current video, or use commands like *\"Summarise this video\"* and *\"Play Lofi chill music\"*."
            };
        }

        public static async Task<AiCommandResult?> QueryLiveWebKnowledgeAsync(string query)
        {
            try
            {
                var encodedQuery = WebUtility.UrlEncode(query);
                var searchUrl = $"https://html.duckduckgo.com/html/?q={encodedQuery}";

                var html = await _httpClient.GetStringAsync(searchUrl);
                var snippetMatches = Regex.Matches(html, @"<a class=""result__snippet[^>]*>(.*?)</a>", RegexOptions.Singleline);
                var titleMatches = Regex.Matches(html, @"<a class=""result__url[^>]*>(.*?)</a>", RegexOptions.Singleline);

                var cleanSnippets = new List<string>();
                for (int i = 0; i < snippetMatches.Count && cleanSnippets.Count < 5; i++)
                {
                    var raw = snippetMatches[i].Groups[1].Value;
                    var clean = Regex.Replace(raw, @"<[^>]+>", " ");
                    clean = WebUtility.HtmlDecode(WebUtility.HtmlDecode(clean)).Trim();
                    clean = Regex.Replace(clean, @"&#(?:39|x27);", "'", RegexOptions.IgnoreCase);
                    clean = Regex.Replace(clean, @"&#(?:34|x22);", "\"", RegexOptions.IgnoreCase);
                    clean = Regex.Replace(clean, @"&#(?:38|x26);", "&", RegexOptions.IgnoreCase);
                    clean = Regex.Replace(clean, @"\s+", " ").Trim();
                    if (clean.Length > 25 && !cleanSnippets.Contains(clean))
                    {
                        cleanSnippets.Add(clean);
                    }
                }

                if (cleanSnippets.Count == 0) return null;

                // Synthesize the primary direct answer
                var primaryAnswer = cleanSnippets[0];

                // Gather key points from subsequent snippets
                var facts = new List<string>();
                for (int i = 1; i < cleanSnippets.Count; i++)
                {
                    var s = cleanSnippets[i];
                    if (s.Length > 180) s = s.Substring(0, 177) + "...";
                    facts.Add(s);
                }

                return new AiCommandResult
                {
                    Type = AiCommandType.ChatAnswer,
                    ResponseMessage = primaryAnswer,
                    WebFacts = facts,
                    SourceCitation = "Live Web Intelligence"
                };
            }
            catch
            {
                return null;
            }
        }

        public static async Task<AiCommandResult?> AnswerVideoQuestionAsync(
            string question, 
            VideoItem video, 
            Func<string, Task<string>>? webViewTranscriptFetcher)
        {
            try
            {
                string rawTranscript = "";
                if (webViewTranscriptFetcher != null)
                {
                    try { rawTranscript = await webViewTranscriptFetcher(video.Id); } catch { }
                }

                if (string.IsNullOrWhiteSpace(rawTranscript))
                {
                    return null;
                }

                // Extract keywords from question
                var stopWords = new HashSet<string>(StringComparer.OrdinalIgnoreCase) { "what", "where", "when", "why", "how", "who", "does", "did", "say", "about", "the", "in", "this", "video", "mention", "is", "a", "an", "and", "or", "of", "to" };
                var keywords = question.Split(new[] { ' ', '?', '!', ',', '.' }, StringSplitOptions.RemoveEmptyEntries)
                                       .Where(w => w.Length > 2 && !stopWords.Contains(w))
                                       .ToList();

                if (keywords.Count == 0) return null;

                // Scan transcript sentences
                var sentences = rawTranscript.Split(new[] { '.', '!', '?' }, StringSplitOptions.RemoveEmptyEntries)
                                             .Select(s => s.Trim())
                                             .Where(s => s.Length > 20)
                                             .ToList();

                var matchingSentences = new List<(string Sentence, int Score)>();
                foreach (var s in sentences)
                {
                    int score = 0;
                    foreach (var kw in keywords)
                    {
                        if (s.IndexOf(kw, StringComparison.OrdinalIgnoreCase) >= 0) score++;
                    }
                    if (score > 0)
                    {
                        matchingSentences.Add((s, score));
                    }
                }

                if (matchingSentences.Count == 0) return null;

                var topMatches = matchingSentences.OrderByDescending(m => m.Score).Take(3).Select(m => m.Sentence).ToList();
                var answerText = $"Regarding your question about **{string.Join(", ", keywords)}** in *{video.Title}*:\n\n" + string.Join(". ", topMatches) + ".";

                return new AiCommandResult
                {
                    Type = AiCommandType.VideoQna,
                    ResponseMessage = answerText,
                    TargetVideo = video
                };
            }
            catch
            {
                return null;
            }
        }

        // FreeLLMAPI runs permanently on the Ra VPS (Docker, restart: unless-stopped). Override with VIXZ_FREELLMAPI_URL.
        public static string FreeLlmApiBaseUrl =>
            (Environment.GetEnvironmentVariable("VIXZ_FREELLMAPI_URL") ?? "http://100.74.188.94:3001").TrimEnd('/');

    }
}
