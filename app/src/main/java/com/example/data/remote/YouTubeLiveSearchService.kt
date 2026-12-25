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


object YouTubeLiveSearchService {
    private val oEmbedCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    fun isGenericChannelName(name: String): Boolean = YouTubeSearchParsers.isGenericChannelName(name)

    fun isGenericVideoTitle(title: String, youtubeId: String = ""): Boolean =
        YouTubeSearchParsers.isGenericVideoTitle(title, youtubeId)

    internal fun parseVideoRenderers(html: String, defaultCategory: String): List<VideoEntity> =
        YouTubeSearchParsers.parseVideoRenderers(html, defaultCategory)

    suspend fun fetchOEmbedMetadata(videoId: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.length != 11) return@withContext null
        oEmbedCache[cleanId]?.let { return@withContext it }

        try {
            val url = "https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$cleanId&format=json"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .build()
            YouTubeSearchClient.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    if (body.isNotBlank()) {
                        val obj = org.json.JSONObject(body)
                        val author = YouTubeSearchFeedParsers.cleanText(obj.optString("author_name", "").trim())
                        val title = YouTubeSearchFeedParsers.cleanText(obj.optString("title", "").trim())
                        if (author.isNotBlank() && !isGenericChannelName(author)) {
                            val pair = Pair(title, author)
                            oEmbedCache[cleanId] = pair
                            return@withContext pair
                        }
                    }
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "oEmbed lookup error for '$cleanId': ${e.message}")
        }
        null
    }

    suspend fun enrichGenericChannelNames(videos: List<VideoEntity>, maxToEnrich: Int = 15): List<VideoEntity> = withContext(Dispatchers.IO) {
        val targetIds = videos
            .filter { isGenericChannelName(it.channelName) && it.youtubeId.length == 11 }
            .map { it.youtubeId }
            .distinct()
            .take(maxToEnrich)

        if (targetIds.isEmpty()) return@withContext videos

        val sem = Semaphore(6)
        val resolved = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
        kotlinx.coroutines.withTimeoutOrNull(2500L) {
            kotlinx.coroutines.coroutineScope {
                targetIds.map { vid ->
                    async {
                        sem.withPermit {
                            fetchOEmbedMetadata(vid)?.let { meta ->
                                resolved[vid] = meta
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        if (resolved.isEmpty()) return@withContext videos

        videos.map { v ->
            val meta = resolved[v.youtubeId]
            if (meta != null) {
                val (resolvedTitle, resolvedAuthor) = meta
                v.copy(
                    channelName = if (isGenericChannelName(v.channelName)) resolvedAuthor else v.channelName,
                    title = if (isGenericVideoTitle(v.title, v.youtubeId) && resolvedTitle.isNotBlank()) resolvedTitle else v.title
                )
            } else {
                v
            }
        }
    }

    suspend fun fetchSearchContinuationBatch(
        token: String,
        seenIds: MutableSet<String>,
        maxResults: Int = 35,
        searchTokenKey: String? = null
    ): List<VideoEntity> = withContext(Dispatchers.IO) {
        val results = mutableListOf<VideoEntity>()
        try {
            val url = "https://www.youtube.com/youtubei/v1/search?key=${YouTubeSearchClient.innerTubeApiKey}&prettyPrint=false"
            val bodyObj = org.json.JSONObject().apply {
                put("context", org.json.JSONObject().apply {
                    put("client", org.json.JSONObject().apply {
                        put("clientName", "WEB")
                        put("clientVersion", "2.20240901.01.00")
                        put("hl", "en")
                        put("gl", "US")
                    })
                })
                put("continuation", token)
            }
            val requestBody = bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder()
                .url(url)
                .post(requestBody)
                .header("X-YouTube-Client-Name", "1")
                .header("X-YouTube-Client-Version", "2.20240901.01.00")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .build()

            YouTubeSearchClient.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val jsonStr = response.body?.string() ?: ""
                    val jsonObj = org.json.JSONObject(jsonStr)
                    val nextToken = YouTubeSearchParsers.findContinuationToken(jsonObj)
                    // Clear token if YouTube returned no next token or looped back to the same token
                    val safeNext = if (!nextToken.isNullOrBlank() && nextToken != token) nextToken else null
                    YouTubeSearchClient.setSearchToken(searchTokenKey, safeNext)
                    YouTubeSearchParsers.walkJsonTree(jsonObj, seenIds, "YouTube", results, depth = 0)
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "Continuation parsed ${results.size} items, hasNext=${safeNext != null}")
                } else {
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "Continuation HTTP ${response.code}")
                    YouTubeSearchClient.setSearchToken(searchTokenKey, null)
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Continuation fetch error: ${e.message}")
        }
        enrichGenericChannelNames(results)
    }

    /**
     * Normalizes sort option aliases into a single canonical set:
     * "Latest" (default), "Most Viewed", "Longest", "Shortest", "Oldest", "Top Rated", "Relevance".
     * Backwards-compatible with legacy names ("Newest", "Most Popular", "View Count", "Default", "Recommended").
     */
    fun normalizeSortOption(sortOption: String, sortByUploadDate: Boolean = true): String = when {
        sortOption.equals("Most Viewed", ignoreCase = true) ||
        sortOption.equals("Most Popular", ignoreCase = true) ||
        sortOption.equals("View Count", ignoreCase = true) -> "Most Viewed"
        sortOption.equals("Longest", ignoreCase = true) -> "Longest"
        sortOption.equals("Shortest", ignoreCase = true) -> "Shortest"
        sortOption.equals("Oldest", ignoreCase = true) -> "Oldest"
        sortOption.equals("Top Rated", ignoreCase = true) -> "Top Rated"
        sortOption.equals("Relevance", ignoreCase = true) ||
        sortOption.equals("Default", ignoreCase = true) ||
        sortOption.equals("Recommended", ignoreCase = true) -> "Relevance"
        sortOption.equals("Latest", ignoreCase = true) ||
        sortOption.equals("Newest", ignoreCase = true) -> "Latest"
        !sortByUploadDate && sortOption.isBlank() -> "Relevance"
        else -> "Latest" // Default is strictly "Latest"
    }

    /**
     * Searches YouTube for any query using parallel standard relevance search, date-filtered search,
     * upload-date filters (Today/Last Hour), creator channel inspection, and InnerTube continuations.
     * Guaranteed to bring in the latest videos under a day.
     */
    suspend fun searchRealYouTubeVideos(
        query: String,
        sortByUploadDate: Boolean = true,
        forceRefresh: Boolean = false,
        sortOption: String = "Latest",
        timeFilter: String = "Any Time",
        durationFilter: String = "Any Duration",
        typeFilter: String = "All"
    ): List<VideoEntity> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val effectiveSort = normalizeSortOption(sortOption, sortByUploadDate)

        val cacheKey = "search:$trimmed:$effectiveSort:$timeFilter:$durationFilter:$typeFilter"
        if (!forceRefresh) {
            YouTubeSearchClient.getCached(cacheKey)?.let { return@withContext it }
        }

        val results = java.util.Collections.synchronizedList(mutableListOf<VideoEntity>())

        val isTodayRequested = timeFilter.contains("24h", ignoreCase = true) ||
                              timeFilter.contains("today", ignoreCase = true) ||
                              timeFilter.contains("last 24", ignoreCase = true)
        val isHourRequested = timeFilter.contains("hour", ignoreCase = true)
        val isWeekRequested = timeFilter.contains("week", ignoreCase = true)
        val isMonthRequested = timeFilter.contains("month", ignoreCase = true)
        val isYearRequested = timeFilter.contains("year", ignoreCase = true)

        val durationSpParam = when {
            durationFilter.contains("Under 4", ignoreCase = true) ||
            durationFilter.contains("< 4", ignoreCase = true) ||
            durationFilter.contains("Short", ignoreCase = true) -> "&sp=EgIYAQ%253D%253D"
            durationFilter.contains("4 - 20", ignoreCase = true) ||
            durationFilter.contains("4–20", ignoreCase = true) ||
            durationFilter.contains("4-20", ignoreCase = true) ||
            durationFilter.contains("Med", ignoreCase = true) -> "&sp=EgIYAw%253D%253D"
            durationFilter.contains("Over 20", ignoreCase = true) ||
            durationFilter.contains("> 20", ignoreCase = true) ||
            durationFilter.contains("Long", ignoreCase = true) -> "&sp=EgIYAg%253D%253D"
            else -> null
        }
        val typeSpParam = when {
            typeFilter.equals("Live", ignoreCase = true) -> "&sp=EgJAAQ%253D%253D"
            typeFilter.equals("Shorts", ignoreCase = true) -> "&sp=EgIYAQ%253D%253D"
            else -> null
        }

        val jobs = mutableListOf<kotlinx.coroutines.Job>()

        // When a duration or type filter is active, let the server-side filtered search own the continuation token
        // so every continuation page returns 100% matching videos instead of trickling 1-by-1 through client filtering.
        val hasDurationOrTypeSp = (durationSpParam != null) ||
            (effectiveSort == "Longest") ||
            (effectiveSort == "Shortest") ||
            (typeSpParam != null)
        val baseSearchTokenKey = if (hasDurationOrTypeSp) null else cacheKey

        if (isTodayRequested) {
            // Priority: YouTube Today filter (&sp=EgIIAg%253D%253D) and Today + Upload Date (&sp=CAISBBABGAE%253D)
            jobs.add(async {
                try {
                    val today = searchWebHtmlInternal(trimmed, customSortParam = "&sp=EgIIAg%253D%253D", searchTokenKey = baseSearchTokenKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(today)
                } catch (e: Exception) { }
            })
            jobs.add(async {
                try {
                    val todaySorted = searchWebHtmlInternal(trimmed, customSortParam = "&sp=CAISBBABGAE%253D", searchTokenKey = baseSearchTokenKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(todaySorted)
                } catch (e: Exception) { }
            })
        } else if (isHourRequested) {
            jobs.add(async {
                try {
                    val lastHour = searchWebHtmlInternal(trimmed, customSortParam = "&sp=EgIIAQ%253D%253D", searchTokenKey = baseSearchTokenKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(lastHour)
                } catch (e: Exception) { }
            })
        } else if (isWeekRequested) {
            jobs.add(async {
                try {
                    val thisWeek = searchWebHtmlInternal(trimmed, customSortParam = "&sp=EgIIAw%253D%253D", searchTokenKey = baseSearchTokenKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(thisWeek)
                } catch (e: Exception) { }
            })
        } else if (isMonthRequested) {
            jobs.add(async {
                try {
                    val thisMonth = searchWebHtmlInternal(trimmed, customSortParam = "&sp=EgIIBA%253D%253D", searchTokenKey = baseSearchTokenKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(thisMonth)
                } catch (e: Exception) { }
            })
        } else if (isYearRequested) {
            jobs.add(async {
                try {
                    val thisYear = searchWebHtmlInternal(trimmed, customSortParam = "&sp=EgIIBQ%253D%253D", searchTokenKey = baseSearchTokenKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(thisYear)
                } catch (e: Exception) { }
            })
        } else if (effectiveSort == "Latest") {
            // Ultra-fast targeted query: single upload-date sorted search provides the freshest videos without flooding the network
            jobs.add(async {
                try {
                    val dateSorted = searchWebHtmlInternal(trimmed, sortByUploadDate = true, searchTokenKey = baseSearchTokenKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(dateSorted)
                } catch (e: Exception) {
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "Date search error: ${e.message}")
                }
            })
        } else if (effectiveSort == "Most Viewed") {
            jobs.add(async {
                try {
                    val pop = searchWebHtmlInternal(trimmed, customSortParam = "&sp=CAMSAhAB", searchTokenKey = baseSearchTokenKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(pop)
                } catch (e: Exception) {
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "Most Viewed search error: ${e.message}")
                }
            })
        } else if (effectiveSort == "Top Rated") {
            jobs.add(async {
                try {
                    val rated = searchWebHtmlInternal(trimmed, customSortParam = "&sp=CAE%253D", searchTokenKey = baseSearchTokenKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(rated)
                } catch (e: Exception) {
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "Top Rated search error: ${e.message}")
                }
            })
        } else {
            jobs.add(async {
                try {
                    val std = searchWebHtmlInternal(trimmed, sortByUploadDate = false, searchTokenKey = baseSearchTokenKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(std)
                } catch (e: Exception) {
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "Std search error: ${e.message}")
                }
            })
        }

        // Parallel server-side duration / content-type fetch when active so matching videos populate results
        val effectiveDurationOrLengthSp = durationSpParam ?: when (effectiveSort) {
            "Longest" -> "&sp=EgIYAg%253D%253D"
            "Shortest" -> "&sp=EgIYAQ%253D%253D"
            else -> null
        }
        if (effectiveDurationOrLengthSp != null) {
            jobs.add(async {
                try {
                    val durFiltered = searchWebHtmlInternal(trimmed, customSortParam = effectiveDurationOrLengthSp, searchTokenKey = cacheKey)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(durFiltered)
                } catch (e: Exception) { }
            })
        }
        if (typeSpParam != null && typeSpParam != effectiveDurationOrLengthSp) {
            jobs.add(async {
                try {
                    val typeFiltered = searchWebHtmlInternal(trimmed, customSortParam = typeSpParam, searchTokenKey = if (effectiveDurationOrLengthSp == null) cacheKey else null)
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    results.addAll(typeFiltered)
                } catch (e: Exception) { }
            })
        }

        // Job C: Channel upload search ONLY if query explicitly targets a known handle or starts with '@'
        val lower = trimmed.lowercase()
        val isLikelyCreator = trimmed.startsWith("@") || YouTubeSearchClient.VERIFIED_HANDLES.containsKey(lower)
        if (isLikelyCreator) {
            jobs.add(async {
                try {
                    val ch = fetchChannelLatestVideos(trimmed.removePrefix("@"), forceRefresh = forceRefresh)
                    results.addAll(ch)
                } catch (e: Exception) {
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "Channel search error: ${e.message}")
                }
            })
        }

        jobs.forEach { it.join() }

        // Fast fallback: If date sort returned very few unique results, supplement with standard search
        val distinctAfterJobs = results.map { it.youtubeId }.toSet().size
        if (distinctAfterJobs < 8 && effectiveSort == "Latest") {
            try {
                val stdFallback = searchWebHtmlInternal(trimmed, sortByUploadDate = false, searchTokenKey = cacheKey)
                    .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                results.addAll(stdFallback)
            } catch (e: Exception) {
                YouTubeSearchClient.logD("YouTubeLiveSearchService", "Std fallback error: ${e.message}")
            }
        }

        // If continuation token was saved for this query and we need more videos, fetch continuation batch to fill up to 60+ items
        val token = YouTubeSearchClient.getSearchToken(cacheKey)
        val distinctBeforeCont = results.map { it.youtubeId }.toSet().size
        if (distinctBeforeCont < 40 && !token.isNullOrBlank()) {
            try {
                val seenSet = results.map { it.youtubeId }.toMutableSet()
                val contBatch = fetchSearchContinuationBatch(token, seenSet, maxResults = 35, searchTokenKey = cacheKey)
                results.addAll(contBatch)
            } catch (e: Exception) {
                YouTubeSearchClient.logD("YouTubeLiveSearchService", "Search continuation error: ${e.message}")
            }
        }

        // Fallback: If still few unique results, try NewPipe
        val distinctBeforeNewPipe = results.map { it.youtubeId }.toSet().size
        if (distinctBeforeNewPipe < 5) {
            try {
                val service = org.schabi.newpipe.extractor.ServiceList.YouTube
                val extractor = service.getSearchExtractor(trimmed)
                extractor.fetchPage()
                val page = extractor.initialPage
                for (item in page.items) {
                    if (item is org.schabi.newpipe.extractor.stream.StreamInfoItem) {
                        val vidId = com.example.util.YouTubeUtils.extractVideoId(item.url) ?: item.url.substringAfter("v=").take(11)
                        if (vidId.isNotBlank() && vidId.length == 11) {
                            val durSec = item.duration
                            val durFormatted = if (durSec > 0) {
                                String.format("%d:%02d", durSec / 60, durSec % 60)
                            } else "0:00"

                            val title = item.name ?: "YouTube Video"
                            val channel = item.uploaderName ?: "YouTube"

                            if (!YouTubeUtils.isForeignLanguageContent(title, channel)) {
                                results.add(
                                    VideoEntity(
                                        youtubeId = vidId,
                                        title = title,
                                        channelName = channel,
                                        thumbnailUrl = item.thumbnails.firstOrNull()?.url ?: com.example.util.YouTubeUtils.getThumbnailUrl(vidId),
                                        durationText = durFormatted,
                                        category = "YouTube",
                                        publishedTimeText = item.textualUploadDate ?: "",
                                        viewCountText = if (item.viewCount >= 0) com.example.util.YouTubeUtils.formatViewCount(item.viewCount) else ""
                                    )
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) { }
        }

        val distinctList = results.distinctBy { it.youtubeId }

        val finalResults = when (effectiveSort) {
            "Most Viewed" -> {
                distinctList.sortedWith(
                    compareByDescending<VideoEntity> { YouTubeUtils.parseViewCount(it.viewCountText) }
                        .thenBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                )
            }
            "Oldest" -> {
                distinctList.sortedWith(
                    compareByDescending<VideoEntity> { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                        .thenBy { it.addedTimestamp }
                )
            }
            "Longest" -> {
                distinctList.sortedWith(
                    compareByDescending<VideoEntity> { YouTubeUtils.parseFormattedTimeToSeconds(it.durationText) }
                        .thenByDescending { YouTubeUtils.parseViewCount(it.viewCountText) }
                )
            }
            "Shortest" -> {
                distinctList.sortedWith(
                    compareBy<VideoEntity> {
                        val sec = YouTubeUtils.parseFormattedTimeToSeconds(it.durationText)
                        if (sec > 0) sec else Int.MAX_VALUE
                    }.thenBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                )
            }
            "Relevance", "Top Rated" -> {
                distinctList
            }
            else -> {
                // "Latest" (Default): Strictly sort by elapsed seconds ascending (0s = newest upload at top)
                distinctList.sortedWith(
                    compareBy<VideoEntity> { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
                        .thenByDescending { it.addedTimestamp }
                )
            }
        }

        val enrichedResults = enrichGenericChannelNames(finalResults)
        YouTubeSearchClient.logD("YouTubeLiveSearchService", "searchRealYouTubeVideos('$trimmed', sort=$effectiveSort) -> ${enrichedResults.size} videos")
        YouTubeSearchClient.putCache(cacheKey, enrichedResults)
        return@withContext enrichedResults
    }

    /**
     * Dedicated category feed fetcher that queries category-specific creators and topics
     * in parallel and sorts strictly by latest upload date.
     */

    suspend fun searchRealYouTubeVideosBatch(
        query: String,
        batchIndex: Int = 0,
        sortOption: String = "Latest",
        timeFilter: String = "Any Time",
        durationFilter: String = "Any Duration",
        typeFilter: String = "All",
        existingIds: Set<String> = emptySet()
    ): List<VideoEntity> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val normalized = normalizeSortOption(sortOption)
        val cacheKey = "search:$trimmed:$normalized:$timeFilter:$durationFilter:$typeFilter"
        val seenIds = existingIds.toMutableSet()

        // Try up to 3 consecutive continuation pages for this exact query until we find fresh results
        var attempts = 0
        while (attempts < 3) {
            val token = YouTubeSearchClient.getSearchToken(cacheKey)
            if (token.isNullOrBlank()) break
            attempts++
            val continuationBatch = fetchSearchContinuationBatch(
                token = token,
                seenIds = seenIds,
                maxResults = 35,
                searchTokenKey = cacheKey
            ).filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) && it.youtubeId !in existingIds }
            if (continuationBatch.isNotEmpty()) {
                return@withContext continuationBatch
            }
        }

        // Fallback: broader query variations (freshly fetched, cycling through deep catalog slices)
        val variations = listOf(
            "$trimmed 2026",
            "$trimmed 2025",
            "$trimmed 2024",
            "$trimmed full",
            "$trimmed interview",
            "$trimmed live",
            "$trimmed seminar",
            "$trimmed workshop",
            "$trimmed podcast",
            "$trimmed talk",
            "latest $trimmed",
            "best $trimmed",
            "$trimmed archive",
            "$trimmed official",
            "$trimmed channel"
        )
        val startIdx = if (batchIndex <= 0) 0 else (batchIndex - 1)
        for (step in 0 until 2) {
            val targetQuery = variations[(startIdx + step) % variations.size]
            val fetched = searchRealYouTubeVideos(
                query = targetQuery,
                sortByUploadDate = (normalized == "Latest"),
                forceRefresh = false,
                sortOption = normalized,
                timeFilter = timeFilter,
                durationFilter = durationFilter,
                typeFilter = typeFilter
            ).filter { it.youtubeId !in existingIds }
            if (fetched.isNotEmpty()) {
                return@withContext fetched
            }
        }
        return@withContext emptyList()
    }


    internal fun searchWebHtmlInternal(
        query: String,
        sortByUploadDate: Boolean = false,
        customSortParam: String? = null,
        searchTokenKey: String? = null
    ): List<VideoEntity> {
        try {
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val sortParam = customSortParam ?: if (sortByUploadDate) "&sp=CAISAhAB" else ""
            val url = "https://www.youtube.com/results?search_query=$encodedQuery$sortParam&hl=en&gl=US"

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "PREF=hl=en&gl=US; SOCS=CAI")
                .build()

            YouTubeSearchClient.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val html = response.body?.string() ?: ""
                    val parsed = YouTubeSearchParsers.parseVideoRenderers(html, "YouTube", captureSearchToken = true, searchTokenKey = searchTokenKey)
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "searchWebHtmlInternal('$query', sp='$sortParam') -> ${parsed.size} videos (html=${html.length})")
                    if (parsed.isNotEmpty()) return parsed
                } else {
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "searchWebHtmlInternal('$query') HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Search web error for '$query': ${e.message}")
        }
        return emptyList()
    }


    fun getCached(key: String, forceRefresh: Boolean = false): List<VideoEntity>? =
        YouTubeSearchClient.getCached(key, forceRefresh)

    fun putCache(key: String, data: List<VideoEntity>) =
        YouTubeSearchClient.putCache(key, data)

    fun clearCache() = YouTubeSearchClient.clearCache()

    suspend fun resolveChannelHandle(channelName: String): String? =
        YouTubeChannelFeedService.resolveChannelHandle(channelName)

    fun getChannelSubscribers(channelName: String): String? =
        YouTubeChannelFeedService.getChannelSubscribers(channelName)

    fun putChannelSubscribers(channelName: String, subscriberText: String) =
        YouTubeChannelFeedService.putChannelSubscribers(channelName, subscriberText)

    suspend fun fetchChannelSubscriberCount(channelName: String): String =
        YouTubeChannelFeedService.fetchChannelSubscriberCount(channelName)

    suspend fun fetchVideoStats(videoId: String): Pair<String, String>? =
        YouTubeChannelFeedService.fetchVideoStats(videoId)

    suspend fun fetchChannelShorts(channelName: String, forceRefresh: Boolean = false): List<VideoEntity> =
        YouTubeChannelFeedService.fetchChannelShorts(channelName, forceRefresh)

    fun initChannelCache(context: android.content.Context) =
        YouTubeChannelFeedService.init(context)

    suspend fun fetchSubscribedProfileFeed(subscribedChannels: List<String> = emptyList(), batchIndex: Int = 0, batchSize: Int = 24, forceRefresh: Boolean = false, onBatchUpdate: ((List<VideoEntity>) -> Unit)? = null, maxChannels: Int = 0): List<VideoEntity> =
        YouTubeChannelFeedService.fetchSubscribedProfileFeed(subscribedChannels, batchIndex, batchSize, forceRefresh, onBatchUpdate, maxChannels)

    suspend fun fetchCategoryFeed(category: String, forceRefresh: Boolean = false): List<VideoEntity> =
        YouTubeShortsAndDiscoveryService.fetchCategoryFeed(category, forceRefresh)

    suspend fun fetchChannelLatestVideos(channelName: String, forceRefresh: Boolean = false): List<VideoEntity> =
        YouTubeChannelFeedService.fetchChannelLatestVideos(channelName, forceRefresh)

    suspend fun fetchIntelligentDiscoveryVideos(subscribedChannels: List<String>, forceRefresh: Boolean = false): List<VideoEntity> =
        YouTubeShortsAndDiscoveryService.fetchIntelligentDiscoveryVideos(subscribedChannels, forceRefresh)

    suspend fun fetchChannelVideosBatch(channelName: String, batchIndex: Int = 0): List<VideoEntity> =
        YouTubeChannelFeedService.fetchChannelVideosBatch(channelName, batchIndex)

    suspend fun fetchHomeRecommendationFeed(forceRefresh: Boolean = false): List<VideoEntity> =
        YouTubeShortsAndDiscoveryService.fetchHomeRecommendationFeed(forceRefresh)

    suspend fun fetchShortsFeed(subscribedChannels: List<String> = emptyList()): List<VideoEntity> =
        YouTubeShortsAndDiscoveryService.fetchShortsFeed(subscribedChannels)
}
