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


internal object YouTubeShortsAndDiscoveryService {
    suspend fun fetchCategoryFeed(category: String, forceRefresh: Boolean = false): List<VideoEntity> = withContext(Dispatchers.IO) {
        val cacheKey = "category:$category"
        if (!forceRefresh) {
            YouTubeSearchClient.getCached(cacheKey)?.let { return@withContext it }
        }

        val topicQueries = when (category) {
            "Tech & Code" -> listOf(
                "Matthew Berman",
                "AI Revolution",
                "Two Bit da Vinci",
                "Anastasi In Tech",
                "Matt Wolfe",
                "Sabine Hossenfelder",
                "Nerdy Rodent",
                "The Robotics State",
                "Fireship",
                "Tech AI coding breakthrough news"
            )
            "Tutorials" -> listOf(
                "Warren Smith - Secret Scholar",
                "Julian Goldie SEO",
                "freeCodeCamp",
                "How to tutorial guide 2026",
                "Tutorial coding step by step"
            )
            "Gaming" -> listOf(
                "ClashIQ",
                "IGN gaming walkthrough 4K",
                "Gaming news update today",
                "PlayStation gameplay 4K"
            )
            "Music" -> listOf(
                "Official music video 2026",
                "Billboard top hits new release",
                "Vevo official music video"
            )
            "Focus & Ambient" -> listOf(
                "Lofi hip hop radio live stream",
                "Ambient study music deep focus 4K",
                "Focus ambient soundscape"
            )
            else -> listOf(category, "$category tutorial", "$category", "$category latest")
        }

        val results = java.util.Collections.synchronizedList(mutableListOf<VideoEntity>())
        val jobs = topicQueries.map { q ->
            async {
                try {
                    val fetched = YouTubeLiveSearchService.searchRealYouTubeVideos(q, sortByUploadDate = true, forceRefresh = forceRefresh)
                    results.addAll(fetched.take(8))
                } catch (e: Exception) {
                    YouTubeSearchClient.logD("YouTubeLiveSearchService", "Category search error for '$q': ${e.message}")
                }
            }
        }
        jobs.awaitAll()

        val finalResults = results
            .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
            .distinctBy { it.youtubeId }
            .map { it.copy(category = category) }
            .sortedWith(
                compareBy<VideoEntity> { com.example.util.YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) }
            )
        YouTubeSearchClient.putCache(cacheKey, finalResults)
        return@withContext finalResults
    }


    suspend fun fetchIntelligentDiscoveryVideos(subscribedChannels: List<String>, forceRefresh: Boolean = false): List<VideoEntity> = withContext(Dispatchers.IO) {
        val cacheKey = "discovery:intelligent"
        if (!forceRefresh) {
            YouTubeSearchClient.getCached(cacheKey)?.let { return@withContext it }
        }

        val results = mutableListOf<VideoEntity>()
        val targetQueries = mutableListOf<String>()

        if (subscribedChannels.isNotEmpty()) {
            val sample = subscribedChannels.shuffled().take(3)
            sample.forEach { creator ->
                targetQueries.add("$creator discussion interview")
                targetQueries.add("$creator latest guest")
            }
        }
        targetQueries.addAll(listOf(
            "AI agents breakthrough news 2026",
            "Science documentary discovery",
            "Space exploration documentary",
            "World of AI latest deep dive",
            "Veritasium scientific breakthrough",
            "Technology future innovations"
        ))

        for (q in targetQueries.shuffled().take(4)) {
            try {
                val list = YouTubeLiveSearchService.searchRealYouTubeVideos(q, sortByUploadDate = true, forceRefresh = forceRefresh)
                results.addAll(list.take(4))
            } catch (e: Exception) { }
        }

        val finalResults = results
            .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
            .distinctBy { it.youtubeId }

        YouTubeSearchClient.putCache(cacheKey, finalResults)
        return@withContext finalResults
    }

    /**
     * Continuous search batch fetcher for endless infinite scroll on channel uploads.
     */

    suspend fun fetchHomeRecommendationFeed(forceRefresh: Boolean = false): List<VideoEntity> = withContext(Dispatchers.IO) {
        val cacheKey = "home:recommendation"
        if (!forceRefresh) {
            YouTubeSearchClient.getCached(cacheKey)?.let { return@withContext it }
        }

        try {
            val url = "https://www.youtube.com?hl=en&gl=US"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "PREF=hl=en&gl=US; SOCS=CAI")
                .build()

            YouTubeSearchClient.client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val html = response.body?.string() ?: ""
                    val parsed = YouTubeSearchParsers.parseVideoRenderers(html, "Recommended")
                        .filter { !YouTubeUtils.isForeignLanguageContent(it.title, it.channelName) }
                    if (parsed.isNotEmpty()) {
                        val enriched = YouTubeLiveSearchService.enrichGenericChannelNames(parsed)
                        YouTubeSearchClient.putCache(cacheKey, enriched)
                        return@withContext enriched
                    }
                }
            }
        } catch (e: Exception) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Home feed fetch error: ${e.message}")
        }
        return@withContext emptyList()
    }


    suspend fun fetchShortsFeed(subscribedChannels: List<String> = emptyList()): List<VideoEntity> = withContext(Dispatchers.IO) {
        val channels = if (subscribedChannels.isNotEmpty()) {
            subscribedChannels
        } else if (com.example.data.model.UserProfileData.subscribedChannels.isNotEmpty()) {
            com.example.data.model.UserProfileData.subscribedChannels.toList()
        } else {
            emptyList()
        }

        val candidateChannels = mutableListOf<String>()
        val isUserSubscribed = channels.isNotEmpty()

        if (isUserSubscribed) {
            // Exclusively use user's subscribed creators!
            candidateChannels.addAll(channels.shuffled().take(12))
        } else {
            // ONLY fallback to curated creators if user has ZERO subscriptions configured
            val curatedCreators = listOf(
                "Veritasium",
                "MKBHD",
                "Daily Dose of Internet",
                "Cleo Abram",
                "Fireship",
                "Matt Wolfe",
                "Two Minute Papers",
                "Mark Rober",
                "Colin and Samir",
                "Gordon Ramsay",
                "BBC News"
            )
            candidateChannels.addAll(curatedCreators.shuffled().take(6))
        }

        val channelShortsMap = java.util.Collections.synchronizedMap(mutableMapOf<String, MutableList<VideoEntity>>())
        val shortsSemaphore = kotlinx.coroutines.sync.Semaphore(6)

        val jobs = candidateChannels.map { creator ->
            async {
                shortsSemaphore.withPermit {
                    val creatorShorts = mutableListOf<VideoEntity>()
                    try {
                        // 1. Directly fetch creator's actual Shorts tab (https://www.youtube.com/@handle/shorts)
                        // This guarantees 100% genuine, brand-new Shorts in chronological upload order!
                        val directShorts = try {
                            YouTubeChannelFeedService.fetchChannelShorts(creator)
                        } catch (e: Exception) {
                            emptyList()
                        }
                        if (directShorts.isNotEmpty()) {
                            creatorShorts.addAll(directShorts.take(10))
                        }

                        // 2. If channel didn't return direct shorts, fallback to YouTube date-sorted search
                        if (creatorShorts.isEmpty()) {
                            val query = "$creator #shorts"
                            val searchResults = try {
                                YouTubeLiveSearchService.searchWebHtmlInternal(query, sortByUploadDate = true)
                            } catch (e: Exception) {
                                emptyList()
                            }

                            val maxAgeSeconds = 180L * 86400L // STRICT 6-month cutoff: NEVER accept 3-year-old videos!
                            for (v in searchResults) {
                                val hasShortsTag = v.title.contains("#shorts", ignoreCase = true) ||
                                                   v.title.contains("#short", ignoreCase = true)
                                val isExplicitShort = v.category.equals("Shorts", ignoreCase = true) || hasShortsTag
                                val durationSec = YouTubeUtils.parseFormattedTimeToSeconds(v.durationText)
                                val isShortDuration = durationSec in 1..185 || durationSec == 0 || v.durationText.isBlank()
                                val matchesCreator = !isUserSubscribed || YouTubeChannelFeedService.isMatchingChannel(v, creator)
                                val elapsedSec = YouTubeUtils.parsePublishedTimeToSeconds(v.publishedTimeText)

                                if (isExplicitShort && isShortDuration && matchesCreator &&
                                    elapsedSec <= maxAgeSeconds &&
                                    !YouTubeUtils.isForeignLanguageContent(v.title, v.channelName)) {
                                    creatorShorts.add(
                                        v.copy(
                                            category = "Shorts",
                                            channelName = if (YouTubeSearchParsers.isGenericChannelName(v.channelName)) creator else v.channelName,
                                            durationText = if (v.durationText.isBlank() || v.durationText == "10:00") "0:45" else v.durationText
                                        )
                                    )
                                }
                            }
                        }
                    } catch (e: Exception) {
                        YouTubeSearchClient.logD("YouTubeLiveSearchService", "Error fetching shorts for '$creator': ${e.message}")
                    }

                    if (creatorShorts.isNotEmpty()) {
                        // Strictly filter out any video older than 180 days (~6 months)
                        val maxAgeSeconds = 180L * 86400L
                        val recentShorts = creatorShorts
                            .distinctBy { it.youtubeId }
                            .filter {
                                val elapsedSec = YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText)
                                elapsedSec <= maxAgeSeconds || it.publishedTimeText.isBlank()
                            }
                            .sortedWith(compareBy { YouTubeUtils.parsePublishedTimeToSeconds(it.publishedTimeText) })

                        if (recentShorts.isNotEmpty()) {
                            channelShortsMap[creator] = recentShorts.toMutableList()
                        }
                    }
                }
            }
        }
        jobs.awaitAll()

        // Fallback if subscribed channels don't produce shorts: supplement with curated tech/science shorts
        if (channelShortsMap.isEmpty()) {
            val curated = listOf("MKBHD", "Veritasium", "Fireship", "Cleo Abram", "Matt Wolfe")
            for (c in curated) {
                try {
                    val s = YouTubeChannelFeedService.fetchChannelShorts(c).take(4)
                    if (s.isNotEmpty()) {
                        channelShortsMap[c] = s.toMutableList()
                    }
                } catch (e: Exception) { }
            }
        }

        // Interleave shorts across channels chronologically:
        // Round 1: newest short from channel A, newest from channel B, newest from channel C...
        // Round 2: 2nd newest from channel A, 2nd newest from channel B...
        val accumulated = mutableListOf<VideoEntity>()
        val channelQueues = channelShortsMap.values.map { it.toMutableList() }.filter { it.isNotEmpty() }.toMutableList()

        while (channelQueues.isNotEmpty()) {
            val iter = channelQueues.iterator()
            while (iter.hasNext()) {
                val q = iter.next()
                if (q.isNotEmpty()) {
                    accumulated.add(q.removeAt(0))
                }
                if (q.isEmpty()) {
                    iter.remove()
                }
            }
        }

        return@withContext accumulated.distinctBy { it.youtubeId }
    }

}
