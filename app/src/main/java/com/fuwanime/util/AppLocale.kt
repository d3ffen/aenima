package com.fuwanime.util

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/** Languages this fork ships. Arabic is the product default; Indonesian/Malay are no longer offered. */
val SUPPORTED_LANGUAGES = listOf("ar", "en", "zh")

private const val PREFS = "locale"
private const val KEY_TAG = "tag"

private fun String.normalized() = if (this == "in") "id" else this // legacy ISO code Android may report

/** Explicit [tag] wins; otherwise the system language if we ship it, else Arabic (the fork's default). */
fun resolveAppLocale(tag: String?, system: Locale): Locale {
    if (!tag.isNullOrEmpty()) return Locale.forLanguageTag(tag)
    val lang = system.language.normalized()
    return when {
        lang == "zh" -> Locale.SIMPLIFIED_CHINESE
        lang in SUPPORTED_LANGUAGES -> Locale(lang)
        else -> Locale.forLanguageTag("ar")
    }
}

/** Legal texts exist in Arabic and English; other app languages show English. */
fun legalLocale(appLocale: Locale): Locale =
    if (appLocale.language.normalized() == "ar") Locale.forLanguageTag("ar") else Locale.ENGLISH

private fun Context.localePrefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

fun savedLanguageTag(context: Context): String? = context.localePrefs().getString(KEY_TAG, null)?.ifEmpty { null }

/** First launch of a fresh install starts in Arabic; the user can still pick English or Chinese in Settings. */
fun ensureDefaultArabicLanguage(context: Context) {
    if (savedLanguageTag(context) != null) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val manager = context.getSystemService(LocaleManager::class.java) ?: return
        if (manager.applicationLocales.isEmpty) manager.applicationLocales = LocaleList.forLanguageTags("ar")
    } else {
        context.localePrefs().edit().putString(KEY_TAG, "ar").apply()
    }
}

/** [tag] null = follow the system. Below API 33 the choice is stored by us and the activity recreated. */
fun setAppLanguage(activity: Activity, tag: String?) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag ?: "")
    } else {
        activity.localePrefs().edit().putString(KEY_TAG, tag).apply()
        activity.recreate()
    }
}

/** API 33+ the platform applies the per-app locale itself; below that we wrap the context. */
fun localizedContext(context: Context): Context {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return context
    // Locale only: a full copy would freeze orientation/uiMode/fontScale that MainActivity handles in place.
    val config = android.content.res.Configuration().apply { setLocale(resolveAppLocale(savedLanguageTag(context), Locale.getDefault())) }
    return context.createConfigurationContext(config)
}

/** null means "follow the system". */
fun currentLanguageTag(context: Context): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags().ifEmpty { null }
    } else {
        savedLanguageTag(context)
    }
