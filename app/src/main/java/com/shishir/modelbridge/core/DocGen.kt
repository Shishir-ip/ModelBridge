package com.shishir.modelbridge.core

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Lightweight markdown → document blocks, shared by the PDF and DOCX generators.
 * Supports headings, bullets, numbered lists, fenced code, horizontal rules,
 * and inline **bold** / *italic* / `code`.
 */
object DocGen {

    sealed class Block {
        data class Heading(val level: Int, val text: String) : Block()
        data class Bullet(val text: String, val ordered: Boolean = false, val number: Int = 0) : Block()
        data class Para(val text: String) : Block()
        data class Code(val lines: List<String>) : Block()
        object Rule : Block()
    }

    data class Run(val text: String, val bold: Boolean = false, val italic: Boolean = false, val mono: Boolean = false)

    fun parse(markdown: String): List<Block> {
        val out = mutableListOf<Block>()
        val lines = markdown.replace("\r\n", "\n").split("\n")
        var i = 0
        var orderedN = 0
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trim()
            when {
                t.startsWith("```") -> {
                    val code = mutableListOf<String>()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) { code.add(lines[i]); i++ }
                    out.add(Block.Code(code))
                    orderedN = 0
                }
                t.isEmpty() -> orderedN = 0
                Regex("^#{1,6}\\s").containsMatchIn(t) -> {
                    val level = t.takeWhile { it == '#' }.length
                    out.add(Block.Heading(level, t.drop(level).trim()))
                    orderedN = 0
                }
                t == "---" || t == "***" || t == "___" -> { out.add(Block.Rule); orderedN = 0 }
                Regex("^[-*•]\\s+").containsMatchIn(t) -> {
                    out.add(Block.Bullet(t.replaceFirst(Regex("^[-*•]\\s+"), "")))
                    orderedN = 0
                }
                Regex("^\\d+[.)]\\s+").containsMatchIn(t) -> {
                    orderedN++
                    out.add(Block.Bullet(t.replaceFirst(Regex("^\\d+[.)]\\s+"), ""), ordered = true, number = orderedN))
                }
                else -> { out.add(Block.Para(t)); orderedN = 0 }
            }
            i++
        }
        return out
    }

    /** Split a line into styled runs (**bold**, *italic*, `code`). */
    fun runs(text: String): List<Run> {
        val out = mutableListOf<Run>()
        val re = Regex("\\*\\*(.+?)\\*\\*|\\*(.+?)\\*|`([^`]+)`")
        var pos = 0
        for (m in re.findAll(text)) {
            if (m.range.first > pos) out.add(Run(text.substring(pos, m.range.first)))
            val (b, it, c) = Triple(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            when {
                b.isNotEmpty() -> out.add(Run(b, bold = true))
                it.isNotEmpty() -> out.add(Run(it, italic = true))
                c.isNotEmpty() -> out.add(Run(c, mono = true))
            }
            pos = m.range.last + 1
        }
        if (pos < text.length) out.add(Run(text.substring(pos)))
        return out.ifEmpty { listOf(Run(text)) }
    }

    fun plain(text: String): String =
        text.replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
            .replace(Regex("\\*(.+?)\\*"), "$1")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("\\[([^\\]]+)\\]\\([^)]*\\)"), "$1")

    // ---------------- DOCX ----------------

    private fun xml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun runXml(r: Run): String {
        val props = buildString {
            if (r.bold) append("<w:b/>")
            if (r.italic) append("<w:i/>")
            if (r.mono) append("<w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/><w:sz w:val=\"20\"/>")
        }
        val rPr = if (props.isEmpty()) "" else "<w:rPr>$props</w:rPr>"
        return "<w:r>$rPr<w:t xml:space=\"preserve\">${xml(r.text)}</w:t></w:r>"
    }

    private fun paraXml(runsXml: String, style: String? = null, indent: Int = 0): String {
        val pPr = buildString {
            if (style != null) append("<w:pStyle w:val=\"$style\"/>")
            if (indent > 0) append("<w:ind w:left=\"$indent\"/>")
        }
        val pr = if (pPr.isEmpty()) "" else "<w:pPr>$pPr</w:pPr>"
        return "<w:p>$pr$runsXml</w:p>"
    }

    /** Build a valid .docx (OOXML zip) from markdown-lite content. */
    fun docx(title: String, markdown: String): ByteArray {
        val body = StringBuilder()
        if (title.isNotBlank()) body.append(paraXml(runXml(Run(title, bold = true)), style = "Title"))
        for (b in parse(markdown)) {
            when (b) {
                is Block.Heading -> {
                    val style = when (b.level) { 1 -> "Heading1"; 2 -> "Heading2"; else -> "Heading3" }
                    body.append(paraXml(runXml(Run(plain(b.text))), style = style))
                }
                is Block.Bullet -> {
                    val prefix = if (b.ordered) "${b.number}. " else "•  "
                    val rs = runXml(Run(prefix)) + runs(b.text).joinToString("") { runXml(it) }
                    body.append(paraXml(rs, indent = 360))
                }
                is Block.Para -> body.append(paraXml(runs(b.text).joinToString("") { runXml(it) }))
                is Block.Code -> b.lines.forEach { l ->
                    body.append(paraXml(runXml(Run(l.ifEmpty { " " }, mono = true)), indent = 360))
                }
                Block.Rule -> body.append("<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"1\" w:color=\"999999\"/></w:pBdr></w:pPr></w:p>")
            }
        }
        val document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:body>$body<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
            "<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\"/></w:sectPr></w:body></w:document>"

        val styles = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/><w:sz w:val=\"22\"/></w:rPr></w:rPrDefault></w:docDefaults>" +
            styleDef("Title", "Title", 40, true) +
            styleDef("Heading1", "heading 1", 30, true) +
            styleDef("Heading2", "heading 2", 26, true) +
            styleDef("Heading3", "heading 3", 24, true) +
            "</w:styles>"

        val contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
            "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
            "</Types>"

        val rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
            "</Relationships>"

        val docRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
            "</Relationships>"

        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            fun entry(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            entry("[Content_Types].xml", contentTypes)
            entry("_rels/.rels", rels)
            entry("word/document.xml", document)
            entry("word/styles.xml", styles)
            entry("word/_rels/document.xml.rels", docRels)
        }
        return bos.toByteArray()
    }

    private fun styleDef(id: String, name: String, halfPt: Int, bold: Boolean): String =
        "<w:style w:type=\"paragraph\" w:styleId=\"$id\"><w:name w:val=\"$name\"/>" +
        "<w:pPr><w:spacing w:before=\"240\" w:after=\"120\"/><w:outlineLvl w:val=\"${if (id == "Title") 0 else id.last() - '1'}\"/></w:pPr>" +
        "<w:rPr>${if (bold) "<w:b/>" else ""}<w:sz w:val=\"$halfPt\"/></w:rPr></w:style>"
}