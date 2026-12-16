package com.livecaption.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import androidx.appcompat.app.AppCompatDelegate
import kotlin.math.roundToInt

object PreferencesManager {
    private const val PREFS_NAME = "live_caption_prefs"
    private const val SECRET_PREFS_NAME = "live_caption_secrets"

    private const val KEY_TARGET_LANGUAGE = "target_language"
    private const val KEY_TEXT_SIZE_SP = "subtitle_text_size_sp"
    private const val KEY_SHOW_SOURCE_TEXT = "show_japanese_line"
    private const val KEY_BG_OPACITY_PERCENT = "subtitle_bg_opacity_percent"
    private const val KEY_CAPTION_COLOR = "subtitle_caption_color"
    private const val KEY_THEME_MODE = "theme_mode"

    private const val KEY_PROVIDER = "ai_provider"
    private const val KEY_API_KEY_PREFIX = "api_key_"
    private const val KEY_MODEL_PREFIX = "model_"
    private const val KEY_STT_MODEL_PREFIX = "stt_model_"
    private const val KEY_BASE_URL_PREFIX = "base_url_"
    private const val KEY_STYLE_PREFIX = "translation_style_"
    private const val KEY_CUSTOM_PROMPT_PREFIX = "custom_prompt_"

    const val MIN_TEXT_SIZE_SP = 12f
    const val MAX_TEXT_SIZE_SP = 28f
    const val TEXT_SIZE_STEP_SP = 2f
    const val DEFAULT_TEXT_SIZE_SP = 16f

    const val MIN_OPACITY = 0
    const val MAX_OPACITY = 100
    const val OPACITY_LOW = 60
    const val OPACITY_MEDIUM = 78
    const val OPACITY_HIGH = 95
    const val DEFAULT_OPACITY = OPACITY_MEDIUM

    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun secretPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(SECRET_PREFS_NAME, Context.MODE_PRIVATE)

    private fun normalizeLang(languageCode: String): String =
        if (languageCode == "en") "en" else "id"

    fun getTargetLanguage(context: Context): String {
        return prefs(context).getString(KEY_TARGET_LANGUAGE, ApiConfig.DEFAULT_TARGET_LANGUAGE)
            ?: ApiConfig.DEFAULT_TARGET_LANGUAGE
    }

    fun setTargetLanguage(context: Context, languageCode: String) {
        prefs(context).edit().putString(KEY_TARGET_LANGUAGE, normalizeLang(languageCode)).apply()
    }

    fun getTextSizeSp(context: Context): Float {
        return prefs(context).getFloat(KEY_TEXT_SIZE_SP, DEFAULT_TEXT_SIZE_SP)
            .coerceIn(MIN_TEXT_SIZE_SP, MAX_TEXT_SIZE_SP)
    }

    fun setTextSizeSp(context: Context, sizeSp: Float) {
        val clamped = sizeSp.coerceIn(MIN_TEXT_SIZE_SP, MAX_TEXT_SIZE_SP)
        prefs(context).edit().putFloat(KEY_TEXT_SIZE_SP, clamped).apply()
    }

    fun isShowSourceText(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_SOURCE_TEXT, true)
    }

    fun setShowSourceText(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_SOURCE_TEXT, show).apply()
    }

    fun getBackgroundOpacityPercent(context: Context): Int {
        return prefs(context).getInt(KEY_BG_OPACITY_PERCENT, DEFAULT_OPACITY)
            .coerceIn(MIN_OPACITY, MAX_OPACITY)
    }

    fun setBackgroundOpacityPercent(context: Context, percent: Int) {
        val normalized = percent.coerceIn(MIN_OPACITY, MAX_OPACITY)
        prefs(context).edit().putInt(KEY_BG_OPACITY_PERCENT, normalized).apply()
    }

    fun opacityPercentToAlpha(percent: Int): Int {
        val clamped = percent.coerceIn(MIN_OPACITY, MAX_OPACITY)
        return (clamped * 255.0 / 100.0).roundToInt().coerceIn(0, 255)
    }

    fun overlayScrimColor(percent: Int): Int {
        val alpha = opacityPercentToAlpha(percent)
        return Color.argb(alpha, 0x18, 0x14, 0x11)
    }

    fun getCaptionColor(context: Context): CaptionColor {
        val id = prefs(context).getString(KEY_CAPTION_COLOR, CaptionColor.WHITE.id)
        return CaptionColor.fromId(id)
    }

    fun setCaptionColor(context: Context, color: CaptionColor) {
        prefs(context).edit().putString(KEY_CAPTION_COLOR, color.id).apply()
    }

    fun getThemeMode(context: Context): String {
        return prefs(context).getString(KEY_THEME_MODE, THEME_SYSTEM) ?: THEME_SYSTEM
    }

    fun setThemeMode(context: Context, mode: String) {
        val normalized = when (mode) {
            THEME_LIGHT -> THEME_LIGHT
            THEME_DARK -> THEME_DARK
            else -> THEME_SYSTEM
        }
        prefs(context).edit().putString(KEY_THEME_MODE, normalized).apply()
    }

    fun applySavedTheme(context: Context) {
        val nightMode = when (getThemeMode(context)) {
            THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != nightMode) {
            AppCompatDelegate.setDefaultNightMode(nightMode)
        }
    }

    fun getProvider(context: Context): TranslateProvider {
        val id = prefs(context).getString(KEY_PROVIDER, TranslateProvider.GEMINI_LIVE.id)
        return TranslateProvider.fromId(id)
    }

    fun setProvider(context: Context, provider: TranslateProvider) {
        prefs(context).edit().putString(KEY_PROVIDER, provider.id).apply()
    }

    fun getApiKey(context: Context, provider: TranslateProvider = getProvider(context)): String {
        return secretPrefs(context).getString("$KEY_API_KEY_PREFIX${provider.id}", "")?.trim().orEmpty()
    }

    fun setApiKey(context: Context, provider: TranslateProvider, apiKey: String) {
        val trimmed = apiKey.trim()
        val editor = secretPrefs(context).edit()
        if (trimmed.isEmpty()) {
            editor.remove("$KEY_API_KEY_PREFIX${provider.id}")
        } else {
            editor.putString("$KEY_API_KEY_PREFIX${provider.id}", trimmed)
        }
        editor.apply()
    }

    fun hasActiveApiKey(context: Context): Boolean {
        return getApiKey(context).isNotBlank()
    }

    fun getModel(context: Context, provider: TranslateProvider = getProvider(context)): String {
        val saved = prefs(context).getString("$KEY_MODEL_PREFIX${provider.id}", "")?.trim().orEmpty()
        return saved.ifBlank { provider.defaultModel }
    }

    fun setModel(context: Context, provider: TranslateProvider, model: String) {
        val trimmed = model.trim()
        val editor = prefs(context).edit()
        if (trimmed.isEmpty()) {
            editor.remove("$KEY_MODEL_PREFIX${provider.id}")
        } else {
            editor.putString("$KEY_MODEL_PREFIX${provider.id}", trimmed)
        }
        editor.apply()
    }

    fun getSttModel(context: Context, provider: TranslateProvider = getProvider(context)): String {
        val saved = prefs(context).getString("$KEY_STT_MODEL_PREFIX${provider.id}", "")?.trim().orEmpty()
        return saved.ifBlank { provider.defaultSttModel }
    }

    fun setSttModel(context: Context, provider: TranslateProvider, sttModel: String) {
        val trimmed = sttModel.trim()
        val editor = prefs(context).edit()
        if (trimmed.isEmpty()) {
            editor.remove("$KEY_STT_MODEL_PREFIX${provider.id}")
        } else {
            editor.putString("$KEY_STT_MODEL_PREFIX${provider.id}", trimmed)
        }
        editor.apply()
    }

    fun getBaseUrl(context: Context, provider: TranslateProvider = getProvider(context)): String {
        val saved = prefs(context).getString("$KEY_BASE_URL_PREFIX${provider.id}", "")?.trim().orEmpty()
        return saved.ifBlank { provider.defaultBaseUrl }
    }

    fun setBaseUrl(context: Context, provider: TranslateProvider, baseUrl: String) {
        val trimmed = baseUrl.trim().trimEnd('/')
        val editor = prefs(context).edit()
        if (trimmed.isEmpty()) {
            editor.remove("$KEY_BASE_URL_PREFIX${provider.id}")
        } else {
            editor.putString("$KEY_BASE_URL_PREFIX${provider.id}", trimmed)
        }
        editor.apply()
    }

    fun resetProviderEndpointDefaults(context: Context, provider: TranslateProvider) {
        prefs(context).edit()
            .remove("$KEY_MODEL_PREFIX${provider.id}")
            .remove("$KEY_STT_MODEL_PREFIX${provider.id}")
            .remove("$KEY_BASE_URL_PREFIX${provider.id}")
            .apply()
    }

    fun getTranslationStyle(context: Context, languageCode: String): TranslationStyle {
        val lang = normalizeLang(languageCode)
        val raw = prefs(context).getString("$KEY_STYLE_PREFIX$lang", TranslationStyle.FANSUB.id)
        return TranslationStyle.fromId(raw)
    }

    fun setTranslationStyle(context: Context, languageCode: String, style: TranslationStyle) {
        val lang = normalizeLang(languageCode)
        prefs(context).edit().putString("$KEY_STYLE_PREFIX$lang", style.id).apply()
    }

    fun getCustomPrompt(context: Context, languageCode: String): String {
        val lang = normalizeLang(languageCode)
        return prefs(context).getString("$KEY_CUSTOM_PROMPT_PREFIX$lang", "").orEmpty()
    }

    fun setCustomPrompt(context: Context, languageCode: String, prompt: String) {
        val lang = normalizeLang(languageCode)
        val editor = prefs(context).edit()
        if (prompt.isBlank()) {
            editor.remove("$KEY_CUSTOM_PROMPT_PREFIX$lang")
        } else {
            editor.putString("$KEY_CUSTOM_PROMPT_PREFIX$lang", prompt.trim())
        }
        editor.apply()
    }

    fun getEffectiveSystemInstruction(context: Context, languageCode: String): String {
        val lang = normalizeLang(languageCode)
        val style = getTranslationStyle(context, lang)
        if (style == TranslationStyle.CUSTOM) {
            val custom = getCustomPrompt(context, lang).trim()
            if (custom.isNotEmpty()) {
                return custom
            }
        }
        return ApiConfig.getPresetInstruction(style, lang)
    }

    fun resetTranslationBehavior(context: Context, languageCode: String) {
        val lang = normalizeLang(languageCode)
        prefs(context).edit()
            .putString("$KEY_STYLE_PREFIX$lang", TranslationStyle.FANSUB.id)
            .remove("$KEY_CUSTOM_PROMPT_PREFIX$lang")
            .apply()
    }

    fun buildSessionConfig(
        context: Context,
        targetLanguage: String = getTargetLanguage(context)
    ): TranslationSessionConfig {
        val lang = normalizeLang(targetLanguage)
        val provider = getProvider(context)
        val apiKey = getApiKey(context, provider)
        val rawModel = getModel(context, provider)
        val model = if (provider == TranslateProvider.GEMINI_LIVE) {
            ApiConfig.normalizeGeminiModel(rawModel)
        } else {
            rawModel
        }
        val baseUrl = getBaseUrl(context, provider)
        val sttModel = getSttModel(context, provider)
        val userInstruction = getEffectiveSystemInstruction(context, lang)
        val systemInstruction = ApiConfig.buildClientSystemInstruction(provider, lang, userInstruction)

        return TranslationSessionConfig(
            provider = provider,
            apiKey = apiKey,
            model = model,
            baseUrl = baseUrl,
            sttModel = sttModel,
            targetLanguage = lang,
            systemInstruction = systemInstruction
        )
    }
}
