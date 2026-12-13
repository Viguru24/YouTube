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

    }
}
