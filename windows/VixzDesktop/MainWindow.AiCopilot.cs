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
        #region AI Copilot & Assistant

        private void AiCopilotBtn_Click(object sender, RoutedEventArgs e)
        {
            ToggleAiCopilotDrawer();
        }

        private double _savedAiDrawerWidth = 390;

        private void CloseAiCopilot_Click(object sender, RoutedEventArgs e)
        {
            if (AiDrawerCol.ActualWidth > 200)
            {
                _savedAiDrawerWidth = AiDrawerCol.ActualWidth;
            }
            AiCopilotPanel.Visibility = Visibility.Collapsed;
            AiGridSplitter.Visibility = Visibility.Collapsed;
            AiDrawerCol.Width = new GridLength(0);
            SpeechService.Instance.StopSpeaking();
            SpeechService.Instance.StopListening();
            ResetAiMicBtnUi();
        }

        // ---- AI Font Size Controls ----
        private const double AiFontSizeDefault = 14.0;

        private void AiFontSizeSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
        {
            if (AiMessageStack == null) return;
            ApplyAiFontSize(e.NewValue);

            // Persist setting permanently
            if (Math.Abs(StorageService.Settings.AiFontSize - e.NewValue) > 0.05)
            {
                StorageService.Settings.AiFontSize = e.NewValue;
                StorageService.Save();
            }
        }

        private void AiFontResetBtn_Click(object sender, RoutedEventArgs e)
        {
            if (AiFontSizeSlider != null)
            {
                AiFontSizeSlider.Value = AiFontSizeDefault;
                StorageService.Settings.AiFontSize = AiFontSizeDefault;
                StorageService.Save();
            }
        }

        private void AiChatScrollViewer_PreviewMouseWheel(object sender, System.Windows.Input.MouseWheelEventArgs e)
        {
            // Ctrl+Scroll changes font size; plain scroll handled normally
            if (System.Windows.Input.Keyboard.IsKeyDown(System.Windows.Input.Key.LeftCtrl) ||
                System.Windows.Input.Keyboard.IsKeyDown(System.Windows.Input.Key.RightCtrl))
            {
                e.Handled = true;
                double delta = e.Delta > 0 ? 0.5 : -0.5;
                double newVal = Math.Clamp((AiFontSizeSlider?.Value ?? AiFontSizeDefault) + delta,
                                           AiFontSizeSlider?.Minimum ?? 11,
                                           AiFontSizeSlider?.Maximum ?? 20);
                if (AiFontSizeSlider != null) AiFontSizeSlider.Value = newVal;
            }
        }

        private void ApplyAiFontSize(double size)
        {
            // Walk all TextBlocks inside AiMessageStack and scale them
            foreach (var tb in FindVisualChildren<TextBlock>(AiMessageStack))
            {
                // Scale relative to the element's original role:
                // Headers (bold) stay slightly smaller; body text gets the full size
                if (tb.FontWeight == FontWeights.Bold)
                    tb.FontSize = Math.Max(size - 1.5, 9);
                else
                    tb.FontSize = size;
            }
        }

        private static IEnumerable<T> FindVisualChildren<T>(System.Windows.DependencyObject parent) where T : System.Windows.DependencyObject
        {
            if (parent == null) yield break;
            int count = System.Windows.Media.VisualTreeHelper.GetChildrenCount(parent);
            for (int i = 0; i < count; i++)
            {
                var child = System.Windows.Media.VisualTreeHelper.GetChild(parent, i);
                if (child is T t) yield return t;
                foreach (var desc in FindVisualChildren<T>(child))
                    yield return desc;
            }
        }

        private void ToggleAiCopilotDrawer()
        {
            if (AiCopilotPanel.Visibility == Visibility.Visible)
            {
                CloseAiCopilot_Click(null!, null!);
            }
            else
            {
                AiCopilotPanel.Visibility = Visibility.Visible;
                AiGridSplitter.Visibility = Visibility.Visible;
                AiDrawerCol.Width = new GridLength(Math.Max(320, _savedAiDrawerWidth));
                if (AiFontSizeSlider != null && StorageService.Settings.AiFontSize >= 11 && StorageService.Settings.AiFontSize <= 20)
                {
                    AiFontSizeSlider.Value = StorageService.Settings.AiFontSize;
                    ApplyAiFontSize(StorageService.Settings.AiFontSize);
                }
                AiPromptBox.Focus();
            }
        }

        private void AiChipSummarize_Click(object sender, RoutedEventArgs e)
        {
            _ = SubmitAiCommandAsync("Summarise this video");
        }

        private void AiChipLofi_Click(object sender, RoutedEventArgs e)
        {
            _ = SubmitAiCommandAsync("Play Lofi Beats live");
        }

        private void AiChipTimer_Click(object sender, RoutedEventArgs e)
        {
            _ = SubmitAiCommandAsync("Set sleep timer for 30 minutes");
        }

        private void AiChipNews_Click(object sender, RoutedEventArgs e)
        {
            _ = SubmitAiCommandAsync("Find breaking news from today");
        }

        private async void AiPromptBox_KeyDown(object sender, KeyEventArgs e)
        {
            if (e.Key == Key.Enter)
            {
                await SubmitAiCommandAsync();
            }
        }

        private async void AiSendBtn_Click(object sender, RoutedEventArgs e)
        {
            await SubmitAiCommandAsync();
        }

        private async Task SubmitAiCommandAsync(string? explicitPrompt = null)
        {
            var prompt = explicitPrompt ?? AiPromptBox.Text.Trim();
            if (string.IsNullOrWhiteSpace(prompt)) return;

            if (AiCopilotPanel.Visibility != Visibility.Visible)
            {
                AiCopilotPanel.Visibility = Visibility.Visible;
                AiGridSplitter.Visibility = Visibility.Visible;
                AiDrawerCol.Width = new GridLength(Math.Max(320, _savedAiDrawerWidth));
            }

            AiPromptBox.Text = "";

            // 1. Add User Message Card
            AddUserMessageBubble(prompt);

            // 2. Add Thinking Indicator
            var thinkingCard = AddThinkingBubble();

            try
            {
                // 3. Process via AiCopilotService with WebView2 transcript fetcher delegate
                var result = await AiCopilotService.ProcessCommandAsync(prompt, _currentVideo, async (vid) =>
                {
                    try
                    {
                        if (VideoWebView.CoreWebView2 != null)
                        {
                            var rawJson = await VideoWebView.ExecuteScriptAsync($"fetchTranscript('{vid}')");
                            if (!string.IsNullOrWhiteSpace(rawJson) && rawJson != "null" && rawJson != "\"\"")
                            {
                                return Newtonsoft.Json.JsonConvert.DeserializeObject<string>(rawJson) ?? "";
                            }
                        }
                    }
                    catch { }
                    return "";
                });

                // Remove thinking indicator
                AiMessageStack.Children.Remove(thinkingCard);

                // 4. Render AI Response
                AddAiResponseBubble(result);

                // 5. Execute side effects
                if (result.Type == AiCommandType.PlayVideo && result.TargetVideo != null)
                {
                    await PlayVideoAsync(result.TargetVideo);
                    ShowToast($"▶ Playing {result.TargetVideo.Title}");
                }
                else if (result.Type == AiCommandType.ControlSeek && result.SeekSeconds.HasValue)
                {
                    await VideoWebView.ExecuteScriptAsync($"seek({result.SeekSeconds.Value.ToString(System.Globalization.CultureInfo.InvariantCulture)})");
                    ShowToast(result.SeekSeconds.Value > 0 ? $"⏩ +{result.SeekSeconds.Value}s" : $"⏪ {result.SeekSeconds.Value}s");
                }
                else if (result.Type == AiCommandType.ControlPause)
                {
                    await VideoWebView.ExecuteScriptAsync("pauseVideo()");
                    ShowToast("⏸️ Paused");
                }
                else if (result.Type == AiCommandType.ControlPlay)
                {
                    await VideoWebView.ExecuteScriptAsync("playVideo()");
                    ShowToast("▶ Resumed");
                }
                else if (result.Type == AiCommandType.SetSleepTimer && result.TimerMinutes.HasValue)
                {
                    ArmSleepTimer(result.TimerMinutes.Value);
                }
                else if (result.Type == AiCommandType.SearchFeed && !string.IsNullOrWhiteSpace(result.SearchQuery))
                {
                    SearchBox.Text = result.SearchQuery;
                    await PerformSearchWithFiltersAsync();
                }
            }
            catch (Exception ex)
            {
                AiMessageStack.Children.Remove(thinkingCard);
                AddSimpleAiText($"⚠️ Error: {ex.Message}");
            }

            AiChatScrollViewer.ScrollToEnd();
        }

        private void AddUserMessageBubble(string text)
        {
            var border = new Border
            {
                Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#3E2866")),
                BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#809355FF")),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(12, 12, 2, 12),
                Padding = new Thickness(12, 8, 12, 8),
                Margin = new Thickness(30, 4, 0, 6),
                HorizontalAlignment = HorizontalAlignment.Right
            };

            var tb = new TextBlock
            {
                Text = text,
                Foreground = System.Windows.Media.Brushes.White,
                FontSize = 12.5,
                TextWrapping = TextWrapping.Wrap
            };

            border.Child = tb;
            AiMessageStack.Children.Add(border);
        }

        private Border AddThinkingBubble()
        {
            var border = new Border
            {
                Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#1C1C28")),
                CornerRadius = new CornerRadius(12),
                Padding = new Thickness(10, 6, 10, 6),
                Margin = new Thickness(0, 4, 30, 6),
                HorizontalAlignment = HorizontalAlignment.Left
            };
            var tb = new TextBlock
            {
                Text = "✨ AI is analyzing...",
                Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"),
                FontSize = 12,
                FontWeight = FontWeights.SemiBold
            };
            border.Child = tb;
            AiMessageStack.Children.Add(border);
            AiChatScrollViewer.ScrollToEnd();
            return border;
        }

        private void AddSimpleAiText(string text)
        {
            var border = new Border
            {
                Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#181824")),
                BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#33FFFFFF")),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(12, 12, 12, 2),
                Padding = new Thickness(12, 10, 12, 10),
                Margin = new Thickness(0, 4, 20, 6),
                HorizontalAlignment = HorizontalAlignment.Left
            };
            var tb = new TextBlock
            {
                Text = text,
                Foreground = System.Windows.Media.Brushes.White,
                FontSize = 12,
                TextWrapping = TextWrapping.Wrap
            };
            border.Child = tb;
            AiMessageStack.Children.Add(border);
            if (AiFontSizeSlider != null)
            {
                ApplyAiFontSize(AiFontSizeSlider.Value);
            }
        }

        private void SearchMicBtn_Click(object sender, RoutedEventArgs e)
        {
            if (SpeechService.Instance.IsListening)
            {
                SpeechService.Instance.StopListening();
                ResetSearchMicBtnUi();
                return;
            }

            SearchBox.Focus();
            var started = SpeechService.Instance.StartListening(
                onHypothesis: (hypothesis) =>
                {
                    SearchBox.Text = hypothesis;
                    SearchBox.CaretIndex = hypothesis.Length;
                },
                onFinalResult: async (finalText) =>
                {
                    SearchBox.Text = finalText;
                    SearchBox.CaretIndex = finalText.Length;
                    ResetSearchMicBtnUi();
                    await PerformSearchWithFiltersAsync();
                },
                onError: (err) =>
                {
                    ResetSearchMicBtnUi();
                    ShowToast($"⚠️ {err}");
                },
                onStopped: () =>
                {
                    ResetSearchMicBtnUi();
                });

            if (started)
            {
                SearchMicBtn.Content = "🔴";
                SearchMicBtn.Background = new System.Windows.Media.SolidColorBrush(
                    (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#E53935"));
                SearchMicBtn.ToolTip = "Listening... Speak now (Click to stop)";
                ShowToast("🎙️ Listening for search...");
            }
        }

        private void ResetSearchMicBtnUi()
        {
            SearchMicBtn.Content = "🎙️";
            SearchMicBtn.ClearValue(Button.BackgroundProperty);
            SearchMicBtn.ToolTip = "Voice Search (Click to speak)";
        }

        private void AiMicBtn_Click(object sender, RoutedEventArgs e)
        {
            if (SpeechService.Instance.IsListening)
            {
                SpeechService.Instance.StopListening();
                ResetAiMicBtnUi();
                return;
            }

            AiPromptBox.Focus();
            var started = SpeechService.Instance.StartListening(
                onHypothesis: (hypothesis) =>
                {
                    AiPromptBox.Text = hypothesis;
                    AiPromptBox.CaretIndex = hypothesis.Length;
                },
                onFinalResult: (finalText) =>
                {
                    AiPromptBox.Text = finalText;
                    AiPromptBox.CaretIndex = finalText.Length;
                    ResetAiMicBtnUi();
                    _ = SubmitAiCommandAsync(finalText);
                },
                onError: (err) =>
                {
                    ResetAiMicBtnUi();
                    ShowToast($"⚠️ {err}");
                },
                onStopped: () =>
                {
                    ResetAiMicBtnUi();
                });

            if (started)
            {
                AiMicBtn.Content = "🔴";
                AiMicBtn.Background = new System.Windows.Media.SolidColorBrush(
                    (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#E53935"));
                AiMicBtn.ToolTip = "Listening... Speak now (Click to stop)";
                ShowToast("🎙️ Listening... Speak your command");
            }
        }

        private void ResetAiMicBtnUi()
        {
            AiMicBtn.Content = "🎙️";
            AiMicBtn.ClearValue(Button.BackgroundProperty);
            AiMicBtn.ToolTip = "Voice Command (Click to speak)";
        }

        #endregion
    }
}
