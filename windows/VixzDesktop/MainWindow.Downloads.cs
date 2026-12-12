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
        #region Video & Audio Download & Screenshot

        private void DownloadVideoBtn_Click(object sender, RoutedEventArgs e)
        {
            if (_currentVideo == null)
            {
                ShowToast("⚠️ No video is currently playing");
                return;
            }
            if (DownloadChoicePopup != null)
            {
                DownloadChoicePopup.IsOpen = !DownloadChoicePopup.IsOpen;
                if (DownloadChoicePopup.IsOpen)
                {
                    _ = RefreshDownloadLibraryIndicatorAsync(_currentVideo);
                }
            }
        }

        private async Task RefreshDownloadLibraryIndicatorAsync(VideoItem? video)
        {
            if (video == null)
            {
                if (DownloadVideoBtn != null)
                {
                    DownloadVideoBtn.Foreground = System.Windows.Media.Brushes.White;
                    DownloadVideoBtn.ToolTip = "Download Video / Audio (D)";
                }
                if (DownloadDuplicateBanner != null) DownloadDuplicateBanner.Visibility = Visibility.Collapsed;
                return;
            }

            if (DownloadVideoBtn != null)
            {
                DownloadVideoBtn.Foreground = System.Windows.Media.Brushes.White;
                DownloadVideoBtn.ToolTip = "Download Video / Audio (D)";
            }
            if (DownloadDuplicateBanner != null) DownloadDuplicateBanner.Visibility = Visibility.Collapsed;

            try
            {
                var check = await DuplicateMediaDetector.AnalyzeAsync(video, useJev: false);
                if (_currentVideo == null || !string.Equals(_currentVideo.Id, video.Id, StringComparison.OrdinalIgnoreCase))
                    return;

                if (check.HasMatches)
                {
                    var first = check.Matches[0];
                    var extra = check.Matches.Count - 1;
                    var hex = first.MatchKind == DuplicateMatchKind.Exact ? "#10B981" : "#F59E0B";
                    if (DownloadVideoBtn != null)
                    {
                        DownloadVideoBtn.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
                        DownloadVideoBtn.ToolTip = $"Already in library: {first.FileName} — Click for options (D)";
                    }
                    if (DownloadDuplicateBanner != null && DownloadDuplicateBannerText != null)
                    {
                        DownloadDuplicateBannerText.Text = extra > 0
                            ? $"⚠️ Already in library: {first.FileName} (+{extra} more)"
                            : $"⚠️ Already in library: {first.FileName}";
                        DownloadDuplicateBanner.Visibility = Visibility.Visible;
                    }
                }
            }
            catch { }
        }

        private async Task<bool> ConfirmNotDuplicateBeforeDownloadAsync(VideoItem video, bool isVideo)
        {
            try
            {
                if (JevService.IsConfiguredAndEnabled)
                {
                    ShowToast("⚡ Jev checking library for duplicates...");
                }

                var check = await DuplicateMediaDetector.AnalyzeAsync(video, useJev: true);
                if (!check.HasMatches)
                {
                    return true;
                }

                return ShowDuplicateGuardDialog(video, isVideo, check);
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"[Downloads] Duplicate guard error: {ex.Message}");
                return true;
            }
        }

        private bool ShowDuplicateGuardDialog(VideoItem video, bool isVideo, DuplicateCheckResult check)
        {
            static SolidColorBrush BrushFromHex(string hex) =>
                new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));

            var dialog = new Window
            {
                Title = "Vixz Duplicate Guard",
                Owner = this,
                WindowStartupLocation = WindowStartupLocation.CenterOwner,
                Width = 540,
                SizeToContent = SizeToContent.Height,
                MaxHeight = 620,
                ResizeMode = ResizeMode.NoResize,
                Background = BrushFromHex("#09090B"),
                Foreground = System.Windows.Media.Brushes.White
            };

            var root = new StackPanel { Margin = new Thickness(22, 20, 22, 20) };

            // Header row + Jev / Scan pill
            var headerGrid = new Grid { Margin = new Thickness(0, 0, 0, 8) };
            headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            headerGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var titleBlock = new TextBlock
            {
                Text = "⚠️ Possible Duplicate Detected",
                FontSize = 16,
                FontWeight = FontWeights.Bold,
                Foreground = BrushFromHex("#F59E0B"),
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(titleBlock, 0);
            headerGrid.Children.Add(titleBlock);

            var sourcePill = new Border
            {
                Background = BrushFromHex(check.UsedJev ? "#0F2920" : "#18181B"),
                BorderBrush = BrushFromHex(check.UsedJev ? "#10B981" : "#3F3F46"),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(12),
                Padding = new Thickness(10, 4, 10, 4),
                VerticalAlignment = VerticalAlignment.Center,
                Child = new TextBlock
                {
                    Text = check.UsedJev ? "⚡ Verified by Jev" : "🔍 Library Scan",
                    FontSize = 11,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = BrushFromHex(check.UsedJev ? "#34D399" : "#D4D4D8")
                }
            };
            Grid.SetColumn(sourcePill, 1);
            headerGrid.Children.Add(sourcePill);
            root.Children.Add(headerGrid);

            root.Children.Add(new TextBlock
            {
                Text = $"Incoming {(isVideo ? "MP4 video" : "MP3 audio")}: {video.Title}",
                FontSize = 12.5,
                Foreground = BrushFromHex("#E4E4E7"),
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 0, 0, 4)
            });

            root.Children.Add(new TextBlock
            {
                Text = $"Clean target name: {check.CleanIncomingName}.{(isVideo ? "mp4" : "mp3")}",
                FontSize = 11.5,
                Foreground = BrushFromHex("#A1A1AA"),
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 0, 0, 14)
            });

            // Scrollable match cards
            var listPanel = new StackPanel();
            foreach (var match in check.Matches)
            {
                var badgeBg = match.MatchKind switch
                {
                    DuplicateMatchKind.Exact => "#3B1214",
                    DuplicateMatchKind.DifferentRendition => "#2B200B",
                    _ => "#0F2920"
                };
                var badgeFg = match.MatchKind switch
                {
                    DuplicateMatchKind.Exact => "#F87171",
                    DuplicateMatchKind.DifferentRendition => "#FBBF24",
                    _ => "#34D399"
                };

                var card = new Border
                {
                    Background = BrushFromHex("#121215"),
                    BorderBrush = BrushFromHex("#27272A"),
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(10),
                    Padding = new Thickness(12, 10, 12, 10),
                    Margin = new Thickness(0, 0, 0, 8)
                };

                var cardStack = new StackPanel();

                var topRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 5) };
                topRow.Children.Add(new Border
                {
                    Background = BrushFromHex(badgeBg),
                    BorderBrush = BrushFromHex(badgeFg),
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(6),
                    Padding = new Thickness(7, 2, 7, 2),
                    Margin = new Thickness(0, 0, 8, 0),
                    Child = new TextBlock
                    {
                        Text = match.MatchBadgeText,
                        FontSize = 10,
                        FontWeight = FontWeights.Bold,
                        Foreground = BrushFromHex(badgeFg)
                    }
                });
                if (!string.IsNullOrWhiteSpace(match.Extension) || !string.IsNullOrWhiteSpace(match.FileSizeText))
                {
                    topRow.Children.Add(new TextBlock
                    {
                        Text = string.IsNullOrWhiteSpace(match.FileSizeText)
                            ? match.Extension
                            : $"{match.Extension} • {match.FileSizeText}",
                        FontSize = 11,
                        Foreground = BrushFromHex("#A1A1AA"),
                        VerticalAlignment = VerticalAlignment.Center
                    });
                }
                cardStack.Children.Add(topRow);

                cardStack.Children.Add(new TextBlock
                {
                    Text = match.FileName,
                    FontSize = 13,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = System.Windows.Media.Brushes.White,
                    TextWrapping = TextWrapping.Wrap
                });

                cardStack.Children.Add(new TextBlock
                {
                    Text = match.FilePath,
                    FontSize = 10.5,
                    Foreground = BrushFromHex("#71717A"),
                    TextWrapping = TextWrapping.Wrap,
                    Margin = new Thickness(0, 3, 0, 0)
                });

                card.Child = cardStack;
                listPanel.Children.Add(card);
            }

            var scroll = new ScrollViewer
            {
                MaxHeight = 280,
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                Margin = new Thickness(0, 0, 0, 16),
                Content = listPanel
            };
            root.Children.Add(scroll);

            // Action buttons
            bool proceedAnyway = false;
            var btnGrid = new Grid();
            btnGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            btnGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            btnGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var openExistingBtn = new Button
            {
                Content = "📂 Open Existing",
                Background = BrushFromHex("#27272A"),
                Foreground = System.Windows.Media.Brushes.White,
                BorderBrush = BrushFromHex("#3F3F46"),
                BorderThickness = new Thickness(1),
                Padding = new Thickness(12, 8, 12, 8),
                FontSize = 12,
                FontWeight = FontWeights.SemiBold,
                HorizontalAlignment = HorizontalAlignment.Left,
                Cursor = Cursors.Hand
            };
            openExistingBtn.Click += (s, ev) =>
            {
                var firstPath = check.Matches.FirstOrDefault()?.FilePath;
                if (!string.IsNullOrWhiteSpace(firstPath))
                {
                    try
                    {
                        var arg = File.Exists(firstPath) ? $"/select,\"{firstPath}\"" : $"\"{Path.GetDirectoryName(firstPath) ?? DownloadService.GetDownloadsFolder()}\"";
                        System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                        {
                            FileName = "explorer.exe",
                            Arguments = arg,
                            UseShellExecute = true
                        });
                    }
                    catch { }
                }
            };
            Grid.SetColumn(openExistingBtn, 0);
            btnGrid.Children.Add(openExistingBtn);

            var downloadAnywayBtn = new Button
            {
                Content = "Download Anyway",
                Background = BrushFromHex("#18181B"),
                Foreground = BrushFromHex("#F59E0B"),
                BorderBrush = BrushFromHex("#3F3F46"),
                BorderThickness = new Thickness(1),
                Padding = new Thickness(14, 8, 14, 8),
                Margin = new Thickness(0, 0, 8, 0),
                FontSize = 12,
                FontWeight = FontWeights.SemiBold,
                Cursor = Cursors.Hand
            };
            downloadAnywayBtn.Click += (s, ev) =>
            {
                proceedAnyway = true;
                dialog.Close();
            };
            Grid.SetColumn(downloadAnywayBtn, 1);
            btnGrid.Children.Add(downloadAnywayBtn);

            var cancelBtn = new Button
            {
                Content = "Cancel (Keep Existing)",
                IsDefault = true,
                IsCancel = true,
                Background = BrushFromHex("#10B981"),
                Foreground = BrushFromHex("#09090B"),
                BorderThickness = new Thickness(0),
                Padding = new Thickness(16, 8, 16, 8),
                FontSize = 12,
                FontWeight = FontWeights.Bold,
                Cursor = Cursors.Hand
            };
            cancelBtn.Click += (s, ev) =>
            {
                proceedAnyway = false;
                dialog.Close();
            };
            Grid.SetColumn(cancelBtn, 2);
            btnGrid.Children.Add(cancelBtn);

            root.Children.Add(btnGrid);
            dialog.Content = root;
            dialog.ShowDialog();
            return proceedAnyway;
        }

        private void CloseDownloadPopup_Click(object sender, RoutedEventArgs e)
        {
            if (DownloadChoicePopup != null) DownloadChoicePopup.IsOpen = false;
        }

        private void OpenDownloadsFolder_Click(object sender, RoutedEventArgs e)
        {
            if (DownloadChoicePopup != null) DownloadChoicePopup.IsOpen = false;
            try
            {
                var downloadsFolder = DownloadService.GetDownloadsFolder();
                System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                {
                    FileName = "explorer.exe",
                    Arguments = $"\"{downloadsFolder}\"",
                    UseShellExecute = true
                });
                ShowToast($"📂 Opening {Path.GetFileName(downloadsFolder)}...");
            }
            catch (Exception ex)
            {
                ShowToast($"⚠️ Could not open folder: {ex.Message}");
            }
        }

        private async Task<string?> ExportWebViewCookiesAsync()
        {
            try
            {
                if (VideoWebView?.CoreWebView2 != null)
                {
                    var wvCookies = await VideoWebView.CoreWebView2.CookieManager.GetCookiesAsync("https://www.youtube.com");
                    if (wvCookies != null && wvCookies.Count > 0)
                    {
                        return DownloadService.WriteNetscapeCookieFile(wvCookies);
                    }
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"[Downloads] Cookie export failed: {ex.Message}");
            }
            return null;
        }

        private async void DownloadMp4Choice_Click(object sender, RoutedEventArgs e)
        {
            if (DownloadChoicePopup != null) DownloadChoicePopup.IsOpen = false;
            if (_currentVideo == null)
            {
                ShowToast("⚠️ No video is currently playing");
                return;
            }
            if (!await ConfirmNotDuplicateBeforeDownloadAsync(_currentVideo, isVideo: true))
            {
                ShowToast("🛡️ Download skipped (already in library)");
                return;
            }
            var cookiePath = await ExportWebViewCookiesAsync();
            DownloadQueueService.Instance.Enqueue(_currentVideo, isVideo: true, cookiePath);
            UpdateDownloadQueueBadge();
            ShowToast($"📥 Enqueued MP4 download: {_currentVideo.Title}");
        }

        private async void DownloadMp3Choice_Click(object sender, RoutedEventArgs e)
        {
            if (DownloadChoicePopup != null) DownloadChoicePopup.IsOpen = false;
            if (_currentVideo == null)
            {
                ShowToast("⚠️ No video is currently playing");
                return;
            }
            if (!await ConfirmNotDuplicateBeforeDownloadAsync(_currentVideo, isVideo: false))
            {
                ShowToast("🛡️ Download skipped (already in library)");
                return;
            }
            var cookiePath = await ExportWebViewCookiesAsync();
            DownloadQueueService.Instance.Enqueue(_currentVideo, isVideo: false, cookiePath);
            UpdateDownloadQueueBadge();
            ShowToast($"🎵 Enqueued MP3 audio extraction: {_currentVideo.Title}");
        }

        public void UpdateDownloadQueueBadge()
        {
            var activeCount = DownloadQueueService.Instance.Tasks.Count(t => t.Status == DownloadStatus.Downloading || t.Status == DownloadStatus.Queued);
            if (DownloadQueueBtn != null)
            {
                DownloadQueueBtn.Content = activeCount > 0 ? $"📥 Queue ({activeCount})" : "📥 Queue";
                DownloadQueueBtn.Foreground = activeCount > 0 ? (System.Windows.Media.Brush)FindResource("AccentGold") : System.Windows.Media.Brushes.White;
            }
        }

        private void DownloadQueueBtn_Click(object sender, RoutedEventArgs e)
        {
            if (DownloadQueueItemsControl != null)
            {
                DownloadQueueItemsControl.ItemsSource = DownloadQueueService.Instance.Tasks;
            }
            if (DownloadQueuePopup != null)
            {
                DownloadQueuePopup.IsOpen = !DownloadQueuePopup.IsOpen;
            }
        }

        private void CloseDownloadQueuePopup_Click(object sender, RoutedEventArgs e)
        {
            if (DownloadQueuePopup != null)
            {
                DownloadQueuePopup.IsOpen = false;
            }
        }

        private void ClearCompletedDownloads_Click(object sender, RoutedEventArgs e)
        {
            DownloadQueueService.Instance.ClearCompleted();
            UpdateDownloadQueueBadge();
            ShowToast("🧹 Completed downloads cleared");
        }

        private void PauseDownloadTask_Click(object sender, RoutedEventArgs e)
        {
            if (sender is Button b && b.DataContext is DownloadTask task)
            {
                DownloadQueueService.Instance.Pause(task.Id);
                UpdateDownloadQueueBadge();
                ShowToast($"⏸️ Paused: {task.Title}");
            }
        }

        private async void ResumeDownloadTask_Click(object sender, RoutedEventArgs e)
        {
            if (sender is Button b && b.DataContext is DownloadTask task)
            {
                var cookiePath = await ExportWebViewCookiesAsync();
                DownloadQueueService.Instance.Resume(task.Id, cookiePath);
                UpdateDownloadQueueBadge();
                ShowToast($"▶ Resumed: {task.Title}");
            }
        }

        private async void RetryDownloadTask_Click(object sender, RoutedEventArgs e)
        {
            if (sender is Button b && b.DataContext is DownloadTask task)
            {
                var cookiePath = await ExportWebViewCookiesAsync();
                DownloadQueueService.Instance.Retry(task.Id, cookiePath);
                UpdateDownloadQueueBadge();
                ShowToast($"🔄 Retrying: {task.Title}");
            }
        }

        private void CancelDownloadTask_Click(object sender, RoutedEventArgs e)
        {
            if (sender is Button b && b.DataContext is DownloadTask task)
            {
                DownloadQueueService.Instance.Cancel(task.Id);
                UpdateDownloadQueueBadge();
                ShowToast($"✕ Removed: {task.Title}");
            }
        }

        private bool _isDownloading = false;
        private bool _isCheckingDuplicate = false;

        private async Task DownloadCurrentVideoAsync(bool isVideo = true)
        {
            if (_currentVideo == null)
            {
                ShowToast("⚠️ No video is currently playing");
                return;
            }

            if (_isDownloading || _isCheckingDuplicate)
            {
                ShowToast("⏳ Download check already in progress...");
                return;
            }

            _isCheckingDuplicate = true;
            try
            {
                if (!await ConfirmNotDuplicateBeforeDownloadAsync(_currentVideo, isVideo))
                {
                    ShowToast("🛡️ Download skipped (already in library)");
                    return;
                }
            }
            finally
            {
                _isCheckingDuplicate = false;
            }

            _isDownloading = true;
            DownloadVideoBtn.Foreground = (System.Windows.Media.Brush)FindResource("AccentGold");
            ShowToast(isVideo ? "📥 Fetching video streams..." : "🎵 Extracting HQ audio...");

            string? tempCookiePath = null;
            try
            {
                var progressHandler = new Progress<double>(p =>
                {
                    var percent = (int)(p * 100);
                    if (percent % 10 == 0 || percent == 100)
                    {
                        Dispatcher.Invoke(() => ShowToast(isVideo ? $"📥 Downloading MP4: {percent}%" : $"🎵 Downloading Audio: {percent}%"));
                    }
                });

                // Export current WebView2 session cookies so age-restricted videos can be authenticated by yt-dlp
                try
                {
                    if (VideoWebView?.CoreWebView2 != null)
                    {
                        var wvCookies = await VideoWebView.CoreWebView2.CookieManager.GetCookiesAsync("https://www.youtube.com");
                        if (wvCookies != null && wvCookies.Count > 0)
                        {
                            tempCookiePath = DownloadService.WriteNetscapeCookieFile(wvCookies);
                        }
                    }
                }
                catch (Exception exCookie)
                {
                    System.Diagnostics.Debug.WriteLine($"[Vixz] Cookie export for download failed: {exCookie.Message}");
                }

                var filePath = isVideo 
                    ? await DownloadService.DownloadVideoAsync(_currentVideo.Id, _currentVideo.Title, progressHandler, tempCookiePath, _currentVideo.ChannelTitle)
                    : await DownloadService.DownloadAudioAsync(_currentVideo.Id, _currentVideo.Title, progressHandler, tempCookiePath, _currentVideo.ChannelTitle);

                _currentVideo.LocalFilePath = filePath;
                _currentVideo.IsDownloaded = true;
                StorageService.AddDownload(_currentVideo);

                ShowToast(isVideo ? "✅ Downloaded! ⚡ Switched to local offline playback" : "✅ Audio Download Complete!");

                // Seamlessly switch active player to local downloaded file
                if (isVideo && System.IO.File.Exists(filePath) && _currentVideo != null)
                {
                    double currentSec = 0;
                    try
                    {
                        if (VideoWebView != null)
                        {
                            var timeStr = await VideoWebView.ExecuteScriptAsync("getCurrentTime()");
                            double.TryParse(timeStr, System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out currentSec);
                        }
                    }
                    catch { }
                    await PlayLocalVideoInWebViewAsync(filePath, _currentVideo.Id, currentSec);
                }

                var typeName = isVideo ? "Video" : "Audio";
                var result = MessageBox.Show($"{typeName} downloaded successfully!\n\nSaved to: {filePath}\n\nWould you like to open the folder?", "Download Complete", MessageBoxButton.YesNo, MessageBoxImage.Information);
                if (result == MessageBoxResult.Yes)
                {
                    System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                    {
                        FileName = "explorer.exe",
                        Arguments = $"/select,\"{filePath}\"",
                        UseShellExecute = true
                    });
                }
            }
            catch (Exception ex)
            {
                if (ex.Message.Contains("DRM_PROTECTED_CONTENT") || ex.Message.Contains("DRM protected", StringComparison.OrdinalIgnoreCase) || ex.Message.Contains("Widevine", StringComparison.OrdinalIgnoreCase))
                {
                    MessageBox.Show("🎬 YouTube Movies ('Free with Ads' & rentals) are protected by YouTube's Widevine DRM copyright encryption.\n\nOffline file downloading is restricted by YouTube policy for copyrighted movies, but you can enjoy streaming it directly in Vixz completely ad-free!", "DRM Protected Content", MessageBoxButton.OK, MessageBoxImage.Information);
                    ShowToast("ℹ️ DRM-protected movie (streaming only)");
                }
                else
                {
                    ShowToast($"⚠️ Download failed: {ex.Message}");
                }
            }
            finally
            {
                if (!string.IsNullOrWhiteSpace(tempCookiePath) && System.IO.File.Exists(tempCookiePath))
                {
                    try { System.IO.File.Delete(tempCookiePath); } catch { }
                }
                _isDownloading = false;
                DownloadVideoBtn.Foreground = System.Windows.Media.Brushes.White;
                _ = RefreshDownloadLibraryIndicatorAsync(_currentVideo);
            }
        }

        private async void ScreenshotBtn_Click(object sender, RoutedEventArgs e)
        {
            await CaptureScreenshotAsync();
        }

        private async Task CaptureScreenshotAsync()
        {
            // Shutter Flash Animation
            TriggerShutterFlash();

            double currentSec = 0;
            try
            {
                var timeStr = await VideoWebView.ExecuteScriptAsync("getCurrentTime()");
                double.TryParse(timeStr, System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out currentSec);
            }
            catch { }

            var path = await ScreenshotService.CaptureAndSaveAsync(
                VideoWebView,
                _frameTracker.Frames,
                PlayerContainer,
                _currentVideo?.Title ?? "Video",
                currentSec,
                StorageService.Settings.ActiveScreenshotFolder,
                _currentVideo?.ChannelTitle
            );

            if (path != null)
            {
                var folderDisplay = System.IO.Path.GetDirectoryName(path) ?? ScreenshotService.GetTargetDirectory(StorageService.Settings.ActiveScreenshotFolder);
                ShowToast($"📸 Saved to {folderDisplay}");
            }
            else
            {
                ShowToast("⚠️ Failed to capture screenshot");
            }
        }

        private void TriggerShutterFlash()
        {
            var anim = new DoubleAnimation(0.85, 0.0, TimeSpan.FromMilliseconds(200));
            ShutterFlash.BeginAnimation(OpacityProperty, anim);
        }

        private void ChangeFolder_Click(object sender, RoutedEventArgs e)
        {
            UpdateFolderUi();
            FolderListBox.ItemsSource = StorageService.Settings.ScreenshotFolders.ToList();
            FolderListBox.SelectedItem = StorageService.Settings.ActiveScreenshotFolder;
            FolderPopup.IsOpen = true;
        }

        private void CloseFolderModal_Click(object sender, RoutedEventArgs e)
        {
            FolderPopup.IsOpen = false;
        }

        private void BrowseAndSelectFolder_Click(object sender, RoutedEventArgs e)
        {
            try
            {
                var dialog = new Microsoft.Win32.OpenFolderDialog
                {
                    Title = "Select Screenshot Destination Folder",
                    InitialDirectory = ScreenshotService.GetTargetDirectory(),
                    Multiselect = false
                };

                if (dialog.ShowDialog() == true)
                {
                    var selectedPath = dialog.FolderName;
                    if (!string.IsNullOrWhiteSpace(selectedPath))
                    {
                        var folderName = System.IO.Path.GetFileName(selectedPath);
                        if (string.IsNullOrWhiteSpace(folderName)) folderName = selectedPath;

                        StorageService.Settings.CustomScreenshotPath = selectedPath;
                        StorageService.Settings.CustomFolderPaths[folderName] = selectedPath;

                        if (!StorageService.Settings.ScreenshotFolders.Contains(folderName))
                        {
                            StorageService.Settings.ScreenshotFolders.Insert(0, folderName);
                        }

                        StorageService.Settings.ActiveScreenshotFolder = folderName;
                        StorageService.Save();
                        UpdateFolderUi();
                        FolderListBox.ItemsSource = StorageService.Settings.ScreenshotFolders.ToList();
                        FolderListBox.SelectedItem = folderName;
                        FolderPopup.IsOpen = false;
                        ShowToast($"📸 Screenshot folder set to {folderName}");
                    }
                }
            }
            catch (Exception ex)
            {
                ShowToast($"Error opening folder picker: {ex.Message}");
            }
        }

        private void FolderListBox_SelectionChanged(object sender, SelectionChangedEventArgs e)
        {
            if (FolderListBox.SelectedItem is string selected)
            {
                StorageService.Settings.ActiveScreenshotFolder = selected;
                if (StorageService.Settings.CustomFolderPaths.TryGetValue(selected, out var customPath) && !string.IsNullOrWhiteSpace(customPath))
                {
                    StorageService.Settings.CustomScreenshotPath = customPath;
                }
                else if (selected == "Default" || selected == "Screenshots" || selected == "Favorites" || selected == "Recipes" || selected == "Notes" || selected == "Tutorials")
                {
                    StorageService.Settings.CustomScreenshotPath = null;
                }
                StorageService.Save();
                UpdateFolderUi();
                ShowToast($"Active folder: {selected}");
            }
        }

        private void AddNewFolder_Click(object sender, RoutedEventArgs e)
        {
            var newName = NewFolderInput.Text.Trim();
            if (!string.IsNullOrWhiteSpace(newName))
            {
                if (!StorageService.Settings.ScreenshotFolders.Contains(newName))
                {
                    StorageService.Settings.ScreenshotFolders.Add(newName);
                }
                StorageService.Settings.ActiveScreenshotFolder = newName;
                StorageService.Settings.CustomScreenshotPath = null;
                StorageService.Save();
                UpdateFolderUi();
                FolderListBox.ItemsSource = StorageService.Settings.ScreenshotFolders.ToList();
                FolderListBox.SelectedItem = newName;
                NewFolderInput.Text = "";
                ShowToast($"Created & Selected: {newName}");
            }
        }

        private void OpenFolder_Click(object sender, RoutedEventArgs e)
        {
            ScreenshotService.OpenFolderInExplorer();
        }

        private void UpdateFolderUi()
        {
            var targetDir = ScreenshotService.GetTargetDirectory();
            if (CurrentFolderText != null) CurrentFolderText.Text = targetDir;
            if (PopupCurrentFolderText != null) PopupCurrentFolderText.Text = targetDir;
            UpdateRetentionUi();
        }

        private void RetentionOption_Click(object sender, RoutedEventArgs e)
        {
            if (sender is Button btn && btn.Tag is string tag)
            {
                StorageService.Settings.DownloadRetention = tag;
                StorageService.Save();
                UpdateRetentionUi();
                CleanExpiredDownloads();
                var label = tag == "Never" ? "Permanently" : tag;
                ShowToast($"⏱️ Download retention set to {label}");
            }
        }

        private void UpdateRetentionUi()
        {
            var retention = StorageService.Settings.DownloadRetention ?? "Never";
            var label = retention switch
            {
                "24h" => "24 Hours",
                "48h" => "48 Hours",
                "7d" => "7 Days",
                "30d" => "30 Days",
                "Watched" => "Watched",
                _ => "Permanently"
            };

            if (PopupRetentionBadge != null)
            {
                PopupRetentionBadge.Text = $"⏱️ {label}";
                PopupRetentionBadge.Foreground = label == "Permanently"
                    ? new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#81C784"))
                    : new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#FFB74D"));
            }

            var activeBg = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#3E2D54"));
            var normalBg = new System.Windows.Media.SolidColorBrush((System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString("#222032"));

            if (RetentionNeverBtn != null) RetentionNeverBtn.Background = retention.Equals("Never", StringComparison.OrdinalIgnoreCase) ? activeBg : normalBg;
            if (Retention24hBtn != null) Retention24hBtn.Background = retention.Equals("24h", StringComparison.OrdinalIgnoreCase) ? activeBg : normalBg;
            if (Retention48hBtn != null) Retention48hBtn.Background = retention.Equals("48h", StringComparison.OrdinalIgnoreCase) ? activeBg : normalBg;
            if (Retention7dBtn != null) Retention7dBtn.Background = retention.Equals("7d", StringComparison.OrdinalIgnoreCase) ? activeBg : normalBg;
            if (Retention30dBtn != null) Retention30dBtn.Background = retention.Equals("30d", StringComparison.OrdinalIgnoreCase) ? activeBg : normalBg;
            if (RetentionWatchedBtn != null) RetentionWatchedBtn.Background = retention.Equals("Watched", StringComparison.OrdinalIgnoreCase) ? activeBg : normalBg;
        }

        private void CleanExpiredDownloads()
        {
            var retention = StorageService.Settings.DownloadRetention ?? "Never";
            if (retention.Equals("Never", StringComparison.OrdinalIgnoreCase) || retention.Equals("Permanently", StringComparison.OrdinalIgnoreCase))
            {
                return; // Downloads permanently remain in download folder
            }

            try
            {
                var folder = DownloadService.GetDownloadsFolder();
                if (!System.IO.Directory.Exists(folder)) return;

                var threshold = retention switch
                {
                    "24h" => TimeSpan.FromHours(24),
                    "48h" => TimeSpan.FromHours(48),
                    "7d"  => TimeSpan.FromDays(7),
                    "30d" => TimeSpan.FromDays(30),
                    _     => TimeSpan.MaxValue
                };

                var files = System.IO.Directory.GetFiles(folder, "*.*", System.IO.SearchOption.TopDirectoryOnly)
                    .Where(f => f.EndsWith(".mp4", StringComparison.OrdinalIgnoreCase) ||
                                f.EndsWith(".m4a", StringComparison.OrdinalIgnoreCase) ||
                                f.EndsWith(".mp3", StringComparison.OrdinalIgnoreCase) ||
                                f.EndsWith(".mkv", StringComparison.OrdinalIgnoreCase) ||
                                f.EndsWith(".webm", StringComparison.OrdinalIgnoreCase))
                    .ToList();

                var now = DateTime.Now;
                var watchedIds = StorageService.Settings.WatchHistory.Select(h => h.Id).ToHashSet(StringComparer.OrdinalIgnoreCase);

                foreach (var file in files)
                {
                    bool shouldDelete = false;
                    var fileTime = System.IO.File.GetLastWriteTime(file);

                    if (retention.Equals("Watched", StringComparison.OrdinalIgnoreCase))
                    {
                        var fileNameNoExt = System.IO.Path.GetFileNameWithoutExtension(file);
                        var match = System.Text.RegularExpressions.Regex.Match(fileNameNoExt, @"([a-zA-Z0-9_-]{11})$");
                        var videoId = match.Success ? match.Groups[1].Value : fileNameNoExt;
                        if (watchedIds.Contains(videoId))
                        {
                            shouldDelete = true;
                        }
                    }
                    else if (threshold < TimeSpan.MaxValue && (now - fileTime) >= threshold)
                    {
                        shouldDelete = true;
                    }

                    if (shouldDelete)
                    {
                        try { System.IO.File.Delete(file); } catch { }
                    }
                }
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"[CleanExpiredDownloads] Error: {ex.Message}");
            }
        }

        #endregion
    }
}
