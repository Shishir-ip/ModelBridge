package com.shishir.modelbridge

import com.shishir.modelbridge.core.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipInputStream

class AgentTest {

    // ---- DocGen parsing ----

    @Test fun docBlocks() {
        val blocks = DocGen.parse("""
            # Title
            Some **bold** paragraph.
            - first
            - second
            1. one
            2. two
            ```
            code line
            ```
            ---
        """.trimIndent())
        assertTrue(blocks[0] is DocGen.Block.Heading)
        assertEquals(1, (blocks[0] as DocGen.Block.Heading).level)
        assertTrue(blocks[1] is DocGen.Block.Para)
        assertTrue(blocks[2] is DocGen.Block.Bullet)
        val ordered = blocks.filterIsInstance<DocGen.Block.Bullet>().filter { it.ordered }
        assertEquals(listOf(1, 2), ordered.map { it.number })
        assertTrue(blocks.any { it is DocGen.Block.Code })
        assertTrue(blocks.any { it is DocGen.Block.Rule })
    }

    @Test fun inlineRuns() {
        val runs = DocGen.runs("a **b** c *d* e `f`")
        assertEquals("a ", runs[0].text)
        assertTrue(runs[1].bold); assertEquals("b", runs[1].text)
        assertTrue(runs[3].italic)
        assertTrue(runs[5].mono)
        assertEquals("f", runs[5].text)
        assertEquals("plain", DocGen.plain("**plain**"))
    }

    @Test fun docxIsValidZipWithRequiredParts() {
        val bytes = DocGen.docx("Test Paper", "# Heading\nHello <world> & \"friends\"\n- item")
        val entries = mutableMapOf<String, String>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            var e = zip.nextEntry
            while (e != null) { entries[e.name] = zip.readBytes().toString(Charsets.UTF_8); e = zip.nextEntry }
        }
        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("_rels/.rels"))
        assertTrue(entries.containsKey("word/document.xml"))
        assertTrue(entries.containsKey("word/styles.xml"))
        val doc = entries["word/document.xml"]!!
        assertTrue(doc.contains("Test Paper"))
        assertTrue(doc.contains("&lt;world&gt;"))   // XML escaped
        assertTrue(doc.contains("&amp;"))
        assertTrue(doc.contains("Heading1"))
        assertTrue(doc.contains("•"))
    }

    // ---- file tools ----

    @Test fun editExactMatch() {
        val src = "fun a() {}\nfun b() {}"
        assertEquals("fun a() { x }\nfun b() {}", AgentTools.applyEdit(src, "fun a() {}", "fun a() { x }", false))
        assertThrows(IllegalArgumentException::class.java) { AgentTools.applyEdit(src, "missing", "x", false) }
        assertThrows(IllegalArgumentException::class.java) { AgentTools.applyEdit("aa aa", "aa", "b", false) }
        assertEquals("b b", AgentTools.applyEdit("aa aa", "aa", "b", true))
    }

    @Test fun pathSafetyAndRoundtrip() {
        val root = createTempDir("mb-agent-test")
        try {
            assertThrows(IllegalArgumentException::class.java) { AgentTools.resolve(root, "../escape.txt") }
            assertThrows(IllegalArgumentException::class.java) { AgentTools.resolve(root, "a/../../escape.txt") }
            AgentTools.writeFile(root, "docs/paper.txt", "hello")
            assertEquals("hello", File(root, "docs/paper.txt").readText())
            assertTrue(AgentTools.readFile(root, "docs/paper.txt").contains("1: hello"))
            assertTrue(AgentTools.listFiles(root, "").contains("docs/paper.txt"))
            AgentTools.editFile(root, "docs/paper.txt", "hello", "world", false)
            assertEquals("world", File(root, "docs/paper.txt").readText())
            AgentTools.deleteFile(root, "docs")
            assertFalse(File(root, "docs").exists())
        } finally { root.deleteRecursively() }
    }

    // ---- web tools ----

    @Test fun ddgParse() {
        val html = """
            <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fpage&rut=abc">Example <b>Title</b></a>
            <a class="result__snippet" href="#">A snippet &amp; more</a>
        """.trimIndent()
        val r = WebTools.parseDdg(html, 5)
        assertEquals(1, r.size)
        assertEquals("https://example.com/page", r[0].url)
        assertEquals("Example Title", r[0].title)
        assertEquals("A snippet & more", r[0].snippet)
    }

    @Test fun htmlToText() {
        val html = "<html><head><style>x{}</style></head><body><script>bad()</script><h1>Title</h1><p>Hello &amp; welcome</p><ul><li>one</li><li>two</li></ul></body></html>"
        val text = WebTools.htmlToText(html)
        assertTrue(text.contains("Title"))
        assertTrue(text.contains("Hello & welcome"))
        assertTrue(text.contains("• one"))
        assertFalse(text.contains("bad()"))
        assertFalse(text.contains("<"))
    }

    // ---- agent history reconstruction ----

    @Test fun historyFromSteps() {
        val steps = listOf(
            AgentStep(kind = "user", content = "build it"),
            AgentStep(kind = "text", content = "Working on it."),
            AgentStep(kind = "tool", tool = "write_file", callId = "c1", args = "{\"path\":\"a.txt\"}", result = "Wrote 5 chars", toolStatus = "done"),
            AgentStep(kind = "tool", tool = "read_file", callId = "c2", args = "{}", toolStatus = "running"),
            AgentStep(kind = "status", content = "Thinking…"),
            AgentStep(kind = "error", content = "boom")
        )
        val h = AgentEngine.historyFrom(steps)
        assertEquals(4, h.size) // user, assistant text, assistant tool_calls, tool result
        assertEquals("user", h[0].s("role"))
        assertEquals("assistant", h[1].s("role"))
        assertEquals("assistant", h[2].s("role"))
        assertNotNull(h[2].a("tool_calls"))
        assertEquals("tool", h[3].s("role"))
        assertEquals("c1", h[3].s("tool_call_id"))
    }

    @Test fun toolSchemasValid() {
        val tools = AgentEngine.tools()
        assertTrue(tools.size >= 10)
        val names = tools.map { it.jsonObject.o("function")!!.s("name")!! }
        assertTrue(names.containsAll(listOf("write_file", "edit_file", "read_file", "list_files",
            "web_search", "web_fetch", "make_pdf", "make_docx", "github_build", "set_plan")))
        for (t in tools) {
            val fn = t.jsonObject.o("function")!!
            assertNotNull(fn.o("parameters"))
            assertEquals("object", fn.o("parameters")!!.s("type"))
        }
    }

    @Test fun repoNameSanitize() {
        assertEquals("flashlight-app", GitHubBuild.sanitizeRepoName("Flashlight App!"))
        assertEquals("agent-app", GitHubBuild.sanitizeRepoName("!!!"))
        assertTrue(GitHubBuild.WORKFLOW_YAML.contains("workflow_dispatch"))
        assertTrue(GitHubBuild.WORKFLOW_YAML.contains("assembleRelease"))
        assertTrue(GitHubBuild.WORKFLOW_YAML.contains("upload-artifact"))
    }

    @Test fun ownerRepoParse() {
        assertEquals("Shishir-ip/flashlight-app", GitHubBuild.parseOwnerRepo("https://github.com/Shishir-ip/flashlight-app"))
        assertEquals("Shishir-ip/flashlight-app", GitHubBuild.parseOwnerRepo("Shishir-ip/flashlight-app"))
        assertEquals("Shishir-ip/flashlight-app", GitHubBuild.parseOwnerRepo("github.com/Shishir-ip/flashlight-app.git"))
        assertNull(GitHubBuild.parseOwnerRepo("flashlight-app"))
        assertNull(GitHubBuild.parseOwnerRepo(""))
        assertNull(GitHubBuild.parseOwnerRepo("a/b/c"))
    }

    @Test fun tokenScopeCheck() {
        // Fine-grained tokens send no scope header → nothing reported.
        assertEquals(emptyList<String>(), GitHubBuild.missingBuildScopes(""))
        assertEquals(emptyList<String>(), GitHubBuild.missingBuildScopes("repo, workflow"))
        assertEquals(emptyList<String>(), GitHubBuild.missingBuildScopes("delete:packages, delete_repo, repo, workflow, write:packages"))
        assertEquals(listOf("workflow"), GitHubBuild.missingBuildScopes("repo"))
        assertEquals(listOf("repo", "workflow"), GitHubBuild.missingBuildScopes("public_repo, gist"))
    }

    @Test fun titleFor() {
        assertEquals("New task", AgentEngine.titleFor(""))
        assertEquals("short", AgentEngine.titleFor("short"))
        assertTrue(AgentEngine.titleFor("x".repeat(80)).endsWith("…"))
    }
}