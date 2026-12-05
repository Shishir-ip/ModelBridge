package com.shishir.modelbridge.core

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Spreadsheet (XLSX/CSV) and e-book (EPUB) generation — pure JVM, same ZIP-of-XML approach as DOCX/PPTX. */
object DocsX {

    private fun xml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun zip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((name, bytes) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    // ---------------- CSV ----------------
    fun csv(rows: List<List<String>>): ByteArray =
        rows.joinToString("\r\n") { row ->
            row.joinToString(",") { cell ->
                if (cell.any { it == ',' || it == '"' || it == '\n' || it == '\r' })
                    "\"" + cell.replace("\"", "\"\"") + "\""
                else cell
            }
        }.toByteArray(Charsets.UTF_8)

    // ---------------- XLSX ----------------
    /** sheets: name -> rows of cell strings. Numbers stay numbers when parseable. */
    fun xlsx(sheets: List<Pair<String, List<List<String>>>>): ByteArray {
        require(sheets.isNotEmpty()) { "At least one sheet is required" }
        val safe = sheets.map { (n, r) -> (if (n.isBlank()) "Sheet" else n).take(31) to r }
        val entries = mutableListOf<Pair<String, ByteArray>>()
        entries += "[Content_Types].xml" to (
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
            safe.indices.joinToString("") { i ->
                "<Override PartName=\"/xl/worksheets/sheet${i + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
            } +
            "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
            "</Types>").toByteArray()
        entries += "_rels/.rels" to (
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>" +
            "</Relationships>").toByteArray()
        entries += "xl/workbook.xml" to (
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
            "<sheets>" + safe.indices.joinToString("") { i ->
                "<sheet name=\"${xml(safe[i].first)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>"
            } + "</sheets></workbook>").toByteArray()
        entries += "xl/_rels/workbook.xml.rels" to (
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            safe.indices.joinToString("") { i ->
                "<Relationship Id=\"rId${i + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet${i + 1}.xml\"/>"
            } +
            "<Relationship Id=\"rId${safe.size + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
            "</Relationships>").toByteArray()
        entries += "xl/styles.xml" to (
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
            "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
            "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>" +
            "</styleSheet>").toByteArray()
        safe.forEachIndexed { i, (_, rows) ->
            val sb = StringBuilder(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>"
            )
            rows.forEachIndexed { r, row ->
                sb.append("<row r=\"${r + 1}\">")
                row.forEachIndexed { c, cell ->
                    val ref = colName(c) + (r + 1)
                    val num = cell.toDoubleOrNull()
                    if (num != null && cell.matches(Regex("-?\\d+(\\.\\d+)?"))) {
                        sb.append("<c r=\"$ref\"><v>$num</v></c>")
                    } else {
                        val style = if (r == 0) " s=\"1\"" else ""
                        sb.append("<c r=\"$ref\"$style t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(cell)}</t></is></c>")
                    }
                }
                sb.append("</row>")
            }
            sb.append("</sheetData></worksheet>")
            entries += "xl/worksheets/sheet${i + 1}.xml" to sb.toString().toByteArray()
        }
        return zip(entries)
    }

    fun colName(index: Int): String {
        var i = index
        val sb = StringBuilder()
        while (true) {
            sb.insert(0, ('A' + i % 26))
            i = i / 26 - 1
            if (i < 0) break
        }
        return sb.toString()
    }

    // ---------------- EPUB ----------------
    /** chapters: title -> markdown body. Produces a valid EPUB 3 with nav + NCX for older readers. */
    fun epub(title: String, author: String, chapters: List<Pair<String, String>>): ByteArray {
        require(chapters.isNotEmpty()) { "At least one chapter is required" }
        val uid = "urn:uuid:" + java.util.UUID.randomUUID()
        val entries = mutableListOf<Pair<String, ByteArray>>()
        entries += "mimetype" to "application/epub+zip".toByteArray()
        entries += "META-INF/container.xml" to (
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">" +
            "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>").toByteArray()
        val manifest = StringBuilder()
        val spine = StringBuilder()
        chapters.forEachIndexed { i, (chTitle, body) ->
            val id = "ch${i + 1}"
            manifest.append("<item id=\"$id\" href=\"$id.xhtml\" media-type=\"application/xhtml+xml\"/>")
            spine.append("<itemref idref=\"$id\"/>")
            val html = StringBuilder(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">" +
                "<head><title>${xml(chTitle)}</title><link rel=\"stylesheet\" type=\"text/css\" href=\"style.css\"/></head><body>" +
                "<h1>${xml(chTitle)}</h1>"
            )
            for (b in DocGen.parse(body)) when (b) {
                is DocGen.Block.Heading -> html.append("<h${(b.level + 1).coerceAtMost(6)}>${xml(DocGen.plain(b.text))}</h${(b.level + 1).coerceAtMost(6)}>")
                is DocGen.Block.Bullet -> html.append("<p>${if (b.ordered) "${b.number}. " else "• "}${xml(DocGen.plain(b.text))}</p>")
                is DocGen.Block.Para -> html.append("<p>${inlineRuns(b.text)}</p>")
                is DocGen.Block.Code -> html.append("<pre>${xml(b.lines.joinToString("\n"))}</pre>")
                DocGen.Block.Rule -> html.append("<hr/>")
            }
            html.append("</body></html>")
            entries += "OEBPS/$id.xhtml" to html.toString().toByteArray()
        }
        entries += "OEBPS/style.css" to (
            "body{font-family:serif;line-height:1.6;margin:1em}h1,h2,h3{font-family:sans-serif}" +
            "pre{background:#f4f4f5;padding:0.6em;overflow-x:auto;font-size:0.85em}p{margin:0.6em 0}").toByteArray()
        val nav = StringBuilder(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">" +
            "<head><title>Contents</title></head><body><nav epub:type=\"toc\"><h1>Contents</h1><ol>"
        )
        chapters.forEachIndexed { i, (t, _) -> nav.append("<li><a href=\"ch${i + 1}.xhtml\">${xml(t)}</a></li>") }
        nav.append("</ol></nav></body></html>")
        entries += "OEBPS/nav.xhtml" to nav.toString().toByteArray()
        val ncx = StringBuilder(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><head><meta name=\"dtb:uid\" content=\"$uid\"/></head>" +
            "<docTitle><text>${xml(title)}</text></docTitle><navMap>"
        )
        chapters.forEachIndexed { i, (t, _) ->
            ncx.append("<navPoint id=\"n${i + 1}\" playOrder=\"${i + 1}\"><navLabel><text>${xml(t)}</text></navLabel><content src=\"ch${i + 1}.xhtml\"/></navPoint>")
        }
        ncx.append("</navMap></ncx>")
        entries += "OEBPS/toc.ncx" to ncx.toString().toByteArray()
        entries += "OEBPS/content.opf" to (
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"pub-id\">" +
            "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">" +
            "<dc:identifier id=\"pub-id\">$uid</dc:identifier><dc:title>${xml(title)}</dc:title>" +
            "<dc:creator>${xml(author)}</dc:creator><dc:language>en</dc:language>" +
            "<meta property=\"dcterms:modified\">${java.time.Instant.now().toString().substring(0, 19)}Z</meta>" +
            "</metadata><manifest>" +
            "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>" +
            "<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>" +
            "<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>" + manifest +
            "</manifest><spine toc=\"ncx\">" + spine + "</spine></package>").toByteArray()
        return zip(entries)
    }

    private fun inlineRuns(text: String): String =
        DocGen.runs(text).joinToString("") { r ->
            val t = xml(r.text)
            when {
                r.bold && r.italic -> "<b><i>$t</i></b>"
                r.bold -> "<b>$t</b>"
                r.italic -> "<i>$t</i>"
                r.mono -> "<code>$t</code>"
                else -> t
            }
        }
}