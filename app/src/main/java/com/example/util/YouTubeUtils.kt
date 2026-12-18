package com.example.util

import com.example.data.model.VideoEntity
import java.util.regex.Pattern

object YouTubeUtils {
    // Regex pattern matching various YouTube URL formats
    private val YOUTUBE_ID_PATTERN: Pattern = Pattern.compile(
        "(?:youtube(?:-nocookie)?\\.com/(?:[^/\\n\\s]+/.+/|(?:v|e(?:mbed)?|live)/|.*[?&]v=)|youtu\\.be/|youtube\\.com/shorts/)([a-zA-Z0-9_-]{11})",
        Pattern.CASE_INSENSITIVE
    )
    private val RAW_ID_REGEX = Regex("[a-zA-Z0-9_-]{11}")
    private val NON_ALNUM_REGEX = Regex("[^\\p{Alnum}]+")
    private val COMPACT_VIEW_REGEX = Regex("""(?i).*\b\d+(?:\.\d+)?\s*[KMB]\s*(?:views?|watching)?.*""")
    private val NUMERIC_VIEW_REGEX = Regex("""([\d,\.]{3,})""")
    private val SMALL_VIEW_REGEX = Regex("""(?i)^(\d+)\s*(views?|watching)?$""")

    private val FOREIGN_PHRASES = listOf(
        // Spanish & Portuguese
        "en vivo", "ao vivo", "capitulo completo", "capítulo completo", "pelicula completa", "película completa",
        "filme completo", "todos los capitulos", "resumen del partido", "mejores momentos", "melhores momentos",
        "primera vez", "primeira vez", "en directo", "ultima hora", "última hora", "noticias de hoy",
        "notícias de hoje", "buenos dias", "buenas noches", "como hacer", "cómo hacer", "conferencia de prensa",
        "canal oficial", "video oficial", "vídeo oficial", "letra oficial", "musica cristiana", "música cristiana",
        "telenovela completa", "serie completa", "novela das", "futebol ao vivo", "jogo ao vivo", "gols da rodada",

        // French
        "en direct", "bande annonce", "bande-annonce", "film complet", "journal télévisé", "tous les épisodes",
        "chanson officielle", "clip officiel", "les meilleurs moments", "pour les enfants",

        // German
        "ganzer film", "auf deutsch", "deutsche nachrichten", "live übertragung", "ganze folge",

        // Italian
        "in diretta", "film completo", "canzone ufficiale", "tutti gli episodi", "conferenza stampa",

        // Turkish
        "canlı yayın", "canli yayin", "full izle", "tek parça", "tek parca", "son dakika", "yeni bölüm", "yeni bolum",
        "türkçe dublaj", "turkce dublaj", "türkçe altyazı", "turkce altyazi",

        // Indonesian / Malay
        "alur cerita", "film sub indo", "sub indo", "live streaming indonesia", "sinopsis film", "rekap film",
        "berita terkini", "lagu terbaru",

        // South Asian / Hindi / Urdu / Pakistani / Indian Media Networks & Keywords
        "kaise kare", "kaise banaye", "taaza khabar", "aaj ki taaza", "pakistani drama", "indian drama",
        "full episode", "full drama", "naat sharif", "bayan video", "tarjuma quran", "qawwali live",
        "new song lyrical", "desi comedy", "dekhie kya hua", "kya hua jab", "dekho kya hua", "sune aur dekhe",
        "har pal geo", "ary digital", "hum tv", "green entertainment", "express entertainment", "aaj tak",
        "abp news", "zee news", "geo news", "bol news", "samaa tv", "dunya news", "express news",
        "shemaroo filmi", "goldmines telefilms", "t-series", "speed records", "desh ki baat", "aaj ki badi khabar",
        "breaking news pakistan", "breaking news india", "live news hindi", "khabrein aaj ki",
        "india today", "republic bharat", "republic world", "republic tv", "times now", "tv9 bharatvarsh",
        "india tv", "news18", "news 18", "wion news", "dainik bhaskar", "amar ujala", "hindustan times",
        "zee cinema", "zee music", "sony music india", "colors tv", "dangal tv", "yrf music", "tips official",
        "south movie hindi", "hindi dubbed", "full movie hindi", "hindi song", "hindi songs", "punjabi song",
        "bhojpuri song", "latest hindi", "new hindi", "village cooking", "village food", "drishti ias",
        "physics wallah", "khan sir", "virat kohli", "rohit sharma", "team india", "ipl 2024", "ipl 2025", "ipl 2026",
        "rahul gandhi", "narendra modi", "yogi adityanath", "arvind kejriwal", "amit shah",
        "mr indian hacker", "crazy xyz", "fact mine", "anand facts", "a2 motivation", "pawan sahu",
        "sourav joshi", "total gaming", "triggered insaan", "fukra insaan", "round2hell", "round 2 hell",
        "ashish chanchlani", "carryminati", "bb ki vines", "technical guruji", "manoj dey", "tech burner",
        "trakin tech", "dushyant kukreja", "priyanka chauhan", "sandeep maheshwari", "vivek bindra",
        "dhruv rathee", "khan gs", "study iq", "techno gamerz", "payal gaming", "desi gamers",
        "free fire india", "bgmi", "battlegrounds mobile india", "pubg mobile india", "bollywood spy",
        "viral bhayani", "manav manglani", "instant bollywood", "punjab kesari", "navbharat times",
        "amar ujala", "dainik bhaskar", "hindustan times", "times now navbharat",
        "aaj ki", "bhai ki", "bhai ka", "kya hoga", "kya hota", "dekh kar", "dekh ke", "dekh lo",
        "wait for twist", "wait for the twist", "asli sach", "asli chehra", "viral video india",
        "indian viral", "indian meme", "desi meme", "desi jugad", "desi jugaad", "cricket shorts", "ipl shorts",

        // Filipino / Tagalog
        "buong episode", "balita ngayon", "ulat balita", "pilipinas balita"
    )

    private val FOREIGN_WORDS = setOf(
        // Spanish & Portuguese
        "capitulo", "capítulo", "pelicula", "película", "noticias", "notícias", "futebol", "novela", "telenovela",
        "desenho", "dublado", "legendado", "cancion", "canción", "jornal", "gols", "español", "espanol",
        "português", "portugues", "episodio", "episódio", "temporada", "resumo", "estreno", "estrenos",
        "receta", "recetas", "subtitulado", "subtitulada", "dublada", "jogos",

        // French
        "épisode", "français", "francais", "actualités", "actualites", "découverte", "émission", "emission",

        // German
        "folge", "deutsch", "nachrichten", "zusammenfassung", "höhepunkte", "spieltag", "übertragung",

        // Italian
        "puntata", "notizie", "italiano", "riassunto",

        // Turkish
        "bölüm", "bolum", "fragman", "dizi", "özet", "ozet", "türkçe", "turkce", "haberler",

        // Indonesian / Malay
        "terbaru", "berita", "lengkap", "sinopsis", "lirik", "lucu", "ngakak",

        // South Asian / Hindi / Urdu / Pakistani / Tamil / Telugu / Bengali (Romanized & Media Networks)
        "kaise", "kare", "karen", "wala", "wali", "wale", "nahin", "nhi", "nahi", "kya", "hain", "dekho",
        "dekhie", "sunao", "batao", "sikhe", "samachar", "kahani", "dulhan", "bhabhi", "gaana",
        "bhajan", "aarti", "chalisa", "tarjuma", "tilawat", "khutba", "qawwali", "mujra", "dhamaka",
        "hindi", "tamil", "telugu", "punjabi", "bhojpuri", "malayalam", "kannada", "marathi", "urdu",
        "bangla", "bengali", "gujarati", "desi", "bollywood", "tollywood", "kollywood", "mollywood",
        "pakistan", "pakistani", "bharat", "hindustan", "ary", "geotv", "geonews", "aajtak", "abpnews",
        "tseries", "humtv", "zeetv", "zeenews", "ndtv", "setindia", "sabtv", "shemaroo", "goldmines",
        "sonotek", "haryanvi", "bolnews", "samaatv", "expressnews", "dunyanews", "dawnnews", "arydigital",
        "arynews", "harpalgeo", "ptvnews", "suntv", "vijaytv", "zeetelugu", "starplus", "starbharat",
        "sonytv", "ddnational", "rajshri", "speedrecords", "geetmp3", "whitehillmusic", "desimusicfactory",
        "adityamusic", "adithya", "telly", "tashan", "fitoor", "aarambhi", "puli", "sanu", "oli",
        "sholay", "ghazal", "mushaira", "manqabat", "noha", "marsiya", "majlis",
        "khabar", "khabrain", "rishta", "tamasha", "nuskha", "ilaaj", "totkay", "wazifa", "wazaif",
        "rohani", "kundli", "rashifal", "rashi", "dharma", "mandir", "masjid", "dargah", "satsang",
        "pravachan", "katha", "sindh", "sindhi", "baloch", "balochi", "pashto", "kashmir", "kashmiri",
        "wion", "wionews", "timesnow", "indiatoday", "indiatv", "republicworld", "tv9", "ddnews", "lallantop",
        "sansad", "doordarshan", "crore", "crores", "lakh", "lakhs", "rupee", "rupees", "inr",
        "delhi", "mumbai", "kolkata", "chennai", "bengaluru", "bangalore", "hyderabad", "punjab", "haryana",
        "bihar", "kerala", "gujarat", "maharashtra", "rajasthan", "modi", "bjp", "ipl", "bcci", "kohli",
        "bhai", "bhaiya", "didi", "chachi", "chacha", "mama", "mami", "dada", "dadi", "nana", "nani",
        "sahab", "saheb", "pandit", "panditji", "sharmaji", "guptaji", "yadav", "tiwari", "mishra",
        "pandey", "chauhan", "rathore", "rajput", "jaat", "gujjar", "maratha", "brahmin", "kisan",
        "jawan", "deshbhakt", "deshbhakti", "hindustani", "sanatan", "sanatani", "hindu", "hindutva",
        "mahadev", "bholenath", "bajrangbali", "ganpati", "iskcon", "swaminarayan", "sadhu", "maharaj",
        "guruji", "babaji", "dangal", "kabaddi", "dhoni", "hardik", "thala", "ict", "namo",
        "pappu", "kejriwal", "yogi", "dhruv", "rathee", "carryminati", "chanchlani", "sourav", "joshi",
        "insaan", "mythpat", "ujjwal", "raistar", "jugaad", "jugad", "bhindi", "paneer", "roti", "paratha",
        "biryani", "samosa", "chai", "dhabha", "dhaba", "chutney", "rasgulla", "gulabjamun", "golgappa",

        // Filipino / Tagalog
        "teleserye", "balita", "pinoy", "pilipinas"
    )

    /**
     * Checks if input contains an explicit YouTube URL (youtube.com or youtu.be).
     */
    fun isExplicitYouTubeUrl(input: String): Boolean {
        val trimmed = input.trim()
        return trimmed.contains("youtu.be", ignoreCase = true) ||
               trimmed.contains("youtube.com", ignoreCase = true)
    }

    /**
     * Extracts YouTube 11-char Video ID from URL or raw ID string.
     * Plain English words (such as "windsurfing") are strictly excluded.
     */
    fun extractVideoId(input: String): String? {
        val trimmed = input.trim()
        val matcher = YOUTUBE_ID_PATTERN.matcher(trimmed)
        if (matcher.find()) {
            return matcher.group(1)
        }
        // Only accept raw 11-char ID if it contains digits or symbols (YouTube IDs are base64-like, not plain words)
        if (trimmed.length == 11 && trimmed.matches(RAW_ID_REGEX)) {
            val hasDigitsOrSymbols = trimmed.any { it.isDigit() || it == '-' || it == '_' }
            val isNotAllAlpha = !trimmed.all { it.isLetter() }
            if (hasDigitsOrSymbols && isNotAllAlpha) {
                return trimmed
            }
        }
        return null
    }

    /**
     * Strict detection for true vertical YouTube Shorts.
     * YouTube Shorts are strictly 60 seconds or less and tagged with #shorts.
     * Regular long/horizontal videos are NEVER classified as Shorts.
     */
    fun isShortVideo(video: VideoEntity): Boolean {
        val titleLower = video.title.lowercase()
        if (titleLower.contains("full movie") || video.durationText.equals("LIVE", ignoreCase = true)) {
            return false
        }
        val durationSec = parseFormattedTimeToSeconds(video.durationText)
        if (durationSec > 185) return false

        if (video.category.equals("Shorts", ignoreCase = true)) return true

        val hasShortsTag = titleLower.contains("#shorts") ||
                           titleLower.contains("#short") ||
                           titleLower.contains("/shorts/")
        if (hasShortsTag) {
            return durationSec in 1..185 || durationSec == 0
        }

        // Duration alone NEVER qualifies a video as a Short!
        // YouTube Shorts are strictly vertical/square. A landscape (16:9) video
        // under 60 seconds is a regular main video and must stay in the main video player.
        return false
    }

    /**
     * Zero-tolerance detection for non-English content:
     * 1. All non-Latin writing systems (Indic, Arabic, Cyrillic, CJK, Kana, Hangul, Greek, Hebrew, Southeast Asian, etc.)
     * 2. Common non-English vocabulary, phrases, and media channels in Spanish, Portuguese, French, German, Italian, Turkish, Indonesian, Hindi/Urdu, Tagalog, etc.
     */
    fun isForeignLanguageContent(title: String, channelName: String): Boolean {
        val combined = "$title $channelName"
        val fullText = combined.lowercase()

        // 1. Script Check: Reject if any letter belongs to a non-Latin / non-ASCII writing system
        for (ch in combined) {
            if (ch.isLetter()) {
                val code = ch.code
                if (code in 0x0370..0x03FF || // Greek & Coptic
                    code in 0x0400..0x052F || // Cyrillic & Cyrillic Supplement
                    code in 0x0530..0x058F || // Armenian
                    code in 0x0590..0x05FF || // Hebrew
                    code in 0x0600..0x08FF || // Arabic, Urdu, Persian, Pashto, Arabic Extended
                    code in 0x0900..0x0DFF || // Devanagari, Bengali, Gurmukhi, Gujarati, Oriya, Tamil, Telugu, Kannada, Malayalam, Sinhala
                    code in 0x0E00..0x0E7F || // Thai
                    code in 0x0E80..0x0EFF || // Lao
                    code in 0x0F00..0x0FFF || // Tibetan
                    code in 0x1000..0x109F || // Myanmar / Burmese
                    code in 0x10A0..0x10FF || // Georgian
                    code in 0x1200..0x137F || // Ethiopic / Ge'ez
                    code in 0x1780..0x17FF || // Khmer
                    code in 0x1800..0x18AF || // Mongolian
                    code in 0x1EA0..0x1EFF || // Vietnamese Latin Extended Additional
                    code in 0x2E80..0x33FF || // CJK Radicals, Kangxi, Bopomofo, CJK Symbols, Hiragana, Katakana
                    code in 0x3400..0x4DBF || // CJK Unified Ideographs Extension A
                    code in 0x4E00..0x9FFF || // CJK Unified Ideographs (Chinese Hanzi, Kanji)
                    code in 0xAC00..0xD7AF || // Hangul Syllables (Korean)
                    code in 0x1100..0x11FF || // Hangul Jamo
                    code in 0x3130..0x318F || // Hangul Compatibility Jamo
                    code in 0xFF00..0xFFEF    // Halfwidth and Fullwidth Forms (Asian punctuation & Kana)
                ) {
                    return true
                }
            }
        }

        // 2. Exact multi-word foreign phrases (Spanish, Portuguese, French, German, Italian, Turkish, Indonesian, Hindi/Urdu, etc.)
        if (FOREIGN_PHRASES.any { fullText.contains(it) }) return true

        // 3. Foreign standalone keywords matched as whole tokens to avoid false positives in English words
        // Split text by punctuation, symbols, and whitespace
        val tokens = fullText.split(NON_ALNUM_REGEX).filter { it.isNotBlank() }
        for (token in tokens) {
            if (FOREIGN_WORDS.contains(token)) {
                return true
            }
        }

        return false
    }

    /**
     * Returns high quality YouTube thumbnail URL for a video ID (480x360, 100% reliable, zero 404s).
     */
    fun getThumbnailUrl(videoId: String): String {
        return "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
    }

    /**
     * Returns medium quality fallback YouTube thumbnail URL for a video ID (320x180, ~10KB).
     */
    fun getFallbackThumbnailUrl(videoId: String): String {
        return "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"
    }

    /**
     * Formats seconds into MM:SS or HH:MM:SS format string.
     */
    fun formatSeconds(totalSeconds: Int): String {
        if (totalSeconds <= 0) return "00:00"
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60

        return if (hours > 0) {
            String.format("%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    /**
     * Parses MM:SS or HH:MM:SS string back into seconds integer.
     */
    fun parseFormattedTimeToSeconds(formatted: String): Int {
        val parts = formatted.split(":")
        return try {
            when (parts.size) {
                1 -> parts[0].toInt()
                2 -> parts[0].toInt() * 60 + parts[1].toInt()
                3 -> parts[0].toInt() * 3600 + parts[1].toInt() * 60 + parts[2].toInt()
                else -> 0
            }
        } catch (e: Exception) {
            0
        }
    }
    fun formatViewCount(views: Long): String {
        return when {
            views >= 1_000_000_000 -> String.format(java.util.Locale.US, "%.1fB views", views / 1_000_000_000.0)
            views >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM views", views / 1_000_000.0)
            views >= 1_000 -> String.format(java.util.Locale.US, "%dK views", views / 1_000)
            views > 0 -> "$views views"
            else -> ""
        }
    }

    /**
     * Formats any raw view count string (e.g. "2,177,000 views", "21769", "2.1M views") into compact YouTube format
     */
    fun formatViewCountText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val clean = raw.replace('\u00A0', ' ').trim()

        // Already in compact format: e.g. "1.2M views", "450K views", "12B views"
        if (clean.matches(COMPACT_VIEW_REGEX)) {
            return if (clean.endsWith("views", ignoreCase = true) || clean.endsWith("watching", ignoreCase = true)) clean else "$clean views"
        }

        // Extract numeric part (e.g. "2,177,000", "2.177.000", "21769")
        val match = NUMERIC_VIEW_REGEX.find(clean)
        if (match != null) {
            val numStr = match.groupValues[1].replace(",", "").replace(".", "")
            val count = numStr.toLongOrNull()
            if (count != null && count > 0) {
                val suffix = if (clean.contains("watch", ignoreCase = true)) "watching" else "views"
                return when {
                    count >= 1_000_000_000 -> String.format(java.util.Locale.US, "%.1fB %s", count / 1_000_000_000.0, suffix)
                    count >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM %s", count / 1_000_000.0, suffix)
                    count >= 1_000 -> String.format(java.util.Locale.US, "%dK %s", count / 1_000, suffix)
                    else -> "$count $suffix"
                }
            }
        }

        val smallMatch = SMALL_VIEW_REGEX.find(clean)
        if (smallMatch != null) {
            val smallCount = smallMatch.groupValues[1].toLongOrNull()
            if (smallCount != null) {
                val suffix = if (clean.contains("watch", ignoreCase = true)) "watching" else "views"
                return "$smallCount $suffix"
            }
        }

        return if (clean.endsWith("views", ignoreCase = true) || clean.endsWith("watching", ignoreCase = true)) clean else "$clean views"
    }

    /**
     * Parses view count text like "1.2M views", "45K views", "1,200 views" into a numeric Long.
     */
    fun parseViewCount(viewText: String): Long {
        if (viewText.isBlank()) return 0L
        val clean = viewText.lowercase().replace("views", "").replace("view", "").trim()
        return try {
            when {
                clean.endsWith("b") -> {
                    val num = clean.removeSuffix("b").trim().toDoubleOrNull() ?: 0.0
                    (num * 1_000_000_000L).toLong()
                }
                clean.endsWith("m") -> {
                    val num = clean.removeSuffix("m").trim().toDoubleOrNull() ?: 0.0
                    (num * 1_000_000L).toLong()
                }
                clean.endsWith("k") -> {
                    val num = clean.removeSuffix("k").trim().toDoubleOrNull() ?: 0.0
                    (num * 1_000L).toLong()
                }
                else -> {
                    clean.replace(",", "").replace(".", "").trim().toLongOrNull() ?: 0L
                }
            }
        } catch (e: Exception) {
            0L
        }
    }

    /**
     * Converts epoch milliseconds to a human-readable relative time string.
     * e.g. "2 hours ago", "3 days ago", "5 months ago", "1 year ago"
     */
    fun formatRelativeTime(epochMs: Long): String {
        if (epochMs <= 0) return ""
        val now = System.currentTimeMillis()
        val diffMs = now - epochMs
        if (diffMs < 0) return ""

        val seconds = diffMs / 1000
        val minutes = seconds / 60
        val hours = minutes / 60
        val days = hours / 24
        val months = days / 30
        val years = days / 365

        return when {
            years >= 1 -> if (years == 1L) "1 year ago" else "$years years ago"
            months >= 1 -> if (months == 1L) "1 month ago" else "$months months ago"
            days >= 7 -> "${days / 7} week${if (days / 7 > 1) "s" else ""} ago"
            days >= 1 -> if (days == 1L) "1 day ago" else "$days days ago"
            hours >= 1 -> if (hours == 1L) "1 hour ago" else "$hours hours ago"
            minutes >= 1 -> if (minutes == 1L) "1 minute ago" else "$minutes minutes ago"
            else -> "Just now"
        }
    }

    /**
     * Fallback video search helper (returns empty list so real live InnerTube search results take full priority).
     */
    fun searchYouTubeVideos(query: String): List<com.example.data.model.VideoEntity> {
        return emptyList()
    }

    /**
     * Converts a relative time string like "3 months ago", "Streamed 2 days ago", "Premiered 1 hour ago", "9h ago", "5m ago"
     * into a compact badge label (e.g. "3MO", "2D", "1Y", "5H", "30S", "1W", "LIVE", "NOW").
     * NEVER returns "Latest". Returns defaultIfMissing (empty string by default) if unparsed.
     */
    fun formatCompactTime(relativeTime: String, defaultIfMissing: String = ""): String {
        if (relativeTime.isBlank() || relativeTime.equals("Latest", ignoreCase = true)) return defaultIfMissing
        // Normalize Unicode non-breaking spaces and HTML entities
        val lower = relativeTime.lowercase()
            .replace('\u00A0', ' ')
            .replace('\u202F', ' ')
            .replace("&nbsp;", " ")
            .trim()

        if (lower.contains("live") && !lower.contains("ago") && !lower.contains("streamed")) {
            return "LIVE"
        }
        if (lower.contains("just now") || lower.contains("moments ago")) {
            return "NOW"
        }
        if (lower.contains("yesterday")) {
            return "1D"
        }
        if (lower.contains("today")) {
            return "TODAY"
        }

        val match = PUBLISHED_TIME_REGEX.find(lower)
        if (match != null) {
            val num = match.groupValues[1]
            val unit = match.groupValues[2]
            val suffix = when {
                unit == "s" || unit.startsWith("sec") -> "S"
                unit == "m" || unit.startsWith("min") -> "M"
                unit == "h" || unit.startsWith("hr") || unit.startsWith("hour") -> "H"
                unit == "d" || unit.startsWith("day") -> "D"
                unit == "w" || unit.startsWith("wk") || unit.startsWith("week") -> "W"
                unit == "mo" || unit.startsWith("month") -> "MO"
                unit == "y" || unit.startsWith("yr") || unit.startsWith("year") -> "Y"
                else -> ""
            }
            return "$num$suffix"
        }

        return defaultIfMissing
    }

        private val PUBLISHED_TIME_REGEX = Regex(
        """(\d+)\s*(seconds?|sec|s|minutes?|mins?|min|m|hours?|hrs?|hr|h|days?|d|weeks?|wks?|wk|w|months?|mos?|mo|years?|yrs?|yr|y)\b""",
        RegexOption.IGNORE_CASE
    )
    private val PUBLISHED_TIME_CACHE = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Parses a relative publication string (e.g., "2 hours ago", "5 days ago", "1 year ago", "9h ago", "1 second ago")
     * into estimated elapsed seconds, enabling precise time-based sorting (Newest vs Oldest).
     */
    fun parsePublishedTimeToSeconds(publishedText: String): Long {
        if (publishedText.isBlank() || publishedText.equals("Latest", ignoreCase = true)) {
            return 2L * 86400L // Default to 2 days old (so unparsed videos do not jump ahead of fresh uploads)
        }
        PUBLISHED_TIME_CACHE[publishedText]?.let { return it }

        // Normalize Unicode non-breaking spaces and HTML entities
        val normalized = publishedText.lowercase()
            .replace('\u00A0', ' ')
            .replace('\u202F', ' ')
            .replace("&nbsp;", " ")
            .trim()

        if (normalized.contains("live now") || normalized.contains("just now") || normalized.contains("moments ago") || 
            (normalized.contains("live") && !normalized.contains("ago") && !normalized.contains("streamed")) ||
            normalized.contains("premiering") || normalized.contains("premieres")) {
            PUBLISHED_TIME_CACHE[publishedText] = 0L
            return 0L
        }
        if (normalized.contains("today")) {
            PUBLISHED_TIME_CACHE[publishedText] = 43200L
            return 43200L // ~12 hours
        }
        if (normalized.contains("yesterday")) {
            PUBLISHED_TIME_CACHE[publishedText] = 86400L
            return 86400L // 24 hours
        }

        val match = PUBLISHED_TIME_REGEX.find(normalized)
        val calculated = if (match != null) {
            val num = match.groupValues[1].toLongOrNull() ?: 1L
            val unit = match.groupValues[2].lowercase()
            when {
                unit == "s" || unit.startsWith("sec") -> num
                unit == "m" || unit.startsWith("min") -> num * 60L
                unit == "h" || unit.startsWith("hr") || unit.startsWith("hour") -> num * 3600L
                unit == "d" || unit.startsWith("day") -> num * 86400L
                unit == "w" || unit.startsWith("wk") || unit.startsWith("week") -> num * 604800L
                unit == "mo" || unit.startsWith("month") -> num * 2592000L
                unit == "y" || unit.startsWith("yr") || unit.startsWith("year") -> num * 31536000L
                else -> 2L * 86400L
            }
        } else {
            2L * 86400L
        }

        PUBLISHED_TIME_CACHE[publishedText] = calculated
        return calculated
    }
}