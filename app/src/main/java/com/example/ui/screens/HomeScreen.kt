package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import com.example.data.model.GoogleAccount
import com.example.data.model.PlaylistCategoryEntity
import com.example.data.model.VideoEntity
import com.example.ui.components.VideoCard
import com.example.ui.theme.YouTubeRed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    videos: List<VideoEntity>,
    historyVideos: List<VideoEntity>,
    watchLaterVideos: List<VideoEntity> = emptyList(),
    watchedVideoIds: Set<String> = emptySet(),
    categories: List<PlaylistCategoryEntity>,
    selectedCategory: String,
    searchQuery: String,
    googleAccount: GoogleAccount,
    onCategorySelected: (String) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onVideoClick: (VideoEntity) -> Unit,
    onShortClick: (VideoEntity) -> Unit = onVideoClick,
    onFavoriteToggle: (VideoEntity) -> Unit,
    onWatchLaterToggle: (VideoEntity) -> Unit,
    onDeleteVideo: (VideoEntity) -> Unit,
    onNotInterested: (VideoEntity) -> Unit = onDeleteVideo,
    onOpenAddVideoDialog: () -> Unit,
    onOpenGoogleAuth: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenOtaUpdates: () -> Unit = {},
    onRefreshFeed: () -> Unit = {},
    liveSearchResults: List<VideoEntity> = emptyList(),
    categoryVideos: List<VideoEntity> = emptyList(),
    algorithmSettings: com.example.data.repository.AlgorithmSettings = com.example.data.repository.AlgorithmSettings(),
    mutedChannels: List<com.example.data.model.MutedChannelEntity> = emptyList(),
    dislikedVideoIds: Set<String> = emptySet(),
    onMuteChannel: (String) -> Unit = {},
    onLoadMore: () -> Unit = {},
    isLoadingMore: Boolean = false,
    hasMoreResults: Boolean = true,
    selectedTimeFilter: String = "Any Time",
    onTimeFilterSelected: (String) -> Unit = {},
    selectedDurationFilter: String = "Any Duration",
    onDurationFilterSelected: (String) -> Unit = {},
    selectedTypeFilter: String = "All",
    onTypeFilterSelected: (String) -> Unit = {},
    searchSortOption: String = "Latest",
    onSearchSortOptionSelected: (String) -> Unit = {},
    selectedSubscribedChannel: String = "",
    onSubscribedChannelSelected: (String) -> Unit = {},
    onRefreshSubscribedChannel: (String) -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenManageTopicsAndCreators: (initialTab: Int) -> Unit = {},
    onSaveToSubject: (video: VideoEntity, subject: String) -> Unit = { _, _ -> },
    subscribedCreators: List<String> = emptyList(),
    shortsQueue: List<VideoEntity> = emptyList(),
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val dismissKeyboard: () -> Unit = {
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
    }

    var isSearchExpanded by remember { mutableStateOf(searchQuery.isNotEmpty()) }
    var showSearchHistory by remember { mutableStateOf(false) }

    // Automatically remove keyboard, clear focus, and tuck away recent searches as soon as the user scrolls
    LaunchedEffect(gridState.isScrollInProgress) {
        if (gridState.isScrollInProgress) {
            showSearchHistory = false
            dismissKeyboard()
        }
    }
    var searchTextFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = searchQuery,
                selection = TextRange(searchQuery.length)
            )
        )
    }

    // Sync external searchQuery changes to local searchTextFieldValue ONLY on external resets or initial load.
    // NEVER overwrite searchTextFieldValue while the user is actively typing locally!
    LaunchedEffect(searchQuery) {
        if (searchQuery.isEmpty() && searchTextFieldValue.text.isNotEmpty()) {
            searchTextFieldValue = TextFieldValue("", selection = TextRange.Zero)
        } else if (searchQuery.isNotEmpty() && searchTextFieldValue.text.isEmpty()) {
            searchTextFieldValue = TextFieldValue(
                text = searchQuery,
                selection = TextRange(searchQuery.length)
            )
        }
        if (searchQuery.isNotEmpty() && !isSearchExpanded) {
            isSearchExpanded = true
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    var recentSearches by remember { mutableStateOf(com.example.data.SearchHistoryStore.getHistory(context)) }
    val submitSearchQuery: (String) -> Unit = { raw ->
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) {
            recentSearches = com.example.data.SearchHistoryStore.addQuery(context, trimmed)
        }
        onSearchQueryChanged(raw)
    }

    // Persist the query you actually searched promptly after it settles
    LaunchedEffect(searchQuery) {
        val settled = searchQuery.trim()
        if (settled.length >= 2) {
            kotlinx.coroutines.delay(700L)
            recentSearches = com.example.data.SearchHistoryStore.addQuery(context, settled)
        }
    }

    // Debounce search dispatch while user is typing so the app doesn't freeze on every letter.
    // This keeps typing 100% butter-smooth and eliminates cursor snaps/jumps.
    LaunchedEffect(searchTextFieldValue.text) {
        val currentText = searchTextFieldValue.text
        if (currentText.isEmpty()) {
            if (searchQuery.isNotEmpty()) {
                onSearchQueryChanged("")
            }
        } else if (currentText != searchQuery) {
            kotlinx.coroutines.delay(500L)
            onSearchQueryChanged(currentText)
            if (selectedSubscribedChannel.isNotBlank()) {
                onSubscribedChannelSelected("")
            }
        }
    }

    // Handle system back gesture when search is expanded
    BackHandler(enabled = isSearchExpanded) {
        if (searchTextFieldValue.text.isNotEmpty()) {
            searchTextFieldValue = TextFieldValue("", selection = TextRange.Zero)
            onSearchQueryChanged("")
        }
        isSearchExpanded = false
        dismissKeyboard()
    }

    var showSubscribedChannelsMenu by remember { mutableStateOf(false) }
    var showAddChannelDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showProfileMenu by remember { mutableStateOf(false) }
    var videoToSaveToSubject by remember { mutableStateOf<VideoEntity?>(null) }
    val focusRequester = remember { FocusRequester() }
    // Unified Sort & Filters state: searchSortOption (from ViewModel) is the single source of truth for Feed & Search
    val normalizedSort = com.example.data.remote.YouTubeLiveSearchService.normalizeSortOption(searchSortOption)
    var showFilterBar by remember { mutableStateOf(false) }
    var isFilterPanelCollapsedInSearch by remember { mutableStateOf(true) }
    val isSortFiltersPanelVisible = if (searchQuery.isNotEmpty()) !isFilterPanelCollapsedInSearch else showFilterBar
    val timeFilterOptions = listOf("Any Time", "Last Hour", "Today", "This Week", "This Month", "This Year")
    val lengthFilterOptions = listOf(
        "Any Length" to "Any Duration",
        "< 4 min" to "Under 4 min",
        "4–20 min" to "4 - 20 min",
        "> 20 min" to "Over 20 min"
    )
    val typeFilterOptions = listOf(
        "All" to "All",
        "🎬 Videos" to "Videos",
        "📱 Shorts" to "Shorts",
        "🔴 Live" to "Live"
    )
    val applySortOption: (String) -> Unit = { option ->
        onSearchSortOptionSelected(
            com.example.data.remote.YouTubeLiveSearchService.normalizeSortOption(option)
        )
    }
    val activeSortDisplayLabel = when (normalizedSort) {
        "Latest" -> "Latest"
        "Most Viewed" -> "Most Viewed"
        "Longest" -> "Longest"
        "Shortest" -> "Shortest"
        "Oldest" -> "Oldest"
        "Top Rated" -> "Top Rated"
        "Relevance" -> "Recommended"
        else -> normalizedSort
    }
    val isDefaultDuration = selectedDurationFilter.equals("Any Duration", ignoreCase = true) ||
        selectedDurationFilter.equals("Any Length", ignoreCase = true)
    val activeFilterCount = listOf(
        normalizedSort != "Latest",
        !selectedTimeFilter.equals("Any Time", ignoreCase = true),
        !isDefaultDuration,
        !selectedTypeFilter.equals("All", ignoreCase = true)
    ).count { it }
    val hasActiveFilter = activeFilterCount > 0
    val resetAllSortAndFilters: () -> Unit = {
        applySortOption("Latest")
        onTimeFilterSelected("Any Time")
        onDurationFilterSelected("Any Duration")
        onTypeFilterSelected("All")
        dismissKeyboard()
    }
    val strings = com.example.util.LocalAppStrings.current

    // Voice to Text Speech Recognizer Launcher
    val speechRecognizerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spokenText = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spokenText.isNullOrBlank()) {
                if (selectedSubscribedChannel.isNotBlank()) {
                    onSubscribedChannelSelected("")
                }
                searchTextFieldValue = TextFieldValue(
                    text = spokenText,
                    selection = TextRange(spokenText.length)
                )
                submitSearchQuery(spokenText)
                isSearchExpanded = true
                dismissKeyboard()
            }
        }
    }

    val launchVoiceSearch: () -> Unit = {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Search YouTube videos or channels...")
            }
            speechRecognizerLauncher.launch(intent)
        } catch (e: Exception) {
            android.widget.Toast.makeText(context, "Voice recognition not available on this device", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    val subscribedChannelsList = if (subscribedCreators.isNotEmpty()) subscribedCreators else com.example.data.model.UserProfileData.subscribedChannels

    // Reset scroll to top on category or channel change
    LaunchedEffect(selectedCategory, selectedSubscribedChannel) {
        gridState.scrollToItem(0)
    }

    LaunchedEffect(isSearchExpanded) {
        if (isSearchExpanded) {
            showSearchHistory = true
            focusRequester.requestFocus()
        } else {
            showSearchHistory = false
        }
    }

    Scaffold(
        topBar = {
            if (isSearchExpanded) {
                HomeSearchTopBar(
                    searchTextFieldValue = searchTextFieldValue,
                    onSearchTextFieldValueChange = { newVal ->
                        searchTextFieldValue = newVal
                        if (isSearchExpanded) showSearchHistory = true
                    },
                    searchQuery = searchQuery,
                    onSearchQueryChanged = { q ->
                        showSearchHistory = false
                        submitSearchQuery(q)
                    },
                    onSearchExpandedChange = { expanded ->
                        isSearchExpanded = expanded
                        showSearchHistory = expanded
                    },
                    dismissKeyboard = dismissKeyboard,
                    launchVoiceSearch = launchVoiceSearch,
                    focusRequester = focusRequester,
                    isSortFiltersPanelVisible = isSortFiltersPanelVisible,
                    hasActiveFilter = hasActiveFilter,
                    onToggleFilterPanelInSearch = { isFilterPanelCollapsedInSearch = !isFilterPanelCollapsedInSearch },
                    onToggleFilterBar = { showFilterBar = !showFilterBar },
                    onVideoClick = onVideoClick
                )
            } else {
                HomeMainTopBar(
                    strings = strings,
                    coroutineScope = coroutineScope,
                    gridState = gridState,
                    selectedCategory = selectedCategory,
                    selectedTimeFilter = selectedTimeFilter,
                    selectedSubscribedChannel = selectedSubscribedChannel,
                    subscribedCreators = subscribedCreators,
                    subscribedChannelsList = subscribedChannelsList,
                    categories = categories,
                    showSubscribedChannelsMenu = showSubscribedChannelsMenu,
                    onShowSubscribedChannelsMenuChange = { showSubscribedChannelsMenu = it },
                    searchQuery = searchQuery,
                    searchTextFieldValue = searchTextFieldValue,
                    onSearchTextFieldValueChange = { searchTextFieldValue = it },
                    isSortFiltersPanelVisible = isSortFiltersPanelVisible,
                    hasActiveFilter = hasActiveFilter,
                    activeSortDisplayLabel = activeSortDisplayLabel,
                    googleAccount = googleAccount,
                    onCategorySelected = onCategorySelected,
                    onTimeFilterSelected = onTimeFilterSelected,
                    onDurationFilterSelected = onDurationFilterSelected,
                    onTypeFilterSelected = onTypeFilterSelected,
                    onSubscribedChannelSelected = onSubscribedChannelSelected,
                    onSearchQueryChanged = onSearchQueryChanged,
                    onRefreshFeed = onRefreshFeed,
                    onApplySortOption = applySortOption,
                    onExpandSearch = { isSearchExpanded = true },
                    onToggleFilterPanelInSearch = { isFilterPanelCollapsedInSearch = !isFilterPanelCollapsedInSearch },
                    onToggleFilterBar = { showFilterBar = !showFilterBar },
                    onShowFilterBar = { showFilterBar = true },
                    launchVoiceSearch = launchVoiceSearch,
                    onOpenOtaUpdates = onOpenOtaUpdates,
                    onOpenGoogleAuth = onOpenGoogleAuth,
                    onOpenSettings = onOpenSettings,
                    onOpenManageTopicsAndCreators = onOpenManageTopicsAndCreators,
                    onOpenAddVideoDialog = onOpenAddVideoDialog,
                    onShowAddChannelDialog = { showAddChannelDialog = true },
                    onShowLanguageDialog = { showLanguageDialog = true },
                    dismissKeyboard = dismissKeyboard
                )
            }
        }
    ) { paddingValues ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            val showHistoryPanel = isSearchExpanded && (
                showSearchHistory ||
                searchTextFieldValue.text.isBlank() ||
                searchQuery.isBlank()
            )
            if (showHistoryPanel) {
                val filteredHistory = remember(recentSearches, searchTextFieldValue.text) {
                    val typed = searchTextFieldValue.text.trim()
                    if (typed.isEmpty()) recentSearches
                    else recentSearches.filter { it.contains(typed, ignoreCase = true) }
                }
                HomeSearchHistoryPanel(
                    queries = filteredHistory,
                    onSelectQuery = { selected ->
                        if (selectedSubscribedChannel.isNotBlank()) {
                            onSubscribedChannelSelected("")
                        }
                        showSearchHistory = false
                        searchTextFieldValue = TextFieldValue(
                            text = selected,
                            selection = TextRange(selected.length)
                        )
                        submitSearchQuery(selected)
                        dismissKeyboard()
                    },
                    onRemoveQuery = { toRemove ->
                        recentSearches = com.example.data.SearchHistoryStore.removeQuery(context, toRemove)
                    },
                    onClearAll = {
                        recentSearches = com.example.data.SearchHistoryStore.clear(context)
                    }
                )
            }
            HomeFilterBar(
                searchQuery = searchQuery,
                selectedCategory = selectedCategory,
                isSortFiltersPanelVisible = isSortFiltersPanelVisible,
                selectedSortOption = searchSortOption,
                normalizedSort = normalizedSort,
                selectedDurationFilter = selectedDurationFilter,
                selectedTimeFilter = selectedTimeFilter,
                selectedTypeFilter = selectedTypeFilter,
                hasActiveFilter = hasActiveFilter,
                onVideoClick = onVideoClick,
                onApplySortOption = applySortOption,
                onCategorySelected = onCategorySelected,
                onDurationFilterSelected = onDurationFilterSelected,
                onTimeFilterSelected = onTimeFilterSelected,
                onTypeFilterSelected = onTypeFilterSelected,
                onResetAllSortAndFilters = resetAllSortAndFilters,
                onCloseFilterPanel = { isFilterPanelCollapsedInSearch = true },
                onHideFilterBar = { showFilterBar = false },
                dismissKeyboard = dismissKeyboard
            )
            val extractedVideoId = remember(searchQuery) {
                if (com.example.util.YouTubeUtils.isExplicitYouTubeUrl(searchQuery)) {
                    com.example.util.YouTubeUtils.extractVideoId(searchQuery)
                } else null
            }
            val feedResult = rememberHomeFeedFilterResult(
                searchQuery = searchQuery,
                extractedVideoId = extractedVideoId,
                liveSearchResults = liveSearchResults,
                shortsQueue = shortsQueue,
                selectedCategory = selectedCategory,
                categoryVideos = categoryVideos,
                videos = videos,
                watchLaterVideos = watchLaterVideos,
                historyVideos = historyVideos,
                watchedVideoIds = watchedVideoIds,
                dislikedVideoIds = dislikedVideoIds,
                mutedChannels = mutedChannels,
                selectedSubscribedChannel = selectedSubscribedChannel,
                subscribedChannelsList = subscribedChannelsList,
                selectedTimeFilter = selectedTimeFilter,
                selectedDurationFilter = selectedDurationFilter,
                selectedTypeFilter = selectedTypeFilter,
                normalizedSort = normalizedSort,
                algorithmSettings = algorithmSettings
            )
            HomeFeedGrid(
                feedResult = feedResult,
                searchQuery = searchQuery,
                selectedCategory = selectedCategory,
                selectedTypeFilter = selectedTypeFilter,
                selectedSubscribedChannel = selectedSubscribedChannel,
                hasActiveFilter = hasActiveFilter,
                shortsQueue = shortsQueue,
                videos = videos,
                historyVideos = historyVideos,
                algorithmSettings = algorithmSettings,
                gridState = gridState,
                coroutineScope = coroutineScope,
                categories = categories,
                onLoadMore = onLoadMore,
                isLoadingMore = isLoadingMore,
                hasMoreResults = hasMoreResults,
                onRefreshFeed = onRefreshFeed,
                onRefreshSubscribedChannel = onRefreshSubscribedChannel,
                onSubscribedChannelSelected = onSubscribedChannelSelected,
                onCategorySelected = onCategorySelected,
                resetAllSortAndFilters = resetAllSortAndFilters,
                onOpenAddVideoDialog = onOpenAddVideoDialog,
                onVideoClick = onVideoClick,
                onShortClick = onShortClick,
                onFavoriteToggle = onFavoriteToggle,
                onWatchLaterToggle = onWatchLaterToggle,
                onSaveToSubjectClick = { videoToSaveToSubject = it },
                onNotInterested = onNotInterested,
                onMuteChannel = onMuteChannel,
                onDeleteVideo = onDeleteVideo,
                dismissKeyboard = dismissKeyboard
            )
        }
        if (videoToSaveToSubject != null) {
            com.example.ui.components.SaveToSubjectDialog(
                video = videoToSaveToSubject!!,
                categories = categories,
                onDismiss = { videoToSaveToSubject = null },
                onSaveToSubject = { subject ->
                    onSaveToSubject(videoToSaveToSubject!!, subject)
                    videoToSaveToSubject = null
                },
                onSaveWithTitle = { subject, updatedTitle ->
                    val updated = videoToSaveToSubject!!.copy(title = updatedTitle, category = subject)
                    onSaveToSubject(updated, subject)
                    videoToSaveToSubject = null
                }
            )
        }

        if (showAddChannelDialog) {
            var newChannelInput by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { showAddChannelDialog = false },
                title = { Text("Subscribe to New Channel", fontWeight = FontWeight.Bold) },
                text = {
                    OutlinedTextField(
                        value = newChannelInput,
                        onValueChange = { newChannelInput = it },
                        label = { Text("Channel Name") },
                        placeholder = { Text("e.g. Marques Brownlee, Lex Fridman") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val trimmed = newChannelInput.trim()
                            if (trimmed.isNotBlank()) {
                                com.example.data.model.UserProfileData.addSubscribedChannel(trimmed)
                                onSubscribedChannelSelected(trimmed)
                                showAddChannelDialog = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = YouTubeRed)
                    ) {
                        Text("Subscribe")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showAddChannelDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showLanguageDialog) {
            com.example.ui.components.LanguageSelectionDialog(
                onDismiss = { showLanguageDialog = false }
            )
        }
    }
}
