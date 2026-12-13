using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Threading;
using System.Threading.Tasks;
using YoutubeExplode;
using YoutubeExplode.Videos.Streams;

namespace VixzDesktop.Services
{
    public partial class YouTubeService
    {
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
    }
}
