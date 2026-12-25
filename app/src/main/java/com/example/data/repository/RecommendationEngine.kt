package com.example.data.repository

import com.example.data.model.VideoEntity
import com.example.util.YouTubeUtils

data class AlgorithmSettings(
    val creatorWeight: Float = 0.7f,        // 0.0 to 1.0 (Importance of favorite creators)
    val discoveryRatio: Float = 0.2f,       // 0.0 to 1.0 (Fresh discoveries vs familiar topics)
    val shortsMode: String = "Carousel",     // "Carousel", "Hidden", "Separate"
    val minDurationMinutes: Int = 0,        // 0, 3, 5, 10 minutes
    val freshnessDecay: String = "Medium",   // "Slow", "Medium", "Fast"
    val autoDeleteDownloads: String = "Never", // "Never", "24h", "48h", "7d", "30d", "Watched"
    val downloadResolution: String = "720p",   // "1080p", "720p", "480p", "360p"
    val blockedKeywords: List<String> = emptyList(), // Custom keywords/channels permanently excluded
    val boostedTopics: List<String> = emptyList(),     // Custom topics/creators prioritized at the top
    val demotedCreators: List<String> = emptyList(),   // Downvoted creators placed lower in algorithm
    val subscriptionLimit: Int = 20                   // Max active subscriptions on phone (prevents sluggishness, default 20)
)

object RecommendationEngine {

    private val SPACE_REGEX = Regex("""\s+""")

    private data class ScoredVideo(
        val video: VideoEntity,
        val score: Float,
        val ageSeconds: Long
    )

    // Boredom Detection state (tracked 100% locally on device)
    private var consecutiveShortSkips = 0

    fun recordVideoWatchedDuration(durationSec: Int) {
        if (durationSec < 20) {
            consecutiveShortSkips++
        } else {
            consecutiveShortSkips = 0
        }
    }

    val isBoredomModeActive: Boolean
        get() = consecutiveShortSkips >= 3

    /**
     * Efficiently determines user-facing transparency reasons for a batch of videos.
     * Precomputes sets once to achieve O(N) performance without main thread choking.
     */
    fun getRecommendationReasons(
        videos: List<VideoEntity>,
        favorites: List<VideoEntity>,
        watchHistory: List<VideoEntity>
    ): Map<String, String> {
        if (videos.isEmpty()) return emptyMap()

        val favIds = favorites.map { it.youtubeId }.toSet()
        val subscribedSet = com.example.data.model.UserProfileData.subscribedChannels
            .map { it.lowercase().trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val watchedChannels = watchHistory
            .map { it.channelName.lowercase().trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val isBoredom = isBoredomModeActive

        val result = HashMap<String, String>(videos.size)
        for (video in videos) {
            if (video.lastPositionSeconds > 0) {
                result[video.youtubeId] = "🕒 Continue Watching"
                continue
            }
            if (video.isFavorite || video.youtubeId in favIds) {
                result[video.youtubeId] = "⭐ Saved Favorite"
                continue
            }
            if (video.isWatchLater) {
                result[video.youtubeId] = "🔖 Saved Watch Later"
                continue
            }

            val chanLower = video.channelName.lowercase().trim()
            val isSubscribedProfileChannel = chanLower in subscribedSet || subscribedSet.any { sub ->
                sub.contains(chanLower) || (chanLower.length >= 3 && chanLower.contains(sub))
            }
            if (isSubscribedProfileChannel) {
                result[video.youtubeId] = "💡 Subscribed Channel"
                continue
            }

            if (chanLower in watchedChannels) {
                result[video.youtubeId] = "🔥 Channel You Enjoy"
                continue
            }

            if (isBoredom) {
                result[video.youtubeId] = "✨ Fresh Topic Exploration"
                continue
            }

            result[video.youtubeId] = "📈 Popular Recommendation"
        }
        return result
    }

    /**
     * Determines user-facing transparency reason for why a video is recommended.
     */
    fun getRecommendationReason(
        video: VideoEntity,
        favorites: List<VideoEntity>,
        watchHistory: List<VideoEntity>
    ): String {
        return getRecommendationReasons(listOf(video), favorites, watchHistory)[video.youtubeId] ?: "📈 Popular Recommendation"
    }

    /**
     * Calculates personal relevance score for a list of videos based on user settings and activity.
     */
    fun scoreAndRankVideos(
        videos: List<VideoEntity>,
        favorites: List<VideoEntity>,
        watchHistory: List<VideoEntity>,
        mutedChannels: List<com.example.data.model.MutedChannelEntity> = emptyList(),
        dislikedVideoIds: Set<String> = emptySet(),
        settings: AlgorithmSettings
    ): List<VideoEntity> {
        if (videos.isEmpty()) return emptyList()

        val mutedNames = mutedChannels.map { it.channelName.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val blockedLower = settings.blockedKeywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val boostedLower = settings.boostedTopics.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val demotedLower = settings.demotedCreators.map { it.trim().lowercase() }.filter { it.isNotEmpty() }

        val watchedIds = watchHistory.filter { it.lastWatchedTimestamp > 0L || it.lastPositionSeconds > 0 }.map { it.youtubeId }.toSet()

        val unmutedVideos = videos.filter { video ->
            if (video.youtubeId in dislikedVideoIds) return@filter false
            if (video.youtubeId in watchedIds) return@filter false
            val titleLower = video.title.lowercase()
            val chanLower = video.channelName.trim().lowercase()
            chanLower !in mutedNames &&
            mutedNames.none { it == chanLower || (it.length >= 3 && chanLower.contains(it)) } &&
            !YouTubeUtils.isForeignLanguageContent(video.title, video.channelName) &&
            blockedLower.none { blk -> titleLower.contains(blk) || chanLower.contains(blk) }
        }

        // 1. Identify top favorite channels
        val topChannels = (favorites.map { it.channelName } + watchHistory.map { it.channelName })
            .groupingBy { it }
            .eachCount()

        // 2. Identify top watched keywords in titles
        val topKeywords = watchHistory
            .flatMap { it.title.lowercase().split(SPACE_REGEX) }
            .filter { it.length > 3 && it !in setOf("video", "with", "this", "that", "from", "2026", "youtube") }
            .groupingBy { it }
            .eachCount()

        val subscribedProfileChannels = com.example.data.model.UserProfileData.subscribedChannels
            .map { it.lowercase().trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val nowMs = System.currentTimeMillis()
        val scoredList = unmutedVideos.map { video ->
            var score = 50.0f

            // A. Favorite & Watch Later Boost
            if (video.isFavorite) score += 40.0f
            if (video.isWatchLater) score += 25.0f

            // B. User Boosted Topics & Creators (Top Priority)
            val titleLower = video.title.lowercase()
            val chanLower = video.channelName.lowercase()
            val catLower = video.category.lowercase()
            if (boostedLower.any { bst -> titleLower.contains(bst) || chanLower.contains(bst) || catLower.contains(bst) }) {
                score += 90.0f
            }

            // C. Creator & Subscribed Profile Channel Boost
            val isSubscribedProfileChannel = chanLower in subscribedProfileChannels || subscribedProfileChannels.any {
                it.contains(chanLower) || (chanLower.length >= 3 && chanLower.contains(it))
            }
            if (isSubscribedProfileChannel) {
                score += 80.0f * settings.creatorWeight
            }

            val channelHits = topChannels[video.channelName] ?: 0
            if (channelHits > 0) {
                score += (channelHits * 15.0f * settings.creatorWeight).coerceAtMost(50.0f)
            }

            // C. Keyword & Subject Affinity
            val titleWords = video.title.lowercase().split(SPACE_REGEX)
            var keywordHits = 0
            for (word in titleWords) {
                val count = topKeywords[word]
                if (count != null) {
                    keywordHits += count
                }
            }
            if (keywordHits > 0) {
                score += (keywordHits * 4.0f).coerceAtMost(30.0f)
            }

            // D. Discovery & Serendipity Boost (Wild Discovery Mode)
            if (channelHits == 0 && !isSubscribedProfileChannel) {
                score += settings.discoveryRatio * 75.0f
            }

            // E. Boredom Detection Engine: Inject Fresh Unvisited Topics
            if (isBoredomModeActive && channelHits == 0 && !isSubscribedProfileChannel) {
                score += 65.0f // Boost fresh unknown topics to break recommendation fatigue
            }

            // F. Freshness & Recency Engine (Dominant priority: minutes > hours >>> days)
            val ageSeconds = YouTubeUtils.getEffectiveAgeSeconds(video, nowMs)
            val recencyBonus = when {
                ageSeconds <= 3600L -> 1200.0f - (ageSeconds / 60.0f) * 8.0f // 0-60 mins: 1200 down to 720 pts!
                ageSeconds <= 86400L -> 720.0f - ((ageSeconds - 3600L) / 3600.0f) * 20.0f // 1-24 hrs: 720 down to 260 pts!
                ageSeconds <= 172800L -> 120.0f // 1-2 days: 120 pts
                ageSeconds <= 604800L -> 40.0f // 2-7 days: 40 pts
                else -> 0.0f
            }
            score += recencyBonus

            // G. Duration Preference Filter
            if (settings.minDurationMinutes > 0 && !YouTubeUtils.isShortVideo(video)) {
                val durSec = parseDurationSeconds(video.durationText)
                if (durSec > 0 && durSec < settings.minDurationMinutes * 60) {
                    score -= 40.0f // Penalize videos under minimum preferred duration
                }
            }

            // H. Watched Progress / Deprioritize Already Watched Videos on Feed
            if (video.lastPositionSeconds > 0) {
                score -= 60.0f // Deprioritize already watched videos to keep discovery feed fresh
            }

            // I. User Downvoted / Demoted Creators (Lowered in algorithm without unsubscribing)
            if (demotedLower.any { dem -> chanLower.contains(dem) || titleLower.contains(dem) }) {
                score -= 350.0f // Drastically push down in algorithm ranking while preserving subscription
            }

            ScoredVideo(video, score, ageSeconds)
        }

        // 3. Sort descending by score, breaking ties with actual upload time (fast primitive comparison)
        val sortedList = scoredList
            .sortedWith(
                compareByDescending<ScoredVideo> { it.score }
                    .thenBy { it.ageSeconds }
            )
            .map { it.video }

        // 4. Channel Diversity Cap: Promote diverse channels in top 15 WITHOUT deleting any videos
        val finalDiverseList = mutableListOf<VideoEntity>()
        val overflow = mutableListOf<VideoEntity>()
        val channelCounts = mutableMapOf<String, Int>()

        for (v in sortedList) {
            val count = channelCounts.getOrDefault(v.channelName, 0)
            val isFresh = YouTubeUtils.getEffectiveAgeSeconds(v, nowMs) <= 86400L
            // Allow up to 4 fresh videos for active creators in top 15, 2 for older videos
            val maxAllowed = if (isFresh) 4 else 2
            if (finalDiverseList.size < 15 && count >= maxAllowed) {
                overflow.add(v)
                continue
            }
            channelCounts[v.channelName] = count + 1
            finalDiverseList.add(v)
        }
        finalDiverseList.addAll(overflow)

        return finalDiverseList
    }

    private fun parseDurationSeconds(dur: String): Int {
        val parts = dur.split(":")
        return try {
            when (parts.size) {
                2 -> parts[0].toInt() * 60 + parts[1].toInt()
                3 -> parts[0].toInt() * 3600 + parts[1].toInt() * 60 + parts[2].toInt()
                else -> 0
            }
        } catch (e: Exception) { 0 }
    }
}