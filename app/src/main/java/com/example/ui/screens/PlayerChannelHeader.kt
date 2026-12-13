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
internal fun PlayerChannelHeader(
    video: VideoEntity,
    currentLang: com.example.util.AppLanguage,
    liveViewCountText: String,
    liveSubscriberCount: String,
    subscribedCreators: List<String>,
    showDeleteChannelDialog: Boolean,
    onShowDeleteChannelDialogChange: (Boolean) -> Unit,
    onSelectChannel: (String) -> Unit,
    onToggleSubscribe: (String) -> Unit,
    onPermanentlyDeleteChannel: (String) -> Unit,
    onBackClick: () -> Unit,
    context: Context
) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = video.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(4.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Channel Info & Subscribe
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onSelectChannel(video.channelName) }
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.surfaceVariant),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = video.channelName.take(1).uppercase(),
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        Column {
                                            Text(
                                                text = video.channelName,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val statsSubtitle = listOfNotNull(
                                                liveSubscriberCount.takeIf { it.isNotBlank() },
                                                com.example.util.YouTubeUtils.formatViewCountText(liveViewCountText.ifBlank { video.viewCountText }).takeIf { it.isNotBlank() },
                                                video.publishedTimeText.takeIf { it.isNotBlank() }
                                            ).joinToString(" • ")
                                            if (statsSubtitle.isNotBlank()) {
                                                Text(
                                                    text = statsSubtitle,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }

                                    val isSubbed = subscribedCreators.any { it.equals(video.channelName.trim(), ignoreCase = true) }
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable {
                                                onToggleSubscribe(video.channelName)
                                                val msg = if (!isSubbed) "Subscribed to ${video.channelName}! 🎉" else "Unsubscribed from ${video.channelName}"
                                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                                            },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (isSubbed) MaterialTheme.colorScheme.surfaceVariant else YouTubeRed
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            if (isSubbed) {
                                                Icon(
                                                    imageVector = Icons.Filled.Check,
                                                    contentDescription = "Subscribed",
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                            }
                                            Text(
                                                text = if (isSubbed) "Subscribed" else "Subscribe",
                                                color = if (isSubbed) MaterialTheme.colorScheme.onSurface else Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(4.dp))

                                    IconButton(
                                        onClick = { onShowDeleteChannelDialogChange(true) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Block,
                                            contentDescription = "Delete Channel Permanently",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }

                                if (showDeleteChannelDialog) {
                                    AlertDialog(
                                        onDismissRequest = { onShowDeleteChannelDialogChange(false) },
                                        icon = {
                                            Icon(
                                                imageVector = Icons.Filled.DeleteForever,
                                                contentDescription = null,
                                                tint = YouTubeRed,
                                                modifier = Modifier.size(28.dp)
                                            )
                                        },
                                        title = {
                                            Text(
                                                text = "Permanently Delete Channel?",
                                                fontWeight = FontWeight.Bold
                                            )
                                        },
                                        text = {
                                            Text(
                                                text = "All videos from '${video.channelName}' will be removed and you will never see recommendations or videos from this channel again.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        },
                                        confirmButton = {
                                            Button(
                                                onClick = {
                                                    onShowDeleteChannelDialogChange(false)
                                                    onPermanentlyDeleteChannel(video.channelName)
                                                    android.widget.Toast.makeText(context, "'${video.channelName}' permanently deleted and blocked 🚫", android.widget.Toast.LENGTH_SHORT).show()
                                                    onBackClick()
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = YouTubeRed)
                                            ) {
                                                Text("Delete Permanently", color = Color.White, fontWeight = FontWeight.Bold)
                                            }
                                        },
                                        dismissButton = {
                                            TextButton(onClick = { onShowDeleteChannelDialogChange(false) }) {
                                                Text("Cancel")
                                            }
                                        }
                                    )
                                }

                                Spacer(modifier = Modifier.height(6.dp))
    }
}
