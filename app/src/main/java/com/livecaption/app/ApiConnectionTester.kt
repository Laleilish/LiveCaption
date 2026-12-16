package com.livecaption.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class ConnectionTestResult(
    val success: Boolean,
    val title: String,
    val detail: String,
    val latencyMs: Long? = null
)

object ApiConnectionTester {

    private const val TIMEOUT_MS = 12_000L
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun testConnection(
        provider: TranslateProvider,
        apiKey: String,
        model: String,
        baseUrl: String
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext ConnectionTestResult(
                success = false,
                title = "API Key kosong",
                detail = "Masukkan API Key ${provider.displayName} terlebih dahulu."
            )
        }

        val effectiveBaseUrl = baseUrl
            .ifBlank { provider.defaultBaseUrl }
            .trim()
            .trimEnd('/')

        if (provider == TranslateProvider.GROQ || provider == TranslateProvider.OPENAI_COMPATIBLE) {
            if (!isValidHttpUrl(effectiveBaseUrl)) {
                return@withContext ConnectionTestResult(
                    success = false,
                    title = "Base URL tidak valid",
                    detail = "Gunakan URL dengan awalan http:// atau https://"
                )
            }
        }

        when (provider) {
            TranslateProvider.GEMINI_LIVE -> testGeminiLive(trimmedKey, model)
            TranslateProvider.OPENAI_REALTIME -> testOpenAiRealtime(trimmedKey, model)
            TranslateProvider.GROQ,
            TranslateProvider.OPENAI_COMPATIBLE -> testOpenAiCompatibleRest(
                provider = provider,
                apiKey = trimmedKey,
                model = model.ifBlank { provider.defaultModel }.trim(),
                baseUrl = effectiveBaseUrl
            )
        }
    }

    private suspend fun testGeminiLive(
        apiKey: String,
        rawModel: String
    ): ConnectionTestResult {
        val normalizedModel = ApiConfig.normalizeGeminiModel(rawModel)
        val url = "${TranslateProvider.GEMINI_LIVE.defaultBaseUrl}?key=$apiKey"
        val request = Request.Builder().url(url).build()
        val startMs = System.currentTimeMillis()

        val result = withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine<ConnectionTestResult> { cont ->
                val finished = AtomicBoolean(false)
                var wsRef: WebSocket? = null

                fun finish(res: ConnectionTestResult) {
                    if (finished.compareAndSet(false, true)) {
                        try {
                            wsRef?.close(1000, "Test complete")
                        } catch (_: Exception) {
                        }
                        if (cont.isActive) cont.resume(res)
                    }
                }

                wsRef = client.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val setupJson = JSONObject().apply {
                            put("setup", JSONObject().apply {
                                put("model", normalizedModel)
                                put("generationConfig", JSONObject().apply {
                                    put("responseModalities", JSONArray().apply { put("AUDIO") })
                                    put("translationConfig", JSONObject().apply {
                                        put("targetLanguageCode", "id")
                                    })
                                })
                                put("inputAudioTranscription", JSONObject())
                                put("outputAudioTranscription", JSONObject())
                            })
                        }
                        webSocket.send(setupJson.toString())
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        handleGeminiMessage(text)
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        handleGeminiMessage(bytes.utf8())
                    }

                    private fun handleGeminiMessage(payload: String) {
                        try {
                            val json = JSONObject(payload)
                            if (json.has("setupComplete")) {
                                val elapsed = System.currentTimeMillis() - startMs
                                val shortModel = normalizedModel.removePrefix("models/")
                                finish(
                                    ConnectionTestResult(
                                        success = true,
                                        title = "Koneksi berhasil",
                                        detail = "API Key & model $shortModel valid ($elapsed ms)",
                                        latencyMs = elapsed
                                    )
                                )
                            } else if (json.has("error")) {
                                val errMsg = extractErrorMessage(payload)
                                finish(
                                    ConnectionTestResult(
                                        success = false,
                                        title = "Koneksi gagal",
                                        detail = errMsg
                                    )
                                )
                            }
                        } catch (_: Exception) {
                        }
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        val detail = reason.ifBlank {
                            "Ditolak server (kode $code). Periksa API Key atau nama model."
                        }
                        val isAuth = reason.contains("API key", ignoreCase = true) ||
                            reason.contains("unauth", ignoreCase = true) ||
                            reason.contains("permission", ignoreCase = true)
                        finish(
                            ConnectionTestResult(
                                success = false,
                                title = if (isAuth) "API Key tidak valid" else "Koneksi gagal",
                                detail = detail
                            )
                        )
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val code = response?.code ?: 0
                        val bodyMsg = try {
                            response?.body?.string().orEmpty()
                        } catch (_: Exception) {
                            ""
                        }
                        val extracted = if (bodyMsg.isNotBlank()) extractErrorMessage(bodyMsg) else ""
                        if (code == 401 || code == 403) {
                            finish(
                                ConnectionTestResult(
                                    success = false,
                                    title = "API Key tidak valid",
                                    detail = if (extracted.isNotBlank()) {
                                        "API Key Gemini ditolak server (HTTP $code): $extracted"
                                    } else {
                                        "API Key Gemini ditolak server (HTTP $code)."
                                    }
                                )
                            )
                        } else {
                            finish(
                                ConnectionTestResult(
                                    success = false,
                                    title = "Koneksi gagal",
                                    detail = extracted.ifBlank {
                                        t.localizedMessage ?: "Tidak dapat terhubung ke Gemini Live."
                                    }
                                )
                            )
                        }
                    }
                })

                cont.invokeOnCancellation {
                    finished.set(true)
                    try {
                        wsRef?.cancel()
                    } catch (_: Exception) {
                    }
                }
            }
        }

        return result ?: ConnectionTestResult(
            success = false,
            title = "Waktu habis",
            detail = "Server Gemini Live tidak merespons dalam 12 detik."
        )
    }

    private suspend fun testOpenAiRealtime(
        apiKey: String,
        rawModel: String
    ): ConnectionTestResult {
        val effectiveModel = rawModel.ifBlank { TranslateProvider.OPENAI_REALTIME.defaultModel }.trim()
        val encodedModel = URLEncoder.encode(effectiveModel, "UTF-8")
        val url = "${TranslateProvider.OPENAI_REALTIME.defaultBaseUrl}?model=$encodedModel"
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("OpenAI-Beta", "realtime=v1")
            .build()
        val startMs = System.currentTimeMillis()

        val result = withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine<ConnectionTestResult> { cont ->
                val finished = AtomicBoolean(false)
                var wsRef: WebSocket? = null

                fun finish(res: ConnectionTestResult) {
                    if (finished.compareAndSet(false, true)) {
                        try {
                            wsRef?.close(1000, "Test complete")
                        } catch (_: Exception) {
                        }
                        if (cont.isActive) cont.resume(res)
                    }
                }

                wsRef = client.newWebSocket(request, object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        handleMessage(text)
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        handleMessage(bytes.utf8())
                    }

                    private fun handleMessage(payload: String) {
                        try {
                            val json = JSONObject(payload)
                            when (json.optString("type")) {
                                "session.created" -> {
                                    val elapsed = System.currentTimeMillis() - startMs
                                    finish(
                                        ConnectionTestResult(
                                            success = true,
                                            title = "Koneksi berhasil",
                                            detail = "API Key & model $effectiveModel valid ($elapsed ms)",
                                            latencyMs = elapsed
                                        )
                                    )
                                }
                                "error" -> {
                                    val errObj = json.optJSONObject("error")
                                    val code = errObj?.optString("code").orEmpty()
                                    val msg = errObj?.optString("message").orEmpty()
                                        .ifBlank { "OpenAI Realtime error" }
                                    val isAuth = code == "invalid_api_key" ||
                                        code.contains("auth", ignoreCase = true)
                                    finish(
                                        ConnectionTestResult(
                                            success = false,
                                            title = if (isAuth) "API Key tidak valid" else "Koneksi gagal",
                                            detail = msg
                                        )
                                    )
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        finish(
                            ConnectionTestResult(
                                success = false,
                                title = "Koneksi gagal",
                                detail = reason.ifBlank { "Server menutup koneksi (kode $code)." }
                            )
                        )
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val code = response?.code ?: 0
                        val bodyMsg = try {
                            response?.body?.string().orEmpty()
                        } catch (_: Exception) {
                            ""
                        }
                        val extracted = if (bodyMsg.isNotBlank()) extractErrorMessage(bodyMsg) else ""
                        if (code == 401 || code == 403) {
                            finish(
                                ConnectionTestResult(
                                    success = false,
                                    title = "API Key tidak valid",
                                    detail = if (extracted.isNotBlank()) {
                                        "API Key OpenAI ditolak server (HTTP $code): $extracted"
                                    } else {
                                        "API Key OpenAI ditolak server (HTTP $code)."
                                    }
                                )
                            )
                        } else {
                            finish(
                                ConnectionTestResult(
                                    success = false,
                                    title = "Koneksi gagal",
                                    detail = extracted.ifBlank {
                                        t.localizedMessage ?: "Tidak dapat terhubung ke OpenAI Realtime."
                                    }
                                )
                            )
                        }
                    }
                })

                cont.invokeOnCancellation {
                    finished.set(true)
                    try {
                        wsRef?.cancel()
                    } catch (_: Exception) {
                    }
                }
            }
        }

        return result ?: ConnectionTestResult(
            success = false,
            title = "Waktu habis",
            detail = "Server OpenAI Realtime tidak merespons dalam 12 detik."
        )
    }

    private fun testOpenAiCompatibleRest(
        provider: TranslateProvider,
        apiKey: String,
        model: String,
        baseUrl: String
    ): ConnectionTestResult {
        val startMs = System.currentTimeMillis()
        val modelsRequest = Request.Builder()
            .url("$baseUrl/models")
            .addHeader("Authorization", "Bearer $apiKey")
            .get()
            .build()

        return try {
            client.newCall(modelsRequest).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val elapsed = System.currentTimeMillis() - startMs

                if (response.isSuccessful) {
                    val modelFound = containsModelId(body, model)
                    val detail = if (modelFound) {
                        "API Key valid · Model $model ditemukan ($elapsed ms)"
                    } else {
                        "API Key valid · Endpoint merespons ($elapsed ms)"
                    }
                    return ConnectionTestResult(
                        success = true,
                        title = "Koneksi berhasil",
                        detail = detail,
                        latencyMs = elapsed
                    )
                }

                if (provider == TranslateProvider.OPENAI_COMPATIBLE &&
                    (response.code == 404 || response.code == 405)
                ) {
                    return testChatCompletionsFallback(apiKey, model, baseUrl, startMs)
                }

                mapHttpFailure(response.code, body)
            }
        } catch (e: IOException) {
            ConnectionTestResult(
                success = false,
                title = "Koneksi gagal",
                detail = e.localizedMessage ?: "Tidak dapat terhubung ke ${provider.displayName}."
            )
        } catch (e: Exception) {
            ConnectionTestResult(
                success = false,
                title = "Koneksi gagal",
                detail = e.message ?: "Terjadi kesalahan saat menguji koneksi."
            )
        }
    }

    private fun testChatCompletionsFallback(
        apiKey: String,
        model: String,
        baseUrl: String,
        startMs: Long
    ): ConnectionTestResult {
        val payload = JSONObject().apply {
            put("model", model)
            put("max_tokens", 1)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", "hi")
                })
            })
        }
        val req = Request.Builder()
            .url("$baseUrl/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        client.newCall(req).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val elapsed = System.currentTimeMillis() - startMs
            if (response.isSuccessful) {
                return ConnectionTestResult(
                    success = true,
                    title = "Koneksi berhasil",
                    detail = "API Key & endpoint $model valid ($elapsed ms)",
                    latencyMs = elapsed
                )
            }
            return mapHttpFailure(response.code, body)
        }
    }

    private fun mapHttpFailure(code: Int, body: String): ConnectionTestResult {
        val detail = extractErrorMessage(body)
        return when (code) {
            401, 403 -> ConnectionTestResult(
                success = false,
                title = "API Key tidak valid",
                detail = "Server menolak API Key (HTTP $code): $detail"
            )
            429 -> ConnectionTestResult(
                success = false,
                title = "Terkena batas kuota",
                detail = "API Key dikenali, tetapi rate limit / kuota habis (HTTP 429)."
            )
            else -> ConnectionTestResult(
                success = false,
                title = "Koneksi gagal (HTTP $code)",
                detail = detail
            )
        }
    }

    internal fun containsModelId(body: String, targetModel: String): Boolean {
        if (body.isBlank() || targetModel.isBlank()) return false
        try {
            val data = JSONObject(body).optJSONArray("data")
            if (data != null) {
                for (i in 0 until data.length()) {
                    val id = data.optJSONObject(i)?.optString("id").orEmpty()
                    if (id == targetModel) return true
                }
                return false
            }
        } catch (_: Exception) {
            // Fall through to lightweight regex fallback for local JVM unit tests
        }
        val idRegex = Regex(""""id"\s*:\s*"((?:[^"\\]|\\.)*)"""")
        return idRegex.findAll(body).any { it.groupValues[1] == targetModel }
    }

    internal fun isValidHttpUrl(url: String): Boolean {
        return url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
    }

    internal fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return "Permintaan ditolak server"
        try {
            val json = JSONObject(body)
            val err = json.optJSONObject("error")
            val fromObj = err?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
            if (fromObj != null) return fromObj
        } catch (_: Exception) {
            // Fall through to lightweight regex fallback
        }
        val msgRegex = Regex(""""message"\s*:\s*"((?:[^"\\]|\\.)*)"""")
        val regexMatch = msgRegex.find(body)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
        return regexMatch ?: body.take(160)
    }
}
