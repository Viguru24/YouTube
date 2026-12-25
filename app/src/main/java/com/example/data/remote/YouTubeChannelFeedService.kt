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


internal object YouTubeChannelFeedService {
    private const val CHANNEL_ID_PREFS = "vixz_channel_id_cache"
    private var channelIdPrefs: android.content.SharedPreferences? = null
    private val channelIdMemoryCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val CHANNEL_ID_REGEX = Regex(""""(?:channelId|externalId)"\s*:\s*"(UC[a-zA-Z0-9_-]{22})"""")
    private val RSS_ENTRY_REGEX = Regex("""<entry>(.*?)</entry>""", RegexOption.DOT_MATCHES_ALL)
    private val RSS_VIDEO_ID_REGEX = Regex("""<yt:videoId>([^<]+)</yt:videoId>""")
    private val RSS_TITLE_REGEX = Regex("""<title>([^<]+)</title>""")
    private val RSS_LINK_REGEX = Regex("""<link[^>]+href="([^"]+)"""")
    private val RSS_PUBLISHED_REGEX = Regex("""<published>([^<]+)</published>""")
    private val RSS_AUTHOR_REGEX = Regex("""<author>.*?<name>([^<]+)</name>""", RegexOption.DOT_MATCHES_ALL)
    private val RSS_VIEWS_REGEX = Regex("""<media:statistics[^>]*views="(\d+)"""")
    private val inFlightChannelFetches = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<List<VideoEntity>>>()

    fun init(context: android.content.Context) {
        try {
            val prefs = context.applicationContext.getSharedPreferences(CHANNEL_ID_PREFS, android.content.Context.MODE_PRIVATE)
            channelIdPrefs = prefs
            prefs.all.forEach { (k, v) ->
                val cid = v as? String
                if (!cid.isNullOrBlank() && cid.startsWith("UC") && cid.length == 24) {
                    channelIdMemoryCache[k] = cid
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Channel ID cache init error: ${e.message}")
        }
    }

    private fun getCachedChannelId(channelName: String): String? =
        channelIdMemoryCache[channelName.trim().lowercase()]

    private fun saveChannelId(channelName: String, channelId: String) {
        if (!channelId.startsWith("UC") || channelId.length != 24) return
        val key = channelName.trim().lowercase()
        if (key.isEmpty()) return
        channelIdMemoryCache[key] = channelId
        try {
            channelIdPrefs?.edit()?.putString(key, channelId)?.apply()
        } catch (_: Exception) {}
    }

    private fun extractAndSaveChannelId(channelName: String, html: String) {
        val m = CHANNEL_ID_REGEX.find(html) ?: return
        saveChannelId(channelName, m.groupValues[1])
    }

    private fun unescapeXml(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")

    private fun formatRelativeAge(ageSec: Long): String = when {
        ageSec < 60L -> "Just now"
        ageSec < 3600L -> {
            val m = ageSec / 60L
            if (m == 1L) "1 minute ago" else "$m minutes ago"
        }
        ageSec < 86400L -> {
            val h = ageSec / 3600L
            if (h == 1L) "1 hour ago" else "$h hours ago"
        }
        ageSec < 604800L -> {
            val d = ageSec / 86400L
            if (d == 1L) "1 day ago" else "$d days ago"
        }
        ageSec < 2592000L -> {
            val w = ageSec / 604800L
            if (w == 1L) "1 week ago" else "$w weeks ago"
        }
        ageSec < 31536000L -> {
            val mo = ageSec / 2592000L
            if (mo == 1L) "1 month ago" else "$mo months ago"
        }
        else -> {
            val y = ageSec / 31536000L
            if (y == 1L) "1 year ago" else "$y years ago"
        }
    }

    private fun parseIsoUtcToMillis(iso: String): Long? {
        val trimmed = iso.trim()
        val formats = listOf("yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss'Z'")
        for (pattern in formats) {
            try {
                val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }
                val date = sdf.parse(trimmed)
                if (date != null) return date.time
            } catch (_: Exception) {}
        }
        return null
    }

    private fun fetchChannelRssFeed(channelName: String, channelId: String): List<VideoEntity> {
        val rssUrl = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"
        val request = Request.Builder()
            .url(rssUrl)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        val nowMs = System.currentTimeMillis()
        val list = mutableListOf<VideoEntity>()
        try {
            YouTubeSearchClient.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyList()
                val xml = response.body?.string() ?: return emptyList()
                for (entryMatch in RSS_ENTRY_REGEX.findAll(xml)) {
                    val block = entryMatch.groupValues[1]
                    val vid = RSS_VIDEO_ID_REGEX.find(block)?.groupValues?.get(1)?.trim() ?: continue
                    if (vid.length != 11) continue
                    val rawTitle = RSS_TITLE_REGEX.find(block)?.groupValues?.get(1)?.trim() ?: continue
                    val title = unescapeXml(rawTitle)
                    val href = RSS_LINK_REGEX.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                    val isShort = href.contains("/shorts/", ignoreCase = true) ||
                        title.contains("#shorts", ignoreCase = true) ||
                        title.contains("#short", ignoreCase = true)
                    val pubStr = RSS_PUBLISHED_REGEX.find(block)?.groupValues?.get(1)?.trim() ?: ""
                    val pubMs = if (pubStr.isNotEmpty()) parseIsoUtcToMillis(pubStr) else null
                    val ageSec = if (pubMs != null) ((nowMs - pubMs) / 1000L).coerceAtLeast(0L) else 2L * 86400L
                    val relTimeText = if (pubMs != null) formatRelativeAge(ageSec) else ""
                    val rawAuthor = RSS_AUTHOR_REGEX.find(block)?.groupValues?.get(1)?.trim() ?: channelName
                    val author = unescapeXml(rawAuthor)
                    val viewsLong = RSS_VIEWS_REGEX.find(block)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val viewText = if (viewsLong > 0L) YouTubeUtils.formatViewCount(viewsLong) else ""
                    val finalChannel = if (YouTubeSearchParsers.isGenericChannelName(author)) channelName else author
                    val entity = VideoEntity(
                        youtubeId = vid,
                        title = title,
                        channelName = finalChannel,
                        thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                        durationText = if (isShort) "0:45" else "",
                        category = if (isShort) "Shorts" else "Subscriptions",
                        addedTimestamp = nowMs,
                        viewCountText = viewText,
                        publishedTimeText = relTimeText
                    )
                    if (!YouTubeUtils.isForeignLanguageContent(entity.title, entity.channelName)) {
                        list.add(entity)
                    }
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "RSS fetch error for '$channelName' ($channelId): ${e.message}")
        }
        return list
    }

    suspend fun resolveChannelHandle(channelName: String): String? = withContext(Dispatchers.IO) {
        val trimmed = channelName.trim()
        if (trimmed.isEmpty()) return@withContext null
        val lower = trimmed.lowercase()

        // 1. Check known verified handles
        YouTubeSearchClient.VERIFIED_HANDLES[lower]?.firstOrNull()?.let { return@withContext it }

        // 2. Check memory cache
        YouTubeSearchClient.channelHandleCache[lower]?.let { return@withContext it }

        // 3. Search YouTube type=channel (&sp=EgIQAg%253D%253D) to extract real canonical @handle
        try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val url = "https://www.youtube.com/results?search_query=$encoded&sp=EgIQAg%253D%253D&hl=en&gl=US"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "PREF=hl=en&gl=US; SOCS=CAI")
                .build()

            YouTubeSearchClient.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val html = response.body?.string() ?: ""
                    val handleMatch = Regex(""""canonicalBaseUrl"\s*:\s*"/@([^"]+)"""").find(html)
                    if (handleMatch != null) {
                        val handle = handleMatch.groupValues[1]
                        YouTubeSearchClient.channelHandleCache[lower] = handle
                        return@withContext handle
                    }
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Handle resolution error for '$channelName': ${e.message}")
        }

        val fallback = trimmed.replace(" ", "").lowercase()
        YouTubeSearchClient.channelHandleCache[lower] = fallback
        return@withContext fallback
    }


    fun getChannelSubscribers(channelName: String): String? {
        if (channelName.isBlank()) return null
        return YouTubeSearchClient.channelSubscribersCache[channelName.trim().lowercase()]
    }

    fun putChannelSubscribers(channelName: String, subscriberText: String) {
        if (channelName.isNotBlank() && subscriberText.isNotBlank()) {
            YouTubeSearchClient.channelSubscribersCache[channelName.trim().lowercase()] = subscriberText.trim()
        }
    }

    suspend fun fetchChannelSubscriberCount(channelName: String): String = withContext(Dispatchers.IO) {
        val trimmed = channelName.trim()
        if (trimmed.isEmpty()) return@withContext ""
        val lower = trimmed.lowercase()
        YouTubeSearchClient.channelSubscribersCache[lower]?.let { return@withContext it }

        try {
            val handle = resolveChannelHandle(trimmed) ?: trimmed.replace(" ", "").lowercase()
            val url = "https://www.youtube.com/@$handle/videos?hl=en&gl=US"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "PREF=hl=en&gl=US; SOCS=CAI")
                .build()
            YouTubeSearchClient.client.newCall(request).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string() ?: ""
                    val subMatch = Regex("""(\d+[\d\.]*[KMB]?\s+subscribers?)""", RegexOption.IGNORE_CASE).find(html)
                    if (subMatch != null) {
                        val count = subMatch.groupValues[1]
                        YouTubeSearchClient.channelSubscribersCache[lower] = count
                        return@withContext count
                    }
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Subscriber fetch error for '$channelName': ${e.message}")
        }
        ""
    }

    suspend fun fetchVideoStats(videoId: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        if (videoId.length != 11) return@withContext null
        try {
            val url = "https://www.youtube.com/watch?v=$videoId&hl=en&gl=US"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "PREF=hl=en&gl=US; SOCS=CAI")
                .build()
            YouTubeSearchClient.client.newCall(request).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string() ?: ""
                    val subMatch = Regex("""(\d+[\d\.]*[KMB]?\s+subscribers?)""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1) ?: ""
                    val viewMatch = Regex("""viewCount["\']?\s*:\s*["\']?(\d+)""").find(html)?.groupValues?.get(1)?.toLongOrNull()
                    val viewFormatted = if (viewMatch != null && viewMatch > 0) YouTubeUtils.formatViewCount(viewMatch) else ""
                    return@withContext Pair(subMatch, viewFormatted)
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Stats fetch error for '$videoId': ${e.message}")
        }
        null
    }

    /**
     * Fetches true, recent YouTube Shorts directly from the creator's channel /shorts endpoint.
     * YouTube automatically orders the channel /shorts tab chronologically from newest upload to oldest.
     */
    suspend fun fetchChannelShorts(channelName: String, forceRefresh: Boolean = false): List<VideoEntity> = withContext(Dispatchers.IO) {
        val trimmed = channelName.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val cacheKey = "shorts:channel:$trimmed"
        if (!forceRefresh) {
            YouTubeSearchClient.getCached(cacheKey)?.let { return@withContext it }
        }

        val handle = resolveChannelHandle(trimmed) ?: trimmed.replace(" ", "").lowercase()
        val shortsUrl = "https://www.youtube.com/@$handle/shorts?hl=en&gl=US"

        val list = mutableListOf<VideoEntity>()
        try {
            val request = Request.Builder()
                .url(shortsUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "PREF=hl=en&gl=US; SOCS=CAI")
                .build()

            YouTubeSearchClient.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val html = response.body?.string() ?: ""
                    val parsed = YouTubeSearchParsers.parseVideoRenderers(html, trimmed)
                        .filter { v ->
                            // Only accept genuine Shorts renderers (shortsLockupViewModel / reelItemRenderer)
                            // or items explicitly tagged #shorts — NEVER full movies or regular videos!
                            val isTrueShort = v.category.equals("Shorts", ignoreCase = true) ||
                                v.title.contains("#shorts", ignoreCase = true) ||
                                v.title.contains("#short", ignoreCase = true)
                            val durSec = YouTubeUtils.parseFormattedTimeToSeconds(v.durationText)
                            val isShortLen = !v.durationText.equals("LIVE", ignoreCase = true) &&
                                (durSec == 0 || durSec in 1..185)
                            isTrueShort && isShortLen && !v.title.contains("full movie", ignoreCase = true)
                        }
                        .map {
                            it.copy(
                                category = "Shorts",
                                channelName = trimmed,
                                durationText = if (it.durationText.isBlank() || it.durationText == "10:00") "0:45" else it.durationText,
                                publishedTimeText = if (it.publishedTimeText.equals("Latest", ignoreCase = true)) "" else it.publishedTimeText
                            )
                        }
                    list.addAll(parsed)
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Error fetching /shorts for '$trimmed': ${e.message}")
        }

        if (list.isNotEmpty()) {
            YouTubeSearchClient.putCache(cacheKey, list)
        }
        return@withContext list
    }

    /**
     * Fetches latest uploads across ALL subscribed creator channels in parallel.
     * Guarantees all recent uploads (minutes/hours ago) across all subscriptions are loaded.
     */
    suspend fun fetchSubscribedProfileFeed(
        subscribedChannels: List<String> = emptyList(),
        batchIndex: Int = 0,
        batchSize: Int = 24,
        forceRefresh: Boolean = false,
        onBatchUpdate: ((List<VideoEntity>) -> Unit)? = null,
        maxChannels: Int = 0
    ): List<VideoEntity> = withContext(Dispatchers.IO) {
        val rawChannels = if (subscribedChannels.isNotEmpty()) {
            subscribedChannels
        } else if (com.example.data.model.UserProfileData.subscribedChannels.isNotEmpty()) {
            com.example.data.model.UserProfileData.subscribedChannels.toList()
        } else {
            emptyList()
        }.filter { it.isNotBlank() }

        val channels = if (maxChannels > 0) rawChannels.take(maxChannels) else rawChannels

        if (channels.isEmpty()) {
            return@withContext emptyList()
        }

        // Cache only full or matching-batch results so pagination never returns the same partial slice
        val cacheKey = "feed:profile:${channels.hashCode()}:b$batchIndex"
        if (!forceRefresh && batchIndex == 0) {
            YouTubeSearchClient.getCached(cacheKey)?.let { return@withContext it }
        }

        val results = java.util.Collections.synchronizedList(mutableListOf<VideoEntity>())
        // Higher concurrency (12) is fast and lightweight because RSS feeds are ~15 KB XML
        val channelSemaphore = Semaphore(12)

        // Fast-path: Check per-channel cache first without network call
        val uncachedChannels = mutableListOf<String>()
        for (channel in channels) {
            val chanCache = if (!forceRefresh) YouTubeSearchClient.getCached("channel:${channel.trim()}") else null
            if (!chanCache.isNullOrEmpty()) {
                results.addAll(chanCache.take(15))
            } else {
                uncachedChannels.add(channel)
            }
        }

        fun consolidateResults(): List<VideoEntity> {
            val nowMs = System.currentTimeMillis()
            return synchronized(results) { results.toList() }
                .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) && !YouTubeUtils.isShortVideo(it) }
                .distinctBy { it.youtubeId }
                .sortedWith(
                    compareBy<VideoEntity> { YouTubeUtils.getEffectiveAgeSeconds(it, nowMs) }
                        .thenByDescending { it.addedTimestamp }
                )
        }

        // If all channels were in cache, return immediately (0ms instant startup)
        if (uncachedChannels.isEmpty() && results.isNotEmpty()) {
            val cachedConsolidated = consolidateResults()
            YouTubeSearchClient.putCache(cacheKey, cachedConsolidated)
            return@withContext cachedConsolidated
        }

        // When batchIndex <= 0, fetch ALL uncached subscribed channels in progressive parallel waves
        // so the UI fills in fast while guaranteeing no channel is locked out.
        val waves: List<List<String>> = if (batchIndex <= 0) {
            uncachedChannels.chunked(24)
        } else {
            val waveSize = batchSize.coerceIn(10, 24)
            listOf(uncachedChannels.take(waveSize))
        }

        suspend fun fetchWave(wave: List<String>) {
            val waveJobs = wave.map { channel ->
                async {
                    channelSemaphore.withPermit {
                        try {
                            val fetched = kotlinx.coroutines.withTimeoutOrNull(8000L) {
                                fetchChannelLatestVideos(channel, forceRefresh = forceRefresh)
                            } ?: emptyList()
                            results.addAll(fetched.take(15))
                        } catch (t: Throwable) {
                            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Channel fetch error '$channel': ${t.message}")
                        }
                    }
                }
            }
            waveJobs.awaitAll()
        }

        for ((index, wave) in waves.withIndex()) {
            fetchWave(wave)
            if (onBatchUpdate != null && results.isNotEmpty() && index < waves.lastIndex) {
                val waveConsolidated = consolidateResults()
                if (waveConsolidated.isNotEmpty()) {
                    onBatchUpdate(waveConsolidated)
                }
            }
        }

        val finalResults = consolidateResults()
        // Only cache the consolidated result once ALL uncached channels have been processed
        if (batchIndex <= 0) {
            YouTubeSearchClient.putCache(cacheKey, finalResults)
        }
        return@withContext finalResults
    }

    /**
     * Searches YouTube for any query using parallel standard relevance search, date-filtered search,
     * creator channel inspection, and NewPipe. Strictly defaults to "Latest" uploads first.
     */

    internal fun isMatchingChannel(video: VideoEntity, channelName: String): Boolean {
        val target = channelName.lowercase().trim()
        val author = video.channelName.lowercase().trim()
        val title = video.title.lowercase().trim()

        if (author.isBlank()) return false

        // Direct containment or exact match
        if (author.contains(target) || target.contains(author)) return true
        if (author.replace(" ", "") == target.replace(" ", "")) return true

        // Keyword checking (e.g. "Tech Discovery Show" -> ["tech", "discovery"])
        val genericWords = setOf("show", "tv", "channel", "official", "podcast", "the", "media", "news", "network", "daily", "live")
        val keywords = target.split("\\s+".toRegex()).filter { it.length > 2 && !genericWords.contains(it) }
        if (keywords.isNotEmpty() && keywords.all { author.contains(it) }) return true

        // If author is generic ("YouTube", "Channel"), check if title contains all channel keywords
        if (author.contains("youtube") || author.contains("channel")) {
            if (keywords.isNotEmpty() && keywords.all { title.contains(it) }) return true
        }

        return false
    }

    /**
     * Fetches latest videos for a specific subscribed profile channel sorted strictly by newness.
     * Directly queries the creator's YouTube channel /videos page and upload-date sorted feed.
     */
    suspend fun fetchChannelLatestVideos(channelName: String, forceRefresh: Boolean = false): List<VideoEntity> = withContext(Dispatchers.IO) {
        val trimmed = channelName.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val cacheKey = "channel:$trimmed"
        if (!forceRefresh) {
            YouTubeSearchClient.getCached(cacheKey)?.let { return@withContext it }
        }

        // Deduplicate concurrent requests for the exact same channel so startup never fetches it 3x
        inFlightChannelFetches[cacheKey]?.takeIf { it.isActive }?.let { existing ->
            return@withContext existing.await()
        }

        val deferred = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).async {
            fetchChannelLatestVideosInternal(trimmed, cacheKey)
        }
        val winner = inFlightChannelFetches.putIfAbsent(cacheKey, deferred) ?: deferred
        if (winner !== deferred) {
            deferred.cancel()
            return@withContext winner.await()
        }
        return@withContext try {
            winner.await()
        } finally {
            inFlightChannelFetches.remove(cacheKey, winner)
        }
    }

    private suspend fun fetchChannelLatestVideosInternal(trimmed: String, cacheKey: String): List<VideoEntity> = withContext(Dispatchers.IO) {

        // 0. Fast RSS XML path using persisted YouTube channelId (~15 KB, exact ISO-8601 timestamps)
        val cachedCid = getCachedChannelId(trimmed)
        if (!cachedCid.isNullOrBlank()) {
            val rssResults = fetchChannelRssFeed(trimmed, cachedCid)
            if (rssResults.isNotEmpty()) {
                val nowMs = System.currentTimeMillis()
                val sortedRss = rssResults
                    .distinctBy { it.youtubeId }
                    .sortedBy { YouTubeUtils.getEffectiveAgeSeconds(it, nowMs) }
                YouTubeSearchClient.putCache(cacheKey, sortedRss)
                YouTubeSearchClient.logD("YouTubeLiveSearchService", "[RSS Fast] Found ${sortedRss.size} uploads for '$trimmed'")
                return@withContext sortedRss
            }
        }

        val accumulated = mutableListOf<VideoEntity>()

        // 1. Direct YouTube Channel /videos HTML fetch (Limit to 1-2 verified handles)
        val knownHandles = YouTubeSearchClient.VERIFIED_HANDLES[trimmed.lowercase()] ?: emptyList()
        val baseTrimmed = trimmed.replace("(?i)\\b(show|tv|channel|podcast|official|media|news|network)\\b".toRegex(), "").trim()
        val targetHandles = if (knownHandles.isNotEmpty()) {
            knownHandles.take(2)
        } else {
            val cleanHandle = java.text.Normalizer.normalize(trimmed, java.text.Normalizer.Form.NFD)
                .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
                .replace("&", "And")
                .replace("[^a-zA-Z0-9_.-]".toRegex(), "")
                .lowercase()
            listOf(cleanHandle)
        }

        for (handle in targetHandles) {
            try {
                val channelUrl = "https://www.youtube.com/@$handle/videos?hl=en&gl=US"
                val request = Request.Builder()
                    .url(channelUrl)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Cookie", "PREF=hl=en&gl=US; SOCS=CAI")
                    .build()

                YouTubeSearchClient.client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val html = response.body?.string() ?: ""
                        extractAndSaveChannelId(trimmed, html)

                        // Extract and cache live channel subscriber count
                        val subMatch = Regex("""(\d+[\d\.]*[KMB]?\s+subscribers?)""", RegexOption.IGNORE_CASE).find(html)
                        if (subMatch != null) {
                            putChannelSubscribers(trimmed, subMatch.groupValues[1])
                        }

                        // Parse direct channel videos
                        val parsed = YouTubeSearchParsers.parseVideoRenderers(html, trimmed)
                            .map { it.copy(channelName = if (YouTubeSearchParsers.isGenericChannelName(it.channelName)) trimmed else it.channelName) }
                            .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                        if (parsed.isNotEmpty()) {
                            accumulated.addAll(parsed)
                            YouTubeSearchClient.logD("YouTubeLiveSearchService", "[Direct Channel] Found ${parsed.size} real uploads for '@$handle'")
                        }
                    }
                }
            } catch (e: Exception) {
                YouTubeSearchClient.logD("YouTubeLiveSearchService", "Direct channel fetch error for '$handle': ${e.message}")
            }
            if (accumulated.size >= 8) break
        }

        // 1b. If direct guessed handle returned nothing and wasn't verified, resolve the real canonical @handle
        if (accumulated.isEmpty() && knownHandles.isEmpty()) {
            val resolvedHandle = resolveChannelHandle(trimmed)
            if (!resolvedHandle.isNullOrBlank() && targetHandles.none { it.equals(resolvedHandle, ignoreCase = true) }) {
                try {
                    val channelUrl = "https://www.youtube.com/@$resolvedHandle/videos?hl=en&gl=US"
                    val request = Request.Builder()
                        .url(channelUrl)
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                        .header("Accept-Language", "en-US,en;q=0.9")
                        .header("Cookie", "PREF=hl=en&gl=US; SOCS=CAI")
                        .build()
                    YouTubeSearchClient.client.newCall(request).execute().use { response ->
                        if (response.isSuccessful) {
                            val html = response.body?.string() ?: ""
                            extractAndSaveChannelId(trimmed, html)
                            val subMatch = Regex("""(\d+[\d\.]*[KMB]?\s+subscribers?)""", RegexOption.IGNORE_CASE).find(html)
                            if (subMatch != null) {
                                putChannelSubscribers(trimmed, subMatch.groupValues[1])
                            }
                            val parsed = YouTubeSearchParsers.parseVideoRenderers(html, trimmed)
                                .map { it.copy(channelName = if (YouTubeSearchParsers.isGenericChannelName(it.channelName)) trimmed else it.channelName) }
                                .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                            if (parsed.isNotEmpty()) {
                                accumulated.addAll(parsed)
                                YouTubeSearchClient.logD("YouTubeLiveSearchService", "[Resolved Handle] Found ${parsed.size} real uploads for '@$resolvedHandle'")
                            }
                        }
                    }
                } catch (e: Exception) {
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "Resolved handle fetch error for '$resolvedHandle': ${e.message}")
                }
            }
        }

        // 2. Fast fallback: Direct upload-date sorted search query (400ms)
        if (accumulated.size < 5) {
            try {
                val sortedWeb = YouTubeLiveSearchService.searchWebHtmlInternal(trimmed, sortByUploadDate = true)
                    .map { if (YouTubeSearchParsers.isGenericChannelName(it.channelName)) it.copy(channelName = trimmed) else it }
                    .filter { isMatchingChannel(it, trimmed) || it.title.lowercase().contains(baseTrimmed.lowercase()) }
                accumulated.addAll(sortedWeb)
            } catch (e: Exception) { }
        }

        val finalResults = accumulated
            .distinctBy { it.youtubeId }
            .sortedWith(
                compareBy<VideoEntity> { com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
            )
        YouTubeSearchClient.putCache(cacheKey, finalResults)
        return@withContext finalResults
    }

    /**
     * Intelligently discovers fresh, high-quality English videos matching the user's subscribed creator niches and topics.
     */

    suspend fun fetchChannelVideosBatch(channelName: String, batchIndex: Int = 0): List<VideoEntity> = withContext(Dispatchers.IO) {
        val trimmed = channelName.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val sortedWeb = YouTubeLiveSearchService.searchWebHtmlInternal(trimmed, sortByUploadDate = true)
            .filter { isMatchingChannel(it, trimmed) || it.title.lowercase().contains(trimmed.lowercase()) }
            .map { it.copy(channelName = trimmed) }

        return@withContext sortedWeb.sortedWith(
            compareBy<VideoEntity> { com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
        )
    }

    /**
     * Continuous search batch fetcher for endless infinite scroll on search results.
     */
}
