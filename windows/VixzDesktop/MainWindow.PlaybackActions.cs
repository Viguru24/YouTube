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
        private void StartSponsorBlockMonitor()
        {
            _sponsorBlockTimer?.Stop();
            if (_activeSponsorSegments == null || _activeSponsorSegments.Count == 0) return;

            _sponsorBlockTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(500) };
            _sponsorBlockTimer.Tick += async (s, e) =>
            {
                try
                {
                    if (VideoWebView.CoreWebView2 != null && _activeSponsorSegments.Count > 0)
                    {
                        var timeStr = await VideoWebView.ExecuteScriptAsync("getCurrentTime()");
                        if (double.TryParse(timeStr, System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out double currentSec))
                        {
                            var segment = _activeSponsorSegments.FirstOrDefault(seg => currentSec >= seg.StartTime && currentSec < (seg.EndTime - 0.5));
                            if (segment != null)
                            {
                                await VideoWebView.ExecuteScriptAsync($"seek({segment.EndTime - currentSec + 0.1})");
                                ShowToast($"⏭️ Skipped {segment.Category}");
                            }
                        }
                    }
                }
                catch { }
            };
            _sponsorBlockTimer.Start();
        }

        public async void PlayNextVideo()
        {
            if (_currentFeed.Count == 0) return;

            VideoItem? next = null;

            // If Jev System-One is enabled, autonomously curate the best next video based on current context
            if (JevService.IsConfiguredAndEnabled && _currentVideo != null && _currentFeed.Count > 1)
            {
                try
                {
                    var candidates = _currentFeed.Where(v => v.Id != _currentVideo.Id).ToList();
                    var jevChoice = await JevService.CurateNextVideoAsync(_currentVideo.Title, _currentVideo.ChannelTitle, candidates);
                    if (jevChoice != null)
                    {
                        next = jevChoice;
                        _currentVideoIndex = _currentFeed.IndexOf(jevChoice);
                        ShowToast($"⚡ Jev AI DJ: Playing '{jevChoice.Title}'");
                    }
                }
                catch { }
            }

            if (next == null)
            {
                _currentVideoIndex++;
                if (_currentVideoIndex >= _currentFeed.Count)
                {
                    _currentVideoIndex = 0;
                }
                next = _currentFeed[_currentVideoIndex];
                ShowToast("Autoplay: Playing Next Video ⏭️");
            }

            _ = PlayVideoAsync(next);
        }

        public void PlayPreviousVideo()
        {
            if (_currentFeed.Count == 0) return;

            _currentVideoIndex--;
            if (_currentVideoIndex < 0)
            {
                _currentVideoIndex = _currentFeed.Count - 1;
            }

            var prev = _currentFeed[_currentVideoIndex];
            _ = PlayVideoAsync(prev);
            ShowToast("Playing Previous Video ⏮️");
        }

        private void BackToFeed_Click(object sender, RoutedEventArgs e)
        {
            SwitchToFeedView();
        }

        private void NextVideoBtn_Click(object sender, RoutedEventArgs e)
        {
            PlayNextVideo();
        }

        private void ThumbsUpBtn_Click(object sender, RoutedEventArgs e)
        {
            if (_currentVideo != null)
            {
                if (StorageService.IsDisliked(_currentVideo.Id))
                {
                    StorageService.RemoveDislike(_currentVideo.Id);
                    ThumbsDownBtn.Foreground = System.Windows.Media.Brushes.White;
                }

                StorageService.ToggleFavorite(_currentVideo);
                ThumbsUpBtn.Foreground = _currentVideo.IsFavorite ? (System.Windows.Media.Brush)FindResource("AccentGold") : System.Windows.Media.Brushes.White;
                FavBtn.Foreground = _currentVideo.IsFavorite ? (System.Windows.Media.Brush)FindResource("AccentGold") : System.Windows.Media.Brushes.White;
                ShowToast(_currentVideo.IsFavorite ? "👍 Liked! Algorithm boosted for this creator." : "Removed Like");
            }
        }

        private void ThumbsDownBtn_Click(object sender, RoutedEventArgs e)
        {
            if (_currentVideo != null)
            {
                var targetVideo = _currentVideo;
                StorageService.AddDislike(targetVideo);

                ThumbsUpBtn.Foreground = System.Windows.Media.Brushes.White;
                FavBtn.Foreground = System.Windows.Media.Brushes.White;
                ThumbsDownBtn.Foreground = (System.Windows.Media.Brush)FindResource("AccentRed");

                // Completely remove from active feeds
                RemoveFeedItem(targetVideo.Id);
                _rawUnfilteredFeed.RemoveAll(v => v.Id == targetVideo.Id);

                ShowToast("👎 Disliked! Video removed & assigned negative score.");

                if (_currentFeed.Count > 0)
                {
                    PlayNextVideo();
                }
                else
                {
                    SwitchToFeedView();
                }
            }
        }

        private void FavBtn_Click(object sender, RoutedEventArgs e)
        {
            if (_currentVideo != null)
            {
                if (StorageService.IsDisliked(_currentVideo.Id))
                {
                    StorageService.RemoveDislike(_currentVideo.Id);
                    if (ThumbsDownBtn != null) ThumbsDownBtn.Foreground = System.Windows.Media.Brushes.White;
                }
                StorageService.ToggleFavorite(_currentVideo);
                FavBtn.Foreground = _currentVideo.IsFavorite ? (System.Windows.Media.Brush)FindResource("AccentGold") : System.Windows.Media.Brushes.White;
                if (ThumbsUpBtn != null) ThumbsUpBtn.Foreground = _currentVideo.IsFavorite ? (System.Windows.Media.Brush)FindResource("AccentGold") : System.Windows.Media.Brushes.White;
                ShowToast(_currentVideo.IsFavorite ? "Added to Favorites ⭐" : "Removed from Favorites");
            }
        }

        #region Video Card Context Menu Handlers

        private void ContextMenuPlay_Click(object sender, RoutedEventArgs e)
        {
            if (sender is MenuItem menuItem && menuItem.DataContext is VideoItem video)
            {
                _ = PlayVideoAsync(video);
            }
        }

        private void ContextMenuLike_Click(object sender, RoutedEventArgs e)
        {
            if (sender is MenuItem menuItem && menuItem.DataContext is VideoItem video)
            {
                if (StorageService.IsDisliked(video.Id))
                {
                    StorageService.RemoveDislike(video.Id);
                }
                StorageService.ToggleFavorite(video);
                ShowToast(video.IsFavorite ? "👍 Liked! Boosted in algorithm." : "Removed Like");
            }
        }

        private void ContextMenuDislike_Click(object sender, RoutedEventArgs e)
        {
            if (sender is MenuItem menuItem && menuItem.DataContext is VideoItem video)
            {
                StorageService.AddDislike(video);
                RemoveFeedItem(video.Id);
                _rawUnfilteredFeed.RemoveAll(v => v.Id == video.Id);
                ShowToast("👎 Disliked & removed from feed! Algorithm updated.");
            }
        }

        private void ContextMenuDelete_Click(object sender, RoutedEventArgs e)
        {
            if (sender is MenuItem menuItem && menuItem.DataContext is VideoItem video)
            {
                if (FeedTitleText?.Text == "📜 Watch History")
                {
                    StorageService.RemoveFromWatchHistory(video.Id);
                    RemoveFeedItem(video.Id);
                    _rawUnfilteredFeed.RemoveAll(v => v.Id == video.Id);
                    ShowToast("🗑️ Removed from Watch History");
                    return;
                }

                StorageService.DeleteVideo(video);
                RemoveFeedItem(video.Id);
                _rawUnfilteredFeed.RemoveAll(v => v.Id == video.Id);
                ShowToast("🗑️ Video removed from feed");
            }
        }

        private void ContextMenuDeleteChannel_Click(object sender, RoutedEventArgs e)
        {
            if (sender is MenuItem menuItem && menuItem.DataContext is VideoItem video && !string.IsNullOrWhiteSpace(video.ChannelTitle))
            {
                var ch = video.ChannelTitle.Trim();
                var result = MessageBox.Show(
                    $"Are you sure you want to permanently delete and block the channel '{ch}'?\n\nAll videos from this channel will be removed and you will never see recommendations or videos from this channel again.",
                    "Permanently Delete Channel",
                    MessageBoxButton.YesNo,
                    MessageBoxImage.Warning);

                if (result == MessageBoxResult.Yes)
                {
                    StorageService.PermanentlyDeleteChannel(ch);
                    RemoveFeedItems(v => v.ChannelTitle != null && (v.ChannelTitle.Equals(ch, StringComparison.OrdinalIgnoreCase) || v.ChannelTitle.Contains(ch, StringComparison.OrdinalIgnoreCase)));
                    _rawUnfilteredFeed.RemoveAll(v => v.ChannelTitle != null && (v.ChannelTitle.Equals(ch, StringComparison.OrdinalIgnoreCase) || v.ChannelTitle.Contains(ch, StringComparison.OrdinalIgnoreCase)));
                    ShowToast($"🚫 Channel '{ch}' permanently deleted & blocked!");
                }
            }
        }

        #region Video Tile Quick Action Buttons (Thumbs Up, Thumbs Down, Delete)

        private void CardThumbsUp_Click(object sender, RoutedEventArgs e)
        {
            e.Handled = true;
            if (sender is FrameworkElement elem && elem.DataContext is VideoItem video)
            {
                if (StorageService.IsDisliked(video.Id))
                {
                    StorageService.RemoveDislike(video.Id);
                    video.IsDisliked = false;
                }
                StorageService.ToggleFavorite(video);
                ShowToast(video.IsFavorite ? "👍 Liked! Boosted in algorithm." : "Removed Like");
            }
        }

        private void CardThumbsDown_Click(object sender, RoutedEventArgs e)
        {
            e.Handled = true;
            if (sender is FrameworkElement elem && elem.DataContext is VideoItem video)
            {
                StorageService.AddDislike(video);
                RemoveFeedItem(video.Id);
                _rawUnfilteredFeed.RemoveAll(v => v.Id == video.Id);
                ShowToast("👎 Disliked & removed from feed! Algorithm updated.");
            }
        }

        private void CardDelete_Click(object sender, RoutedEventArgs e)
        {
            e.Handled = true;
            if (sender is FrameworkElement elem && elem.DataContext is VideoItem video)
            {
                if (FeedTitleText?.Text == "📜 Watch History")
                {
                    StorageService.RemoveFromWatchHistory(video.Id);
                    RemoveFeedItem(video.Id);
                    _rawUnfilteredFeed.RemoveAll(v => v.Id == video.Id);
                    ShowToast("🗑️ Removed from Watch History");
                    return;
                }

                StorageService.DeleteVideo(video);
                RemoveFeedItem(video.Id);
                _rawUnfilteredFeed.RemoveAll(v => v.Id == video.Id);
                ShowToast("🗑️ Video removed from feed");
            }
        }

        #endregion

        private void ContextMenuFavorite_Click(object sender, RoutedEventArgs e)
        {
            if (sender is MenuItem menuItem && menuItem.DataContext is VideoItem video)
            {
                StorageService.ToggleFavorite(video);
                ShowToast(video.IsFavorite ? "⭐ Added to Favorites" : "Removed from Favorites");
            }
        }

        private void ContextMenuWatchLater_Click(object sender, RoutedEventArgs e)
        {
            if (sender is MenuItem menuItem && menuItem.DataContext is VideoItem video)
            {
                StorageService.ToggleWatchLater(video);
                ShowToast(video.IsWatchLater ? "🕒 Added to Watch Later" : "Removed from Watch Later");
            }
        }

        private void ContextMenuShare_Click(object sender, RoutedEventArgs e)
        {
            if (sender is MenuItem menuItem && menuItem.DataContext is VideoItem video)
            {
                OpenShareModal(video, 0);
            }
        }

        private void ContextMenuCopyLink_Click(object sender, RoutedEventArgs e)
        {
            if (sender is MenuItem menuItem && menuItem.DataContext is VideoItem video)
            {
                var url = $"https://youtu.be/{video.Id}";
                Clipboard.SetText(url);
                ShowToast("Video link copied to clipboard! 📋✨");
            }
        }

        private async void ContextMenuChannel_Click(object sender, RoutedEventArgs e)
        {
            if (sender is MenuItem menuItem && menuItem.DataContext is VideoItem video && !string.IsNullOrWhiteSpace(video.ChannelTitle))
            {
                await NavigateToChannelFeedAsync(video.ChannelTitle);
            }
        }

        private async void ChannelName_MouseDown(object sender, MouseButtonEventArgs e)
        {
            e.Handled = true; // Prevent triggering the card's PlayVideoAsync
            if (sender is FrameworkElement elem && elem.DataContext is VideoItem video && !string.IsNullOrWhiteSpace(video.ChannelTitle))
            {
                await NavigateToChannelFeedAsync(video.ChannelTitle);
            }
        }

        private async void CurrentVideoChannel_MouseDown(object sender, MouseButtonEventArgs e)
        {
            e.Handled = true;
            if (_currentVideo != null && !string.IsNullOrWhiteSpace(_currentVideo.ChannelTitle))
            {
                await NavigateToChannelFeedAsync(_currentVideo.ChannelTitle);
            }
        }

        #endregion



        private void WatchLaterBtn_Click(object sender, RoutedEventArgs e)
        {
            if (_currentVideo != null)
            {
                StorageService.ToggleWatchLater(_currentVideo);
                WatchLaterBtn.Foreground = _currentVideo.IsWatchLater ? (System.Windows.Media.Brush)FindResource("AccentRed") : System.Windows.Media.Brushes.White;
                ShowToast(_currentVideo.IsWatchLater ? "Added to Watch Later 🕒" : "Removed from Watch Later");
            }
        }

        private void AutoplayBtn_Click(object sender, RoutedEventArgs e)
        {
            StorageService.Settings.IsAutoplayEnabled = !StorageService.Settings.IsAutoplayEnabled;
            StorageService.Save();
            UpdateAutoplayUi();
            ShowToast(StorageService.Settings.IsAutoplayEnabled ? "▶️ Autoplay is ON" : "⏸️ Autoplay is OFF");
        }

        private void UpdateAutoplayUi()
        {
            if (AutoplayBtn != null)
            {
                AutoplayBtn.Content = StorageService.Settings.IsAutoplayEnabled ? "▶️" : "⏸️";
                AutoplayBtn.Foreground = StorageService.Settings.IsAutoplayEnabled ? (System.Windows.Media.Brush)FindResource("AccentGold") : System.Windows.Media.Brushes.Gray;
            }
        }

    }
}
