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
        #region Visual Scrubber & Timeline Progress

        private double _currentVideoDuration = 0;
        private double _currentVideoPosition = 0;
        private bool _isUserScrubbing = false;
        private DateTime _seekIgnoreUntilUtc = DateTime.MinValue;
        private string _lastHoverTimeText = "";

        private static double ParseDurationTextSeconds(string? text)
        {
            if (string.IsNullOrWhiteSpace(text)) return 0;
            var parts = text.Trim().Split(':');
            if (parts.Length == 2 &&
                int.TryParse(parts[0], out int mins) &&
                int.TryParse(parts[1], out int secs))
            {
                return Math.Max(0, mins * 60 + secs);
            }
            if (parts.Length == 3 &&
                int.TryParse(parts[0], out int hrs) &&
                int.TryParse(parts[1], out int m2) &&
                int.TryParse(parts[2], out int s2))
            {
                return Math.Max(0, hrs * 3600 + m2 * 60 + s2);
            }
            return 0;
        }

        private void UpdateScrubberVisual(double pct)
        {
            pct = Math.Clamp(pct, 0.0, 100.0);
            if (PlayerProgressBar != null) PlayerProgressBar.Value = pct;
            if (ScrubberThumb != null && ScrubberTrackGrid != null && ScrubberTrackGrid.ActualWidth > 0)
            {
                var x = (pct / 100.0) * ScrubberTrackGrid.ActualWidth - (ScrubberThumb.Width / 2.0);
                Canvas.SetLeft(ScrubberThumb, x);
            }
        }

        public void UpdateVideoDuration(double duration)
        {
            if (duration <= 0) return;
            _currentVideoDuration = duration;
            if (PlayerDurationText != null) PlayerDurationText.Text = FormatSeconds(duration);
            if (!_isUserScrubbing && _currentVideoPosition > 0)
            {
                UpdateScrubberVisual((_currentVideoPosition / duration) * 100.0);
            }
            RenderSponsorBlockSegments(SponsorBlockCanvas?.ActualWidth ?? 0);
            RenderChapterTicks(ChapterTicksCanvas?.ActualWidth ?? 0);
        }

        public void UpdatePlaybackTimeline(double position)
        {
            if (DateTime.UtcNow < _seekIgnoreUntilUtc && Math.Abs(position - _currentVideoPosition) > 2.5)
            {
                return;
            }
            _currentVideoPosition = position;
            if (!_isUserScrubbing)
            {
                if (PlayerCurrentTimeText != null) PlayerCurrentTimeText.Text = FormatSeconds(position);
                if (_currentVideoDuration > 0)
                {
                    UpdateScrubberVisual((position / _currentVideoDuration) * 100.0);
                }
            }
            SyncActiveTranscriptCue(position);
            CheckBingeModeTrigger(position);
        }

        private string FormatSeconds(double seconds)
        {
            var ts = TimeSpan.FromSeconds(Math.Max(0, seconds));
            return ts.Hours > 0 ? $"{ts.Hours}:{ts.Minutes:D2}:{ts.Seconds:D2}" : $"{ts.Minutes}:{ts.Seconds:D2}";
        }

        private void ScrubberGrid_SizeChanged(object sender, SizeChangedEventArgs e)
        {
            RenderSponsorBlockSegments(e.NewSize.Width);
            RenderChapterTicks(e.NewSize.Width);
            UpdateScrubberVisual(PlayerProgressBar?.Value ?? 0.0);
        }

        private void RenderSponsorBlockSegments(double totalWidth)
        {
            if (SponsorBlockCanvas == null) return;
            SponsorBlockCanvas.Children.Clear();
            if (_currentVideoDuration <= 0 || _activeSponsorSegments == null || _activeSponsorSegments.Count == 0 || totalWidth <= 0)
                return;

            foreach (var seg in _activeSponsorSegments)
            {
                var startX = Math.Clamp((seg.StartTime / _currentVideoDuration) * totalWidth, 0, totalWidth);
                var endX = Math.Clamp((seg.EndTime / _currentVideoDuration) * totalWidth, 0, totalWidth);
                var w = Math.Max(2, endX - startX);

                var colorHex = seg.Category switch
                {
                    "sponsor" => "#00D084",
                    "intro" or "outro" => "#00A8FF",
                    "interaction" => "#F39C12",
                    "selfpromo" => "#9B59B6",
                    _ => "#00D084"
                };

                var rect = new System.Windows.Shapes.Rectangle
                {
                    Width = w,
                    Height = 4,
                    Fill = new SolidColorBrush((Color)ColorConverter.ConvertFromString(colorHex)),
                    Opacity = 0.85,
                    RadiusX = 1,
                    RadiusY = 1,
                    ToolTip = $"{seg.Category} ({FormatSeconds(seg.StartTime)} - {FormatSeconds(seg.EndTime)})"
                };

                Canvas.SetLeft(rect, startX);
                SponsorBlockCanvas.Children.Add(rect);
            }
        }

        private void RenderChapterTicks(double totalWidth)
        {
            if (ChapterTicksCanvas == null) return;
            ChapterTicksCanvas.Children.Clear();
        }

        private double GetScrubberFraction(MouseEventArgs e)
        {
            if (ScrubberTrackGrid == null || ScrubberTrackGrid.ActualWidth <= 0) return 0.0;
            return Math.Clamp(e.GetPosition(ScrubberTrackGrid).X / ScrubberTrackGrid.ActualWidth, 0.0, 1.0);
        }

        private void ScrubberTrack_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
        {
            _isUserScrubbing = true;
            ScrubberTrackGrid?.CaptureMouse();
            var frac = GetScrubberFraction(e);
            UpdateScrubberVisual(frac * 100.0);
            if (_currentVideoDuration > 0 && PlayerCurrentTimeText != null)
            {
                PlayerCurrentTimeText.Text = FormatSeconds(frac * _currentVideoDuration);
            }
            e.Handled = true;
        }

        private void ScrubberTrack_MouseMove(object sender, MouseEventArgs e)
        {
            var frac = GetScrubberFraction(e);
            if (_currentVideoDuration > 0 && ScrubberTrackGrid != null)
            {
                var hoverText = FormatSeconds(frac * _currentVideoDuration);
                if (!string.Equals(hoverText, _lastHoverTimeText, StringComparison.Ordinal))
                {
                    _lastHoverTimeText = hoverText;
                    ScrubberTrackGrid.ToolTip = hoverText;
                }
            }

            if (_isUserScrubbing && e.LeftButton == MouseButtonState.Pressed)
            {
                UpdateScrubberVisual(frac * 100.0);
                if (_currentVideoDuration > 0 && PlayerCurrentTimeText != null)
                {
                    PlayerCurrentTimeText.Text = FormatSeconds(frac * _currentVideoDuration);
                }
            }
        }

        private void ScrubberTrack_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
        {
            if (!_isUserScrubbing) return;
            var frac = GetScrubberFraction(e);
            _isUserScrubbing = false;
            if (ScrubberTrackGrid?.IsMouseCaptured == true)
            {
                ScrubberTrackGrid.ReleaseMouseCapture();
            }
            UpdateScrubberVisual(frac * 100.0);
            e.Handled = true;
            _ = SeekToFractionAsync(frac);
        }

        private void ScrubberTrack_LostMouseCapture(object sender, MouseEventArgs e)
        {
            _isUserScrubbing = false;
        }

        private async Task SeekToFractionAsync(double frac)
        {
            if (_currentVideoDuration <= 0 && VideoWebView != null)
            {
                try
                {
                    var durStr = await VideoWebView.ExecuteScriptAsync("typeof getDuration === 'function' ? getDuration() : 0");
                    if (double.TryParse(durStr, System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out var dur) && dur > 0)
                    {
                        UpdateVideoDuration(dur);
                    }
                }
                catch { }
            }

            if (_currentVideoDuration <= 0) return;

            var targetSec = Math.Clamp(frac * _currentVideoDuration, 0.0, _currentVideoDuration);
            _currentVideoPosition = targetSec;
            _seekIgnoreUntilUtc = DateTime.UtcNow.AddMilliseconds(900);
            if (PlayerCurrentTimeText != null) PlayerCurrentTimeText.Text = FormatSeconds(targetSec);
            UpdateScrubberVisual(frac * 100.0);
            await SeekToSecondsAsync(targetSec);
        }

        private async Task SeekToSecondsAsync(double seconds)
        {
            try
            {
                if (VideoWebView == null) return;
                var secStr = seconds.ToString(System.Globalization.CultureInfo.InvariantCulture);
                await VideoWebView.ExecuteScriptAsync($"if (typeof seekTo === 'function') {{ seekTo({secStr}); }} else {{ var v = document.querySelector('video'); if (v) v.currentTime = {secStr}; }}");
            }
            catch { }
        }

        #endregion

    }
}
