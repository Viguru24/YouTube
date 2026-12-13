using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Microsoft.Web.WebView2.Core;
using Newtonsoft.Json.Linq;
using VixzDesktop.Models;
using VixzDesktop.Services;

namespace VixzDesktop
{
    public partial class MainWindow : Window
    {
        #region Episodic Binge Mode & Next Episode Advancer

        private bool _isBingeCardDismissedForCurrentVideo = false;
        private VideoItem? _bingeNextVideo = null;
        private DispatcherTimer? _bingeTimer = null;
        private int _bingeCountdown = 5;

        private void CheckBingeModeTrigger(double position)
        {
            if (_currentVideoDuration < 20 || position < (_currentVideoDuration - 12))
                return;

            if (_isBingeCardDismissedForCurrentVideo || (NextEpisodeCard != null && NextEpisodeCard.Visibility == Visibility.Visible))
                return;

            VideoItem? nextVideo = null;
            var series = SeriesDetectionService.DetectSeries(_currentVideo);
            if (series != null && series.EpisodeNumber.HasValue)
            {
                var nextEpNum = series.EpisodeNumber.Value + 1;
                nextVideo = _currentFeed.FirstOrDefault(v =>
                {
                    var s = SeriesDetectionService.DetectSeries(v);
                    return s != null && s.SeriesTitle.Equals(series.SeriesTitle, StringComparison.OrdinalIgnoreCase) && s.EpisodeNumber == nextEpNum;
                });
            }

            if (nextVideo == null && _currentFeed.Count > 0 && _currentVideo != null)
            {
                var idx = -1;
                for (int i = 0; i < _currentFeed.Count; i++)
                {
                    if (_currentFeed[i].Id == _currentVideo.Id)
                    {
                        idx = i;
                        break;
                    }
                }
                if (idx >= 0 && idx + 1 < _currentFeed.Count)
                {
                    nextVideo = _currentFeed[idx + 1];
                }
            }

            if (nextVideo != null && NextEpisodeCard != null)
            {
                _bingeNextVideo = nextVideo;
                NextEpisodeTitle.Text = nextVideo.Title;
                NextEpisodeChannel.Text = nextVideo.ChannelTitle;
                NextEpisodeSeriesTag.Text = series?.EpisodeNumber.HasValue == true
                    ? $"S{series.SeasonNumber ?? 1:D2}E{(series.EpisodeNumber.Value + 1):D2} • Next Episode"
                    : "⚡ Up Next in Feed";

                if (!string.IsNullOrEmpty(nextVideo.ThumbnailUrl))
                {
                    try
                    {
                        var bi = new BitmapImage();
                        bi.BeginInit();
                        bi.UriSource = new Uri(nextVideo.ThumbnailUrl, UriKind.Absolute);
                        bi.CacheOption = BitmapCacheOption.OnLoad;
                        bi.EndInit();
                        NextEpisodeThumb.Source = bi;
                    }
                    catch { }
                }

                NextEpisodeCard.Visibility = Visibility.Visible;
                _bingeCountdown = 5;
                NextEpisodeCountdownText.Text = $"{_bingeCountdown}s";

                _bingeTimer?.Stop();
                _bingeTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
                _bingeTimer.Tick += async (s, e) =>
                {
                    _bingeCountdown--;
                    if (_bingeCountdown <= 0)
                    {
                        _bingeTimer?.Stop();
                        NextEpisodeCard.Visibility = Visibility.Collapsed;
                        if (_bingeNextVideo != null)
                        {
                            await PlayVideoAsync(_bingeNextVideo);
                        }
                    }
                    else
                    {
                        NextEpisodeCountdownText.Text = $"{_bingeCountdown}s";
                    }
                };
                _bingeTimer.Start();
            }
        }

        private void PlayNextEpisodeNow_Click(object sender, RoutedEventArgs e)
        {
            _bingeTimer?.Stop();
            if (NextEpisodeCard != null) NextEpisodeCard.Visibility = Visibility.Collapsed;
            if (_bingeNextVideo != null)
            {
                _ = PlayVideoAsync(_bingeNextVideo);
            }
        }

        private void DismissNextEpisode_Click(object sender, RoutedEventArgs e)
        {
            _bingeTimer?.Stop();
            if (NextEpisodeCard != null) NextEpisodeCard.Visibility = Visibility.Collapsed;
            _isBingeCardDismissedForCurrentVideo = true;
        }

        #endregion

        #region Interactive Live Transcript & In-Video Search

        private List<TranscriptCue> _allTranscriptCues = new();
        private List<TranscriptCue> _filteredTranscriptCues = new();
        private TranscriptCue? _currentActiveCue = null;

        private void TranscriptBtn_Click(object sender, RoutedEventArgs e)
        {
            if (TranscriptDrawer == null) return;
            TranscriptDrawer.Visibility = (TranscriptDrawer.Visibility == Visibility.Visible ? Visibility.Collapsed : Visibility.Visible);
            if (TranscriptDrawer.Visibility == Visibility.Visible)
            {
                _ = LoadTranscriptForCurrentVideoAsync();
            }
        }

        private void CloseTranscriptDrawer_Click(object sender, RoutedEventArgs e)
        {
            if (TranscriptDrawer != null) TranscriptDrawer.Visibility = Visibility.Collapsed;
        }

        private async Task LoadTranscriptForCurrentVideoAsync()
        {
            if (_currentVideo == null) return;
            if (TranscriptStatusText != null) TranscriptStatusText.Text = "⏳ Loading live transcript...";
            if (TranscriptItemsControl != null) TranscriptItemsControl.ItemsSource = null;

            var cues = await TranscriptService.GetTranscriptAsync(_currentVideo.Id, FetchTranscriptFromWebViewAsync);
            _allTranscriptCues = cues ?? new List<TranscriptCue>();
            _filteredTranscriptCues = new List<TranscriptCue>(_allTranscriptCues);

            if (TranscriptItemsControl != null) TranscriptItemsControl.ItemsSource = _filteredTranscriptCues;
            if (TranscriptCountText != null) TranscriptCountText.Text = $"({_allTranscriptCues.Count} lines)";
            if (TranscriptStatusText != null)
            {
                TranscriptStatusText.Text = _allTranscriptCues.Count > 0 ? "" : "No transcript available for this video.";
            }

            SyncActiveTranscriptCue(_currentVideoPosition);
        }

        private void TranscriptSearchInput_TextChanged(object sender, TextChangedEventArgs e)
        {
            var query = TranscriptSearchInput?.Text?.Trim() ?? "";
            if (string.IsNullOrWhiteSpace(query))
            {
                _filteredTranscriptCues = new List<TranscriptCue>(_allTranscriptCues);
            }
            else
            {
                _filteredTranscriptCues = _allTranscriptCues.Where(c => c.Text.Contains(query, StringComparison.OrdinalIgnoreCase)).ToList();
            }
            if (TranscriptItemsControl != null)
            {
                TranscriptItemsControl.ItemsSource = null;
                TranscriptItemsControl.ItemsSource = _filteredTranscriptCues;
            }
            if (TranscriptCountText != null) TranscriptCountText.Text = $"({_filteredTranscriptCues.Count} matches)";
        }

        private void ClearTranscriptSearch_Click(object sender, RoutedEventArgs e)
        {
            if (TranscriptSearchInput != null) TranscriptSearchInput.Text = string.Empty;
        }

        private void TranscriptCue_MouseDown(object sender, MouseButtonEventArgs e)
        {
            if (sender is FrameworkElement elem && elem.DataContext is TranscriptCue cue)
            {
                _ = SeekToSecondsAsync(cue.StartSeconds);
                ShowToast($"▶ Jumped to {cue.FormattedTime}");
            }
        }

        private void CopyTranscriptCue_Click(object sender, RoutedEventArgs e)
        {
            if (sender is FrameworkElement elem && elem.DataContext is TranscriptCue cue && _currentVideo != null)
            {
                var quote = $"\"{cue.Text}\"\nhttps://youtu.be/{_currentVideo.Id}?t={(int)cue.StartSeconds}s";
                Clipboard.SetText(quote);
                ShowToast($"📋 Copied quote & timestamp at {cue.FormattedTime}");
            }
        }

        private void SyncActiveTranscriptCue(double position)
        {
            if (TranscriptDrawer == null || TranscriptDrawer.Visibility != Visibility.Visible || _allTranscriptCues.Count == 0)
                return;

            TranscriptCue? matchingCue = null;
            for (int i = 0; i < _allTranscriptCues.Count; i++)
            {
                var cue = _allTranscriptCues[i];
                var nextStart = (i + 1 < _allTranscriptCues.Count) ? _allTranscriptCues[i + 1].StartSeconds : double.MaxValue;
                if (position >= cue.StartSeconds && position < nextStart)
                {
                    matchingCue = cue;
                    break;
                }
            }

            if (matchingCue != null && matchingCue != _currentActiveCue)
            {
                if (_currentActiveCue != null) _currentActiveCue.IsActive = false;
                matchingCue.IsActive = true;
                _currentActiveCue = matchingCue;
            }
        }

        private async Task<string> FetchTranscriptFromWebViewAsync(string videoId)
        {
            try
            {
                if (VideoWebView?.CoreWebView2 != null)
                {
                    var js = @"(function() {
                        try {
                            var items = document.querySelectorAll('ytd-transcript-segment-renderer');
                            if (!items || items.length === 0) return '';
                            var res = [];
                            items.forEach(function(it) {
                                var time = it.querySelector('.segment-timestamp')?.textContent?.trim() || '';
                                var text = it.querySelector('.segment-text')?.textContent?.trim() || '';
                                if (time && text) res.push('[' + time + '] ' + text);
                            });
                            return res.join('\n');
                        } catch(e) { return ''; }
                    })()";
                    var result = await VideoWebView.ExecuteScriptAsync(js);
                    if (!string.IsNullOrWhiteSpace(result) && result != "\"\"" && result != "null")
                    {
                        return Newtonsoft.Json.JsonConvert.DeserializeObject<string>(result) ?? "";
                    }
                }
            }
            catch { }
            return string.Empty;
        }

        #endregion

    }
}
