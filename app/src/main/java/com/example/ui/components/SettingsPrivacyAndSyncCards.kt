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
internal fun SettingsPrivacyAndSyncCards(
    context: Context,
    coroutineScope: CoroutineScope,
    algorithmSettings: AlgorithmSettings,
    onAlgorithmSettingsChanged: (AlgorithmSettings) -> Unit,
    mutedChannels: List<MutedChannelEntity>,
    onUnmuteChannel: (String) -> Unit,
    newBlockedKeyword: String,
    onNewBlockedKeywordChange: (String) -> Unit,
    vpsSyncEnabled: Boolean,
    onVpsSyncEnabledChange: (Boolean) -> Unit,
    vpsUrlInput: String,
    onVpsUrlChange: (String) -> Unit,
    vpsKeyInput: String,
    onVpsKeyChange: (String) -> Unit,
    vpsSyncStatusText: String,
    onVpsStatusChange: (String) -> Unit,
    isVpsTesting: Boolean,
    onVpsTestingChange: (Boolean) -> Unit,
    onOpenOtaUpdates: () -> Unit
) {
                    // 7. 🚫 Blocked Keywords & Channels (Streamlined 3D Dark)
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF14131E).copy(alpha = 0.85f)
                        ),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "🚫 Blocked Keywords & Channels",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFF5252)
                            )
                            Text(
                                text = "Hides any video containing these keywords or channel names.",
                                fontSize = 10.sp,
                                color = Color.White.copy(alpha = 0.55f)
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedTextField(
                                    value = newBlockedKeyword,
                                    onValueChange = { onNewBlockedKeywordChange(it) },
                                    placeholder = { Text("e.g. drama, clickbait", fontSize = 11.sp) },
                                    singleLine = true,
                                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp),
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        val trimmed = newBlockedKeyword.trim()
                                        if (trimmed.isNotEmpty() && trimmed !in algorithmSettings.blockedKeywords) {
                                            onAlgorithmSettingsChanged(
                                                algorithmSettings.copy(blockedKeywords = algorithmSettings.blockedKeywords + trimmed)
                                            )
                                            onNewBlockedKeywordChange("")
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F)),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.height(36.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("+ Block", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (algorithmSettings.blockedKeywords.isNotEmpty()) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                ) {
                                    algorithmSettings.blockedKeywords.forEach { kw ->
                                        FilterChip(
                                            selected = true,
                                            onClick = {
                                                onAlgorithmSettingsChanged(
                                                    algorithmSettings.copy(blockedKeywords = algorithmSettings.blockedKeywords.filter { it != kw })
                                                )
                                            },
                                            label = { Text("🚫 $kw ✕", fontSize = 10.sp) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 7. ☁️ VPS Cross-Device Cloud Sync (Streamlined 3D Dark)
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF14131E).copy(alpha = 0.85f)
                        ),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "☁️ VPS Cross-Device Cloud Sync",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF64B5F6)
                            )
                            Text(
                                text = "Synchronize watched videos, playback positions, and preferences with your private VPS sync server.",
                                fontSize = 10.sp,
                                color = Color.White.copy(alpha = 0.55f)
                            )

                            OutlinedTextField(
                                value = vpsUrlInput,
                                onValueChange = {
                                    onVpsUrlChange(it)
                                    com.example.data.remote.VpsSyncManager.setServerUrl(context, it)
                                },
                                label = { Text("VPS Server Address", fontSize = 10.sp) },
                                placeholder = { Text("http://192.168.1.100:8089 or https://...", fontSize = 10.sp) },
                                singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp),
                                modifier = Modifier.fillMaxWidth()
                            )

                            OutlinedTextField(
                                value = vpsKeyInput,
                                onValueChange = {
                                    onVpsKeyChange(it)
                                    com.example.data.remote.VpsSyncManager.setApiKey(context, it)
                                },
                                label = { Text("Optional API Token / Key", fontSize = 10.sp) },
                                placeholder = { Text("Leave empty if auth is disabled", fontSize = 10.sp) },
                                singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp),
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Auto-sync on startup & watch",
                                    fontSize = 11.sp,
                                    color = Color.White
                                )
                                Switch(
                                    checked = vpsSyncEnabled,
                                    onCheckedChange = {
                                        onVpsSyncEnabledChange(it)
                                        com.example.data.remote.VpsSyncManager.setSyncEnabled(context, it)
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = Color(0xFF4CAF50),
                                        uncheckedThumbColor = Color.White,
                                        uncheckedTrackColor = Color(0xFF555566)
                                    )
                                )
                            }

                            if (vpsSyncStatusText.isNotBlank()) {
                                Text(
                                    text = vpsSyncStatusText,
                                    fontSize = 10.sp,
                                    color = Color.White.copy(alpha = 0.7f)
                                )
                            }

                            Button(
                                onClick = {
                                    val db = com.example.data.db.AppDatabase.getInstance(context)
                                    onVpsTestingChange(true)
                                    onVpsStatusChange("Connecting & syncing with VPS...")
                                    coroutineScope.launch {
                                        val res = com.example.data.remote.VpsSyncManager.syncWithServer(context, db.videoDao())
                                        onVpsTestingChange(false)
                                        onVpsStatusChange(if (res.first) "✅ " + res.second else "❌ " + res.second)
                                    }
                                },
                                enabled = !isVpsTesting && vpsUrlInput.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E88E5)),
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier.fillMaxWidth().height(34.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                if (isVpsTesting) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isVpsTesting) "Syncing..." else "⚡ Test Connection & Sync", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                // 8. Sovereign Over-The-Air (OTA) Updates Card
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFF14131E).copy(alpha = 0.85f)
                    ),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2C283E)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = YouTubeRed.copy(alpha = 0.15f),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Filled.CloudSync,
                                        contentDescription = null,
                                        tint = YouTubeRed,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = "Sovereign Over-The-Air Updates",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                )
                                Text(
                                    text = "Direct updates from your self-hosted Sovereign VPS",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = Color(0xFFA09BAF),
                                        fontSize = 11.5.sp
                                    )
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = { onOpenOtaUpdates() },
                            modifier = Modifier.fillMaxWidth().height(40.dp),
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, YouTubeRed.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                        ) {
                            Icon(Icons.Filled.RocketLaunch, contentDescription = null, modifier = Modifier.size(16.dp), tint = YouTubeRed)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Check for Updates Now", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // 8b. Repeat Auto-Cache & Expiration Card
                var repeatAutoCacheEnabled by remember {
                    mutableStateOf(com.example.data.remote.RepeatCacheManager.isAutoCacheEnabled(context))
                }
                var repeatTtlHours by remember {
                    mutableStateOf(com.example.data.remote.RepeatCacheManager.getTtlHours(context))
                }
                var repeatCacheStats by remember {
                    mutableStateOf(com.example.data.remote.RepeatCacheManager.getCacheStats(context))
                }

                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFF14131E).copy(alpha = 0.85f)
                    ),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2C283E)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0xFF00BFA5).copy(alpha = 0.15f),
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Filled.Repeat,
                                            contentDescription = null,
                                            tint = Color(0xFF00BFA5),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Column {
                                    Text(
                                        text = "Repeat Auto-Cache",
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    )
                                    Text(
                                        text = "${repeatCacheStats.fileCount} cached • ${com.example.data.remote.RepeatCacheManager.formatBytes(repeatCacheStats.totalBytes)}",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = Color(0xFFA09BAF),
                                            fontSize = 11.sp
                                        )
                                    )
                                }
                            }
                            Switch(
                                checked = repeatAutoCacheEnabled,
                                onCheckedChange = {
                                    repeatAutoCacheEnabled = it
                                    com.example.data.remote.RepeatCacheManager.setAutoCacheEnabled(context, it)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = Color(0xFF00BFA5),
                                    uncheckedThumbColor = Color.White,
                                    uncheckedTrackColor = Color(0xFF555566)
                                )
                            )
                        }

                        Text(
                            text = "When Repeat is ON, videos cache once so looping uses zero data. Separate from permanent Downloads. Auto-delete cached repeats after:",
                            fontSize = 10.5.sp,
                            color = Color.White.copy(alpha = 0.6f)
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                        ) {
                            com.example.data.remote.RepeatCacheManager.TTL_OPTIONS.forEach { (hours, label) ->
                                FilterChip(
                                    selected = repeatTtlHours == hours,
                                    onClick = {
                                        repeatTtlHours = hours
                                        com.example.data.remote.RepeatCacheManager.setTtlHours(context, hours)
                                        repeatCacheStats = com.example.data.remote.RepeatCacheManager.getCacheStats(context)
                                    },
                                    label = { Text(label, fontSize = 11.sp) }
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val removed = com.example.data.remote.RepeatCacheManager.clearAll(context)
                                repeatCacheStats = com.example.data.remote.RepeatCacheManager.getCacheStats(context)
                                android.widget.Toast.makeText(
                                    context,
                                    "Cleared $removed cached repeat video(s)",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            },
                            modifier = Modifier.fillMaxWidth().height(36.dp),
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF00BFA5).copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                        ) {
                            Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color(0xFF00BFA5))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Clear Repeat Cache Now", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // 9. Reset App & Wipe All Local Data Card
                var showResetConfirmDialog by remember { mutableStateOf(false) }

                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFF1F1215).copy(alpha = 0.9f)
                    ),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFF5252).copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0xFFFF5252).copy(alpha = 0.15f),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Filled.DeleteForever,
                                        contentDescription = null,
                                        tint = Color(0xFFFF5252),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = "Reset App & Wipe All Data",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                )
                                Text(
                                    text = "Clears all subscriptions, history, favorites, settings, and sync credentials.",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = Color(0xFFD0A9AF),
                                        fontSize = 11.sp
                                    )
                                )
                            }
                        }

                        Button(
                            onClick = { showResetConfirmDialog = true },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().height(40.dp)
                        ) {
                            Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Reset Everything & Start Fresh", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (showResetConfirmDialog) {
                    AlertDialog(
                        onDismissRequest = { showResetConfirmDialog = false },
                        containerColor = Color(0xFF1A1625),
                        title = {
                            Text("Reset App Completely?", color = Color.White, fontWeight = FontWeight.Bold)
                        },
                        text = {
                            Text(
                                "This will permanently wipe all subscriptions, watch history, favorites, Watch Later items, and sync settings on this device and close the app so it starts fresh.",
                                color = Color(0xFFD4CFE0),
                                fontSize = 13.sp
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showResetConfirmDialog = false
                                    try {
                                        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                                        am.clearApplicationUserData()
                                    } catch (_: Exception) {
                                        val prefsNames = listOf("creator_prefs", "algo_prefs", "topic_prefs", "vixz_vps_sync", "vixz_player_prefs", "vixz_repeat_cache_prefs", "vixz_download_playlists")
                                        prefsNames.forEach { name ->
                                            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
                                        }
                                        com.example.data.remote.RepeatCacheManager.clearAll(context)
                                        context.deleteDatabase("youtube_player_db")
                                        try { context.cacheDir.deleteRecursively() } catch (_: Exception) {}
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                            ) {
                                Text("Wipe All Data", fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showResetConfirmDialog = false }) {
                                Text("Cancel", color = Color(0xFFB5AFC5))
                            }
                        }
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

}
