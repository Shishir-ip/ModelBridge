package com.shishir.modelbridge

import com.shishir.modelbridge.core.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipInputStream

/** v1.7 regression tests: local models, charts, diffs, browser/knowledge tool inputs. */
class V17Test {

    // ---- on-device catalog & hardware recommendation ----
    @Test fun catalogUrlsArePublicHf() {
        LocalModelCatalog.models.forEach {
            assertTrue(it.url.startsWith("https://huggingface.co/litert-community/"))
            assertTrue(it.url.endsWith(".task"))
            assertTrue(it.sizeMb > 100)
            assertTrue(it.minRamGb >= 2)
        }
        assertEquals(8, LocalModelCatalog.models.size)
        // ungated models must exist for every RAM tier so no-setup users always have a pick
        assertTrue(LocalModelCatalog.models.any { !it.gated && it.minRamGb <= 2 })
        assertTrue(LocalModelCatalog.models.any { !it.gated && it.minRamGb <= 3 })
    }

    @Test fun recommendationFitsHardware() {
        val low = HardwareInfo(3, "test", 4, "Entry")
        val mid = HardwareInfo(6, "test", 8, "Mid-range")
        val flagship = HardwareInfo(16, "Dimensity 9500", 8, "Flagship")
        // without a token, gated Gemma models are never recommended
        assertEquals("qwen25-05b", LocalModelCatalog.recommend(low).id)
        assertEquals("qwen25-05b", LocalModelCatalog.recommend(mid).id)
        assertEquals("deepseek-r1-15b", LocalModelCatalog.recommend(flagship).id)
        // with a token, the largest fitting model wins
        assertEquals("qwen25-05b", LocalModelCatalog.recommend(low, hasHfToken = true).id)
        assertEquals("gemma3-1b-q8", LocalModelCatalog.recommend(mid, hasHfToken = true).id)
        assertEquals("gemma2-2b-q8", LocalModelCatalog.recommend(flagship, hasHfToken = true).id)
        // 2GB device still gets the tiny ungated model
        assertEquals("smollm-135m", LocalModelCatalog.recommend(HardwareInfo(2, "t", 4, "Low-memory")).id)
    }

    @Test fun gemmaTemplateFoldsSystem() {
        val spec = LocalModelCatalog.byId("gemma3-1b-int4")!!
        val p = LocalLlm.buildPrompt(spec, listOf("system" to "Be brief", "user" to "Hi", "assistant" to "Hello", "user" to "Bye"))
        assertTrue(p.contains("<start_of_turn>user\nBe brief\n\nHi<end_of_turn>"))
        assertTrue(p.contains("<start_of_turn>model\nHello<end_of_turn>"))
        assertTrue(p.endsWith("<start_of_turn>model\n"))
        assertFalse(p.contains("<start_of_turn>system"))
    }

    @Test fun qwenTemplateUsesChatML() {
        val spec = LocalModelCatalog.byId("qwen25-15b")!!
        val p = LocalLlm.buildPrompt(spec, listOf("system" to "S", "user" to "U"))
        assertTrue(p.startsWith("<|im_start|>system\nS<|im_end|>"))
        assertTrue(p.endsWith("<|im_start|>assistant\n"))
    }

    @Test fun trimMessagesFitsContextBudget() {
        // A runaway 6000-char assistant reply must not overflow a small model window.
        val runaway = "x".repeat(6000)
        val msgs = listOf(
            "system" to "Be brief",
            "user" to "What is two plus two?",
            "assistant" to runaway,
            "user" to "Hello"
        )
        val trimmed = LocalLlm.trimMessages(msgs, 3000)
        // system + newest user turn always survive
        assertTrue(trimmed.any { it.first == "system" })
        assertEquals("Hello", trimmed.last().second)
        // total content stays within budget (+ small per-turn template overhead)
        assertTrue(trimmed.sumOf { it.second.length } <= 3000)
        // no single message exceeds the per-message cap
        assertTrue(trimmed.all { it.second.length <= 1201 })
    }

    @Test fun trimMessagesKeepsRecentTurns() {
        val msgs = (1..20).map { "user" to "message number $it" }
        val trimmed = LocalLlm.trimMessages(msgs, 200)
        assertEquals("message number 20", trimmed.last().second)
        assertTrue(trimmed.size < msgs.size)
        assertTrue(trimmed.sumOf { it.second.length } <= 200)
    }

    @Test fun extractMessagesHandlesMultimodal() {
        val req = buildJsonObject {
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", "sys") }
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject { put("type", "text"); put("text", "describe") }
                        addJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", "data:x") } }
                    }
                }
            }
        }
        val msgs = LocalBridge.extractMessages(req)
        assertEquals(listOf("system" to "sys", "user" to "describe"), msgs)
    }

    @Test fun localPresetRoutesAsChatOnly() {
        val k = ApiKeyEntry(providerId = "local", apiKey = "local", modelCode = "gemma3-1b-int4")
        assertEquals(Protocol.LOCAL, k.protocol())
        assertEquals(setOf(Need.CHAT), Routing.capabilities(k))
        assertFalse(Routing.can(k, Need.VISION))
    }

    // ---- native PPTX charts ----
    @Test fun chartXmlIsValidForAllTypes() {
        for (type in listOf("bar", "line", "pie")) {
            val ch = PptxGen.Chart(type, listOf("A", "B", "C"), listOf(1.0, 2.5, 3.0), "Sales")
            val xml = PptxGen.chartXml(ch)
            assertTrue(xml.contains("c:chartSpace"))
            assertTrue(xml.contains("<c:ptCount val=\"3\"/>"))
            assertTrue(xml.contains("<c:v>2.5</c:v>"))
            assertTrue(xml.contains("externalData"))
            when (type) {
                "bar" -> assertTrue(xml.contains("c:barChart"))
                "line" -> assertTrue(xml.contains("c:lineChart"))
                "pie" -> { assertTrue(xml.contains("c:pieChart")); assertFalse(xml.contains("c:catAx")) }
            }
            // well-formed XML
            javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(xml.byteInputStream())
        }
    }

    @Test fun pptxWithChartHasAllParts() {
        val slides = listOf(
            PptxGen.Slide(title = "Deck", subtitle = "sub"),
            PptxGen.Slide(title = "Data", bullets = listOf("point"),
                chart = PptxGen.Chart("bar", listOf("X", "Y"), listOf(10.0, 20.0)))
        )
        val bytes = PptxGen.build(slides)
        val names = mutableSetOf<String>()
        ZipInputStream(bytes.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) { names.add(e.name); z.closeEntry(); e = z.nextEntry }
        }
        assertTrue(names.contains("ppt/charts/chart1.xml"))
        assertTrue(names.contains("ppt/embeddings/chart1.xlsx"))
        assertTrue(names.contains("ppt/charts/_rels/chart1.xml.rels"))
        assertTrue(names.contains("ppt/slides/_rels/slide2.xml.rels"))
    }

    @Test fun chartWorkbookIsRealXlsx() {
        val wb = PptxGen.chartWorkbook(PptxGen.Chart("bar", listOf("A", "B"), listOf(1.0, 2.0)))
        val names = mutableSetOf<String>()
        ZipInputStream(wb.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) { names.add(e.name); z.closeEntry(); e = z.nextEntry }
        }
        assertTrue(names.contains("xl/workbook.xml"))
        assertTrue(names.contains("xl/worksheets/sheet1.xml"))
    }

    // ---- checkpoint diff review ----
    @Test fun diffWithCurrentShowsChanges() {
        val root = createTempDir("mb-diff")
        try {
            File(root, "a.txt").writeText("one\ntwo\nthree")
            val id = Checkpoints.snapshot(root, "test")
            File(root, "a.txt").writeText("one\nTWO\nthree\nfour")
            val cp = Checkpoints.list(root).first { it.name.removeSuffix(".zip") == id }
            val diffs = Checkpoints.diffWithCurrent(root, cp)
            assertEquals(1, diffs.size)
            assertEquals("a.txt", diffs[0].path)
            assertEquals(2, diffs[0].added)    // TWO + four
            assertEquals(1, diffs[0].removed)  // two
        } finally { root.deleteRecursively() }
    }

    // ---- parallel tasks input validation ----
    @Test fun parallelTasksRejectsBadInput() {
        val root = createTempDir("mb-par")
        try {
            assertTrue(AgentExtras.parallelTasks(root, "not json").startsWith("Error"))
            assertTrue(AgentExtras.parallelTasks(root, "[]").startsWith("Error"))
        } finally { root.deleteRecursively() }
    }

    // ---- language helper data ----
    @Test fun settingsDefaultsBackwardCompatible() {
        val s = AppSettings()
        assertEquals("auto", s.language)
        assertEquals("", s.knowledgeUri)
        assertFalse(s.autoSync)
        val state = PersistedState()
        assertTrue(state.localModels.isEmpty())
    }

    /** Exports a chart deck for external verification in real PowerPoint. */
    @Test fun exportChartSample() {
        val dir = File(System.getenv("TEMP"), "mb-pptx-verify").apply { mkdirs() }
        val slides = listOf(
            PptxGen.Slide(title = "Bangladesh Rivers", subtitle = "Data overview · generated on-device"),
            PptxGen.Slide(title = "River length (km)", bullets = listOf("Padma: 120", "Jamuna: 205", "Meghna: 264"),
                chart = PptxGen.Chart("bar", listOf("Padma", "Jamuna", "Meghna"), listOf(120.0, 205.0, 264.0), "Length km")),
            PptxGen.Slide(title = "Share of delta", chart = PptxGen.Chart("pie", listOf("Ganges", "Brahmaputra", "Meghna"), listOf(35.0, 40.0, 25.0))),
            PptxGen.Slide(title = "Flow trend", chart = PptxGen.Chart("line", listOf("Jun", "Jul", "Aug", "Sep"), listOf(12.0, 38.0, 45.0, 30.0), "Flow"))
        )
        File(dir, "chart-sample.pptx").writeBytes(PptxGen.build(slides))
    }

    // ---- v1.7.1: model capability labels + agent gating ----
    @Test fun everyModelHasTextAbility() {
        LocalModelCatalog.models.forEach {
            assertTrue("abilities must be labelled: ${it.id}", it.abilities.isNotEmpty())
            assertTrue("all on-device models are text chat: ${it.id}", it.abilities.contains("Text chat"))
        }
        // the reasoning specialist is flagged as such
        assertTrue(LocalModelCatalog.byId("deepseek-r1-15b")!!.abilities.contains("Reasoning"))
        assertTrue(LocalModelCatalog.agentNote.isNotBlank())
    }

    @Test fun localModelsAreChatOnlyInRouting() {
        val local = ApiKeyEntry(id = "local-x", providerId = "local", apiKey = "local", modelCode = "qwen25-05b")
        assertEquals(setOf(Need.CHAT), Routing.capabilities(local))
        assertFalse(Routing.can(local, Need.VISION))
        assertFalse(Routing.can(local, Need.IMAGE))
    }

    @Test fun agentKeyAllowsCloudOrLocal() {
        val localOnly = PersistedState(localModels = listOf(LocalModelEntry(id = "qwen25-05b", enabled = true, downloadedAt = 1)))
        // a downloaded local model unlocks Chat...
        assertTrue(Store.hasUsableKey(localOnly))
        // ...and Agent too (v1.9.0: gated local-agent — used only when manually
        // selected or offline; the gating itself is LocalAgent.choose's job)
        assertTrue(Store.hasAgentKey(localOnly))
        // an enabled cloud key unlocks both
        val withCloud = localOnly.copy(keys = listOf(ApiKeyEntry(providerId = "groq", apiKey = "gsk_test", enabled = true)))
        assertTrue(Store.hasAgentKey(withCloud))
        // with no local model, a disabled or blank cloud key does not count
        val noLocal = PersistedState()
        assertFalse(Store.hasAgentKey(noLocal.copy(keys = listOf(ApiKeyEntry(providerId = "groq", apiKey = "gsk_test", enabled = false)))))
        assertFalse(Store.hasAgentKey(noLocal.copy(keys = listOf(ApiKeyEntry(providerId = "groq", apiKey = "", enabled = true)))))
    }
}