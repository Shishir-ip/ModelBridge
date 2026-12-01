package com.shishir.modelbridge

import com.shishir.modelbridge.core.VoiceTyper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice typing (OmniScribe-style endpoint transcription) helpers. */
class VoiceTyperTest {

    @Test
    fun visualizerLevelMatchesOmniScribeNormalization() {
        assertEquals(0f, VoiceTyper.levelFromAmplitude(0), 0.0001f)
        // rms/32768 * 14
        assertEquals(0.5f, VoiceTyper.levelFromAmplitude(1170), 0.01f)
        assertEquals(1f, VoiceTyper.levelFromAmplitude(32767), 0.0001f)
        assertTrue(VoiceTyper.levelFromAmplitude(2000) in 0f..1f)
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