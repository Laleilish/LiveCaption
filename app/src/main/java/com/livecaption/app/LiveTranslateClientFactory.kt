package com.livecaption.app

object LiveTranslateClientFactory {
    fun create(
        config: TranslationSessionConfig,
        listener: LiveTranslateClient.Listener
    ): LiveTranslateClient {
        return when (config.provider) {
            TranslateProvider.GEMINI_LIVE -> GeminiLiveTranslateClient(config, listener)
            TranslateProvider.OPENAI_REALTIME -> OpenAiRealtimeTranslateClient(config, listener)
            TranslateProvider.GROQ,
            TranslateProvider.OPENAI_COMPATIBLE -> OpenAiCompatibleTranslateClient(config, listener)
        }
    }
}
