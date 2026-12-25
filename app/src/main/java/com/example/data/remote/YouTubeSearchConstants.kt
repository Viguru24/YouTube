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


internal object YouTubeSearchClient {
    @Volatile internal var lastSearchContinuationToken: String? = null
    internal val searchContinuationTokens = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile internal var innerTubeApiKey: String = System.getenv("VIXZ_INNERTUBE_API_KEY").orEmpty()

    internal fun getSearchToken(key: String?): String? {
        if (!key.isNullOrBlank()) return searchContinuationTokens[key]
        return lastSearchContinuationToken
    }

    internal fun setSearchToken(key: String?, token: String?) {
        if (!key.isNullOrBlank()) {
            if (token.isNullOrBlank()) {
                searchContinuationTokens.remove(key)
            } else {
                searchContinuationTokens[key] = token
                lastSearchContinuationToken = token
            }
        } else {
            lastSearchContinuationToken = token
        }
    }

    internal val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    internal val SEARCH_ENDPOINTS = listOf(
        "https://invidious.flokinet.to/api/v1/search?q=%s&region=US&hl=en",
        "https://inv.nadeko.net/api/v1/search?q=%s&region=US&hl=en",
        "https://invidious.nerdvpn.de/api/v1/search?q=%s&region=US&hl=en",
        "https://invidious.protokolla.fi/api/v1/search?q=%s&region=US&hl=en",
        "https://yewtu.be/api/v1/search?q=%s&region=US&hl=en",
        "https://pipedapi.kavin.rocks/search?q=%s&region=US&filter=all"
    )

    internal data class CacheEntry(val data: List<VideoEntity>, val timestamp: Long)
    internal val memoryCache = java.util.concurrent.ConcurrentHashMap<String, CacheEntry>()
    internal const val CACHE_TTL_MS = 10 * 60 * 1000L // 10 minutes
    private const val MAX_CACHE_ENTRIES = 300

    fun getCached(key: String, forceRefresh: Boolean = false): List<VideoEntity>? {
        if (forceRefresh) return null
        val entry = memoryCache[key] ?: return null
        if (System.currentTimeMillis() - entry.timestamp > CACHE_TTL_MS) {
            memoryCache.remove(key)
            return null
        }
        return entry.data
    }

    fun putCache(key: String, data: List<VideoEntity>) {
        if (data.isNotEmpty()) {
            val now = System.currentTimeMillis()
            // Auto-prune expired entries and cap cache size to prevent memory bloat
            if (memoryCache.size >= MAX_CACHE_ENTRIES) {
                memoryCache.entries.removeIf { now - it.value.timestamp > CACHE_TTL_MS }
                if (memoryCache.size >= MAX_CACHE_ENTRIES) {
                    val oldestKeys = memoryCache.entries
                        .sortedBy { it.value.timestamp }
                        .take(memoryCache.size - MAX_CACHE_ENTRIES + 10)
                        .map { it.key }
                    oldestKeys.forEach { memoryCache.remove(it) }
                }
            }
            memoryCache[key] = CacheEntry(data, now)
        }
    }

    fun clearCache() {
        memoryCache.clear()
    }

    internal fun logD(tag: String, msg: String) {
        try {
            Log.d(tag, msg)
        } catch (e: Exception) { }
    }

    internal val VERIFIED_HANDLES = mapOf(
        "veritasium" to listOf("veritasium", "Veritasium"),
        "cleo abram" to listOf("cleoabram", "CleoAbram"),
        "fireship" to listOf("Fireship"),
        "two minute papers" to listOf("TwoMinutePapers"),
        "mkbhd" to listOf("mkbhd", "MarquesBrownlee"),
        "marques brownlee" to listOf("mkbhd", "MarquesBrownlee"),
        "matt wolfe" to listOf("mreflow", "MattWolfe"),
        "daily dose of internet" to listOf("DailyDoseOfInternet"),
        "mark rober" to listOf("MarkRober"),
        "colin and samir" to listOf("ColinandSamir"),
        "gordon ramsay" to listOf("gordonramsay"),
        "bbc news" to listOf("bbcnews", "BBCNews"),
        "lex fridman" to listOf("lexfridman"),
        "the joe rogan experience" to listOf("joerogan"),
        "joe rogan" to listOf("joerogan"),
        "huberman lab" to listOf("hubermanlab"),
        "andrew huberman" to listOf("hubermanlab"),
        "timcast irl" to listOf("TimcastIRL"),
        "matthew berman" to listOf("matthew_berman"),
        "world of ai" to listOf("WorldofAI"),
        "worldofai" to listOf("WorldofAI"),
        "theprimetime" to listOf("ThePrimeTimeagen"),
        "david ondrej" to listOf("davidondrej"),
        "dwarkesh patel" to listOf("dwarkeshpatel"),
        "lofi girl" to listOf("LofiGirl"),
        "chilledcow" to listOf("LofiGirl"),
        "sabine hossenfelder" to listOf("SabineHossenfelder"),
        "unherd" to listOf("UnHerd"),
        "triggernometry" to listOf("triggernometry"),
        "valuetainment" to listOf("VALUETAINMENT"),
        "two bit da vinci" to listOf("TwoBitdaVinci"),
        "xiaomanyc" to listOf("xiaomanyc"),
        "yannic kilcher" to listOf("YannicKilcher"),
        "right side broadcasting network" to listOf("RSBN"),
        "turning point usa" to listOf("turningpointusa"),
        "benny johnson" to listOf("BennyJohnson"),
        "alex ziskind" to listOf("AlexZiskind"),
        "anastasi in tech" to listOf("AnastasiInTech"),
        "gameranx" to listOf("gameranxTV"),
        "ign" to listOf("IGN"),
        "digital foundry" to listOf("DigitalFoundry"),
        "doctor alekseev" to listOf("DoctorAlekseev"),
        "doug in exile" to listOf("DougInExile"),
        "dr. steve turley" to listOf("DrSteveTurley"),
        "steve turley" to listOf("DrSteveTurley"),
        "france 24 english" to listOf("France24_en"),
        "firstpost" to listOf("Firstpost"),
        "fox news clips" to listOf("FoxNews"),
        "gbnews" to listOf("GBNewsOnline"),
        "the rubin report" to listOf("RubinReport"),
        "the podcast of the lotus eaters" to listOf("thepodcastofthelotuseaters"),
        "liberal hivemind" to listOf("LiberalHivemind"),
        "redacted" to listOf("RedactedNews"),
        "peter h. diamandis" to listOf("peterhdiamandis"),
        "julian goldie seo" to listOf("JulianGoldieSEO"),
        "solving the money problem" to listOf("SolvingTheMoneyProblem"),
        "stephen gardner" to listOf("StephenGardnerShow"),
        "tousi tv" to listOf("TousiTV"),
        "trish regan" to listOf("Trish_Regan"),
        "ticker symbol: you" to listOf("tickersymbolyou"),
        "ai revolution" to listOf("AIRevolution"),
        "ai samson" to listOf("AISamson"),
        "amala ekpunobi" to listOf("AmalaEkpunobi"),
        "bestintesla" to listOf("BestInTESLA"),
        "business basics" to listOf("BusinessBasics"),
        "better stack" to listOf("BetterStack"),
        "brandon lehman" to listOf("BrandonLehman"),
        "house of el" to listOf("HouseOfEl"),
        "jcristina" to listOf("JCristina"),
        "jack roberts" to listOf("JackRoberts"),
        "jane zhang" to listOf("JaneZhang"),
        "jazzy skye" to listOf("JazzySkye"),
        "jeff taylor" to listOf("JeffTaylor"),
        "julia mccoy" to listOf("JuliaMcCoy"),
        "larry with larry elder" to listOf("larryelder"),
        "larry elder" to listOf("larryelder"),
        "landeur" to listOf("Landeur"),
        "lauren jumps" to listOf("laurenjumps"),
        "logically answered" to listOf("LogicallyAnswered"),
        "magnus midtbø" to listOf("magnusmidtbo"),
        "magnus midtbo" to listOf("magnusmidtbo"),
        "ncs" to listOf("NoCopyrightSounds"),
        "news24" to listOf("News24"),
        "oriental pearl" to listOf("OrientalPearl"),
        "pearl" to listOf("justpearlythings"),
        "professor nez" to listOf("ProfessorNez"),
        "sadhguru" to listOf("sadhguru"),
        "tina huang" to listOf("TinaHuang1"),
        "warren smith - secret scholar" to listOf("SecretScholarSociety"),
        "what lurks beneath" to listOf("WhatLurksBeneath"),
        "sakitech" to listOf("sakitech"),
        "ai news & strategy" to listOf("AINewsAndStrategy", "ainewsstrategy"),
        "andré duqum" to listOf("andreduqum"),
        "andre duqum" to listOf("andreduqum")
    )

    internal val channelHandleCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    internal val channelSubscribersCache = java.util.concurrent.ConcurrentHashMap<String, String>()
}
