package com.livecaption.app

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.livecaption.app.databinding.ActivitySettingsBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val activityScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var connectionTestJob: Job? = null

    private var selectedProvider = TranslateProvider.GEMINI_LIVE
    private var selectedPromptLang = ApiConfig.DEFAULT_TARGET_LANGUAGE
    private var suppressPromptWatcher = false
    private var suppressProviderWatcher = false

    private val draftApiKeys = mutableMapOf<TranslateProvider, String>()
    private val draftModels = mutableMapOf<TranslateProvider, String>()
    private val draftSttModels = mutableMapOf<TranslateProvider, String>()
    private val draftBaseUrls = mutableMapOf<TranslateProvider, String>()

    private val draftStyles = mutableMapOf<String, TranslationStyle>()
    private val draftPrompts = mutableMapOf<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PreferencesManager.applySavedTheme(this)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        loadInitialDrafts()
        setupListeners()
        bindProviderSection()
        bindBehaviorSection()
        binding.tvSettingsSaveHelper.text = getString(
            if (CaptionService.isRunning) {
                R.string.settings_save_helper_live
            } else {
                R.string.settings_save_helper
            }
        )
    }

    override fun onDestroy() {
        connectionTestJob?.cancel()
        activityScope.cancel()
        super.onDestroy()
    }

    private fun loadInitialDrafts() {
        selectedProvider = PreferencesManager.getProvider(this)
        selectedPromptLang = if (PreferencesManager.getTargetLanguage(this) == "en") "en" else "id"

        TranslateProvider.entries.forEach { provider ->
            draftApiKeys[provider] = PreferencesManager.getApiKey(this, provider)
            draftModels[provider] = PreferencesManager.getModel(this, provider)
            draftSttModels[provider] = PreferencesManager.getSttModel(this, provider)
            draftBaseUrls[provider] = PreferencesManager.getBaseUrl(this, provider)
        }

        listOf("id", "en").forEach { lang ->
            val style = PreferencesManager.getTranslationStyle(this, lang)
            draftStyles[lang] = style
            draftPrompts[lang] = if (style == TranslationStyle.CUSTOM) {
                PreferencesManager.getCustomPrompt(this, lang)
                    .ifBlank { ApiConfig.getPresetInstruction(TranslationStyle.FANSUB, lang) }
            } else {
                ApiConfig.getPresetInstruction(style, lang)
            }
        }
    }

    private fun setupListeners() {
        binding.btnSettingsBack.setOnClickListener { finish() }

        binding.cardProviderGemini.setOnClickListener { switchProvider(TranslateProvider.GEMINI_LIVE) }
        binding.cardProviderOpenAi.setOnClickListener { switchProvider(TranslateProvider.OPENAI_REALTIME) }
        binding.cardProviderGroq.setOnClickListener { switchProvider(TranslateProvider.GROQ) }
        binding.cardProviderCompat.setOnClickListener { switchProvider(TranslateProvider.OPENAI_COMPATIBLE) }

        binding.btnTestConnection.setOnClickListener {
            runConnectionTest()
        }

        val clearTestOnEdit = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!suppressProviderWatcher) {
                    clearConnectionTestResult()
                }
            }
        }
        binding.etApiKey.addTextChangedListener(clearTestOnEdit)
        binding.etModel.addTextChangedListener(clearTestOnEdit)
        binding.etBaseUrl.addTextChangedListener(clearTestOnEdit)

        binding.btnResetProviderDefaults.setOnClickListener {
            draftModels[selectedProvider] = selectedProvider.defaultModel
            draftSttModels[selectedProvider] = selectedProvider.defaultSttModel
            draftBaseUrls[selectedProvider] = selectedProvider.defaultBaseUrl
            binding.tilBaseUrl.error = null
            clearConnectionTestResult()
            bindProviderInputs()
            Toast.makeText(this, "Model default ${selectedProvider.displayName} dipulihkan", Toast.LENGTH_SHORT).show()
        }

        binding.btnPromptLangId.setOnClickListener { switchPromptLanguage("id") }
        binding.btnPromptLangEn.setOnClickListener { switchPromptLanguage("en") }

        binding.btnStyleFansub.setOnClickListener { selectStylePreset(TranslationStyle.FANSUB) }
        binding.btnStyleNatural.setOnClickListener { selectStylePreset(TranslationStyle.NATURAL) }
        binding.btnStyleFormal.setOnClickListener { selectStylePreset(TranslationStyle.FORMAL) }
        binding.btnStyleExplicit.setOnClickListener { selectStylePreset(TranslationStyle.EXPLICIT) }
        binding.btnStyleCustom.setOnClickListener { selectStylePreset(TranslationStyle.CUSTOM) }

        binding.etSystemPrompt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressPromptWatcher) return
                val text = s?.toString().orEmpty()
                draftPrompts[selectedPromptLang] = text
                if (draftStyles[selectedPromptLang] != TranslationStyle.CUSTOM) {
                    draftStyles[selectedPromptLang] = TranslationStyle.CUSTOM
                    applyStyleChips(TranslationStyle.CUSTOM)
                }
                updatePromptHint(text)
            }
        })

        binding.btnResetPrompt.setOnClickListener {
            draftStyles[selectedPromptLang] = TranslationStyle.FANSUB
            val defaultPrompt = ApiConfig.getPresetInstruction(TranslationStyle.FANSUB, selectedPromptLang)
            draftPrompts[selectedPromptLang] = defaultPrompt
            bindBehaviorSection()
            Toast.makeText(this, "Prompt dikembalikan ke default", Toast.LENGTH_SHORT).show()
        }

        binding.btnSaveSettings.setOnClickListener {
            saveAndClose()
        }
    }

    private fun flushCurrentProviderInputs() {
        draftApiKeys[selectedProvider] = binding.etApiKey.text?.toString()?.trim().orEmpty()
        draftModels[selectedProvider] = binding.etModel.text?.toString()?.trim().orEmpty()
        draftSttModels[selectedProvider] = binding.etSttModel.text?.toString()?.trim().orEmpty()
        draftBaseUrls[selectedProvider] = binding.etBaseUrl.text?.toString()?.trim().orEmpty()
    }

    private fun flushCurrentPromptInput() {
        draftPrompts[selectedPromptLang] = binding.etSystemPrompt.text?.toString().orEmpty()
    }

    private fun switchProvider(nextProvider: TranslateProvider) {
        if (selectedProvider == nextProvider) return
        flushCurrentProviderInputs()
        clearConnectionTestResult()
        selectedProvider = nextProvider
        binding.tilBaseUrl.error = null
        bindProviderSection()
    }

    private fun clearConnectionTestResult() {
        connectionTestJob?.cancel()
        connectionTestJob = null
        binding.btnTestConnection.isEnabled = true
        binding.btnTestConnection.text = getString(R.string.action_test_connection)
        binding.cardTestResult.visibility = View.GONE
    }

    private fun runConnectionTest() {
        flushCurrentProviderInputs()

        val provider = selectedProvider
        val apiKey = draftApiKeys[provider].orEmpty()
        val model = draftModels[provider].orEmpty()
        val baseUrl = draftBaseUrls[provider].orEmpty()

        if (provider == TranslateProvider.OPENAI_COMPATIBLE &&
            baseUrl.isNotBlank() &&
            !ApiConnectionTester.isValidHttpUrl(baseUrl)
        ) {
            binding.tilBaseUrl.error = "Gunakan URL dengan awalan http:// atau https://"
        } else {
            binding.tilBaseUrl.error = null
        }

        connectionTestJob?.cancel()
        binding.btnTestConnection.isEnabled = false
        binding.btnTestConnection.text = getString(R.string.action_testing_connection)

        val loadingColor = ContextCompat.getColor(this, R.color.accent_on_container)
        binding.cardTestResult.setBackgroundResource(R.drawable.bg_banner_connecting)
        binding.pbTestConnection.visibility = View.VISIBLE
        binding.ivTestResultIcon.visibility = View.GONE
        binding.tvTestResultTitle.setTextColor(loadingColor)
        binding.tvTestResultDetail.setTextColor(loadingColor)
        binding.tvTestResultTitle.text = getString(R.string.test_conn_loading)
        binding.tvTestResultDetail.text = "Menghubungkan ke ${provider.displayName}"
        binding.cardTestResult.visibility = View.VISIBLE

        connectionTestJob = activityScope.launch {
            val result = ApiConnectionTester.testConnection(
                provider = provider,
                apiKey = apiKey,
                model = model,
                baseUrl = baseUrl
            )
            if (isFinishing || isDestroyed) return@launch
            showConnectionTestResult(result)
        }
    }

    private fun showConnectionTestResult(result: ConnectionTestResult) {
        binding.btnTestConnection.isEnabled = true
        binding.btnTestConnection.text = getString(R.string.action_test_connection)
        binding.pbTestConnection.visibility = View.GONE
        binding.ivTestResultIcon.visibility = View.VISIBLE

        if (result.success) {
            val okColor = ContextCompat.getColor(this, R.color.status_live_text)
            binding.cardTestResult.setBackgroundResource(R.drawable.bg_banner_live)
            binding.ivTestResultIcon.setImageResource(R.drawable.ic_check)
            binding.ivTestResultIcon.imageTintList = ColorStateList.valueOf(okColor)
            binding.tvTestResultTitle.setTextColor(okColor)
            binding.tvTestResultDetail.setTextColor(okColor)
        } else {
            val errColor = ContextCompat.getColor(this, R.color.status_error_text)
            binding.cardTestResult.setBackgroundResource(R.drawable.bg_banner_error)
            binding.ivTestResultIcon.setImageResource(R.drawable.ic_warning)
            binding.ivTestResultIcon.imageTintList = ColorStateList.valueOf(errColor)
            binding.tvTestResultTitle.setTextColor(errColor)
            binding.tvTestResultDetail.setTextColor(errColor)
        }

        binding.tvTestResultTitle.text = result.title
        binding.tvTestResultDetail.text = result.detail
        binding.cardTestResult.visibility = View.VISIBLE
    }

    private fun bindProviderSection() {
        styleProviderCard(
            binding.cardProviderGemini,
            binding.tvProviderGeminiTitle,
            binding.ivCheckGemini,
            selectedProvider == TranslateProvider.GEMINI_LIVE
        )
        styleProviderCard(
            binding.cardProviderOpenAi,
            binding.tvProviderOpenAiTitle,
            binding.ivCheckOpenAi,
            selectedProvider == TranslateProvider.OPENAI_REALTIME
        )
        styleProviderCard(
            binding.cardProviderGroq,
            binding.tvProviderGroqTitle,
            binding.ivCheckGroq,
            selectedProvider == TranslateProvider.GROQ
        )
        styleProviderCard(
            binding.cardProviderCompat,
            binding.tvProviderCompatTitle,
            binding.ivCheckCompat,
            selectedProvider == TranslateProvider.OPENAI_COMPATIBLE
        )

        binding.tvProviderHelper.text = selectedProvider.helperNote
        binding.tilApiKey.hint = "${getString(R.string.label_api_key)} (${selectedProvider.shortBadge})"
        binding.tilApiKey.placeholderText = selectedProvider.apiKeyHint
        binding.tilModel.placeholderText = selectedProvider.defaultModel
        binding.tilSttModel.placeholderText = selectedProvider.defaultSttModel
        binding.tilBaseUrl.placeholderText = selectedProvider.defaultBaseUrl
        binding.etApiKey.hint = null
        binding.etModel.hint = null
        binding.etSttModel.hint = null
        binding.etBaseUrl.hint = null

        binding.tilSttModel.visibility = if (selectedProvider.usesSttModel) View.VISIBLE else View.GONE
        binding.tilBaseUrl.visibility = if (selectedProvider.usesCustomBaseUrl) View.VISIBLE else View.GONE

        bindProviderInputs()
    }

    private fun styleProviderCard(
        card: View,
        titleView: TextView,
        checkIcon: ImageView,
        selected: Boolean
    ) {
        if (selected) {
            card.setBackgroundResource(R.drawable.bg_provider_selected)
            titleView.setTextColor(ContextCompat.getColor(this, R.color.accent_on_container))
            checkIcon.visibility = View.VISIBLE
        } else {
            card.setBackgroundResource(R.drawable.bg_provider_default)
            titleView.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            checkIcon.visibility = View.GONE
        }
    }

    private fun bindProviderInputs() {
        suppressProviderWatcher = true
        binding.etApiKey.setText(draftApiKeys[selectedProvider].orEmpty())
        binding.etModel.setText(draftModels[selectedProvider].orEmpty())
        binding.etSttModel.setText(draftSttModels[selectedProvider].orEmpty())
        binding.etBaseUrl.setText(draftBaseUrls[selectedProvider].orEmpty())
        suppressProviderWatcher = false
    }

    private fun switchPromptLanguage(nextLang: String) {
        if (selectedPromptLang == nextLang) return
        flushCurrentPromptInput()
        selectedPromptLang = nextLang
        bindBehaviorSection()
    }

    private fun selectStylePreset(preset: TranslationStyle) {
        draftStyles[selectedPromptLang] = preset
        if (preset != TranslationStyle.CUSTOM) {
            draftPrompts[selectedPromptLang] = ApiConfig.getPresetInstruction(preset, selectedPromptLang)
        }
        bindBehaviorSection()
    }

    private fun bindBehaviorSection() {
        applyPromptLanguageTabs(selectedPromptLang)
        val activeStyle = draftStyles[selectedPromptLang] ?: TranslationStyle.FANSUB
        applyStyleChips(activeStyle)

        val promptText = draftPrompts[selectedPromptLang].orEmpty()
        suppressPromptWatcher = true
        binding.etSystemPrompt.setText(promptText)
        binding.etSystemPrompt.setSelection(promptText.length)
        suppressPromptWatcher = false

        updatePromptHint(promptText)
    }

    private fun updatePromptHint(promptText: String) {
        binding.tvPromptHint.text = "${promptText.trim().length} / 2.000"
    }

    private fun applyPromptLanguageTabs(lang: String) {
        val isId = lang != "en"
        val activeColor = ContextCompat.getColor(this, R.color.accent_on_primary)
        val inactiveColor = ContextCompat.getColor(this, R.color.text_secondary)

        if (isId) {
            binding.btnPromptLangId.setBackgroundResource(R.drawable.bg_segmented_active)
            binding.btnPromptLangId.setTextColor(activeColor)
            binding.btnPromptLangId.setTypeface(null, Typeface.BOLD)
            binding.btnPromptLangEn.setBackgroundResource(android.R.color.transparent)
            binding.btnPromptLangEn.setTextColor(inactiveColor)
            binding.btnPromptLangEn.setTypeface(null, Typeface.NORMAL)
        } else {
            binding.btnPromptLangEn.setBackgroundResource(R.drawable.bg_segmented_active)
            binding.btnPromptLangEn.setTextColor(activeColor)
            binding.btnPromptLangEn.setTypeface(null, Typeface.BOLD)
            binding.btnPromptLangId.setBackgroundResource(android.R.color.transparent)
            binding.btnPromptLangId.setTextColor(inactiveColor)
            binding.btnPromptLangId.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun applyStyleChips(activeStyle: TranslationStyle) {
        styleChip(binding.btnStyleFansub, activeStyle == TranslationStyle.FANSUB)
        styleChip(binding.btnStyleNatural, activeStyle == TranslationStyle.NATURAL)
        styleChip(binding.btnStyleFormal, activeStyle == TranslationStyle.FORMAL)
        styleChip(binding.btnStyleExplicit, activeStyle == TranslationStyle.EXPLICIT)
        styleChip(binding.btnStyleCustom, activeStyle == TranslationStyle.CUSTOM)
    }

    private fun styleChip(chip: TextView, selected: Boolean) {
        if (selected) {
            chip.setBackgroundResource(R.drawable.bg_chip_active)
            chip.setTextColor(ContextCompat.getColor(this, R.color.accent_on_container))
            chip.setTypeface(null, Typeface.BOLD)
        } else {
            chip.setBackgroundResource(R.drawable.bg_chip_default)
            chip.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            chip.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun saveAndClose() {
        flushCurrentProviderInputs()
        flushCurrentPromptInput()

        if (selectedProvider == TranslateProvider.OPENAI_COMPATIBLE) {
            val baseUrl = draftBaseUrls[TranslateProvider.OPENAI_COMPATIBLE].orEmpty().trim()
            if (baseUrl.isNotEmpty() &&
                !baseUrl.startsWith("http://", ignoreCase = true) &&
                !baseUrl.startsWith("https://", ignoreCase = true)
            ) {
                binding.tilBaseUrl.error = "Gunakan URL dengan awalan http:// atau https://"
                return
            }
        }
        binding.tilBaseUrl.error = null

        PreferencesManager.setProvider(this, selectedProvider)

        TranslateProvider.entries.forEach { provider ->
            PreferencesManager.setApiKey(this, provider, draftApiKeys[provider].orEmpty())
            PreferencesManager.setModel(this, provider, draftModels[provider].orEmpty())
            PreferencesManager.setSttModel(this, provider, draftSttModels[provider].orEmpty())
            PreferencesManager.setBaseUrl(this, provider, draftBaseUrls[provider].orEmpty())
        }

        listOf("id", "en").forEach { lang ->
            val style = draftStyles[lang] ?: TranslationStyle.FANSUB
            val prompt = draftPrompts[lang].orEmpty().trim()
            if (style == TranslationStyle.CUSTOM && prompt.isBlank()) {
                PreferencesManager.setTranslationStyle(this, lang, TranslationStyle.FANSUB)
                PreferencesManager.setCustomPrompt(this, lang, "")
            } else {
                PreferencesManager.setTranslationStyle(this, lang, style)
                if (style == TranslationStyle.CUSTOM) {
                    PreferencesManager.setCustomPrompt(this, lang, prompt)
                }
            }
        }

        if (CaptionService.isRunning) {
            CaptionService.reloadConfiguration()
            Toast.makeText(this, "Pengaturan disimpan · Menyambung ulang...", Toast.LENGTH_SHORT).show()
        } else if (!PreferencesManager.hasActiveApiKey(this)) {
            Toast.makeText(this, "Pengaturan disimpan (API Key masih kosong)", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Pengaturan disimpan", Toast.LENGTH_SHORT).show()
        }

        finish()
    }
}
