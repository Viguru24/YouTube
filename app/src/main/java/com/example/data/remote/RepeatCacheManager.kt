package com.example.data.remote

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.util.CookieHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages temporary local caching of videos when Repeat/Loop is enabled,
 * so looping a video never re-downloads it over the network.
 *
 * Files are stored separately from permanent Downloads in `.repeat_cache`
 * and automatically expire based on the user-configured retention period.
 */
object RepeatCacheManager {
    private const val TAG = "RepeatCacheManager"
    private const val PREFS_NAME = "vixz_repeat_cache_prefs"
    private const val KEY_TTL_HOURS = "repeat_cache_ttl_hours"
    private const val KEY_AUTO_CACHE_ENABLED = "repeat_auto_cache_enabled"
    private const val MIN_VALID_BYTES = 100L * 1024L // 100 KB

    const val DEFAULT_TTL_HOURS = 168 // 7 days
    val TTL_OPTIONS = listOf(
        24 to "24 hours",
        72 to "3 days",
        168 to "7 days",
        720 to "30 days"
    )

    private val activeCaching = ConcurrentHashMap<String, Boolean>()

    data class CacheStats(val fileCount: Int, val totalBytes: Long)

    fun getCacheDir(context: Context): File {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, ".repeat_cache")
        if (!dir.exists()) {
            try { dir.mkdirs() } catch (_: Exception) {}
        }
        val noMedia = File(dir, ".nomedia")
        if (!noMedia.exists()) {
            try { noMedia.createNewFile() } catch (_: Exception) {}
        }
        return dir
    }

    fun getTtlHours(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_TTL_HOURS, DEFAULT_TTL_HOURS).coerceAtLeast(1)
    }

    fun setTtlHours(context: Context, hours: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_TTL_HOURS, hours.coerceAtLeast(1)).apply()
        pruneExpired(context)
    }

    fun isAutoCacheEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AUTO_CACHE_ENABLED, true)
    }

    fun setAutoCacheEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTO_CACHE_ENABLED, enabled).apply()
    }

    fun getCachedFile(context: Context, youtubeId: String): File? {
        if (youtubeId.isBlank()) return null
        val file = File(getCacheDir(context), "$youtubeId.mp4")
        if (!file.exists() || file.length() < MIN_VALID_BYTES) return null

        val maxAgeMs = getTtlHours(context) * 3_600_000L
        val ageMs = System.currentTimeMillis() - file.lastModified()
        if (ageMs > maxAgeMs) {
            try { file.delete() } catch (_: Exception) {}
            return null
        }
        return file
    }

    fun getCachedUriString(context: Context, youtubeId: String): String? {
        val file = getCachedFile(context, youtubeId) ?: return null
        return Uri.fromFile(file).toString()
    }

    fun isCaching(youtubeId: String): Boolean = activeCaching[youtubeId] == true

    /**
     * Removes any repeat-cached files older than the configured retention period
     * as well as any stale `.tmp` files.
     */
    fun pruneExpired(context: Context): Int {
        var deleted = 0
        try {
            val dir = getCacheDir(context)
            val now = System.currentTimeMillis()
            val maxAgeMs = getTtlHours(context) * 3_600_000L
            dir.listFiles()?.forEach { file ->
                if (file.name == ".nomedia") return@forEach
                val isStaleTmp = file.name.endsWith(".tmp") && (now - file.lastModified() > 3_600_000L)
                val isExpired = file.name.endsWith(".mp4") && (now - file.lastModified() > maxAgeMs)
                if (isStaleTmp || isExpired) {
                    if (file.delete()) deleted++
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "pruneExpired failed: ${e.message}")
        }
        return deleted
    }

    fun getCacheStats(context: Context): CacheStats {
        var count = 0
        var bytes = 0L
        try {
            getCacheDir(context).listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".mp4")) {
                    count++
                    bytes += file.length()
                }
            }
        } catch (_: Exception) {}
        return CacheStats(count, bytes)
    }

    fun clearAll(context: Context): Int {
        var deleted = 0
        try {
            getCacheDir(context).listFiles()?.forEach { file ->
                if (file.name != ".nomedia" && file.delete()) deleted++
            }
        } catch (_: Exception) {}
        return deleted
    }

    /**
     * Downloads a single progressive (video+audio) stream into `.repeat_cache`.
     * Returns the `file://` URI string on success, or null if skipped/failed.
     */
    suspend fun cacheVideoForRepeat(
        context: Context,
        youtubeId: String,
        activeStreamUrl: String?,
        streamResult: StreamExtractionResult?
    ): String? = withContext(Dispatchers.IO) {
        if (!isAutoCacheEnabled(context) || youtubeId.isBlank()) return@withContext null

        // Skip if already cached and unexpired
        getCachedUriString(context, youtubeId)?.let { return@withContext it }

        // Skip if already permanently downloaded
        val permanent = VideoDownloadManager.getLocalVideoUriString(context, youtubeId)
        if (!permanent.isNullOrBlank()) return@withContext permanent

        // Prevent duplicate concurrent downloads
        if (activeCaching.putIfAbsent(youtubeId, true) != null) return@withContext null

        val tmpFile = File(getCacheDir(context), "$youtubeId.mp4.tmp")
        val finalFile = File(getCacheDir(context), "$youtubeId.mp4")

        try {
            // Pick a muxed stream containing both video & audio (avoid caching silent video-only tracks or HLS playlists)
            val candidateUrl = when {
                !streamResult?.combinedMuxedUrl.isNullOrBlank() &&
                    streamResult?.combinedMuxedUrl?.contains(".m3u8") != true -> streamResult!!.combinedMuxedUrl!!
                !activeStreamUrl.isNullOrBlank() &&
                    !activeStreamUrl.startsWith("file://") &&
                    !activeStreamUrl.startsWith("content://") &&
                    !activeStreamUrl.startsWith("/") &&
                    !activeStreamUrl.contains(".m3u8") &&
                    !activeStreamUrl.contains("manifest/hls_variant") &&
                    (streamResult?.audioStreamUrl.isNullOrBlank() || activeStreamUrl == streamResult?.combinedMuxedUrl) -> activeStreamUrl
                else -> {
                    Log.i(TAG, "Skipping repeat auto-cache for $youtubeId: no progressive muxed MP4 available")
                    return@withContext null
                }
            }

            if (tmpFile.exists()) tmpFile.delete()

            val ua = streamResult?.clientUserAgent ?: when {
                candidateUrl.contains("c=VISIONOS", ignoreCase = true) -> "com.google.visionos.youtube/1.4(RealityDevice14,1; U; CPU visionOS 2_0 like Mac OS X; GB)"
                candidateUrl.contains("c=IOS", ignoreCase = true) -> "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
                else -> "com.google.android.youtube/20.10.38 (Linux; U; Android 15; US) gzip"
            }

            val reqBuilder = Request.Builder()
                .url(candidateUrl)
                .header("User-Agent", ua)

            if (!ua.startsWith("com.google.")) {
                reqBuilder.header("Referer", "https://www.youtube.com/")
                reqBuilder.header("Origin", "https://www.youtube.com")
                val cookies = CookieHelper.getAggregatedCookies()
                if (cookies.isNotBlank()) reqBuilder.header("Cookie", cookies)
            }

            NetworkClient.client.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Repeat cache HTTP ${response.code} for $youtubeId")
                    return@withContext null
                }
                val body = response.body ?: return@withContext null
                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            if (!currentCoroutineContext().isActive) {
                                try { tmpFile.delete() } catch (_: Exception) {}
                                return@withContext null
                            }
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                }
            }

            if (tmpFile.length() < MIN_VALID_BYTES) {
                tmpFile.delete()
                return@withContext null
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tmpFile.renameTo(finalFile)) {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }
            finalFile.setLastModified(System.currentTimeMillis())

            // Enforce retention policy after each cache write
            pruneExpired(context)

            Uri.fromFile(finalFile).toString()
        } catch (e: Exception) {
            Log.w(TAG, "Repeat auto-cache failed for $youtubeId: ${e.message}")
            try { tmpFile.delete() } catch (_: Exception) {}
            null
        } finally {
            activeCaching.remove(youtubeId)
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format("%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format("%.1f MB", mb)
        return String.format("%.2f GB", mb / 1024.0)
    }
}
