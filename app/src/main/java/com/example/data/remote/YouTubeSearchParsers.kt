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
    fun isGenericChannelName(name: String): Boolean {
        val clean = name.trim()
        return clean.isBlank() ||
            clean.equals("YouTube", ignoreCase = true) ||
            clean.equals("YouTube Channel", ignoreCase = true) ||
            clean.equals("Recommended", ignoreCase = true) ||
            clean.equals("Search", ignoreCase = true) ||
            clean.equals("Channel", ignoreCase = true) ||
            clean.equals("General", ignoreCase = true) ||
            clean.equals("Shorts", ignoreCase = true)
    }

    fun isGenericVideoTitle(title: String, youtubeId: String = ""): Boolean {
        val clean = title.trim()
        return clean.isBlank() ||
            clean.equals("YouTube Video", ignoreCase = true) ||
            clean.equals("Favorite", ignoreCase = true) ||
            clean.equals("YouTube Short", ignoreCase = true) ||
            (youtubeId.isNotBlank() && (
                clean.equals("YouTube Video ($youtubeId)", ignoreCase = true) ||
                clean.equals("Video $youtubeId", ignoreCase = true)
            ))
    }

    private fun extractChannelFromAvatarOrLabel(label: String?): String? {
        val trimmed = label?.trim() ?: return null
        if (trimmed.isBlank()) return null
        val prefix = "Go to channel "
        if (trimmed.startsWith(prefix, ignoreCase = true)) {
            val rest = trimmed.substring(prefix.length).trim()
            if (rest.isNotBlank() && !isGenericChannelName(rest)) return YouTubeSearchFeedParsers.cleanText(rest)
        }
        val dashMarker = "Go to channel - "
        val dashIdx = trimmed.indexOf(dashMarker, ignoreCase = true)
        if (dashIdx >= 0) {
            val rest = trimmed.substring(dashIdx + dashMarker.length)
                .substringBefore(" - ")
                .trim()
            if (rest.isNotBlank() && !isGenericChannelName(rest)) return YouTubeSearchFeedParsers.cleanText(rest)
        }
        return null
    }

    private fun extractChannelFromTitleAccessibility(label: String?, title: String): String? {
        val raw = label?.trim() ?: return null
        if (raw.isBlank()) return null
        val afterTitle = if (title.isNotBlank() && raw.startsWith(title, ignoreCase = true)) {
            raw.substring(title.length).trim()
        } else {
            raw
        }
        val byIdx = afterTitle.indexOf(" by ", ignoreCase = true)
        val candidateSource = when {
            byIdx >= 0 -> afterTitle.substring(byIdx + 4)
            afterTitle.startsWith("by ", ignoreCase = true) -> afterTitle.substring(3)
            else -> return null
        }
        val stopMatch = Regex(
            """\s+\d+(?:,\d+)*(?:\.\d+)?[KMB]?\s+(?:views?|watching)|\s+Streamed\b|\s+Premiered\b|\s+\d+\s+(?:seconds?|minutes?|hours?|days?|weeks?|months?|years?)\s+ago\b""",
            RegexOption.IGNORE_CASE
        ).find(candidateSource)
        val candidate = (if (stopMatch != null) candidateSource.substring(0, stopMatch.range.first) else candidateSource).trim()
        return if (candidate.isNotBlank() && !isGenericChannelName(candidate)) YouTubeSearchFeedParsers.cleanText(candidate) else null
    }

    private fun isViewsPart(txt: String, accessLabel: String, allowBareNumber: Boolean = true): Boolean {
        return txt.contains("view", ignoreCase = true) ||
            txt.contains("watching", ignoreCase = true) ||
            accessLabel.contains("view", ignoreCase = true) ||
            accessLabel.contains("watching", ignoreCase = true) ||
            (allowBareNumber && txt.matches(Regex("""^[\d,\.]+\s*[KMB]?$""", RegexOption.IGNORE_CASE)))
    }

    private fun isTimePart(txt: String, accessLabel: String): Boolean {
        val timeRegex = Regex(
            """^\d+\s*(s|sec|seconds?|m|min|minutes?|h|hr|hours?|d|days?|w|wk|weeks?|mo|months?|y|yr|years?)(?:\s+ago)?$""",
            RegexOption.IGNORE_CASE
        )
        fun matchesTime(s: String): Boolean {
            val t = s.trim()
            if (t.isBlank()) return false
            return t.contains("ago", ignoreCase = true) ||
                t.contains("streamed", ignoreCase = true) ||
                t.contains("premiered", ignoreCase = true) ||
                t.equals("yesterday", ignoreCase = true) ||
                t.equals("today", ignoreCase = true) ||
                t.equals("just now", ignoreCase = true) ||
                t.equals("live", ignoreCase = true) ||
                timeRegex.matches(t)
        }
        return matchesTime(txt) || matchesTime(accessLabel)
    }

    private fun isNonChannelMetaLabel(txt: String): Boolean {
        val t = txt.trim()
        if (t.isBlank() || t == "•" || t == "·") return true
        return t.contains("subscriber", ignoreCase = true) ||
            t.equals("New", ignoreCase = true) ||
            t.equals("LIVE", ignoreCase = true) ||
            t.matches(Regex("""^\d+\s+videos?$""", RegexOption.IGNORE_CASE)) ||
            t.matches(Regex("""^\d+\s+episodes?$""", RegexOption.IGNORE_CASE)) ||
            t.contains("playlist", ignoreCase = true)
    }

    private fun extractBalancedJsonObject(text: String, openBraceIndex: Int, maxLength: Int): String? {
        if (openBraceIndex < 0 || openBraceIndex >= text.length || text[openBraceIndex] != '{') return null
        var depth = 0
        var inString = false
        var escaped = false
        val limit = (openBraceIndex + maxLength).coerceAtMost(text.length)
        for (i in openBraceIndex until limit) {
            val c = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return text.substring(openBraceIndex, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun findListContinuationToken(obj: Any?, depth: Int = 0): String? {
        if (obj == null || depth > 24) return null
        if (obj is org.json.JSONObject) {
            val item = obj.optJSONObject("continuationItemRenderer")
            if (item != null) {
                val tok = item.optJSONObject("continuationEndpoint")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token", "")
                    .orEmpty()
                if (tok.isNotBlank()) return tok
            }
            // Also check appendContinuationItemsAction inside continuation responses
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k == "responseContext" || k == "trackingParams" || k == "frameworkUpdates" || k == "header" || k == "topbar") continue
                val found = findListContinuationToken(obj.opt(k), depth + 1)
                if (!found.isNullOrBlank()) return found
            }
        } else if (obj is org.json.JSONArray) {
            // Scan from the end first because YouTube places the next-page continuationItemRenderer last
            for (i in obj.length() - 1 downTo 0) {
                val found = findListContinuationToken(obj.opt(i), depth + 1)
                if (!found.isNullOrBlank()) return found
            }
        }
        return null
    }

    fun findContinuationToken(obj: Any?): String? {
        // Prefer the actual list continuationItemRenderer token at the bottom of search results
        findListContinuationToken(obj)?.let { return it }
        if (obj == null) return null
        if (obj is org.json.JSONObject) {
            val cmd = obj.optJSONObject("continuationCommand")
            val tok = cmd?.optString("token", "") ?: ""
            if (tok.isNotBlank()) return tok
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k == "responseContext" || k == "trackingParams" || k == "frameworkUpdates") continue
                val found = findContinuationToken(obj.opt(k))
                if (!found.isNullOrBlank()) return found
            }
        } else if (obj is org.json.JSONArray) {
            for (i in obj.length() - 1 downTo 0) {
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
        if (depth > 22 || results.size >= 150 || obj == null) return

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
                    val avatarLabel = r.optJSONObject("channelThumbnailSupportedRenderers")
                        ?.optJSONObject("channelThumbnailWithLinkRenderer")
                        ?.optJSONObject("accessibility")
                        ?.optJSONObject("accessibilityData")
                        ?.optString("label")
                    val titleAccessLabel = r.optJSONObject("title")
                        ?.optJSONObject("accessibility")
                        ?.optJSONObject("accessibilityData")
                        ?.optString("label")
                    val channel = extractJsonText(r.opt("ownerText"))?.takeIf { it.isNotBlank() }
                        ?: extractJsonText(r.opt("longBylineText"))?.takeIf { it.isNotBlank() }
                        ?: extractJsonText(r.opt("shortBylineText"))?.takeIf { it.isNotBlank() }
                        ?: extractChannelFromAvatarOrLabel(avatarLabel)
                        ?: extractChannelFromTitleAccessibility(titleAccessLabel, title)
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

            // 2. Modern Lockup View Model (Channel Pages, Search & Modern Grids)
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

                        val avatarLabel = meta?.optJSONObject("image")
                            ?.optJSONObject("decoratedAvatarViewModel")
                            ?.optJSONObject("rendererContext")
                            ?.optJSONObject("accessibilityContext")
                            ?.optString("label")
                        val avatarChannel = extractChannelFromAvatarOrLabel(avatarLabel)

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
                        var rowChannel = ""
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
                                        .ifBlank { part.optJSONObject("accessibilityContext")?.optString("label", "") ?: "" }
                                    val allowBareNumber = j > 0 || rows.length() == 1
                                    if (isViewsPart(txt, accessLabel, allowBareNumber)) {
                                        val candidate = if (txt.isNotBlank() && (txt.contains("view", ignoreCase = true) || txt.contains("watching", ignoreCase = true) || txt.matches(Regex("""^[\d,\.]+\s*[KMB]?$""", RegexOption.IGNORE_CASE)))) txt else accessLabel
                                        viewText = com.example.util.YouTubeUtils.formatViewCountText(candidate)
                                    } else if (isTimePart(txt, accessLabel)) {
                                        val candidateTime = if (accessLabel.isNotBlank() && (accessLabel.contains("ago", ignoreCase = true) || accessLabel.contains("stream", ignoreCase = true) || accessLabel.contains("yesterday", ignoreCase = true) || accessLabel.contains("today", ignoreCase = true))) {
                                            accessLabel
                                        } else if (txt.isNotBlank()) {
                                            txt
                                        } else ""
                                        if (candidateTime.isNotBlank()) {
                                            publishedText = candidateTime
                                        }
                                    } else if (!isNonChannelMetaLabel(txt) && !isGenericChannelName(txt)) {
                                        if (j == 0 && rows.length() >= 2 && rowChannel.isBlank()) {
                                            rowChannel = txt
                                        } else if (rowChannel.isBlank()) {
                                            rowChannel = txt
                                        }
                                    }
                                }
                            }
                        }

                        val lvmAccessLabel = lvm.optJSONObject("rendererContext")
                            ?.optJSONObject("accessibilityContext")
                            ?.optString("label")
                        val channel = avatarChannel?.takeIf { !isGenericChannelName(it) }
                            ?: rowChannel.takeIf { it.isNotBlank() && !isGenericChannelName(it) }
                            ?: extractChannelFromAvatarOrLabel(lvmAccessLabel)
                            ?: extractChannelFromTitleAccessibility(lvmAccessLabel, title)
                            ?: defaultCategory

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
            val len = obj.length().coerceAtMost(200)
            for (i in 0 until len) {
                walkJsonTree(obj.opt(i), seenIds, defaultCategory, results, depth + 1)
            }
        }
    }

    fun parseVideoRenderers(
        html: String,
        defaultCategory: String,
        captureSearchToken: Boolean = false,
        searchTokenKey: String? = null
    ): List<VideoEntity> {
        val results = mutableListOf<VideoEntity>()
        val seenIds = mutableSetOf<String>()

        // 1. Try parsing ytInitialData JSON via balanced-brace extractor (up to 4.5 MB)
        try {
            val keyMatch = Pattern.compile(""""INNERTUBE_API_KEY":\s*"([^"]+)"""").matcher(html)
            if (keyMatch.find()) {
                YouTubeSearchClient.innerTubeApiKey = keyMatch.group(1) ?: YouTubeSearchClient.innerTubeApiKey
            }
            val initialMarkers = listOf("var ytInitialData =", "window[\"ytInitialData\"] =", "ytInitialData =")
            for (marker in initialMarkers) {
                val markerIdx = html.indexOf(marker)
                if (markerIdx >= 0) {
                    var braceIdx = markerIdx + marker.length
                    while (braceIdx < html.length && html[braceIdx].isWhitespace()) braceIdx++
                    val jsonStr = extractBalancedJsonObject(html, braceIdx, 4_500_000)
                    if (!jsonStr.isNullOrBlank()) {
                        val jsonObj = org.json.JSONObject(jsonStr)
                        if (captureSearchToken) {
                            YouTubeSearchClient.setSearchToken(searchTokenKey, findContinuationToken(jsonObj))
                        }
                        walkJsonTree(jsonObj, seenIds, defaultCategory, results, depth = 0)
                        if (results.isNotEmpty()) {
                            return results
                        }
                    }
                    break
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

        // 2. Balanced-brace per-renderer JSON fallback (extracts complete nested JSON for each videoRenderer/lockupViewModel)
        try {
            val rendererPattern = Pattern.compile(""""(videoRenderer|gridVideoRenderer|compactVideoRenderer|reelItemRenderer|lockupViewModel|shortsLockupViewModel)"\s*:\s*\{""")
            val matcher = rendererPattern.matcher(html)
            var searchPos = 0
            while (searchPos < html.length && results.size < 60 && matcher.find(searchPos)) {
                val key = matcher.group(1) ?: break
                val braceIdx = matcher.end() - 1
                val objStr = extractBalancedJsonObject(html, braceIdx, 24_000)
                if (!objStr.isNullOrBlank()) {
                    try {
                        val wrapper = org.json.JSONObject().put(key, org.json.JSONObject(objStr))
                        walkJsonTree(wrapper, seenIds, defaultCategory, results, depth = 0)
                        searchPos = braceIdx + objStr.length
                        continue
                    } catch (_: Throwable) { }
                }
                searchPos = matcher.end()
            }
            if (results.isNotEmpty()) {
                return results
            }
        } catch (t: Throwable) {
            YouTubeSearchClient.logD("YouTubeLiveSearchService", "Balanced renderer fallback error: ${t.message}")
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
