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

import androidx.compose.foundation.lazy.LazyListState

@Composable
internal fun ColumnScope.AiSummaryChatTab(
    chatMessages: List<ChatMessage>,
    isBotThinking: Boolean,
    inputQuery: String,
    onInputQueryChange: (String) -> Unit,
    chatListState: LazyListState,
    onSendMessage: (String) -> Unit,
    onSeekTo: (Int) -> Unit,
    onSaveToNotes: (String) -> Unit,
    context: Context
) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            // Quick Suggestion Prompt Chips
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    "💡 Summarize in 3 bullets",
                                    "❓ Explain like I'm 5",
                                    "🔥 Key arguments made",
                                    "🎯 Who is this video for?",
                                    "⏱️ What happens at the conclusion?"
                                ).forEach { prompt ->
                                    SuggestionChip(
                                        onClick = { onSendMessage(prompt) },
                                        label = { Text(prompt, fontSize = 11.sp) },
                                        shape = RoundedCornerShape(16.dp),
                                        colors = SuggestionChipDefaults.suggestionChipColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                        )
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(4.dp))

                            // Chat Stream
                            LazyColumn(
                                state = chatListState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(vertical = 8.dp)
                            ) {
                                if (chatMessages.isEmpty()) {
                                    item {
                                        Card(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(12.dp),
                                            colors = CardDefaults.cardColors(
                                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                            )
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(16.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.AutoAwesome,
                                                    contentDescription = null,
                                                    tint = Color(0xFFAB47BC),
                                                    modifier = Modifier.size(32.dp)
                                                )
                                                Text(
                                                    text = "Ask me anything about this video!",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = "I have extracted the spoken dialogue and analyzed the content. Ask for summaries, quotes, explanations, or specific timestamps.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                                )
                                            }
                                        }
                                    }
                                }

                                items(chatMessages) { msg ->
                                    ChatMessageBubble(
                                        message = msg,
                                        onSeekTo = onSeekTo,
                                        onSaveToNotes = onSaveToNotes,
                                        context = context
                                    )
                                }

                                if (isBotThinking) {
                                    item {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = Color(0xFFAB47BC)
                                            )
                                            Text(
                                                text = "AI is analyzing video...",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            // Input Box
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = inputQuery,
                                    onValueChange = { onInputQueryChange(it) },
                                    placeholder = { Text("Ask about this video...", fontSize = 13.sp) },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(24.dp),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = {
                                        val q = inputQuery.trim()
                                        if (q.isNotEmpty()) {
                                            onInputQueryChange("")
                                            onSendMessage(q)
                                        }
                                    })
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = if (inputQuery.isNotBlank() && !isBotThinking) YouTubeRed else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clickable(enabled = inputQuery.isNotBlank() && !isBotThinking) {
                                            val q = inputQuery.trim()
                                            if (q.isNotEmpty()) {
                                                onInputQueryChange("")
                                                onSendMessage(q)
                                            }
                                        }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Send,
                                            contentDescription = "Send",
                                            tint = if (inputQuery.isNotBlank() && !isBotThinking) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                        }
                    }
                }
}

@Composable
private fun ChatMessageBubble(
    message: ChatMessage,
    onSeekTo: (Int) -> Unit,
    onSaveToNotes: (String) -> Unit,
    context: Context
) {
    val isUser = message.isUser
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            color = if (isUser) YouTubeRed else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                if (!isUser) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = Color(0xFFAB47BC), modifier = Modifier.size(13.dp))
                            Text("AI Video Analyst", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFAB47BC))
                        }
                        Row {
                            IconButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("AI Answer", message.text))
                                    Toast.makeText(context, "Copied! 📋", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(
                                onClick = {
                                    onSaveToNotes(message.text)
                                    Toast.makeText(context, "Saved to Video Notes! 📝", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = "Save Note", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                Text(
                    text = message.text,
                    color = if (isUser) Color.White else MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )

                // Check for timestamps in AI reply, e.g. [02:30]
                if (!isUser) {
                    val timestampRegex = Regex("\\[(\\d{1,2}:\\d{2})\\]")
                    val matches = timestampRegex.findAll(message.text).toList()
                    if (matches.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            matches.take(3).forEach { match ->
                                val timeStr = match.groupValues[1]
                                val parts = timeStr.split(":")
                                val totalSec = if (parts.size == 2) (parts[0].toIntOrNull() ?: 0) * 60 + (parts[1].toIntOrNull() ?: 0) else 0
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = YouTubeRed.copy(alpha = 0.15f),
                                    modifier = Modifier.clickable {
                                        onSeekTo(totalSec)
                                        Toast.makeText(context, "Jumped to $timeStr ⏩", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Text(
                                        text = "▶ Jump to $timeStr",
                                        color = YouTubeRed,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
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
