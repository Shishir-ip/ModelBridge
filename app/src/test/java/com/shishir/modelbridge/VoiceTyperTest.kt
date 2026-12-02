package com.shishir.modelbridge

import com.shishir.modelbridge.core.VoiceTyper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice typing (OmniScribe-style endpoint transcription) helpers. */
class VoiceTyperTest {

    @Test
    fun visualizerLevelIsDbScaledAndMonotonic() {
        assertEquals(0f, VoiceTyper.levelFromAmplitude(0), 0.0001f)
        assertEquals(0f, VoiceTyper.levelFromAmplitude(-5), 0.0001f)
        // -50 dB floor → 0, full scale → ~1
        assertEquals(0f, VoiceTyper.levelFromAmplitude(104), 0.02f)   // ~ -50 dB
        assertEquals(1f, VoiceTyper.levelFromAmplitude(32767), 0.001f)
        // normal speech (~3000) must NOT saturate — bars stay dynamic
        val speech = VoiceTyper.levelFromAmplitude(3000)
        assertTrue(speech in 0.4f..0.8f)
        // monotonic across the range
        var prev = -1f
        for (amp in intArrayOf(0, 200, 1000, 3000, 8000, 16000, 32767)) {
            val v = VoiceTyper.levelFromAmplitude(amp)
            assertTrue(v in 0f..1f)
            assertTrue(v >= prev)
            prev = v
        }
    }

    @Test
    fun whisperModelPerProvider() {
        assertEquals("whisper-large-v3-turbo", VoiceTyper.whisperModelFor("groq"))
        assertEquals("whisper-1", VoiceTyper.whisperModelFor("openai"))
        assertEquals("voxtral-mini-latest", VoiceTyper.whisperModelFor("mistral"))
        assertEquals("whisper-1", VoiceTyper.whisperModelFor("custom"))
    }

    @Test
    fun whisperProvidersAreOpenAiCompatible() {
        assertEquals(setOf("groq", "openai", "mistral", "custom"), VoiceTyper.WHISPER_PROVIDERS)
    }
}