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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDialog(
    areAdvertsEnabled: Boolean,
    onAdvertsToggle: (Boolean) -> Unit,
    algorithmSettings: AlgorithmSettings = AlgorithmSettings(),
    onAlgorithmSettingsChanged: (AlgorithmSettings) -> Unit = {},
    mutedChannels: List<MutedChannelEntity> = emptyList(),
    onUnmuteChannel: (String) -> Unit = {},
    onOpenManageTopicsAndCreators: () -> Unit = {},
    onResetAlgorithm: () -> Unit = {},
    onOpenOtaUpdates: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val currentLang by LanguageManager.currentLanguage.collectAsState()
    val scrollState = rememberScrollState()

    var newBlockedKeyword by remember { mutableStateOf("") }
    var newBoostedTopic by remember { mutableStateOf("") }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showResetAlgorithmConfirm by remember { mutableStateOf(false) }

    // AI API Keys state
    var selectedAiProvider by remember { mutableStateOf(com.example.data.remote.AiSummarizerClient.getAiProvider(context)) }
    var geminiKeyInput by remember { mutableStateOf(com.example.data.remote.AiSummarizerClient.getGeminiApiKey(context)) }
    var groqKeyInput by remember { mutableStateOf(com.example.data.remote.AiSummarizerClient.getGroqApiKey(context)) }
    var isGeminiKeyVisible by remember { mutableStateOf(false) }
    var isGroqKeyVisible by remember { mutableStateOf(false) }

    val isAdBlockActive = !areAdvertsEnabled
    val hasApiKey = com.example.data.remote.AiSummarizerClient.hasApiKeyConfigured(context)
    val playerPrefs = remember(context) { context.getSharedPreferences("vixz_player_prefs", android.content.Context.MODE_PRIVATE) }
    var autoPipEnabled by remember { mutableStateOf(playerPrefs.getBoolean("auto_pip_enabled", false)) }

    // VPS Cloud Sync state
    var vpsUrlInput by remember { mutableStateOf(com.example.data.remote.VpsSyncManager.getServerUrl(context)) }
    var vpsKeyInput by remember { mutableStateOf(com.example.data.remote.VpsSyncManager.getApiKey(context)) }
    var vpsSyncEnabled by remember { mutableStateOf(com.example.data.remote.VpsSyncManager.isSyncEnabled(context)) }
    var vpsSyncStatusText by remember {
        val lastTime = com.example.data.remote.VpsSyncManager.getLastSyncTime(context)
        mutableStateOf(if (lastTime > 0) "Last Synced: " + java.text.SimpleDateFormat("MMM dd, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(lastTime)) else "Not synced yet")
    }
    var isVpsTesting by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    var activeDownloadLocation by remember {
        mutableStateOf(com.example.data.remote.VideoDownloadManager.getActiveLocation(context))
    }

    val folderPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri: android.net.Uri? ->
        if (uri != null) {
            try {
                val takeFlags: Int = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (e: Exception) { }

            val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
            var resolvedPath: String? = null
            if (docId != null) {
                val split = docId.split(":")
                if (split.size >= 2) {
                    val type = split[0]
                    val relativePath = split[1]
                    resolvedPath = if (type.equals("primary", ignoreCase = true)) {
                        android.os.Environment.getExternalStorageDirectory().absolutePath + "/" + relativePath
                    } else {
                        "/storage/$type/$relativePath"
                    }
                }
            }
            if (resolvedPath == null) {
                resolvedPath = uri.path ?: uri.toString()
            }

            com.example.data.remote.VideoDownloadManager.setDownloadLocation(context, "CUSTOM", resolvedPath, uri.toString())
            activeDownloadLocation = com.example.data.remote.VideoDownloadManager.getActiveLocation(context)
            android.widget.Toast.makeText(context, "📁 Download directory set to:\n$resolvedPath", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    if (showLanguageDialog) {
        LanguageSelectionDialog(onDismiss = { showLanguageDialog = false })
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF0E0D16),
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.25f),
                        Color(0xFF9C27B0).copy(alpha = 0.35f),
                        Color.White.copy(alpha = 0.05f)
                    )
                )
            ),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(24.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0xFF171524),
                                Color(0xFF0F0E18),
                                Color(0xFF0A0A10)
                            )
                        )
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    // Header Row (Tidy, Unclipped & Professional)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .background(
                                        Brush.radialGradient(listOf(Color(0xFFFF3333), YouTubeRed)),
                                        CircleShape
                                    )
                                    .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = "Settings",
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "Settings & Algorithms",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Personalize playback, privacy & suite",
                                    fontSize = 10.sp,
                                    color = Color.White.copy(alpha = 0.65f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(30.dp)
                                .background(Color(0xFF222032), CircleShape)
                                .border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Close",
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Scrollable Content
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(scrollState),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SettingsTopCards(
                            context = context,
                            isAdBlockActive = isAdBlockActive,
                            areAdvertsEnabled = areAdvertsEnabled,
                            onAdvertsToggle = onAdvertsToggle,
                            onOpenOtaUpdates = onOpenOtaUpdates
                        )
                        SettingsAiAndLanguageCards(
                            context = context,
                            strings = strings,
                            currentLang = currentLang,
                            hasApiKey = hasApiKey,
                            selectedAiProvider = selectedAiProvider,
                            onSelectedAiProviderChange = { selectedAiProvider = it },
                            geminiKeyInput = geminiKeyInput,
                            onGeminiKeyChange = { geminiKeyInput = it },
                            isGeminiKeyVisible = isGeminiKeyVisible,
                            onToggleGeminiVisibility = { isGeminiKeyVisible = !isGeminiKeyVisible },
                            groqKeyInput = groqKeyInput,
                            onGroqKeyChange = { groqKeyInput = it },
                            isGroqKeyVisible = isGroqKeyVisible,
                            onToggleGroqVisibility = { isGroqKeyVisible = !isGroqKeyVisible },
                            onOpenLanguageDialog = { showLanguageDialog = true }
                        )
                        SettingsAlgorithmCard(
                            algorithmSettings = algorithmSettings,
                            onAlgorithmSettingsChanged = onAlgorithmSettingsChanged,
                            autoPipEnabled = autoPipEnabled,
                            onAutoPipChange = { autoPipEnabled = it },
                            playerPrefs = playerPrefs,
                            onOpenManageTopicsAndCreators = onOpenManageTopicsAndCreators,
                            onShowResetConfirm = { showResetAlgorithmConfirm = true }
                        )
                        SettingsDownloadsCard(
                            context = context,
                            algorithmSettings = algorithmSettings,
                            onAlgorithmSettingsChanged = onAlgorithmSettingsChanged,
                            activeDownloadLocation = activeDownloadLocation,
                            onRefreshDownloadLocation = { activeDownloadLocation = com.example.data.remote.VideoDownloadManager.getActiveLocation(context) },
                            folderPickerLauncher = folderPickerLauncher
                        )
                        SettingsPrivacyAndSyncCards(
                            context = context,
                            coroutineScope = coroutineScope,
                            algorithmSettings = algorithmSettings,
                            onAlgorithmSettingsChanged = onAlgorithmSettingsChanged,
                            mutedChannels = mutedChannels,
                            onUnmuteChannel = onUnmuteChannel,
                            newBlockedKeyword = newBlockedKeyword,
                            onNewBlockedKeywordChange = { newBlockedKeyword = it },
                            vpsSyncEnabled = vpsSyncEnabled,
                            onVpsSyncEnabledChange = { vpsSyncEnabled = it },
                            vpsUrlInput = vpsUrlInput,
                            onVpsUrlChange = { vpsUrlInput = it },
                            vpsKeyInput = vpsKeyInput,
                            onVpsKeyChange = { vpsKeyInput = it },
                            vpsSyncStatusText = vpsSyncStatusText,
                            onVpsStatusChange = { vpsSyncStatusText = it },
                            isVpsTesting = isVpsTesting,
                            onVpsTestingChange = { isVpsTesting = it },
                            onOpenOtaUpdates = onOpenOtaUpdates
                        )
                    }
                // Bottom Save & Close Button (3D Vibrant Gradient Button)
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                    contentPadding = PaddingValues(0.dp),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xFFFF3333), YouTubeRed, Color(0xFFC62828))
                            ),
                            RoundedCornerShape(14.dp)
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                        .testTag("settings_close_btn")
                ) {
                    Text("Save & Close", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
    }
}

    if (showResetAlgorithmConfirm) {
        AlertDialog(
            onDismissRequest = { showResetAlgorithmConfirm = false },
            icon = {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = null,
                    tint = YouTubeRed,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                Text(text = "Reset Algorithm Database?", fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    text = "This will reset your watch history, disliked videos, and learned topic affinity back to default factory weights.\n\n" +
                           "🛡️ Your Subscriptions, Saved Favorites, and Downloads are safe and will NOT be touched.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetAlgorithmConfirm = false
                        onResetAlgorithm()
                        android.widget.Toast.makeText(context, "✨ Algorithm reset to defaults!", android.widget.Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = YouTubeRed)
                ) {
                    Text("Yes, Reset Algorithm")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetAlgorithmConfirm = false }) {
                    Text(strings.cancelBtn)
                }
            }
        )
    }
}
