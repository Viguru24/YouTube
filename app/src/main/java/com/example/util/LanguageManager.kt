package com.example.util

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object LanguageManager {
    private const val PREFS_NAME = "vixz_language_prefs"
    private const val KEY_LANGUAGE = "selected_app_language"

    private val _currentLanguage = MutableStateFlow(AppLanguage.EN)
    val currentLanguage: StateFlow<AppLanguage> = _currentLanguage.asStateFlow()

    private val translations: Map<AppLanguage, AppStrings> by lazy {
        westernLanguageTranslations + globalLanguageTranslations
    }

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedLangName = prefs.getString(KEY_LANGUAGE, AppLanguage.EN.name) ?: AppLanguage.EN.name
        val lang = try {
            AppLanguage.valueOf(savedLangName)
        } catch (e: Exception) {
            AppLanguage.EN
        }
        _currentLanguage.value = lang
    }

    fun setLanguage(context: Context, language: AppLanguage) {
        _currentLanguage.value = language
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LANGUAGE, language.name).apply()
    }

    fun getStrings(language: AppLanguage): AppStrings {
        return translations[language] ?: translations[AppLanguage.EN]!!
    }

    fun localizeRelativeTime(raw: String?, lang: AppLanguage): String =
        LanguageTimeFormatter.localizeRelativeTime(raw, lang)

    fun localizeViewCount(raw: String?, lang: AppLanguage): String =
        LanguageTimeFormatter.localizeViewCount(raw, lang)
}
