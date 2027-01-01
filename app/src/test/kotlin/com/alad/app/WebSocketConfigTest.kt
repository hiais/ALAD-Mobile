package com.alad.app

import com.alad.app.core.network.ALADWebSocketManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSocketConfigTest {

    @Test
    fun buildWebSocketUrlHandlesDefaultAndCustomProxy() {
        val defaultUrl = ALADWebSocketManager.buildWebSocketUrl("", "TEST_KEY")
        assertTrue(defaultUrl.startsWith(ALADWebSocketManager.DEFAULT_GEMINI_WS_URL))
        assertTrue(defaultUrl.endsWith("?key=TEST_KEY"))

        val httpsProxy = ALADWebSocketManager.buildWebSocketUrl("https://proxy.example.com/", "TEST_KEY")
        assertEquals(
            "wss://proxy.example.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=TEST_KEY",
            httpsProxy
        )

        val fullCustom = ALADWebSocketManager.buildWebSocketUrl(
            "wss://relay.example.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?foo=1",
            "TEST_KEY"
        )
        assertEquals(
            "wss://relay.example.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?foo=1&key=TEST_KEY",
            fullCustom
        )
    }

    @Test
    fun translateModelIncludesTranslationConfigAndResumptionHandle() {
        val payload = ALADWebSocketManager.buildSetupPayload(
            modelName = ALADWebSocketManager.DEFAULT_MODEL,
            sourceLang = "auto",
            targetLang = "zh",
            voicePersona = "Kore",
            targetDialect = "zh-CN",
            customPrompt = "Keep API names in English.",
            resumptionHandle = "resume_abc_123"
        )
        val setup = payload.getJSONObject("setup")
        assertEquals(ALADWebSocketManager.DEFAULT_MODEL, setup.getString("model"))

        val genCfg = setup.getJSONObject("generationConfig")
        assertTrue(genCfg.has("speechConfig"))
        assertEquals(
            "Kore",
            genCfg.getJSONObject("speechConfig")
                .getJSONObject("voiceConfig")
                .getJSONObject("prebuiltVoiceConfig")
                .getString("voiceName")
        )
        assertTrue(genCfg.has("translationConfig"))
        assertEquals("zh-CN", genCfg.getJSONObject("translationConfig").getString("targetLanguageCode"))

        val sysPrompt = setup.getJSONObject("systemInstruction")
            .getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue(sysPrompt.contains("Simplified Chinese"))
        assertTrue(sysPrompt.contains("Keep API names in English."))

        assertEquals("resume_abc_123", setup.getJSONObject("sessionResumption").getString("handle"))
    }

    @Test
    fun genericLiveModelOmitsTranslationConfigAndUsesSystemInstruction() {
        val payload = ALADWebSocketManager.buildSetupPayload(
            modelName = ALADWebSocketManager.GENERIC_LIVE_MODEL,
            sourceLang = "en",
            targetLang = "zh",
            voicePersona = "Puck",
            targetDialect = "zh-HK",
            customPrompt = "",
            resumptionHandle = null
        )
        val setup = payload.getJSONObject("setup")
        val genCfg = setup.getJSONObject("generationConfig")
        assertFalse(genCfg.has("translationConfig"))

        val sysPrompt = setup.getJSONObject("systemInstruction")
            .getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue(sysPrompt.contains("simultaneous live audio interpreter"))
        assertTrue(sysPrompt.contains("Cantonese"))
        assertTrue(setup.getJSONObject("sessionResumption").isNull("handle"))
    }

    @Test
    fun autoVoiceOmitsSpeechConfigForVoicePreservation() {
        val payload = ALADWebSocketManager.buildSetupPayload(
            modelName = ALADWebSocketManager.DEFAULT_MODEL,
            sourceLang = "auto",
            targetLang = "zh",
            voicePersona = "AUTO",
            targetDialect = "",
            customPrompt = "",
            resumptionHandle = null
        )
        val genCfg = payload.getJSONObject("setup").getJSONObject("generationConfig")
        assertFalse(genCfg.has("speechConfig"))
        assertTrue(genCfg.has("translationConfig"))
    }

    @Test
    fun audioBackpressureDropsOnlyAboveThreshold() {
        val threshold = ALADWebSocketManager.MAX_PENDING_SEND_BYTES
        assertFalse(ALADWebSocketManager.shouldDropAudioForBackpressure(0L))
        assertFalse(ALADWebSocketManager.shouldDropAudioForBackpressure(threshold))
        assertTrue(ALADWebSocketManager.shouldDropAudioForBackpressure(threshold + 1L))
    }
}
