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
internal fun RowScope.HomeRecencyAndChannelMenus(
    strings: com.example.util.AppStrings,
    selectedCategory: String,
    selectedTimeFilter: String,
    selectedSubscribedChannel: String,
    subscribedCreators: List<String>,
    subscribedChannelsList: List<String>,
    categories: List<com.example.data.model.PlaylistCategoryEntity>,
    showSubscribedChannelsMenu: Boolean,
    onShowSubscribedChannelsMenuChange: (Boolean) -> Unit,
    onClearSearchTextField: () -> Unit,
    onCategorySelected: (String) -> Unit,
    onTimeFilterSelected: (String) -> Unit,
    onSubscribedChannelSelected: (String) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onRefreshFeed: () -> Unit,
    onApplySortOption: (String) -> Unit,
    onShowAddChannelDialog: () -> Unit,
    onOpenManageTopicsAndCreators: (Int) -> Unit,
    dismissKeyboard: () -> Unit
) {
                            // Subscribed Channels Pull-Down Menu Button (clean circular icon matching the header bar)
                            Box {
                                IconButton(
                                    onClick = { onShowSubscribedChannelsMenuChange(true) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (selectedSubscribedChannel.isNotBlank()) YouTubeRed.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant,
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            if (selectedSubscribedChannel.isNotBlank()) YouTubeRed else Color(0xFF333333)
                                        ),
                                        modifier = Modifier.requiredSize(36.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Filled.Subscriptions,
                                                contentDescription = if (selectedSubscribedChannel.isNotBlank()) selectedSubscribedChannel else strings.subscribed,
                                                tint = if (selectedSubscribedChannel.isNotBlank()) YouTubeRed else MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }

                                DropdownMenu(
                                    expanded = showSubscribedChannelsMenu,
                                    onDismissRequest = { onShowSubscribedChannelsMenuChange(false) },
                                    modifier = Modifier.heightIn(max = 400.dp).widthIn(min = 220.dp)
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("⭐ ${strings.allFeedVideos}", fontWeight = FontWeight.Bold, color = YouTubeRed) },
                                        onClick = {
                                            onShowSubscribedChannelsMenuChange(false)
                                            onSubscribedChannelSelected("")
                                            onCategorySelected("⚡ Latest")
                                            onClearSearchTextField()
                                            onSearchQueryChanged("")
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("⚙️ ${strings.manageCreators} (${subscribedChannelsList.size})", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) },
                                        onClick = {
                                            onShowSubscribedChannelsMenuChange(false)
                                            onOpenManageTopicsAndCreators(0)
                                        }
                                    )
                                    HorizontalDivider()
                                    subscribedChannelsList.forEach { channel ->
                                        val isCurrent = channel.equals(selectedSubscribedChannel, ignoreCase = true)
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = channel,
                                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (isCurrent) YouTubeRed else MaterialTheme.colorScheme.onSurface,
                                                    fontSize = 13.sp
                                                )
                                            },
                                            onClick = {
                                                onShowSubscribedChannelsMenuChange(false)
                                                onSubscribedChannelSelected(channel)
                                            }
                                        )
                                    }
                                }
                            }
                        }
