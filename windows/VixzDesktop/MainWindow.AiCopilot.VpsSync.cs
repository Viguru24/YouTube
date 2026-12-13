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
        private void VpsSyncSettings_Click(object sender, RoutedEventArgs e)
        {
            var prompt = new Window
            {
                Title = "☁️ VPS Cross-Device Cloud Sync",
                Width = 500,
                Height = 440,
                WindowStartupLocation = WindowStartupLocation.CenterOwner,
                Owner = this,
                Background = (System.Windows.Media.Brush)FindResource("BgDarkPrimary"),
                Foreground = System.Windows.Media.Brushes.White,
                WindowStyle = WindowStyle.ToolWindow,
                ResizeMode = ResizeMode.NoResize
            };

            var sp = new StackPanel { Margin = new Thickness(18) };

            var heading = new TextBlock
            {
                Text = "☁️ VPS Cross-Device Synchronization",
                FontSize = 14,
                FontWeight = FontWeights.Bold,
                Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"),
                Margin = new Thickness(0, 0, 0, 6)
            };

            var desc = new TextBlock
            {
                Text = "Synchronize watched videos, playback positions, and algorithm preferences directly with your private VPS sync server so you never see or re-watch the same video twice across PC and Mobile.",
                FontSize = 11.5,
                Foreground = (System.Windows.Media.Brush)FindResource("TextSecondary"),
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 0, 0, 14)
            };

            var urlLabel = new TextBlock
            {
                Text = "VPS Server URL (e.g. http://192.168.1.100:8089 or https://sync.mydomain.com):",
                FontSize = 11,
                Foreground = (System.Windows.Media.Brush)FindResource("TextPrimary"),
                Margin = new Thickness(0, 0, 0, 4)
            };

            var urlBox = new TextBox
            {
                Text = StorageService.Settings.VpsServerUrl ?? "",
                Background = (System.Windows.Media.Brush)FindResource("BgDarkTertiary"),
                Foreground = System.Windows.Media.Brushes.White,
                BorderBrush = (System.Windows.Media.Brush)FindResource("BorderSubtle"),
                FontSize = 12,
                Padding = new Thickness(8, 6, 8, 6),
                Margin = new Thickness(0, 0, 0, 10)
            };

            var keyLabel = new TextBlock
            {
                Text = "Optional API Key / Access Token:",
                FontSize = 11,
                Foreground = (System.Windows.Media.Brush)FindResource("TextPrimary"),
                Margin = new Thickness(0, 0, 0, 4)
            };

            var keyBox = new TextBox
            {
                Text = StorageService.Settings.VpsApiKey ?? "",
                Background = (System.Windows.Media.Brush)FindResource("BgDarkTertiary"),
                Foreground = System.Windows.Media.Brushes.White,
                BorderBrush = (System.Windows.Media.Brush)FindResource("BorderSubtle"),
                FontSize = 12,
                Padding = new Thickness(8, 6, 8, 6),
                Margin = new Thickness(0, 0, 0, 10)
            };

            var autoSyncCb = new CheckBox
            {
                Content = "Enable automatic background sync (every 5 minutes)",
                IsChecked = StorageService.Settings.IsVpsSyncEnabled,
                Foreground = (System.Windows.Media.Brush)FindResource("TextSecondary"),
                FontSize = 11.5,
                Margin = new Thickness(0, 0, 0, 12)
            };

            var lastSyncText = StorageService.Settings.LastVpsSyncTime.HasValue 
                ? $"Last Synced: {StorageService.Settings.LastVpsSyncTime.Value.ToLocalTime():g}" 
                : "Not synced yet";

            var statusBlock = new TextBlock
            {
                Text = $"Status: {lastSyncText} • Watched videos recorded: {StorageService.Settings.WatchHistory.Count}",
                FontSize = 11,
                Foreground = (System.Windows.Media.Brush)FindResource("TextMuted"),
                Margin = new Thickness(0, 0, 0, 14),
                TextWrapping = TextWrapping.Wrap
            };

            var btnRow = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };

            var testBtn = new Button
            {
                Content = "⚡ Test & Sync Now",
                Style = (Style)FindResource("GlassButton"),
                Padding = new Thickness(12, 6, 12, 6),
                Margin = new Thickness(0, 0, 8, 0)
            };

            var saveBtn = new Button
            {
                Content = "Save Settings",
                Style = (Style)FindResource("GlassButton"),
                Background = (System.Windows.Media.Brush)FindResource("AccentGold"),
                Foreground = System.Windows.Media.Brushes.Black,
                FontWeight = FontWeights.Bold,
                Padding = new Thickness(14, 6, 14, 6)
            };

            testBtn.Click += async (s, ev) =>
            {
                var url = urlBox.Text.Trim();
                var key = keyBox.Text.Trim();
                if (string.IsNullOrWhiteSpace(url))
                {
                    statusBlock.Foreground = System.Windows.Media.Brushes.OrangeRed;
                    statusBlock.Text = "Please enter a VPS server URL first.";
                    return;
                }

                statusBlock.Foreground = (System.Windows.Media.Brush)FindResource("AccentGold");
                statusBlock.Text = "Connecting & synchronizing with VPS...";
                testBtn.IsEnabled = false;

                StorageService.Settings.VpsServerUrl = url;
                StorageService.Settings.VpsApiKey = string.IsNullOrWhiteSpace(key) ? null : key;
                StorageService.Settings.IsVpsSyncEnabled = autoSyncCb.IsChecked == true;

                var (success, message) = await VpsSyncService.SyncWithServerAsync();
                testBtn.IsEnabled = true;

                if (success)
                {
                    statusBlock.Foreground = System.Windows.Media.Brushes.LightGreen;
                    statusBlock.Text = $"✅ {message}";
                    ShowToast("☁️ Synced with VPS successfully!");
                }
                else
                {
                    statusBlock.Foreground = System.Windows.Media.Brushes.OrangeRed;
                    statusBlock.Text = $"❌ {message}";
                }
            };

            saveBtn.Click += (s, ev) =>
            {
                var url = urlBox.Text.Trim();
                var key = keyBox.Text.Trim();
                StorageService.Settings.VpsServerUrl = string.IsNullOrWhiteSpace(url) ? null : url;
                StorageService.Settings.VpsApiKey = string.IsNullOrWhiteSpace(key) ? null : key;
                StorageService.Settings.IsVpsSyncEnabled = autoSyncCb.IsChecked == true;
                StorageService.Save();
                ShowToast("☁️ VPS Sync Settings Saved!");
                prompt.Close();
            };

            btnRow.Children.Add(testBtn);
            btnRow.Children.Add(saveBtn);

            sp.Children.Add(heading);
            sp.Children.Add(desc);
            sp.Children.Add(urlLabel);
            sp.Children.Add(urlBox);
            sp.Children.Add(keyLabel);
            sp.Children.Add(keyBox);
            sp.Children.Add(autoSyncCb);
            sp.Children.Add(statusBlock);
            sp.Children.Add(btnRow);

            prompt.Content = sp;
            prompt.ShowDialog();
        }

    }
}
