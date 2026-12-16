package com.livecaption.app

data class TranslationSessionConfig(
    val provider: TranslateProvider,
    val apiKey: String,
    val model: String,
    val baseUrl: String,
    val sttModel: String,
    val targetLanguage: String,
    val systemInstruction: String
)

interface LiveTranslateClient {
    interface Listener {
        fun onTranslationUpdated(sourceText: String, translated: String, isFinal: Boolean)
        fun onStatusChanged(status: String)
        fun onError(error: String)
    }

    fun connect()
    fun sendAudioChunk(pcmData: ByteArray)
    fun sendAudioStreamEnd()
    fun disconnect()
}
