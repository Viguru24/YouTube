using System;
using System.Collections.Generic;
using System.Text.RegularExpressions;

namespace VixzDesktop.Services
{
    public class DesktopStrings
    {
        // Navigation & Titles
        public string HomeFeed { get; set; } = "Home Feed";
        public string Subscriptions { get; set; } = "Subscriptions";
        public string Trending { get; set; } = "Trending";
        public string Favorites { get; set; } = "Favorites";
        public string WatchLater { get; set; } = "Watch Later";
        public string History { get; set; } = "History";
        public string RecommendedFeed { get; set; } = "Recommended Feed";
        public string SearchPlaceholder { get; set; } = "Search videos, channels, topics...";
        public string SignIn { get; set; } = "Sign In";
        public string LanguageTitle { get; set; } = "App Language";
        public string TryOtherProducts { get; set; } = "Try Our Other Products ✨";

        // Filter Labels
        public string DateLabel { get; set; } = "Date:";
        public string LengthLabel { get; set; } = "Length:";
        public string SortLabel { get; set; } = "Sort:";
        public string ApplyFilters { get; set; } = "Apply Filters";
        public string Reset { get; set; } = "Reset";

        // Date Filter Options
        public string DateAnyTime { get; set; } = "Any Time";
        public string DateLastHour { get; set; } = "Last Hour";
        public string DateToday { get; set; } = "Today";
        public string DateThisWeek { get; set; } = "This Week";
        public string DateThisMonth { get; set; } = "This Month";

        // Duration Filter Options
        public string DurationAny { get; set; } = "Any Duration";
        public string DurationShort { get; set; } = "< 4 min (Short)";
        public string DurationMedium { get; set; } = "4 - 20 min (Med)";
        public string DurationLong { get; set; } = "> 20 min (Long)";

        // Sort Filter Options
        public string SortRelevance { get; set; } = "Relevance";
        public string SortNewest { get; set; } = "Newest First";
        public string SortMostViewed { get; set; } = "Most Viewed";

        // Subscriptions & Channels
        public string Subscribe { get; set; } = "Subscribe";
        public string Subscribed { get; set; } = "Subscribed";
        public string ManageSubscriptions { get; set; } = "Manage Subscriptions";
        public string ManageSubscriptionsHeading { get; set; } = "⚙️ Manage Your Subscribed Channels";
        public string AddChannel { get; set; } = "Add Channel / Creator";
        public string AddChannelDesc { get; set; } = "Enter any YouTube channel name or handle to add to your custom subscriptions feed:";
        public string NoSubscriptionsYet { get; set; } = "No subscribed channels yet. Click '➕' in the sidebar to add your favorites!";
        public string ResetToDefault { get; set; } = "Reset to Default";
        public string ClearAll { get; set; } = "Clear All";
        public string Cancel { get; set; } = "Cancel";
        public string Close { get; set; } = "Close";
        public string Add { get; set; } = "Add";

        // Folder Chips
        public string FolderAll { get; set; } = "All";
        public string FolderAi { get; set; } = "AI & Tech";
        public string FolderPodcasts { get; set; } = "Podcasts";
        public string FolderGaming { get; set; } = "Gaming";
        public string FolderMusic { get; set; } = "Music";

        // Feed Header Titles
        public string FeedAllVideos { get; set; } = "All Videos";
        public string FeedSubscriptions { get; set; } = "Subscriptions Feed";
        public string FeedTrending { get; set; } = "Trending Videos";
        public string FeedFavorites { get; set; } = "Favorite Videos";
        public string FeedWatchLater { get; set; } = "Watch Later Queue";
        public string FeedHistory { get; set; } = "Watch History";

        // Action Buttons & Context Menu
        public string Download { get; set; } = "Download";
        public string Downloading { get; set; } = "Downloading...";
        public string Downloaded { get; set; } = "Downloaded";
        public string Delete { get; set; } = "Delete";
        public string AddToPlaylist { get; set; } = "Add to Playlist";
        public string PlayNext { get; set; } = "Play Next";
        public string CopyLink { get; set; } = "Copy Link";
        public string OpenInBrowser { get; set; } = "Open in Browser";
        public string ClearHistory { get; set; } = "Clear History";
        public string SaveDestination { get; set; } = "Save Destination";
        public string ChangeFolder { get; set; } = "Change";
        public string OpenFolder { get; set; } = "Open ↗";

        // Player Controls & Overlays
        public string Play { get; set; } = "Play";
        public string Pause { get; set; } = "Pause";
        public string Mute { get; set; } = "Mute";
        public string Unmute { get; set; } = "Unmute";
        public string Quality { get; set; } = "Quality";
        public string Speed { get; set; } = "Speed";
        public string Subtitles { get; set; } = "Subtitles";
        public string Loop { get; set; } = "Loop";
        public string Fullscreen { get; set; } = "Fullscreen";
        public string MiniPlayer { get; set; } = "Mini Player";
        public string CinemaMode { get; set; } = "Cinema Mode";

        // Sleep Timer
        public string SleepTimer { get; set; } = "Sleep Timer 🌙";
        public string SleepTimerOff { get; set; } = "Off";
        public string SleepTimerActive { get; set; } = "Sleep Timer Active";
        public string ResumedFor { get; set; } = "Resumed for";

        // Status & Messages
        public string Loading { get; set; } = "Loading...";
        public string NoVideosFound { get; set; } = "No videos found";
        public string Retry { get; set; } = "Retry";
        public string OfflineReady { get; set; } = "✓ Ready for Offline";
    }
}
