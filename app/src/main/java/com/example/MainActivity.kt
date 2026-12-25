package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.example.ui.components.AddCategoryDialog
import com.example.ui.components.AddVideoDialog
import com.example.ui.components.GoogleSignInDialog
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlayerScreen
import com.example.ui.theme.YouTubePlayerTheme
import com.example.ui.theme.YouTubeRed
import com.example.ui.viewmodel.YouTubeViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: YouTubeViewModel by viewModels()
    private var isInPipMode by mutableStateOf(false)
    private var exitedPipTimestampMs: Long = 0L

    companion object {
        const val ACTION_PIP_CONTROL = "com.example.PIP_CONTROL"
        const val EXTRA_PIP_ACTION = "pip_action"
        const val PIP_ACTION_PLAY_PAUSE = "play_pause"
        const val PIP_ACTION_PAUSE = "pause"
        const val PIP_ACTION_PLAY = "play"
        const val PIP_ACTION_REWIND = "rewind"
        const val PIP_ACTION_FORWARD = "forward"
        const val PIP_ACTION_CLOSE = "close"
    }

    private val pipReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            val action = intent?.getStringExtra(EXTRA_PIP_ACTION)
            android.util.Log.d("MainActivity", "Received PiP control action: $action")
            when (action) {
                PIP_ACTION_PAUSE -> {
                    viewModel.pausePlayer()
                    viewModel.setPlayerPlaying(false)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        try {
                            setPictureInPictureParams(buildPipParams(false))
                        } catch (e: Exception) { }
                    }
                }
                PIP_ACTION_PLAY -> {
                    viewModel.resumePlayer()
                    viewModel.setPlayerPlaying(true)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        try {
                            setPictureInPictureParams(buildPipParams(true))
                        } catch (e: Exception) { }
                    }
                }
                PIP_ACTION_PLAY_PAUSE -> {
                    val willPlay = !viewModel.isPlayerPlaying.value
                    if (willPlay) {
                        viewModel.resumePlayer()
                    } else {
                        viewModel.pausePlayer()
                    }
                    viewModel.setPlayerPlaying(willPlay)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        try {
                            setPictureInPictureParams(buildPipParams(willPlay))
                        } catch (e: Exception) { }
                    }
                }
                PIP_ACTION_REWIND -> viewModel.seekBy(-10)
                PIP_ACTION_FORWARD -> viewModel.seekBy(10)
                PIP_ACTION_CLOSE -> {
                    stopPlaybackOnPipDismiss()
                    viewModel.clearActiveVideo()
                    moveTaskToBack(true)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Ensure status bar icons (battery, wifi, reception, volume) are crisp white on dark background
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false // false = white/light icons for dark status bar
            isAppearanceLightNavigationBars = false
        }

        // Register PiP control broadcast receiver with RECEIVER_EXPORTED so SystemUI can deliver PiP RemoteAction broadcasts
        val filter = android.content.IntentFilter(ACTION_PIP_CONTROL)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(pipReceiver, filter, android.content.Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(pipReceiver, filter)
        }

        // Keep device screen on continuously (prevents sleep, dimming & screensaver)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Request Battery Optimization Exemption for uninterrupted background playback
        try {
            val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                val intent = android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = android.net.Uri.parse("package:$packageName")
                }
                startActivity(intent)
            }
        } catch (e: Exception) {
            // Ignore if OS blocks intent
        }

        // Synchronize and restore YouTube auth cookies across CookieManager & SharedPreferences
        // BEFORE NewPipe init, so authenticated requests work immediately on cold start.
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            android.webkit.WebView.setWebContentsDebuggingEnabled(true)
        }

        try {
            val effectiveCookies = com.example.util.CookieHelper.syncAndPersistCookies(this)
            if (effectiveCookies.isNotBlank()) {
                com.example.data.remote.NPDownloader.savedCookies = effectiveCookies
                android.util.Log.d("MainActivity", "Active YouTube auth session verified (${effectiveCookies.length} chars)")
            }
        } catch (e: Exception) {
            android.util.Log.w("MainActivity", "Cookie sync failed: ${e.message}")
        }

        // Initialize NewPipe Extractor & BotGuard PoToken provider for native stream extraction
        try {
            com.example.data.remote.BotGuardPoTokenProvider.init(this)
            org.schabi.newpipe.extractor.NewPipe.init(
                com.example.data.remote.NPDownloader.getInstance()
            )
            org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
                .setPoTokenProvider(com.example.data.remote.BotGuardPoTokenProvider)
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "NewPipe Extractor init failed: ${e.message}")
        }

        // Ensure offline videos are hidden from Android Gallery & Google Photos (.nomedia protection)
        com.example.data.remote.YouTubeLiveSearchService.initChannelCache(this)
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.example.data.remote.VideoDownloadManager.hideLegacyMoviesFromGallery(this@MainActivity)
        }

        // Request POST_NOTIFICATIONS runtime permission on Android 13+ (API 33+) for foreground media notification
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                androidx.core.app.ActivityCompat.requestPermissions(
                    this,
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }

        // Automatically keep PiP params (play/pause button, 16:9 aspect ratio, auto-enter for non-Shorts) in sync
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(
                viewModel.isPlayerPlaying,
                viewModel.activeVideo,
                viewModel.isPlayingAsShort
            ) { isPlaying, _, _ -> isPlaying }.collect { isPlaying ->
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    try {
                        setPictureInPictureParams(buildPipParams(isPlaying))
                    } catch (e: Exception) { }
                }
            }
        }

        handleIncomingIntent(intent)

        setContent {
            val currentLang by com.example.util.LanguageManager.currentLanguage.collectAsState()
            val strings = remember(currentLang) { com.example.util.LanguageManager.getStrings(currentLang) }

            androidx.compose.runtime.CompositionLocalProvider(
                com.example.util.LocalAppLanguage provides currentLang,
                com.example.util.LocalAppStrings provides strings
            ) {
                YouTubePlayerTheme {
                    MainAppContent(
                        viewModel = viewModel,
                        isInPipMode = isInPipMode,
                        onEnterPip = { enterPipMode() }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        exitedPipTimestampMs = 0L
        viewModel.triggerVpsSync()
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                com.example.data.remote.RepeatCacheManager.pruneExpired(applicationContext)
            } catch (_: Exception) {}
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: android.content.Intent?) {
        val data = intent?.dataString ?: intent?.getStringExtra(android.content.Intent.EXTRA_TEXT) ?: return
        val videoId = com.example.util.YouTubeUtils.extractVideoId(data)
        if (videoId != null && videoId.length == 11) {
            val video = com.example.data.model.VideoEntity(
                youtubeId = videoId,
                title = "YouTube Video",
                channelName = "YouTube",
                thumbnailUrl = com.example.util.YouTubeUtils.getThumbnailUrl(videoId),
                durationText = "",
                category = "YouTube"
            )
            viewModel.playVideo(video)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(pipReceiver)
        } catch (e: Exception) { }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        val wasInPip = isInPipMode
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        if (wasInPip && !isInPictureInPictureMode) {
            exitedPipTimestampMs = android.os.SystemClock.elapsedRealtime()
            // When user taps X / dismisses PiP, lifecycle drops to CREATED (stopped) instead of resuming full screen.
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                stopPlaybackOnPipDismiss()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Some Android OEMs dispatch onStop() right after onPictureInPictureModeChanged(false) on PiP X dismiss.
        val justExitedPip = (android.os.SystemClock.elapsedRealtime() - exitedPipTimestampMs) < 1500L
        if (justExitedPip && !isInPipMode) {
            stopPlaybackOnPipDismiss()
        }
    }

    private fun stopPlaybackOnPipDismiss() {
        viewModel.pausePlayer()
        viewModel.setPlayerPlaying(false)
        com.example.service.MediaPlaybackService.stop(this)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val prefs = getSharedPreferences("vixz_player_prefs", MODE_PRIVATE)
        val autoPipEnabled = prefs.getBoolean("auto_pip_enabled", true)
        if (autoPipEnabled && viewModel.activeVideo.value != null && viewModel.isPlayingAsShort.value != true) {
            enterPipMode()
        }
    }

    private fun enterPipMode() {
        if (viewModel.isPlayingAsShort.value == true) return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val params = buildPipParams(viewModel.isPlayerPlaying.value)
            enterPictureInPictureMode(params)
        }
    }

    private fun buildPipParams(isPlaying: Boolean): android.app.PictureInPictureParams {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) {
            throw UnsupportedOperationException("PiP requires Android 8.0+")
        }

        // PiP pop-out is restricted to standard horizontal videos (16:9); Shorts do not use PiP.
        val aspectRatio = android.util.Rational(16, 9)

        val actions = mutableListOf<android.app.RemoteAction>()

        // 1. Rewind 10s Action
        val rewindIntent = android.app.PendingIntent.getBroadcast(
            this,
            101,
            android.content.Intent(ACTION_PIP_CONTROL).setPackage(packageName).putExtra(EXTRA_PIP_ACTION, PIP_ACTION_REWIND),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        actions.add(
            android.app.RemoteAction(
                android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_rew),
                "Rewind",
                "Rewind 10 seconds",
                rewindIntent
            )
        )

        // 2. Single clean Play / Pause / Resume Action (distinct requestCodes prevent SystemUI PendingIntent caching)
        val playPauseIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseText = if (isPlaying) "Pause" else "Play"
        val playPauseActionExtra = if (isPlaying) PIP_ACTION_PAUSE else PIP_ACTION_PLAY
        val playPauseRequestCode = if (isPlaying) 102 else 104
        val playPauseIntent = android.app.PendingIntent.getBroadcast(
            this,
            playPauseRequestCode,
            android.content.Intent(ACTION_PIP_CONTROL).setPackage(packageName).putExtra(EXTRA_PIP_ACTION, playPauseActionExtra),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        actions.add(
            android.app.RemoteAction(
                android.graphics.drawable.Icon.createWithResource(this, playPauseIcon),
                playPauseText,
                playPauseText,
                playPauseIntent
            )
        )

        // 3. Fast Forward 10s Action
        val forwardIntent = android.app.PendingIntent.getBroadcast(
            this,
            103,
            android.content.Intent(ACTION_PIP_CONTROL).setPackage(packageName).putExtra(EXTRA_PIP_ACTION, PIP_ACTION_FORWARD),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        actions.add(
            android.app.RemoteAction(
                android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_ff),
                "Forward",
                "Forward 10 seconds",
                forwardIntent
            )
        )

        val builder = android.app.PictureInPictureParams.Builder()
            .setAspectRatio(aspectRatio)
            .setActions(actions)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            val prefs = getSharedPreferences("vixz_player_prefs", MODE_PRIVATE)
            val autoPipEnabled = prefs.getBoolean("auto_pip_enabled", true)
            val shouldAutoEnter = autoPipEnabled && viewModel.activeVideo.value != null && viewModel.isPlayingAsShort.value != true
            builder.setAutoEnterEnabled(shouldAutoEnter)
        }

        return builder.build()
    }
}

@Composable
fun MainAppContent(
    viewModel: YouTubeViewModel,
    isInPipMode: Boolean = false,
    onEnterPip: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var selectedNavIndex by remember { mutableIntStateOf(0) } // 0: Home, 1: Library, 2: History
    var previousNavIndex by remember { mutableIntStateOf(0) } // Track where user came from

    var showAddVideoDialog by remember { mutableStateOf(false) }
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var showGoogleAuthDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showOtaUpdateDialog by remember { mutableStateOf(false) }

    // Silently check for Sovereign VPS OTA update on launch
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(2000)
        try {
            val updateManager = com.example.data.AppUpdateManager(context, "youtube")
            val update = updateManager.checkForUpdates()
            if (update != null) {
                showOtaUpdateDialog = true
            }
        } catch (_: Exception) {}
    }

    val videos by viewModel.videos.collectAsStateWithLifecycle()
    val favoriteVideos by viewModel.favoriteVideos.collectAsStateWithLifecycle()
    val watchLaterVideos by viewModel.watchLaterVideos.collectAsStateWithLifecycle()
    val watchHistory by viewModel.watchHistory.collectAsStateWithLifecycle()
    val watchedVideoIds by viewModel.watchedVideoIds.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val subscribedCreators by viewModel.subscribedCreators.collectAsStateWithLifecycle()
    val dislikedVideoIds by viewModel.dislikedVideoIds.collectAsStateWithLifecycle()
    val googleAccount by viewModel.googleAccount.collectAsStateWithLifecycle()
    val savedAccounts by viewModel.savedAccounts.collectAsStateWithLifecycle()
    val areAdvertsEnabled by viewModel.areAdvertsEnabled.collectAsStateWithLifecycle()

    var showManageTopicsAndCreatorsDialog by remember { mutableStateOf(false) }
    var manageInitialTab by remember { mutableIntStateOf(0) }

    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val selectedTimeFilter by viewModel.selectedTimeFilter.collectAsStateWithLifecycle()
    val selectedDurationFilter by viewModel.selectedDurationFilter.collectAsStateWithLifecycle()
    val selectedTypeFilter by viewModel.selectedTypeFilter.collectAsStateWithLifecycle()
    val searchSortOption by viewModel.searchSortOption.collectAsStateWithLifecycle()
    val selectedSubscribedChannel by viewModel.selectedSubscribedChannel.collectAsStateWithLifecycle()
    val liveSearchResults by viewModel.liveSearchResults.collectAsStateWithLifecycle()
    val categoryVideos by viewModel.categoryVideos.collectAsStateWithLifecycle()
    val isLoadingMore by viewModel.isLoadingMore.collectAsStateWithLifecycle()
    val hasMoreResults by viewModel.hasMoreResults.collectAsStateWithLifecycle()
    val shortsQueue by viewModel.shortsQueue.collectAsStateWithLifecycle()

    val downloadedVideos by viewModel.downloadedVideos.collectAsStateWithLifecycle()
    val downloadProgressMap by viewModel.downloadProgressMap.collectAsStateWithLifecycle()
    val algorithmSettings by viewModel.algorithmSettings.collectAsStateWithLifecycle()
    val mutedChannels by viewModel.mutedChannels.collectAsStateWithLifecycle()

    val activeVideoId by viewModel.activeVideoId.collectAsStateWithLifecycle()
    val activeVideo by viewModel.activeVideo.collectAsStateWithLifecycle()
    val activeNotes by viewModel.activeNotes.collectAsStateWithLifecycle()
    val isPlayerPlaying by viewModel.isPlayerPlaying.collectAsStateWithLifecycle()

    // Start Foreground Media Playback Service with WakeLock only while a video is actively playing
    LaunchedEffect(activeVideo?.youtubeId, isPlayerPlaying) {
        val v = activeVideo
        if (v != null && isPlayerPlaying) {
            try {
                val intent = android.content.Intent(context, com.example.service.MediaPlaybackService::class.java).apply {
                    putExtra(com.example.service.MediaPlaybackService.EXTRA_TITLE, v.title)
                    putExtra(com.example.service.MediaPlaybackService.EXTRA_CHANNEL, v.channelName)
                }
                androidx.core.content.ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) { }
        } else {
            com.example.service.MediaPlaybackService.stop(context)
        }
    }

    // Intercept Android system edge swipe-back gesture: navigate within YouTube app instead of exiting to launcher
    androidx.activity.compose.BackHandler(enabled = !isInPipMode && (activeVideo != null || selectedNavIndex != 0)) {
        if (activeVideo != null) {
            viewModel.clearActiveVideo()
        } else if (selectedNavIndex != 0) {
            selectedNavIndex = 0
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val isPlayingAsShort by viewModel.isPlayingAsShort.collectAsState()

        if (activeVideo != null) {
            val isShort = isPlayingAsShort == true
            if (isShort) {
                // Full Screen Portrait Shorts Player View with swipe gestures
                com.example.ui.components.ShortsPlayerView(
                    videoId = activeVideo!!.youtubeId,
                    videoTitle = activeVideo!!.title,
                    channelName = activeVideo!!.channelName,
                    viewCountText = activeVideo!!.viewCountText,
                    publishedTimeText = activeVideo!!.publishedTimeText,
                    isFavorite = activeVideo!!.isFavorite,
                    isWatchLater = activeVideo!!.isWatchLater,
                    isDisliked = activeVideo!!.youtubeId in dislikedVideoIds,
                    isInPipMode = isInPipMode,
                    onEnterPip = onEnterPip,
                    playerCommandFlow = viewModel.playerCommand,
                    onPlayingStateChanged = { isPlaying -> viewModel.setPlayerPlaying(isPlaying) },
                    onBackClick = { viewModel.clearActiveVideo() },
                    onNextShort = {
                        viewModel.playNextShort(activeVideo!!.youtubeId)
                    },
                    onPreviousShort = {
                        viewModel.playPreviousShort(activeVideo!!.youtubeId)
                    },
                    onThumbsUp = { viewModel.thumbsUpShort(activeVideo!!) },
                    onThumbsDown = {
                        val v = activeVideo!!
                        viewModel.thumbsDownShort(v)
                        android.widget.Toast.makeText(context, "Downvoted 👎 • Lowered in algorithm", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    onFavoriteToggle = { viewModel.toggleFavorite(activeVideo!!.youtubeId, activeVideo!!.isFavorite) },
                    onWatchLaterToggle = { viewModel.toggleWatchLater(activeVideo!!.youtubeId, activeVideo!!.isWatchLater) },
                    onPositionUpdate = { posSec ->
                        activeVideo?.let { v -> viewModel.updatePlaybackPosition(v.youtubeId, posSec) }
                    }
                )
            } else {
                val isDownloadedVideo = activeVideo!!.isDownloaded || downloadedVideos.any { it.youtubeId == activeVideo!!.youtubeId }
                val currentProgress = downloadProgressMap[activeVideo!!.youtubeId] ?: 0

                val activePlaylist = remember(searchQuery, liveSearchResults, categoryVideos, videos, activeVideo) {
                    val base = when {
                        searchQuery.isNotBlank() && liveSearchResults.isNotEmpty() -> liveSearchResults
                        categoryVideos.isNotEmpty() -> (categoryVideos + videos).distinctBy { it.youtubeId }
                        videos.isNotEmpty() -> videos
                        liveSearchResults.isNotEmpty() -> liveSearchResults
                        else -> emptyList()
                    }.filter { !com.example.util.YouTubeUtils.isShortVideo(it) }
                    val current = activeVideo
                    if (current != null && base.none { it.youtubeId == current.youtubeId }) {
                        listOf(current) + base
                    } else {
                        base
                    }
                }

                // Standard Landscape/Portrait Video Player Screen
                PlayerScreen(
                    video = activeVideo!!,
                    onPositionUpdate = { posSec ->
                        activeVideo?.let { v -> viewModel.updatePlaybackPosition(v.youtubeId, posSec) }
                    },
                    isDisliked = activeVideo!!.youtubeId in dislikedVideoIds,
                    onDislikeToggle = { v ->
                        viewModel.toggleDislikeVideo(v)
                    },
                    notes = activeNotes,
                    playlistVideos = activePlaylist,
                    googleAccount = googleAccount,
                    isInPipMode = isInPipMode,
                    onEnterPip = onEnterPip,
                    playerCommandFlow = viewModel.playerCommand,
                    onPlayingStateChanged = { isPlaying -> viewModel.setPlayerPlaying(isPlaying) },
                    onBackClick = { viewModel.clearActiveVideo() },
                    onFavoriteToggle = { v -> viewModel.toggleFavorite(v) },
                    onWatchLaterToggle = { v -> viewModel.toggleWatchLater(v) },
                    onLoadMore = { viewModel.loadMoreCategoryVideos() },
                    onAddNote = { timeSec, timeStr, noteText ->
                        viewModel.addNoteToActiveVideo(timeSec, timeStr, noteText)
                    },
                    onDeleteNote = { noteId -> viewModel.deleteNote(noteId) },
                    onSelectOtherVideo = { v -> viewModel.playVideo(v) },
                    onOpenGoogleAuth = { showGoogleAuthDialog = true },
                    areAdvertsEnabled = areAdvertsEnabled,
                    onNotInterested = { v -> viewModel.deleteVideo(v) },
                    onSaveToSubject = { video, subject -> viewModel.updateVideoCategory(video.youtubeId, subject, video.title) },
                    isDownloaded = isDownloadedVideo,
                    downloadProgress = currentProgress,
                    onDownloadClick = {
                        viewModel.downloadVideo(activeVideo!!, onComplete = {
                            android.widget.Toast.makeText(context, "Video Downloaded for Offline Watching! ✈️", android.widget.Toast.LENGTH_LONG).show()
                        }, onError = { err ->
                            android.widget.Toast.makeText(context, err, android.widget.Toast.LENGTH_LONG).show()
                        })
                    },
                    onDeleteDownloadClick = {
                        viewModel.deleteDownloadedVideo(activeVideo!!)
                        android.widget.Toast.makeText(context, "Removed from offline downloads", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    subscribedCreators = subscribedCreators,
                    onToggleSubscribe = { channelName -> viewModel.toggleSubscribedCreator(channelName) },
                    onPermanentlyDeleteChannel = { channelName -> viewModel.permanentlyDeleteChannel(channelName) },
                    onSelectChannel = { channelName ->
                        viewModel.selectSubscribedChannel(channelName)
                        viewModel.clearActiveVideo()
                        selectedNavIndex = 0
                    }
                )
            }
        } else if (!isInPipMode) {
            // Main Bottom Bar Layout Screen (Only render when NOT in PiP)
            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
                    val isTablet = configuration.smallestScreenWidthDp >= 600
                    val navBarHeight = if (isTablet) 72.dp else 60.dp
                    val navIconSize = if (isTablet) 24.dp else 20.dp
                    val navTextSize = if (isTablet) 13.sp else 11.sp
                    val strings = com.example.util.LocalAppStrings.current

                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        windowInsets = NavigationBarDefaults.windowInsets,
                        modifier = Modifier
                            .testTag("bottom_nav_bar")
                    ) {
                        NavigationBarItem(
                            selected = selectedNavIndex == 0,
                            onClick = { selectedNavIndex = 0 },
                            alwaysShowLabel = true,
                            icon = {
                                Icon(
                                    imageVector = if (selectedNavIndex == 0) Icons.Filled.Home else Icons.Outlined.Home,
                                    contentDescription = strings.navHome,
                                    modifier = Modifier.size(navIconSize)
                                )
                            },
                            label = { Text(strings.navHome, fontSize = navTextSize, fontWeight = if (selectedNavIndex == 0) FontWeight.Bold else FontWeight.Medium) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color.White,
                                selectedTextColor = YouTubeRed,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                indicatorColor = YouTubeRed.copy(alpha = 0.8f)
                            ),
                            modifier = Modifier.testTag("nav_item_home")
                        )

                        NavigationBarItem(
                            selected = selectedNavIndex == 1,
                            onClick = { selectedNavIndex = 1 },
                            alwaysShowLabel = true,
                            icon = {
                                Icon(
                                    imageVector = if (selectedNavIndex == 1) Icons.Filled.VideoLibrary else Icons.Outlined.VideoLibrary,
                                    contentDescription = strings.navLibrary,
                                    modifier = Modifier.size(navIconSize)
                                )
                            },
                            label = { Text(strings.navLibrary, fontSize = navTextSize, fontWeight = if (selectedNavIndex == 1) FontWeight.Bold else FontWeight.Medium) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color.White,
                                selectedTextColor = YouTubeRed,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                indicatorColor = YouTubeRed.copy(alpha = 0.8f)
                            ),
                            modifier = Modifier.testTag("nav_item_library")
                        )

                        NavigationBarItem(
                            selected = selectedNavIndex == 2,
                            onClick = { selectedNavIndex = 2 },
                            alwaysShowLabel = true,
                            icon = {
                                Icon(
                                    imageVector = if (selectedNavIndex == 2) Icons.Filled.History else Icons.Outlined.History,
                                    contentDescription = strings.tabHistory,
                                    modifier = Modifier.size(navIconSize)
                                )
                            },
                            label = { Text(strings.tabHistory, fontSize = navTextSize, fontWeight = if (selectedNavIndex == 2) FontWeight.Bold else FontWeight.Medium) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color.White,
                                selectedTextColor = YouTubeRed,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                indicatorColor = YouTubeRed.copy(alpha = 0.8f)
                            ),
                            modifier = Modifier.testTag("nav_item_history")
                        )
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = innerPadding.calculateBottomPadding())
                ) {
                    when (selectedNavIndex) {
                        0 -> HomeScreen(
                            videos = videos,
                            historyVideos = watchHistory,
                            watchLaterVideos = watchLaterVideos,
                            watchedVideoIds = watchedVideoIds,
                            categories = categories,
                            selectedCategory = selectedCategory,
                            searchQuery = searchQuery,
                            googleAccount = googleAccount,
                            onCategorySelected = { viewModel.selectedCategory.value = it },
                            onSearchQueryChanged = { viewModel.setSearchQuery(it) },
                            onVideoClick = { v -> viewModel.playVideo(v, isShort = false) },
                            onShortClick = { v -> viewModel.playShort(v) },
                            onFavoriteToggle = { v -> viewModel.toggleFavorite(v.youtubeId, v.isFavorite) },
                            onWatchLaterToggle = { v -> viewModel.toggleWatchLater(v.youtubeId, v.isWatchLater) },
                            onDeleteVideo = { v -> viewModel.deleteVideo(v) },
                            onNotInterested = { v -> viewModel.markNotInterested(v) },
                            onOpenAddVideoDialog = { showAddVideoDialog = true },
                            onOpenGoogleAuth = { showGoogleAuthDialog = true },
                            onOpenSettings = { showSettingsDialog = true },
                            onOpenOtaUpdates = { showOtaUpdateDialog = true },
                            onRefreshFeed = { viewModel.refreshFeed() },
                            liveSearchResults = liveSearchResults,
                            categoryVideos = categoryVideos,
                            shortsQueue = shortsQueue,
                            dislikedVideoIds = dislikedVideoIds,
                            subscribedCreators = subscribedCreators,
                            onLoadMore = { viewModel.loadMoreCategoryVideos() },
                            isLoadingMore = isLoadingMore,
                            hasMoreResults = hasMoreResults,
                            selectedTimeFilter = selectedTimeFilter,
                            onTimeFilterSelected = { viewModel.selectedTimeFilter.value = it },
                            selectedDurationFilter = selectedDurationFilter,
                            onDurationFilterSelected = { viewModel.selectedDurationFilter.value = it },
                            selectedTypeFilter = selectedTypeFilter,
                            onTypeFilterSelected = { viewModel.selectedTypeFilter.value = it },
                            searchSortOption = searchSortOption,
                            onSearchSortOptionSelected = { viewModel.setSearchSortOption(it) },
                            selectedSubscribedChannel = selectedSubscribedChannel,
                            onSubscribedChannelSelected = { channel -> viewModel.selectSubscribedChannel(channel) },
                            onRefreshSubscribedChannel = { channel -> viewModel.refreshSubscribedChannel(channel) },
                            onOpenHistory = { previousNavIndex = selectedNavIndex; selectedNavIndex = 2 },
                            onOpenManageTopicsAndCreators = { tab ->
                                manageInitialTab = tab
                                showManageTopicsAndCreatorsDialog = true
                            },
                            onSaveToSubject = { video, subject -> viewModel.updateVideoCategory(video.youtubeId, subject, video.title) },
                            algorithmSettings = algorithmSettings,
                            mutedChannels = mutedChannels,
                            onMuteChannel = { channelName -> viewModel.permanentlyDeleteChannel(channelName) }
                        )
                        1 -> LibraryScreen(
                            categories = categories,
                            favoriteVideos = favoriteVideos,
                            watchLaterVideos = watchLaterVideos,
                            allVideos = videos,
                            googleAccount = googleAccount,
                            onVideoClick = { v -> viewModel.playVideo(v) },
                            onFavoriteToggle = { v -> viewModel.toggleFavorite(v.youtubeId, v.isFavorite) },
                            onClearAllFavorites = { viewModel.clearAllFavorites() },
                            onWatchLaterToggle = { v -> viewModel.toggleWatchLater(v.youtubeId, v.isWatchLater) },
                            onDeleteVideo = { v -> viewModel.deleteVideo(v) },
                            onOpenAddCategoryDialog = { showAddCategoryDialog = true },
                            onOpenAddVideoDialog = { showAddVideoDialog = true },
                            onOpenGoogleAuth = { showGoogleAuthDialog = true },
                            historyVideos = watchHistory,
                            downloadedVideos = downloadedVideos,
                            onDeleteDownload = { v -> viewModel.deleteDownloadedVideo(v) },
                            downloadRetention = algorithmSettings.autoDeleteDownloads,
                            onDownloadRetentionChanged = { retention ->
                                viewModel.updateAlgorithmSettings(algorithmSettings.copy(autoDeleteDownloads = retention))
                            },
                            onOpenHistory = { previousNavIndex = selectedNavIndex; selectedNavIndex = 2 },
                            onOpenOtaUpdates = { showOtaUpdateDialog = true },
                            onMuteChannel = { channelName -> viewModel.permanentlyDeleteChannel(channelName) }
                        )
                        2 -> HistoryScreen(
                            historyVideos = watchHistory,
                            onVideoClick = { v -> viewModel.playVideo(v) },
                            onFavoriteToggle = { v -> viewModel.toggleFavorite(v.youtubeId, v.isFavorite) },
                            onWatchLaterToggle = { v -> viewModel.toggleWatchLater(v.youtubeId, v.isWatchLater) },
                            onDeleteVideo = { v -> viewModel.deleteVideo(v) },
                            onClearHistory = { viewModel.clearHistory() },
                            onBack = { selectedNavIndex = previousNavIndex }
                        )
                    }
                }
            }
        }

        // Add Video Dialog
        if (showAddVideoDialog) {
            AddVideoDialog(
                categories = categories,
                onDismiss = { showAddVideoDialog = false },
                onAddVideo = { url, title, channel, cat, dur, initNote, onError ->
                    viewModel.addVideoFromUrl(
                        urlOrId = url,
                        title = title,
                        channelName = channel,
                        category = cat,
                        durationText = dur,
                        initialNote = initNote,
                        onSuccess = { video ->
                            showAddVideoDialog = false
                            viewModel.playVideo(video, isShort = com.example.util.YouTubeUtils.isShortVideo(video))
                        },
                        onError = onError
                    )
                }
            )
        }

        // Add Category Dialog
        if (showAddCategoryDialog) {
            AddCategoryDialog(
                onDismiss = { showAddCategoryDialog = false },
                onAddCategory = { name, icon, colorHex ->
                    viewModel.addCategory(name, icon, colorHex)
                }
            )
        }

        // Google Sign-In Dialog
        if (showGoogleAuthDialog) {
            GoogleSignInDialog(
                account = googleAccount,
                savedAccounts = savedAccounts,
                onDismiss = { showGoogleAuthDialog = false },
                onSignIn = { name, email, avatarUrl ->
                    viewModel.signInGoogle(name, email, avatarUrl)
                    showGoogleAuthDialog = false
                },
                onSwitchAccount = { acc ->
                    viewModel.switchAccount(acc)
                    showGoogleAuthDialog = false
                },
                onRemoveAccount = { email ->
                    viewModel.removeAccount(email)
                },
                onSignOut = {
                    viewModel.signOutGoogle()
                    showGoogleAuthDialog = false
                }
            )
        }

        // App Settings Dialog
        if (showSettingsDialog) {
            com.example.ui.components.SettingsDialog(
                areAdvertsEnabled = areAdvertsEnabled,
                onAdvertsToggle = { viewModel.setAdvertsEnabled(it) },
                algorithmSettings = algorithmSettings,
                onAlgorithmSettingsChanged = { viewModel.updateAlgorithmSettings(it) },
                mutedChannels = mutedChannels,
                onUnmuteChannel = { viewModel.unmuteChannel(it) },
                onOpenManageTopicsAndCreators = {
                    manageInitialTab = 0
                    showManageTopicsAndCreatorsDialog = true
                },
                onResetAlgorithm = { viewModel.resetAlgorithm() },
                onOpenOtaUpdates = { showOtaUpdateDialog = true },
                onDismiss = { showSettingsDialog = false }
            )
        }

        // Sovereign OTA Updates Dialog
        if (showOtaUpdateDialog) {
            com.example.ui.components.OtaUpdateDialog(
                onDismiss = { showOtaUpdateDialog = false }
            )
        }

        // Manage Topics & Creators Dialog
        if (showManageTopicsAndCreatorsDialog) {
            com.example.ui.components.ManageTopicsAndCreatorsDialog(
                subscribedCreators = subscribedCreators,
                categories = categories,
                onAddCreator = { name -> viewModel.addSubscribedCreator(name) },
                onRemoveCreator = { name -> viewModel.removeSubscribedCreator(name) },
                onRenameCreator = { oldName, newName -> viewModel.renameSubscribedCreator(oldName, newName) },
                onAddCategory = { name, icon, colorHex -> viewModel.addCategory(name, icon, colorHex) },
                onRemoveCategory = { cat -> viewModel.deleteCategory(cat) },
                onRenameCategory = { cat, newName -> viewModel.renameCategory(cat, newName) },
                mutedChannels = mutedChannels,
                onBlockChannel = { name -> viewModel.permanentlyDeleteChannel(name) },
                onUnblockChannel = { name -> viewModel.unmuteChannel(name) },
                initialTab = manageInitialTab,
                onDismiss = { showManageTopicsAndCreatorsDialog = false }
            )
        }
    }
}
