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
internal fun AiSummarySettingsCard(
    context: Context,
    selectedProvider: String,
    onProviderChange: (String) -> Unit,
    geminiKeyInput: String,
    onGeminiKeyChange: (String) -> Unit,
    groqKeyInput: String,
    onGroqKeyChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onActivated: () -> Unit
) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Connect AI Key for Live Summaries", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            IconButton(onClick = { onDismiss() }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = "Close", modifier = Modifier.size(16.dp))
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = selectedProvider == "gemini",
                                onClick = { onProviderChange("gemini") },
                                label = { Text("Google Gemini (Free)") },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = selectedProvider == "groq",
                                onClick = { onProviderChange("groq") },
                                label = { Text("Groq Llama 3 (Free)") },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Direct Browser Link to Get Key for Free
                        if (selectedProvider == "gemini") {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = YouTubeRed.copy(alpha = 0.08f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey"))
                                        context.startActivity(intent)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Filled.OpenInBrowser, contentDescription = null, tint = YouTubeRed, modifier = Modifier.size(20.dp))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Get Free Gemini Key (aistudio.google.com) ↗", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = YouTubeRed)
                                        Text("100% Free forever • 1,500 summaries/day • No credit card needed", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = geminiKeyInput,
                                onValueChange = { onGeminiKeyChange(it) },
                                label = { Text("Gemini API Key") },
                                placeholder = { Text("Paste AQ... or AIza... key here") },
                                trailingIcon = {
                                    IconButton(onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val clip = clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                                        if (clip.isNotBlank()) {
                                            onGeminiKeyChange(clip)
                                            Toast.makeText(context, "Pasted from Clipboard! 📋", Toast.LENGTH_SHORT).show()
                                        }
                                    }) {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Paste", modifier = Modifier.size(18.dp))
                                    }
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = YouTubeRed.copy(alpha = 0.08f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://console.groq.com/keys"))
                                        context.startActivity(intent)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Filled.OpenInBrowser, contentDescription = null, tint = YouTubeRed, modifier = Modifier.size(20.dp))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Get Free Groq Key (console.groq.com) ↗", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = YouTubeRed)
                                        Text("100% Free • Blistering fast Llama 3 • Instant answers", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = groqKeyInput,
                                onValueChange = { onGroqKeyChange(it) },
                                label = { Text("Groq API Key") },
                                placeholder = { Text("Paste gsk_... key here") },
                                trailingIcon = {
                                    IconButton(onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val clip = clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                                        if (clip.isNotBlank()) {
                                            onGroqKeyChange(clip)
                                            Toast.makeText(context, "Pasted from Clipboard! 📋", Toast.LENGTH_SHORT).show()
                                        }
                                    }) {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Paste", modifier = Modifier.size(18.dp))
                                    }
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onDismiss() }) { Text("Cancel") }
                            Spacer(modifier = Modifier.width(6.dp))
                            Button(
                                onClick = {
                                    com.example.data.remote.AiSummarizerClient.setAiProvider(context, selectedProvider)
                                    if (selectedProvider == "gemini") {
                                        com.example.data.remote.AiSummarizerClient.setGeminiApiKey(context, geminiKeyInput)
                                    } else {
                                        com.example.data.remote.AiSummarizerClient.setGroqApiKey(context, groqKeyInput)
                                    }
                                    Toast.makeText(context, "AI Model Saved! Generating Summary... ✨", Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                    onActivated()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = YouTubeRed),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Save & Activate ✨", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }