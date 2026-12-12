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
    public enum AiCommandType
    {
        PlayVideo,
        Summarize,
        ControlSeek,
        ControlPause,
        ControlPlay,
        SetSleepTimer,
        SearchFeed,
        ChatAnswer,
        VideoQna,
        GeneralAnswer
    }

    public class AiCommandResult
    {
        public AiCommandType Type { get; set; }
        public string ResponseMessage { get; set; } = "";
        public VideoItem? TargetVideo { get; set; }
        public double? SeekSeconds { get; set; }
        public int? TimerMinutes { get; set; }
        public string SearchQuery { get; set; } = "";
        public string? SpFilter { get; set; }
        public VideoSummaryResult? Summary { get; set; }
        public List<string> WebFacts { get; set; } = new List<string>();
        public List<TimestampChapter> TimestampJumps { get; set; } = new List<TimestampChapter>();
        public string? SourceCitation { get; set; }
    }

    public class VideoSummaryResult
    {
        public string VideoId { get; set; } = "";
        public string VideoTitle { get; set; } = "";
        public string ChannelTitle { get; set; } = "";
        public string Tldr { get; set; } = "";
        public List<string> KeyTakeaways { get; set; } = new List<string>();
        public List<TimestampChapter> Chapters { get; set; } = new List<TimestampChapter>();
        public bool HasTranscript { get; set; }
        public string? SourceCitation { get; set; }
        public string? AuthWarning { get; set; }
    }

    public class TimestampChapter
    {
        public double Seconds { get; set; }
        public string TimeFormatted { get; set; } = "";
        public string Title { get; set; } = "";
    }

    public class AiCopilotService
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

        public static string? TryDetectLocalFreeLlmApiKey()
        {
            try
            {
                var appData = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
                var dbPath = Path.Combine(appData, "FreeLLMAPI", "freeapi.db");
                if (File.Exists(dbPath))
                {
                    using var stream = new FileStream(dbPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite);
                    using var reader = new StreamReader(stream, Encoding.UTF8);
                    var content = reader.ReadToEnd();
                    var match = Regex.Match(content, @"freellmapi-[a-f0-9]{48}", RegexOptions.IgnoreCase);
                    if (match.Success)
                    {
                        return match.Value;
                    }
                }
            }
            catch { }
            return null;
        }

        public static async Task<(bool Success, string Message, string? ResolvedKey)> ValidateApiKeyAsync(string? rawKey)
        {
            if (string.IsNullOrWhiteSpace(rawKey))
            {
                // If empty, check if we can auto-detect a local FreeLLMAPI key
                var autoKey = TryDetectLocalFreeLlmApiKey();
                if (!string.IsNullOrWhiteSpace(autoKey))
                {
                    rawKey = autoKey;
                }
                else
                {
                    return (false, "Please enter an API key first.", null);
                }
            }

            var key = rawKey.Trim();

            // Auto-resolve if user pasted the npx setup command or port instead of just the key
            if (key.Contains("freellmapi", StringComparison.OrdinalIgnoreCase) || key.Contains("31415"))
            {
                var detected = TryDetectLocalFreeLlmApiKey();
                if (!string.IsNullOrWhiteSpace(detected))
                {
                    key = detected;
                }
            }

            try
            {
                if (key.StartsWith("gsk_", StringComparison.OrdinalIgnoreCase))
                {
                    using var req = new HttpRequestMessage(HttpMethod.Post, "https://api.groq.com/openai/v1/chat/completions");
                    req.Headers.Add("Authorization", "Bearer " + key);
                    var payload = new { model = "llama-3.1-8b-instant", messages = new[] { new { role = "user", content = "ping" } }, max_tokens = 2 };
                    req.Content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");
                    var resp = await _llmHttpClient.SendAsync(req);
                    if (resp.IsSuccessStatusCode)
                    {
                        return (true, "✅ Connected to Groq (llama-3.1-8b) successfully!", key);
                    }
                    var body = await resp.Content.ReadAsStringAsync();
                    if (resp.StatusCode == HttpStatusCode.Forbidden || resp.StatusCode == HttpStatusCode.Unauthorized)
                    {
                        if (body.Contains("check your network settings", StringComparison.OrdinalIgnoreCase) || body.Contains("Access denied", StringComparison.OrdinalIgnoreCase))
                        {
                            return (false, "❌ Groq returned 403: Network/region is blocked by Groq Cloudflare. Please switch to Google Gemini (free) or disable VPN.", key);
                        }
                        return (false, $"❌ Groq rejected key: HTTP {(int)resp.StatusCode} {resp.StatusCode}.", key);
                    }
                    return (false, $"❌ Groq returned HTTP {(int)resp.StatusCode}.", key);
                }
                else if (key.StartsWith("sk-", StringComparison.OrdinalIgnoreCase))
                {
                    using var req = new HttpRequestMessage(HttpMethod.Post, "https://api.openai.com/v1/chat/completions");
                    req.Headers.Add("Authorization", "Bearer " + key);
                    var payload = new { model = "gpt-4o-mini", messages = new[] { new { role = "user", content = "ping" } }, max_tokens = 2 };
                    req.Content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");
                    var resp = await _llmHttpClient.SendAsync(req);
                    if (resp.IsSuccessStatusCode)
                    {
                        return (true, "✅ Connected to OpenAI (GPT-4o-mini) successfully!", key);
                    }
                    return (false, $"❌ OpenAI returned HTTP {(int)resp.StatusCode}: {(resp.StatusCode == HttpStatusCode.Unauthorized ? "Invalid key" : resp.StatusCode.ToString())}.", key);
                }
                else if (key.StartsWith("freellma", StringComparison.OrdinalIgnoreCase))
                {
                    // FreeLLMAPI — OpenAI-compatible local proxy at http://127.0.0.1:31415 using 'auto' model
                    try
                    {
                        using var req = new HttpRequestMessage(HttpMethod.Post, FreeLlmApiBaseUrl + "/v1/chat/completions");
                        req.Headers.Add("Authorization", "Bearer " + key);
                        var payload = new { model = "auto", messages = new[] { new { role = "user", content = "ping" } }, max_tokens = 4 };
                        req.Content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");
                        var resp = await _llmHttpClient.SendAsync(req);
                        if (resp.IsSuccessStatusCode)
                        {
                            return (true, "✅ Connected to FreeLLMAPI (auto routing) at " + FreeLlmApiBaseUrl + "!", key);
                        }
                        var body = await resp.Content.ReadAsStringAsync();
                        return (false, $"❌ FreeLLMAPI returned HTTP {(int)resp.StatusCode}. Check the key and the VPS FreeLLMAPI container.", key);
                    }
                    catch (HttpRequestException)
                    {
                        return (false, "❌ FreeLLMAPI is not reachable at " + FreeLlmApiBaseUrl + ". Check the VPS container (freellmapi-freellmapi-1) and Tailscale/LAN.", key);
                    }
                }
                else
                {
                    // Google Gemini
                    foreach (var model in new[] { "gemini-2.0-flash", "gemini-1.5-flash" })
                    {
                        var endpoint = $"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={key}";
                        var payload = new { contents = new[] { new { parts = new[] { new { text = "ping" } } } } };
                        var resp = await _llmHttpClient.PostAsync(endpoint, new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json"));
                        if (resp.IsSuccessStatusCode)
                        {
                            return (true, $"✅ Connected to Google Gemini ({model}) successfully!", key);
                        }
                        if (resp.StatusCode == HttpStatusCode.Unauthorized || resp.StatusCode == HttpStatusCode.Forbidden)
                        {
                            return (false, $"❌ Google Gemini returned HTTP {(int)resp.StatusCode}: Key is invalid or API is not enabled.", key);
                        }
                    }
                    return (false, "❌ Could not validate key with any known provider.", key);
                }
            }
            catch (Exception ex)
            {
                return (false, $"❌ Network error: {ex.Message}", null);
            }
        }

        private static readonly List<(string Role, string Content)> _conversationHistory = new List<(string Role, string Content)>();

        public static async Task<AiCommandResult?> QueryLlmBrainAsync(string prompt, VideoItem? currentVideo, string apiKey)
        {
            try
            {
                apiKey = apiKey.Trim();

                // 1. Groq Provider (Keys starting with gsk_)
                if (apiKey.StartsWith("gsk_", StringComparison.OrdinalIgnoreCase))
                {
                    var systemMsg = "You are Vixz AI, an intelligent, lightning-fast AI assistant integrated inside Vixz Desktop, a modern YouTube player app on Windows. Be direct, clear, highly accurate, concise, and helpful.";
                    if (currentVideo != null)
                    {
                        systemMsg += $"\n[Context: The user is currently watching video \"{currentVideo.Title}\" by channel \"{currentVideo.ChannelTitle}\" (Duration: {currentVideo.DurationText})]";
                    }

                    var messages = new List<object>
                    {
                        new { role = "system", content = systemMsg }
                    };

                    // Add past conversation turns for multi-turn conversational memory
                    foreach (var turn in _conversationHistory.TakeLast(6))
                    {
                        messages.Add(new { role = turn.Role, content = turn.Content });
                    }

                    messages.Add(new { role = "user", content = prompt });

                    foreach (var groqModel in new[] { "llama-3.3-70b-versatile", "llama-3.1-8b-instant" })
                    {
                        using var req = new HttpRequestMessage(HttpMethod.Post, "https://api.groq.com/openai/v1/chat/completions");
                        req.Headers.Add("Authorization", "Bearer " + apiKey);

                        var payload = new
                        {
                            model = groqModel,
                            messages = messages,
                            temperature = 0.5,
                            max_tokens = 600
                        };

                        req.Content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");
                        var resp = await _httpClient.SendAsync(req);
                        if (resp.IsSuccessStatusCode)
                        {
                            var json = await resp.Content.ReadAsStringAsync();
                            var jObj = JObject.Parse(json);
                            var aiText = (string?)jObj["choices"]?[0]?["message"]?["content"];
                            if (!string.IsNullOrWhiteSpace(aiText))
                            {
                                var trimmed = aiText.Trim();
                                _conversationHistory.Add(("user", prompt));
                                _conversationHistory.Add(("assistant", trimmed));
                                if (_conversationHistory.Count > 20) _conversationHistory.RemoveRange(0, 4);

                                return new AiCommandResult
                                {
                                    Type = AiCommandType.ChatAnswer,
                                    ResponseMessage = trimmed,
                                    SourceCitation = $"Groq {groqModel}"
                                };
                            }
                        }
                        else if (resp.StatusCode == HttpStatusCode.Unauthorized || resp.StatusCode == HttpStatusCode.Forbidden)
                        {
                            var errBody = "";
                            try { errBody = await resp.Content.ReadAsStringAsync(); } catch { }
                            string detail = "Invalid or restricted API key.";
                            if (errBody.Contains("check your network settings", StringComparison.OrdinalIgnoreCase) || errBody.Contains("Access denied", StringComparison.OrdinalIgnoreCase))
                            {
                                detail = "Groq Cloudflare blocked this network/region (403 Forbidden). We recommend switching to a free Google Gemini key in AI Settings (⚙️).";
                            }
                            return new AiCommandResult
                            {
                                Type = AiCommandType.ChatAnswer,
                                ResponseMessage = $"⚠️ **Groq Notice**: {detail}\n\nFalling back to built-in web intelligence..."
                            };
                        }
                    }
                }
                // 2. OpenAI Provider (Keys starting with sk-)
                else if (apiKey.StartsWith("sk-", StringComparison.OrdinalIgnoreCase))
                {
                    using var req = new HttpRequestMessage(HttpMethod.Post, "https://api.openai.com/v1/chat/completions");
                    req.Headers.Add("Authorization", "Bearer " + apiKey);

                    var systemMsg = "You are Vixz AI, an intelligent, helpful AI assistant integrated inside Vixz Desktop. Be direct, clear, concise, and helpful.";
                    if (currentVideo != null)
                    {
                        systemMsg += $"\n[Context: Currently watching \"{currentVideo.Title}\" by \"{currentVideo.ChannelTitle}\"]";
                    }

                    var messages = new List<object> { new { role = "system", content = systemMsg } };
                    foreach (var turn in _conversationHistory.TakeLast(6))
                    {
                        messages.Add(new { role = turn.Role, content = turn.Content });
                    }
                    messages.Add(new { role = "user", content = prompt });

                    var payload = new
                    {
                        model = "gpt-4o-mini",
                        messages = messages,
                        temperature = 0.5,
                        max_tokens = 600
                    };

                    req.Content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");
                    var resp = await _httpClient.SendAsync(req);
                    if (resp.IsSuccessStatusCode)
                    {
                        var json = await resp.Content.ReadAsStringAsync();
                        var jObj = JObject.Parse(json);
                        var aiText = (string?)jObj["choices"]?[0]?["message"]?["content"];
                        if (!string.IsNullOrWhiteSpace(aiText))
                        {
                            var trimmed = aiText.Trim();
                            _conversationHistory.Add(("user", prompt));
                            _conversationHistory.Add(("assistant", trimmed));
                            return new AiCommandResult
                            {
                                Type = AiCommandType.ChatAnswer,
                                ResponseMessage = trimmed,
                                SourceCitation = "OpenAI"
                            };
                        }
                    }
                }
                // 3. FreeLLMAPI Provider (OpenAI-compatible local proxy at localhost:31415)
                else if (apiKey.StartsWith("freellma", StringComparison.OrdinalIgnoreCase))
                {
                    var systemMsg = "You are Vixz AI, an intelligent, lightning-fast AI assistant integrated inside Vixz Desktop, a modern YouTube player app on Windows. Be direct, clear, highly accurate, concise, and helpful.";
                    if (currentVideo != null)
                    {
                        systemMsg += $"\n[Context: The user is currently watching video \"{currentVideo.Title}\" by channel \"{currentVideo.ChannelTitle}\" (Duration: {currentVideo.DurationText})]";
                    }

                    var messages = new List<object>
                    {
                        new { role = "system", content = systemMsg }
                    };

                    foreach (var turn in _conversationHistory.TakeLast(6))
                    {
                        messages.Add(new { role = turn.Role, content = turn.Content });
                    }
                    messages.Add(new { role = "user", content = prompt });

                    using var req = new HttpRequestMessage(HttpMethod.Post, FreeLlmApiBaseUrl + "/v1/chat/completions");
                    req.Headers.Add("Authorization", "Bearer " + apiKey);
                    var payload = new { model = "auto", messages = messages, temperature = 0.5, max_tokens = 600 };
                    req.Content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");
                    var resp = await _httpClient.SendAsync(req);
                    if (resp.IsSuccessStatusCode)
                    {
                        var json = await resp.Content.ReadAsStringAsync();
                        var jObj = JObject.Parse(json);
                        var aiText = (string?)jObj["choices"]?[0]?["message"]?["content"];
                        if (!string.IsNullOrWhiteSpace(aiText))
                        {
                            var trimmed = aiText.Trim();
                            _conversationHistory.Add(("user", prompt));
                            _conversationHistory.Add(("assistant", trimmed));
                            if (_conversationHistory.Count > 20) _conversationHistory.RemoveRange(0, 4);
                            return new AiCommandResult
                            {
                                Type = AiCommandType.ChatAnswer,
                                ResponseMessage = trimmed,
                                SourceCitation = "FreeLLMAPI"
                            };
                        }
                    }
                }
                // 4. Google Gemini Provider (Gemini 3.7 Flash with Gemini 2.0 Flash Fallback)
                else
                {
                    var geminiModels = new[] { "gemini-3.7-flash", "gemini-2.0-flash", "gemini-1.5-flash" };
                    foreach (var modelName in geminiModels)
                    {
                        var endpoint = $"https://generativelanguage.googleapis.com/v1beta/models/{modelName}:generateContent?key={apiKey}";
                        var contextPrompt = "You are Vixz AI, a powerful, helpful AI assistant integrated into the Vixz Desktop YouTube player application on Windows. Be concise, informative, and friendly.\n";
                        if (currentVideo != null)
                        {
                            contextPrompt += $"Currently playing video: \"{currentVideo.Title}\" by channel \"{currentVideo.ChannelTitle}\" (Duration: {currentVideo.DurationText}).\n";
                        }

                        foreach (var turn in _conversationHistory.TakeLast(6))
                        {
                            contextPrompt += $"{turn.Role}: {turn.Content}\n";
                        }
                        contextPrompt += $"\nUser: {prompt}\n\nVixz AI:";

                        var payload = new
                        {
                            contents = new[]
                            {
                                new { parts = new[] { new { text = contextPrompt } } }
                            }
                        };

                        var content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");
                        var resp = await _httpClient.PostAsync(endpoint, content);
                        if (resp.IsSuccessStatusCode)
                        {
                            var json = await resp.Content.ReadAsStringAsync();
                            var jObj = JObject.Parse(json);
                            var aiText = (string?)jObj["candidates"]?[0]?["content"]?["parts"]?[0]?["text"];
                            if (!string.IsNullOrWhiteSpace(aiText))
                            {
                                var trimmed = aiText.Trim();
                                _conversationHistory.Add(("user", prompt));
                                _conversationHistory.Add(("assistant", trimmed));
                                return new AiCommandResult
                                {
                                    Type = AiCommandType.ChatAnswer,
                                    ResponseMessage = trimmed,
                                    SourceCitation = $"Google {modelName}"
                                };
                            }
                        }
                    }
                }
            }
            catch { }
            return null;
        }

        public static async Task<VideoSummaryResult> GenerateSummaryAsync(
            VideoItem video, 
            Func<string, Task<string>>? webViewTranscriptFetcher = null)
        {
            // Return cached result only if it was a genuine LLM summary without auth errors
            if (_summaryCache.TryGetValue(video.Id, out var cached))
            {
                if (string.IsNullOrWhiteSpace(cached.AuthWarning) && cached.SourceCitation != "Transcript Extraction" && cached.SourceCitation != "Video Metadata")
                {
                    return cached;
                }
            }

            var summary = new VideoSummaryResult
            {
                VideoId = video.Id,
                VideoTitle = video.Title,
                ChannelTitle = video.ChannelTitle
            };

            string rawTranscript = "";

            // 1. Primary: Direct In-Browser Transcript via WebView2
            if (webViewTranscriptFetcher != null)
            {
                try
                {
                    var webText = await webViewTranscriptFetcher(video.Id);
                    if (!string.IsNullOrWhiteSpace(webText) && webText.Trim().Length > 50)
                    {
                        rawTranscript = webText.Trim();
                        summary.HasTranscript = true;
                    }
                }
                catch { }
            }

            // 2. Secondary: Direct YouTube Innertube / TimedText API Extraction (Zero API Key Needed)
            if (string.IsNullOrWhiteSpace(rawTranscript))
            {
                try
                {
                    var innertubeCaptions = await FetchInnertubeCaptionsAsync(video.Id);
                    if (!string.IsNullOrWhiteSpace(innertubeCaptions))
                    {
                        rawTranscript = innertubeCaptions;
                        summary.HasTranscript = true;
                    }
                }
                catch { }
            }

            // 3. Tertiary: YoutubeExplode Closed Captions API
            if (string.IsNullOrWhiteSpace(rawTranscript))
            {
                try
                {
                    var trackManifest = await _client.Videos.ClosedCaptions.GetManifestAsync(video.Id);
                    var trackInfo = trackManifest.Tracks.FirstOrDefault(t => t.Language.Code.Equals("en", StringComparison.OrdinalIgnoreCase)) ??
                                    trackManifest.Tracks.FirstOrDefault(t => t.Language.Code.Contains("en", StringComparison.OrdinalIgnoreCase)) ??
                                    trackManifest.Tracks.FirstOrDefault(t => t.Language.Name.Contains("English", StringComparison.OrdinalIgnoreCase)) ??
                                    trackManifest.Tracks.FirstOrDefault();

                    if (trackInfo != null)
                    {
                        var track = await _client.Videos.ClosedCaptions.GetAsync(trackInfo);
                        if (track != null && track.Captions.Count > 0)
                        {
                            summary.HasTranscript = true;
                            var sb = new StringBuilder();
                            var chapterInterval = Math.Max(60.0, (track.Captions.Last().Offset.TotalSeconds) / 6.0);
                            double nextChapterMark = 0;

                            foreach (var cap in track.Captions)
                            {
                                var text = cap.Text?.Replace("\n", " ").Trim() ?? "";
                                if (string.IsNullOrWhiteSpace(text)) continue;

                                sb.Append(text).Append(" ");

                                if (cap.Offset.TotalSeconds >= nextChapterMark && summary.Chapters.Count < 6)
                                {
                                    var cleanSnippet = text.Length > 45 ? text.Substring(0, 42) + "..." : text;
                                    summary.Chapters.Add(new TimestampChapter
                                    {
                                        Seconds = cap.Offset.TotalSeconds,
                                        TimeFormatted = FormatTime(cap.Offset),
                                        Title = cleanSnippet
                                    });
                                    nextChapterMark += chapterInterval;
                                }
                            }
                            rawTranscript = sb.ToString();
                        }
                    }
                }
                catch { }
            }

            // 4. Fallback: Creator description
            string rawDescription = "";
            try
            {
                var details = await _client.Videos.GetAsync(video.Id);
                rawDescription = details.Description ?? "";
            }
            catch { }

            // Synthesize Executive Summary and Key Takeaways
            await GenerateStructuredPointsAsync(rawTranscript, rawDescription, video, summary);

            // Cache for this session (up to 50 videos)
            if (_summaryCache.Count >= 50) _summaryCache.Clear();
            _summaryCache[video.Id] = summary;

            return summary;
        }

        private static async Task<string> FetchInnertubeCaptionsAsync(string videoId)
        {
            try
            {
                string apiKey = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8";
                try
                {
                    using var pageReq = new HttpRequestMessage(HttpMethod.Get, $"https://www.youtube.com/watch?v={videoId}&hl=en");
                    pageReq.Headers.Add("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
                    var pageResp = await _httpClient.SendAsync(pageReq);
                    if (pageResp.IsSuccessStatusCode)
                    {
                        var html = await pageResp.Content.ReadAsStringAsync();
                        var mKey = Regex.Match(html, @"""INNERTUBE_API_KEY"":\s*""([a-zA-Z0-9_-]+)""");
                        if (mKey.Success && !string.IsNullOrWhiteSpace(mKey.Groups[1].Value))
                        {
                            apiKey = mKey.Groups[1].Value;
                        }
                    }
                }
                catch { }

                var payload = new
                {
                    context = new
                    {
                        client = new
                        {
                            clientName = "ANDROID",
                            clientVersion = "20.10.38",
                            hl = "en",
                            gl = "US"
                        }
                    },
                    videoId = videoId
                };

                using var req = new HttpRequestMessage(HttpMethod.Post, $"https://www.youtube.com/youtubei/v1/player?key={apiKey}");
                req.Headers.Add("User-Agent", "com.google.android.youtube/20.10.38 (Linux; U; Android 14)");
                req.Content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");

                var resp = await _httpClient.SendAsync(req);
                if (!resp.IsSuccessStatusCode) return "";

                var json = await resp.Content.ReadAsStringAsync();
                var jObj = JObject.Parse(json);

                var captionTracks = jObj["captions"]?["playerCaptionsTracklistRenderer"]?["captionTracks"] as JArray;
                if (captionTracks == null || captionTracks.Count == 0) return "";

                // Find English or first track
                var selectedTrack = captionTracks.FirstOrDefault(t => ((string?)t["languageCode"])?.StartsWith("en", StringComparison.OrdinalIgnoreCase) == true)
                                 ?? captionTracks.FirstOrDefault();

                var baseUrl = (string?)selectedTrack?["baseUrl"];
                if (string.IsNullOrWhiteSpace(baseUrl)) return "";

                using var capReq = new HttpRequestMessage(HttpMethod.Get, baseUrl);
                capReq.Headers.Add("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
                var capHttpResp = await _httpClient.SendAsync(capReq);
                if (!capHttpResp.IsSuccessStatusCode) return "";

                var capResp = await capHttpResp.Content.ReadAsStringAsync();
                if (string.IsNullOrWhiteSpace(capResp)) return "";

                // Parse XML <p> and <s> or <text> elements
                var sb = new StringBuilder();
                var textMatches = Regex.Matches(capResp, @"<(?:text|p|s)[^>]*>(.*?)</(?:text|p|s)>", RegexOptions.Singleline);
                foreach (Match m in textMatches)
                {
                    var inner = Regex.Replace(m.Groups[1].Value, @"<[^>]+>", " ");
                    var decoded = WebUtility.HtmlDecode(inner).Trim();
                    if (!string.IsNullOrWhiteSpace(decoded) && !decoded.StartsWith("<"))
                    {
                        sb.Append(decoded).Append(" ");
                    }
                }

                return sb.ToString().Trim();
            }
            catch
            {
                return "";
            }
        }

        private static async Task GenerateStructuredPointsAsync(string transcriptText, string descriptionText, VideoItem video, VideoSummaryResult summary)
        {
            var apiKey = StorageService.Settings.GeminiApiKey?.Trim();

            // 1. LLM-powered synthesis (when API key is available) — produces a REAL summary, not raw transcript
            if (!string.IsNullOrWhiteSpace(apiKey) && !string.IsNullOrWhiteSpace(transcriptText))
            {
                // Pre-clean the transcript before sending to the LLM:
                // strip [music], [applause], filler annotations, URLs
                var cleanedTranscript = Regex.Replace(transcriptText, @"\[[\w\s]+\]", " ", RegexOptions.IgnoreCase);
                cleanedTranscript = Regex.Replace(cleanedTranscript, @"https?://\S+", " ", RegexOptions.IgnoreCase);
                cleanedTranscript = Regex.Replace(cleanedTranscript, @"\s+", " ").Trim();

                // Allow full transcript up to 45,000 chars (~7,500 words, ~35 min video) for modern LLMs
                if (cleanedTranscript.Length > 45000)
                    cleanedTranscript = cleanedTranscript.Substring(0, 45000);

                var llmPrompt =
                    $"You are an expert content analyst. Read the following YouTube video transcript and produce a high-quality summary.\n\n" +
                    $"Video: \"{video.Title}\" by {video.ChannelTitle}\n\n" +
                    $"TRANSCRIPT:\n{cleanedTranscript}\n\n" +
                    $"OUTPUT RULES — follow exactly:\n" +
                    $"1. Write a TLDR of 2-3 sentences that captures the core argument or story. Write in your own words — do NOT copy sentences from the transcript.\n" +
                    $"2. List exactly 5 KEY TAKEAWAYS as concise, insightful bullet points. Each must be a complete, standalone idea — not a fragment or filler phrase.\n" +
                    $"3. Do NOT include phrases like 'all right', 'now back to the video', or any presenter filler.\n" +
                    $"4. Do NOT mention [music], [applause] or any annotation tags.\n" +
                    $"5. Respond in this exact JSON format:\n" +
                    $"{{\"tldr\":\"...\",\"takeaways\":[\"...\",\"...\",\"...\",\"...\",\"...\"]}}";

                try
                {
                    string? llmJson = null;
                    string providerCitation = "";

                    if (apiKey.StartsWith("gsk_", StringComparison.OrdinalIgnoreCase))
                    {
                        foreach (var groqModel in new[] { "llama-3.3-70b-versatile", "llama-3.1-8b-instant" })
                        {
                            using var req = new HttpRequestMessage(HttpMethod.Post, "https://api.groq.com/openai/v1/chat/completions");
                            req.Headers.Add("Authorization", "Bearer " + apiKey);
                            var payload = new { model = groqModel, messages = new[] { new { role = "user", content = llmPrompt } }, temperature = 0.3, max_tokens = 800 };
                            req.Content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");
                            var resp = await _llmHttpClient.SendAsync(req);
                            if (resp.IsSuccessStatusCode)
                            {
                                var json = JObject.Parse(await resp.Content.ReadAsStringAsync());
                                llmJson = (string?)json["choices"]?[0]?["message"]?["content"];
                                providerCitation = $"Groq {groqModel}";
                                break;
                            }
                            else if (resp.StatusCode == HttpStatusCode.Unauthorized || resp.StatusCode == HttpStatusCode.Forbidden)
                            {
                                var errBody = "";
                                try { errBody = await resp.Content.ReadAsStringAsync(); } catch { }
                                if (errBody.Contains("check your network settings", StringComparison.OrdinalIgnoreCase) || errBody.Contains("Access denied", StringComparison.OrdinalIgnoreCase))
                                {
                                    summary.AuthWarning = "⚠️ Groq 403: Network/Region blocked by Groq Cloudflare. Use Google Gemini in ⚙️ AI Settings.";
                                }
                                else
                                {
                                    summary.AuthWarning = "⚠️ Groq API key returned 403 Forbidden. Please verify key or switch to Google Gemini.";
                                }
                                break;
                            }
                        }
                    }
                    else if (apiKey.StartsWith("sk-", StringComparison.OrdinalIgnoreCase))
                    {
                        using var req = new HttpRequestMessage(HttpMethod.Post, "https://api.openai.com/v1/chat/completions");
                        req.Headers.Add("Authorization", "Bearer " + apiKey);
                        var payload = new { model = "gpt-4o-mini", messages = new[] { new { role = "user", content = llmPrompt } }, temperature = 0.3, max_tokens = 800 };
                        req.Content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");
                        var resp = await _llmHttpClient.SendAsync(req);
                        if (resp.IsSuccessStatusCode)
                        {
                            var json = JObject.Parse(await resp.Content.ReadAsStringAsync());
                            llmJson = (string?)json["choices"]?[0]?["message"]?["content"];
                            providerCitation = "OpenAI GPT-4o-mini";
                        }
                        else if (resp.StatusCode == HttpStatusCode.Unauthorized || resp.StatusCode == HttpStatusCode.Forbidden)
                        {
                            summary.AuthWarning = "⚠️ OpenAI API Key invalid or expired. Using smart video analysis.";
                        }
                    }
                    else if (apiKey.StartsWith("freellma", StringComparison.OrdinalIgnoreCase))
                    {
                        // FreeLLMAPI — OpenAI-compatible local proxy at http://127.0.0.1:31415 using auto model
                        using var req = new HttpRequestMessage(HttpMethod.Post, FreeLlmApiBaseUrl + "/v1/chat/completions");
                        req.Headers.Add("Authorization", "Bearer " + apiKey);
                        var payload = new { model = "auto", messages = new[] { new { role = "user", content = llmPrompt } }, temperature = 0.3, max_tokens = 800 };
                        req.Content = new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json");
                        try
                        {
                            var resp = await _llmHttpClient.SendAsync(req);
                            if (resp.IsSuccessStatusCode)
                            {
                                var json = JObject.Parse(await resp.Content.ReadAsStringAsync());
                                llmJson = (string?)json["choices"]?[0]?["message"]?["content"];
                                providerCitation = "FreeLLMAPI";
                            }
                            else
                            {
                                summary.AuthWarning = $"⚠️ FreeLLMAPI returned HTTP {(int)resp.StatusCode}. Make sure FreeLLMAPI is running at {FreeLlmApiBaseUrl}.";
                            }
                        }
                        catch (HttpRequestException)
                        {
                            summary.AuthWarning = $"⚠️ FreeLLMAPI is not reachable at {FreeLlmApiBaseUrl}. Check the VPS container and Tailscale/LAN.";
                        }
                    }
                    else
                    {
                        foreach (var model in new[] { "gemini-2.0-flash", "gemini-1.5-flash" })
                        {
                            var endpoint = $"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={apiKey}";
                            var payload = new { contents = new[] { new { parts = new[] { new { text = llmPrompt } } } } };
                            var resp = await _llmHttpClient.PostAsync(endpoint, new StringContent(Newtonsoft.Json.JsonConvert.SerializeObject(payload), Encoding.UTF8, "application/json"));
                            if (resp.IsSuccessStatusCode)
                            {
                                var json = JObject.Parse(await resp.Content.ReadAsStringAsync());
                                llmJson = (string?)json["candidates"]?[0]?["content"]?["parts"]?[0]?["text"];
                                if (!string.IsNullOrWhiteSpace(llmJson))
                                {
                                    providerCitation = $"Google {model}";
                                    break;
                                }
                            }
                            else if (resp.StatusCode == HttpStatusCode.Unauthorized || resp.StatusCode == HttpStatusCode.Forbidden)
                            {
                                summary.AuthWarning = "⚠️ Gemini API Key invalid or quota exceeded. Using smart video analysis.";
                                break;
                            }
                        }
                    }

                    if (!string.IsNullOrWhiteSpace(llmJson))
                    {
                        // Extract the JSON block from the response (model may wrap it in markdown)
                        var jsonMatch = Regex.Match(llmJson, @"\{[\s\S]*\}", RegexOptions.Singleline);
                        if (jsonMatch.Success)
                        {
                            var parsed = JObject.Parse(jsonMatch.Value);
                            var tldr = (string?)parsed["tldr"];
                            var takeaways = parsed["takeaways"]?.ToObject<List<string>>();

                            if (!string.IsNullOrWhiteSpace(tldr) && takeaways != null && takeaways.Count > 0)
                            {
                                summary.Tldr = tldr.Trim();
                                summary.KeyTakeaways = takeaways
                                    .Where(t => !string.IsNullOrWhiteSpace(t))
                                    .Select(t => t.Trim())
                                    .ToList();
                                summary.SourceCitation = providerCitation;
                                return;
                            }
                        }
                    }
                }
                catch { /* fall through to heuristic logic below */ }
            }

            // 2. High-value fallback: Live web intelligence based on video title & topic
            var topicQuery = CleanTopicQuery(video.Title);
            var webResult = await QueryLiveWebKnowledgeAsync(topicQuery);
            if (webResult != null && !string.IsNullOrWhiteSpace(webResult.ResponseMessage) && webResult.ResponseMessage.Length > 30)
            {
                summary.Tldr = $"**{video.Title}** — presentation by **{video.ChannelTitle}**.\n\n{webResult.ResponseMessage}";
                var takeaways = webResult.WebFacts
                    .Where(f => !string.IsNullOrWhiteSpace(f) && f.Length > 25)
                    .Take(5)
                    .ToList();
                if (takeaways.Count >= 2)
                {
                    summary.KeyTakeaways = takeaways;
                    summary.SourceCitation = "Live Web Intelligence";
                    return;
                }
            }

            // 3. Substantive transcript extraction (skips all conversational banter and intro filler)
            var cleanTranscriptSentences = CleanAndExtractSentences(transcriptText, video);
            if (cleanTranscriptSentences.Count >= 3)
            {
                // Find informative sentences that do not repeat the intro
                var informativeSentences = cleanTranscriptSentences
                    .Where(s => s.Length > 35 && !s.StartsWith("We've actually", StringComparison.OrdinalIgnoreCase))
                    .ToList();

                if (informativeSentences.Count < 3) informativeSentences = cleanTranscriptSentences;

                summary.Tldr = $"In this video, **{video.ChannelTitle}** breaks down **{video.Title}**.\n\n" +
                               string.Join(". ", informativeSentences.Take(2)) + ".";
                summary.KeyTakeaways = DistributeKeyPoints(informativeSentences.Skip(1).ToList(), 5);
                summary.SourceCitation = "Topic Synthesis";
                return;
            }

            // 4. Creator description analysis (strictly the narrative overview before promo/gear links)
            var descNarrative = Regex.Split(descriptionText, @"(?i)(?:\r?\n\s*\r?\n|---+|===+|links?:|my gear|gear:|camera gear|socials?:|follow me|timestamps?:|chapters?:|affiliate|discount|disclaimer)")[0];
            var cleanDescSentences = CleanAndExtractSentences(descNarrative, video);
            if (cleanDescSentences.Count >= 2)
            {
                summary.Tldr = string.Join(". ", cleanDescSentences.Take(Math.Min(2, cleanDescSentences.Count))) + ".";
                summary.KeyTakeaways = DistributeKeyPoints(cleanDescSentences.Skip(1).ToList(), 5);
                if (summary.KeyTakeaways.Count >= 2)
                {
                    summary.SourceCitation = "Video Overview Analysis";
                    return;
                }
            }

            // 5. Ultimate structured fallback
            summary.Tldr = $"**{video.Title}** — discussion and commentary presented by **{video.ChannelTitle}**.";
            summary.KeyTakeaways = new List<string>
            {
                $"In-depth presentation: {video.Title}",
                $"Channel & Creator: {video.ChannelTitle}",
                $"Published: {video.UploadDateText} • Runtime: {video.DurationText}",
                $"Currently playing and active on Vixz Desktop."
            };
            summary.SourceCitation = "Video Metadata";
        }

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
