package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.db.AppDatabase
import com.example.data.model.GoogleAccount
import com.example.data.model.PlaylistCategoryEntity
import com.example.data.model.VideoEntity
import com.example.data.model.VideoNoteEntity
import com.example.data.repository.YouTubeRepository
import com.example.util.YouTubeUtils
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

import android.content.Context
import com.example.data.model.MutedChannelEntity
import com.example.data.repository.AlgorithmSettings
import kotlinx.coroutines.CoroutineScope

internal class ViewModelAccountDelegate(
    private val state: ViewModelSharedState,
    private val onSaveSubscribedCreators: (List<String>) -> Unit,
    private val onClearHistory: () -> Unit,
    private val onRefreshFeed: () -> Unit
) {
    fun deriveDisplayNameFromEmail(email: String): String {
        if (email.isBlank() || !email.contains("@")) return ""
        val rawUsername = email.substringBefore("@")
        // Remove trailing digits e.g. "Joeblack10810" -> "Joeblack"
        val withoutDigits = rawUsername.replace(Regex("\\d+$"), "")
        val base = if (withoutDigits.isNotBlank()) withoutDigits else rawUsername
        // Replace separators (., _, -, +) with space
        var spaced = base.replace(Regex("[._\\-+]+"), " ")
        // Split camelCase e.g. "JoeBlack" -> "Joe Black"
        spaced = spaced.replace(Regex("([a-z])([A-Z])"), "$1 $2")
        val words = spaced.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return base
        return words.joinToString(" ") { word ->
            word.lowercase().replaceFirstChar { if (it.isJavaIdentifierStart()) it.titlecase() else it.toString() }
        }
    }

    fun deriveInitials(name: String, email: String = ""): String {
        val cleanName = name.trim()
        val isGenericName = cleanName.isBlank() ||
                cleanName.equals("Guest User", ignoreCase = true) ||
                cleanName.equals("Google User", ignoreCase = true) ||
                cleanName.equals("Local User", ignoreCase = true) ||
                cleanName.equals("Guest", ignoreCase = true) ||
                cleanName.equals("User", ignoreCase = true)

        if (!isGenericName) {
            val parts = cleanName.split(Regex("[\\s._\\-]+")).filter { it.isNotBlank() }
            if (parts.size >= 2) {
                val first = parts[0].firstOrNull()?.uppercaseChar() ?: ""
                val second = parts[1].firstOrNull()?.uppercaseChar() ?: ""
                val res = "$first$second"
                if (res.isNotBlank()) return res
            } else if (parts.size == 1) {
                val word = parts[0]
                val caps = word.filter { it.isUpperCase() }
                if (caps.length >= 2) {
                    return caps.take(2)
                }
                return word.take(2).uppercase()
            }
        }

        if (email.isNotBlank() && email != "local@vixz.app") {
            val derived = deriveDisplayNameFromEmail(email)
            if (derived.isNotBlank()) {
                val parts = derived.split(Regex("\\s+")).filter { it.isNotBlank() }
                if (parts.size >= 2) {
                    val first = parts[0].firstOrNull()?.uppercaseChar() ?: ""
                    val second = parts[1].firstOrNull()?.uppercaseChar() ?: ""
                    return "$first$second"
                } else if (parts.size == 1) {
                    return parts[0].take(2).uppercase()
                }
            }
        }

        return if (!isGenericName) cleanName.take(1).uppercase() else ""
    }

    fun loadSavedAccounts() {
        val savedJson = state.prefs.getString("accounts_list", "") ?: ""
        val accountsList = mutableListOf<GoogleAccount>()

        if (savedJson.isNotBlank()) {
            try {
                val lines = savedJson.split(";")
                for (line in lines) {
                    val parts = line.split("|")
                    if (parts.size >= 2) {
                        var name = parts[0].trim()
                        val email = parts[1].trim()
                        val avatarUrl = if (parts.size >= 3) parts[2].trim() else ""

                        val isGeneric = name.isBlank() ||
                                name.equals("Guest User", ignoreCase = true) ||
                                name.equals("Google User", ignoreCase = true) ||
                                name.equals("Local User", ignoreCase = true) ||
                                name.equals("Guest", ignoreCase = true)

                        if (isGeneric && email.isNotBlank() && email != "local@vixz.app") {
                            val derived = deriveDisplayNameFromEmail(email)
                            if (derived.isNotBlank()) name = derived
                        }

                        val initials = deriveInitials(name, email)
                        val isValidEmail = email.isNotBlank() && email != "local@vixz.app"
                        accountsList.add(
                            GoogleAccount(
                                name = name,
                                email = email,
                                avatarInitials = initials,
                                avatarUrl = avatarUrl,
                                isSignedIn = isValidEmail
                            )
                        )
                    }
                }
            } catch (e: Exception) {}
        }

        // Filter out any dummy account if real accounts exist
        val realAccounts = accountsList.filter { it.email.isNotBlank() && it.email != "local@vixz.app" }
        val finalList = if (realAccounts.isNotEmpty()) realAccounts else accountsList

        state._savedAccounts.value = finalList

        // Restore last signed-in account automatically
        val lastEmail = state.prefs.getString("last_email", "") ?: ""
        val activeAccount = finalList.find { it.email == lastEmail }
            ?: finalList.firstOrNull { it.isSignedIn }
            ?: GoogleAccount(isSignedIn = false)

        state._googleAccount.value = activeAccount

        // Persist sanitized accounts list
        if (finalList.isNotEmpty()) {
            val encoded = finalList.joinToString(";") { "${it.name}|${it.email}|${it.avatarUrl}" }
            state.prefs.edit().putString("accounts_list", encoded).apply()
        }
    }

    fun signInGoogle(name: String, email: String, avatarUrl: String = "") {
        val cleanEmail = email.trim()
        var cleanName = name.trim()

        val isGeneric = cleanName.isBlank() ||
                cleanName.equals("Guest User", ignoreCase = true) ||
                cleanName.equals("Google User", ignoreCase = true) ||
                cleanName.equals("Local User", ignoreCase = true) ||
                cleanName.equals("Guest", ignoreCase = true)

        if (isGeneric && cleanEmail.isNotBlank() && cleanEmail != "local@vixz.app") {
            val derived = deriveDisplayNameFromEmail(cleanEmail)
            if (derived.isNotBlank()) cleanName = derived
        }
        if (cleanName.isBlank()) cleanName = "User"

        val initials = deriveInitials(cleanName, cleanEmail)

        val newAcc = GoogleAccount(
            name = cleanName,
            email = cleanEmail,
            avatarInitials = initials,
            avatarUrl = avatarUrl,
            isSignedIn = cleanEmail.isNotBlank()
        )

        state._googleAccount.value = newAcc

        // Update persistent accounts list
        val currentList = state._savedAccounts.value.toMutableList()
        currentList.removeAll { it.email.equals(cleanEmail, ignoreCase = true) }
        currentList.add(0, newAcc)
        state._savedAccounts.value = currentList

        // Persist to SharedPreferences
        val encoded = currentList.joinToString(";") { "${it.name}|${it.email}|${it.avatarUrl}" }
        state.prefs.edit()
            .putString("accounts_list", encoded)
            .putString("last_email", cleanEmail)
            .apply()

        // Automatically trigger Google Account Real Playlists & Channel Subscriptions Sync!
        syncGoogleAccountData()
    }

    fun switchAccount(acc: GoogleAccount) {
        state._googleAccount.value = acc
        state.prefs.edit().putString("last_email", acc.email).apply()
        syncGoogleAccountData()
    }

    fun removeAccount(email: String) {
        val currentList = state._savedAccounts.value.toMutableList()
        currentList.removeAll { it.email.equals(email, ignoreCase = true) }
        state._savedAccounts.value = currentList
        val encoded = currentList.joinToString(";") { "${it.name}|${it.email}|${it.avatarUrl}" }
        state.prefs.edit().putString("accounts_list", encoded).apply()

        if (state._googleAccount.value.email.equals(email, ignoreCase = true)) {
            if (currentList.isNotEmpty()) {
                switchAccount(currentList.first())
            } else {
                signOutGoogle()
            }
        }
    }

    fun syncGoogleAccountData() {
        val current = state._googleAccount.value
        if (!current.isSignedIn || current.email.isBlank()) return

        state.scope.launch {
            com.example.data.remote.GoogleAccountSyncService.syncUserAccountData(
                email = current.email,
                videoDao = state.db.videoDao(),
                categoryDao = state.db.playlistCategoryDao(),
                onSubscriptionsFetched = { fetchedSubs ->
                    mergeIncomingSubscriptions(fetchedSubs)
                }
            )
            onRefreshFeed()
        }
    }

    fun signOutGoogle() {
        state._googleAccount.value = GoogleAccount(
            name = "Guest",
            email = "",
            avatarInitials = "",
            avatarUrl = "",
            isSignedIn = false
        )
        state.prefs.edit().remove("last_email").apply()
    }

    // Search query & Category filter state

    fun mergeIncomingSubscriptions(incoming: List<String>) {
        if (incoming.isEmpty()) return

        val current = state._subscribedCreators.value
        val ordered = mutableListOf<String>()
        current.forEach { ch -> if (!ordered.any { it.equals(ch, ignoreCase = true) }) ordered.add(ch) }
        incoming.forEach { ch -> if (!ordered.any { it.equals(ch, ignoreCase = true) }) ordered.add(ch) }

        if (ordered != current) {
            state._subscribedCreators.value = ordered
            onSaveSubscribedCreators(ordered)
            state.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
                com.example.data.model.UserProfileData.clearAllSubscribedChannels()
                ordered.forEach { com.example.data.model.UserProfileData.addSubscribedChannel(it) }
            }
        }
    }

    fun syncWithVps(onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val res = com.example.data.remote.VpsSyncManager.syncWithServer(
                context = state.application,
                videoDao = state.db.videoDao(),
                subscribedChannels = state._subscribedCreators.value,
                onSubscriptionsUpdated = { mergeIncomingSubscriptions(it) },
                onWatchedIdsMerged = { mergedIds ->
                    if (mergedIds.isNotEmpty()) {
                        state._inMemoryWatchedIds.value = state._inMemoryWatchedIds.value + mergedIds
                        state._categoryVideos.value = state._categoryVideos.value.filter { it.youtubeId !in mergedIds }
                        state._feedBuffer.value = state._feedBuffer.value.filter { it.youtubeId !in mergedIds }
                        state._shortsQueue.value = state._shortsQueue.value.filter { it.youtubeId !in mergedIds }
                        state._liveSearchResults.value = state._liveSearchResults.value.filter { it.youtubeId !in mergedIds }
                    }
                }
            )
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onResult(res.first, res.second)
            }
        }
    }

    fun triggerVpsSync() {
        syncWithVps()
    }

    // Active playing video state & Shorts mode tracking

    fun onOAuthTokenReceived(accessToken: String) {
        state.scope.launch {
            try {
                // Save token to SharedPreferences for reuse
                val localPrefs = state.application.getSharedPreferences("yt_prefs", android.content.Context.MODE_PRIVATE)
                state.prefs.edit().putString("oauth_access_token", accessToken).apply()

                // Fetch Google profile user email/name from token
                val client = okhttp3.OkHttpClient()
                val req = okhttp3.Request.Builder()
                    .url("https://www.googleapis.com/oauth2/v3/userinfo")
                    .addHeader("Authorization", "Bearer $accessToken")
                    .build()

                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        val response = client.newCall(req).execute()
                        if (response.isSuccessful) {
                            val body = response.body?.string() ?: ""
                            val json = org.json.JSONObject(body)
                            val email = json.optString("email")
                            val name = json.optString("name").ifEmpty { email.substringBefore("@") }
                            if (email.isNotBlank()) {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    signInGoogle(name, email)
                                }
                            }
                        }
                    } catch (e: Exception) {}
                }

                // Trigger real YouTube Cloud history + playlists sync asynchronously in background
                state.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        com.example.data.remote.GoogleAccountSyncService.syncOAuthCloudHistoryAndPlaylists(
                            accessToken = accessToken,
                            videoDao = state.db.videoDao(),
                            categoryDao = state.db.playlistCategoryDao()
                        )
                    } catch (e: Exception) {}
                }
            } catch (e: Exception) {
                // Log but don't crash
            }
        }
    }

}
