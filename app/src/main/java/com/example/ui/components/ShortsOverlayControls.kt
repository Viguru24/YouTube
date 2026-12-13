package com.example.ui.components

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import com.example.ui.theme.YouTubeRed
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.data.remote.YouTubeStreamExtractor
import com.example.service.MediaPlaybackService
import com.example.ui.theme.GoldStar
import com.example.ui.theme.YouTubeRed
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

import android.content.Context
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import kotlinx.coroutines.CoroutineScope

@Composable
internal fun BoxScope.ShortsOverlayControls(
    state: ShortsPlayerState,
    context: Context,
    videoId: String,
    videoTitle: String,
    channelName: String,
    viewCountText: String,
    publishedTimeText: String,
    isInPipMode: Boolean,
    isFavorite: Boolean,
    isWatchLater: Boolean,
    isDisliked: Boolean,
    exoPlayer: ExoPlayer,
    onBackClick: () -> Unit,
    onEnterPip: () -> Unit,
    onThumbsUp: () -> Unit,
    onThumbsDown: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onWatchLaterToggle: () -> Unit,
    onNextShort: () -> Unit
) {
        // 2. Loading Overlay (Fades out cleanly when stream is ready)
        AnimatedVisibility(
            visible = state.isLoading,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = YouTubeRed, strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Loading Short...", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (!isInPipMode) {
            // 3. Top Controls Row: Back arrow + PiP + Debug toggle
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 10.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBackClick,
                    modifier = Modifier
                        .size(42.dp)
                        .background(Color.Black.copy(alpha = 0.3f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                // Debug console toggle button
                IconButton(
                    onClick = { state.showDebugConsole = !state.showDebugConsole },
                    modifier = Modifier
                        .size(36.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Filled.BugReport,
                        contentDescription = "Debug",
                        tint = if (state.showDebugConsole) YouTubeRed else Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Debug Console Overlay Panel
        if (state.showDebugConsole) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(top = 56.dp, start = 10.dp, end = 10.dp)
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .background(Color.Black.copy(alpha = 0.88f), RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                androidx.compose.foundation.lazy.LazyColumn {
                    if (state.logs.isEmpty()) {
                        item {
                            Text("No state.logs yet. Open a Short to see extraction status.", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                    items(state.logs.size) { i ->
                        val line = state.logs[i]
                        val color = when {
                            line.contains("✅") -> Color(0xFF4CAF50)
                            line.contains("❌") -> Color(0xFFEF5350)
                            line.contains("⚠️") -> Color(0xFFFFB300)
                            else -> Color.White.copy(alpha = 0.8f)
                        }
                        Text(text = line, color = color, fontSize = 10.sp, lineHeight = 13.sp,
                            modifier = Modifier.padding(vertical = 1.dp))
                    }
                }
            }
        }

        // Real-Time Closed Caption (CC) Subtitle Overlay for Shorts
        if (state.captionsEnabled && !state.activeCaptionText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 90.dp, start = 16.dp, end = 72.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.85f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = state.activeCaptionText!!,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    lineHeight = 17.sp
                )
            }
        }

        if (!isInPipMode) {
            // 4. Bottom-Left Details Text & Interactive Timeline Scrubber
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(0.74f)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 28.dp, start = 14.dp, end = 10.dp)
            ) {
                Text(
                    text = channelName,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = videoTitle,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    color = Color.White.copy(alpha = 0.9f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val shortsMeta = listOfNotNull(
                    com.example.util.YouTubeUtils.formatViewCountText(viewCountText).takeIf { it.isNotBlank() },
                    publishedTimeText.takeIf { it.isNotBlank() }
                ).joinToString(" • ")
                if (shortsMeta.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = shortsMeta,
                        fontSize = 11.sp,
                        color = Color.White.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Interactive YouTube Red scrubber with clear visibility
            val activePosMs = if (state.isScrubbing) state.scrubPositionMs.toLong() else state.currentPositionMs
            val durMs = if (state.totalDurationMs > 0) state.totalDurationMs else 1L
            Slider(
                value = activePosMs.toFloat().coerceIn(0f, durMs.toFloat()),
                onValueChange = { v ->
                    state.isScrubbing = true
                    state.scrubPositionMs = v
                },
                onValueChangeFinished = {
                    state.isScrubbing = false
                    if (state.useWebPlayerFallback) {
                        val sec = state.scrubPositionMs / 1000f
                        state.webViewRef?.evaluateJavascript("(function(){ var v=document.querySelector('video'); if(v){ if(!isFinite(v.duration) || v.duration <= 0 || $sec < v.duration - 0.5) window.__vixzEnded=false; v.currentTime=$sec; } })();", null)
                    } else {
                        exoPlayer.seekTo(state.scrubPositionMs.toLong())
                    }
                },
                valueRange = 0f..durMs.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = YouTubeRed,
                    activeTrackColor = YouTubeRed,
                    inactiveTrackColor = Color.White.copy(alpha = 0.35f),
                    disabledThumbColor = Color.Transparent,
                    disabledActiveTrackColor = Color.Transparent
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 4.dp, start = 6.dp, end = 6.dp)
                    .height(20.dp)
            )

            // 5. Right-Side Action Controls: Like, Dislike, Resolution Selector & Watch Later
            var localIsFavorite by remember(videoId, isFavorite) { mutableStateOf(isFavorite) }
            var localIsDisliked by remember(videoId, isDisliked) { mutableStateOf(isDisliked) }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 28.dp, end = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1. Thumbs Up (Like) Button
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = {
                            localIsFavorite = !localIsFavorite
                            if (localIsFavorite) localIsDisliked = false
                            onThumbsUp()
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(
                            imageVector = if (localIsFavorite) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                            contentDescription = "Like",
                            tint = if (localIsFavorite) YouTubeRed else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text("Like", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Medium)
                }

                // 2. Thumbs Down (Dislike) Button
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = {
                            localIsDisliked = !localIsDisliked
                            if (localIsDisliked) localIsFavorite = false
                            onThumbsDown()
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(
                            imageVector = if (localIsDisliked) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                            contentDescription = "Dislike",
                            tint = if (localIsDisliked) YouTubeRed else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text("Dislike", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Medium)
                }

                // 3. Star / Favorite Button
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = {
                            localIsFavorite = !localIsFavorite
                            onFavoriteToggle()
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(
                            imageVector = if (localIsFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription = "Star",
                            tint = if (localIsFavorite) Color(0xFFFFD700) else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text("Star", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Medium)
                }

                // 4. Closed Captions (CC) Subtitles Button
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = {
                            val next = !state.captionsEnabled
                            state.captionsEnabled = next
                            android.widget.Toast.makeText(
                                context,
                                if (next) "Subtitles (CC) Enabled 💬" else "Subtitles (CC) Turned Off",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ClosedCaption,
                            contentDescription = "Subtitles",
                            tint = if (state.captionsEnabled) YouTubeRed else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text("CC", color = if (state.captionsEnabled) YouTubeRed else Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }

                // 4. HD Quality Selector Badge Button
                Surface(
                    shape = CircleShape,
                    onClick = { state.showQualityDialog = true },
                    color = Color.Black.copy(alpha = 0.45f),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (state.selectedQuality == "Auto") "HD" else state.selectedQuality.replace("p", ""),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }

                // 5. Watch Later Toggle
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = onWatchLaterToggle,
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(
                            imageVector = if (isWatchLater) Icons.Filled.WatchLater else Icons.Outlined.WatchLater,
                            contentDescription = "Watch Later",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text("Later", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Medium)
                }

                // 6. Share Short ↗️
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = {
                            val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_SUBJECT, videoTitle)
                                putExtra(android.content.Intent.EXTRA_TEXT, "$videoTitle\nhttps://youtube.com/shorts/$videoId")
                            }
                            context.startActivity(android.content.Intent.createChooser(shareIntent, "Share Short"))
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = "Share",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text("Share", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
}
