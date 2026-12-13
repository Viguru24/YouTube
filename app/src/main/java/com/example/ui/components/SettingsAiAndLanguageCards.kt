package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.TvOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.MutedChannelEntity
import com.example.data.repository.AlgorithmSettings
import com.example.ui.theme.YouTubeRed
import com.example.util.LanguageManager
import com.example.util.LocalAppStrings
import kotlinx.coroutines.launch

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import kotlinx.coroutines.CoroutineScope

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsAiAndLanguageCards(
    context: Context,
    strings: com.example.util.AppStrings,
    currentLang: com.example.util.AppLanguage,
    hasApiKey: Boolean,
    selectedAiProvider: String,
    onSelectedAiProviderChange: (String) -> Unit,
    geminiKeyInput: String,
    onGeminiKeyChange: (String) -> Unit,
    isGeminiKeyVisible: Boolean,
    onToggleGeminiVisibility: () -> Unit,
    groqKeyInput: String,
    onGroqKeyChange: (String) -> Unit,
    isGroqKeyVisible: Boolean,
    onToggleGroqVisibility: () -> Unit,
    onOpenLanguageDialog: () -> Unit
) {
                    // 3. ✨ AI Copilot & API Keys Card (Streamlined 3D Dark)
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF171328).copy(alpha = 0.85f)
                        ),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (hasApiKey) Color(0xFFAB47BC).copy(alpha = 0.4f) else Color(0xFFFFB300).copy(alpha = 0.4f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text("✨", fontSize = 16.sp)
                                    Column {
                                        Text(
                                            text = "AI Copilot & Summary API",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                        Text(
                                            text = if (hasApiKey) "🟢 API Key Active & Ready" else "🟡 Key Required for AI Features",
                                            fontSize = 10.sp,
                                            color = if (hasApiKey) Color(0xFF81C784) else Color(0xFFFFB300),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            // Provider Selector
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            ) {
                                FilterChip(
                                    selected = selectedAiProvider == "gemini",
                                    onClick = {
                                        onSelectedAiProviderChange("gemini")
                                        com.example.data.remote.AiSummarizerClient.setAiProvider(context, "gemini")
                                    },
                                    label = { Text("Google Gemini (Flash)", fontSize = 11.sp) }
                                )
                                FilterChip(
                                    selected = selectedAiProvider == "groq",
                                    onClick = {
                                        onSelectedAiProviderChange("groq")
                                        com.example.data.remote.AiSummarizerClient.setAiProvider(context, "groq")
                                    },
                                    label = { Text("Groq (Llama 3.3)", fontSize = 11.sp) }
                                )
                            }

                            if (selectedAiProvider == "gemini") {
                                OutlinedTextField(
                                    value = geminiKeyInput,
                                    onValueChange = { onGeminiKeyChange(it) },
                                    label = { Text("Google Gemini API Key", fontSize = 11.sp) },
                                    placeholder = { Text("AIzaSy...", fontSize = 11.sp) },
                                    singleLine = true,
                                    visualTransformation = if (isGeminiKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { onToggleGeminiVisibility() }) {
                                            Text(if (isGeminiKeyVisible) "🙈" else "👁️", fontSize = 14.sp)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                OutlinedTextField(
                                    value = groqKeyInput,
                                    onValueChange = { onGroqKeyChange(it) },
                                    label = { Text("Groq API Key", fontSize = 11.sp) },
                                    placeholder = { Text("gsk_...", fontSize = 11.sp) },
                                    singleLine = true,
                                    visualTransformation = if (isGroqKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { onToggleGroqVisibility() }) {
                                            Text(if (isGroqKeyVisible) "🙈" else "👁️", fontSize = 14.sp)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            Button(
                                onClick = {
                                    if (selectedAiProvider == "gemini") {
                                        com.example.data.remote.AiSummarizerClient.setGeminiApiKey(context, geminiKeyInput)
                                    } else {
                                        com.example.data.remote.AiSummarizerClient.setGroqApiKey(context, groqKeyInput)
                                    }
                                    com.example.data.remote.AiSummarizerClient.setAiProvider(context, selectedAiProvider)
                                    android.widget.Toast.makeText(context, "✅ AI API Key Saved!", android.widget.Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7B1FA2)),
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier.fillMaxWidth().height(36.dp)
                            ) {
                                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save AI Key", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // 4. 🌐 App Language Card (Streamlined 3D Dark)
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF14131E).copy(alpha = 0.85f)
                        ),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(currentLang.flagEmoji, fontSize = 20.sp)
                                Column {
                                    Text(
                                        text = strings.appLanguageTitle.ifEmpty { "App Language" },
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Text(
                                        text = currentLang.displayName,
                                        fontSize = 10.sp,
                                        color = Color.White.copy(alpha = 0.6f)
                                    )
                                }
                            }

                            Button(
                                onClick = { onOpenLanguageDialog() },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2C2844)),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("Change 🌐", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }

}
