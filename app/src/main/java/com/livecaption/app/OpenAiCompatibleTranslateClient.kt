package com.livecaption.app

import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class OpenAiCompatibleTranslateClient(
    private val config: TranslationSessionConfig,
    private val listener: LiveTranslateClient.Listener
) : LiveTranslateClient {

    companion object {
        private const val TAG = "OpenAiCompatClient"
        private const val MIN_UTTERANCE_BYTES = 12_800 // ~400ms at 16kHz 16-bit mono
        private const val MAX_UTTERANCE_BYTES = 128_000 // ~4.0s max chunk
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val WAV_MEDIA_TYPE = "audio/wav".toMediaType()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val bufferLock = Any()
    private val pcmBuffer = ByteArrayOutputStream()
    private var utteranceChannel = Channel<ByteArray>(
        capacity = 2,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private var consumerJob: Job? = null
    @Volatile
    private var isActiveSession = false

    private val normalizedBaseUrl = config.baseUrl
        .ifBlank { config.provider.defaultBaseUrl }
        .trim()
        .trimEnd('/')

    private val translateModel = config.model.ifBlank { config.provider.defaultModel }
    private val sttModel = config.sttModel.ifBlank { config.provider.defaultSttModel }

    override fun connect() {
        val apiKey = config.apiKey.trim()
        if (apiKey.isBlank()) {
            listener.onError("API Key ${config.provider.displayName} belum diisi. Atur di menu Pengaturan.")
            return
        }

        if (!normalizedBaseUrl.startsWith("http://", ignoreCase = true) &&
            !normalizedBaseUrl.startsWith("https://", ignoreCase = true)
        ) {
            listener.onError("Base URL tidak valid. Gunakan awalan http:// atau https://")
            return
        }

        isActiveSession = true
        synchronized(bufferLock) {
            pcmBuffer.reset()
        }
        utteranceChannel.close()
        utteranceChannel = Channel(
            capacity = 2,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )

        consumerJob?.cancel()
        consumerJob = scope.launch {
            for (utterance in utteranceChannel) {
                if (!isActiveSession) break
                processUtterance(utterance, apiKey)
            }
        }

        Log.d(
            TAG,
            "Ready for ${config.provider.displayName}: stt=$sttModel, model=$translateModel"
        )
        listener.onStatusChanged("Live")
    }

    override fun sendAudioChunk(pcmData: ByteArray) {
        if (!isActiveSession || pcmData.isEmpty()) return

        var readyUtterance: ByteArray? = null
        synchronized(bufferLock) {
            pcmBuffer.write(pcmData)
            if (pcmBuffer.size() >= MAX_UTTERANCE_BYTES) {
                readyUtterance = pcmBuffer.toByteArray()
                pcmBuffer.reset()
            }
        }

        readyUtterance?.let {
            utteranceChannel.trySend(it)
        }
    }

    override fun sendAudioStreamEnd() {
        if (!isActiveSession) return

        var readyUtterance: ByteArray? = null
        synchronized(bufferLock) {
            if (pcmBuffer.size() >= MIN_UTTERANCE_BYTES) {
                readyUtterance = pcmBuffer.toByteArray()
            }
            pcmBuffer.reset()
        }

        readyUtterance?.let {
            utteranceChannel.trySend(it)
        }
    }

    private fun processUtterance(pcmBytes: ByteArray, apiKey: String) {
        try {
            val wavBytes = AudioUtils.pcm16ToWav(pcmBytes, sampleRate = 16000)
            val sourceText = transcribeAudio(wavBytes, apiKey)
            if (sourceText.isNullOrBlank() || !isActiveSession) return

            listener.onTranslationUpdated(sourceText, "", isFinal = false)

            val translatedText = translateText(sourceText, apiKey)
            if (!translatedText.isNullOrBlank() && isActiveSession) {
                listener.onTranslationUpdated(sourceText, translatedText, isFinal = true)
            }
        } catch (e: IOException) {
            if (isActiveSession) {
                Log.e(TAG, "Network error during utterance processing: ${e.message}")
                listener.onError("${config.provider.displayName} error: ${e.localizedMessage ?: "Gagal terhubung"}")
            }
        } catch (e: Exception) {
            if (isActiveSession) {
                Log.e(TAG, "Unexpected error during utterance processing", e)
                listener.onError("${config.provider.displayName} error: ${e.message ?: "Terjadi kesalahan"}")
            }
        }
    }

    private fun transcribeAudio(wavBytes: ByteArray, apiKey: String): String? {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                "audio.wav",
                wavBytes.toRequestBody(WAV_MEDIA_TYPE)
            )
            .addFormDataPart("model", sttModel)
            .addFormDataPart("response_format", "json")
            .build()

        val request = Request.Builder()
            .url("$normalizedBaseUrl/audio/transcriptions")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(body)
            .build()

        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                reportHttpError(response.code, responseBody)
                return null
            }
            return JSONObject(responseBody).optString("text").trim()
        }
    }

    private fun translateText(sourceText: String, apiKey: String): String? {
        val payload = JSONObject().apply {
            put("model", translateModel)
            put("temperature", 0.3)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", config.systemInstruction)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", sourceText)
                })
            })
        }

        val request = Request.Builder()
            .url("$normalizedBaseUrl/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                reportHttpError(response.code, responseBody)
                return null
            }
            val json = JSONObject(responseBody)
            val choices = json.optJSONArray("choices") ?: return null
            if (choices.length() == 0) return null
            val message = choices.getJSONObject(0).optJSONObject("message") ?: return null
            return message.optString("content").trim()
        }
    }

    private fun reportHttpError(code: Int, body: String) {
        val detail = extractApiError(body)
        when (code) {
            401, 403 -> {
                isActiveSession = false
                listener.onError("API Key ${config.provider.displayName} tidak valid (HTTP $code)")
            }
            429 -> {
                listener.onError("Rate limit ${config.provider.displayName} tercapai (HTTP 429)")
            }
            400, 404 -> {
                listener.onError("${config.provider.displayName} error ($code): $detail")
            }
            else -> {
                listener.onError("${config.provider.displayName} error ($code): $detail")
            }
        }
    }

    private fun extractApiError(body: String): String {
        if (body.isBlank()) return "Permintaan ditolak server"
        return try {
            val json = JSONObject(body)
            val err = json.optJSONObject("error")
            err?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
                ?: body.take(140)
        } catch (_: Exception) {
            body.take(140)
        }
    }

    override fun disconnect() {
        isActiveSession = false
        synchronized(bufferLock) {
            pcmBuffer.reset()
        }
        utteranceChannel.close()
        consumerJob?.cancel()
        scope.cancel()
        client.dispatcher.cancelAll()
    }
}
