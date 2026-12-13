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
                string apiKey = Environment.GetEnvironmentVariable("VIXZ_INNERTUBE_API_KEY") ?? "";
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

                if (string.IsNullOrWhiteSpace(apiKey)) return "";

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

    }
}
