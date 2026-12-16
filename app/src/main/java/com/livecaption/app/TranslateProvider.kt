package com.livecaption.app

enum class TranslateProvider(
    val id: String,
    val displayName: String,
    val shortBadge: String,
    val defaultModel: String,
    val defaultBaseUrl: String,
    val defaultSttModel: String,
    val usesCustomBaseUrl: Boolean,
    val usesSttModel: Boolean,
    val apiKeyHint: String,
    val helperNote: String
) {
    GEMINI_LIVE(
        id = "gemini_live",
        displayName = "Gemini Live",
        shortBadge = "Gemini",
        defaultModel = "models/gemini-4-live-translate",
        defaultBaseUrl = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent",
        defaultSttModel = "",
        usesCustomBaseUrl = false,
        usesSttModel = false,
        apiKeyHint = "AIzaSy...",
        helperNote = "Streaming WebSocket real-time via Google AI Studio"
    ),
    OPENAI_REALTIME(
        id = "openai_realtime",
        displayName = "OpenAI Realtime",
        shortBadge = "OpenAI",
        defaultModel = "gpt-4o-realtime-preview",
        defaultBaseUrl = "wss://api.openai.com/v1/realtime",
        defaultSttModel = "gpt-4o-mini-transcribe",
        usesCustomBaseUrl = false,
        usesSttModel = true,
        apiKeyHint = "sk-...",
        helperNote = "Streaming WebSocket real-time via OpenAI Realtime API"
    ),
    GROQ(
        id = "groq",
        displayName = "Groq",
        shortBadge = "Groq",
        defaultModel = "llama-3.3-70b-versatile",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultSttModel = "whisper-large-v3-turbo",
        usesCustomBaseUrl = false,
        usesSttModel = true,
        apiKeyHint = "gsk_...",
        helperNote = "Transkripsi Whisper cepat lalu terjemahan LLM via Groq"
    ),
    OPENAI_COMPATIBLE(
        id = "openai_compatible",
        displayName = "OpenAI-Compatible",
        shortBadge = "Custom",
        defaultModel = "gpt-4o-mini",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultSttModel = "whisper-1",
        usesCustomBaseUrl = true,
        usesSttModel = true,
        apiKeyHint = "sk-...",
        helperNote = "Endpoint kompatibel OpenAI (Base URL, model STT & translate custom)"
    );

    companion object {
        fun fromId(id: String?): TranslateProvider {
            return entries.firstOrNull { it.id == id } ?: GEMINI_LIVE
        }
    }
}
