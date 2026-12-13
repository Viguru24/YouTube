package com.example.data.remote

import android.util.Log
import com.example.data.model.VideoEntity
import com.example.util.YouTubeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern


internal object YouTubeSearchFeedParsers {
    fun parseJsonResponse(json: String, query: String): List<VideoEntity> {
        val results = mutableListOf<VideoEntity>()
        val seenIds = mutableSetOf<String>()

        try {
            // Piped API can return either a raw JSON array or {"items": [...]}
            val jsonArray = try {
                JSONArray(json)
            } catch (e: Exception) {
                try {
                    val obj = org.json.JSONObject(json)
                    obj.optJSONArray("items") ?: obj.optJSONArray("relatedStreams") ?: return results
                } catch (e2: Exception) {
                    return results
                }
            }

            for (i in 0 until jsonArray.length()) {
                val item = jsonArray.getJSONObject(i)
                val itemType = item.optString("type", "")
                if (itemType == "stream" || itemType == "video" || itemType.isEmpty()) {
                    val rawUrl = item.optString("url", "")
                    val videoId = item.optString("videoId", "")

                    val id = when {
                        videoId.length == 11 -> videoId
                        rawUrl.contains("v=") -> rawUrl.substringAfter("v=").take(11)
                        rawUrl.startsWith("/watch?v=") -> rawUrl.removePrefix("/watch?v=").take(11)
                        else -> ""
                    }

                    if (id.length == 11 && !seenIds.contains(id)) {
                        seenIds.add(id)
                        val title = cleanText(item.optString("title", "$query Video"))
                        val channel = cleanText(item.optString("uploaderName", item.optString("author", "YouTube Channel")))
                        val durationSec = item.optLong("duration", -1L)
                        val durationText = if (durationSec > 0) formatSeconds(durationSec) else ""

                        // Extract upload date: prefer human-readable "uploadedDate", fallback to epoch "uploaded"
                        var uploadedDate = item.optString("uploadedDate", "").trim()
                        if (uploadedDate.isBlank() || uploadedDate == "null") {
                            val uploadedEpoch = item.optLong("uploaded", 0L)
                            if (uploadedEpoch > 0) {
                                uploadedDate = com.example.util.YouTubeUtils.formatRelativeTime(uploadedEpoch)
                            }
                        }
                        // Also try "publishedTime" field (Invidious)
                        if (uploadedDate.isBlank()) {
                            uploadedDate = item.optString("publishedText", item.optString("publishedTime", "")).trim()
                        }
                        // Filter out generic placeholders
                        if (uploadedDate.equals("Recent", ignoreCase = true) || uploadedDate.equals("Recently", ignoreCase = true)) {
                            uploadedDate = ""
                        }

                        val views = item.optLong("views", 0L)
                        val viewsText = if (views > 0) com.example.util.YouTubeUtils.formatViewCount(views) else item.optString("viewsText", "")

                        results.add(
                            VideoEntity(
                                youtubeId = id,
                                title = title,
                                channelName = channel,
                                thumbnailUrl = YouTubeUtils.getThumbnailUrl(id),
                                durationText = durationText,
                                category = "Search",
                                publishedTimeText = uploadedDate,
                                viewCountText = if (viewsText.isNotBlank()) viewsText else ""
                            )
                        )
                    }
                }
                if (results.size >= 50) break
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "parseJsonResponse error: ${e.message}")
        }

        return results
    }

    /**
     * Fetches real-time YouTube home page recommendation feed directly from youtube.com.
     */

    fun formatSeconds(sec: Long): String {
        if (sec <= 0) return "00:00"
        val mins = sec / 60
        val remainder = sec % 60
        return String.format("%02d:%02d", mins, remainder)
    }

    fun cleanText(raw: String): String {
        return raw
            .replace("\\u0026", "&")
            .replace("\\\"", "\"")
            .replace("\\u0027", "'")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
    }

    fun fetchChannelRssVideos(channelId: String, defaultChannelName: String): List<VideoEntity> {
        try {
            val rssUrl = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"
            val request = Request.Builder()
                .url(rssUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                .build()

            YouTubeSearchClient.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val xml = response.body?.string() ?: ""
                    return parseRssXml(xml, defaultChannelName)
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "RSS error for $channelId: ${e.message}")
        }
        return emptyList()
    }

    private fun parseRssXml(xml: String, defaultChannelName: String): List<VideoEntity> {
        val results = mutableListOf<VideoEntity>()
        val entries = xml.split("<entry>")
        for (i in 1 until entries.size) {
            val entry = entries[i]
            val idMatcher = Pattern.compile("""<yt:videoId>([a-zA-Z0-9_-]{11})</yt:videoId>""").matcher(entry)
            val titleMatcher = Pattern.compile("""<title>([^<]+)</title>""").matcher(entry)
            val pubMatcher = Pattern.compile("""<published>([^<]+)</published>""").matcher(entry)
            val authorMatcher = Pattern.compile("""<name>([^<]+)</name>""").matcher(entry)
            val viewsMatcher = Pattern.compile("""views="(\d+)"""").matcher(entry)
            val durMatcher = Pattern.compile("""(?:duration|seconds)="(\d+)"""").matcher(entry)

            if (idMatcher.find()) {
                val vidId = idMatcher.group(1) ?: continue
                val title = if (titleMatcher.find()) cleanText(titleMatcher.group(1) ?: "") else "YouTube Video"
                val author = if (authorMatcher.find()) cleanText(authorMatcher.group(1) ?: defaultChannelName) else defaultChannelName
                val pubIso = if (pubMatcher.find()) pubMatcher.group(1) ?: "" else ""
                val relativeTime = if (pubIso.isNotBlank()) formatIsoDateToRelative(pubIso) else ""
                val views = if (viewsMatcher.find()) viewsMatcher.group(1)?.toLongOrNull() ?: 0L else 0L
                val viewsText = if (views > 0) com.example.util.YouTubeUtils.formatViewCount(views) else ""
                val durSec = if (durMatcher.find()) durMatcher.group(1)?.toLongOrNull() ?: 0L else 0L
                val durationFormatted = if (durSec > 0) formatSeconds(durSec) else ""

                if (title.isNotBlank() && !YouTubeUtils.isForeignLanguageContent(title, author)) {
                    results.add(
                        VideoEntity(
                            youtubeId = vidId,
                            title = title,
                            channelName = author,
                            thumbnailUrl = YouTubeUtils.getThumbnailUrl(vidId),
                            durationText = durationFormatted,
                            category = "Channel",
                            publishedTimeText = relativeTime,
                            viewCountText = viewsText
                        )
                    )
                }
            }
        }
        return results
    }

    private fun formatIsoDateToRelative(isoString: String): String {
        return try {
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
            sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
            val cleanIso = isoString.substringBefore("+").substringBefore("Z")
            val date = sdf.parse(cleanIso) ?: return ""
            val diffMs = System.currentTimeMillis() - date.time
            val mins = diffMs / (1000 * 60)
            val hours = mins / 60
            val days = hours / 24
            when {
                mins < 60 -> "${mins.coerceAtLeast(1)} minutes ago"
                hours < 24 -> "$hours hours ago"
                days == 1L -> "1 day ago"
                else -> "$days days ago"
            }
        } catch (e: Exception) {
            ""
        }
    }
}
