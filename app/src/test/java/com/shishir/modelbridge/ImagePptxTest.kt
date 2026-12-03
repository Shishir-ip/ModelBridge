package com.shishir.modelbridge

import com.shishir.modelbridge.core.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class ImagePptxTest {

    private fun key(provider: String, model: String = "", protocol: Protocol = Protocol.OPENAI) = ApiKeyEntry(
        providerId = provider, apiKey = "test-key", modelCode = model,
        customProtocol = protocol, customBaseUrl = "https://example.com"
    )

    // ---------------- ImageGen ----------------

    @Test
    fun imageIntentDetection() {
        assertTrue(ImageGen.isImageRequest("Generate an image of a cat on a boat"))
        assertTrue(ImageGen.isImageRequest("draw me a logo for my coffee shop"))
        assertTrue(ImageGen.isImageRequest("Create a picture of the Padma river at sunset"))
        assertTrue(ImageGen.isImageRequest("make a poster for the event"))
        assertFalse(ImageGen.isImageRequest("Make a paper on Bangladesh rivers in PDF"))
        assertFalse(ImageGen.isImageRequest("Explain how image compression works"))
        assertFalse(ImageGen.isImageRequest("create a portfolio website"))
        assertFalse(ImageGen.isImageRequest("build a flashlight app"))
        assertFalse(ImageGen.isImageRequest(""))
    }

    @Test
    fun imageCapabilityAndModels() {
        val gemini = key("gemini", protocol = Protocol.GEMINI)
        val openai = key("openai")
        val router = key("openrouter")
        val groq = key("groq")
        assertTrue(ImageGen.capable(gemini)); assertTrue(ImageGen.capable(openai)); assertTrue(ImageGen.capable(router))
        assertFalse(ImageGen.capable(groq))
        assertEquals("gemini-2.5-flash-image", ImageGen.modelFor(gemini))
        assertEquals("gpt-image-1", ImageGen.modelFor(openai))
        assertEquals("google/gemini-2.5-flash-image", ImageGen.modelFor(router))
        assertEquals("gemini-2.5-flash-image", ImageGen.modelFor(key("gemini", "gemini-2.5-flash-image", Protocol.GEMINI)))
        assertTrue(ImageGen.isImageModel(key("gemini", "gemini-2.5-flash-image", Protocol.GEMINI)))
        assertFalse(ImageGen.isImageModel(gemini))
    }

    @Test
    fun geminiImageRequestShape() {
        val req = ImageGen.geminiRequest("a red boat", "QUJD", "image/jpeg")
        val mods = req.o("generationConfig")!!.a("responseModalities")!!.map { it.jsonPrimitive.content }
        assertEquals(listOf("TEXT", "IMAGE"), mods)
        val parts = req.a("contents")!!.first().obj()!!.a("parts")!!
        assertEquals("a red boat", parts[0].obj()!!.s("text"))
        assertEquals("QUJD", parts[1].obj()!!.o("inlineData")!!.s("data"))
        assertEquals("image/jpeg", parts[1].obj()!!.o("inlineData")!!.s("mimeType"))
    }

    @Test
    fun parseGeminiImage() {
        val resp = buildJsonObject {
            putJsonArray("candidates") {
                addJsonObject {
                    putJsonObject("content") {
                        putJsonArray("parts") {
                            addJsonObject { put("text", "Here you go") }
                            addJsonObject { putJsonObject("inlineData") { put("mimeType", "image/png"); put("data", "QUJD") } }
                        }
                    }
                }
            }
        }
        val r = ImageGen.parseGemini(resp)!!
        assertEquals("QUJD", r.first); assertEquals("image/png", r.second); assertEquals("Here you go", r.third)
        assertNull(ImageGen.parseGemini(buildJsonObject { putJsonArray("candidates") {} }))
    }

    @Test
    fun parseOpenAiAndOpenRouter() {
        val oa = buildJsonObject { putJsonArray("data") { addJsonObject { put("b64_json", "QUJD") } } }
        assertEquals("QUJD", ImageGen.parseOpenAi(oa)!!.first)
        val or = buildJsonObject {
            putJsonArray("choices") {
                addJsonObject {
                    putJsonObject("message") {
                        put("content", "done")
                        putJsonArray("images") {
                            addJsonObject { putJsonObject("image_url") { put("url", "data:image/png;base64,QUJD") } }
                        }
                    }
                }
            }
        }
        val r = ImageGen.parseOpenRouter(or)!!
        assertEquals("QUJD", r.first); assertEquals("image/png", r.second); assertEquals("done", r.third)
    }

    // ---------------- PptxGen ----------------

    private fun fakePng(w: Int, h: Int): ByteArray {
        val b = ByteArray(24)
        b[0] = 0x89.toByte(); b[1] = 0x50; b[2] = 0x4E; b[3] = 0x47
        fun be(o: Int, v: Int) { b[o] = (v shr 24).toByte(); b[o + 1] = (v shr 16).toByte(); b[o + 2] = (v shr 8).toByte(); b[o + 3] = v.toByte() }
        be(16, w); be(20, h)
        return b
    }

    private fun fakeJpeg(w: Int, h: Int): ByteArray = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08,
        (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(), 0, 0, 0
    )

    @Test
    fun imageSizeParsing() {
        assertEquals(640 to 480, PptxGen.imageSize(fakePng(640, 480)))
        assertEquals(200 to 100, PptxGen.imageSize(fakeJpeg(200, 100)))
        assertNull(PptxGen.imageSize(byteArrayOf(1, 2, 3)))
        assertTrue(PptxGen.isJpeg(fakeJpeg(10, 10)))
        assertFalse(PptxGen.isJpeg(fakePng(10, 10)))
    }

    private fun zipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val out = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            var e = z.nextEntry
            while (e != null) { out[e.name] = z.readBytes(); e = z.nextEntry }
        }
        return out
    }

    @Test
    fun pptxPackageIsValid() {
        val slides = listOf(
            PptxGen.Slide(title = "Bangladesh Rivers", subtitle = "A research overview"),
            PptxGen.Slide(title = "Major systems", bullets = listOf("Padma", "Meghna", "Jamuna")),
            PptxGen.Slide(title = "The delta", bullets = listOf("World's largest delta"), image = fakePng(800, 600)),
            PptxGen.Slide(title = "Photo", image = fakeJpeg(400, 300), imageIsJpeg = true)
        )
        val bytes = PptxGen.build(slides)
        val entries = zipEntries(bytes)
        for (required in listOf("[Content_Types].xml", "_rels/.rels", "ppt/presentation.xml",
            "ppt/_rels/presentation.xml.rels", "ppt/slideMasters/slideMaster1.xml",
            "ppt/slideMasters/_rels/slideMaster1.xml.rels", "ppt/slideLayouts/slideLayout1.xml",
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels", "ppt/theme/theme1.xml",
            "ppt/slides/slide1.xml", "ppt/slides/slide4.xml", "ppt/slides/_rels/slide3.xml.rels",
            "ppt/media/image1.png", "ppt/media/image2.jpeg")) {
            assertTrue("missing $required", entries.containsKey(required))
        }
        // every XML part must be well-formed
        val factory = DocumentBuilderFactory.newInstance()
        val builder = factory.newDocumentBuilder()
        entries.filter { it.key.endsWith(".xml") || it.key.endsWith(".rels") }.forEach { (name, content) ->
            runCatching { builder.parse(ByteArrayInputStream(content)) }
                .onFailure { fail("malformed XML in $name: ${it.message}") }
        }
        val pres = String(entries["ppt/presentation.xml"]!!)
        assertEquals(4, Regex("<p:sldId ").findAll(pres).count())
        val slide3 = String(entries["ppt/slides/slide3.xml"]!!)
        assertTrue(slide3.contains("<p:pic>"))
        assertTrue(slide3.contains("r:embed=\"rId2\""))
        val rels3 = String(entries["ppt/slides/_rels/slide3.xml.rels"]!!)
        assertTrue(rels3.contains("../media/image1.png"))
        // XML escaping
        val esc = PptxGen.build(listOf(PptxGen.Slide(title = "A & B <c> \"d\"", bullets = listOf("x < y & z"))))
        val s1 = String(zipEntries(esc)["ppt/slides/slide1.xml"]!!)
        assertTrue(s1.contains("A &amp; B &lt;c&gt;"))
        assertFalse(s1.contains("x < y"))
    }

    @Test
    fun makePptxToolEndToEnd() {
        val root = createTempDir("mb-pptx-test")
        try {
            File(root, "images").mkdirs()
            File(root, "images/photo.png").writeBytes(fakePng(640, 480))
            val args = buildJsonObject {
                put("path", "deck.pptx")
                putJsonArray("slides") {
                    addJsonObject { put("title", "Intro"); put("subtitle", "by ModelBridge") }
                    addJsonObject {
                        put("title", "With photo")
                        putJsonArray("bullets") { add("point one"); add("point two") }
                        put("image", "images/photo.png")
                    }
                    addJsonObject { put("title", "Missing image"); put("image", "images/nope.png") }
                }
            }
            val result = AgentTools.execute("make_pptx", args, root)
            assertTrue(result, result.startsWith("Created PowerPoint"))
            assertTrue(result.contains("3 slides"))
            assertTrue(result.contains("nope.png"))   // skipped image reported
            val f = File(root, "deck.pptx")
            assertTrue(f.exists())
            val entries = zipEntries(f.readBytes())
            assertTrue(entries.containsKey("ppt/media/image1.png"))
            assertTrue(entries.containsKey("ppt/slides/slide3.xml"))
        } finally { root.deleteRecursively() }
    }

    @Test
    fun agentUserHistoryWithImage() {
        val steps = listOf(
            AgentStep(kind = "user", content = "what is this?",
                attachments = listOf(ChatAttachment("photo.jpg", "image/jpeg", "QUJD", true, "")))
        )
        val history = AgentEngine.historyFrom(steps)
        val content = history[0].o("content")
        assertNull(content)   // must be an array, not a string
        val arr = history[0]["content"] as JsonArray
        assertEquals("text", arr[0].obj()!!.s("type"))
        assertEquals("image_url", arr[1].obj()!!.s("type"))
        assertEquals("data:image/jpeg;base64,QUJD", arr[1].obj()!!.o("image_url")!!.s("url"))
    }

    /** Minimal real PNG encoder (RGB, no filters) — java.awt is unavailable on the Android test classpath. */
    private fun realPng(w: Int, h: Int, rgb: IntArray): ByteArray {
        fun chunk(type: String, data: ByteArray): ByteArray {
            val crc = java.util.zip.CRC32()
            val t = type.toByteArray(Charsets.US_ASCII)
            crc.update(t); crc.update(data)
            val out = java.io.ByteArrayOutputStream()
            out.write(byteArrayOf((data.size shr 24).toByte(), (data.size shr 16).toByte(), (data.size shr 8).toByte(), data.size.toByte()))
            out.write(t); out.write(data)
            val c = crc.value
            out.write(byteArrayOf((c shr 24).toByte(), (c shr 16).toByte(), (c shr 8).toByte(), c.toByte()))
            return out.toByteArray()
        }
        val ihdr = java.io.ByteArrayOutputStream().apply {
            write(byteArrayOf((w shr 24).toByte(), (w shr 16).toByte(), (w shr 8).toByte(), w.toByte()))
            write(byteArrayOf((h shr 24).toByte(), (h shr 16).toByte(), (h shr 8).toByte(), h.toByte()))
            write(byteArrayOf(8, 2, 0, 0, 0))   // 8-bit RGB
        }.toByteArray()
        val raw = java.io.ByteArrayOutputStream()
        for (y in 0 until h) {
            raw.write(0)
            for (x in 0 until w) {
                val p = rgb[y * w + x]
                raw.write((p shr 16) and 255); raw.write((p shr 8) and 255); raw.write(p and 255)
            }
        }
        val deflater = java.util.zip.Deflater()
        deflater.setInput(raw.toByteArray()); deflater.finish()
        val buf = ByteArray(65536); val comp = java.io.ByteArrayOutputStream()
        while (!deflater.finished()) { val n = deflater.deflate(buf); comp.write(buf, 0, n) }
        deflater.end()
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(chunk("IHDR", ihdr)); out.write(chunk("IDAT", comp.toByteArray())); out.write(chunk("IEND", ByteArray(0)))
        return out.toByteArray()
    }

    /** Writes a real sample deck (with a genuine PNG) for external open-in-PowerPoint verification. */
    @Test
    fun exportSampleDeckForVerification() {
        val w = 640; val h = 400
        val pixels = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            if (x in 160..480 && y in 170..230) 0xFFFFFF else 0x3B82F6
        }
        val png = realPng(w, h, pixels)
        val slides = listOf(
            PptxGen.Slide(title = "Bangladesh Rivers", subtitle = "Generated on-device by ModelBridge Agent"),
            PptxGen.Slide(title = "The three great systems", bullets = listOf(
                "Padma — the main distributary of the Ganges",
                "Jamuna — the Brahmaputra's lower course",
                "Meghna — formed by the Surma and Kushiyara",
                "Together they build the world's largest delta")),
            PptxGen.Slide(title = "Delta geography", bullets = listOf(
                "Over 700 rivers criss-cross the country",
                "The delta covers most of the land area"), image = png),
            PptxGen.Slide(title = "Sample artwork", image = png),
            PptxGen.Slide(title = "Conclusion", text = "Rivers shape Bangladesh's economy, culture and ecology.\nThis deck was produced entirely on a phone.")
        )
        val outDir = File(System.getenv("TEMP") ?: System.getProperty("java.io.tmpdir"), "mb-pptx-verify")
        outDir.mkdirs()
        File(outDir, "sample.pptx").writeBytes(PptxGen.build(slides))
    }
}