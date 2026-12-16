package com.livecaption.app

import android.util.Log
import kotlinx.coroutines.*
import okhttp3.*
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit

class OpenAiRealtimeTranslateClient(
    private val config: TranslationSessionConfig,
    private val listener: LiveTranslateClient.Listener
) : LiveTranslateClient {

    companion object {
        private const val TAG = "OpenAiRealtimeClient"
        private const val MAX_WS_QUEUE_BYTES = 65_536L
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val model = config.model.ifBlank { TranslateProvider.OPENAI_REALTIME.defaultModel }
    private val sttModel = config.sttModel.ifBlank { TranslateProvider.OPENAI_REALTIME.defaultSttModel }

    private var webSocket: WebSocket? = null
    private var isSessionReady = false
    private var isManualStop = false
    private var reconnectJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val currentSource = StringBuilder()
    private val currentTranslated = StringBuilder()

    override fun connect() {
        val apiKey = config.apiKey.trim()
        if (apiKey.isBlank()) {
            listener.onError("API Key OpenAI belum diisi. Atur di menu Pengaturan.")
            return
        }

        isManualStop = false
        val baseUrl = config.baseUrl
            .ifBlank { TranslateProvider.OPENAI_REALTIME.defaultBaseUrl }
            .trimEnd('/')
        val encodedModel = URLEncoder.encode(model, "UTF-8")
        val url = "$baseUrl?model=$encodedModel"

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("OpenAI-Beta", "realtime=v1")
            .build()

        listener.onStatusChanged("Menghubungkan ke OpenAI Realtime")
        Log.d(TAG, "Connecting to OpenAI Realtime WebSocket: $model")

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket opened, waiting for session.created")
                listener.onStatusChanged("Mengonfigurasi sesi")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleServerMessage(webSocket, text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleServerMessage(webSocket, bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "WebSocket closing: $code / $reason")
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "WebSocket closed: $code / $reason")
                isSessionReady = false
                if (!isManualStop) {
                    scheduleReconnect()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "WebSocket failure: ${t.message}, code=${response?.code}")
                isSessionReady = false

                val statusCode = response?.code ?: 0
                if (statusCode == 401 || statusCode == 403) {
                    listener.onError("API Key OpenAI tidak valid (HTTP $statusCode)")
                    isManualStop = true
                    return
                }

                val errorMsg = t.localizedMessage ?: "Connection error"
                listener.onError("OpenAI Realtime error: $errorMsg")
                if (!isManualStop) {
                    scheduleReconnect()
                }
            }
        })
    }

    private fun sendSessionUpdate(ws: WebSocket) {
        try {
            val session = JSONObject().apply {
                put("modalities", JSONArray().apply { put("text") })
                put("instructions", config.systemInstruction)
                put("input_audio_format", "pcm16")
                if (sttModel.isNotBlank()) {
                    put("input_audio_transcription", JSONObject().apply {
                        put("model", sttModel)
                    })
                }
                put("turn_detection", JSONObject().apply {
                    put("type", "server_vad")
                    put("threshold", 0.5)
                    put("prefix_padding_ms", 200)
                    put("silence_duration_ms", 350)
                    put("create_response", true)
                })
            }

            val payload = JSONObject().apply {
                put("type", "session.update")
                put("session", session)
            }
            ws.send(payload.toString())
            Log.d(TAG, "Sent session.update for model=$model, stt=$sttModel")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send session.update", e)
            listener.onError("Gagal konfigurasi sesi OpenAI: ${e.message}")
        }
    }

    override fun sendAudioChunk(pcmData: ByteArray) {
        val ws = webSocket ?: return
        if (!isSessionReady) return

        if (ws.queueSize() > MAX_WS_QUEUE_BYTES) {
            Log.w(TAG, "WebSocket queue congested (${ws.queueSize()} bytes), dropping audio chunk")
            return
        }

        try {
            val resampled24k = AudioUtils.resample16kTo24k(pcmData)
            if (resampled24k.isEmpty()) return
            val base64Audio = Base64.getEncoder().encodeToString(resampled24k)
            val event = JSONObject().apply {
                put("type", "input_audio_buffer.append")
                put("audio", base64Audio)
            }
            ws.send(event.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error sending audio chunk", e)
        }
    }

    override fun sendAudioStreamEnd() {
        // Server VAD handles speech boundaries automatically; skipping manual commit avoids
        // input_audio_buffer_commit_empty errors on short silence intervals.
    }

    private fun handleServerMessage(ws: WebSocket, jsonString: String) {
        try {
            val json = JSONObject(jsonString)
            val type = json.optString("type")

            when (type) {
                "session.created" -> {
                    sendSessionUpdate(ws)
                }

                "session.updated" -> {
                    isSessionReady = true
                    listener.onStatusChanged("Live")
                }

                "conversation.item.input_audio_transcription.delta" -> {
                    val delta = json.optString("delta")
                    if (delta.isNotEmpty()) {
                        currentSource.append(delta)
                        emitCurrent(isFinal = false)
                    }
                }

                "conversation.item.input_audio_transcription.completed" -> {
                    val transcript = json.optString("transcript").trim()
                    if (transcript.isNotEmpty()) {
                        currentSource.clear()
                        currentSource.append(transcript)
                        emitCurrent(isFinal = false)
                    }
                }

                "response.text.delta",
                "response.output_text.delta",
                "response.audio_transcript.delta" -> {
                    val delta = json.optString("delta")
                    if (delta.isNotEmpty()) {
                        currentTranslated.append(delta)
                        emitCurrent(isFinal = false)
                    }
                }

                "response.text.done",
                "response.output_text.done" -> {
                    if (currentTranslated.isEmpty()) {
                        val finalText = json.optString("text").trim()
                        if (finalText.isNotEmpty()) {
                            currentTranslated.append(finalText)
                            emitCurrent(isFinal = false)
                        }
                    }
                }

                "response.done" -> {
                    val src = currentSource.toString().trim()
                    val tr = currentTranslated.toString().trim()
                    if (src.isNotEmpty() || tr.isNotEmpty()) {
                        listener.onTranslationUpdated(src, tr, isFinal = true)
                    }
                    currentSource.clear()
                    currentTranslated.clear()
                }

                "error" -> {
                    val errObj = json.optJSONObject("error")
                    val code = errObj?.optString("code").orEmpty()
                    val msg = errObj?.optString("message").orEmpty().ifBlank { "OpenAI Realtime error" }
                    if (code == "input_audio_buffer_commit_empty") {
                        return
                    }
                    Log.e(TAG, "Server error code=$code msg=$msg")
                    if (code == "invalid_api_key" ||
                        code == "model_not_found" ||
                        code.contains("auth", ignoreCase = true)
                    ) {
                        isManualStop = true
                    }
                    listener.onError("OpenAI error: $msg")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing server message", e)
        }
    }

    private fun emitCurrent(isFinal: Boolean) {
        val src = currentSource.toString().trim()
        val tr = currentTranslated.toString().trim()
        if (src.isNotEmpty() || tr.isNotEmpty()) {
            listener.onTranslationUpdated(src, tr, isFinal)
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
        try {
            webSocket?.close(1000, "Normal closure")
        } catch (_: Exception) {
        }
        webSocket = null
        currentSource.clear()
        currentTranslated.clear()
    }
}
