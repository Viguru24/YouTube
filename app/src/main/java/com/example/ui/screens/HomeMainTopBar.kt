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

import androidx.compose.foundation.lazy.grid.LazyGridState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeMainTopBar(
    strings: com.example.util.AppStrings,
    coroutineScope: CoroutineScope,
    gridState: LazyGridState,
    selectedCategory: String,
    selectedTimeFilter: String,
    selectedSubscribedChannel: String,
    subscribedCreators: List<String>,
    subscribedChannelsList: List<String>,
    categories: List<com.example.data.model.PlaylistCategoryEntity>,
    showSubscribedChannelsMenu: Boolean,
    onShowSubscribedChannelsMenuChange: (Boolean) -> Unit,
    searchQuery: String,
    searchTextFieldValue: TextFieldValue,
    onSearchTextFieldValueChange: (TextFieldValue) -> Unit,
    isSortFiltersPanelVisible: Boolean,
    hasActiveFilter: Boolean,
    activeSortDisplayLabel: String,
    googleAccount: com.example.data.model.GoogleAccount,
    onCategorySelected: (String) -> Unit,
    onTimeFilterSelected: (String) -> Unit,
    onDurationFilterSelected: (String) -> Unit,
    onTypeFilterSelected: (String) -> Unit,
    onSubscribedChannelSelected: (String) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onRefreshFeed: () -> Unit,
    onApplySortOption: (String) -> Unit,
    onExpandSearch: () -> Unit,
    onToggleFilterPanelInSearch: () -> Unit,
    onToggleFilterBar: () -> Unit,
    onShowFilterBar: () -> Unit,
    launchVoiceSearch: () -> Unit,
    onOpenOtaUpdates: () -> Unit,
    onOpenGoogleAuth: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenManageTopicsAndCreators: (Int) -> Unit,
    onOpenAddVideoDialog: () -> Unit,
    onShowAddChannelDialog: () -> Unit,
    onShowLanguageDialog: () -> Unit,
    dismissKeyboard: () -> Unit
) {
    var showProfileMenu by remember { mutableStateOf(false) }
    val currentLang = com.example.util.LocalAppLanguage.current
                TopAppBar(
                    windowInsets = WindowInsets.statusBars,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Big round orange/red play button on the left without any text
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(YouTubeRed)
                                    .clickable {
                                        dismissKeyboard()
                                        coroutineScope.launch {
                                            gridState.scrollToItem(0)
                                        }
                                        onApplySortOption("Latest")
                                        onTimeFilterSelected("Any Time")
                                        onDurationFilterSelected("Any Duration")
                                        onTypeFilterSelected("All")
                                        onCategorySelected("⚡ Latest")
                                        onSearchQueryChanged("")
                                        onSubscribedChannelSelected("")
                                        onRefreshFeed()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = "Home",
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(6.dp))
                            HomeRecencyAndChannelMenus(
                                strings = strings,
                                selectedCategory = selectedCategory,
                                selectedTimeFilter = selectedTimeFilter,
                                selectedSubscribedChannel = selectedSubscribedChannel,
                                subscribedCreators = subscribedCreators,
                                subscribedChannelsList = subscribedChannelsList,
                                categories = categories,
                                showSubscribedChannelsMenu = showSubscribedChannelsMenu,
                                onShowSubscribedChannelsMenuChange = onShowSubscribedChannelsMenuChange,
                                onClearSearchTextField = {
                                    onSearchTextFieldValueChange(TextFieldValue("", selection = TextRange.Zero))
                                },
                                onCategorySelected = onCategorySelected,
                                onTimeFilterSelected = onTimeFilterSelected,
                                onSubscribedChannelSelected = onSubscribedChannelSelected,
                                onSearchQueryChanged = onSearchQueryChanged,
                                onRefreshFeed = onRefreshFeed,
                                onApplySortOption = onApplySortOption,
                                onShowAddChannelDialog = onShowAddChannelDialog,
                                onOpenManageTopicsAndCreators = onOpenManageTopicsAndCreators,
                                dismissKeyboard = dismissKeyboard
                            )
                        }
                    },
                    actions = {
                        // 1. Search 🔍
                        IconButton(
                            onClick = {
                                onExpandSearch()
                                if (selectedSubscribedChannel.isNotBlank()) {
                                    onSubscribedChannelSelected("")
                                }
                                onSearchTextFieldValueChange(
                                    searchTextFieldValue.copy(selection = TextRange(searchTextFieldValue.text.length))
                                )
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(imageVector = Icons.Outlined.Search, contentDescription = "Search")
                        }

                        // 1.3 Filters & Sort (YouTube Tune button)
                        IconButton(
                            onClick = { onToggleFilterBar() },
                            modifier = Modifier.size(40.dp).testTag("top_filter_toggle_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = "Sort & Filters",
                                tint = if (isSortFiltersPanelVisible || hasActiveFilter) YouTubeRed else MaterialTheme.colorScheme.onSurface
                            )
                        }

                        // 1.5 Voice Search 🎙️
                        IconButton(
                            onClick = launchVoiceSearch,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(imageVector = Icons.Filled.Mic, contentDescription = "Voice Search", tint = MaterialTheme.colorScheme.onSurface)
                        }

                        // 1.8 Check for Updates Button 🚀
                        IconButton(
                            onClick = onOpenOtaUpdates,
                            modifier = Modifier.size(40.dp).testTag("top_ota_update_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.RocketLaunch,
                                contentDescription = "Check for Updates",
                                tint = YouTubeRed
                            )
                        }

                        // 2. Profile Button (Opens Quick Menu: Account, Settings, Language, Sort, Manage)
                        Box {
                            IconButton(
                                onClick = { showProfileMenu = true },
                                modifier = Modifier.testTag("top_ls_gear_btn")
                            ) {
                                Box(contentAlignment = Alignment.BottomEnd) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (googleAccount.isSignedIn) YouTubeRed else MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            if (googleAccount.isSignedIn) {
                                                if (googleAccount.avatarUrl.isNotBlank() && !googleAccount.avatarUrl.contains("no-rj") && !googleAccount.avatarUrl.contains("s88-c")) {
                                                    AsyncImage(
                                                        model = googleAccount.avatarUrl,
                                                        contentDescription = "Profile",
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .clip(CircleShape),
                                                        contentScale = ContentScale.Crop
                                                    )
                                                } else {
                                                    Text(
                                                        text = googleAccount.avatarInitials.ifBlank { "LO" },
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 13.sp
                                                    )
                                                }
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Filled.Person,
                                                    contentDescription = "Guest",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            DropdownMenu(
                                expanded = showProfileMenu,
                                onDismissRequest = { showProfileMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (googleAccount.isSignedIn) "👤 Profile: ${googleAccount.name.ifBlank { "Account" }} (🟢 Connected)" else "🔴 Sign In to YouTube (Connect Account)",
                                            fontWeight = FontWeight.Bold,
                                            color = if (googleAccount.isSignedIn) MaterialTheme.colorScheme.onSurface else YouTubeRed
                                        )
                                    },
                                    onClick = {
                                        showProfileMenu = false
                                        onOpenGoogleAuth()
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Filled.RocketLaunch,
                                                contentDescription = null,
                                                tint = YouTubeRed,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "🚀 Check for Updates",
                                                fontWeight = FontWeight.Bold,
                                                color = YouTubeRed
                                            )
                                        }
                                    },
                                    onClick = {
                                        showProfileMenu = false
                                        onOpenOtaUpdates()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("🌐 ${strings.appLanguageTitle} (${currentLang.flagEmoji} ${currentLang.nativeName})", fontWeight = FontWeight.SemiBold) },
                                    onClick = {
                                        showProfileMenu = false
                                        onShowLanguageDialog()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("⚙️ ${strings.settingsTitle}", fontWeight = FontWeight.SemiBold) },
                                    onClick = {
                                        showProfileMenu = false
                                        onOpenSettings()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("➕ ${strings.addVideoUrl}") },
                                    onClick = {
                                        showProfileMenu = false
                                        onOpenAddVideoDialog()
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (hasActiveFilter) "🎛️ Filters (Active)" else "🎛️ Filters",
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    onClick = {
                                        showProfileMenu = false
                                        onShowFilterBar()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("🏷️ ${strings.manageTopicsCreators}") },
                                    onClick = {
                                        showProfileMenu = false
                                        onOpenManageTopicsAndCreators(0)
                                    }
                                )
                            }
                        }
                    }
                )
}
