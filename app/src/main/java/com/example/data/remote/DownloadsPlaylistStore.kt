package com.example.data.remote

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class DownloadPlaylist(
    val id: String,
    val name: String,
    val videoIds: List<String>
)

/**
 * Persistent local storage for custom offline Downloads playlists.
 */
object DownloadsPlaylistStore {
    private const val PREFS_NAME = "vixz_download_playlists"
    private const val KEY_PLAYLISTS = "playlists_json"

    fun loadPlaylists(context: Context): List<DownloadPlaylist> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PLAYLISTS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    if (id.isBlank() || name.isBlank()) continue
                    val idsArr = obj.optJSONArray("videoIds") ?: JSONArray()
                    val ids = buildList {
                        for (j in 0 until idsArr.length()) {
                            val vid = idsArr.optString(j).trim()
                            if (vid.isNotBlank() && !contains(vid)) add(vid)
                        }
                    }
                    add(DownloadPlaylist(id = id, name = name, videoIds = ids))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun savePlaylists(context: Context, playlists: List<DownloadPlaylist>) {
        val arr = JSONArray()
        playlists.forEach { pl ->
            val idsArr = JSONArray()
            pl.videoIds.distinct().forEach { idsArr.put(it) }
            val obj = JSONObject().apply {
                put("id", pl.id)
                put("name", pl.name)
                put("videoIds", idsArr)
            }
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PLAYLISTS, arr.toString())
            .apply()
    }

    fun createPlaylist(context: Context, name: String): List<DownloadPlaylist> {
        val clean = name.trim()
        if (clean.isBlank()) return loadPlaylists(context)
        val current = loadPlaylists(context)
        if (current.any { it.name.equals(clean, ignoreCase = true) }) return current
        val updated = current + DownloadPlaylist(
            id = UUID.randomUUID().toString(),
            name = clean,
            videoIds = emptyList()
        )
        savePlaylists(context, updated)
        return updated
    }

    fun deletePlaylist(context: Context, playlistId: String): List<DownloadPlaylist> {
        val updated = loadPlaylists(context).filterNot { it.id == playlistId }
        savePlaylists(context, updated)
        return updated
    }

    fun toggleVideoInPlaylist(context: Context, playlistId: String, videoId: String): List<DownloadPlaylist> {
        val updated = loadPlaylists(context).map { pl ->
            if (pl.id != playlistId) {
                pl
            } else if (videoId in pl.videoIds) {
                pl.copy(videoIds = pl.videoIds.filterNot { it == videoId })
            } else {
                pl.copy(videoIds = pl.videoIds + videoId)
            }
        }
        savePlaylists(context, updated)
        return updated
    }

    fun removeVideoFromAllPlaylists(context: Context, videoId: String): List<DownloadPlaylist> {
        val updated = loadPlaylists(context).map { pl ->
            if (videoId in pl.videoIds) {
                pl.copy(videoIds = pl.videoIds.filterNot { it == videoId })
            } else {
                pl
            }
        }
        savePlaylists(context, updated)
        return updated
    }
}
