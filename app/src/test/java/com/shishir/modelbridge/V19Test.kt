package com.shishir.modelbridge

import com.shishir.modelbridge.core.ApiKeyEntry
import com.shishir.modelbridge.core.AgentTools
import com.shishir.modelbridge.core.LocalAgent
import com.shishir.modelbridge.core.Updater
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/**
 * v1.9.0 regression tests: gated local-agent shim (JSON protocol parsing,
 * history conversion, gating rule) and the update-checker fallback parsing.
 */
class V19Test {

    private fun key(id: String, provider: String) =
        ApiKeyEntry(id = id, label = id, providerId = provider, apiKey = "k", modelCode = "m", enabled = true)

    // ---------------- gating rule ----------------

    @Test fun `manual local selection uses only that model`() {
        val local = listOf(key("local-qwen2_5-1_5b", "local"))
        val sel = LocalAgent.choose("key", "local-qwen2_5-1_5b", listOf(key("g1", "gemini")), local, online = true)
        assertTrue(sel is LocalAgent.Selection.Use)
        sel as LocalAgent.Selection.Use
        assertTrue(sel.local)
        assertEquals(1, sel.candidates.size)
        assertEquals("local-qwen2_5-1_5b", sel.candidates[0].id)
    }

    @Test fun `manual local selection of missing model errors clearly`() {
        val sel = LocalAgent.choose("key", "local-nope", emptyList(), emptyList(), online = true)
        assertTrue(sel is LocalAgent.Selection.Error)
    }

    @Test fun `offline auto falls back to local`() {
        val local = listOf(key("local-smollm", "local"))
        val sel = LocalAgent.choose("auto", "", emptyList(), local, online = false)
        assertTrue(sel is LocalAgent.Selection.Use)
        assertTrue((sel as LocalAgent.Selection.Use).local)
        assertTrue(sel.notice.contains("offline", ignoreCase = true) || sel.notice.contains("No internet"))
    }

    @Test fun `online with cloud keys never uses local`() {
        val cloud = listOf(key("g1", "gemini"))
        val local = listOf(key("local-smollm", "local"))
        val sel = LocalAgent.choose("auto", "", cloud, local, online = true)
        sel as LocalAgent.Selection.Use
        assertFalse(sel.local)
        assertEquals(cloud, sel.candidates)
    }

    @Test fun `offline without local model errors with guidance`() {
        val sel = LocalAgent.choose("auto", "", emptyList(), emptyList(), online = false)
        assertTrue(sel is LocalAgent.Selection.Error)
        assertTrue((sel as LocalAgent.Selection.Error).message.contains("On-device models"))
    }

    @Test fun `online without cloud keys does not silently use local`() {
        val local = listOf(key("local-smollm", "local"))
        val sel = LocalAgent.choose("auto", "", emptyList(), local, online = true)
        assertTrue(sel is LocalAgent.Selection.Error)
    }

    @Test fun `manual cloud key selection works`() {
        val cloud = listOf(key("g1", "gemini"))
        val sel = LocalAgent.choose("key", "g1", cloud, emptyList(), online = true)
        sel as LocalAgent.Selection.Use
        assertFalse(sel.local)
        assertEquals("g1", sel.candidates[0].id)
    }

    // ---------------- JSON action parsing ----------------

    private val allowed = setOf("write_file", "read_file", "set_plan", "make_pdf", "web_search")

    @Test fun `canonical tool call parses`() {
        val a = LocalAgent.parseAction("""{"tool":"write_file","args":{"path":"a.txt","content":"hi"}}""", allowed)
        assertTrue(a is LocalAgent.Action.Tool)
        a as LocalAgent.Action.Tool
        assertEquals("write_file", a.name)
        assertEquals("a.txt", a.args["path"]?.jsonPrimitive?.content)
    }

    @Test fun `fenced json parses`() {
        val a = LocalAgent.parseAction("```json\n{\"tool\":\"read_file\",\"args\":{\"path\":\"a.txt\"}}\n```", allowed)
        assertTrue(a is LocalAgent.Action.Tool)
    }

    @Test fun `prose-wrapped json parses`() {
        val a = LocalAgent.parseAction("Sure! I will write the file now.\n{\"tool\":\"write_file\",\"args\":{\"path\":\"x\",\"content\":\"y\"}}\nHope that helps!", allowed)
        assertTrue(a is LocalAgent.Action.Tool)
    }

    @Test fun `literal newlines inside content are repaired`() {
        val raw = "{\"tool\":\"write_file\",\"args\":{\"path\":\"a.txt\",\"content\":\"line1\nline2\nline3\"}}"
        val a = LocalAgent.parseAction(raw, allowed)
        assertTrue(a is LocalAgent.Action.Tool)
        a as LocalAgent.Action.Tool
        assertEquals("line1\nline2\nline3", a.args["content"]?.jsonPrimitive?.content)
    }

    @Test fun `trailing commas are repaired`() {
        val a = LocalAgent.parseAction("""{"tool":"read_file","args":{"path":"a.txt",},}""", allowed)
        assertTrue(a is LocalAgent.Action.Tool)
    }

    @Test fun `reply form parses`() {
        val a = LocalAgent.parseAction("""{"reply":"Done — created a.txt in the workspace."}""", allowed)
        assertTrue(a is LocalAgent.Action.Reply)
        assertTrue((a as LocalAgent.Action.Reply).text.contains("a.txt"))
    }

    @Test fun `openai-style name arguments variant parses`() {
        val a = LocalAgent.parseAction("""{"name":"read_file","arguments":{"path":"a.txt"}}""", allowed)
        assertTrue(a is LocalAgent.Action.Tool)
        assertEquals("read_file", (a as LocalAgent.Action.Tool).name)
    }

    @Test fun `args given as a JSON string parse`() {
        val a = LocalAgent.parseAction("""{"tool":"read_file","args":"{\"path\":\"a.txt\"}"}""", allowed)
        assertTrue(a is LocalAgent.Action.Tool)
        assertEquals("a.txt", (a as LocalAgent.Action.Tool).args["path"]?.jsonPrimitive?.content)
    }

    @Test fun `unknown tool is rejected`() {
        assertNull(LocalAgent.parseAction("""{"tool":"hack_the_planet","args":{}}""", allowed))
    }

    @Test fun `plain prose is rejected`() {
        assertNull(LocalAgent.parseAction("I think I should write a file called a.txt", allowed))
    }

    @Test fun `empty output is rejected`() {
        assertNull(LocalAgent.parseAction("", allowed))
        assertNull(LocalAgent.parseAction("   \n  ", allowed))
    }

    @Test fun `first of multiple objects wins`() {
        val a = LocalAgent.parseAction("""{"tool":"read_file","args":{"path":"a"}} {"tool":"write_file","args":{}}""", allowed)
        assertEquals("read_file", (a as LocalAgent.Action.Tool).name)
    }

    // ---------------- history conversion ----------------

    @Test fun `tool calls and results become readable turns`() {
        val msgs = listOf(
            buildJsonObject { put("role", "system"); put("content", "huge cloud system prompt") },
            buildJsonObject { put("role", "user"); put("content", "make a file") },
            buildJsonObject {
                put("role", "assistant"); put("content", JsonNull)
                putJsonArray("tool_calls") {
                    addJsonObject {
                        put("id", "c1"); put("type", "function")
                        putJsonObject("function") {
                            put("name", "write_file")
                            put("arguments", """{"path":"a.txt","content":"${"x".repeat(500)}"}""")
                        }
                    }
                }
            },
            buildJsonObject { put("role", "tool"); put("tool_call_id", "c1"); put("content", "Wrote a.txt (500 bytes)") }
        )
        val out = LocalAgent.convertHistory(msgs)
        assertEquals(3, out.size)                       // system dropped
        assertEquals("user", out[0].first)
        assertEquals("assistant", out[1].first)
        assertTrue(out[1].second.contains("write_file"))
        assertTrue(out[1].second.contains("already applied"))   // big content summarized
        assertFalse(out[1].second.contains("x".repeat(100)))
        assertEquals("user", out[2].first)              // tool result as user turn
        assertTrue(out[2].second.startsWith("[TOOL RESULT]"))
    }

    @Test fun `long tool results are capped`() {
        val msgs = listOf(buildJsonObject { put("role", "tool"); put("content", "y".repeat(5000)) })
        val out = LocalAgent.convertHistory(msgs)
        assertTrue(out[0].second.length < 520)
        assertTrue(out[0].second.contains("[truncated]"))
    }

    @Test fun `hasToolResults detects executed tools for the pushback guard`() {
        assertFalse(LocalAgent.hasToolResults(listOf(buildJsonObject { put("role", "user"); put("content", "hi") })))
        assertTrue(LocalAgent.hasToolResults(listOf(buildJsonObject { put("role", "tool"); put("content", "ok") })))
        assertTrue(LocalAgent.PUSHBACK_PROMPT.contains("tool has been called"))
        assertTrue(LocalAgent.PUSHBACK_PROMPT.contains("write_file"))
    }

    @Test fun `loop guard detects repeated identical failures`() {
        fun call(id: String, name: String) = buildJsonObject {
            put("role", "assistant"); put("content", JsonNull)
            putJsonArray("tool_calls") {
                addJsonObject {
                    put("id", id); put("type", "function")
                    putJsonObject("function") { put("name", name); put("arguments", "{}") }
                }
            }
        }
        fun res(id: String, err: Boolean) = buildJsonObject {
            put("role", "tool"); put("tool_call_id", id); put("content", if (err) "Error: no token" else "OK")
        }
        val msgs = listOf(
            call("1", "github_build"), res("1", true),
            call("2", "github_build"), res("2", true),
            call("3", "github_build"), res("3", true)
        )
        val loop = LocalAgent.loopInfo(msgs)
        assertNotNull(loop)
        assertEquals("github_build", loop!!.name)
        assertEquals(3, loop.count)
        assertTrue(LocalAgent.loopCorrection(loop).contains("Do NOT call github_build"))
        // mixed successful calls break the streak
        val mixed = listOf(
            call("1", "github_build"), res("1", true),
            call("2", "write_file"), res("2", false),
            call("3", "github_build"), res("3", true)
        )
        assertNull(LocalAgent.loopInfo(mixed))
    }

    @Test fun `project memory is extracted from the cloud system prompt`() {
        val msgs = listOf(buildJsonObject {
            put("role", "system")
            put("content", "You are ModelBridge Agent…\n\nPROJECT MEMORY (AGENTS.md — follow these conventions):\nUse Kotlin, 4-space indent.")
        })
        val mem = LocalAgent.memoryFrom(msgs)
        assertTrue(mem.contains("Use Kotlin"))
    }

    // ---------------- tool allow-list + prompt ----------------

    @Test fun `offline strips network tools`() {
        val requested = LocalAgent.CATALOG.map { it.name }.toSet()
        val online = LocalAgent.allowedTools(requested, true)
        val offline = LocalAgent.allowedTools(requested, false)
        assertTrue(online.containsAll(LocalAgent.NET_TOOLS))
        assertTrue(offline.intersect(LocalAgent.NET_TOOLS).isEmpty())
        assertTrue(offline.contains("write_file"))
    }

    @Test fun `system prompt states the protocol and offline rule`() {
        val p = LocalAgent.systemPrompt(setOf("write_file", "web_search"), online = false, memory = "")
        assertTrue(p.contains("{\"tool\""))
        assertTrue(p.contains("{\"reply\""))
        assertTrue(p.contains("OFFLINE"))
        assertFalse(p.contains("web_search("))   // net tool not listed when offline
        val online = LocalAgent.systemPrompt(setOf("write_file", "web_search"), online = true, memory = "")
        assertTrue(online.contains("web_search("))
    }

    // ---------------- update checker ----------------

    @Test fun `version comparison`() {
        assertTrue(Updater.isNewer("1.9.0", "1.8.0"))
        assertTrue(Updater.isNewer("1.10.0", "1.9.9"))
        assertTrue(Updater.isNewer("2.0", "1.9.9"))
        assertFalse(Updater.isNewer("1.8.0", "1.8.0"))
        assertFalse(Updater.isNewer("1.7.3", "1.8.0"))
    }

    @Test fun `atom feed parses newest release`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Release notes from ModelBridge</title>
              <entry>
                <id>tag:github.com,2008:Repository/123/v1.9.0</id>
                <link rel="alternate" type="text/html" href="https://github.com/Shishir-ip/ModelBridge/releases/tag/v1.9.0"/>
                <title>ModelBridge v1.9.0 — local agent mode &amp; update fix</title>
                <updated>2026-12-09T00:00:00Z</updated>
                <content type="html">&lt;p&gt;Local agent mode &amp;amp; update fix&lt;/p&gt;&lt;ul&gt;&lt;li&gt;item&lt;/li&gt;&lt;/ul&gt;</content>
              </entry>
              <entry><title>older release</title><link href="https://github.com/Shishir-ip/ModelBridge/releases/tag/v1.8.0"/><content>old</content></entry>
            </feed>
        """.trimIndent()
        val rel = Updater.parseAtom(xml)
        assertNotNull(rel)
        assertEquals("v1.9.0", rel!!.tag)
        assertEquals("https://github.com/Shishir-ip/ModelBridge/releases/tag/v1.9.0", rel.url)
        val text = Updater.stripHtml(rel.changelogHtml)
        assertTrue(text.contains("Local agent mode & update fix"))
        assertTrue(text.contains("item"))
    }

    @Test fun `asset html yields apk link`() {
        val html = """<ul><li><a href="/Shishir-ip/ModelBridge/releases/download/v1.9.0/ModelBridge-v1.9.0.apk" rel="nofollow">apk</a></li></ul>"""
        assertEquals(
            "/Shishir-ip/ModelBridge/releases/download/v1.9.0/ModelBridge-v1.9.0.apk",
            Updater.parseAssetHtml(html)
        )
        assertNull(Updater.parseAssetHtml("<ul><li>no assets</li></ul>"))
    }

    @Test fun `xml entities unescape amp last`() {
        assertEquals("a<b>&\"'", Updater.xmlUnescape("a&lt;b&gt;&amp;&quot;&#39;"))
    }

    // ---------------- tolerant tool arguments (small-model aliases) ----------------

    @Test fun `write_file accepts filename and text aliases`() {
        val root = kotlin.io.path.createTempDirectory("mb-alias").toFile()
        try {
            val args = buildJsonObject { put("filename", "notes.txt"); put("text", "Hello from local model") }
            val res = AgentTools.execute("write_file", args, root)
            assertFalse(res.startsWith("Error"))
            assertEquals("Hello from local model", java.io.File(root, "notes.txt").readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun `pathOf prefers path then falls back to aliases`() {
        assertEquals("a.txt", AgentTools.pathOf(buildJsonObject { put("path", "a.txt"); put("filename", "b.txt") }))
        assertEquals("b.txt", AgentTools.pathOf(buildJsonObject { put("filename", "b.txt") }))
        assertEquals("c.txt", AgentTools.pathOf(buildJsonObject { put("file", "c.txt") }))
        assertEquals("", AgentTools.pathOf(buildJsonObject { }))
    }
}
