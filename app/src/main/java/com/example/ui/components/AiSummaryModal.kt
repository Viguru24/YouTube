package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.VideoEntity
import com.example.data.remote.ChatMessage
import com.example.data.remote.AiSummarizerClient
import com.example.data.remote.YouTubeCaptionService
import kotlinx.coroutines.launch
import com.example.ui.theme.YouTubeRed
import com.example.util.VideoAiTranscript

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSummaryModal(
    video: VideoEntity,
    onDismiss: () -> Unit,
    onSeekTo: (Int) -> Unit,
    onSaveToNotes: (text: String) -> Unit,
    initialRequested: Boolean = true
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.6f))
                .clickable { onDismiss() },
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.72f)
                    .clickable(enabled = false) {}, // prevent closing when clicking inside
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp
            ) {
                AiSummaryContentBody(
                    video = video,
                    onDismiss = onDismiss,
                    onSeekTo = onSeekTo,
                    onSaveToNotes = onSaveToNotes,
                    initialRequested = initialRequested
                )
            }
        }
    }
}

@Composable
fun AiSummaryContentBody(
    video: VideoEntity,
    onDismiss: (() -> Unit)? = null,
    onSeekTo: (Int) -> Unit,
    onSaveToNotes: (text: String) -> Unit,
    modifier: Modifier = Modifier,
    initialRequested: Boolean = true
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var transcript by remember(video.youtubeId) { mutableStateOf<VideoAiTranscript?>(null) }
    var isLoadingTranscript by remember(video.youtubeId) { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Chatbot, 1 = Summary, 2 = Timeline
    var showApiKeyCard by remember { mutableStateOf(!com.example.data.remote.AiSummarizerClient.hasApiKeyConfigured(context)) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    var chatMessages by remember(video.youtubeId) { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var inputQuery by remember { mutableStateOf("") }
    var isBotThinking by remember { mutableStateOf(false) }
    val chatListState = rememberLazyListState()

    var selectedProvider by remember { mutableStateOf(com.example.data.remote.AiSummarizerClient.getAiProvider(context)) }
    var geminiKeyInput by remember { mutableStateOf(com.example.data.remote.AiSummarizerClient.getGeminiApiKey(context)) }
    var groqKeyInput by remember { mutableStateOf(com.example.data.remote.AiSummarizerClient.getGroqApiKey(context)) }

    // Start background extraction of transcript
    LaunchedEffect(video.youtubeId, refreshTrigger) {
        isLoadingTranscript = true
        try {
            val result = YouTubeCaptionService.getAuthenticSummary(video, context)
            transcript = result
        } catch (e: Exception) {
            // Fallback
        } finally {
            isLoadingTranscript = false
        }
    }

    fun sendMessage(queryText: String) {
        if (queryText.isBlank() || isBotThinking) return
        val userMsg = ChatMessage(isUser = true, text = queryText)
        chatMessages = chatMessages + userMsg
        isBotThinking = true
        coroutineScope.launch {
            try {
                chatListState.animateScrollToItem((chatMessages.size - 1).coerceAtLeast(0))
                if (transcript == null && isLoadingTranscript) {
                    var waitCount = 0
                    while (transcript == null && isLoadingTranscript && waitCount < 25) {
                        kotlinx.coroutines.delay(200)
                        waitCount++
                    }
                }
                val rawText = transcript?.segments?.joinToString(" ") { it.text } ?: transcript?.executiveSummary.orEmpty()
                val reply = AiSummarizerClient.askChatbot(
                    context = context,
                    videoId = video.youtubeId,
                    title = video.title,
                    channelName = video.channelName,
                    rawTranscriptText = rawText,
                    history = chatMessages,
                    userQuestion = queryText
                )
                chatMessages = chatMessages + ChatMessage(isUser = false, text = reply)
                isBotThinking = false
                chatListState.animateScrollToItem((chatMessages.size - 1).coerceAtLeast(0))
            } catch (e: Exception) {
                chatMessages = chatMessages + ChatMessage(isUser = false, text = "⚠️ Sorry, I encountered an issue analyzing the video. Please check your connection or AI API key.")
                isBotThinking = false
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        // Drag handle indicator
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f), RoundedCornerShape(2.dp))
            )
        }

        // Header: Sparkle Badge + Title + Copy / Close
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF8E24AA), Color(0xFFE91E63), YouTubeRed)
                            ),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Column {
                    Text(
                        text = "AI Video Chat",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    val provider = com.example.data.remote.AiSummarizerClient.getAiProvider(context)
                    val hasKey = com.example.data.remote.AiSummarizerClient.hasApiKeyConfigured(context)
                    Text(
                        text = if (isLoadingTranscript) "Analyzing video dialogue..." else if (hasKey) "✨ Powered by ${if (provider == "groq") "Groq Llama 3" else "Google Gemini"}" else "Real Caption & Dialogue AI",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showApiKeyCard = !showApiKeyCard }) {
                        Icon(
                            imageVector = Icons.Filled.Key,
                            contentDescription = "AI Model Settings",
                            tint = if (com.example.data.remote.AiSummarizerClient.hasApiKeyConfigured(context)) Color(0xFF4CAF50) else Color(0xFFFFB300)
                        )
                    }
                    if (transcript != null) {
                        IconButton(
                            onClick = {
                                val t = transcript!!
                                val copyText = buildString {
                                    append("📝 AI Summary: ${video.title}\n\n")
                                    append("Summary:\n${t.executiveSummary}\n\n")
                                    append("Key Takeaways:\n")
                                    t.keyTakeaways.forEach { append("• $it\n") }
                                    append("\nTimeline Chapters:\n")
                                    t.segments.forEach { append("[${it.timestampFormatted}] ${it.text}\n") }
                                }
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("AI Summary", copyText))
                                Toast.makeText(context, "AI Summary Copied to Clipboard 📋", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Icon(imageVector = Icons.Outlined.ContentCopy, contentDescription = "Copy", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (onDismiss != null) {
                        IconButton(onClick = onDismiss) {
                            Icon(imageVector = Icons.Filled.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            // Expandable AI Settings Card
            if (showApiKeyCard) {
                Spacer(modifier = Modifier.height(8.dp))
                AiSummarySettingsCard(
                    context = context,
                    selectedProvider = selectedProvider,
                    onProviderChange = { selectedProvider = it },
                    geminiKeyInput = geminiKeyInput,
                    onGeminiKeyChange = { geminiKeyInput = it },
                    groqKeyInput = groqKeyInput,
                    onGroqKeyChange = { groqKeyInput = it },
                    onDismiss = { showApiKeyCard = false },
                    onActivated = { refreshTrigger++ }
                )
            }
        Spacer(modifier = Modifier.height(4.dp))

        // Tab Selector (Always visible)
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = Color.Transparent,
            contentColor = YouTubeRed,
            indicator = { tabPositions ->
                TabRowDefaults.SecondaryIndicator(
                    Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                    color = YouTubeRed
                )
            }
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("💬 Chat", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("📝 Summary", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            )
            val segCount = transcript?.segments?.size ?: 0
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text(if (segCount > 0) "⏱️ Timeline ($segCount)" else "⏱️ Timeline", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Tab Content
        when (selectedTab) {
            0 -> AiSummaryChatTab(
                chatMessages = chatMessages,
                isBotThinking = isBotThinking,
                inputQuery = inputQuery,
                onInputQueryChange = { inputQuery = it },
                chatListState = chatListState,
                onSendMessage = ::sendMessage,
                onSeekTo = onSeekTo,
                onSaveToNotes = onSaveToNotes,
                context = context
            )
            1 -> AiSummaryOverviewTab(
                video = video,
                transcript = transcript,
                isLoadingTranscript = isLoadingTranscript,
                onSaveToNotes = onSaveToNotes,
                onRetryExtract = { refreshTrigger++ },
                context = context
            )
            else -> AiSummaryTimelineTab(
                transcript = transcript,
                isLoadingTranscript = isLoadingTranscript,
                onSeekTo = onSeekTo,
                onDismiss = onDismiss,
                context = context
            )
        }
    }
}
