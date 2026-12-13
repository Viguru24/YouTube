package com.example.util

import androidx.compose.runtime.compositionLocalOf

enum class AppLanguage(
    val englishName: String,
    val nativeName: String,
    val flagEmoji: String
) {
    EN("English", "English", "🇺🇸"),
    ES("Spanish", "Español", "🇪🇸"),
    FR("French", "Français", "🇫🇷"),
    DE("German", "Deutsch", "🇩🇪"),
    PT("Portuguese", "Português", "🇧🇷"),
    IT("Italian", "Italiano", "🇮🇹"),
    RU("Russian", "Русский", "🇷🇺"),
    JA("Japanese", "日本語", "🇯🇵"),
    KO("Korean", "한국어", "🇰🇷"),
    ZH("Chinese", "简体中文", "🇨🇳"),
    HI("Hindi", "हिन्दी", "🇮🇳"),
    AR("Arabic", "العربية", "🇸🇦");

    val displayName: String get() = "$flagEmoji $nativeName"
}

data class AppStrings(
    // Bottom Navigation
    val navHome: String = "Home",
    val navSubscriptions: String = "Subscriptions",
    val navLibrary: String = "Library",
    val navShorts: String = "Shorts",
    val navSearch: String = "Search",

    // Library Tabs
    val tabSubjects: String = "Subjects",
    val tabDownloads: String = "Downloads",
    val tabFavorites: String = "Favorites",
    val tabWatchLater: String = "Watch Later",
    val tabHistory: String = "History",

    // Library Content
    val libraryTitle: String = "Library & Downloads",
    val customPlaylists: String = "Custom Playlists",
    val addCategory: String = "Add Category",
    val noFavoritesText: String = "No favorite videos saved yet. Tap the star icon on any video to bookmark it here!",
    val noWatchLaterText: String = "Your Watch Later queue is empty. Add videos from the home feed to save them for later!",
    val noHistoryText: String = "No watch history recorded yet. Videos you watch will automatically appear here!",
    val noDownloadsText: String = "No downloaded videos yet. Tap the download icon while playing any video for offline viewing.",

    // Top Category & Creators Dropdowns
    val catAll: String = "All",
    val catLast24h: String = "⏰ Last 24h",
    val catTechCode: String = "Tech & Code",
    val catMusic: String = "Music",
    val catTutorials: String = "Tutorials",
    val catGaming: String = "Gaming",
    val catFocusAmbient: String = "Focus & Ambient",

    val subscribed: String = "Sub",
    val allFeedVideos: String = "All Feed Videos",
    val manageCreators: String = "Manage Creators",
    val manageTopicsCreators: String = "Manage Topics & Creators",
    val sortFeed: String = "Sort Feed",
    val addVideoUrl: String = "Add Video URL / ID",
    val profileAccount: String = "Profile / Account",

    // Video Player Actions
    val btnAiSummary: String = "AI Summary",
    val btnDownload: String = "Download",
    val btnDownloaded: String = "Downloaded",
    val btnShare: String = "Share",
    val btnLike: String = "Like",
    val btnLiked: String = "Liked",
    val btnDislike: String = "Dislike",
    val btnDisliked: String = "Disliked",
    val sponsorSkipped: String = "Skipped Sponsor",

    // Settings & Dialogs
    val settingsTitle: String = "Settings & Algorithm",
    val appLanguageTitle: String = "App Language",
    val appLanguageSub: String = "Select your preferred display language for instant UI update",
    val adBlockActive: String = "AdBlock Active",
    val adBlockSub: String = "Commercial YouTube ads suppressed during playback.",
    val advertsAllowed: String = "Adverts Allowed",
    val advertsAllowedSub: String = "Standard YouTube ads play.",
    val closeBtn: String = "Close",
    val cancelBtn: String = "Cancel",
    val deleteBtn: String = "Delete",

    // Try Our Other Products
    val tryOurOtherProducts: String = "Try Our Other Products ✨",
    val otherProductsSub: String = "Discover more powerful tools created by our team:",
    val visitWebsite: String = "Visit Website 🌐",
    val getOnStore: String = "Get on Store 🛒"
)

val LocalAppStrings = compositionLocalOf { AppStrings() }
val LocalAppLanguage = compositionLocalOf { AppLanguage.EN }
