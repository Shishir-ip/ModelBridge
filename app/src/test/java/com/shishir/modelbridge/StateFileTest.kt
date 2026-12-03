package com.shishir.modelbridge

import com.shishir.modelbridge.core.ApiKeyEntry
import com.shishir.modelbridge.core.ChatAttachment
import com.shishir.modelbridge.core.ChatMessage
import com.shishir.modelbridge.core.ChatSession
import com.shishir.modelbridge.core.LogEntry
import com.shishir.modelbridge.core.PersistedState
import com.shishir.modelbridge.core.StateFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Regression tests for the data-loss bug: a state file that failed to decode was
 * silently replaced by an empty state on the next save, wiping keys/token/chats.
 */
class StateFileTest {

    private fun tmpDir(): File = Files.createTempDirectory("mb-state").toFile()

    @Test
    fun oldFormatJsonStillDecodes() {
        // Shape written by v1.0.0 — none of the chat/agent fields exist yet.
        val old = """
            {"keys":[{"id":"k1","label":"Gemini","providerId":"gemini","apiKey":"AIza-test",
                      "modelCode":"","customBaseUrl":"","customProtocol":"OPENAI","enabled":true,
                      "successCount":3,"failCount":0,"lastUsed":1700000000000,"cooldownUntil":0,"cooldownReason":""}],
             "profiles":[],
             "settings":{"theme":"dark","port":8081,"localApiKey":"mb-abc","rateLimitCooldownSec":60,
                         "authErrorCooldownSec":600,"serverErrorCooldownSec":30,"requestTimeoutSec":120,
                         "haptics":true,"autoStartServer":false,"defaultProfileId":""},
             "logs":[{"time":1700000000000,"type":"SUCCESS","keyLabel":"Gemini","provider":"Google Gemini (AI Studio)",
                      "model":"gemini-2.0-flash","message":"ok","latencyMs":120}],
             "totalRequests":3,"totalFailovers":1,"serverRunning":true}
        """.trimIndent()
        val dir = tmpDir()
        File(dir, StateFile.MAIN).writeText(old)
        val result = StateFile.load(dir)
        assertEquals("", result.notice)
        assertEquals(1, result.state.keys.size)
        assertEquals("AIza-test", result.state.keys[0].apiKey)
        assertEquals("dark", result.state.settings.theme)
        assertEquals(8081, result.state.settings.port)
        assertEquals(3, result.state.totalRequests)
        assertTrue(result.state.chatSessions.isEmpty())
        assertTrue(result.state.agentSessions.isEmpty())
    }

    @Test
    fun corruptMainRestoresBackupAndPreservesCorruptFile() {
        val dir = tmpDir()
        val good = PersistedState(keys = listOf(ApiKeyEntry(id = "k1", apiKey = "secret")))
        StateFile.save(dir, good)                                   // main = good
        StateFile.save(dir, good)                                   // rotate: bak = good
        File(dir, StateFile.MAIN).writeText("{ this is not json")   // simulate corruption
        val result = StateFile.load(dir)
        assertEquals(1, result.state.keys.size)
        assertEquals("secret", result.state.keys[0].apiKey)
        assertTrue(result.notice.isNotEmpty())
        assertTrue(File(dir, StateFile.CORRUPT).exists())
        // main must now hold the restored (valid) content again
        val reloaded = StateFile.load(dir)
        assertEquals("secret", reloaded.state.keys[0].apiKey)
        assertEquals("", reloaded.notice)
    }

    @Test
    fun corruptMainWithoutBackupNeverDeletesTheOriginal() {
        val dir = tmpDir()
        File(dir, StateFile.MAIN).writeText("garbage-not-json")
        val result = StateFile.load(dir)
        assertTrue(result.state.keys.isEmpty())
        assertTrue(result.notice.isNotEmpty())
        assertTrue(File(dir, StateFile.CORRUPT).exists())
        assertEquals("garbage-not-json", File(dir, StateFile.CORRUPT).readText())
    }

    @Test
    fun saveRotatesPreviousVersionIntoBackup() {
        val dir = tmpDir()
        val first = PersistedState(keys = listOf(ApiKeyEntry(id = "k1", apiKey = "first")))
        val second = PersistedState(keys = listOf(ApiKeyEntry(id = "k2", apiKey = "second")))
        StateFile.save(dir, first)
        StateFile.save(dir, second)
        assertEquals("second", StateFile.load(dir).state.keys[0].apiKey)
        val bak = StateFile.json.decodeFromString(PersistedState.serializer(), File(dir, StateFile.BAK).readText())
        assertEquals("first", bak.keys[0].apiKey)
    }

    @Test
    fun missingMainFallsBackToBackup() {
        val dir = tmpDir()
        val good = PersistedState(keys = listOf(ApiKeyEntry(id = "k1", apiKey = "secret")))
        StateFile.save(dir, good)
        StateFile.save(dir, good)            // rotate: bak = good
        File(dir, StateFile.MAIN).delete()   // e.g. process killed between renames
        val result = StateFile.load(dir)
        assertEquals("secret", result.state.keys[0].apiKey)
        assertTrue(result.notice.isNotEmpty())
        assertTrue(File(dir, StateFile.MAIN).exists())
    }

    @Test
    fun nullsCoerceToDefaultsInsteadOfFailing() {
        val dir = tmpDir()
        File(dir, StateFile.MAIN).writeText(
            """{"keys":[{"id":"k1","label":null,"apiKey":"abc"}],"settings":{"theme":null}}"""
        )
        val result = StateFile.load(dir)
        assertEquals("", result.notice)
        assertEquals("", result.state.keys[0].label)
        assertEquals("auto", result.state.settings.theme)
    }

    @Test
    fun logEntryWithoutTypeStillDecodes() {
        val dir = tmpDir()
        File(dir, StateFile.MAIN).writeText("""{"logs":[{"time":1,"message":"hello"}]}""")
        val result = StateFile.load(dir)
        assertEquals("", result.notice)
        assertEquals(1, result.state.logs.size)
    }

    @Test
    fun roundTripPreservesEverything() {
        val dir = tmpDir()
        val state = PersistedState(
            keys = listOf(ApiKeyEntry(id = "k1", apiKey = "secret", modelCode = "m")),
            logs = listOf(LogEntry(message = "hi")),
            chatSessions = listOf(
                ChatSession(id = "s1", messages = listOf(
                    ChatMessage(role = "user", content = "look", attachments = listOf(
                        ChatAttachment(name = "a.jpg", mimeType = "image/jpeg", isImage = true, filePath = "/data/x/a.bin")
                    ))
                ))
            ),
            totalRequests = 42
        )
        StateFile.save(dir, state)
        val loaded = StateFile.load(dir).state
        assertEquals(state.keys, loaded.keys)
        assertEquals(42, loaded.totalRequests)
        assertEquals("/data/x/a.bin", loaded.chatSessions[0].messages[0].attachments[0].filePath)
        assertEquals("", loaded.chatSessions[0].messages[0].attachments[0].data)
    }

    @Test
    fun freshDirLoadsWithoutNotice() {
        val result = StateFile.load(tmpDir())
        assertTrue(result.state.keys.isEmpty())
        assertEquals("", result.notice)
        assertNotNull(result.state.settings.localApiKey)
    }
}