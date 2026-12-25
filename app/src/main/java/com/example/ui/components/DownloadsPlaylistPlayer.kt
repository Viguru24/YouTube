package com.example.ui.components

import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.data.model.VideoEntity
import com.example.data.remote.VideoDownloadManager
import com.example.ui.theme.YouTubeRed
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

enum class DownloadPlayMode(val label: String) {
    PLAY_ALL("Play All"),
    LOOP_ALL("Loop All"),
    PLAY_ONE("Play One"),
    REPEAT_ONE("Replay")
}

private val SPEED_STEPS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format("%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format("%d:%02d", mins, secs)
    }
}

@OptIn(UnstableApi::class)
@Composable
fun DownloadsPlaylistPlayerDeck(
    playlistVideos: List<VideoEntity>,
    activeVideoId: String?,
    onActiveVideoChange: (String?) -> Unit,
    onOpenFullscreen: (VideoEntity) -> Unit,
    playlistLabel: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    if (playlistVideos.isEmpty()) return

    var playMode by remember { mutableStateOf(DownloadPlayMode.PLAY_ALL) }
    var isShuffleEnabled by remember { mutableStateOf(false) }
    var showVideoSurface by remember { mutableStateOf(true) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var isMuted by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var hasUserTriggeredPlay by remember { mutableStateOf(false) }
    var loadedVideoId by remember { mutableStateOf<String?>(null) }

    val currentIndex = remember(playlistVideos, activeVideoId) {
        val idx = playlistVideos.indexOfFirst { it.youtubeId == activeVideoId }
        if (idx >= 0) idx else 0
    }
    val currentTrack = playlistVideos[currentIndex]

    val exoPlayer = remember {
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        ExoPlayer.Builder(context)
            .setSeekBackIncrementMs(10_000L)
            .setSeekForwardIncrementMs(10_000L)
            .build()
            .apply {
                setAudioAttributes(attrs, true)
                setHandleAudioBecomingNoisy(true)
            }
    }

    val latestPlaylist by rememberUpdatedState(playlistVideos)
    val latestIndex by rememberUpdatedState(currentIndex)
    val latestMode by rememberUpdatedState(playMode)
    val latestShuffle by rememberUpdatedState(isShuffleEnabled)
    val latestOnChange by rememberUpdatedState(onActiveVideoChange)

    fun selectNextTrack(wrap: Boolean): Boolean {
        val list = latestPlaylist
        if (list.isEmpty()) return false
        if (list.size == 1) {
            if (wrap) {
                exoPlayer.seekTo(0L)
                exoPlayer.playWhenReady = true
                exoPlayer.play()
                return true
            }
            return false
        }
        val nextIdx = if (latestShuffle) {
            val candidates = list.indices.filter { it != latestIndex }
            candidates.random()
        } else {
            val candidate = latestIndex + 1
            if (candidate < list.size) candidate else if (wrap) 0 else -1
        }
        if (nextIdx < 0) return false
        hasUserTriggeredPlay = true
        latestOnChange(list[nextIdx].youtubeId)
        return true
    }

    fun selectPreviousTrack() {
        val list = latestPlaylist
        if (list.isEmpty()) return
        if (exoPlayer.currentPosition > 3_000L) {
            exoPlayer.seekTo(0L)
            return
        }
        val prevIdx = if (latestShuffle && list.size > 1) {
            list.indices.filter { it != latestIndex }.random()
        } else {
            if (latestIndex > 0) latestIndex - 1 else list.lastIndex
        }
        hasUserTriggeredPlay = true
        latestOnChange(list[prevIdx].youtubeId)
    }

    // Update repeat mode immediately without reloading media
    LaunchedEffect(playMode) {
        exoPlayer.repeatMode = if (playMode == DownloadPlayMode.REPEAT_ONE) {
            Player.REPEAT_MODE_ONE
        } else {
            Player.REPEAT_MODE_OFF
        }
    }

    LaunchedEffect(playbackSpeed) {
        exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
    }

    LaunchedEffect(isMuted) {
        exoPlayer.volume = if (isMuted) 0f else 1f
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        durationMs = exoPlayer.duration.coerceAtLeast(0L)
                    }
                    Player.STATE_ENDED -> {
                        when (latestMode) {
                            DownloadPlayMode.REPEAT_ONE -> {
                                exoPlayer.seekTo(0L)
                                exoPlayer.playWhenReady = true
                                exoPlayer.play()
                            }
                            DownloadPlayMode.PLAY_ONE -> {
                                exoPlayer.playWhenReady = false
                                exoPlayer.pause()
                                exoPlayer.seekTo(0L)
                                currentPosMs = 0L
                            }
                            DownloadPlayMode.PLAY_ALL -> {
                                if (!selectNextTrack(wrap = false)) {
                                    exoPlayer.playWhenReady = false
                                    exoPlayer.pause()
                                }
                            }
                            DownloadPlayMode.LOOP_ALL -> {
                                selectNextTrack(wrap = true)
                            }
                        }
                    }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Load active track into ExoPlayer whenever track changes
    LaunchedEffect(currentTrack.youtubeId, currentTrack.localFilePath) {
        if (loadedVideoId == currentTrack.youtubeId) return@LaunchedEffect
        val localUri = VideoDownloadManager.getLocalVideoUriString(
            context = context,
            youtubeId = currentTrack.youtubeId,
            knownPath = currentTrack.localFilePath.ifBlank { null }
        )
        if (!localUri.isNullOrBlank()) {
            val shouldAutoPlay = hasUserTriggeredPlay || activeVideoId == currentTrack.youtubeId
            val dsFactory = DefaultDataSource.Factory(context)
            val mediaSource = ProgressiveMediaSource.Factory(dsFactory)
                .createMediaSource(MediaItem.fromUri(localUri))
            exoPlayer.setMediaSource(mediaSource)
            exoPlayer.repeatMode = if (playMode == DownloadPlayMode.REPEAT_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
            exoPlayer.volume = if (isMuted) 0f else 1f
            exoPlayer.prepare()
            exoPlayer.playWhenReady = shouldAutoPlay
            loadedVideoId = currentTrack.youtubeId
            currentPosMs = 0L
            durationMs = 0L
            if (activeVideoId == null) {
                onActiveVideoChange(currentTrack.youtubeId)
            }
        }
    }

    // Poll playback position smoothly
    LaunchedEffect(exoPlayer) {
        while (isActive) {
            if (!isScrubbing) {
                currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                val d = exoPlayer.duration
                if (d > 0L) durationMs = d
            }
            delay(250L)
        }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF14131E)),
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(
                colors = listOf(YouTubeRed.copy(alpha = 0.65f), Color(0xFF7C4DFF).copy(alpha = 0.45f))
            )
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "🎧 $playlistLabel",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = YouTubeRed.copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = "${currentIndex + 1} / ${playlistVideos.size}",
                            color = Color(0xFFFF8A80),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { showVideoSurface = !showVideoSurface },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (showVideoSurface) Icons.Filled.Videocam else Icons.Filled.Headphones,
                            contentDescription = "Toggle Video View",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            exoPlayer.pause()
                            onOpenFullscreen(currentTrack)
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.OpenInFull,
                            contentDescription = "Open Fullscreen Player",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Embedded 16:9 Offline Video Surface
            if (showVideoSurface) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                player = exoPlayer
                            }
                        },
                        update = { view ->
                            if (view.player !== exoPlayer) {
                                view.player = exoPlayer
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            // Active Track Metadata
            Column {
                Text(
                    text = currentTrack.title,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${currentTrack.channelName} • Offline (${currentTrack.downloadSizeMb} MB)",
                    color = Color(0xFF9E98B0),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Seek Scrubber & Time
            Column {
                val sliderValue = if (isScrubbing) {
                    scrubFraction
                } else if (durationMs > 0L) {
                    (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Slider(
                    value = sliderValue,
                    onValueChange = {
                        isScrubbing = true
                        scrubFraction = it
                    },
                    onValueChangeFinished = {
                        if (durationMs > 0L) {
                            val target = (scrubFraction * durationMs).toLong()
                            exoPlayer.seekTo(target)
                            currentPosMs = target
                        }
                        isScrubbing = false
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = YouTubeRed,
                        activeTrackColor = YouTubeRed,
                        inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                    ),
                    modifier = Modifier.fillMaxWidth().height(24.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatDurationMs(if (isScrubbing && durationMs > 0L) (scrubFraction * durationMs).toLong() else currentPosMs),
                        color = Color(0xFFB5AFC5),
                        fontSize = 10.5.sp
                    )
                    Text(
                        text = formatDurationMs(durationMs),
                        color = Color(0xFFB5AFC5),
                        fontSize = 10.5.sp
                    )
                }
            }

            // Primary Transport Row (Prev, -10s, Play/Pause, +10s, Next)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { selectPreviousTrack() }) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(28.dp))
                }
                IconButton(onClick = {
                    val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                    exoPlayer.seekTo(target)
                    currentPosMs = target
                }) {
                    Icon(Icons.Filled.Replay10, contentDescription = "Back 10s", tint = Color.White, modifier = Modifier.size(24.dp))
                }
                Surface(
                    shape = CircleShape,
                    color = YouTubeRed,
                    modifier = Modifier.size(48.dp)
                ) {
                    IconButton(onClick = {
                        hasUserTriggeredPlay = true
                        if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                        } else {
                            if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                exoPlayer.seekTo(0L)
                            }
                            exoPlayer.playWhenReady = true
                            exoPlayer.play()
                        }
                    }) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                IconButton(onClick = {
                    val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                    val target = (exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur)
                    exoPlayer.seekTo(target)
                    currentPosMs = target
                }) {
                    Icon(Icons.Filled.Forward10, contentDescription = "Forward 10s", tint = Color.White, modifier = Modifier.size(24.dp))
                }
                IconButton(onClick = { selectNextTrack(wrap = true) }) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(28.dp))
                }
            }

            // Mode & Utility Pills (Play All, Loop All, Play One, Replay, Shuffle, Speed, Mute)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DownloadPlayMode.entries.forEach { mode ->
                    val selected = playMode == mode
                    FilterChip(
                        selected = selected,
                        onClick = { playMode = mode },
                        leadingIcon = {
                            val icon = when (mode) {
                                DownloadPlayMode.PLAY_ALL -> Icons.Filled.PlaylistPlay
                                DownloadPlayMode.LOOP_ALL -> Icons.Filled.Repeat
                                DownloadPlayMode.PLAY_ONE -> Icons.Filled.PlayArrow
                                DownloadPlayMode.REPEAT_ONE -> Icons.Filled.RepeatOne
                            }
                            Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
                        },
                        label = { Text(mode.label, fontSize = 10.5.sp) }
                    )
                }
                FilterChip(
                    selected = isShuffleEnabled,
                    onClick = { isShuffleEnabled = !isShuffleEnabled },
                    leadingIcon = { Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Shuffle", fontSize = 10.5.sp) }
                )
                FilterChip(
                    selected = playbackSpeed != 1.0f,
                    onClick = {
                        val idx = SPEED_STEPS.indexOf(playbackSpeed)
                        playbackSpeed = SPEED_STEPS[(idx + 1) % SPEED_STEPS.size]
                    },
                    label = { Text("${if (playbackSpeed == 1.0f) "1" else playbackSpeed}x", fontSize = 10.5.sp) }
                )
                FilterChip(
                    selected = isMuted,
                    onClick = { isMuted = !isMuted },
                    leadingIcon = {
                        Icon(
                            if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    label = { Text(if (isMuted) "Muted" else "Sound", fontSize = 10.5.sp) }
                )
            }
        }
    }
}
