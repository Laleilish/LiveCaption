package com.livecaption.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationConfigTest {

    @Test
    fun translateProvider_fromIdRoundTripsAndFallsBack() {
        TranslateProvider.entries.forEach { provider ->
            assertEquals(provider, TranslateProvider.fromId(provider.id))
        }
        assertEquals(TranslateProvider.GEMINI_LIVE, TranslateProvider.fromId(null))
        assertEquals(TranslateProvider.GEMINI_LIVE, TranslateProvider.fromId("unknown"))
    }

    @Test
    fun translationStyle_fromIdRoundTripsAndFallsBack() {
        TranslationStyle.entries.forEach { style ->
            assertEquals(style, TranslationStyle.fromId(style.id))
        }
        assertEquals(TranslationStyle.FANSUB, TranslationStyle.fromId(null))
        assertEquals(TranslationStyle.FANSUB, TranslationStyle.fromId("unknown"))
    }

    @Test
    fun normalizeGeminiModel_handlesPrefixedUnprefixedAndBlank() {
        assertEquals(ApiConfig.DEFAULT_GEMINI_MODEL, ApiConfig.normalizeGeminiModel(""))
        assertEquals(ApiConfig.DEFAULT_GEMINI_MODEL, ApiConfig.normalizeGeminiModel("   "))
        assertEquals("models/gemini-2.5-flash", ApiConfig.normalizeGeminiModel("gemini-2.5-flash"))
        assertEquals("models/gemini-2.5-flash", ApiConfig.normalizeGeminiModel("  models/gemini-2.5-flash  "))
    }

    @Test
    fun getPresetInstruction_producesDistinctNonBlankStylesForBothLanguages() {
        val presets = listOf(
            TranslationStyle.FANSUB,
            TranslationStyle.NATURAL,
            TranslationStyle.FORMAL,
            TranslationStyle.EXPLICIT
        )

        val idInstructions = presets.map { ApiConfig.getPresetInstruction(it, "id") }
        val enInstructions = presets.map { ApiConfig.getPresetInstruction(it, "en") }

        assertTrue(idInstructions.all { it.isNotBlank() })
        assertTrue(enInstructions.all { it.isNotBlank() })
        assertEquals(presets.size, idInstructions.toSet().size)
        assertEquals(presets.size, enInstructions.toSet().size)
        assertNotEquals(idInstructions.first(), enInstructions.first())
    }

    @Test
    fun buildClientSystemInstruction_adaptsToProvider() {
        val userRule = "Gunakan gaya santai."

        val gemini = ApiConfig.buildClientSystemInstruction(
            TranslateProvider.GEMINI_LIVE,
            "id",
            userRule
        )
        assertEquals(userRule, gemini)

        val openAi = ApiConfig.buildClientSystemInstruction(
            TranslateProvider.OPENAI_REALTIME,
            "en",
            userRule
        )
        assertTrue(openAi.contains("English"))
        assertTrue(openAi.contains("Output ONLY"))
        assertTrue(openAi.contains(userRule))

        val groq = ApiConfig.buildClientSystemInstruction(
            TranslateProvider.GROQ,
            "id",
            userRule
        )
        assertTrue(groq.contains("Bahasa Indonesia"))
        assertTrue(groq.contains("Output ONLY"))
        assertTrue(groq.contains(userRule))
    }

    @Test
    fun captionColor_fromIdRoundTripsAndFallsBack() {
        CaptionColor.entries.forEach { color ->
            assertEquals(color, CaptionColor.fromId(color.id))
        }
        assertEquals(CaptionColor.WHITE, CaptionColor.fromId(null))
        assertEquals(CaptionColor.WHITE, CaptionColor.fromId("unknown"))
    }

    @Test
    fun opacityPercentToAlpha_supportsZeroToHundredAndClamps() {
        assertEquals(0, PreferencesManager.opacityPercentToAlpha(0))
        assertEquals(199, PreferencesManager.opacityPercentToAlpha(78))
        assertEquals(255, PreferencesManager.opacityPercentToAlpha(100))
        assertEquals(0, PreferencesManager.opacityPercentToAlpha(-10))
        assertEquals(255, PreferencesManager.opacityPercentToAlpha(150))
    }
}
