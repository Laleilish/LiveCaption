package com.livecaption.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.livecaption.app.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    companion object {
        private const val KEY_PROMPTED_PERMISSIONS = "has_prompted_initial_permissions"
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var mediaProjectionManager: MediaProjectionManager
    private var launchAfterPermissions = false
    private var hasPromptedInitialPermissions = false
    private var initialPermissionPromptPending = false
    private var overlayPermissionDialog: AlertDialog? = null

    private val overlayPermLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateUI()
        if (launchAfterPermissions && Settings.canDrawOverlays(this)) {
            launchAfterPermissions = false
            requestMediaProjection()
        } else {
            launchAfterPermissions = false
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startCaptionService(result.resultCode, result.data!!)
        } else {
            updateUI()
        }
    }

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        updateUI()
        if (launchAfterPermissions && hasAudioPermission()) {
            initialPermissionPromptPending = false
            checkOverlayAndProceed()
        } else {
            launchAfterPermissions = false
            if (initialPermissionPromptPending) {
                initialPermissionPromptPending = false
                if (!Settings.canDrawOverlays(this)) {
                    showOverlayPermissionDialog()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PreferencesManager.applySavedTheme(this)
        hasPromptedInitialPermissions =
            savedInstanceState?.getBoolean(KEY_PROMPTED_PERMISSIONS, false) ?: false

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        mediaProjectionManager =
            getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        setupControls()
        updateUI()
        if (!hasPromptedInitialPermissions) {
            maybePromptInitialPermissions()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_PROMPTED_PERMISSIONS, hasPromptedInitialPermissions)
    }

    override fun onDestroy() {
        overlayPermissionDialog?.dismiss()
        overlayPermissionDialog = null
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        CaptionService.stateListener = { _, _ ->
            updateUI()
        }
    }

    override fun onStop() {
        super.onStop()
        CaptionService.stateListener = null
    }

    override fun onResume() {
        super.onResume()
        updateUI()
    }

    private fun setupControls() {
        binding.btnLangId.setOnClickListener { selectLanguage("id") }
        binding.btnLangEn.setOnClickListener { selectLanguage("en") }

        binding.btnOpenSettings.setOnClickListener { openSettings() }
        binding.cardEngineConfig.setOnClickListener { openSettings() }
        binding.btnConfigureEngine.setOnClickListener { openSettings() }
        binding.btnOpenSettingsFromError.setOnClickListener { openSettings() }

        binding.btnThemeToggle.setOnClickListener {
            val nextMode = if (isNightModeActive()) {
                PreferencesManager.THEME_LIGHT
            } else {
                PreferencesManager.THEME_DARK
            }
            PreferencesManager.setThemeMode(this, nextMode)
            PreferencesManager.applySavedTheme(this)
        }

        binding.btnMainTextSmaller.setOnClickListener {
            adjustTextSize(-PreferencesManager.TEXT_SIZE_STEP_SP)
        }
        binding.btnMainTextLarger.setOnClickListener {
            adjustTextSize(PreferencesManager.TEXT_SIZE_STEP_SP)
        }

        binding.switchShowJapanese.setOnCheckedChangeListener { _, isChecked ->
            PreferencesManager.setShowSourceText(this, isChecked)
            CaptionService.notifyAppearanceChanged()
            updatePreviewAppearance()
        }

        binding.sliderOpacity.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                selectOpacity(value.toInt())
            }
        }

        val swatchButtons = listOf(
            CaptionColor.WHITE to binding.btnColorWhite,
            CaptionColor.YELLOW to binding.btnColorYellow,
            CaptionColor.CYAN to binding.btnColorCyan,
            CaptionColor.MINT to binding.btnColorMint,
            CaptionColor.PINK to binding.btnColorPink,
            CaptionColor.AMBER to binding.btnColorAmber
        )
        val swatchDots = listOf(
            CaptionColor.WHITE to binding.dotColorWhite,
            CaptionColor.YELLOW to binding.dotColorYellow,
            CaptionColor.CYAN to binding.dotColorCyan,
            CaptionColor.MINT to binding.dotColorMint,
            CaptionColor.PINK to binding.dotColorPink,
            CaptionColor.AMBER to binding.dotColorAmber
        )
        swatchDots.forEach { (captionColor, dotView) ->
            val bg = dotView.background?.mutate()
            if (bg is GradientDrawable) {
                bg.setColor(captionColor.colorInt)
            }
        }
        swatchButtons.forEach { (captionColor, btn) ->
            btn.setOnClickListener {
                selectCaptionColor(captionColor)
            }
        }

        binding.btnAllowAudio.setOnClickListener {
            launchAfterPermissions = false
            requestMissingAudioNotifications()
        }

        binding.btnAllowOverlay.setOnClickListener {
            launchAfterPermissions = false
            openOverlaySettings()
        }

        binding.btnRetryConnection.setOnClickListener {
            if (CaptionService.isRunning) {
                CaptionService.requestReconnect()
            } else {
                requestPermissionsAndStart()
            }
        }

        binding.btnStart.setOnClickListener {
            if (CaptionService.isRunning) {
                stopCaptionService()
            } else if (!PreferencesManager.hasActiveApiKey(this)) {
                openSettings()
            } else {
                requestPermissionsAndStart()
            }
        }
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun selectLanguage(newLang: String) {
        val current = PreferencesManager.getTargetLanguage(this)
        if (current == newLang) return

        PreferencesManager.setTargetLanguage(this, newLang)
        if (CaptionService.isRunning) {
            val updateIntent = Intent(this, CaptionService::class.java).apply {
                putExtra(CaptionService.EXTRA_TARGET_LANGUAGE, newLang)
            }
            startForegroundService(updateIntent)
        }
        updateUI()
    }

    private fun adjustTextSize(deltaSp: Float) {
        val current = PreferencesManager.getTextSizeSp(this)
        val updated = (current + deltaSp)
            .coerceIn(PreferencesManager.MIN_TEXT_SIZE_SP, PreferencesManager.MAX_TEXT_SIZE_SP)
        PreferencesManager.setTextSizeSp(this, updated)
        CaptionService.notifyAppearanceChanged()
        updatePreviewAppearance()
    }

    private fun selectOpacity(percent: Int) {
        PreferencesManager.setBackgroundOpacityPercent(this, percent)
        CaptionService.notifyAppearanceChanged()
        updatePreviewAppearance()
    }

    private fun selectCaptionColor(color: CaptionColor) {
        PreferencesManager.setCaptionColor(this, color)
        CaptionService.notifyAppearanceChanged()
        updatePreviewAppearance()
    }

    private fun hasAudioPermission(): Boolean {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun missingRuntimePermissions(): List<String> {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
    }

    private fun maybePromptInitialPermissions() {
        hasPromptedInitialPermissions = true
        val missing = missingRuntimePermissions()
        if (missing.isNotEmpty()) {
            initialPermissionPromptPending = true
            permissionsLauncher.launch(missing.toTypedArray())
        } else if (!Settings.canDrawOverlays(this)) {
            showOverlayPermissionDialog()
        }
    }

    private fun showOverlayPermissionDialog() {
        if (isFinishing || isDestroyed || overlayPermissionDialog?.isShowing == true) {
            return
        }
        overlayPermissionDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.overlay_perm_dialog_title)
            .setMessage(R.string.overlay_perm_dialog_message)
            .setPositiveButton(R.string.action_allow) { _, _ ->
                launchAfterPermissions = false
                openOverlaySettings()
            }
            .setNegativeButton(R.string.action_later, null)
            .show()
    }

    private fun requestMissingAudioNotifications() {
        val missing = missingRuntimePermissions()
        if (missing.isNotEmpty()) {
            permissionsLauncher.launch(missing.toTypedArray())
        }
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        overlayPermLauncher.launch(intent)
    }

    private fun requestPermissionsAndStart() {
        launchAfterPermissions = true
        val missing = missingRuntimePermissions()
        if (missing.isNotEmpty()) {
            permissionsLauncher.launch(missing.toTypedArray())
            return
        }
        checkOverlayAndProceed()
    }

    private fun checkOverlayAndProceed() {
        if (!Settings.canDrawOverlays(this)) {
            openOverlaySettings()
        } else {
            launchAfterPermissions = false
            requestMediaProjection()
        }
    }

    private fun requestMediaProjection() {
        projectionLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
    }

    private fun startCaptionService(resultCode: Int, data: Intent) {
        CaptionService.isRunning = true
        val lang = PreferencesManager.getTargetLanguage(this)
        val intent = Intent(this, CaptionService::class.java).apply {
            putExtra(CaptionService.EXTRA_RESULT_CODE, resultCode)
            putExtra(CaptionService.EXTRA_DATA, data)
            putExtra(CaptionService.EXTRA_TARGET_LANGUAGE, lang)
        }
        startForegroundService(intent)
        updateUI()
    }

    private fun stopCaptionService() {
        CaptionService.isRunning = false
        stopService(Intent(this, CaptionService::class.java))
        updateUI()
    }

    private fun updateUI() {
        val lang = PreferencesManager.getTargetLanguage(this)
        val hasAudio = hasAudioPermission()
        val hasOverlay = Settings.canDrawOverlays(this)
        val allReady = hasAudio && hasOverlay
        val hasApiKey = PreferencesManager.hasActiveApiKey(this)
        val serviceRunning = CaptionService.isRunning
        val serviceState = if (serviceRunning) CaptionService.currentState else CaptionService.ServiceState.IDLE

        // Header direction subtitle & theme toggle icon
        binding.tvSubtitleDesc.text = if (lang == "en") {
            getString(R.string.direction_en)
        } else {
            getString(R.string.direction_id)
        }
        applyThemeToggleIcon()

        // Language segmented control
        applyLanguageTabs(lang)

        // Status badge & banners
        applyStatusAndBanners(serviceRunning, serviceState, allReady, hasApiKey)

        // Engine & translation behavior summary section
        updateEngineSummaryCard(lang, hasApiKey)

        // Permissions section & empty preview state
        applyPermissionSection(hasAudio, hasOverlay, allReady)

        // Preview card & appearance controls
        updatePreviewAppearance()

        // Primary CTA button & helper
        applyPrimaryButton(serviceRunning, serviceState, allReady, hasApiKey)
    }

    private fun updateEngineSummaryCard(lang: String, hasApiKey: Boolean) {
        val provider = PreferencesManager.getProvider(this)
        val model = PreferencesManager.getModel(this, provider).removePrefix("models/")
        val style = PreferencesManager.getTranslationStyle(this, lang)
        val langTag = if (lang == "en") "EN" else "ID"

        binding.tvEngineProviderName.text = provider.displayName
        binding.tvEngineModelName.text = model
        binding.tvEngineStyleSummary.text = "Gaya ($langTag) · ${style.displayName}"

        if (hasApiKey) {
            binding.tvEngineStatusBadge.text = getString(R.string.engine_status_ready)
            binding.tvEngineStatusBadge.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_live_bg))
            binding.tvEngineStatusBadge.setTextColor(
                ContextCompat.getColor(this, R.color.status_live_text)
            )
        } else {
            binding.tvEngineStatusBadge.text = getString(R.string.status_api_needed)
            binding.tvEngineStatusBadge.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_warn_bg))
            binding.tvEngineStatusBadge.setTextColor(
                ContextCompat.getColor(this, R.color.status_warn_text)
            )
        }
    }

    private fun isNightModeActive(): Boolean {
        val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMask == Configuration.UI_MODE_NIGHT_YES
    }

    private fun applyThemeToggleIcon() {
        if (isNightModeActive()) {
            binding.ivThemeIcon.setImageResource(R.drawable.ic_theme_sun)
            binding.btnThemeToggle.contentDescription = getString(R.string.theme_toggle_to_light)
        } else {
            binding.ivThemeIcon.setImageResource(R.drawable.ic_theme_moon)
            binding.btnThemeToggle.contentDescription = getString(R.string.theme_toggle_to_dark)
        }
    }

    private fun applyLanguageTabs(lang: String) {
        val isId = lang != "en"
        val activeTextColor = ContextCompat.getColor(this, R.color.accent_on_primary)
        val inactiveTextColor = ContextCompat.getColor(this, R.color.text_secondary)

        if (isId) {
            binding.btnLangId.setBackgroundResource(R.drawable.bg_segmented_active)
            binding.btnLangId.setTextColor(activeTextColor)
            binding.btnLangId.setTypeface(null, Typeface.BOLD)
            binding.btnLangEn.setBackgroundResource(android.R.color.transparent)
            binding.btnLangEn.setTextColor(inactiveTextColor)
            binding.btnLangEn.setTypeface(null, Typeface.NORMAL)
        } else {
            binding.btnLangEn.setBackgroundResource(R.drawable.bg_segmented_active)
            binding.btnLangEn.setTextColor(activeTextColor)
            binding.btnLangEn.setTypeface(null, Typeface.BOLD)
            binding.btnLangId.setBackgroundResource(android.R.color.transparent)
            binding.btnLangId.setTextColor(inactiveTextColor)
            binding.btnLangId.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun applyStatusAndBanners(
        serviceRunning: Boolean,
        state: CaptionService.ServiceState,
        allReady: Boolean,
        hasApiKey: Boolean
    ) {
        val provider = PreferencesManager.getProvider(this)
        when {
            serviceRunning && state == CaptionService.ServiceState.ERROR -> {
                setStatusBadge(
                    text = getString(R.string.status_error),
                    bgColorRes = R.color.status_error_bg,
                    textColorRes = R.color.status_error_text
                )
                binding.cardErrorBanner.visibility = View.VISIBLE
                binding.tvErrorTitle.text = "Koneksi subtitle terputus"
                binding.tvErrorDetail.text = CaptionService.lastErrorMessage
                    ?: "Periksa API Key atau coba sambungkan ulang."
                binding.cardLiveSessionBanner.visibility = View.GONE
            }
            serviceRunning && state == CaptionService.ServiceState.LIVE -> {
                setStatusBadge(
                    text = getString(R.string.status_live),
                    bgColorRes = R.color.status_live_bg,
                    textColorRes = R.color.status_live_text
                )
                binding.cardErrorBanner.visibility = View.GONE
                showSessionBanner(
                    bgRes = R.drawable.bg_banner_live,
                    tintRes = R.color.status_live_text,
                    title = "Sesi live berjalan",
                    body = "Audio perangkat sedang diterjemahkan."
                )
            }
            serviceRunning -> {
                val isReconnecting = state == CaptionService.ServiceState.RECONNECTING
                setStatusBadge(
                    text = getString(
                        if (isReconnecting) R.string.status_reconnecting else R.string.status_connecting
                    ),
                    bgColorRes = R.color.bg_primary_container,
                    textColorRes = R.color.accent_on_container
                )
                binding.cardErrorBanner.visibility = View.GONE
                val title = if (isReconnecting) {
                    "Menyambung ulang ke ${provider.displayName}"
                } else {
                    "Menghubungkan ke ${provider.displayName}"
                }
                showSessionBanner(
                    bgRes = R.drawable.bg_banner_connecting,
                    tintRes = R.color.accent_on_container,
                    title = title,
                    body = "Subtitle akan muncul setelah tersambung."
                )
            }
            !allReady -> {
                setStatusBadge(
                    text = getString(R.string.status_action_needed),
                    bgColorRes = R.color.status_warn_bg,
                    textColorRes = R.color.status_warn_text
                )
                binding.cardErrorBanner.visibility = View.GONE
                binding.cardLiveSessionBanner.visibility = View.GONE
            }
            !hasApiKey -> {
                setStatusBadge(
                    text = getString(R.string.status_api_needed),
                    bgColorRes = R.color.status_warn_bg,
                    textColorRes = R.color.status_warn_text
                )
                binding.cardErrorBanner.visibility = View.GONE
                binding.cardLiveSessionBanner.visibility = View.GONE
            }
            else -> {
                setStatusBadge(
                    text = getString(R.string.status_standby),
                    bgColorRes = R.color.bg_surface_alt,
                    textColorRes = R.color.text_secondary
                )
                binding.cardErrorBanner.visibility = View.GONE
                binding.cardLiveSessionBanner.visibility = View.GONE
            }
        }
    }

    private fun showSessionBanner(
        bgRes: Int,
        tintRes: Int,
        title: String,
        body: String
    ) {
        val tintColor = ContextCompat.getColor(this, tintRes)
        binding.cardLiveSessionBanner.setBackgroundResource(bgRes)
        binding.viewLiveBannerDot.backgroundTintList = ColorStateList.valueOf(tintColor)
        binding.tvLiveBannerTitle.text = title
        binding.tvLiveBannerTitle.setTextColor(tintColor)
        binding.tvLiveBannerBody.text = body
        binding.tvLiveBannerBody.setTextColor(tintColor)
        binding.cardLiveSessionBanner.visibility = View.VISIBLE
    }

    private fun setStatusBadge(
        text: String,
        bgColorRes: Int,
        textColorRes: Int
    ) {
        binding.tvStatusBadge.text = text
        binding.tvStatusBadge.setTextColor(ContextCompat.getColor(this, textColorRes))
        binding.statusBadgeContainer.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes))
    }

    private fun applyPermissionSection(
        hasAudio: Boolean,
        hasOverlay: Boolean,
        allReady: Boolean
    ) {
        if (allReady) {
            binding.sectionPermissions.visibility = View.GONE
            binding.emptyPreviewOverlay.visibility = View.GONE
        } else {
            binding.sectionPermissions.visibility = View.VISIBLE
            binding.cardPermissionReadiness.visibility = View.GONE
            binding.cardPermissionChecklist.visibility = View.VISIBLE
            binding.emptyPreviewOverlay.visibility = View.VISIBLE

            binding.tvAudioGrantedBadge.visibility = if (hasAudio) View.VISIBLE else View.GONE
            binding.btnAllowAudio.visibility = if (hasAudio) View.GONE else View.VISIBLE

            binding.tvOverlayGrantedBadge.visibility = if (hasOverlay) View.VISIBLE else View.GONE
            binding.btnAllowOverlay.visibility = if (hasOverlay) View.GONE else View.VISIBLE
        }
    }

    private fun updatePreviewAppearance() {
        val textSizeSp = PreferencesManager.getTextSizeSp(this)
        val showSource = PreferencesManager.isShowSourceText(this)
        val opacityPercent = PreferencesManager.getBackgroundOpacityPercent(this)
        val captionColor = PreferencesManager.getCaptionColor(this)
        val lang = PreferencesManager.getTargetLanguage(this)
        val isLive = CaptionService.isRunning && CaptionService.currentState == CaptionService.ServiceState.LIVE

        val sizeInt = textSizeSp.toInt()
        binding.tvTextSizeValue.text = "$sizeInt sp"
        binding.tvOpacityValue.text = "$opacityPercent%"
        binding.tvCaptionColorValue.text = captionColor.displayName
        if (binding.sliderOpacity.value.toInt() != opacityPercent) {
            binding.sliderOpacity.value = opacityPercent.toFloat()
        }

        val rings = listOf(
            CaptionColor.WHITE to binding.ringColorWhite,
            CaptionColor.YELLOW to binding.ringColorYellow,
            CaptionColor.CYAN to binding.ringColorCyan,
            CaptionColor.MINT to binding.ringColorMint,
            CaptionColor.PINK to binding.ringColorPink,
            CaptionColor.AMBER to binding.ringColorAmber
        )
        rings.forEach { (color, ringView) ->
            ringView.setBackgroundResource(
                if (color == captionColor) {
                    R.drawable.bg_color_swatch_ring_selected
                } else {
                    R.drawable.bg_color_swatch_ring_default
                }
            )
        }

        if (binding.switchShowJapanese.isChecked != showSource) {
            binding.switchShowJapanese.isChecked = showSource
        }

        // Update preview subtitle text, sizes & color
        binding.tvPreviewTranslated.setTextColor(captionColor.colorInt)
        binding.tvPreviewTranslated.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        binding.tvPreviewJapanese.setTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            (textSizeSp - 4f).coerceAtLeast(10f)
        )
        binding.tvPreviewJapanese.visibility = if (showSource) View.VISIBLE else View.GONE

        if (isLive) {
            binding.viewPreviewLiveDot.visibility = View.VISIBLE
            binding.viewPreviewLiveDot.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.overlay_live_dot))
            binding.tvPreviewTag.text = "Mendengarkan audio · $sizeInt sp"
            binding.tvPreviewJapanese.text = "まだ時間はある。"
            binding.tvPreviewTranslated.text = if (lang == "en") {
                "We still have time."
            } else {
                "Kita masih punya waktu."
            }
        } else {
            binding.viewPreviewLiveDot.visibility = View.GONE
            binding.tvPreviewTag.text = "Pratinjau Live · $sizeInt sp"
            binding.tvPreviewJapanese.text = "まだ終わってないよ。"
            binding.tvPreviewTranslated.text = if (lang == "en") {
                "It's not over yet."
            } else {
                "Ini belum berakhir."
            }
        }

        // Apply scrim alpha to preview pill while preserving border stroke
        val scrimBg = binding.previewSubtitlePill.background?.mutate()
        if (scrimBg is GradientDrawable) {
            scrimBg.setColor(PreferencesManager.overlayScrimColor(opacityPercent))
        }
    }

    private fun applyPrimaryButton(
        serviceRunning: Boolean,
        state: CaptionService.ServiceState,
        allReady: Boolean,
        hasApiKey: Boolean
    ) {
        when {
            serviceRunning && (state == CaptionService.ServiceState.CONNECTING || state == CaptionService.ServiceState.RECONNECTING) -> {
                binding.btnStart.isEnabled = true
                binding.btnStart.text = getString(R.string.cta_connecting)
                binding.btnStart.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.bg_surface_alt))
                binding.btnStart.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                binding.tvCtaHelper.text = getString(R.string.cta_helper_connecting)
            }
            serviceRunning -> {
                binding.btnStart.isEnabled = true
                binding.btnStart.text = getString(R.string.cta_stop)
                binding.btnStart.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_error_btn))
                binding.btnStart.setTextColor(ContextCompat.getColor(this, R.color.accent_on_primary))
                binding.tvCtaHelper.text = getString(
                    if (state == CaptionService.ServiceState.ERROR) {
                        R.string.cta_helper_api_needed
                    } else {
                        R.string.cta_helper_live
                    }
                )
            }
            !allReady -> {
                binding.btnStart.isEnabled = false
                binding.btnStart.text = getString(R.string.cta_disabled)
                binding.btnStart.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.bg_surface_alt))
                binding.btnStart.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                binding.tvCtaHelper.text = getString(R.string.cta_helper_action_needed)
            }
            !hasApiKey -> {
                binding.btnStart.isEnabled = true
                binding.btnStart.text = getString(R.string.cta_setup_api)
                binding.btnStart.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent_primary))
                binding.btnStart.setTextColor(ContextCompat.getColor(this, R.color.accent_on_primary))
                binding.tvCtaHelper.text = getString(R.string.cta_helper_api_needed)
            }
            else -> {
                binding.btnStart.isEnabled = true
                binding.btnStart.text = getString(R.string.cta_start)
                binding.btnStart.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent_primary))
                binding.btnStart.setTextColor(ContextCompat.getColor(this, R.color.accent_on_primary))
                binding.tvCtaHelper.text = getString(R.string.cta_helper_standby)
            }
        }
    }
}
