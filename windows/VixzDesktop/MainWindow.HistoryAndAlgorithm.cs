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
        private void ResetAlgorithmBtn_Click(object sender, RoutedEventArgs e)
        {
            PromptResetAlgorithm();
        }

        private void PromptResetAlgorithm()
        {
            var prompt = new Window
            {
                Title = "🤖 Reset Recommendation Algorithm",
                Width = 470,
                Height = 310,
                WindowStartupLocation = WindowStartupLocation.CenterOwner,
                Owner = this,
                Background = (System.Windows.Media.Brush)FindResource("BgDarkPrimary"),
                Foreground = System.Windows.Media.Brushes.White,
                WindowStyle = WindowStyle.ToolWindow,
                ResizeMode = ResizeMode.NoResize
            };

            var sp = new StackPanel { Margin = new Thickness(20) };

            var heading = new TextBlock
            {
                Text = "🤖 Reset Recommendation Algorithm?",
                FontSize = 15,
                FontWeight = FontWeights.Bold,
                Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"),
                Margin = new Thickness(0, 0, 0, 10)
            };

            var body = new TextBlock
            {
                Text = "This action will reset your learned algorithm database back to factory state:\n\n" +
                       "• Clears watch history & learned keyword affinities\n" +
                       "• Clears disliked videos & disliked channel penalties\n" +
                       "• Clears saved playback resume positions\n\n" +
                       "🛡️ Your Subscriptions, Favorites, and Downloads are safe and will NOT be touched.",
                FontSize = 11.5,
                Foreground = (System.Windows.Media.Brush)FindResource("TextSecondary"),
                TextWrapping = TextWrapping.Wrap,
                LineHeight = 17,
                Margin = new Thickness(0, 0, 0, 18)
            };

            var btnRow = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                HorizontalAlignment = HorizontalAlignment.Right
            };

            var cancelBtn = new Button
            {
                Content = "Cancel",
                Style = (Style)FindResource("GlassButton"),
                FontSize = 11,
                Padding = new Thickness(16, 6, 16, 6),
                Margin = new Thickness(0, 0, 10, 0)
            };
            cancelBtn.Click += (s, ev) => prompt.Close();

            var confirmBtn = new Button
            {
                Content = "Yes, Reset Algorithm",
                Style = (Style)FindResource("GlassButton"),
                Background = (System.Windows.Media.Brush)FindResource("AccentRed"),
                Foreground = System.Windows.Media.Brushes.White,
                FontWeight = FontWeights.Bold,
                FontSize = 11,
                Padding = new Thickness(16, 6, 16, 6)
            };
            confirmBtn.Click += (s, ev) =>
            {
                prompt.Close();
                StorageService.ResetAlgorithm();
                ShowToast("✨ Algorithm reset to factory defaults! Refreshing feed...");
                NavHome_Click(this, new RoutedEventArgs());
            };

            btnRow.Children.Add(cancelBtn);
            btnRow.Children.Add(confirmBtn);

            sp.Children.Add(heading);
            sp.Children.Add(body);
            sp.Children.Add(btnRow);

            prompt.Content = sp;
            prompt.ShowDialog();
        }

        private void ClearHistoryBtn_Click(object sender, RoutedEventArgs e)
        {
            PromptClearWatchHistory();
        }

        private void PromptClearWatchHistory()
        {
            var prompt = new Window
            {
                Title = "🗑️ Clear Watch History",
                Width = 440,
                Height = 240,
                WindowStartupLocation = WindowStartupLocation.CenterOwner,
                Owner = this,
                Background = (System.Windows.Media.Brush)FindResource("BgDarkPrimary"),
                Foreground = System.Windows.Media.Brushes.White,
                WindowStyle = WindowStyle.ToolWindow,
                ResizeMode = ResizeMode.NoResize
            };

            var sp = new StackPanel { Margin = new Thickness(20) };

            var heading = new TextBlock
            {
                Text = "🗑️ Clear Entire Watch History?",
                FontSize = 15,
                FontWeight = FontWeights.Bold,
                Foreground = (System.Windows.Media.Brush)FindResource("AccentRed"),
                Margin = new Thickness(0, 0, 0, 10)
            };

            var body = new TextBlock
            {
                Text = "Are you sure you want to clear your entire watch history?\n\n" +
                       "• All watched video records will be deleted.\n" +
                       "• Your Favorites, Subscriptions, and Downloads will NOT be touched.",
                FontSize = 11.5,
                Foreground = (System.Windows.Media.Brush)FindResource("TextSecondary"),
                TextWrapping = TextWrapping.Wrap,
                LineHeight = 17,
                Margin = new Thickness(0, 0, 0, 18)
            };

            var btnRow = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                HorizontalAlignment = HorizontalAlignment.Right
            };

            var cancelBtn = new Button
            {
                Content = "Cancel",
                Style = (Style)FindResource("GlassButton"),
                FontSize = 11,
                Padding = new Thickness(16, 6, 16, 6),
                Margin = new Thickness(0, 0, 10, 0)
            };
            cancelBtn.Click += (s, ev) => prompt.Close();

            var confirmBtn = new Button
            {
                Content = "Yes, Clear History",
                Style = (Style)FindResource("GlassButton"),
                Background = (System.Windows.Media.Brush)FindResource("AccentRed"),
                Foreground = System.Windows.Media.Brushes.White,
                FontWeight = FontWeights.Bold,
                FontSize = 11,
                Padding = new Thickness(16, 6, 16, 6)
            };
            confirmBtn.Click += (s, ev) =>
            {
                prompt.Close();
                StorageService.ClearWatchHistory();
                _rawUnfilteredFeed = new List<VideoItem>();
                SetFeedItems(null);
                ShowToast("🗑️ Watch history cleared");
            };

            btnRow.Children.Add(cancelBtn);
            btnRow.Children.Add(confirmBtn);

            sp.Children.Add(heading);
            sp.Children.Add(body);
            sp.Children.Add(btnRow);

            prompt.Content = sp;
            prompt.ShowDialog();
        }

        private void SubscribeToggleBtn_Click(object sender, RoutedEventArgs e)
        {
            if (_currentVideo == null || string.IsNullOrWhiteSpace(_currentVideo.ChannelTitle)) return;
            var channel = _currentVideo.ChannelTitle.Trim();

            if (UserProfileData.IsSubscribed(channel))
            {
                UserProfileData.RemoveSubscribedChannel(channel);
                ShowToast($"Unsubscribed from {channel}");
            }
            else
            {
                UserProfileData.AddSubscribedChannel(channel);
                ShowToast($"Subscribed to {channel}!");
            }
            RefreshSubscribedChannelsUi();
        }

        private void UpdateSubscribeToggleBtn()
        {
            if (_currentVideo == null || string.IsNullOrWhiteSpace(_currentVideo.ChannelTitle))
            {
                SubscribeToggleBtn.Visibility = Visibility.Collapsed;
                return;
            }

            SubscribeToggleBtn.Visibility = Visibility.Visible;
            bool isSubbed = UserProfileData.IsSubscribed(_currentVideo.ChannelTitle);
            if (isSubbed)
            {
                SubscribeToggleBtn.Content = "✓ Subscribed";
                SubscribeToggleBtn.Foreground = (System.Windows.Media.Brush)FindResource("AccentGold");
            }
            else
            {
                SubscribeToggleBtn.Content = "+ Subscribe";
                SubscribeToggleBtn.Foreground = System.Windows.Media.Brushes.White;
            }
        }

    }
}
