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


internal object YouTubeSearchParsers {
    fun findContinuationToken(obj: Any?): String? {
        if (obj == null) return null
        if (obj is org.json.JSONObject) {
            val cmd = obj.optJSONObject("continuationCommand")
            val tok = cmd?.optString("token", "") ?: ""
            if (tok.isNotBlank()) return tok
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val found = findContinuationToken(obj.opt(k))
                if (!found.isNullOrBlank()) return found
            }
        } else if (obj is org.json.JSONArray) {
            for (i in 0 until obj.length()) {
                val found = findContinuationToken(obj.opt(i))
                if (!found.isNullOrBlank()) return found
            }
        }
        return null
    }


    private fun extractJsonText(obj: Any?): String? {
        if (obj == null) return null
        if (obj is String) return YouTubeSearchFeedParsers.cleanText(obj)
        if (obj is org.json.JSONObject) {
            val content = obj.optString("content", "")
            if (content.isNotBlank()) return YouTubeSearchFeedParsers.cleanText(content)
            val simple = obj.optString("simpleText", "")
            if (simple.isNotBlank()) return YouTubeSearchFeedParsers.cleanText(simple)
            val runs = obj.optJSONArray("runs")
            if (runs != null && runs.length() > 0) {
                val sb = StringBuilder()
                for (i in 0 until runs.length()) {
                    val r = runs.optJSONObject(i)
                    val t = r?.optString("text", "") ?: ""
                    sb.append(t)
                }
                if (sb.isNotBlank()) return YouTubeSearchFeedParsers.cleanText(sb.toString())
            }
        }
        return null
    }

    private val PRUNE_JSON_KEYS = hashSetOf(
        "trackingParams", "serviceTrackingParams", "responseContext", "frameworkUpdates",
        "topbar", "header", "actions", "annotations", "endpoint", "command",
        "accessibility", "accessibilityData", "icon", "thumbnail", "thumbnails",
        "navigationEndpoint", "serviceEndpoint", "clientData", "adSlotRenderer",
        "compactPromotedVideoRenderer", "playerOverlays", "searchEndpoint"
    )

    fun walkJsonTree(
        obj: Any?,
        seenIds: MutableSet<String>,
        defaultCategory: String,
        results: MutableList<VideoEntity>,
        depth: Int = 0
    ) {
        if (depth > 22 || results.size >= 100 || obj == null) return

        if (obj is org.json.JSONObject) {
            // Skip secondary shelves / recommendations that inject unrelated older videos
            val shelfTitle = extractJsonText(obj.optJSONObject("shelfRenderer")?.opt("title"))?.lowercase() ?: ""
            if (shelfTitle.contains("people also watched") || shelfTitle.contains("previously watched") || shelfTitle.contains("for you") || shelfTitle.contains("related to")) {
                return
            }

            // 1. Standard Video Renderers
            val rendererKeys = listOf("videoRenderer", "compactVideoRenderer", "gridVideoRenderer", "reelItemRenderer")
            for (key in rendererKeys) {
                val r = obj.optJSONObject(key) ?: continue
                val id = r.optString("videoId", "")
                if (id.length == 11 && !seenIds.contains(id)) {
                    // Check for invalid/members-only badges WITHOUT allocating full JSON string
                    var isInvalid = r.has("upcomingEventData")
                    var isLive = false
                    var isNewBadge = false
                    val badges = r.optJSONArray("badges")
                    if (!isInvalid && badges != null) {
                        for (b in 0 until badges.length()) {
                            val badge = badges.optJSONObject(b)?.optJSONObject("metadataBadgeRenderer")
                            val label = badge?.optString("label", "") ?: ""
                            val style = badge?.optString("style", "") ?: ""
                            if (style.contains("MEMBERS_ONLY", ignoreCase = true) ||
                                label.contains("Members only", ignoreCase = true) ||
                                label.contains("Available to members", ignoreCase = true) ||
                                label.contains("sponsor", ignoreCase = true) ||
                                label.contains("Buy or rent", ignoreCase = true) ||
                                label.contains("Paid", ignoreCase = true)) {
                                isInvalid = true
                                break
                            }
                            if (label.contains("LIVE", ignoreCase = true)) {
                                isLive = true
                            }
                            if (label.contains("New", ignoreCase = true)) {
                                isNewBadge = true
                            }
                        }
                    }
                    if (isInvalid) continue

                    seenIds.add(id)
                    val title = extractJsonText(r.opt("title")) ?: extractJsonText(r.opt("headline")) ?: "YouTube Video"
                    val channel = extractJsonText(r.opt("ownerText"))
                        ?: extractJsonText(r.opt("longBylineText"))
                        ?: extractJsonText(r.opt("shortBylineText"))
                        ?: defaultCategory

                    var dur = extractJsonText(r.opt("lengthText")) ?: ""
                    val overlays = r.optJSONArray("thumbnailOverlays")
                    if (overlays != null) {
                        for (j in 0 until overlays.length()) {
                            val ov = overlays.optJSONObject(j) ?: continue
                            val timeStatus = ov.optJSONObject("thumbnailOverlayTimeStatusRenderer")
                            if (timeStatus != null) {
                                val style = timeStatus.optString("style", "")
                                if (style.contains("LIVE", ignoreCase = true)) {
                                    isLive = true
                                }
                                val t = extractJsonText(timeStatus.opt("text"))
                                if (!t.isNullOrBlank()) {
                                    dur = t
                                    if (t.contains("LIVE", ignoreCase = true)) {
                                        isLive = true
                                    }
                                    break
                                }
                            }
                        }
                    }

                    var publishedText = extractJsonText(r.opt("publishedTimeText")) ?: ""
                    if (isLive || publishedText.contains("live", ignoreCase = true)) {
                        publishedText = "LIVE"
                        if (dur.isBlank()) dur = "LIVE"
                    } else if (publishedText.isBlank() && isNewBadge) {
                        publishedText = "Today"
                    }

                    val rawViews = extractJsonText(r.opt("shortViewCountText"))
                        ?: extractJsonText(r.opt("viewCountText"))
                        ?: ""
                    val viewText = com.example.util.YouTubeUtils.formatViewCountText(rawViews)

                    if (title.isNotBlank() && title != "YouTube Video" && !YouTubeUtils.isForeignLanguageContent(title, channel)) {
                        val assignedCategory = if (key == "reelItemRenderer") "Shorts" else defaultCategory
                        results.add(
                            VideoEntity(
                                youtubeId = id,
                                title = title,
                                channelName = channel,
                                thumbnailUrl = YouTubeUtils.getThumbnailUrl(id),
                                durationText = dur,
                                category = assignedCategory,
                                publishedTimeText = publishedText,
                                viewCountText = viewText
                            )
                        )
                    }
                }
            }

            // 2. Modern Lockup View Model (Channel Pages & Modern Grids)
            val lvm = obj.optJSONObject("lockupViewModel")
            if (lvm != null) {
                val id = lvm.optString("contentId", "")
                if (id.length == 11 && !seenIds.contains(id)) {
                    val contentId = id
                    var isInvalid = lvm.has("upcomingEventData")
                    if (!isInvalid) {
                        seenIds.add(contentId)
                        val meta = lvm.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
                        val title = extractJsonText(meta?.opt("title")) ?: "YouTube Video"
                        val channel = defaultCategory

                        var dur = ""
                        var isLive = false
                        val img = lvm.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")
                        val overlays = img?.optJSONArray("overlays")
                        if (overlays != null) {
                            for (j in 0 until overlays.length()) {
                                val ov = overlays.optJSONObject(j) ?: continue
                                val timeOv = ov.optJSONObject("thumbnailOverlayTimeStatusViewModel")
                                if (timeOv != null) {
                                    val t = extractJsonText(timeOv.opt("text"))
                                    if (!t.isNullOrBlank()) {
                                        dur = t
                                        if (t.contains("LIVE", ignoreCase = true)) {
                                            isLive = true
                                        }
                                        break
                                    }
                                }
                                val bottomOv = ov.optJSONObject("thumbnailBottomOverlayViewModel")
                                val badges = bottomOv?.optJSONArray("badges")
                                if (badges != null) {
                                    for (b in 0 until badges.length()) {
                                        val badge = badges.optJSONObject(b)?.optJSONObject("thumbnailBadgeViewModel")
                                        val t = badge?.optString("text", "") ?: ""
                                        if (t.isNotBlank() && t.contains(":")) {
                                            dur = t
                                            break
                                        } else if (t.contains("LIVE", ignoreCase = true)) {
                                            isLive = true
                                        }
                                    }
                                }
                                if (dur.isNotBlank()) break
                            }
                        }

                        var publishedText = ""
                        var viewText = ""
                        val contentMeta = meta?.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")
                        val rows = contentMeta?.optJSONArray("metadataRows")
                        if (rows != null) {
                            for (j in 0 until rows.length()) {
                                val row = rows.optJSONObject(j) ?: continue
                                val parts = row.optJSONArray("metadataParts") ?: continue
                                for (p in 0 until parts.length()) {
                                    val part = parts.optJSONObject(p) ?: continue
                                    val txt = extractJsonText(part.opt("text")) ?: ""
                                    val accessLabel = part.optString("accessibilityLabel", "")
                                    if (txt.contains("view", ignoreCase = true) || accessLabel.contains("view", ignoreCase = true) || txt.matches(Regex("""^[\d,\.]+\s*[KMB]?$""", RegexOption.IGNORE_CASE))) {
                                        val candidate = if (txt.isNotBlank() && (txt.contains("view", ignoreCase = true) || txt.matches(Regex("""^[\d,\.]+\s*[KMB]?$""", RegexOption.IGNORE_CASE)))) txt else accessLabel
                                        viewText = com.example.util.YouTubeUtils.formatViewCountText(candidate)
                                    } else {
                                        val candidateTime = if (accessLabel.isNotBlank() && (accessLabel.contains("ago", ignoreCase = true) || accessLabel.contains("stream", ignoreCase = true) || accessLabel.contains("yesterday", ignoreCase = true) || accessLabel.contains("today", ignoreCase = true))) {
                                            accessLabel
                                        } else if (txt.isNotBlank() && (txt.contains("ago", ignoreCase = true) || txt.contains("stream", ignoreCase = true) || txt.contains("yesterday", ignoreCase = true) || txt.contains("today", ignoreCase = true) || Regex("""\b\d+\s*[smhdw]\b""", RegexOption.IGNORE_CASE).containsMatchIn(txt))) {
                                            txt
                                        } else ""
                                        if (candidateTime.isNotBlank()) {
                                            publishedText = candidateTime
                                        }
                                    }
                                }
                            }
                        }

                        if (isLive || publishedText.contains("live", ignoreCase = true)) {
                            publishedText = "LIVE"
                            if (dur.isBlank()) dur = "LIVE"
                        }

                        if (title.isNotBlank() && title != "YouTube Video" && !YouTubeUtils.isForeignLanguageContent(title, channel)) {
                            results.add(
                                VideoEntity(
                                    youtubeId = contentId,
                                    title = title,
                                    channelName = channel,
                                    thumbnailUrl = YouTubeUtils.getThumbnailUrl(contentId),
                                    durationText = dur,
                                    category = defaultCategory,
                                    publishedTimeText = publishedText,
                                    viewCountText = viewText
                                )
                            )
                        }
                    }
                }
            }

            // 3. Shorts Lockup View Model (Channel /shorts tabs & modern Shorts shelves)
            val svm = obj.optJSONObject("shortsLockupViewModel")
            if (svm != null) {
                var id = svm.optString("entityId", "")
                if (id.startsWith("shorts-shelf-item-")) {
                    id = id.removePrefix("shorts-shelf-item-")
                }
                if (id.length != 11) {
                    val watchCmd = svm.optJSONObject("onTap")?.optJSONObject("innertubeCommand")
                    val reelWatch = watchCmd?.optJSONObject("reelWatchEndpoint")?.optString("videoId", "") ?: ""
                    val regularWatch = watchCmd?.optJSONObject("watchEndpoint")?.optString("videoId", "") ?: ""
                    id = if (reelWatch.length == 11) reelWatch else regularWatch
                }
                if (id.length != 11) {
                    val thumbUrl = svm.optJSONObject("thumbnailViewModel")?.optJSONObject("thumbnailViewModel")
                        ?.optJSONArray("image")?.optJSONObject(0)?.optString("url", "")
                        ?: svm.optJSONObject("thumbnailViewModel")?.optJSONObject("thumbnailViewModel")
                        ?.optJSONObject("image")?.optJSONArray("sources")?.optJSONObject(0)?.optString("url", "") ?: ""
                    val thumbMatch = Regex("""/vi/([a-zA-Z0-9_-]{11})/""").find(thumbUrl)
                    if (thumbMatch != null) {
                        id = thumbMatch.groupValues[1]
                    }
                }

                if (id.length == 11 && !seenIds.contains(id)) {
                    seenIds.add(id)
                    val overlay = svm.optJSONObject("overlayMetadata")
                    val title = extractJsonText(overlay?.opt("primaryText")) ?: "YouTube Short"
                    val viewRaw = extractJsonText(overlay?.opt("secondaryText")) ?: ""
                    val viewText = com.example.util.YouTubeUtils.formatViewCountText(viewRaw)

                    if (title.isNotBlank() && !YouTubeUtils.isForeignLanguageContent(title, defaultCategory)) {
                        results.add(
                            VideoEntity(
                                youtubeId = id,
                                title = title,
                                channelName = defaultCategory,
                                thumbnailUrl = YouTubeUtils.getThumbnailUrl(id),
                                durationText = "0:45",
                                category = "Shorts",
                                publishedTimeText = "",
                                viewCountText = viewText
                            )
                        )
                    }
                }
            }

            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key !in PRUNE_JSON_KEYS) {
                    walkJsonTree(obj.opt(key), seenIds, defaultCategory, results, depth + 1)
                }
            }
        } else if (obj is org.json.JSONArray) {
            val len = obj.length().coerceAtMost(100)
            for (i in 0 until len) {
                walkJsonTree(obj.opt(i), seenIds, defaultCategory, results, depth + 1)
            }
        }
    }

    fun parseVideoRenderers(html: String, defaultCategory: String): List<VideoEntity> {
        val results = mutableListOf<VideoEntity>()
        val seenIds = mutableSetOf<String>()

        // 1. Try parsing ytInitialData JSON if size is safe (< 1.8 MB)
        try {
            val keyMatch = Pattern.compile(""""INNERTUBE_API_KEY":\s*"([^"]+)"""").matcher(html)
            if (keyMatch.find()) {
                YouTubeSearchClient.innerTubeApiKey = keyMatch.group(1) ?: YouTubeSearchClient.innerTubeApiKey
            }
            val initialDataPattern = Pattern.compile("""(?:var\s+ytInitialData\s*=\s*|ytInitialData\s*=\s*)(\{.+?\});(?:</script>|\n)""")
            val matcher = initialDataPattern.matcher(html)
            if (matcher.find()) {
                val jsonStr = matcher.group(1)
                if (!jsonStr.isNullOrBlank() && jsonStr.length < 1_800_000) {
                    val jsonObj = org.json.JSONObject(jsonStr)
                    YouTubeSearchClient.lastSearchContinuationToken = findContinuationToken(jsonObj)
                    walkJsonTree(jsonObj, seenIds, defaultCategory, results, depth = 0)
                    if (results.isNotEmpty()) {
                        return results
                    }
                }
            }
        } catch (t: Throwable) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "ytInitialData JSON parse error or memory limit: ${t.message}")
            results.clear()
            seenIds.clear()
            if (t is OutOfMemoryError) {
                System.gc()
            }
        }

        // 2. High-speed, zero-allocation Regex Parser (used as fallback or for large HTML)
        try {
            val blockRegex = Pattern.compile(""""(?:videoRenderer|gridVideoRenderer|compactVideoRenderer)"\s*:\s*\{([^}]+(?:\{[^{}]*\}[^}]+)*)\}""")
            val blockMatcher = blockRegex.matcher(html)
            while (blockMatcher.find() && results.size < 30) {
                val block = blockMatcher.group(1) ?: continue
                if (block.contains("MEMBERS_ONLY", ignoreCase = true) ||
                    block.contains("Members only", ignoreCase = true) ||
                    block.contains("sponsor_button", ignoreCase = true) ||
                    block.contains("upcomingEventData", ignoreCase = true)) {
                    continue
                }
                val idMatcher = Pattern.compile(""""videoId"\s*:\s*"([a-zA-Z0-9_-]{11})"""").matcher(block)
                if (idMatcher.find()) {
                    val id = idMatcher.group(1) ?: continue
                    if (!seenIds.contains(id)) {
                        seenIds.add(id)
                        val titleMatcher = Pattern.compile(""""title"\s*:\s*\{\s*(?:"runs"\s*:\s*\[\s*\{\s*"text"\s*:\s*"([^"]+)"|"simpleText"\s*:\s*"([^"]+)")""").matcher(block)
                        val ownerMatcher = Pattern.compile(""""(?:longBylineText|shortBylineText|ownerText)"\s*:\s*\{\s*(?:"runs"\s*:\s*\[\s*\{\s*"text"\s*:\s*"([^"]+)"|"simpleText"\s*:\s*"([^"]+)")""").matcher(block)
                        val pubMatcher = Pattern.compile(""""publishedTimeText"\s*:\s*\{\s*(?:"simpleText"\s*:\s*"([^"]+)"|"runs"\s*:\s*\[\s*\{\s*"text"\s*:\s*"([^"]+)")""").matcher(block)
                        val viewMatcher = Pattern.compile(""""viewCountText"\s*:\s*\{\s*(?:"simpleText"\s*:\s*"([^"]+)"|"runs"\s*:\s*\[\s*\{\s*"text"\s*:\s*"([^"]+)")""").matcher(block)
                        val lengthMatcher = Pattern.compile(""""(?:lengthText|thumbnailOverlays)"\s*:\s*\{\s*(?:"simpleText"\s*:\s*"([^"]+)"|"runs"\s*:\s*\[\s*\{\s*"text"\s*:\s*"([^"]+)")""").matcher(block)

                        val title = if (titleMatcher.find()) YouTubeSearchFeedParsers.cleanText(titleMatcher.group(1) ?: titleMatcher.group(2) ?: "") else "YouTube Video"
                        val channel = if (ownerMatcher.find()) YouTubeSearchFeedParsers.cleanText(ownerMatcher.group(1) ?: ownerMatcher.group(2) ?: "") else defaultCategory
                        val publishedText = if (pubMatcher.find()) YouTubeSearchFeedParsers.cleanText(pubMatcher.group(1) ?: pubMatcher.group(2) ?: "") else ""
                        val rawViewText = if (viewMatcher.find()) YouTubeSearchFeedParsers.cleanText(viewMatcher.group(1) ?: viewMatcher.group(2) ?: "") else ""
                        val viewText = com.example.util.YouTubeUtils.formatViewCountText(rawViewText)
                        val duration = if (lengthMatcher.find()) YouTubeSearchFeedParsers.cleanText(lengthMatcher.group(1) ?: lengthMatcher.group(2) ?: "") else ""

                        if (title.isNotBlank() && title != "YouTube Video" && !YouTubeUtils.isForeignLanguageContent(title, channel)) {
                            results.add(
                                VideoEntity(
                                    youtubeId = id,
                                    title = title,
                                    channelName = channel,
                                    thumbnailUrl = YouTubeUtils.getThumbnailUrl(id),
                                    durationText = duration,
                                    category = defaultCategory,
                                    publishedTimeText = publishedText,
                                    viewCountText = viewText
                                )
                            )
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Regex block parse error: ${t.message}")
        }

        // 3. Fast Shorts Regex Parser fallback
        try {
            val shortsRegex = Pattern.compile(""""shortsLockupViewModel"\s*:\s*\{([^}]+(?:\{[^{}]*\}[^}]+)*)\}""")
            val shortsMatcher = shortsRegex.matcher(html)
            while (shortsMatcher.find() && results.size < 30) {
                val block = shortsMatcher.group(1) ?: continue
                val idMatcher = Pattern.compile(""""entityId"\s*:\s*"shorts-shelf-item-([a-zA-Z0-9_-]{11})"""").matcher(block)
                if (idMatcher.find()) {
                    val id = idMatcher.group(1) ?: continue
                    if (!seenIds.contains(id)) {
                        seenIds.add(id)
                        val titleMatcher = Pattern.compile(""""primaryText"\s*:\s*\{\s*"content"\s*:\s*"([^"]+)"""").matcher(block)
                        val viewMatcher = Pattern.compile(""""secondaryText"\s*:\s*\{\s*"content"\s*:\s*"([^"]+)"""").matcher(block)
                        val title = if (titleMatcher.find()) YouTubeSearchFeedParsers.cleanText(titleMatcher.group(1) ?: "") else "YouTube Short"
                        val rawViewText = if (viewMatcher.find()) YouTubeSearchFeedParsers.cleanText(viewMatcher.group(1) ?: "") else ""
                        val viewText = com.example.util.YouTubeUtils.formatViewCountText(rawViewText)
                        if (title.isNotBlank() && !YouTubeUtils.isForeignLanguageContent(title, defaultCategory)) {
                            results.add(
                                VideoEntity(
                                    youtubeId = id,
                                    title = title,
                                    channelName = defaultCategory,
                                    thumbnailUrl = YouTubeUtils.getThumbnailUrl(id),
                                    durationText = "0:45",
                                    category = "Shorts",
                                    publishedTimeText = "",
                                    viewCountText = viewText
                                )
                            )
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Regex shorts parse error: ${t.message}")
        }

        return results
    }

    /**
     * Fetches real, high-quality YouTube Shorts directly from creator /shorts endpoints
     * and strictly eliminates ancient videos (>180 days).
     * Guarantees 0 ancient videos and strictly prioritizes latest uploads.
     */
}
