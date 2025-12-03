package com.gram.screentl

import android.content.Context
import android.graphics.Color // Pakai android.graphics.Color untuk int

object Prefs {
    private const val PREF_NAME = "screentl_prefs"

    // Keys Existing
    private const val KEY_ENGINE = "engine"
    private const val KEY_DEEPL_KEY = "deepl_key"
    private const val KEY_GOOGLE_KEY = "google_key"
    private const val KEY_TARGET_LANG = "target_lang"
    private const val KEY_CUSTOM_ICON = "custom_icon_uri"
    private const val KEY_AUTO_TTS = "auto_tts"
    private const val KEY_FIRST_RUN = "is_first_run"

    // --- NEW: THEME KEYS ---
    private const val KEY_THEME_PRIMARY = "theme_primary"
    private const val KEY_THEME_SURFACE = "theme_surface"

    private fun getPrefs(context: Context) = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    // --- API KEYS & ENGINE ---
    fun getEngine(context: Context): String = getPrefs(context).getString(KEY_ENGINE, "GOOGLE") ?: "GOOGLE"
    fun setEngine(context: Context, engine: String) = getPrefs(context).edit().putString(KEY_ENGINE, engine).apply()

    fun getDeepLKey(context: Context): String = getPrefs(context).getString(KEY_DEEPL_KEY, "") ?: ""
    fun setDeepLKey(context: Context, key: String) = getPrefs(context).edit().putString(KEY_DEEPL_KEY, key).apply()

    fun getGoogleKey(context: Context): String = getPrefs(context).getString(KEY_GOOGLE_KEY, "") ?: ""
    fun setGoogleKey(context: Context, key: String) = getPrefs(context).edit().putString(KEY_GOOGLE_KEY, key).apply()

    // --- SETTINGS ---
    fun getTargetLanguage(context: Context): String = getPrefs(context).getString(KEY_TARGET_LANG, "ID") ?: "ID"
    fun saveTargetLanguage(context: Context, lang: String) = getPrefs(context).edit().putString(KEY_TARGET_LANG, lang).apply()

    fun isAutoTTS(context: Context): Boolean = getPrefs(context).getBoolean(KEY_AUTO_TTS, false)
    fun setAutoTTS(context: Context, isEnabled: Boolean) = getPrefs(context).edit().putBoolean(KEY_AUTO_TTS, isEnabled).apply()

    // --- CUSTOM ICON ---
    fun getCustomIconUri(context: Context): String? = getPrefs(context).getString(KEY_CUSTOM_ICON, null)
    fun saveCustomIconUri(context: Context, uri: String) = getPrefs(context).edit().putString(KEY_CUSTOM_ICON, uri).apply()

    fun resetCustomIcon(context: Context) {
        getPrefs(context).edit().remove(KEY_CUSTOM_ICON).remove(KEY_THEME_PRIMARY).remove(KEY_THEME_SURFACE).apply()
    }

    // --- NEW: THEME PERSISTENCE ---
    fun saveThemeColors(context: Context, primary: Int, surface: Int) {
        getPrefs(context).edit()
            .putInt(KEY_THEME_PRIMARY, primary)
            .putInt(KEY_THEME_SURFACE, surface)
            .apply()
    }

    fun getPrimaryColor(context: Context): Int = getPrefs(context).getInt(KEY_THEME_PRIMARY, Color.parseColor("#FAB387"))
    fun getSurfaceColor(context: Context): Int = getPrefs(context).getInt(KEY_THEME_SURFACE, Color.parseColor("#1E1E1E"))

    // --- ONBOARDING ---
    fun isFirstRun(context: Context): Boolean = getPrefs(context).getBoolean(KEY_FIRST_RUN, true)
    fun setFirstRunDone(context: Context) = getPrefs(context).edit().putBoolean(KEY_FIRST_RUN, false).apply()

    fun getAppVersion(): String = "1.0.0"
}