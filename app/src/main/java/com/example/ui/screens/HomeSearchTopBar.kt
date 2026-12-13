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

import androidx.compose.foundation.lazy.grid.LazyGridState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeSearchTopBar(
    searchTextFieldValue: TextFieldValue,
    onSearchTextFieldValueChange: (TextFieldValue) -> Unit,
    searchQuery: String,
    onSearchQueryChanged: (String) -> Unit,
    onSearchExpandedChange: (Boolean) -> Unit,
    dismissKeyboard: () -> Unit,
    launchVoiceSearch: () -> Unit,
    focusRequester: FocusRequester,
    isSortFiltersPanelVisible: Boolean,
    hasActiveFilter: Boolean,
    onToggleFilterPanelInSearch: () -> Unit,
    onToggleFilterBar: () -> Unit,
    onVideoClick: (VideoEntity) -> Unit
) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                onSearchTextFieldValueChange(TextFieldValue("", selection = TextRange.Zero))
                                onSearchQueryChanged("")
                                onSearchExpandedChange(false)
                                dismissKeyboard()
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        TextField(
                            value = searchTextFieldValue,
                            onValueChange = { newValue ->
                                onSearchTextFieldValueChange(newValue)
                                if (newValue.text.isEmpty() && searchQuery.isNotEmpty()) {
                                    onSearchQueryChanged("")
                                }
                            },
                            singleLine = true,
                            maxLines = 1,
                            textStyle = TextStyle(
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            placeholder = {
                                Text(
                                    text = "Search videos or channels...",
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            trailingIcon = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(end = 4.dp)
                                ) {
                                    if (searchTextFieldValue.text.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                onSearchQueryChanged(searchTextFieldValue.text)
                                                dismissKeyboard()
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Search,
                                                contentDescription = "Search",
                                                tint = YouTubeRed,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                onSearchTextFieldValueChange(TextFieldValue("", selection = TextRange.Zero))
                                                onSearchQueryChanged("")
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Clear",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = launchVoiceSearch,
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Mic,
                                            contentDescription = "Voice Search",
                                            tint = YouTubeRed,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            },
                            shape = RoundedCornerShape(20.dp),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                disabledIndicatorColor = Color.Transparent,
                                cursorColor = YouTubeRed,
                                selectionColors = androidx.compose.foundation.text.selection.TextSelectionColors(
                                    handleColor = YouTubeRed,
                                    backgroundColor = YouTubeRed.copy(alpha = 0.35f)
                                )
                            ),
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Search
                            ),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    onSearchQueryChanged(searchTextFieldValue.text)
                                    dismissKeyboard()
                                    if (com.example.util.YouTubeUtils.isExplicitYouTubeUrl(searchTextFieldValue.text)) {
                                        val pastedId = com.example.util.YouTubeUtils.extractVideoId(searchTextFieldValue.text)
                                        if (pastedId != null) {
                                            val video = VideoEntity(
                                                youtubeId = pastedId,
                                                title = "YouTube Video",
                                                channelName = "YouTube",
                                                thumbnailUrl = com.example.util.YouTubeUtils.getThumbnailUrl(pastedId),
                                                durationText = "",
                                                category = "YouTube"
                                            )
                                            onVideoClick(video)
                                        }
                                    }
                                },
                                onDone = {
                                    onSearchQueryChanged(searchTextFieldValue.text)
                                    dismissKeyboard()
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .border(
                                    width = 1.dp,
                                    color = YouTubeRed.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(20.dp)
                                )
                                .focusRequester(focusRequester)
                                .testTag("search_text_field")
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                if (searchQuery.isNotEmpty()) {
                                    onToggleFilterPanelInSearch()
                                } else {
                                    onToggleFilterBar()
                                }
                                dismissKeyboard()
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("search_filter_toggle_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = "Sort & Filters",
                                tint = if (isSortFiltersPanelVisible || hasActiveFilter) YouTubeRed else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
}
