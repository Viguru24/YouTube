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
        private void AiSettingsBtn_Click(object sender, RoutedEventArgs e)
        {
            var currentKey = StorageService.Settings.GeminiApiKey ?? "";
            if (string.IsNullOrWhiteSpace(currentKey))
            {
                var autoKey = AiCopilotService.TryDetectLocalFreeLlmApiKey();
                if (!string.IsNullOrWhiteSpace(autoKey)) currentKey = autoKey;
            }

            var prompt = new Window
            {
                Title = "⚙️ Vixz AI Brain Settings",
                Width = 540,
                Height = 390,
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
                Text = "⚡ Connect Real AI (Gemini / Groq / OpenAI / FreeLLMAPI)",
                FontSize = 14,
                FontWeight = FontWeights.Bold,
                Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"),
                Margin = new Thickness(0, 0, 0, 8)
            };
            var desc = new TextBlock
            {
                Text = "Paste your API key below. Supported providers:\n• Google Gemini (AIzaSy...) — free, recommended, no VPN issues\n• Groq (gsk_...) — fast, free tier\n• OpenAI (sk-...) — paid\n• FreeLLMAPI (freellma...) — local proxy, works behind any VPN",
                FontSize = 11.5,
                Foreground = (System.Windows.Media.Brush)FindResource("TextSecondary"),
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 0, 0, 10)
            };

            var linkRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 12) };

            var autoDetectBtn = new Button
            {
                Content = "⚡ Auto-Detect FreeLLMAPI",
                Style = (Style)FindResource("GlassButton"),
                Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"),
                FontSize = 11,
                Padding = new Thickness(10, 5, 10, 5),
                Margin = new Thickness(0, 0, 8, 0),
                HorizontalAlignment = HorizontalAlignment.Left
            };

            var linkBtn = new Button
            {
                Content = "🌐 Get Gemini Key",
                Style = (Style)FindResource("GlassButton"),
                FontSize = 11,
                Padding = new Thickness(10, 5, 10, 5),
                Margin = new Thickness(0, 0, 8, 0),
                HorizontalAlignment = HorizontalAlignment.Left
            };
            linkBtn.Click += (s, ev) =>
            {
                try
                {
                    System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                    {
                        FileName = "https://aistudio.google.com/apikey",
                        UseShellExecute = true
                    });
                }
                catch { }
            };

            var freeLlmBtn = new Button
            {
                Content = "🔌 FreeLLMAPI Site",
                Style = (Style)FindResource("GlassButton"),
                FontSize = 11,
                Padding = new Thickness(10, 5, 10, 5),
                HorizontalAlignment = HorizontalAlignment.Left
            };
            freeLlmBtn.Click += (s, ev) =>
            {
                try
                {
                    System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                    {
                        FileName = "https://freellmapi.com",
                        UseShellExecute = true
                    });
                }
                catch { }
            };
            linkRow.Children.Add(autoDetectBtn);
            linkRow.Children.Add(linkBtn);
            linkRow.Children.Add(freeLlmBtn);

            var txtBox = new TextBox
            {
                Text = currentKey,
                Background = (System.Windows.Media.Brush)FindResource("BgDarkTertiary"),
                Foreground = System.Windows.Media.Brushes.White,
                BorderBrush = (System.Windows.Media.Brush)FindResource("BorderSubtle"),
                FontSize = 12,
                Padding = new Thickness(8, 6, 8, 6),
                Margin = new Thickness(0, 0, 0, 10)
            };

            var statusBlock = new TextBlock
            {
                Text = "",
                FontSize = 11,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 0, 0, 12)
            };

            autoDetectBtn.Click += async (s, ev) =>
            {
                var detected = AiCopilotService.TryDetectLocalFreeLlmApiKey();
                if (!string.IsNullOrWhiteSpace(detected))
                {
                    txtBox.Text = detected;
                    statusBlock.Text = "⏳ Testing detected FreeLLMAPI key...";
                    statusBlock.Foreground = (System.Windows.Media.Brush)FindResource("TextSecondary");
                    var (ok, msg, resKey) = await AiCopilotService.ValidateApiKeyAsync(detected);
                    statusBlock.Text = msg;
                    statusBlock.Foreground = ok
                        ? new System.Windows.Media.SolidColorBrush(System.Windows.Media.Colors.LightGreen)
                        : new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#FF7043"));
                }
                else
                {
                    statusBlock.Text = "⚠️ FreeLLMAPI desktop app not found or not initialized.";
                    statusBlock.Foreground = (System.Windows.Media.Brush)FindResource("AccentGold");
                }
            };

            var btnRow = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };

            var testBtn = new Button
            {
                Content = "Test Key",
                Style = (Style)FindResource("GlassButton"),
                Padding = new Thickness(12, 6, 12, 6),
                Margin = new Thickness(0, 0, 8, 0)
            };
            testBtn.Click += async (s, ev) =>
            {
                var val = txtBox.Text.Trim();
                if (string.IsNullOrWhiteSpace(val))
                {
                    statusBlock.Text = "⚠️ Please enter an API key to test.";
                    statusBlock.Foreground = (System.Windows.Media.Brush)FindResource("AccentGold");
                    return;
                }
                statusBlock.Text = "⏳ Testing API connection...";
                statusBlock.Foreground = (System.Windows.Media.Brush)FindResource("TextSecondary");
                testBtn.IsEnabled = false;

                var (ok, msg, resKey) = await AiCopilotService.ValidateApiKeyAsync(val);
                if (!string.IsNullOrWhiteSpace(resKey) && resKey != val)
                {
                    txtBox.Text = resKey;
                }
                statusBlock.Text = msg;
                statusBlock.Foreground = ok
                    ? new System.Windows.Media.SolidColorBrush(System.Windows.Media.Colors.LightGreen)
                    : new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#FF7043"));
                testBtn.IsEnabled = true;
            };

            var clearBtn = new Button
            {
                Content = "Clear Key",
                Style = (Style)FindResource("GlassButton"),
                Padding = new Thickness(12, 6, 12, 6),
                Margin = new Thickness(0, 0, 8, 0)
            };
            clearBtn.Click += (s, ev) =>
            {
                StorageService.Settings.GeminiApiKey = null;
                StorageService.Save();
                ShowToast("Cleared AI API Key");
                prompt.Close();
            };

            var saveBtn = new Button
            {
                Content = "Save & Activate",
                Style = (Style)FindResource("GlassButton"),
                Background = (System.Windows.Media.Brush)FindResource("AccentGold"),
                Foreground = System.Windows.Media.Brushes.Black,
                FontWeight = FontWeights.Bold,
                Padding = new Thickness(14, 6, 14, 6)
            };
            saveBtn.Click += (s, ev) =>
            {
                var val = txtBox.Text.Trim();
                StorageService.Settings.GeminiApiKey = string.IsNullOrWhiteSpace(val) ? null : val;
                StorageService.Save();
                ShowToast("✨ AI Brain Settings Saved!");
                prompt.Close();
            };

            btnRow.Children.Add(testBtn);
            btnRow.Children.Add(clearBtn);
            btnRow.Children.Add(saveBtn);

            sp.Children.Add(heading);
            sp.Children.Add(desc);
            sp.Children.Add(linkRow);
            sp.Children.Add(txtBox);
            sp.Children.Add(statusBlock);
            sp.Children.Add(btnRow);

            prompt.Content = sp;
            prompt.ShowDialog();
        }

        private void UpdateJevButtonUi()
        {
            if (JevAgentBtn == null) return;
            if (StorageService.Settings.IsJevEnabled && !string.IsNullOrWhiteSpace(StorageService.Settings.JevApiKey))
            {
                JevAgentBtn.Content = "⚡ Jev ON";
                JevAgentBtn.Foreground = (System.Windows.Media.Brush)FindResource("AccentGold");
            }
            else
            {
                JevAgentBtn.Content = "⚡ Jev OFF";
                JevAgentBtn.Foreground = (System.Windows.Media.Brush)FindResource("TextSecondary");
            }
        }

        private void JevSettings_Click(object sender, RoutedEventArgs e)
        {
            var prompt = new Window
            {
                Title = "⚡ TypeSafe AI Jev System-One Settings",
                Width = 540,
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
                Text = "⚡ TypeSafe AI Jev System-One Decision Engine",
                FontSize = 14,
                FontWeight = FontWeights.Bold,
                Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"),
                Margin = new Thickness(0, 0, 0, 6)
            };

            var desc = new TextBlock
            {
                Text = "Jev is an ultra-fast (70-300ms) non-generative decision model designed for browser automation. In Vixz Desktop, it powers:\n" +
                       "• 🔐 Autonomous Google Account Chooser & Cookie Consent Bypassing\n" +
                       "• 📺 Smart Viewport / Playback Quality Arbitration\n" +
                       "• 🎵 Autonomous Content Curator & Next-Up DJ\n" +
                       "• 🛡️ Smart Duplicate & Similar-Song Download Guard",
                FontSize = 11.5,
                Foreground = (System.Windows.Media.Brush)FindResource("TextSecondary"),
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 0, 0, 10)
            };

            // Toggle switch / checkbox
            var toggleRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 12) };
            var toggleCheck = new CheckBox
            {
                Content = "Enable Jev System-One Autonomous Engine",
                IsChecked = StorageService.Settings.IsJevEnabled,
                Foreground = System.Windows.Media.Brushes.White,
                FontSize = 12,
                FontWeight = FontWeights.SemiBold,
                VerticalAlignment = VerticalAlignment.Center
            };
            toggleRow.Children.Add(toggleCheck);

            // Direct Link Button to Console
            var linkRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 10) };
            var linkBtn = new Button
            {
                Content = "🌐 Get Jev API Key ($5 Free Credit at console.typesafe.ai)",
                Style = (Style)FindResource("GlassButton"),
                Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"),
                FontSize = 11,
                Padding = new Thickness(12, 6, 12, 6),
                HorizontalAlignment = HorizontalAlignment.Left
            };
            linkBtn.Click += (s, ev) =>
            {
                try
                {
                    System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                    {
                        FileName = "https://console.typesafe.ai",
                        UseShellExecute = true
                    });
                }
                catch { }
            };
            linkRow.Children.Add(linkBtn);

            var keyLabel = new TextBlock
            {
                Text = "TypeSafe AI API Key (apikey_...):",
                FontSize = 11,
                Foreground = (System.Windows.Media.Brush)FindResource("TextPrimary"),
                Margin = new Thickness(0, 0, 0, 4)
            };

            var keyBox = new TextBox
            {
                Text = StorageService.Settings.JevApiKey ?? "",
                Background = (System.Windows.Media.Brush)FindResource("BgDarkTertiary"),
                Foreground = System.Windows.Media.Brushes.White,
                BorderBrush = (System.Windows.Media.Brush)FindResource("BorderSubtle"),
                FontSize = 12,
                Padding = new Thickness(8, 6, 8, 6),
                Margin = new Thickness(0, 0, 0, 10)
            };

            var statusBlock = new TextBlock
            {
                Text = StorageService.Settings.IsJevEnabled ? "🟢 Jev is currently ACTIVE" : "⚪ Jev is currently DISABLED",
                FontSize = 11,
                Foreground = StorageService.Settings.IsJevEnabled
                    ? new System.Windows.Media.SolidColorBrush(System.Windows.Media.Colors.LightGreen)
                    : (System.Windows.Media.Brush)FindResource("TextSecondary"),
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 0, 0, 12)
            };

            var btnRow = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };

            var testBtn = new Button
            {
                Content = "Test Jev Key",
                Style = (Style)FindResource("GlassButton"),
                Padding = new Thickness(12, 6, 12, 6),
                Margin = new Thickness(0, 0, 8, 0)
            };
            testBtn.Click += async (s, ev) =>
            {
                var val = keyBox.Text.Trim();
                if (string.IsNullOrWhiteSpace(val))
                {
                    statusBlock.Text = "⚠️ Please enter an API key to test.";
                    statusBlock.Foreground = (System.Windows.Media.Brush)FindResource("AccentGold");
                    return;
                }
                statusBlock.Text = "⏳ Testing TypeSafe Jev System-One connection...";
                statusBlock.Foreground = (System.Windows.Media.Brush)FindResource("TextSecondary");
                testBtn.IsEnabled = false;

                var (ok, msg) = await JevService.ValidateApiKeyAsync(val);
                statusBlock.Text = msg;
                statusBlock.Foreground = ok
                    ? new System.Windows.Media.SolidColorBrush(System.Windows.Media.Colors.LightGreen)
                    : new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#FF7043"));
                testBtn.IsEnabled = true;
            };

            var clearBtn = new Button
            {
                Content = "Clear Key",
                Style = (Style)FindResource("GlassButton"),
                Padding = new Thickness(12, 6, 12, 6),
                Margin = new Thickness(0, 0, 8, 0)
            };
            clearBtn.Click += (s, ev) =>
            {
                keyBox.Text = "";
                StorageService.Settings.JevApiKey = null;
                StorageService.Save();
                UpdateJevButtonUi();
                ShowToast("Cleared Jev API Key");
            };

            var saveBtn = new Button
            {
                Content = "Save & Apply",
                Style = (Style)FindResource("GlassButton"),
                Background = (System.Windows.Media.Brush)FindResource("AccentGold"),
                Foreground = System.Windows.Media.Brushes.Black,
                FontWeight = FontWeights.Bold,
                Padding = new Thickness(14, 6, 14, 6)
            };
            saveBtn.Click += (s, ev) =>
            {
                var val = keyBox.Text.Trim();
                StorageService.Settings.JevApiKey = string.IsNullOrWhiteSpace(val) ? null : val;
                StorageService.Settings.IsJevEnabled = toggleCheck.IsChecked ?? true;
                StorageService.Save();
                UpdateJevButtonUi();
                ShowToast($"⚡ Jev System-One Settings Saved! ({(StorageService.Settings.IsJevEnabled ? "Enabled" : "Disabled")})");
                prompt.Close();
            };

            btnRow.Children.Add(testBtn);
            btnRow.Children.Add(clearBtn);
            btnRow.Children.Add(saveBtn);

            sp.Children.Add(heading);
            sp.Children.Add(desc);
            sp.Children.Add(toggleRow);
            sp.Children.Add(linkRow);
            sp.Children.Add(keyLabel);
            sp.Children.Add(keyBox);
            sp.Children.Add(statusBlock);
            sp.Children.Add(btnRow);

            prompt.Content = sp;
            prompt.ShowDialog();
        }

    }
}
