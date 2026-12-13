using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using System.Text.RegularExpressions;
using Microsoft.Web.WebView2.Core;
using Newtonsoft.Json.Linq;
using VixzDesktop.Models;
using VixzDesktop.Services;

namespace VixzDesktop
{
    public partial class MainWindow : Window
    {
        // Shared WebView2 environment — reused by PopOutPlayerWindow to avoid the
        // "Class not registered" COM error that occurs when two environments point
        // at the same user-data folder simultaneously.
        public static CoreWebView2Environment? SharedWebView2Environment { get; private set; }

        private readonly System.Collections.ObjectModel.ObservableCollection<VideoItem> _currentFeed = new();

        public void SetFeedItems(IEnumerable<VideoItem>? items)
        {
            _currentFeed.Clear();
            if (items != null)
            {
                foreach (var item in items)
                {
                    _currentFeed.Add(item);
                }
            }
        }

        public void AppendFeedItems(IEnumerable<VideoItem>? items)
        {
            if (items == null) return;
            foreach (var item in items)
            {
                _currentFeed.Add(item);
            }
        }

        public void RemoveFeedItem(string videoId)
        {
            for (int i = _currentFeed.Count - 1; i >= 0; i--)
            {
                if (string.Equals(_currentFeed[i].Id, videoId, StringComparison.OrdinalIgnoreCase))
                {
                    _currentFeed.RemoveAt(i);
                }
            }
        }

        public void RemoveFeedItems(Func<VideoItem, bool> predicate)
        {
            for (int i = _currentFeed.Count - 1; i >= 0; i--)
            {
                if (predicate(_currentFeed[i]))
                {
                    _currentFeed.RemoveAt(i);
                }
            }
        }
        private List<VideoItem> _rawUnfilteredFeed = new List<VideoItem>();
        private bool _isDiscoveryFeed = true; // true = Home/Subscriptions — filter out watched videos
        private VideoItem? _currentVideo = null;
        private int _currentVideoIndex = -1;
        private PopOutPlayerWindow? _popOutWindow = null;

        private DispatcherTimer? _sleepTimer = null;
        private int _sleepRemainingSeconds = 0;
        private int _lastSleepDurationMinutes = 30;

        private DispatcherTimer? _sponsorBlockTimer = null;
        private List<SponsorSegment> _activeSponsorSegments = new List<SponsorSegment>();

        private bool _isAlwaysOnTop = false;
        private bool _isCustomFullscreen = false;
        private readonly WebViewFrameTracker _frameTracker = new();
        private bool _isDirectWatchMode = false;
        private static readonly HashSet<string> _knownDirectWatchVideos = new(StringComparer.OrdinalIgnoreCase) { "kzrcf5ph0EI" };

        public const string WatchPageCleanerScript = PlayerScripts.WatchPageCleanerScript;

        public MainWindow()
        {
            InitializeComponent();
            Loaded += MainWindow_Loaded;

            // Global Win32 thread message hook for F12 — catches keypress anywhere (including inside WebView2 HWND)
            System.Windows.Interop.ComponentDispatcher.ThreadPreprocessMessage += (ref System.Windows.Interop.MSG msg, ref bool handled) =>
            {
                const int WM_KEYDOWN = 0x0100;
                const int WM_SYSKEYDOWN = 0x0104;
                const int VK_F12 = 0x7B;

                if (msg.message == WM_KEYDOWN || msg.message == WM_SYSKEYDOWN)
                {
                    if ((int)msg.wParam == VK_F12)
                    {
                        handled = true;
                        Dispatcher.Invoke(() =>
                        {
                            VideoWebView.CoreWebView2?.OpenDevToolsWindow();
                        });
                    }
                }
            };
        }

        private async void MainWindow_Loaded(object sender, RoutedEventArgs e)
        {
            UpdateFolderUi();
            UpdateAutoplayUi();
            UpdateAccountUi();
            UpdateJevButtonUi();
            UpdateQualityButtonText(StorageService.Settings.PreferredQuality);
            SubscribedChannelsList.ItemsSource = UserProfileData.SubscribedChannels;
            SubscribersHeader.Text = $"👤 Subscriptions ({UserProfileData.SubscribedChannels.Count})";
            if (VideoItemsControl != null) VideoItemsControl.ItemsSource = _currentFeed;

            DownloadQueueService.Instance.QueueChanged += () => Dispatcher.Invoke(UpdateDownloadQueueBadge);
            DownloadQueueService.Instance.TaskCompleted += (task) => Dispatcher.Invoke(() =>
            {
                UpdateDownloadQueueBadge();
                ShowToast($"✅ Download complete: {task.Title}");
            });
            UpdateDownloadQueueBadge();

            SetupBottomBarAutoFade();
            ApplySidebarState();
            ApplyAmbientGlowState();
            UpdateFolderChipHighlights();

            // Restore AI Copilot custom font size
            if (AiFontSizeSlider != null && StorageService.Settings.AiFontSize >= 11 && StorageService.Settings.AiFontSize <= 20)
            {
                AiFontSizeSlider.Value = StorageService.Settings.AiFontSize;
            }

            // Initialize VPS Cross-Device Cloud Sync
            VpsSyncService.InitializeAutoSync();
            VpsSyncService.OnSyncCompleted += () =>
            {
                var title = FeedTitleText?.Text ?? "";
                if (title != "📜 Watch History" && title != "💾 Downloaded Videos & Audio")
                {
                    var watchedIds = new HashSet<string>(StorageService.Settings.WatchHistory.Select(v => v.Id), StringComparer.OrdinalIgnoreCase);
                    _rawUnfilteredFeed?.RemoveAll(v => watchedIds.Contains(v.Id));
                    RemoveFeedItems(v => watchedIds.Contains(v.Id));

                }
            };

            await InitializeWebViewAsync();

            if (StorageService.Settings.UserAccount?.IsSignedIn == true)
            {
                _ = Task.Run(async () =>
                {
                    await Task.Delay(600);
                    await Dispatcher.InvokeAsync(async () => await SyncAccountProfileAsync(silent: true));
                });
            }

            await LoadFeedAsync("Recommended Feed", () => YouTubeService.GetHomeFeedAsync());
        }


        public void UpdateQualityButtonText(string? quality)
        {
            if (QualityBtn == null) return;
            var label = quality switch
            {
                "highres" or "hd1080" => "HD 1080p",
                "hd720" => "HD 720p",
                "large" => "SD 480p",
                "medium" => "360p",
                "small" or "tiny" => "240p",
                _ => "HD 1080p"
            };
            QualityBtn.Content = label;
        }

        public void UpdateAccountUi()
        {
            var account = StorageService.Settings.UserAccount;
            if (account != null && account.IsSignedIn)
            {
                var display = !string.IsNullOrWhiteSpace(account.DisplayName) && !account.DisplayName.Equals("Google User", StringComparison.OrdinalIgnoreCase)
                    ? account.DisplayName
                    : (!string.IsNullOrWhiteSpace(account.Email) ? account.Email : "Google Account");

                var cleanDisplay = AccountSyncService.SanitizeDisplayName(account.DisplayName);
                if (string.IsNullOrWhiteSpace(cleanDisplay))
                {
                    cleanDisplay = AccountSyncService.DeriveDisplayNameFromEmail(account.Email);
                }
                display = !string.IsNullOrWhiteSpace(cleanDisplay)
                    ? cleanDisplay
                    : (!string.IsNullOrWhiteSpace(account.Email) ? account.Email.Trim() : "Google Account");

                AccountBtn.Content = $"👤 {display}";
                AccountBtn.Foreground = (System.Windows.Media.Brush)FindResource("AccentGold");
                AccountProfileName.Text = display;

                if (!string.IsNullOrWhiteSpace(account.Email))
                {
                    AccountEmailText.Text = account.Email;
                    AccountEmailText.Visibility = Visibility.Visible;
                }
                else
                {
                    AccountEmailText.Visibility = Visibility.Collapsed;
                }

                AccountStatusSubtext.Text = "Google Account Connected 🟢";

                // Avatar rendering: real profile picture if available, fallback to gold initial
                if (!string.IsNullOrWhiteSpace(account.AvatarUrl))
                {
                    try
                    {
                        var bi = new BitmapImage();
                        bi.BeginInit();
                        bi.UriSource = new Uri(account.AvatarUrl, UriKind.Absolute);
                        bi.CacheOption = BitmapCacheOption.OnLoad;
                        bi.EndInit();
                        bi.DownloadFailed += (_, __) =>
                        {
                            AccountAvatarImage.Visibility = Visibility.Collapsed;
                            AccountAvatarInitial.Visibility = Visibility.Visible;
                            AccountAvatarInitial.Text = display.Length > 0 ? display[0].ToString().ToUpper() : "👤";
                        };
                        AccountAvatarImage.Source = bi;
                        AccountAvatarImage.Visibility = Visibility.Visible;
                        AccountAvatarInitial.Visibility = Visibility.Collapsed;
                    }
                    catch
                    {
                        AccountAvatarImage.Visibility = Visibility.Collapsed;
                        AccountAvatarInitial.Visibility = Visibility.Visible;
                        AccountAvatarInitial.Text = display.Length > 0 ? display[0].ToString().ToUpper() : "👤";
                    }
                }
                else
                {
                    AccountAvatarImage.Visibility = Visibility.Collapsed;
                    AccountAvatarInitial.Visibility = Visibility.Visible;
                    AccountAvatarInitial.Text = display.Length > 0 ? display[0].ToString().ToUpper() : "👤";
                }
            }
            else
            {
                AccountBtn.Content = "👤 Sign In";
                AccountBtn.Foreground = System.Windows.Media.Brushes.White;
                AccountProfileName.Text = "Not Signed In";
                AccountEmailText.Visibility = Visibility.Collapsed;
                AccountStatusSubtext.Text = "Sign in to sync YouTube data";
                AccountAvatarImage.Visibility = Visibility.Collapsed;
                AccountAvatarInitial.Visibility = Visibility.Visible;
                AccountAvatarInitial.Text = "👤";
            }

            if (ProfileItemsControl != null)
            {
                ProfileItemsControl.ItemsSource = null;
                ProfileItemsControl.ItemsSource = ProfileManagerService.Instance.GetProfilesList();
            }
        }


        protected override void OnClosed(EventArgs e)
        {
            try
            {
                _popOutWindow?.ForceCloseWithoutDocking();
                _popOutWindow = null;
                if (VideoWebView?.CoreWebView2 != null)
                {
                    VideoWebView.CoreWebView2.IsMuted = true;
                    VideoWebView.CoreWebView2.Stop();
                    VideoWebView.CoreWebView2.Navigate("about:blank");
                }
                VideoWebView?.Dispose();
                SpeechService.Instance.StopSpeaking();
                SpeechService.Instance.StopListening();
            }
            catch { }
            base.OnClosed(e);
        }
    }
}
