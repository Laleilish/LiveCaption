package com.livecaption.app

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.*
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat

class OverlayManager(
    private val context: Context,
    private val onLanguageChanged: ((String) -> Unit)? = null,
    private val onCloseRequested: (() -> Unit)? = null,
    private val onReconnectRequested: (() -> Unit)? = null
) {

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var controlsContainer: View? = null
    private var controlsRowTop: LinearLayout? = null
    private var controlsRowTopSpacer: View? = null
    private var controlsRowTools: LinearLayout? = null
    private var headerMoveArea: View? = null
    private var layoutOverlayLang: View? = null
    private var subtitleContainer: View? = null
    private var subtitleTapArea: View? = null
    private var bottomResizeArea: View? = null
    private var idleListeningRow: View? = null
    private var viewOverlayLiveDot: View? = null
    private var overlayErrorContainer: View? = null
    private var ivOverlayErrorIcon: ImageView? = null
    private var tvJapanese: TextView? = null
    private var tvTranslated: TextView? = null
    private var tvOverlayErrorSub: TextView? = null
    private var btnOverlayRetry: TextView? = null
    private var svSubtitle: ScrollView? = null
    private var tvLiveStatus: TextView? = null
    private var btnLangId: TextView? = null
    private var btnLangEn: TextView? = null
    private var btnTextSmaller: TextView? = null
    private var btnTextLarger: TextView? = null
    private var btnToggleJapanese: TextView? = null
    private var btnOverlayClose: View? = null
    private val handler = Handler(Looper.getMainLooper())

    private var params: WindowManager.LayoutParams? = null
    private var initialX = 0
    private var initialY = 0
    private var touchX = 0f
    private var touchY = 0f

    // SharedPreferences for overlay position and height
    private val prefs = context.getSharedPreferences("overlay_prefs", Context.MODE_PRIVATE)

    // Runnable to clear captions after speech pauses
    private val lingerDurationMs = 4500L
    private var autoDismissRunnable: Runnable? = null

    // Controls auto-hide state
    private var controlsVisible = false
    private val controlsAutoHideMs = 4000L
    private var autoHideControlsRunnable: Runnable? = null
    private var isIdlePlaceholder = true
    private var textSizeSp = PreferencesManager.DEFAULT_TEXT_SIZE_SP
    private var showJapanese = true
    private var lastJapaneseText = ""

    companion object {
        private const val IDLE_SUBTITLE_ALPHA = 0.85f
    }

    fun show() {
        windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        overlayView = LayoutInflater.from(context).inflate(R.layout.overlay_caption, null)

        val density = context.resources.displayMetrics.density
        val minHeightPx = (40 * density).toInt()
        val maxHeightPx = (240 * density).toInt()
        val savedHeightPx = prefs.getInt("overlay_height_px", -1)
        val savedX = prefs.getInt("overlay_x", 0)
        val savedY = prefs.getInt("overlay_y", 48)

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = savedX
            y = savedY
        }

        controlsContainer = overlayView?.findViewById(R.id.controlsContainer)
        controlsRowTop = overlayView?.findViewById(R.id.controlsRowTop)
        controlsRowTopSpacer = overlayView?.findViewById(R.id.controlsRowTopSpacer)
        controlsRowTools = overlayView?.findViewById(R.id.controlsRowTools)
        headerMoveArea = overlayView?.findViewById(R.id.headerMoveArea)
        layoutOverlayLang = overlayView?.findViewById(R.id.layoutOverlayLang)
        subtitleContainer = overlayView?.findViewById(R.id.subtitleContainer)
        subtitleTapArea = overlayView?.findViewById(R.id.subtitleTapArea)
        bottomResizeArea = overlayView?.findViewById(R.id.bottomResizeArea)
        idleListeningRow = overlayView?.findViewById(R.id.idleListeningRow)
        viewOverlayLiveDot = overlayView?.findViewById(R.id.viewOverlayLiveDot)
        overlayErrorContainer = overlayView?.findViewById(R.id.overlayErrorContainer)
        ivOverlayErrorIcon = overlayView?.findViewById(R.id.ivOverlayErrorIcon)
        svSubtitle = overlayView?.findViewById(R.id.svSubtitle)
        tvJapanese = overlayView?.findViewById(R.id.tvJapanese)
        tvTranslated = overlayView?.findViewById(R.id.tvTranslated)
        tvOverlayErrorSub = overlayView?.findViewById(R.id.tvOverlayErrorSub)
        btnOverlayRetry = overlayView?.findViewById(R.id.btnOverlayRetry)
        tvLiveStatus = overlayView?.findViewById(R.id.tvLiveStatus)
        btnLangId = overlayView?.findViewById(R.id.btnOverlayLangId)
        btnLangEn = overlayView?.findViewById(R.id.btnOverlayLangEn)
        btnTextSmaller = overlayView?.findViewById(R.id.btnTextSmaller)
        btnTextLarger = overlayView?.findViewById(R.id.btnTextLarger)
        btnToggleJapanese = overlayView?.findViewById(R.id.btnToggleJapanese)
        btnOverlayClose = overlayView?.findViewById(R.id.btnOverlayClose)

        viewOverlayLiveDot?.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(context, R.color.overlay_live_dot)
        )
        ivOverlayErrorIcon?.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(context, R.color.overlay_error_text)
        )

        applyAppearanceFromPrefs()
        applyControlsLayoutForOrientation()

        if (savedHeightPx > 0) {
            svSubtitle?.layoutParams?.height = savedHeightPx.coerceIn(minHeightPx, maxHeightPx)
        }

        // Start in clean cinema mode with low-distraction idle indicator
        isIdlePlaceholder = true
        controlsVisible = false
        controlsContainer?.visibility = View.GONE
        bottomResizeArea?.visibility = View.GONE
        overlayErrorContainer?.visibility = View.GONE
        idleListeningRow?.visibility = View.VISIBLE
        tvJapanese?.visibility = View.GONE
        tvTranslated?.visibility = View.GONE
        subtitleContainer?.alpha = IDLE_SUBTITLE_ALPHA

        val currentLang = PreferencesManager.getTargetLanguage(context)
        applyLanguageHighlight(currentLang)

        // Tap subtitle pill to toggle control dock & resize handle
        val toggleControlsClick = View.OnClickListener {
            setControlsVisible(!controlsVisible)
        }
        subtitleContainer?.setOnClickListener(toggleControlsClick)
        subtitleTapArea?.setOnClickListener(toggleControlsClick)
        idleListeningRow?.setOnClickListener(toggleControlsClick)

        // Text size controls: A- / A+
        btnTextSmaller?.setOnClickListener {
            val updated = (textSizeSp - PreferencesManager.TEXT_SIZE_STEP_SP)
                .coerceIn(PreferencesManager.MIN_TEXT_SIZE_SP, PreferencesManager.MAX_TEXT_SIZE_SP)
            PreferencesManager.setTextSizeSp(context, updated)
            applyTextSize(updated)
            resetControlsAutoHideTimer()
        }
        btnTextLarger?.setOnClickListener {
            val updated = (textSizeSp + PreferencesManager.TEXT_SIZE_STEP_SP)
                .coerceIn(PreferencesManager.MIN_TEXT_SIZE_SP, PreferencesManager.MAX_TEXT_SIZE_SP)
            PreferencesManager.setTextSizeSp(context, updated)
            applyTextSize(updated)
            resetControlsAutoHideTimer()
        }

        // Toggle original source line visibility
        btnToggleJapanese?.setOnClickListener {
            showJapanese = !showJapanese
            PreferencesManager.setShowSourceText(context, showJapanese)
            applyJapaneseToggleState()
            resetControlsAutoHideTimer()
        }

        // Language switcher buttons: ID & EN
        btnLangId?.setOnClickListener {
            val current = PreferencesManager.getTargetLanguage(context)
            if (current != "id") {
                PreferencesManager.setTargetLanguage(context, "id")
                applyLanguageHighlight("id")
                updateStatus("Indonesia", isError = false)
                onLanguageChanged?.invoke("id")
            }
            resetControlsAutoHideTimer()
        }

        btnLangEn?.setOnClickListener {
            val current = PreferencesManager.getTargetLanguage(context)
            if (current != "en") {
                PreferencesManager.setTargetLanguage(context, "en")
                applyLanguageHighlight("en")
                updateStatus("English", isError = false)
                onLanguageChanged?.invoke("en")
            }
            resetControlsAutoHideTimer()
        }

        // Retry button inside error overlay banner
        btnOverlayRetry?.setOnClickListener {
            clearError()
            updateStatus("Menyambung ulang", isError = false)
            onReconnectRequested?.invoke()
        }

        // Close / stop caption service button
        btnOverlayClose?.setOnClickListener {
            autoHideControlsRunnable?.let { handler.removeCallbacks(it) }
            onCloseRequested?.invoke()
        }

        fun applyHeight(newH: Int, save: Boolean = true) {
            val clamped = newH.coerceIn(minHeightPx, maxHeightPx)
            svSubtitle?.layoutParams?.height = clamped
            svSubtitle?.requestLayout()
            overlayView?.let {
                try {
                    windowManager?.updateViewLayout(it, params)
                } catch (_: Exception) {}
            }
            if (save) {
                prefs.edit().putInt("overlay_height_px", clamped).apply()
            }
        }

        // Drag Header to MOVE window
        headerMoveArea?.setOnTouchListener { _, event ->
            val p = params ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    autoHideControlsRunnable?.let { handler.removeCallbacks(it) }
                    initialX = p.x
                    initialY = p.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    p.x = initialX + (event.rawX - touchX).toInt()
                    p.y = initialY - (event.rawY - touchY).toInt()
                    overlayView?.let {
                        try {
                            windowManager?.updateViewLayout(it, p)
                        } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.edit()
                        .putInt("overlay_x", p.x)
                        .putInt("overlay_y", p.y)
                        .apply()
                    resetControlsAutoHideTimer()
                    true
                }
                else -> false
            }
        }

        // Drag Bottom Bar to RESIZE height smoothly
        var resizeStartY = 0f
        var startHeight = (85 * density).toInt()

        bottomResizeArea?.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    autoHideControlsRunnable?.let { handler.removeCallbacks(it) }
                    resizeStartY = event.rawY
                    startHeight = svSubtitle?.height ?: (85 * density).toInt()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaY = (event.rawY - resizeStartY).toInt()
                    val newHeight = (startHeight + deltaY).coerceIn(minHeightPx, maxHeightPx)
                    applyHeight(newHeight, save = false)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val finalH = svSubtitle?.height ?: startHeight
                    applyHeight(finalH, save = true)
                    resetControlsAutoHideTimer()
                    true
                }
                else -> false
            }
        }

        handler.post {
            try {
                windowManager?.addView(overlayView, params)
            } catch (_: Exception) {
                // ignore
            }
        }
    }

    fun onConfigurationChanged() {
        handler.post {
            applyControlsLayoutForOrientation()
            overlayView?.let {
                try {
                    windowManager?.updateViewLayout(it, params)
                } catch (_: Exception) {}
            }
        }
    }

    private fun applyControlsLayoutForOrientation() {
        val rowTop = controlsRowTop ?: return
        val rowTools = controlsRowTools ?: return
        val spacer = controlsRowTopSpacer ?: return
        val smaller = btnTextSmaller ?: return
        val larger = btnTextLarger ?: return
        val toggleAsli = btnToggleJapanese ?: return
        val langGroup = layoutOverlayLang ?: return
        val closeBtn = btnOverlayClose ?: return

        val density = context.resources.displayMetrics.density
        val gapPx = (8 * density).toInt()
        val isLandscape =
            context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        fun moveViewTo(child: View, target: LinearLayout, index: Int, marginStartPx: Int) {
            val currentParent = child.parent as? ViewGroup
            if (currentParent !== target) {
                currentParent?.removeView(child)
                target.addView(child, index.coerceIn(0, target.childCount))
            }
            val lp = (child.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            lp.marginStart = marginStartPx
            child.layoutParams = lp
        }

        if (isLandscape) {
            spacer.visibility = View.GONE
            rowTools.visibility = View.GONE
            moveViewTo(smaller, rowTop, 1, gapPx)
            moveViewTo(larger, rowTop, 2, gapPx)
            moveViewTo(toggleAsli, rowTop, 3, gapPx)
            moveViewTo(langGroup, rowTop, 4, gapPx)
            (closeBtn.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.marginStart = gapPx
                closeBtn.layoutParams = it
            }
        } else {
            spacer.visibility = View.VISIBLE
            rowTools.visibility = View.VISIBLE
            moveViewTo(smaller, rowTools, 0, 0)
            moveViewTo(larger, rowTools, 1, gapPx)
            moveViewTo(toggleAsli, rowTools, 2, gapPx)
            moveViewTo(langGroup, rowTools, 3, gapPx)
            (closeBtn.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.marginStart = 0
                closeBtn.layoutParams = it
            }
        }
    }

    fun refreshAppearanceFromPrefs() {
        handler.post {
            applyAppearanceFromPrefs()
        }
    }

    private fun applyAppearanceFromPrefs() {
        textSizeSp = PreferencesManager.getTextSizeSp(context)
        showJapanese = PreferencesManager.isShowSourceText(context)
        val opacityPercent = PreferencesManager.getBackgroundOpacityPercent(context)
        val captionColor = PreferencesManager.getCaptionColor(context)

        applyTextSize(textSizeSp)
        tvTranslated?.setTextColor(captionColor.colorInt)
        applyJapaneseToggleState()
        applyScrimOpacity(opacityPercent)
    }

    private fun applyScrimOpacity(percent: Int) {
        val bg = subtitleContainer?.background?.mutate()
        if (bg is GradientDrawable) {
            bg.setColor(PreferencesManager.overlayScrimColor(percent))
        }
    }

    private fun applyJapaneseToggleState() {
        if (showJapanese) {
            btnToggleJapanese?.setBackgroundResource(R.drawable.bg_jp_btn_active)
            btnToggleJapanese?.setTextColor(
                ContextCompat.getColor(context, R.color.overlay_jp_active_text)
            )
            if (lastJapaneseText.isNotBlank()) {
                isIdlePlaceholder = false
                idleListeningRow?.visibility = View.GONE
                subtitleContainer?.alpha = 1.0f
                tvJapanese?.text = lastJapaneseText
                tvJapanese?.visibility = View.VISIBLE
            }
        } else {
            btnToggleJapanese?.setBackgroundResource(R.drawable.bg_control_btn)
            btnToggleJapanese?.setTextColor(
                ContextCompat.getColor(context, R.color.overlay_idle_text)
            )
            tvJapanese?.visibility = View.GONE
            if (tvTranslated?.text.isNullOrBlank()) {
                idleListeningRow?.visibility = View.VISIBLE
                isIdlePlaceholder = true
                if (!controlsVisible) {
                    subtitleContainer?.alpha = IDLE_SUBTITLE_ALPHA
                }
            }
        }
    }

    private fun applyLanguageHighlight(lang: String) {
        val activeColor = ContextCompat.getColor(context, R.color.overlay_lang_active_text)
        val inactiveColor = ContextCompat.getColor(context, R.color.overlay_jp_text)

        if (lang == "id") {
            btnLangId?.setBackgroundResource(R.drawable.bg_lang_active)
            btnLangId?.setTextColor(activeColor)
            btnLangEn?.setBackgroundResource(android.R.color.transparent)
            btnLangEn?.setTextColor(inactiveColor)
        } else {
            btnLangEn?.setBackgroundResource(R.drawable.bg_lang_active)
            btnLangEn?.setTextColor(activeColor)
            btnLangId?.setBackgroundResource(android.R.color.transparent)
            btnLangId?.setTextColor(inactiveColor)
        }
    }

    private fun applyTextSize(sizeSp: Float) {
        textSizeSp = sizeSp.coerceIn(
            PreferencesManager.MIN_TEXT_SIZE_SP,
            PreferencesManager.MAX_TEXT_SIZE_SP
        )
        tvTranslated?.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        tvJapanese?.setTextSize(TypedValue.COMPLEX_UNIT_SP, (textSizeSp - 4f).coerceAtLeast(10f))
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        val visibility = if (visible) View.VISIBLE else View.GONE
        controlsContainer?.visibility = visibility
        bottomResizeArea?.visibility = visibility

        if (visible) {
            subtitleContainer?.alpha = 1.0f
            resetControlsAutoHideTimer()
        } else {
            autoHideControlsRunnable?.let { handler.removeCallbacks(it) }
            if (isIdlePlaceholder) {
                subtitleContainer?.alpha = IDLE_SUBTITLE_ALPHA
            }
        }

        overlayView?.let {
            try {
                windowManager?.updateViewLayout(it, params)
            } catch (_: Exception) {}
        }
    }

    private fun resetControlsAutoHideTimer() {
        autoHideControlsRunnable?.let { handler.removeCallbacks(it) }
        if (!controlsVisible) return
        val hideRunnable = Runnable {
            setControlsVisible(false)
        }
        autoHideControlsRunnable = hideRunnable
        handler.postDelayed(hideRunnable, controlsAutoHideMs)
    }

    fun updateActiveLanguage(lang: String) {
        handler.post {
            applyLanguageHighlight(lang)
        }
    }

    fun updateCaption(japanese: String, translated: String, isFinal: Boolean = false) {
        handler.post {
            autoDismissRunnable?.let { handler.removeCallbacks(it) }

            overlayView?.apply {
                val tvJp = tvJapanese
                val tvTr = tvTranslated
                val sv = svSubtitle

                val hasVisibleContent =
                    (showJapanese && japanese.isNotBlank()) || translated.isNotBlank()

                if (japanese.isNotBlank()) {
                    lastJapaneseText = japanese
                    tvJp?.text = japanese
                    tvJp?.visibility = if (showJapanese) View.VISIBLE else View.GONE
                }

                if (translated.isNotBlank()) {
                    tvTr?.text = translated
                    tvTr?.visibility = View.VISIBLE
                }

                if (hasVisibleContent) {
                    isIdlePlaceholder = false
                    idleListeningRow?.visibility = View.GONE
                    subtitleContainer?.alpha = 1.0f
                    overlayErrorContainer?.visibility = View.GONE
                }

                visibility = View.VISIBLE

                sv?.post {
                    sv.fullScroll(View.FOCUS_DOWN)
                }

                if (isFinal) {
                    val dismiss = Runnable {
                        lastJapaneseText = ""
                        tvJp?.text = ""
                        tvJp?.visibility = View.GONE
                        tvTr?.text = ""
                        tvTr?.visibility = View.GONE
                        idleListeningRow?.visibility = View.VISIBLE
                        isIdlePlaceholder = true
                        if (!controlsVisible) {
                            subtitleContainer?.alpha = IDLE_SUBTITLE_ALPHA
                        }
                    }
                    autoDismissRunnable = dismiss
                    handler.postDelayed(dismiss, lingerDurationMs)
                }
            }
        }
    }

    fun updateStatus(status: String, isError: Boolean = false) {
        handler.post {
            tvLiveStatus?.text = status
            if (isError) {
                val errColor = ContextCompat.getColor(context, R.color.overlay_error_text)
                tvLiveStatus?.setTextColor(errColor)
                viewOverlayLiveDot?.backgroundTintList = ColorStateList.valueOf(errColor)
            } else {
                tvLiveStatus?.setTextColor(
                    ContextCompat.getColor(context, R.color.overlay_live_text)
                )
                viewOverlayLiveDot?.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.overlay_live_dot)
                )
                overlayErrorContainer?.visibility = View.GONE
            }
        }
    }

    fun showError(message: String) {
        handler.post {
            updateStatus("Terputus", isError = true)
            tvOverlayErrorSub?.text = if (message.isNotBlank()) {
                message
            } else {
                "Audio video tetap aman"
            }
            overlayErrorContainer?.visibility = View.VISIBLE
            overlayView?.let {
                try {
                    windowManager?.updateViewLayout(it, params)
                } catch (_: Exception) {}
            }
        }
    }

    fun clearError() {
        handler.post {
            overlayErrorContainer?.visibility = View.GONE
            overlayView?.let {
                try {
                    windowManager?.updateViewLayout(it, params)
                } catch (_: Exception) {}
            }
        }
    }

    fun hide() {
        handler.post {
            autoDismissRunnable?.let { handler.removeCallbacks(it) }
            autoHideControlsRunnable?.let { handler.removeCallbacks(it) }
            overlayView?.let {
                try {
                    windowManager?.removeView(it)
                } catch (_: Exception) {}
            }
            overlayView = null
            controlsContainer = null
            controlsRowTop = null
            controlsRowTopSpacer = null
            controlsRowTools = null
            headerMoveArea = null
            layoutOverlayLang = null
            subtitleContainer = null
            subtitleTapArea = null
            bottomResizeArea = null
            idleListeningRow = null
            viewOverlayLiveDot = null
            overlayErrorContainer = null
            ivOverlayErrorIcon = null
            tvJapanese = null
            tvTranslated = null
            tvOverlayErrorSub = null
            btnOverlayRetry = null
            svSubtitle = null
            tvLiveStatus = null
            btnLangId = null
            btnLangEn = null
            btnTextSmaller = null
            btnTextLarger = null
            btnToggleJapanese = null
            btnOverlayClose = null
            windowManager = null
        }
    }
}
