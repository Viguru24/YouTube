package com.example.data

import android.content.Context
import org.json.JSONArray

/**
 * Lightweight local search history store backed by SharedPreferences.
 * Keeps the most recent unique search queries across app restarts.
 */
object SearchHistoryStore {
    private const val PREFS_NAME = "vixz_search_history"
    private const val KEY_QUERIES = "recent_queries_json"
    private const val MAX_ITEMS = 25

    fun getHistory(context: Context): List<String> {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_QUERIES, null) ?: return emptyList()
            val arr = JSONArray(raw)
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "").trim()
                if (item.isNotBlank()) list.add(item)
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addQuery(context: Context, query: String): List<String> {
        val clean = query.trim()
        if (clean.length < 2 || clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            return getHistory(context)
        }
        val current = getHistory(context).toMutableList()
        current.removeAll { it.equals(clean, ignoreCase = true) }
        current.add(0, clean)
        val trimmed = current.take(MAX_ITEMS)
        save(context, trimmed)
        return trimmed
    }

    fun removeQuery(context: Context, query: String): List<String> {
        val current = getHistory(context).filterNot { it.equals(query.trim(), ignoreCase = true) }
        save(context, current)
        return current
    }

    fun clear(context: Context): List<String> {
        save(context, emptyList())
        return emptyList()
    }

    private fun save(context: Context, items: List<String>) {
        try {
            val arr = JSONArray()
            items.forEach { arr.put(it) }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_QUERIES, arr.toString())
                .apply()
        } catch (_: Exception) { }
    }
}
