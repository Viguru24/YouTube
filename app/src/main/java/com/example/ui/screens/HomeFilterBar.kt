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
internal fun HomeFilterBar(
    searchQuery: String,
    selectedCategory: String,
    isSortFiltersPanelVisible: Boolean,
    selectedSortOption: String,
    normalizedSort: String,
    selectedDurationFilter: String,
    selectedTimeFilter: String,
    selectedTypeFilter: String,
    hasActiveFilter: Boolean,
    onVideoClick: (VideoEntity) -> Unit,
    onApplySortOption: (String) -> Unit,
    onCategorySelected: (String) -> Unit,
    onDurationFilterSelected: (String) -> Unit,
    onTimeFilterSelected: (String) -> Unit,
    onTypeFilterSelected: (String) -> Unit,
    onResetAllSortAndFilters: () -> Unit,
    onCloseFilterPanel: () -> Unit,
    onHideFilterBar: () -> Unit,
    dismissKeyboard: () -> Unit
) {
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
    val isDefaultDuration = selectedDurationFilter.equals("Any Duration", ignoreCase = true) ||
        selectedDurationFilter.equals("Any Length", ignoreCase = true)
    val resetAllSortAndFilters = onResetAllSortAndFilters
            // Direct Link Extraction Bar (Quick Paste Player) - only triggers if search query is an explicit YouTube URL
            val extractedVideoId = remember(searchQuery) {
                if (com.example.util.YouTubeUtils.isExplicitYouTubeUrl(searchQuery)) {
                    com.example.util.YouTubeUtils.extractVideoId(searchQuery)
                } else null
            }
            AnimatedVisibility(visible = extractedVideoId != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clickable {
                            extractedVideoId?.let { id ->
                                onVideoClick(
                                    VideoEntity(
                                        youtubeId = id,
                                        title = "YouTube Video ($id)",
                                        channelName = "YouTube",
                                        thumbnailUrl = com.example.util.YouTubeUtils.getThumbnailUrl(id),
                                        durationText = "",
                                        category = selectedCategory.ifEmpty { "General" }
                                    )
                                )
                            }
                        },
                    colors = CardDefaults.cardColors(containerColor = YouTubeRed),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.PlayCircle,
                                contentDescription = "Play",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Play YouTube Link: $extractedVideoId",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Text(
                                    text = "Tap to launch video in player now",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.8f)
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Filled.ArrowForward,
                            contentDescription = "Go",
                            tint = Color.White
                        )
                    }
                }
            }

            AnimatedVisibility(visible = isSortFiltersPanelVisible) {
                // Exact primary sort tab order:
                // 1st: Latest (default), 2nd: Most Viewed, then Length (Longest, Shortest), then other settings
                val unifiedSortOptions = listOf(
                    "🕒 Latest" to "Latest",
                    "🔥 Most Viewed" to "Most Viewed",
                    "🎬 Longest" to "Longest",
                    "⚡ Shortest" to "Shortest",
                    "⏳ Oldest" to "Oldest",
                    "📈 Top Rated" to "Top Rated",
                    "⭐ Recommended" to "Relevance"
                )

                var showLengthMenu by remember { mutableStateOf(false) }
                var showDateMenu by remember { mutableStateOf(false) }
                var showTypeMenu by remember { mutableStateOf(false) }

                val currentLengthLabel = lengthFilterOptions.firstOrNull { (_, durKey) ->
                    if (durKey == "Any Duration") isDefaultDuration
                    else selectedDurationFilter.equals(durKey, ignoreCase = true)
                }?.first ?: "Any Length"
                val currentTypeLabel = typeFilterOptions.firstOrNull { (_, typKey) ->
                    typKey.equals(selectedTypeFilter, ignoreCase = true)
                }?.first ?: "All"

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF121215),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 2.dp)
                        .testTag("unified_sort_filters_panel")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        // Row 1: Primary Sort Chips + Reset / Close
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LazyRow(
                                contentPadding = PaddingValues(start = 10.dp, end = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                items(unifiedSortOptions) { (label, sortKey) ->
                                    val isSelected = normalizedSort == sortKey
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = {
                                            onApplySortOption(sortKey)
                                            dismissKeyboard()
                                        },
                                        label = {
                                            Text(
                                                text = label,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                fontSize = 11.sp
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = YouTubeRed,
                                            selectedLabelColor = Color.White,
                                            containerColor = Color(0xFF1C1C20),
                                            labelColor = Color(0xFFD4D4D8)
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = Color(0xFF2E2E34),
                                            selectedBorderColor = YouTubeRed,
                                            borderWidth = 1.dp,
                                            selectedBorderWidth = 1.dp
                                        ),
                                        modifier = Modifier
                                            .height(28.dp)
                                            .testTag("search_sort_chip_$sortKey")
                                    )
                                }
                            }
                            if (hasActiveFilter) {
                                Text(
                                    text = "Reset",
                                    fontSize = 11.sp,
                                    color = YouTubeRed,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { resetAllSortAndFilters() }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                        .testTag("reset_sort_filters_btn")
                                )
                            }
                            Text(
                                text = "✕",
                                fontSize = 12.sp,
                                color = Color(0xFFA1A1AA),
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        if (searchQuery.isNotEmpty()) {
                                            onCloseFilterPanel()
                                        } else {
                                            onHideFilterBar()
                                        }
                                        dismissKeyboard()
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        }

                        // Row 2: Compact Dropdown Filter Pills (Length, Upload Date, Type)
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            item {
                                Box {
                                    val isActive = !isDefaultDuration
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isActive) YouTubeRed.copy(alpha = 0.2f) else Color(0xFF18181B),
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            if (isActive) YouTubeRed else Color(0xFF2E2E34)
                                        ),
                                        modifier = Modifier
                                            .height(28.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { showLengthMenu = true }
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        ) {
                                            Text(
                                                text = "⏱️ $currentLengthLabel ▾",
                                                fontSize = 11.sp,
                                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                                color = if (isActive) Color.White else Color(0xFFD4D4D8)
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showLengthMenu,
                                        onDismissRequest = { showLengthMenu = false }
                                    ) {
                                        lengthFilterOptions.forEach { (label, durKey) ->
                                            DropdownMenuItem(
                                                text = { Text(label, fontSize = 13.sp) },
                                                onClick = {
                                                    showLengthMenu = false
                                                    onDurationFilterSelected(durKey)
                                                    dismissKeyboard()
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            item {
                                Box {
                                    val isActive = !selectedTimeFilter.equals("Any Time", ignoreCase = true)
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isActive) YouTubeRed.copy(alpha = 0.2f) else Color(0xFF18181B),
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            if (isActive) YouTubeRed else Color(0xFF2E2E34)
                                        ),
                                        modifier = Modifier
                                            .height(28.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { showDateMenu = true }
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        ) {
                                            Text(
                                                text = "📅 $selectedTimeFilter ▾",
                                                fontSize = 11.sp,
                                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                                color = if (isActive) Color.White else Color(0xFFD4D4D8)
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showDateMenu,
                                        onDismissRequest = { showDateMenu = false }
                                    ) {
                                        timeFilterOptions.forEach { filter ->
                                            DropdownMenuItem(
                                                text = { Text(filter, fontSize = 13.sp) },
                                                onClick = {
                                                    showDateMenu = false
                                                    onTimeFilterSelected(filter)
                                                    if (selectedCategory.contains("24h", ignoreCase = true) ||
                                                        selectedCategory.contains("hour", ignoreCase = true) ||
                                                        selectedCategory.contains("week", ignoreCase = true) ||
                                                        selectedCategory.contains("month", ignoreCase = true)
                                                    ) {
                                                        onCategorySelected("⚡ Latest")
                                                    }
                                                    dismissKeyboard()
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            item {
                                Box {
                                    val isActive = !selectedTypeFilter.equals("All", ignoreCase = true)
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isActive) YouTubeRed.copy(alpha = 0.2f) else Color(0xFF18181B),
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            if (isActive) YouTubeRed else Color(0xFF2E2E34)
                                        ),
                                        modifier = Modifier
                                            .height(28.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { showTypeMenu = true }
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        ) {
                                            Text(
                                                text = "🎞️ $currentTypeLabel ▾",
                                                fontSize = 11.sp,
                                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                                color = if (isActive) Color.White else Color(0xFFD4D4D8)
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showTypeMenu,
                                        onDismissRequest = { showTypeMenu = false }
                                    ) {
                                        typeFilterOptions.forEach { (label, typKey) ->
                                            DropdownMenuItem(
                                                text = { Text(label, fontSize = 13.sp) },
                                                onClick = {
                                                    showTypeMenu = false
                                                    onTypeFilterSelected(typKey)
                                                    dismissKeyboard()
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
}
