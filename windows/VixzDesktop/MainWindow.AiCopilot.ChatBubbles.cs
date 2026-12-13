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
        private void AddAiResponseBubble(AiCommandResult result)
        {
            var mainContainer = new StackPanel
            {
                Margin = new Thickness(0, 4, 10, 8),
                HorizontalAlignment = HorizontalAlignment.Stretch
            };

            // 1. Text Message
            if (!string.IsNullOrWhiteSpace(result.ResponseMessage))
            {
                var textBorder = new Border
                {
                    Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#1C1C28")),
                    BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#33FFD700")),
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(12, 12, 12, 2),
                    Padding = new Thickness(12, 10, 12, 10),
                    Margin = new Thickness(0, 0, 0, 6)
                };
                var tb = new TextBlock
                {
                    Text = result.ResponseMessage.Replace("**", "").Replace("*", ""),
                    Foreground = System.Windows.Media.Brushes.White,
                    FontSize = 12,
                    TextWrapping = TextWrapping.Wrap
                };
                textBorder.Child = tb;
                mainContainer.Children.Add(textBorder);
            }

            // 2. Rich Summary Card (if Summarize command)
            if (result.Summary != null)
            {
                var sum = result.Summary;
                var card = new Border
                {
                    Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#14141E")),
                    BorderBrush = (System.Windows.Media.Brush)FindResource("AccentGold"),
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(12),
                    Padding = new Thickness(14, 14, 14, 14),
                    Margin = new Thickness(0, 4, 0, 6),
                    HorizontalAlignment = HorizontalAlignment.Stretch
                };

                var cardStack = new StackPanel();

                // Warning / Auth notification if user's API key had issues
                if (!string.IsNullOrWhiteSpace(sum.AuthWarning))
                {
                    var warnBorder = new Border
                    {
                        Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#2E1A1A")),
                        BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#FF7043")),
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(8),
                        Padding = new Thickness(10, 8, 10, 8),
                        Margin = new Thickness(0, 0, 0, 10)
                    };

                    var warnStack = new StackPanel();
                    var warnText = new TextBlock
                    {
                        Text = sum.AuthWarning,
                        Foreground = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#FFAA88")),
                        FontSize = 11,
                        LineHeight = 16,
                        TextWrapping = TextWrapping.Wrap
                    };
                    warnStack.Children.Add(warnText);

                    var openSettingsBtn = new Button
                    {
                        Content = "⚙️ Configure AI Brain",
                        Style = (Style)FindResource("GlassButton"),
                        FontSize = 10.5,
                        Padding = new Thickness(8, 3, 8, 3),
                        Margin = new Thickness(0, 6, 0, 0),
                        HorizontalAlignment = HorizontalAlignment.Left
                    };
                    openSettingsBtn.Click += (s, ev) => AiSettingsBtn_Click(s, ev);
                    warnStack.Children.Add(openSettingsBtn);

                    warnBorder.Child = warnStack;
                    cardStack.Children.Add(warnBorder);
                }

                // TL;DR Header & Source Citation
                var headerPanel = new WrapPanel
                {
                    Orientation = Orientation.Horizontal,
                    Margin = new Thickness(0, 0, 0, 8),
                    VerticalAlignment = VerticalAlignment.Center
                };

                var tldrHeader = new TextBlock
                {
                    Text = "📌 EXECUTIVE SUMMARY",
                    Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"),
                    FontSize = 12,
                    FontWeight = FontWeights.Bold,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(0, 0, 10, 4)
                };
                headerPanel.Children.Add(tldrHeader);

                if (!string.IsNullOrWhiteSpace(sum.SourceCitation))
                {
                    var citeBadge = new Border
                    {
                        Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#1F2937")),
                        BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#374151")),
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(4),
                        Padding = new Thickness(6, 2, 6, 2),
                        VerticalAlignment = VerticalAlignment.Center,
                        Margin = new Thickness(0, 0, 0, 4)
                    };
                    var citeText = new TextBlock
                    {
                        Text = sum.SourceCitation,
                        Foreground = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#9CA3AF")),
                        FontSize = 9.5,
                        FontWeight = FontWeights.SemiBold
                    };
                    citeBadge.Child = citeText;
                    headerPanel.Children.Add(citeBadge);
                }

                cardStack.Children.Add(headerPanel);

                var tldrBody = new TextBlock
                {
                    Text = sum.Tldr,
                    Foreground = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#EEEEEE")),
                    FontSize = 13.5,
                    LineHeight = 21,
                    TextWrapping = TextWrapping.Wrap,
                    Margin = new Thickness(0, 0, 0, 12)
                };
                cardStack.Children.Add(tldrBody);

                // Key Takeaways Header
                if (sum.KeyTakeaways.Count > 0)
                {
                    var takeHeader = new TextBlock
                    {
                        Text = "🔑 KEY TAKEAWAYS",
                        Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"),
                        FontSize = 12,
                        FontWeight = FontWeights.Bold,
                        Margin = new Thickness(0, 4, 0, 8)
                    };
                    cardStack.Children.Add(takeHeader);

                    foreach (var point in sum.KeyTakeaways)
                    {
                        var pointGrid = new Grid { Margin = new Thickness(0, 3, 0, 5) };
                        pointGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                        pointGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

                        var dot = new TextBlock 
                        { 
                            Text = "• ", 
                            Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"), 
                            FontSize = 14,
                            Margin = new Thickness(0, 0, 4, 0)
                        };
                        Grid.SetColumn(dot, 0);

                        var pointText = new TextBlock 
                        { 
                            Text = point, 
                            Foreground = System.Windows.Media.Brushes.White, 
                            FontSize = 13, 
                            LineHeight = 19,
                            TextWrapping = TextWrapping.Wrap 
                        };
                        Grid.SetColumn(pointText, 1);

                        pointGrid.Children.Add(dot);
                        pointGrid.Children.Add(pointText);
                        cardStack.Children.Add(pointGrid);
                    }
                }

                // Interactive Timestamp Chapters
                if (sum.Chapters.Count > 0)
                {
                    var chapHeader = new TextBlock
                    {
                        Text = "⏱️ TIMELINE CHAPTERS (CLICK TO JUMP)",
                        Foreground = (System.Windows.Media.Brush)FindResource("AccentGold"),
                        FontSize = 11.5,
                        FontWeight = FontWeights.Bold,
                        Margin = new Thickness(0, 12, 0, 8)
                    };
                    cardStack.Children.Add(chapHeader);

                    var chapWrap = new WrapPanel();
                    foreach (var chap in sum.Chapters)
                    {
                        var btn = new Button
                        {
                            Content = $"▶ {chap.TimeFormatted} {chap.Title}",
                            Style = (Style)FindResource("GlassButton"),
                            FontSize = 12,
                            Padding = new Thickness(8, 4, 8, 4),
                            Margin = new Thickness(0, 0, 4, 4),
                            Tag = chap.Seconds
                        };
                        btn.Click += async (s, e) =>
                        {
                            if (s is Button b && b.Tag is double sec)
                            {
                                await VideoWebView.ExecuteScriptAsync($"seek({sec.ToString(System.Globalization.CultureInfo.InvariantCulture)})");
                                ShowToast($"▶ Jumped to {chap.TimeFormatted}");
                            }
                        };
                        chapWrap.Children.Add(btn);
                    }
                    cardStack.Children.Add(chapWrap);
                }

                card.Child = cardStack;
                mainContainer.Children.Add(card);
            }


            // 3. Web Facts / Live Knowledge Card
            if (result.WebFacts.Count > 0)
            {
                var factsCard = new Border
                {
                    Background = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#14141E")),
                    BorderBrush = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#3300E5FF")),
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(12),
                    Padding = new Thickness(12),
                    Margin = new Thickness(0, 4, 0, 6)
                };

                var factStack = new StackPanel();
                var factHeader = new TextBlock
                {
                    Text = "🌐 LIVE WEB INTELLIGENCE & KEY FACTS",
                    Foreground = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#00E5FF")),
                    FontSize = 10,
                    FontWeight = FontWeights.Bold,
                    Margin = new Thickness(0, 0, 0, 6)
                };
                factStack.Children.Add(factHeader);

                foreach (var fact in result.WebFacts)
                {
                    var factGrid = new Grid { Margin = new Thickness(0, 2, 0, 2) };
                    factGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                    factGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

                    var bullet = new TextBlock
                    {
                        Text = "• ",
                        Foreground = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#00E5FF")),
                        FontSize = 11,
                        Margin = new Thickness(0, 0, 4, 0)
                    };
                    Grid.SetColumn(bullet, 0);

                    var factText = new TextBlock
                    {
                        Text = fact,
                        Foreground = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#CCCCCC")),
                        FontSize = 11,
                        LineHeight = 15.5,
                        TextWrapping = TextWrapping.Wrap
                    };
                    Grid.SetColumn(factText, 1);

                    factGrid.Children.Add(bullet);
                    factGrid.Children.Add(factText);
                    factStack.Children.Add(factGrid);
                }

                factsCard.Child = factStack;
                mainContainer.Children.Add(factsCard);
            }

            // 4. Copy & Read Aloud Action Row
            var copyRow = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                HorizontalAlignment = HorizontalAlignment.Left,
                Margin = new Thickness(0, 2, 0, 0)
            };

            var copyBtn = new Button
            {
                Content = "📋 Copy",
                Style = (Style)FindResource("GlassButton"),
                FontSize = 10.5,
                Padding = new Thickness(8, 3, 8, 3),
                Cursor = System.Windows.Input.Cursors.Hand,
                ToolTip = "Copy this response to clipboard"
            };

            var speechBtn = new Button
            {
                Content = "🔊 Read",
                Style = (Style)FindResource("GlassButton"),
                FontSize = 10.5,
                Padding = new Thickness(8, 3, 8, 3),
                Margin = new Thickness(6, 0, 0, 0),
                Cursor = System.Windows.Input.Cursors.Hand,
                ToolTip = "Read this text out loud (Text-to-Speech)"
            };

            var copiedLabel = new System.Windows.Controls.TextBlock
            {
                Text = "✔ Copied!",
                Foreground = new System.Windows.Media.SolidColorBrush(
                    (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#4CAF50")),
                FontSize = 10.5,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(8, 0, 0, 0),
                Visibility = Visibility.Collapsed
            };

            copyBtn.Click += (s, e) =>
            {
                // Build full plain-text copy string
                var sb = new System.Text.StringBuilder();
                if (!string.IsNullOrWhiteSpace(result.ResponseMessage))
                    sb.AppendLine(result.ResponseMessage.Replace("**", "").Replace("*", ""));

                if (result.Summary != null)
                {
                    var sum = result.Summary;
                    if (!string.IsNullOrWhiteSpace(sum.Tldr))
                    {
                        sb.AppendLine();
                        sb.AppendLine("EXECUTIVE SUMMARY:");
                        sb.AppendLine(sum.Tldr);
                    }
                    if (sum.KeyTakeaways.Count > 0)
                    {
                        sb.AppendLine();
                        sb.AppendLine("KEY TAKEAWAYS:");
                        foreach (var pt in sum.KeyTakeaways)
                            sb.AppendLine($"• {pt}");
                    }
                    if (sum.Chapters.Count > 0)
                    {
                        sb.AppendLine();
                        sb.AppendLine("TIMELINE CHAPTERS:");
                        foreach (var ch in sum.Chapters)
                            sb.AppendLine($"[{ch.TimeFormatted}] {ch.Title}");
                    }
                }

                if (result.WebFacts.Count > 0)
                {
                    sb.AppendLine();
                    sb.AppendLine("LIVE WEB INTELLIGENCE & KEY FACTS:");
                    foreach (var fact in result.WebFacts)
                        sb.AppendLine($"• {fact}");
                }

                System.Windows.Clipboard.SetText(sb.ToString().Trim());

                // Flash "Copied!" label then hide after 2 seconds
                copiedLabel.Visibility = Visibility.Visible;
                var fadeTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(2) };
                fadeTimer.Tick += (_, __) => { copiedLabel.Visibility = Visibility.Collapsed; fadeTimer.Stop(); };
                fadeTimer.Start();
            };

            speechBtn.Click += (s, e) =>
            {
                if (SpeechService.Instance.IsSpeaking && speechBtn.Content.ToString() == "⏹ Stop")
                {
                    SpeechService.Instance.StopSpeaking();
                    speechBtn.Content = "🔊 Read";
                    speechBtn.Foreground = System.Windows.Media.Brushes.White;
                    return;
                }

                // Construct text to read aloud
                var sbRead = new System.Text.StringBuilder();
                if (result.Summary != null)
                {
                    var sum = result.Summary;
                    if (!string.IsNullOrWhiteSpace(sum.Tldr))
                    {
                        sbRead.AppendLine("Executive Summary. " + sum.Tldr);
                    }
                    if (sum.KeyTakeaways.Count > 0)
                    {
                        sbRead.AppendLine("Key takeaways. " + string.Join(". ", sum.KeyTakeaways));
                    }
                }
                else if (!string.IsNullOrWhiteSpace(result.ResponseMessage))
                {
                    sbRead.AppendLine(result.ResponseMessage);
                }

                if (result.WebFacts.Count > 0)
                {
                    sbRead.AppendLine("Key facts. " + string.Join(". ", result.WebFacts));
                }

                var textToSpeak = sbRead.ToString().Trim();
                if (string.IsNullOrWhiteSpace(textToSpeak)) return;

                // Stop any previous speech first
                SpeechService.Instance.StopSpeaking();

                speechBtn.Content = "⏹ Stop";
                speechBtn.Foreground = (System.Windows.Media.Brush)FindResource("AccentGold");

                SpeechService.Instance.SpeakAsync(textToSpeak,
                    onStart: () =>
                    {
                        speechBtn.Content = "⏹ Stop";
                        speechBtn.Foreground = (System.Windows.Media.Brush)FindResource("AccentGold");
                    },
                    onComplete: () =>
                    {
                        speechBtn.Content = "🔊 Read";
                        speechBtn.Foreground = System.Windows.Media.Brushes.White;
                    });
            };

            copyRow.Children.Add(copyBtn);
            copyRow.Children.Add(speechBtn);
            copyRow.Children.Add(copiedLabel);
            mainContainer.Children.Add(copyRow);

            AiMessageStack.Children.Add(mainContainer);
            if (AiFontSizeSlider != null)
            {
                ApplyAiFontSize(AiFontSizeSlider.Value);
            }
            AiChatScrollViewer.ScrollToEnd();
        }

    }
}
