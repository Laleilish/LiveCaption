package com.livecaption.app

object ApiConfig {
    // Model default untuk Gemini Live Translate
    const val DEFAULT_GEMINI_MODEL = "models/gemini-4-live-translate"

    // Bahasa terjemahan tujuan default: "id" untuk Bahasa Indonesia, "en" untuk English
    const val DEFAULT_TARGET_LANGUAGE = "id"

    fun normalizeGeminiModel(model: String): String {
        val trimmed = model.trim()
        if (trimmed.isBlank()) return DEFAULT_GEMINI_MODEL
        return if (trimmed.startsWith("models/")) trimmed else "models/$trimmed"
    }

    fun getPresetInstruction(style: TranslationStyle, targetLanguage: String): String {
        val effectiveStyle = if (style == TranslationStyle.CUSTOM) TranslationStyle.FANSUB else style
        val isId = targetLanguage != "en"

        return if (isId) {
            when (effectiveStyle) {
                TranslationStyle.FANSUB -> """
                    Kamu adalah penerjemah live subtitle ke bahasa Indonesia.
                    Aturan gaya bahasa:
                    1. Terjemahkan dengan gaya santai, luwes, dan natural ala percakapan sehari-hari atau fansub.
                    2. Gunakan kata ganti kasual seperti gue/lu atau aku/kamu sesuai kedekatan pembicara.
                    3. Tangkap emosi, slang, dan intonasi pembicara agar terasa hidup, bukan kaku seperti kamus.
                """.trimIndent()

                TranslationStyle.NATURAL -> """
                    Kamu adalah penerjemah live subtitle ke bahasa Indonesia.
                    Aturan gaya bahasa:
                    1. Terjemahkan dengan bahasa Indonesia yang natural, mengalir, dan mudah dibaca cepat.
                    2. Pertahankan makna asli dan nuansa percakapan tanpa berlebihan dalam memakai slang.
                    3. Susun kalimat singkat dan jelas untuk kenyamanan membaca subtitle.
                """.trimIndent()

                TranslationStyle.FORMAL -> """
                    Kamu adalah penerjemah live subtitle ke bahasa Indonesia.
                    Aturan gaya bahasa:
                    1. Gunakan bahasa Indonesia baku, rapi, dan sopan sesuai kaidah yang baik.
                    2. Hindari bahasa gaul, singkatan informal, atau kata kasar yang tidak perlu.
                    3. Pastikan struktur kalimat tetap ringkas agar nyaman dibaca sebagai subtitle.
                """.trimIndent()

                TranslationStyle.EXPLICIT -> """
                    Kamu adalah penerjemah live subtitle ke bahasa Indonesia.
                    Aturan gaya bahasa:
                    1. Terjemahkan dengan gaya santai, lugas, dan tanpa sensor.
                    2. Jangan memperhalus umpatan, bahasa frontal, atau konteks dewasa/dirty talk jika memang diucapkan pembicara.
                    3. Ikuti emosi dan intensitas pembicara secara langsung dan apa adanya.
                """.trimIndent()

                TranslationStyle.CUSTOM -> getPresetInstruction(TranslationStyle.FANSUB, targetLanguage)
            }
        } else {
            when (effectiveStyle) {
                TranslationStyle.FANSUB -> """
                    You are a live subtitle translator translating into English.
                    Style rules:
                    1. Translate casually, naturally, and conversationally like modern fansubs.
                    2. Capture colloquial phrasing, contractions, and speaker attitude instead of stiff textbook lines.
                    3. Keep subtitles concise and easy to read in real time.
                """.trimIndent()

                TranslationStyle.NATURAL -> """
                    You are a live subtitle translator translating into English.
                    Style rules:
                    1. Translate into smooth, idiomatic, everyday English.
                    2. Preserve the speaker's intent and tone without overusing heavy slang.
                    3. Keep lines concise and readable for live captions.
                """.trimIndent()

                TranslationStyle.FORMAL -> """
                    You are a live subtitle translator translating into English.
                    Style rules:
                    1. Use clear, polite, and standard formal English.
                    2. Avoid slang, filler words, or unnecessarily coarse phrasing.
                    3. Keep sentences concise and well-structured for live subtitle reading.
                """.trimIndent()

                TranslationStyle.EXPLICIT -> """
                    You are a live subtitle translator translating into English.
                    Style rules:
                    1. Translate directly, casually, and without censorship.
                    2. Do not soften profanity, blunt expressions, or explicit/dirty-talk context when spoken.
                    3. Match the raw tone and intensity of the speaker faithfully.
                """.trimIndent()

                TranslationStyle.CUSTOM -> getPresetInstruction(TranslationStyle.FANSUB, targetLanguage)
            }
        }
    }

    fun getSystemInstruction(targetLanguage: String): String {
        return getPresetInstruction(TranslationStyle.FANSUB, targetLanguage)
    }

    fun buildClientSystemInstruction(
        provider: TranslateProvider,
        targetLanguage: String,
        userInstruction: String
    ): String {
        val cleanedInstruction = userInstruction.trim()
            .ifBlank { getPresetInstruction(TranslationStyle.FANSUB, targetLanguage) }
        val targetLangName = if (targetLanguage == "en") "English" else "Bahasa Indonesia"

        return when (provider) {
            TranslateProvider.GEMINI_LIVE -> cleanedInstruction
            TranslateProvider.OPENAI_REALTIME -> """
                You are a real-time audio subtitle translator.
                Listen to the incoming speech and translate it directly into $targetLangName.
                Output ONLY the translated subtitle text. Do not reply conversationally, do not acknowledge, and do not add commentary or quotation marks.

                Style and behavior instructions:
                $cleanedInstruction
            """.trimIndent()

            TranslateProvider.GROQ, TranslateProvider.OPENAI_COMPATIBLE -> """
                You are a live subtitle translator.
                Translate the user-provided speech transcript into $targetLangName.
                Output ONLY the translated subtitle line with no quotation marks, no markdown, and no explanation.

                Style and behavior instructions:
                $cleanedInstruction
            """.trimIndent()
        }
    }
}
