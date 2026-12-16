package com.livecaption.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiConnectionTesterTest {

    @Test
    fun isValidHttpUrl_acceptsHttpAndHttpsOnly() {
        assertTrue(ApiConnectionTester.isValidHttpUrl("https://api.openai.com/v1"))
        assertTrue(ApiConnectionTester.isValidHttpUrl("http://localhost:11434/v1"))
        assertTrue(ApiConnectionTester.isValidHttpUrl("HTTPS://example.com"))
        assertFalse(ApiConnectionTester.isValidHttpUrl("ftp://example.com"))
        assertFalse(ApiConnectionTester.isValidHttpUrl("api.openai.com/v1"))
        assertFalse(ApiConnectionTester.isValidHttpUrl(""))
    }

    @Test
    fun extractErrorMessage_parsesNestedErrorAndFallsBack() {
        val nested = """{"error":{"message":"Incorrect API key provided","type":"invalid_request_error"}}"""
        assertEquals("Incorrect API key provided", ApiConnectionTester.extractErrorMessage(nested))

        val topMsg = """{"message":"Unauthorized"}"""
        assertEquals("Unauthorized", ApiConnectionTester.extractErrorMessage(topMsg))

        assertEquals("Permintaan ditolak server", ApiConnectionTester.extractErrorMessage("   "))
        assertEquals("Plain failure", ApiConnectionTester.extractErrorMessage("Plain failure"))
    }

    @Test
    fun containsModelId_detectsMatchingModelInOpenAiModelsResponse() {
        val body = """{"object":"list","data":[{"id":"llama-3.3-70b-versatile"},{"id":"whisper-large-v3-turbo"}]}"""
        assertTrue(ApiConnectionTester.containsModelId(body, "llama-3.3-70b-versatile"))
        assertFalse(ApiConnectionTester.containsModelId(body, "gpt-4o-mini"))
        assertFalse(ApiConnectionTester.containsModelId("not-json", "gpt-4o-mini"))
    }

    @Test
    fun testConnection_failsFastOnBlankApiKeyOrInvalidBaseUrl() = runBlocking {
        val blankKeyResult = ApiConnectionTester.testConnection(
            provider = TranslateProvider.GEMINI_LIVE,
            apiKey = "   ",
            model = "",
            baseUrl = ""
        )
        assertFalse(blankKeyResult.success)
        assertEquals("API Key kosong", blankKeyResult.title)

        val invalidUrlResult = ApiConnectionTester.testConnection(
            provider = TranslateProvider.OPENAI_COMPATIBLE,
            apiKey = "sk-test-1234",
            model = "gpt-4o-mini",
            baseUrl = "example.com/v1"
        )
        assertFalse(invalidUrlResult.success)
        assertEquals("Base URL tidak valid", invalidUrlResult.title)
    }
}
