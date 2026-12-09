package com.shishir.modelbridge.core

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Local tools the agent can call: sandboxed file operations inside the session
 * workspace, plus PDF/DOCX/TXT document generation. All paths are relative to
 * the workspace root; traversal outside it is rejected.
 */
object AgentTools {

    private const val MAX_READ = 20000
    private const val MAX_LIST = 300

    fun workspaceRoot(baseDir: File, sessionId: String): File =
        File(baseDir, "agent_workspaces/$sessionId").apply { mkdirs() }

    fun resolve(root: File, path: String): File {
        val p = path.trim().removePrefix("/").removePrefix("./")
        require(p.isNotEmpty()) { "path must not be empty" }
        require(!p.contains("..")) { "path must not contain '..'" }
        val f = File(root, p).canonicalFile
        require(f.path.startsWith(root.canonicalFile.path + File.separator) || f == root.canonicalFile) {
            "path escapes the workspace"
        }
        return f
    }

    fun writeFile(root: File, path: String, content: String): String {
        val f = resolve(root, path)
        if (root.listFiles()?.isNotEmpty() == true) runCatching { Checkpoints.snapshot(root, "write") }
        f.parentFile?.mkdirs()
        f.writeText(content)
        return "Wrote ${content.length} chars to $path"
    }

    /** Exact-match replacement; fails on 0 or >1 matches unless replaceAll. */
    fun applyEdit(original: String, oldText: String, newText: String, replaceAll: Boolean): String {
        require(oldText.isNotEmpty()) { "old_text must not be empty" }
        val count = Regex(Regex.escape(oldText)).findAll(original).count()
        require(count > 0) { "old_text not found in file — read the file first and copy the exact text" }
        require(count == 1 || replaceAll) { "old_text matches $count locations — add more surrounding context or set replace_all=true" }
        return if (replaceAll) original.replace(oldText, newText) else original.replaceFirst(oldText, newText)
    }

    fun editFile(root: File, path: String, oldText: String, newText: String, replaceAll: Boolean): String {
        val f = resolve(root, path)
        require(f.exists()) { "file not found: $path" }
        val updated = applyEdit(f.readText(), oldText, newText, replaceAll)
        runCatching { Checkpoints.snapshot(root, "edit") }
        f.writeText(updated)
        return "Edited $path"
    }

    fun readFile(root: File, path: String): String {
        val f = resolve(root, path)
        require(f.exists()) { "file not found: $path" }
        if (f.isDirectory) return listFiles(root, path)
        val text = f.readText()
        val numbered = text.lineSequence().take(500).mapIndexed { i, l -> "${i + 1}: $l" }.joinToString("\n")
        return if (numbered.length > MAX_READ) numbered.take(MAX_READ) + "\n…[truncated]" else numbered
    }

    fun listFiles(root: File, path: String): String {
        val dir = if (path.isBlank()) root else resolve(root, path)
        if (!dir.exists()) return "(workspace is empty)"
        val sb = StringBuilder()
        var n = 0
        dir.walkTopDown().forEach { f ->
            if (f == dir) return@forEach
            if (n >= MAX_LIST) { sb.append("…[truncated]"); return sb.toString().trimEnd() }
            val rel = f.relativeTo(root).path.replace('\\', '/')
            sb.append(if (f.isDirectory) "$rel/  (dir)" else "$rel  (${f.length()} bytes)")
            sb.append('\n'); n++
        }
        return sb.toString().trimEnd().ifEmpty { "(empty)" }
    }

    fun deleteFile(root: File, path: String): String {
        val f = resolve(root, path)
        require(f.exists()) { "file not found: $path" }
        runCatching { Checkpoints.snapshot(root, "delete") }
        f.deleteRecursively()
        return "Deleted $path"
    }

    // ---------------- PDF ----------------

    /** Render markdown-lite content to a real A4 PDF using Android's PdfDocument. */
    fun makePdf(root: File, path: String, title: String, markdown: String): String {
        val f = resolve(root, path)
        f.parentFile?.mkdirs()
        val pageW = 595; val pageH = 842; val margin = 56f
        val width = pageW - margin * 2

        fun paint(size: Float, bold: Boolean = false, italic: Boolean = false, mono: Boolean = false): Paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                color = android.graphics.Color.parseColor("#111113")
                typeface = when {
                    mono -> Typeface.MONOSPACE
                    bold && italic -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
                    bold -> Typeface.DEFAULT_BOLD
                    italic -> Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
                    else -> Typeface.DEFAULT
                }
            }

        val body = paint(11f)
        val doc = PdfDocument()
        var pageNum = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
        var canvas = page.canvas
        var y = margin

        fun footer() {
            val fp = paint(9f).apply { color = android.graphics.Color.parseColor("#71717A") }
            canvas.drawText("Page $pageNum", pageW - margin - fp.measureText("Page $pageNum"), pageH - 28f, fp)
        }

        fun newPage() {
            footer(); doc.finishPage(page)
            pageNum++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
            canvas = page.canvas; y = margin
        }

        fun ensure(h: Float) { if (y + h > pageH - margin) newPage() }

        fun drawRuns(runs: List<DocGen.Run>, size: Float, baseBold: Boolean, indent: Float, lineH: Float) {
            var x = margin + indent
            val maxX = pageW - margin
            for (r in runs) {
                val p = paint(size, baseBold || r.bold, r.italic, r.mono)
                for (word in r.text.split(Regex("(?<=\\s)"))) {
                    if (word.isEmpty()) continue
                    val w = p.measureText(word)
                    if (x + w > maxX && x > margin + indent) { y += lineH; ensure(lineH); x = margin + indent }
                    ensure(lineH)
                    canvas.drawText(word, x, y, p)
                    x += w
                }
            }
            y += lineH
        }

        // title
        if (title.isNotBlank()) {
            ensure(40f)
            drawRuns(listOf(DocGen.Run(title, bold = true)), 21f, true, 0f, 28f)
            y += 6f
        }

        for (b in DocGen.parse(markdown)) {
            when (b) {
                is DocGen.Block.Heading -> {
                    val size = when (b.level) { 1 -> 16f; 2 -> 13.5f; else -> 12f }
                    y += 8f; ensure(size + 8f)
                    drawRuns(listOf(DocGen.Run(DocGen.plain(b.text), bold = true)), size, true, 0f, size + 6f)
                }
                is DocGen.Block.Bullet -> {
                    ensure(16f)
                    val prefix = if (b.ordered) "${b.number}. " else "•  "
                    drawRuns(listOf(DocGen.Run(prefix)) + DocGen.runs(b.text), 11f, false, 14f, 16f)
                }
                is DocGen.Block.Para -> {
                    ensure(16f)
                    drawRuns(DocGen.runs(b.text), 11f, false, 0f, 16f)
                    y += 3f
                }
                is DocGen.Block.Code -> {
                    for (l in b.lines) {
                        ensure(14f)
                        canvas.drawText(l.take(95), margin + 14f, y, paint(9.5f, mono = true))
                        y += 14f
                    }
                    y += 4f
                }
                DocGen.Block.Rule -> {
                    ensure(12f)
                    val lp = Paint().apply { color = android.graphics.Color.parseColor("#D4D4D8"); strokeWidth = 1f }
                    canvas.drawLine(margin, y, pageW - margin, y, lp)
                    y += 12f
                }
            }
        }
        footer()
        doc.finishPage(page)
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return "Created PDF: $path ($pageNum page(s), ${f.length()} bytes). It is saved in the workspace and shown to the user as an artifact."
    }

    fun makeDocx(root: File, path: String, title: String, markdown: String): String {
        val f = resolve(root, path)
        f.parentFile?.mkdirs()
        f.writeBytes(DocGen.docx(title, markdown))
        return "Created Word document: $path (${f.length()} bytes). It is saved in the workspace and shown to the user as an artifact."
    }

    // ---------------- PPTX ----------------

    private val toolsJson = Json { ignoreUnknownKeys = true }

    /**
     * Build a real .pptx from a JSON slides array:
     * [{title, subtitle?, bullets?: [..], text?, image?: "workspace/relative/path"}]
     * Images must already exist in the workspace (fetch_image / generate_image).
     */
    fun makePptx(root: File, path: String, slidesJson: String): String {
        val arr = runCatching { toolsJson.parseToJsonElement(slidesJson) as? JsonArray }.getOrNull()
            ?: return "Error: slides must be a JSON array of slide objects."
        if (arr.isEmpty()) return "Error: slides array is empty."
        val skipped = mutableListOf<String>()
        val slides = arr.mapIndexed { i, el ->
            val o = el as? JsonObject ?: return "Error: slide ${i + 1} is not an object."
            val bullets = (o["bullets"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()
            var img: ByteArray? = null
            val imgPath = str(o, "image")
            if (imgPath.isNotBlank()) {
                val f = runCatching { resolve(root, imgPath) }.getOrNull()
                if (f != null && f.isFile) {
                    val bytes = f.readBytes()
                    if (PptxGen.imageSize(bytes) != null) img = bytes
                    else skipped.add(imgPath)
                } else skipped.add(imgPath)
            }
            var chart: PptxGen.Chart? = null
            (o["chart"] as? JsonObject)?.let { c ->
                val cats = (c["categories"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()
                val vals = (c["values"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.content.toDoubleOrNull() } ?: emptyList()
                if (cats.isNotEmpty() && vals.isNotEmpty()) {
                    chart = PptxGen.Chart(
                        type = str(c, "type").ifBlank { "bar" },
                        categories = cats, values = vals,
                        seriesName = str(c, "series_name").ifBlank { "Value" }
                    )
                } else skipped.add("chart on slide ${i + 1} (needs categories + values)")
            }
            PptxGen.Slide(
                title = str(o, "title"),
                subtitle = str(o, "subtitle"),
                bullets = bullets,
                text = str(o, "text"),
                image = img,
                imageIsJpeg = img?.let { PptxGen.isJpeg(it) } ?: false,
                chart = chart
            )
        }
        val f = resolve(root, path)
        f.parentFile?.mkdirs()
        f.writeBytes(PptxGen.build(slides))
        val note = if (skipped.isNotEmpty()) " Warning: image(s) not found or invalid, skipped: ${skipped.joinToString(", ")}." else ""
        return "Created PowerPoint: $path (${slides.size} slides, ${f.length()} bytes). It is saved in the workspace and shown to the user as an artifact.$note"
    }

    // ---------------- image download ----------------

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    /** Download a binary image from the web into the workspace (for slides/documents). */
    fun fetchImage(root: File, url: String, path: String): String {
        require(url.startsWith("http://") || url.startsWith("https://")) { "url must be http(s)" }
        val resp = httpClient.newCall(Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) ModelBridge/1.5").build()).execute()
        if (!resp.isSuccessful) { resp.close(); return "Error: HTTP ${resp.code} downloading $url" }
        val bytes = resp.body?.bytes()
        resp.close()
        if (bytes == null || bytes.isEmpty()) return "Error: empty download from $url"
        if (bytes.size > 15_000_000) return "Error: image too large (>15 MB)"
        val dims = PptxGen.imageSize(bytes) ?: return "Error: URL did not return a PNG/JPEG image (got ${bytes.size} bytes). Try a direct image URL ending .png/.jpg."
        val f = resolve(root, path)
        f.parentFile?.mkdirs()
        f.writeBytes(bytes)
        return "Saved image: $path (${dims.first}x${dims.second}, ${bytes.size} bytes). Use this path in make_pptx or other documents."
    }

    // ---------------- dispatch ----------------

    fun str(o: JsonObject, k: String): String = o[k]?.jsonPrimitive?.content ?: ""

    /**
     * Path argument tolerant of the synonymous names small on-device models emit
     * (filename / file / name / file_path …). Returns the first non-blank match.
     */
    fun pathOf(o: JsonObject): String {
        for (k in listOf("path", "filename", "file_name", "file", "name", "file_path", "filepath", "target")) {
            val v = o[k]?.jsonPrimitive?.contentOrNull
            if (!v.isNullOrBlank()) return v
        }
        return ""
    }

    /** Content argument tolerant of text / body aliases. Returns first present value. */
    fun contentOf(o: JsonObject): String {
        for (k in listOf("content", "text", "body", "contents", "data")) {
            val v = o[k]?.jsonPrimitive?.contentOrNull
            if (v != null) return v
        }
        return ""
    }

    private fun rowsOf(jsonStr: String): List<List<String>> =
        runCatching {
            Json.parseToJsonElement(jsonStr).jsonArray.map { row ->
                row.jsonArray.map { it.jsonPrimitive.content }
            }
        }.getOrDefault(emptyList())

    fun makeXlsx(root: File, path: String, sheetsJson: String): String {
        val sheets = runCatching {
            Json.parseToJsonElement(sheetsJson).jsonArray.map { sh ->
                val o = sh.jsonObject
                (o["name"]?.jsonPrimitive?.content ?: "Sheet") to
                    (o["rows"]?.jsonArray?.map { r -> r.jsonArray.map { it.jsonPrimitive.content } } ?: emptyList())
            }
        }.getOrDefault(emptyList())
        if (sheets.isEmpty() || sheets.all { it.second.isEmpty() }) return "Error: sheets must contain at least one row."
        val f = resolve(root, path)
        f.parentFile?.mkdirs()
        f.writeBytes(DocsX.xlsx(sheets))
        return "Created spreadsheet: $path (${sheets.size} sheet(s), ${sheets.sumOf { it.second.size }} rows, ${f.length()} bytes)"
    }

    fun makeCsv(root: File, path: String, rowsJson: String): String {
        val rows = rowsOf(rowsJson)
        if (rows.isEmpty()) return "Error: rows must contain at least one row."
        val f = resolve(root, path)
        f.parentFile?.mkdirs()
        f.writeBytes(DocsX.csv(rows))
        return "Created CSV: $path (${rows.size} rows, ${f.length()} bytes)"
    }

    fun makeEpub(root: File, path: String, title: String, author: String, chaptersJson: String): String {
        val chapters = runCatching {
            Json.parseToJsonElement(chaptersJson).jsonArray.map { ch ->
                val o = ch.jsonObject
                (o["title"]?.jsonPrimitive?.content ?: "Chapter") to (o["content"]?.jsonPrimitive?.content ?: "")
            }
        }.getOrDefault(emptyList())
        if (chapters.isEmpty()) return "Error: chapters must contain at least one chapter."
        val f = resolve(root, path)
        f.parentFile?.mkdirs()
        f.writeBytes(DocsX.epub(title.ifBlank { "Untitled" }, author.ifBlank { "ModelBridge Agent" }, chapters))
        return "Created e-book: $path (${chapters.size} chapters, ${f.length()} bytes)"
    }

    /** Execute a non-GitHub tool. Returns the text fed back to the model. */
    fun execute(name: String, args: JsonObject, root: File): String = try {
        when (name) {
            "write_file" -> writeFile(root, pathOf(args), contentOf(args))
            "edit_file" -> editFile(root, pathOf(args), str(args, "old_text"), str(args, "new_text"),
                args["replace_all"]?.jsonPrimitive?.content == "true")
            "read_file" -> readFile(root, pathOf(args))
            "list_files" -> listFiles(root, pathOf(args))
            "delete_file" -> deleteFile(root, pathOf(args))
            "make_pdf" -> makePdf(root, pathOf(args), str(args, "title"), contentOf(args))
            "make_docx" -> makeDocx(root, pathOf(args), str(args, "title"), contentOf(args))
            "make_pptx" -> makePptx(root, pathOf(args), args["slides"]?.toString() ?: "[]")
            "make_xlsx" -> makeXlsx(root, pathOf(args), args["sheets"]?.toString() ?: "[]")
            "make_csv" -> makeCsv(root, pathOf(args), args["rows"]?.toString() ?: "[]")
            "make_epub" -> makeEpub(root, pathOf(args), str(args, "title"), str(args, "author"), args["chapters"]?.toString() ?: "[]")
            "search_workspace" -> AgentExtras.searchWorkspace(root, str(args, "query"))
            "remember" -> AgentExtras.writeMemory(root, contentOf(args))
            "run_js" -> AgentExtras.runJs(str(args, "code"))
            "run_python" -> AgentExtras.runPython(str(args, "code"))
            "list_checkpoints" -> {
                val cps = Checkpoints.list(root)
                if (cps.isEmpty()) "(no checkpoints yet)"
                else cps.joinToString("\n") { it.name.removeSuffix(".zip") }
            }
            "restore_checkpoint" -> {
                val id = str(args, "id")
                val cp = Checkpoints.list(root).firstOrNull { it.name.removeSuffix(".zip") == id }
                    ?: return "Error: checkpoint '$id' not found — call list_checkpoints."
                Checkpoints.restore(root, cp)
                "Restored workspace from checkpoint $id"
            }
            "fetch_image" -> fetchImage(root, str(args, "url"), pathOf(args))
            "web_search" -> {
                val q = str(args, "query")
                if (q.isBlank()) "Error: query is empty." else WebTools.formatResults(WebTools.search(q))
            }
            "web_fetch" -> WebTools.fetch(str(args, "url"))
            "browse_page" -> AgentExtras.browsePage(str(args, "url"))
            "test_html" -> AgentExtras.testHtml(root, str(args, "path"))
            "search_knowledge" -> AgentExtras.searchKnowledge(root, str(args, "query"))
            "parallel_tasks" -> AgentExtras.parallelTasks(root, args["tasks"]?.toString() ?: "[]")
            else -> "Error: unknown tool '$name'"
        }
    } catch (e: Exception) {
        "Error: ${e.message ?: e.javaClass.simpleName}"
    }
}