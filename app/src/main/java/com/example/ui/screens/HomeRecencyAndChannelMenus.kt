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
                            // Persistent Recency / Category Selector Button (Always on Top-Left, Defaults to Latest)
                            var showRecencyMenu by remember { mutableStateOf(false) }
                            val isFavActive = selectedCategory.contains("Favorite", ignoreCase = true) || selectedCategory.contains("Star", ignoreCase = true)
                            val isWlActive = selectedCategory.contains("Watch Later", ignoreCase = true)
                            val isHourActive = !isFavActive && !isWlActive && (selectedTimeFilter.equals("Last Hour", ignoreCase = true) || selectedCategory.contains("hour", ignoreCase = true))
                            val is24hActive = !isFavActive && !isWlActive && !isHourActive && (selectedTimeFilter.equals("Today", ignoreCase = true) || selectedCategory.contains("24h", ignoreCase = true) || selectedCategory.contains("Last 24", ignoreCase = true))
                            val isWeekActive = !isFavActive && !isWlActive && (selectedTimeFilter.equals("This Week", ignoreCase = true) || selectedCategory.contains("week", ignoreCase = true))
                            val isMonthActive = !isFavActive && !isWlActive && (selectedTimeFilter.equals("This Month", ignoreCase = true) || selectedCategory.contains("month", ignoreCase = true))
                            val isYearActive = !isFavActive && !isWlActive && selectedTimeFilter.equals("This Year", ignoreCase = true)
                            val isLatestActive = !isFavActive && !isWlActive && !is24hActive && !isHourActive && !isWeekActive && !isMonthActive && !isYearActive && (selectedCategory.contains("Latest", ignoreCase = true) || selectedCategory == "All")

                            val recencyLabel = when {
                                isFavActive -> "⭐ Star"
                                isWlActive -> "⏰ Later"
                                isHourActive -> "1h"
                                is24hActive -> "24h"
                                isWeekActive -> "Week"
                                isMonthActive -> "Month"
                                isYearActive -> "Year"
                                selectedCategory.equals("All", ignoreCase = true) -> "All"
                                !isLatestActive && selectedCategory.isNotBlank() -> selectedCategory
                                else -> "Latest"
                            }

                            val selectTimeRangeFromMenu: (String) -> Unit = { timeOption ->
                                showRecencyMenu = false
                                dismissKeyboard()
                                onTimeFilterSelected(timeOption)
                                if (!selectedCategory.contains("Latest", ignoreCase = true) && !selectedCategory.equals("All", ignoreCase = true)) {
                                    onCategorySelected("⚡ Latest")
                                }
                                if (selectedSubscribedChannel.isNotBlank()) {
                                    onSubscribedChannelSelected("")
                                }
                            }

                            Box {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF333333)),
                                    modifier = Modifier
                                        .height(34.dp)
                                        .clip(RoundedCornerShape(20.dp))
                                        .clickable { showRecencyMenu = true }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 8.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (is24hActive || isHourActive || isWeekActive || isMonthActive || isYearActive) Icons.Filled.AccessTime else Icons.Filled.FlashOn,
                                            contentDescription = "Time Filter",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(
                                            text = recencyLabel,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Icon(
                                            imageVector = Icons.Filled.ArrowDropDown,
                                            contentDescription = "Select Time",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                DropdownMenu(
                                    expanded = showRecencyMenu,
                                    onDismissRequest = { showRecencyMenu = false },
                                    modifier = Modifier.heightIn(max = 420.dp).widthIn(min = 200.dp)
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("⚡ Latest (Default)", fontWeight = if (isLatestActive && selectedCategory != "All") FontWeight.Bold else FontWeight.Normal, color = if (isLatestActive && selectedCategory != "All") YouTubeRed else MaterialTheme.colorScheme.onSurface) },
                                        onClick = {
                                            showRecencyMenu = false
                                            dismissKeyboard()
                                            onTimeFilterSelected("Any Time")
                                            onCategorySelected("⚡ Latest")
                                            if (selectedSubscribedChannel.isNotBlank()) {
                                                onSubscribedChannelSelected("")
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("⏳ Last Hour", fontWeight = if (isHourActive) FontWeight.Bold else FontWeight.Normal, color = if (isHourActive) YouTubeRed else MaterialTheme.colorScheme.onSurface) },
                                        onClick = { selectTimeRangeFromMenu("Last Hour") }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("⏰ Today (Last 24h)", fontWeight = if (is24hActive) FontWeight.Bold else FontWeight.Normal, color = if (is24hActive) YouTubeRed else MaterialTheme.colorScheme.onSurface) },
                                        onClick = { selectTimeRangeFromMenu("Today") }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("📅 This Week", fontWeight = if (isWeekActive) FontWeight.Bold else FontWeight.Normal, color = if (isWeekActive) YouTubeRed else MaterialTheme.colorScheme.onSurface) },
                                        onClick = { selectTimeRangeFromMenu("This Week") }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("🗓️ This Month", fontWeight = if (isMonthActive) FontWeight.Bold else FontWeight.Normal, color = if (isMonthActive) YouTubeRed else MaterialTheme.colorScheme.onSurface) },
                                        onClick = { selectTimeRangeFromMenu("This Month") }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("📆 This Year", fontWeight = if (isYearActive) FontWeight.Bold else FontWeight.Normal, color = if (isYearActive) YouTubeRed else MaterialTheme.colorScheme.onSurface) },
                                        onClick = { selectTimeRangeFromMenu("This Year") }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("⭐ All Feed Videos", fontWeight = if (selectedCategory == "All" && selectedTimeFilter == "Any Time") FontWeight.Bold else FontWeight.Normal, color = if (selectedCategory == "All" && selectedTimeFilter == "Any Time") YouTubeRed else MaterialTheme.colorScheme.onSurface) },
                                        onClick = {
                                            showRecencyMenu = false
                                            dismissKeyboard()
                                            onTimeFilterSelected("Any Time")
                                            onCategorySelected("All")
                                            if (selectedSubscribedChannel.isNotBlank()) {
                                                onSubscribedChannelSelected("")
                                            }
                                        }
                                    )
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text("⭐ Starred / Favorites", fontWeight = if (isFavActive) FontWeight.Bold else FontWeight.Normal, color = if (isFavActive) YouTubeRed else MaterialTheme.colorScheme.onSurface) },
                                        onClick = {
                                            showRecencyMenu = false
                                            dismissKeyboard()
                                            onCategorySelected("⭐ Favorites")
                                            if (selectedSubscribedChannel.isNotBlank()) {
                                                onSubscribedChannelSelected("")
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("⏰ Watch Later", fontWeight = if (isWlActive) FontWeight.Bold else FontWeight.Normal, color = if (isWlActive) YouTubeRed else MaterialTheme.colorScheme.onSurface) },
                                        onClick = {
                                            showRecencyMenu = false
                                            dismissKeyboard()
                                            onCategorySelected("⏰ Watch Later")
                                            if (selectedSubscribedChannel.isNotBlank()) {
                                                onSubscribedChannelSelected("")
                                            }
                                        }
                                    )

                                    val topicCategories = categories.map { it.name }.filter { name ->
                                        !name.equals("All", ignoreCase = true) &&
                                        !name.contains("Latest", ignoreCase = true) &&
                                        !name.contains("24h", ignoreCase = true) &&
                                        !name.contains("Last 24", ignoreCase = true)
                                    }

                                    if (topicCategories.isNotEmpty()) {
                                        HorizontalDivider()
                                        topicCategories.forEach { topic ->
                                            val isCurrent = selectedCategory.equals(topic, ignoreCase = true)
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = "🏷️ $topic",
                                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                                        color = if (isCurrent) YouTubeRed else MaterialTheme.colorScheme.onSurface,
                                                        fontSize = 13.sp
                                                    )
                                                },
                                                onClick = {
                                                    showRecencyMenu = false
                                                    dismissKeyboard()
                                                    onCategorySelected(topic)
                                                    if (selectedSubscribedChannel.isNotBlank()) {
                                                        onSubscribedChannelSelected("")
                                                    }
                                                }
                                            )
                                        }
                                    }

                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text("⚙️ ${strings.manageTopicsCreators}", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp) },
                                        onClick = {
                                            showRecencyMenu = false
                                            onOpenManageTopicsAndCreators(1)
                                        }
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(6.dp))

                            // Subscribed Channels Pull-Down Menu Button (Right next to the Recency Button)
                            Box {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = if (selectedSubscribedChannel.isNotBlank()) YouTubeRed.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        if (selectedSubscribedChannel.isNotBlank()) YouTubeRed else Color(0xFF333333)
                                    ),
                                    modifier = Modifier
                                        .height(34.dp)
                                        .clip(RoundedCornerShape(20.dp))
                                        .clickable { onShowSubscribedChannelsMenuChange(true) }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Subscriptions,
                                            contentDescription = "Subscriptions",
                                            tint = if (selectedSubscribedChannel.isNotBlank()) YouTubeRed else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (selectedSubscribedChannel.isNotBlank()) selectedSubscribedChannel else strings.subscribed,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (selectedSubscribedChannel.isNotBlank()) YouTubeRed else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Icon(
                                            imageVector = Icons.Filled.ArrowDropDown,
                                            contentDescription = "Open Subscriptions",
                                            tint = if (selectedSubscribedChannel.isNotBlank()) YouTubeRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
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
