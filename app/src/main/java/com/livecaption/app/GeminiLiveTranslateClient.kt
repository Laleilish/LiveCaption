package com.livecaption.app

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.*
import okhttp3.*
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GeminiLiveTranslateClient(
    private val config: TranslationSessionConfig,
    private val listener: LiveTranslateClient.Listener
) : LiveTranslateClient {

    companion object {
        private const val TAG = "GeminiLiveClient"
        private const val WS_BASE_URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val MAX_WS_QUEUE_BYTES = 65_536L
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // infinite for WebSocket
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val model = ApiConfig.normalizeGeminiModel(config.model)
    private var webSocket: WebSocket? = null
    private var isSessionReady = false
    private var isManualStop = false
    private var useCustomVadConfig = true
    private var setupCompletedOnce = false
    private var lastAudioSentAtMs = 0L
    private var loggedFirstTokenForTurn = false
    private var reconnectJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Accumulators for current speech turn
    private val currentSource = StringBuilder()
    private val currentTranslated = StringBuilder()

    override fun connect() {
        val apiKey = config.apiKey.trim()
        if (apiKey.isBlank()) {
            listener.onError("API Key Gemini belum diisi. Atur di menu Pengaturan.")
            return
        }

        isManualStop = false
        val baseUrl = config.baseUrl.ifBlank { WS_BASE_URL }.trimEnd('/')
        val url = "$baseUrl?key=$apiKey"
        val request = Request.Builder().url(url).build()

        listener.onStatusChanged("Menghubungkan ke Gemini Live")
        Log.d(TAG, "Connecting to Gemini Live WebSocket: $model")

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket opened, sending setup...")
                listener.onStatusChanged("Mengonfigurasi sesi")
                sendSetupMessage(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleServerMessage(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleServerMessage(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "WebSocket closing: $code / $reason")
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "WebSocket closed: $code / $reason")
                isSessionReady = false
                if (!setupCompletedOnce && useCustomVadConfig && !isManualStop &&
                    (reason.contains("realtimeInputConfig", ignoreCase = true) ||
                        reason.contains("automaticActivityDetection", ignoreCase = true))
                ) {
                    Log.w(
                        TAG,
                        "Setup rejected with custom VAD config (code=$code, reason=$reason). Retrying without realtimeInputConfig."
                    )
                    useCustomVadConfig = false
                    scheduleReconnect(delayMs = 300L)
                    return
                }
                if (!setupCompletedOnce && !isManualStop &&
                    (code == 1007 || code == 1008 || code == 1003)
                ) {
                    Log.e(TAG, "Setup rejected by server (code=$code, reason=$reason)")
                    listener.onError("Gemini Live error ($code): ${reason.ifBlank { "Setup ditolak server" }}")
                    isManualStop = true
                    return
                }
                if (!isManualStop) {
                    scheduleReconnect()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "WebSocket error: ${t.message}, response code: ${response?.code}")
                isSessionReady = false

                val statusCode = response?.code ?: 0
                if (statusCode == 401 || statusCode == 403) {
                    listener.onError("API Key Gemini tidak valid (HTTP $statusCode)")
                    isManualStop = true
                    return
                }

                val errorMsg = t.localizedMessage ?: "Connection error"
                listener.onError("Gemini Live error: $errorMsg")
                if (!isManualStop) {
                    scheduleReconnect()
                }
            }
        })
    }

    private fun sendSetupMessage(ws: WebSocket) {
        try {
            val setupJson = JSONObject().apply {
                put("setup", JSONObject().apply {
                    put("model", model)
                    put("generationConfig", JSONObject().apply {
                        put("responseModalities", JSONArray().apply {
                            put("AUDIO")
                        })
                        put("translationConfig", JSONObject().apply {
                            put("targetLanguageCode", config.targetLanguage)
                        })
                    })
                    put("inputAudioTranscription", JSONObject())
                    put("outputAudioTranscription", JSONObject())
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply {
                                put("text", config.systemInstruction)
                            })
                        })
                    })
                    if (useCustomVadConfig) {
                        put("realtimeInputConfig", JSONObject().apply {
                            put("automaticActivityDetection", JSONObject().apply {
                                put("disabled", false)
                                put("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                                put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                                put("prefixPaddingMs", 100)
                                put("silenceDurationMs", 300)
                            })
                        })
                    }
                })
            }

            ws.send(setupJson.toString())
            Log.d(
                TAG,
                "Setup message sent for model: $model, targetLanguage: ${config.targetLanguage}, customVad=$useCustomVadConfig"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send setup message", e)
            listener.onError("Gagal inisialisasi Gemini: ${e.message}")
        }
    }

    override fun sendAudioChunk(pcmData: ByteArray) {
        val ws = webSocket ?: return
        if (!isSessionReady) return

        if (ws.queueSize() > MAX_WS_QUEUE_BYTES) {
            Log.w(TAG, "WebSocket queue congested (${ws.queueSize()} bytes), dropping audio chunk to stay live")
            return
        }

        try {
            val base64Audio = Base64.encodeToString(pcmData, Base64.NO_WRAP)
            val audioJson = JSONObject().apply {
                put("realtimeInput", JSONObject().apply {
                    put("mediaChunks", JSONArray().apply {
                        put(JSONObject().apply {
                            put("mimeType", "audio/pcm;rate=16000")
                            put("data", base64Audio)
                        })
                    })
                })
            }

            ws.send(audioJson.toString())
            lastAudioSentAtMs = System.currentTimeMillis()
        } catch (e: Exception) {
            Log.e(TAG, "Error sending audio chunk", e)
        }
    }

    override fun sendAudioStreamEnd() {
        val ws = webSocket ?: return
        if (!isSessionReady) return

        try {
            val endJson = JSONObject().apply {
                put("realtimeInput", JSONObject().apply {
                    put("audioStreamEnd", true)
                })
            }
            ws.send(endJson.toString())
            Log.d(TAG, "Sent audioStreamEnd to flush server VAD")
        } catch (e: Exception) {
            Log.e(TAG, "Error sending audioStreamEnd", e)
        }
    }

    private fun handleServerMessage(jsonString: String) {
        try {
            val json = JSONObject(jsonString)

            if (json.has("setupComplete")) {
                isSessionReady = true
                setupCompletedOnce = true
                Log.d(TAG, "Gemini Live setup complete!")
                listener.onStatusChanged("Live")
                return
            }

            val serverContent = json.optJSONObject("serverContent") ?: return

            var hasUpdate = false

            val inputTrans = serverContent.optJSONObject("inputTranscription")
            val inputDelta = inputTrans?.optString("text")
            if (!inputDelta.isNullOrEmpty()) {
                currentSource.append(inputDelta)
                hasUpdate = true
            }

            val outputTrans = serverContent.optJSONObject("outputTranscription")
            val outputDelta = outputTrans?.optString("text")
            if (!outputDelta.isNullOrEmpty()) {
                if (!loggedFirstTokenForTurn && lastAudioSentAtMs > 0L) {
                    Log.d(
                        TAG,
                        "First translation token received (${System.currentTimeMillis() - lastAudioSentAtMs}ms since last audio chunk)"
                    )
                    loggedFirstTokenForTurn = true
                }
                currentTranslated.append(outputDelta)
                hasUpdate = true
            }

            val modelTurn = serverContent.optJSONObject("modelTurn")
            val parts = modelTurn?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    val textPart = part.optString("text")
                    if (textPart.isNotEmpty()) {
                        if (!loggedFirstTokenForTurn && lastAudioSentAtMs > 0L) {
                            Log.d(
                                TAG,
                                "First translation token received (${System.currentTimeMillis() - lastAudioSentAtMs}ms since last audio chunk)"
                            )
                            loggedFirstTokenForTurn = true
                        }
                        currentTranslated.append(textPart)
                        hasUpdate = true
                    }
                }
            }

            val turnComplete = serverContent.optBoolean("turnComplete", false)
            val interrupted = serverContent.optBoolean("interrupted", false)

            if (hasUpdate || turnComplete) {
                val src = currentSource.toString().trim()
                val tr = currentTranslated.toString().trim()

                if (src.isNotEmpty() || tr.isNotEmpty()) {
                    listener.onTranslationUpdated(src, tr, isFinal = turnComplete || interrupted)
                }

                if (turnComplete || interrupted) {
                    currentSource.clear()
                    currentTranslated.clear()
                    loggedFirstTokenForTurn = false
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing server message", e)
        }
    }

    private fun scheduleReconnect(delayMs: Long = 2000L) {
        if (isManualStop) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            listener.onStatusChanged("Menyambung ulang")
            delay(delayMs)
            if (!isManualStop) {
                connect()
            }
        }
    }

    override fun disconnect() {
        isManualStop = true
        reconnectJob?.cancel()
        isSessionReady = false
        loggedFirstTokenForTurn = false
        try {
            webSocket?.close(1000, "Normal closure")
        } catch (_: Exception) {
        }
        webSocket = null
        currentSource.clear()
        currentTranslated.clear()
    }
}
