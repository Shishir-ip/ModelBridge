package com.shishir.modelbridge

import com.shishir.modelbridge.core.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class V16Test {

    private fun key(provider: String, model: String, caps: String = "") =
        ApiKeyEntry(providerId = provider, modelCode = model, caps = caps, apiKey = "k")

    @Test
    fun capabilityDetection() {
        assertTrue(Routing.can(key("gemini", "gemini-2.0-flash"), Need.VISION))
        assertFalse(Routing.can(key("groq", "llama-3.3-70b-versatile"), Need.VISION))
        assertTrue(Routing.can(key("groq", "llama-3.2-11b-vision-preview"), Need.VISION))
        assertTrue(Routing.can(key("gemini", "gemini-2.5-flash-image"), Need.IMAGE))
        assertFalse(Routing.can(key("gemini", "gemini-2.0-flash"), Need.IMAGE))
        assertTrue(Routing.can(key("openai", "text-embedding-3-small"), Need.EMBED))
        assertFalse(Routing.can(key("openai", "text-embedding-3-small"), Need.CHAT))
        assertTrue(Routing.can(key("groq", "llama-3.3-70b-versatile", caps = "vision"), Need.VISION))
    }

    @Test
    fun needInference() {
        val chat = buildJsonObject { put("messages", kotlinx.serialization.json.JsonArray(emptyList())) }
        assertEquals(Need.CHAT, BridgeEngine.inferNeed(chat))
        val vision = Json.parseToJsonElement("""{"messages":[{"role":"user","content":[{"type":"image_url","image_url":{"url":"data:x"}}]}]}""").let { it as kotlinx.serialization.json.JsonObject }
        assertEquals(Need.VISION, BridgeEngine.inferNeed(vision))
        val embed = buildJsonObject { put("input", "hello") }
        assertEquals(Need.EMBED, BridgeEngine.inferNeed(embed))
    }

    @Test
    fun quotaHeaderParsing() {
        val now = System.currentTimeMillis()
        val (rem, reset) = Routing.quotaFromHeaders(mapOf("x-ratelimit-remaining-requests" to "0", "x-ratelimit-reset-requests" to "2s"))!!
        assertEquals(0L, rem)
        assertTrue(reset in (now + 1000)..(now + 4000))
        assertNull(Routing.quotaFromHeaders(mapOf("content-type" to "json")))
        val epoch = Routing.parseReset("1700000000")!!
        assertEquals(1700000000000L, epoch)
        val ms = Routing.parseReset("250ms")!!
        assertTrue(ms in (now + 100)..(now + 1000))
        assertTrue(Routing.quotaExhausted(key("groq", "m").copy(quotaRemaining = 0, quotaResetAt = now + 5000), now))
        assertFalse(Routing.quotaExhausted(key("groq", "m").copy(quotaRemaining = 0, quotaResetAt = now - 1), now))
    }

    @Test
    fun allowlistMatching() {
        assertTrue(Routing.allowed("192.168.1.50", ""))
        assertTrue(Routing.allowed("192.168.1.50", "192.168.1.0/24"))
        assertFalse(Routing.allowed("192.168.2.50", "192.168.1.0/24"))
        assertTrue(Routing.allowed("10.0.0.9", "192.168.1.0/24, 10.0.0.9"))
        assertFalse(Routing.allowed("10.0.0.9", "192.168.1.0/24"))
        assertFalse(Routing.allowed("", "192.168.1.0/24"))
    }

    @Test
    fun concurrencyGateLimitsParallelism() {
        val gate = Routing.gate("test-key", 2)
        gate.acquire()
        gate.acquire()
        assertFalse(gate.tryAcquire())
        gate.release()
        assertTrue(gate.tryAcquire())
        gate.release(); gate.release()
    }

    @Test
    fun backupRoundTrip() {
        val json = """{"keys":[{"id":"a","apiKey":"secret"}]}"""
        val blob = BackupCrypto.encrypt(json, "pass phrase 123")
        assertTrue(blob.startsWith("MBBK1:"))
        assertEquals(json, BackupCrypto.decrypt(blob, "pass phrase 123"))
        try {
            BackupCrypto.decrypt(blob, "wrong")
            fail("wrong passphrase must fail")
        } catch (e: Exception) { /* expected */ }
    }

    @Test
    fun csvQuoting() {
        val out = String(DocsX.csv(listOf(listOf("a", "b,c", "d\"e"), listOf("1", "2", "3"))))
        assertEquals("a,\"b,c\",\"d\"\"e\"\r\n1,2,3", out)
    }

    @Test
    fun xlsxStructure() {
        val bytes = DocsX.xlsx(listOf("Data" to listOf(listOf("name", "value"), listOf("x", "42"))))
        val names = mutableSetOf<String>()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) { names.add(e.name); e = z.nextEntry }
        }
        assertTrue(names.contains("[Content_Types].xml"))
        assertTrue(names.contains("xl/workbook.xml"))
        assertTrue(names.contains("xl/worksheets/sheet1.xml"))
        assertTrue(names.contains("xl/styles.xml"))
        val sheet = String(bytes.let {
            java.util.zip.ZipInputStream(it.inputStream()).use { z ->
                var e = z.nextEntry
                while (e != null && e.name != "xl/worksheets/sheet1.xml") e = z.nextEntry
                z.readBytes()
            }
        })
        assertTrue(sheet.contains("<v>42.0</v>") || sheet.contains("<v>42</v>"))
        assertTrue(sheet.contains("inlineStr"))
        assertEquals("AA", DocsX.colName(26))
        assertEquals("A", DocsX.colName(0))
    }

    @Test
    fun epubStructure() {
        val bytes = DocsX.epub("Test Book", "Author", listOf("One" to "# Hello\nWorld **bold**"))
        val names = mutableSetOf<String>()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) { names.add(e.name); e = z.nextEntry }
        }
        assertTrue(names.contains("mimetype"))
        assertTrue(names.contains("META-INF/container.xml"))
        assertTrue(names.contains("OEBPS/content.opf"))
        assertTrue(names.contains("OEBPS/nav.xhtml"))
        assertTrue(names.contains("OEBPS/ch1.xhtml"))
    }

    @Test
    fun diffAndSummary() {
        val d = Diff.lines("a\nb\nc", "a\nx\nc")
        assertEquals(listOf("same", "del", "add", "same"), d.map { it.kind })
        assertEquals(1 to 1, Diff.summary(d))
    }

    @Test
    fun checkpointSnapshotRestore() {
        val root = createTempDir("mb-cp")
        File(root, "a.txt").writeText("v1")
        val id = Checkpoints.snapshot(root, "write")
        File(root, "a.txt").writeText("v2")
        val cp = Checkpoints.list(root).first { it.name.removeSuffix(".zip") == id }
        Checkpoints.restore(root, cp)
        assertEquals("v1", File(root, "a.txt").readText())
        root.deleteRecursively()
    }

    @Test
    fun compactionKeepsHeadAndTail() {
        val history = mutableListOf(buildJsonObject { put("role", "system"); put("content", "sys") })
        repeat(30) { i ->
            history.add(buildJsonObject { put("role", "tool"); put("content", "x".repeat(5000) + i) })
        }
        history.add(buildJsonObject { put("role", "user"); put("content", "latest") })
        val compacted = AgentEngine.compact(history, budgetChars = 50_000, keepRecent = 5)
        assertEquals(history.size, compacted.size)
        assertEquals("sys", compacted.first()["content"]!!.jsonPrimitive.content)
        assertTrue(compacted[1]["content"].toString().contains("[compacted]"))
        assertEquals("\"latest\"", compacted.last()["content"].toString())
        // small history untouched
        val small = history.take(4)
        assertEquals(small, AgentEngine.compact(small))
    }

    @Test
    fun ideSnippetsCoverMajorTools() {
        val s = Qr.snippets("http://x:8080/v1", "mb-key", "mb-coder")
        assertTrue(s.size >= 5)
        assertTrue(s.any { it.ide.contains("Continue") })
        assertTrue(s.any { it.ide.contains("Cursor") })
        assertTrue(s.any { it.ide.contains("Claude Code") })
        assertTrue(s.all { it.json.contains("mb-key") })
    }

    @Test
    fun analyticsAggregation() {
        val k = ApiKeyEntry(id = "k1", label = "My key", providerId = "groq", successCount = 3, failCount = 1)
        val state = PersistedState(
            keys = listOf(k), totalRequests = 4, totalFailovers = 1,
            logs = listOf(
                LogEntry(type = LogType.SUCCESS, keyLabel = "My key", latencyMs = 100, tokensIn = 10, tokensOut = 20),
                LogEntry(type = LogType.SWITCH, keyLabel = "My key"),
                LogEntry(type = LogType.ERROR, keyLabel = "My key", latencyMs = 300)
            )
        )
        val stats = Analytics.perKey(state)
        assertEquals(1, stats.size)
        assertEquals(4L, stats[0].requests)
        assertEquals(0.75, stats[0].successRate, 0.001)
        assertEquals(200L, stats[0].avgLatencyMs)
        assertEquals(30L, stats[0].tokensIn + stats[0].tokensOut)
        assertEquals(7, Analytics.perDay(state).size)
    }

    @Test
    fun scopedTokenResolution() {
        val sk = ScopedKey(label = "free", token = "mb-scoped", profileIds = listOf("p1"))
        val settings = AppSettings(scopedKeys = listOf(sk))
        assertEquals(sk, Routing.resolveToken("mb-scoped", settings))
        assertNull(Routing.resolveToken("mb-other", settings))
    }
}