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
internal fun SettingsAlgorithmCard(
    algorithmSettings: AlgorithmSettings,
    onAlgorithmSettingsChanged: (AlgorithmSettings) -> Unit,
    autoPipEnabled: Boolean,
    onAutoPipChange: (Boolean) -> Unit,
    playerPrefs: SharedPreferences,
    onOpenManageTopicsAndCreators: () -> Unit,
    onShowResetConfirm: () -> Unit
) {
                    // 5. 🤖 Algorithm & Feed Controls (Streamlined 3D Dark)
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
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "🤖 Feed Algorithm & Discovery",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = YouTubeRed
                            )

                            // 1. Subscribed Creators vs New Discoveries
                            val discoveryPercent = (algorithmSettings.discoveryRatio * 100).toInt()
                            val subscribedPercent = 100 - discoveryPercent
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Feed Content Mix:",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = YouTubeRed.copy(alpha = 0.15f)
                                    ) {
                                        Text(
                                            text = "$subscribedPercent% Subscribed / $discoveryPercent% New",
                                            color = YouTubeRed,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "Ratio between your subscribed creators and smart recommendations.",
                                    fontSize = 10.sp,
                                    color = Color.White.copy(alpha = 0.55f)
                                )
                                Slider(
                                    value = algorithmSettings.discoveryRatio,
                                    onValueChange = { onAlgorithmSettingsChanged(algorithmSettings.copy(discoveryRatio = it)) },
                                    valueRange = 0.05f..0.60f,
                                    colors = SliderDefaults.colors(thumbColor = YouTubeRed, activeTrackColor = YouTubeRed)
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                ) {
                                    FilterChip(
                                        selected = discoveryPercent <= 15,
                                        onClick = { onAlgorithmSettingsChanged(algorithmSettings.copy(discoveryRatio = 0.10f)) },
                                        label = { Text("Focused (90/10)", fontSize = 10.sp) }
                                    )
                                    FilterChip(
                                        selected = discoveryPercent in 16..34,
                                        onClick = { onAlgorithmSettingsChanged(algorithmSettings.copy(discoveryRatio = 0.25f)) },
                                        label = { Text("Balanced (75/25)", fontSize = 10.sp) }
                                    )
                                    FilterChip(
                                        selected = discoveryPercent >= 35,
                                        onClick = { onAlgorithmSettingsChanged(algorithmSettings.copy(discoveryRatio = 0.45f)) },
                                        label = { Text("Discovery (55/45)", fontSize = 10.sp) }
                                    )
                                }
                            }

                            Divider(color = Color.White.copy(alpha = 0.08f))

                            // 2. Video Upload Recency (Freshness)
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "Upload Recency (Freshness):",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                ) {
                                    FilterChip(
                                        selected = algorithmSettings.freshnessDecay == "Fast",
                                        onClick = { onAlgorithmSettingsChanged(algorithmSettings.copy(freshnessDecay = "Fast")) },
                                        label = { Text("⚡ Newest (Today)", fontSize = 10.sp) }
                                    )
                                    FilterChip(
                                        selected = algorithmSettings.freshnessDecay == "Medium",
                                        onClick = { onAlgorithmSettingsChanged(algorithmSettings.copy(freshnessDecay = "Medium")) },
                                        label = { Text("⚖️ Balanced (This Week)", fontSize = 10.sp) }
                                    )
                                    FilterChip(
                                        selected = algorithmSettings.freshnessDecay == "Slow",
                                        onClick = { onAlgorithmSettingsChanged(algorithmSettings.copy(freshnessDecay = "Slow")) },
                                        label = { Text("🌟 All-Time Best", fontSize = 10.sp) }
                                    )
                                }
                            }

                            Divider(color = Color.White.copy(alpha = 0.08f))

                            // 2b. Active Subscription Limit
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Subscription Feed Limit:",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (algorithmSettings.subscriptionLimit in 1..20) Color(0xFF4CAF50).copy(alpha = 0.15f) else YouTubeRed.copy(alpha = 0.15f)
                                    ) {
                                        Text(
                                            text = if (algorithmSettings.subscriptionLimit == 0) "All (Uncapped)" else "Top ${algorithmSettings.subscriptionLimit} Channels",
                                            color = if (algorithmSettings.subscriptionLimit in 1..20) Color(0xFF81C784) else YouTubeRed,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "Limits parallel channel queries to keep feed loading ultra-fast, smooth, and lag-free.",
                                    fontSize = 10.sp,
                                    color = Color.White.copy(alpha = 0.55f)
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                ) {
                                    FilterChip(
                                        selected = algorithmSettings.subscriptionLimit == 10,
                                        onClick = { onAlgorithmSettingsChanged(algorithmSettings.copy(subscriptionLimit = 10)) },
                                        label = { Text("⚡ Top 10", fontSize = 10.sp) }
                                    )
                                    FilterChip(
                                        selected = algorithmSettings.subscriptionLimit == 20,
                                        onClick = { onAlgorithmSettingsChanged(algorithmSettings.copy(subscriptionLimit = 20)) },
                                        label = { Text("🚀 Top 20", fontSize = 10.sp) }
                                    )
                                    FilterChip(
                                        selected = algorithmSettings.subscriptionLimit == 35,
                                        onClick = { onAlgorithmSettingsChanged(algorithmSettings.copy(subscriptionLimit = 35)) },
                                        label = { Text("🎯 Top 35", fontSize = 10.sp) }
                                    )
                                    FilterChip(
                                        selected = algorithmSettings.subscriptionLimit == 0,
                                        onClick = { onAlgorithmSettingsChanged(algorithmSettings.copy(subscriptionLimit = 0)) },
                                        label = { Text("♾️ All", fontSize = 10.sp) }
                                    )
                                }
                            }

                            Divider(color = Color.White.copy(alpha = 0.08f))

                            // 3. Floating Pop-out (Picture-in-Picture)
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "Floating Mini-Player (Picture-in-Picture):",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                                Text(
                                    text = "Automatically pops out to a floating window when switching apps.",
                                    fontSize = 10.sp,
                                    color = Color.White.copy(alpha = 0.55f)
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                ) {
                                    FilterChip(
                                        selected = !autoPipEnabled,
                                        onClick = {
                                            onAutoPipChange(false)
                                            playerPrefs.edit().putBoolean("auto_pip_enabled", false).apply()
                                        },
                                        label = { Text("Disabled", fontSize = 10.sp) }
                                    )
                                    FilterChip(
                                        selected = autoPipEnabled,
                                        onClick = {
                                            onAutoPipChange(true)
                                            playerPrefs.edit().putBoolean("auto_pip_enabled", true).apply()
                                        },
                                        label = { Text("Auto Pop-out", fontSize = 10.sp) }
                                    )
                                }
                            }


                            Divider(color = Color.White.copy(alpha = 0.08f))

                            // 5. Manage Topics & Creators Link
                            Button(
                                onClick = {
                                    onOpenManageTopicsAndCreators()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2C2844)),
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier.fillMaxWidth().height(34.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("🏷️ Manage Topics & Creators", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }

                            // 6. Reset Algorithm Database Action
                            OutlinedButton(
                                onClick = { onShowResetConfirm() },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF5252)),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFF5252).copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier.fillMaxWidth().height(34.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("🤖 Reset Algorithm Database", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

}
