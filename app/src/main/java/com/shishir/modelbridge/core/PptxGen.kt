package com.shishir.modelbridge.core

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-Kotlin PowerPoint (.pptx) generator — a valid OOXML package with no
 * external libraries. Supports title/section/content slides, bullet lists,
 * paragraphs and embedded PNG/JPEG images (full-width or side-by-side).
 * 16:9 slides, clean black/white design with a blue accent.
 */
object PptxGen {

    data class Slide(
        val title: String = "",
        val subtitle: String = "",
        val bullets: List<String> = emptyList(),
        val text: String = "",
        val image: ByteArray? = null,
        val imageIsJpeg: Boolean = false,
        val chart: Chart? = null
    )

    /** Native editable PowerPoint chart (bar / line / pie) with an embedded workbook. */
    data class Chart(
        val type: String = "bar",                 // bar | line | pie
        val categories: List<String> = emptyList(),
        val values: List<Double> = emptyList(),
        val seriesName: String = "Value"
    )

    // 16:9 slide, EMU (914400 per inch)
    private const val W = 12192000L
    private const val H = 6858000L
    private const val M = 600000L                     // margin
    private const val NS = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
        "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
        "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""

    private fun xml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
        // strip control chars illegal in XML 1.0
        .replace(Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]"), "")

    /** PNG/JPEG pixel dimensions without any Android dependency. */
    fun imageSize(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size >= 24 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()) {
            fun be(o: Int) = ((bytes[o].toInt() and 255) shl 24) or ((bytes[o + 1].toInt() and 255) shl 16) or
                ((bytes[o + 2].toInt() and 255) shl 8) or (bytes[o + 3].toInt() and 255)
            return be(16) to be(20)
        }
        if (bytes.size > 4 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
            var i = 2
            while (i + 9 < bytes.size) {
                if (bytes[i] != 0xFF.toByte()) { i++; continue }
                val marker = bytes[i + 1].toInt() and 255
                if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                    val h = ((bytes[i + 5].toInt() and 255) shl 8) or (bytes[i + 6].toInt() and 255)
                    val w = ((bytes[i + 7].toInt() and 255) shl 8) or (bytes[i + 8].toInt() and 255)
                    return w to h
                }
                val len = ((bytes[i + 2].toInt() and 255) shl 8) or (bytes[i + 3].toInt() and 255)
                i += 2 + len
            }
        }
        return null
    }

    fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()

    // ---------------- shape helpers ----------------

    private fun para(text: String, size: Int, bold: Boolean, color: String, bullet: Boolean, align: String = "l", spaceBefore: Int = 0): String {
        val bu = if (bullet) "<a:buFont typeface=\"Arial\"/><a:buChar char=\"&#8226;\"/>" else "<a:buNone/>"
        val spc = if (spaceBefore > 0) "<a:spcBef><a:spcPts val=\"$spaceBefore\"/></a:spcBef>" else ""
        val mar = if (bullet) " marL=\"228600\" indent=\"-228600\"" else ""
        return "<a:p><a:pPr algn=\"$align\"$mar>$spc$bu</a:pPr>" +
            "<a:r><a:rPr lang=\"en-US\" sz=\"$size\" b=\"${if (bold) 1 else 0}\" dirty=\"0\">" +
            "<a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill><a:latin typeface=\"Calibri\"/></a:rPr>" +
            "<a:t>${xml(text)}</a:t></a:r></a:p>"
    }

    private fun textBox(id: Int, name: String, x: Long, y: Long, cx: Long, cy: Long, paras: String, anchor: String = "t"): String =
        "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"$name\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>" +
        "<p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
        "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>" +
        "<p:txBody><a:bodyPr wrap=\"square\" rtlCol=\"0\" anchor=\"$anchor\"><a:normAutofit/></a:bodyPr><a:lstStyle/>$paras</p:txBody></p:sp>"

    private fun rect(id: Int, x: Long, y: Long, cx: Long, cy: Long, color: String): String =
        "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"Accent\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>" +
        "<p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
        "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr>" +
        "<p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:endParaRPr lang=\"en-US\"/></a:p></p:txBody></p:sp>"

    private fun picture(id: Int, x: Long, y: Long, cx: Long, cy: Long, relId: String): String =
        "<p:pic><p:nvPicPr><p:cNvPr id=\"$id\" name=\"Image\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>" +
        "<p:blipFill><a:blip r:embed=\"$relId\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>" +
        "<p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>" +
        "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>"

    /** Fit image inside a box, preserving aspect ratio, centered. */
    private fun fit(imgW: Int, imgH: Int, boxX: Long, boxY: Long, boxW: Long, boxH: Long): LongArray {
        if (imgW <= 0 || imgH <= 0) return longArrayOf(boxX, boxY, boxW, boxH)
        val scale = minOf(boxW.toDouble() / imgW, boxH.toDouble() / imgH)
        val w = (imgW * scale).toLong(); val h = (imgH * scale).toLong()
        return longArrayOf(boxX + (boxW - w) / 2, boxY + (boxH - h) / 2, w, h)
    }

    private fun bg(color: String): String =
        "<p:bg><p:bgPr><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>"

    // ---------------- native charts ----------------

    private const val CNS = "xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\""

    private fun chartFrame(id: Int, x: Long, y: Long, cx: Long, cy: Long, relId: String): String =
        "<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"$id\" name=\"Chart\"/><p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr>" +
        "<p:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></p:xfrm>" +
        "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/chart\">" +
        "<c:chart $CNS xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" r:id=\"$relId\"/>" +
        "</a:graphicData></a:graphic></p:graphicFrame>"

    /** Valid DrawingML chart with cached data + formula refs to the embedded workbook. */
    fun chartXml(ch: Chart): String {
        val n = minOf(ch.categories.size, ch.values.size)
        val cats = ch.categories.take(n)
        val vals = ch.values.take(n)
        val catPts = cats.mapIndexed { i, c -> "<c:pt idx=\"$i\"><c:v>${xml(c)}</c:v></c:pt>" }.joinToString("")
        val valPts = vals.mapIndexed { i, v -> "<c:pt idx=\"$i\"><c:v>$v</c:v></c:pt>" }.joinToString("")
        val isPie = ch.type.lowercase() == "pie"
        // Pie slices need explicit per-point fills — varyColors alone renders no fill
        // in some PowerPoint versions. Cycle the theme accent palette.
        val palette = listOf("3B82F6", "10B981", "F59E0B", "EF4444", "8B5CF6", "06B6D4")
        val dPts = if (isPie) (0 until n).joinToString("") { i ->
            "<c:dPt><c:idx val=\"$i\"/><c:bubble3D val=\"0\"/><c:spPr>" +
            "<a:solidFill><a:srgbClr val=\"${palette[i % palette.size]}\"/></a:solidFill><a:ln><a:noFill/></a:ln></c:spPr></c:dPt>"
        } else ""
        // Series-level fill guarantees visible slices; per-point dPt fills give each
        // slice its own accent color (PowerPoint versions that ignore dPt still show
        // a solid pie instead of an invisible one).
        val spPr = "<c:spPr><a:solidFill><a:srgbClr val=\"3B82F6\"/></a:solidFill><a:ln><a:noFill/></a:ln></c:spPr>"
        val ser = "<c:ser><c:idx val=\"0\"/><c:order val=\"0\"/><c:tx><c:v>${xml(ch.seriesName)}</c:v></c:tx>" +
            spPr + dPts +
            "<c:cat><c:strRef><c:f>Sheet1!\$A\$2:\$A\$${n + 1}</c:f><c:strCache><c:ptCount val=\"$n\"/>$catPts</c:strCache></c:strRef></c:cat>" +
            "<c:val><c:numRef><c:f>Sheet1!\$B\$2:\$B\$${n + 1}</c:f><c:numCache><c:formatCode>General</c:formatCode><c:ptCount val=\"$n\"/>$valPts</c:numCache></c:numRef></c:val></c:ser>"
        val axes = "<c:axId val=\"111111111\"/><c:axId val=\"222222222\"/>"
        val catAx = "<c:catAx><c:axId val=\"111111111\"/><c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:crossAx val=\"222222222\"/></c:catAx>"
        val valAx = "<c:valAx><c:axId val=\"222222222\"/><c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:majorGridlines/><c:crossAx val=\"111111111\"/></c:valAx>"
        val plot = when (ch.type.lowercase()) {
            "pie" -> "<c:pieChart><c:varyColors val=\"1\"/>$ser" +
                "<c:dLbls><c:showLegendKey val=\"0\"/><c:showVal val=\"0\"/><c:showCatName val=\"1\"/><c:showSerName val=\"0\"/><c:showPercent val=\"1\"/><c:showBubbleSize val=\"0\"/></c:dLbls></c:pieChart>"
            "line" -> "<c:lineChart><c:grouping val=\"standard\"/><c:varyColors val=\"0\"/>$ser<c:marker val=\"1\"/>$axes</c:lineChart>$catAx$valAx"
            else -> "<c:barChart><c:barDir val=\"col\"/><c:grouping val=\"clustered\"/><c:varyColors val=\"0\"/>$ser<c:gapWidth val=\"60\"/>$axes</c:barChart>$catAx$valAx"
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<c:chartSpace $CNS xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
            "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
            "<c:chart><c:autoTitleDeleted val=\"1\"/><c:plotArea><c:layout/>$plot</c:plotArea>" +
            "<c:legend><c:legendPos val=\"b\"/><c:overlay val=\"0\"/></c:legend><c:plotVisOnly val=\"1\"/></c:chart>" +
            "<c:externalData r:id=\"rId1\"><c:autoUpdate val=\"0\"/></c:externalData></c:chartSpace>"
    }

    /** Minimal workbook backing the chart so PowerPoint can edit the data natively. */
    fun chartWorkbook(ch: Chart): ByteArray {
        val n = minOf(ch.categories.size, ch.values.size)
        val rows = mutableListOf(listOf("Category", ch.seriesName))
        for (i in 0 until n) rows.add(listOf(ch.categories[i], ch.values[i].toString()))
        return DocsX.xlsx(listOf("Sheet1" to rows))
    }

    private const val TREE_OPEN = "<p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
        "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"

    // ---------------- slide rendering ----------------

    private fun slideXml(s: Slide, hasImageRel: Boolean, hasChartRel: Boolean = false): String {
        val isTitle = s.subtitle.isNotBlank() && s.bullets.isEmpty() && s.text.isBlank() && s.image == null && s.chart == null
        val isSection = !isTitle && s.bullets.isEmpty() && s.text.isBlank() && s.image == null && s.chart == null
        val body = StringBuilder()
        var id = 2
        when {
            isTitle -> {
                body.append(rect(id++, M, 2650000, 140000, 1500000, "3B82F6"))
                body.append(textBox(id++, "Title", M + 340000, 2500000, W - 2 * M - 500000, 1300000,
                    para(DocGen.plain(s.title), 4000, true, "FFFFFF", false), "ctr"))
                body.append(textBox(id++, "Subtitle", M + 340000, 3950000, W - 2 * M - 500000, 900000,
                    para(DocGen.plain(s.subtitle), 1800, false, "A1A1AA", false)))
            }
            isSection -> {
                body.append(rect(id++, M, 3050000, 140000, 900000, "3B82F6"))
                body.append(textBox(id++, "Title", M + 340000, 2900000, W - 2 * M - 500000, 1200000,
                    para(DocGen.plain(s.title), 3200, true, "FFFFFF", false), "ctr"))
            }
            else -> {
                // content header
                body.append(textBox(id++, "Title", M, 420000, W - 2 * M, 900000,
                    para(DocGen.plain(s.title), 2600, true, "111113", false)))
                body.append(rect(id++, M, 1380000, 900000, 45000, "3B82F6"))
                val hasText = s.bullets.isNotEmpty() || s.text.isNotBlank()
                val hasVisual = s.image != null || s.chart != null
                val textW = if (hasVisual && hasText) 5300000L else W - 2 * M
                if (s.bullets.isNotEmpty()) {
                    val paras = s.bullets.joinToString("") { para(DocGen.plain(it), 1700, false, "27272A", true, spaceBefore = 700) }
                    body.append(textBox(id++, "Body", M, 1700000, textW, H - 1700000 - M, paras))
                } else if (s.text.isNotBlank()) {
                    val paras = s.text.split("\n").filter { it.isNotBlank() }
                        .joinToString("") { para(DocGen.plain(it), 1700, false, "27272A", false, spaceBefore = 700) }
                    body.append(textBox(id++, "Body", M, 1700000, textW, H - 1700000 - M, paras))
                }
                if (s.image != null && hasImageRel) {
                    val dims = imageSize(s.image)
                    val boxX = if (hasText) 6300000L else M
                    val boxW = if (hasText) W - M - 6300000L else W - 2 * M
                    val boxY = if (hasText) 1700000L else 1650000L
                    val boxH = H - boxY - M
                    val (w, h) = (dims ?: (4 to 3))
                    val f = fit(w, h, boxX, boxY, boxW, boxH)
                    body.append(picture(id++, f[0], f[1], f[2], f[3], "rId2"))
                }
                if (s.chart != null && hasChartRel) {
                    val boxX = if (hasText) 6300000L else M
                    val boxW = if (hasText) W - M - 6300000L else W - 2 * M
                    val boxY = if (hasText) 1700000L else 1650000L
                    val boxH = H - boxY - M
                    body.append(chartFrame(id++, boxX, boxY, boxW, boxH, "rId3"))
                }
            }
        }
        val background = if (isTitle || isSection) bg("111113") else bg("FFFFFF")
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<p:sld $NS><p:cSld>$background$TREE_OPEN$body</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
    }

    // ---------------- package ----------------

    fun build(slides: List<Slide>): ByteArray {
        require(slides.isNotEmpty()) { "at least one slide is required" }
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            fun entry(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
            fun entryBytes(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }

            val n = slides.size
            val overrides = StringBuilder()
            val slideIds = StringBuilder()
            val presRels = StringBuilder()
            var mediaCount = 0
            val mediaExt = mutableMapOf<Int, String>()   // slide index -> ext
            var chartCount = 0
            val chartIdx = mutableMapOf<Int, Int>()      // slide index -> chart number

            for (i in 0 until n) {
                overrides.append("<Override PartName=\"/ppt/slides/slide${i + 1}.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>")
                slideIds.append("<p:sldId id=\"${256 + i}\" r:id=\"rId${i + 2}\"/>")
                presRels.append("<Relationship Id=\"rId${i + 2}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide${i + 1}.xml\"/>")
                val img = slides[i].image
                if (img != null && imageSize(img) != null) {
                    mediaCount++
                    val ext = if (isJpeg(img)) "jpeg" else "png"
                    mediaExt[i] = ext
                    entryBytes("ppt/media/image$mediaCount.$ext", img)
                }
                val ch = slides[i].chart
                if (ch != null && ch.categories.isNotEmpty() && ch.values.isNotEmpty()) {
                    chartCount++
                    chartIdx[i] = chartCount
                    overrides.append("<Override PartName=\"/ppt/charts/chart$chartCount.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.drawingml.chart+xml\"/>")
                    entry("ppt/charts/chart$chartCount.xml", chartXml(ch))
                    entryBytes("ppt/embeddings/chart$chartCount.xlsx", chartWorkbook(ch))
                    entry("ppt/charts/_rels/chart$chartCount.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/package\" Target=\"../embeddings/chart$chartCount.xlsx\"/>" +
                        "</Relationships>")
                }
            }

            entry("[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Default Extension=\"png\" ContentType=\"image/png\"/>" +
                "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" +
                "<Default Extension=\"xlsx\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet\"/>" +
                "<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>" +
                "<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>" +
                "<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>" +
                "<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>" +
                "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>" +
                "<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>" +
                overrides + "</Types>")

            entry("_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"ppt/presentation.xml\"/>" +
                "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>" +
                "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties\" Target=\"docProps/app.xml\"/>" +
                "</Relationships>")

            entry("docProps/core.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">" +
                "<dc:creator>ModelBridge Agent</dc:creator><cp:lastModifiedBy>ModelBridge Agent</cp:lastModifiedBy></cp:coreProperties>")
            entry("docProps/app.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\">" +
                "<Application>ModelBridge</Application><Slides>$n</Slides></Properties>")

            entry("ppt/presentation.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<p:presentation $NS>" +
                "<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst>" +
                "<p:sldIdLst>$slideIds</p:sldIdLst>" +
                "<p:sldSz cx=\"$W\" cy=\"$H\"/><p:notesSz cx=\"$H\" cy=\"$W\"/></p:presentation>")

            entry("ppt/_rels/presentation.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>" +
                presRels +
                "<Relationship Id=\"rId${n + 2}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"theme/theme1.xml\"/>" +
                "</Relationships>")

            entry("ppt/slideMasters/slideMaster1.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<p:sldMaster $NS><p:cSld>${bg("FFFFFF")}$TREE_OPEN</p:spTree></p:cSld>" +
                "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>" +
                "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>")
            entry("ppt/slideMasters/_rels/slideMaster1.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>" +
                "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"../theme/theme1.xml\"/>" +
                "</Relationships>")

            entry("ppt/slideLayouts/slideLayout1.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<p:sldLayout $NS type=\"blank\" preserve=\"1\"><p:cSld name=\"Blank\">$TREE_OPEN</p:spTree></p:cSld>" +
                "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>")
            entry("ppt/slideLayouts/_rels/slideLayout1.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"../slideMasters/slideMaster1.xml\"/>" +
                "</Relationships>")

            entry("ppt/theme/theme1.xml", theme())

            var mediaIdx = 0
            for (i in 0 until n) {
                val ext = mediaExt[i]
                val hasImg = ext != null
                if (hasImg) mediaIdx++
                val ci = chartIdx[i]
                entry("ppt/slides/slide${i + 1}.xml", slideXml(slides[i], hasImg, ci != null))
                val imgRel = if (hasImg)
                    "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"../media/image$mediaIdx.$ext\"/>" else ""
                val chartRel = if (ci != null)
                    "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart\" Target=\"../charts/chart$ci.xml\"/>" else ""
                entry("ppt/slides/_rels/slide${i + 1}.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
                    "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>" +
                    imgRel + chartRel + "</Relationships>")
            }
        }
        return bos.toByteArray()
    }

    private fun theme(): String {
        fun fill(color: String) = "<a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill>"
        val scheme = "<a:clrScheme name=\"ModelBridge\">" +
            "<a:dk1><a:srgbClr val=\"111113\"/></a:dk1><a:lt1><a:srgbClr val=\"FFFFFF\"/></a:lt1>" +
            "<a:dk2><a:srgbClr val=\"27272A\"/></a:dk2><a:lt2><a:srgbClr val=\"F4F4F5\"/></a:lt2>" +
            "<a:accent1><a:srgbClr val=\"3B82F6\"/></a:accent1><a:accent2><a:srgbClr val=\"10B981\"/></a:accent2>" +
            "<a:accent3><a:srgbClr val=\"F59E0B\"/></a:accent3><a:accent4><a:srgbClr val=\"EF4444\"/></a:accent4>" +
            "<a:accent5><a:srgbClr val=\"8B5CF6\"/></a:accent5><a:accent6><a:srgbClr val=\"06B6D4\"/></a:accent6>" +
            "<a:hlink><a:srgbClr val=\"3B82F6\"/></a:hlink><a:folHlink><a:srgbClr val=\"8B5CF6\"/></a:folHlink></a:clrScheme>"
        val fonts = "<a:fontScheme name=\"ModelBridge\">" +
            "<a:majorFont><a:latin typeface=\"Calibri Light\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont>" +
            "<a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:minorFont></a:fontScheme>"
        val fmt = "<a:fmtScheme name=\"Office\">" +
            "<a:fillStyleLst>${fill("FFFFFF")}${fill("FFFFFF")}${fill("FFFFFF")}</a:fillStyleLst>" +
            "<a:lnStyleLst>" +
            "<a:ln w=\"6350\" cap=\"flat\" cmpd=\"sng\" algn=\"ctr\">${fill("111113")}<a:prstDash val=\"solid\"/></a:ln>" +
            "<a:ln w=\"12700\" cap=\"flat\" cmpd=\"sng\" algn=\"ctr\">${fill("111113")}<a:prstDash val=\"solid\"/></a:ln>" +
            "<a:ln w=\"19050\" cap=\"flat\" cmpd=\"sng\" algn=\"ctr\">${fill("111113")}<a:prstDash val=\"solid\"/></a:ln>" +
            "</a:lnStyleLst>" +
            "<a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>" +
            "<a:bgFillStyleLst>${fill("FFFFFF")}${fill("FFFFFF")}${fill("FFFFFF")}</a:bgFillStyleLst></a:fmtScheme>"
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"ModelBridge\">" +
            "<a:themeElements>$scheme$fonts$fmt</a:themeElements></a:theme>"
    }
}