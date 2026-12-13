package com.example.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.*
import com.example.util.findActivity
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.model.GoogleAccount
import com.example.data.model.VideoEntity
import com.example.data.model.VideoNoteEntity
import com.example.ui.components.YouTubePlayerView
import com.example.ui.theme.GoldStar
import com.example.ui.theme.YouTubeRed

import android.content.Context

@Composable
internal fun PlayerActionRow(
    video: VideoEntity,
    localIsFavorite: Boolean,
    localIsDisliked: Boolean,
    onLocalFavoriteChange: (Boolean) -> Unit,
    onLocalDislikedChange: (Boolean) -> Unit,
    onFavoriteToggle: (VideoEntity) -> Unit,
    handleDislikeAndNext: () -> Unit,
    onOpenAiSummaryModal: () -> Unit,
    onWatchLaterToggle: (VideoEntity) -> Unit,
    onOpenSaveToSubject: () -> Unit,
    isDownloaded: Boolean,
    downloadProgress: Int,
    onDownloadClick: () -> Unit,
    onDeleteDownloadClick: () -> Unit,
    context: Context
) {
                                // Action Buttons Row (Picture-Only Icons: Like | Dislike | AI Chat | Watch Later | Organize | Share | Download)
                                BoxWithConstraints(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                ) {
                                    val actionBtnSize = ((maxWidth - 24.dp) / 7f).coerceIn(28.dp, 36.dp)
                                    val actionIconSize = (actionBtnSize * 0.48f).coerceIn(14.dp, 18.dp)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                    // 1. 👍 Like Button (Picture Only)
                                    Surface(
                                        modifier = Modifier
                                            .size(actionBtnSize)
                                            .clip(CircleShape)
                                            .clickable {
                                                val nextFav = !localIsFavorite
                                                onLocalFavoriteChange(nextFav)
                                                if (nextFav) onLocalDislikedChange(false)
                                                onFavoriteToggle(video)
                                                val msg = if (nextFav) "Liked 👍" else "Unliked"
                                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                                            },
                                        shape = CircleShape,
                                        color = if (localIsFavorite) YouTubeRed.copy(alpha = 0.20f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                        border = if (localIsFavorite) androidx.compose.foundation.BorderStroke(1.dp, YouTubeRed.copy(alpha = 0.6f)) else null
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                            Icon(
                                                imageVector = if (localIsFavorite) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                                                contentDescription = "Like",
                                                tint = if (localIsFavorite) YouTubeRed else MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(actionIconSize)
                                            )
                                        }
                                    }

                                    // 2. 👎 Dislike Button (Picture Only: downvotes & skips to next video)
                                    Surface(
                                        modifier = Modifier
                                            .size(actionBtnSize)
                                            .clip(CircleShape)
                                            .clickable { handleDislikeAndNext() },
                                        shape = CircleShape,
                                        color = if (localIsDisliked) YouTubeRed.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                        border = if (localIsDisliked) androidx.compose.foundation.BorderStroke(1.dp, YouTubeRed.copy(alpha = 0.6f)) else null
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                            Icon(
                                                imageVector = if (localIsDisliked) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                                                contentDescription = "I don't like",
                                                tint = if (localIsDisliked) YouTubeRed else MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(actionIconSize)
                                            )
                                        }
                                    }

                                    // 3. ✨ AI Chat Button (Picture Only)
                                    Surface(
                                        modifier = Modifier
                                            .size(actionBtnSize)
                                            .clip(CircleShape)
                                            .clickable { onOpenAiSummaryModal() },
                                        shape = CircleShape,
                                        color = YouTubeRed.copy(alpha = 0.18f),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, YouTubeRed.copy(alpha = 0.5f))
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                            Icon(
                                                imageVector = Icons.Filled.AutoAwesome,
                                                contentDescription = "AI Chat",
                                                tint = YouTubeRed,
                                                modifier = Modifier.size(actionIconSize)
                                            )
                                        }
                                    }

                                    // 4. Watch Later Button (Picture Only)
                                    Surface(
                                        modifier = Modifier
                                            .size(actionBtnSize)
                                            .clip(CircleShape)
                                            .clickable { onWatchLaterToggle(video) },
                                        shape = CircleShape,
                                        color = if (video.isWatchLater) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                        border = if (video.isWatchLater) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)) else null
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                            Icon(
                                                imageVector = if (video.isWatchLater) Icons.Filled.Bookmark else Icons.Outlined.WatchLater,
                                                contentDescription = "Watch Later",
                                                tint = if (video.isWatchLater) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(actionIconSize)
                                            )
                                        }
                                    }

                                    // 5. Organize Button (Picture Only)
                                    Surface(
                                        modifier = Modifier
                                            .size(actionBtnSize)
                                            .clip(CircleShape)
                                            .clickable { onOpenSaveToSubject() },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                            Icon(
                                                imageVector = Icons.Filled.PlaylistAdd,
                                                contentDescription = "Organize",
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(actionIconSize)
                                            )
                                        }
                                    }

                                    // 6. Share Button (Picture Only)
                                    Surface(
                                        modifier = Modifier
                                            .size(actionBtnSize)
                                            .clip(CircleShape)
                                            .clickable {
                                                val sendIntent = android.content.Intent().apply {
                                                    action = android.content.Intent.ACTION_SEND
                                                    putExtra(android.content.Intent.EXTRA_TEXT, "https://youtu.be/${video.youtubeId}")
                                                    type = "text/plain"
                                                }
                                                val shareIntent = android.content.Intent.createChooser(sendIntent, null)
                                                context.startActivity(shareIntent)
                                            },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                            Icon(
                                                imageVector = Icons.Filled.Share,
                                                contentDescription = "Share",
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(actionIconSize)
                                            )
                                        }
                                    }

                                    // 7. Download Button (Picture Only)
                                    Surface(
                                        modifier = Modifier
                                            .size(actionBtnSize)
                                            .clip(CircleShape)
                                            .clickable {
                                                if (isDownloaded) onDeleteDownloadClick() else onDownloadClick()
                                            },
                                        shape = CircleShape,
                                        color = if (isDownloaded) Color(0xFF4CAF50).copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                        border = if (isDownloaded) androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF4CAF50).copy(alpha = 0.6f)) else null
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                            if (isDownloaded) {
                                                Icon(
                                                    imageVector = Icons.Filled.CheckCircle,
                                                    contentDescription = "Downloaded",
                                                    tint = Color(0xFF4CAF50),
                                                    modifier = Modifier.size(actionIconSize)
                                                )
                                            } else if (downloadProgress in 1..99) {
                                                CircularProgressIndicator(
                                                    progress = { downloadProgress / 100f },
                                                    modifier = Modifier.size(actionIconSize),
                                                    color = YouTubeRed,
                                                    strokeWidth = 2.dp
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Filled.Download,
                                                    contentDescription = "Download Video",
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(actionIconSize)
                                                )
                                            }
                                        }
                                    }
                                    }
    }
}
