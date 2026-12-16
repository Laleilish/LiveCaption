package com.livecaption.app

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*

class CaptionService : Service() {

    enum class ServiceState {
        IDLE,
        CONNECTING,
        LIVE,
        RECONNECTING,
        ERROR
    }

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        const val EXTRA_TARGET_LANGUAGE = "target_language"
        private const val CHANNEL_ID = "caption_channel"
        private const val NOTIFICATION_ID = 1

        var isRunning = false
        var currentState: ServiceState = ServiceState.IDLE
            private set
        var lastErrorMessage: String? = null
            private set
        var stateListener: ((ServiceState, String?) -> Unit)? = null

        private var activeInstance: CaptionService? = null
        private val mainHandler = Handler(Looper.getMainLooper())

        fun notifyAppearanceChanged() {
            activeInstance?.overlayManager?.refreshAppearanceFromPrefs()
        }

        fun requestReconnect() {
            mainHandler.post {
                activeInstance?.reconnectTranslateClient()
            }
        }

        fun reloadConfiguration() {
            mainHandler.post {
                activeInstance?.reconnectTranslateClient()
            }
        }

        private fun publishState(state: ServiceState, error: String? = null) {
            currentState = state
            lastErrorMessage = error
            mainHandler.post {
                stateListener?.invoke(state, error)
            }
        }
    }

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var audioCaptureManager: AudioCaptureManager? = null
    private var overlayManager: OverlayManager? = null
    private var translateClient: LiveTranslateClient? = null
    private var currentTargetLang = ApiConfig.DEFAULT_TARGET_LANGUAGE

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        isRunning = true
        publishState(ServiceState.CONNECTING, null)
        createNotificationChannel()

        currentTargetLang = PreferencesManager.getTargetLanguage(this)

        overlayManager = OverlayManager(
            context = this,
            onLanguageChanged = { newLang ->
                if (currentTargetLang != newLang) {
                    currentTargetLang = newLang
                    PreferencesManager.setTargetLanguage(this, newLang)
                    reconnectTranslateClient()
                    updateServiceNotification(newLang)
                }
            },
            onCloseRequested = {
                stopSelf()
            },
            onReconnectRequested = {
                reconnectTranslateClient()
            }
        )
        overlayManager?.show()

        initTranslateClient(currentTargetLang)
    }

    private fun reconnectTranslateClient() {
        publishState(ServiceState.RECONNECTING, null)
        overlayManager?.clearError()
        overlayManager?.updateStatus("Menyambung ulang", isError = false)
        translateClient?.disconnect()
        initTranslateClient(currentTargetLang)
        updateServiceNotification(currentTargetLang)
    }

    private fun initTranslateClient(targetLang: String = currentTargetLang) {
        val config = PreferencesManager.buildSessionConfig(this, targetLang)
        translateClient = LiveTranslateClientFactory.create(
            config = config,
            listener = object : LiveTranslateClient.Listener {
                override fun onTranslationUpdated(
                    sourceText: String,
                    translated: String,
                    isFinal: Boolean
                ) {
                    overlayManager?.updateCaption(sourceText, translated, isFinal)
                }

                override fun onStatusChanged(status: String) {
                    when {
                        status.equals("Live", ignoreCase = true) ||
                            status.contains("Active", ignoreCase = true) -> {
                            publishState(ServiceState.LIVE, null)
                            overlayManager?.clearError()
                            overlayManager?.updateStatus("Live", isError = false)
                        }
                        status.contains("kembali", ignoreCase = true) ||
                            status.contains("ulang", ignoreCase = true) -> {
                            publishState(ServiceState.RECONNECTING, null)
                            overlayManager?.updateStatus("Menyambung ulang", isError = false)
                        }
                        else -> {
                            publishState(ServiceState.CONNECTING, null)
                            overlayManager?.updateStatus("Menghubungkan", isError = false)
                        }
                    }
                }

                override fun onError(error: String) {
                    publishState(ServiceState.ERROR, error)
                    overlayManager?.showError(error)
                }
            }
        )
        translateClient?.connect()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val targetLang = intent?.getStringExtra(EXTRA_TARGET_LANGUAGE)
            ?: PreferencesManager.getTargetLanguage(this)
        if (targetLang != currentTargetLang) {
            currentTargetLang = targetLang
            overlayManager?.updateActiveLanguage(currentTargetLang)
            reconnectTranslateClient()
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: return START_NOT_STICKY

        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DATA)
        }
        if (data == null) return START_NOT_STICKY

        // Android 14+ requires startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        // before calling getMediaProjection.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(currentTargetLang),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, buildNotification(currentTargetLang))
        }

        val mediaProjectionManager =
            getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mediaProjection = mediaProjectionManager.getMediaProjection(resultCode, data)
            ?: return START_NOT_STICKY

        mediaProjection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, null)

        audioCaptureManager = AudioCaptureManager(
            context = this,
            mediaProjection = mediaProjection,
            onAudioChunkReady = { pcmChunk ->
                translateClient?.sendAudioChunk(pcmChunk)
            },
            onAudioStreamEnd = {
                translateClient?.sendAudioStreamEnd()
            }
        )
        audioCaptureManager?.startCapture(scope)

        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlayManager?.onConfigurationChanged()
    }

    override fun onDestroy() {
        super.onDestroy()
        activeInstance = null
        isRunning = false
        publishState(ServiceState.IDLE, null)
        audioCaptureManager?.stopCapture()
        translateClient?.disconnect()
        translateClient = null
        overlayManager?.hide()
        scope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Live Caption", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Live caption aktif" }
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun updateServiceNotification(lang: String) {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager?.notify(NOTIFICATION_ID, buildNotification(lang))
    }

    private fun buildNotification(lang: String = currentTargetLang): Notification {
        val provider = PreferencesManager.getProvider(this)
        val langLabel = if (lang == "id") "Indonesia" else "English"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Live Caption")
            .setContentText("Live caption aktif · ${provider.shortBadge} · $langLabel")
            .setSmallIcon(R.drawable.ic_caption)
            .setOngoing(true)
            .build()
    }
}
