package com.example.data

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Xml
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@Immutable
data class SheetData(
    val name: String,
    val rows: List<List<String>>
)

@Immutable
data class SlideData(
    val title: String,
    val body: String,
    val themeId: String = SlideThemePreset.CORAL.id,
    val layout: SlideLayoutType = SlideLayoutType.TITLE_AND_BODY,
    val notes: String = ""
)

object OfficeDocumentEngine {

    // ========================== DOCX (OOXML) ==========================

    suspend fun readDocxText(file: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val docXmlBytes = ZipFile(file).use { zf ->
                val entry = zf.getEntry("word/document.xml")
                    ?: error("Struktur word/document.xml tidak ditemukan dalam DOCX")
                zf.getInputStream(entry).use { it.readBytes() }
            }
            parseDocxXml(docXmlBytes)
        }
    }

    private fun parseDocxXml(xmlBytes: ByteArray): String {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        val paragraphs = mutableListOf<String>()
        val currentParagraph = StringBuilder()
        var inParagraph = false
        var inText = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = localTag(parser.name)
                    when (tag) {
                        "p" -> {
                            inParagraph = true
                            currentParagraph.setLength(0)
                        }
                        "t" -> inText = true
                        "tab" -> if (inParagraph) currentParagraph.append('\t')
                        "br" -> if (inParagraph) currentParagraph.append('\n')
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inText && inParagraph) {
                        currentParagraph.append(parser.text ?: "")
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = localTag(parser.name)
                    when (tag) {
                        "t" -> inText = false
                        "p" -> {
                            paragraphs.add(currentParagraph.toString())
                            inParagraph = false
                        }
                    }
                }
            }
            event = parser.next()
        }
        return paragraphs.joinToString("\n")
    }

    suspend fun readRichDocx(file: File): Result<List<DocParagraph>> = withContext(Dispatchers.IO) {
        runCatching {
            val docXmlBytes = runCatching {
                ZipFile(file).use { zf ->
                    val entry = zf.getEntry("word/document.xml")
                        ?: error("Struktur word/document.xml tidak ditemukan")
                    zf.getInputStream(entry).use { it.readBytes() }
                }
            }.getOrNull()

            if (docXmlBytes != null) {
                val parsed = parseRichDocxXml(docXmlBytes)
                if (parsed.isNotEmpty()) parsed else listOf(DocParagraph(id = 1L, text = ""))
            } else if (DocumentVisualExtractor.isRawImageFile(file)) {
                listOf(
                    DocParagraph(
                        id = 1L,
                        text = ""
                    )
                )
            } else {
                // Graceful fallback if user opens a plain text or renamed file in Word editor
                val plain = file.readText(Charsets.UTF_8)
                plain.replace("\r\n", "\n").split("\n").mapIndexed { idx, line ->
                    DocParagraph(id = idx + 1L, text = line)
                }.ifEmpty { listOf(DocParagraph(id = 1L, text = "")) }
            }
        }
    }

    private fun parseRichDocxXml(xmlBytes: ByteArray): List<DocParagraph> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        val paragraphs = mutableListOf<DocParagraph>()
        var nextId = 1L
        val currentText = StringBuilder()

        var inParagraph = false
        var inPPr = false
        var inRPr = false
        var inText = false
        var inTableRow = false
        val tableRowCells = mutableListOf<String>()

        var pBold = false
        var pItalic = false
        var pUnderline = false
        var pStrike = false
        var pFontSizeSp = 14
        var pAlignment = DocAlignment.LEFT
        var pHeading = 0
        var pColorHex: String? = null
        var pHighlightHex: String? = null
        var pListType = DocListType.NONE
        var pIsHr = false

        fun resetPara() {
            currentText.setLength(0)
            pBold = false
            pItalic = false
            pUnderline = false
            pStrike = false
            pFontSizeSp = 14
            pAlignment = DocAlignment.LEFT
            pHeading = 0
            pColorHex = null
            pHighlightHex = null
            pListType = DocListType.NONE
            pIsHr = false
        }

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = localTag(parser.name)
                    when (tag) {
                        "tr" -> {
                            inTableRow = true
                            tableRowCells.clear()
                        }
                        "p" -> {
                            inParagraph = true
                            resetPara()
                        }
                        "pPr" -> if (inParagraph) inPPr = true
                        "rPr" -> if (inParagraph) inRPr = true
                        "pStyle" -> if (inPPr) {
                            val v = getXmlAttr(parser, "val")?.lowercase(Locale.ROOT).orEmpty()
                            when {
                                v.contains("title") || v.contains("heading1") || v == "1" -> {
                                    pHeading = 1; pBold = true; pFontSizeSp = 22
                                }
                                v.contains("heading2") || v == "2" -> {
                                    pHeading = 2; pBold = true; pFontSizeSp = 18
                                }
                                v.contains("heading3") || v == "3" -> {
                                    pHeading = 3; pBold = true; pFontSizeSp = 16
                                }
                                v.contains("list") -> pListType = DocListType.BULLET
                            }
                        }
                        "jc" -> if (inPPr) {
                            pAlignment = when (getXmlAttr(parser, "val")?.lowercase(Locale.ROOT)) {
                                "center" -> DocAlignment.CENTER
                                "right", "end" -> DocAlignment.RIGHT
                                "both", "distribute" -> DocAlignment.JUSTIFY
                                else -> DocAlignment.LEFT
                            }
                        }
                        "numPr" -> if (inPPr) {
                            if (pListType == DocListType.NONE) pListType = DocListType.BULLET
                        }
                        "pBdr" -> if (inPPr) {
                            pIsHr = true
                        }
                        "b" -> if (inRPr) {
                            val v = getXmlAttr(parser, "val")
                            if (v == null || (v != "0" && !v.equals("false", true))) pBold = true
                        }
                        "i" -> if (inRPr) {
                            val v = getXmlAttr(parser, "val")
                            if (v == null || (v != "0" && !v.equals("false", true))) pItalic = true
                        }
                        "u" -> if (inRPr) {
                            val v = getXmlAttr(parser, "val")
                            if (v == null || !v.equals("none", true)) pUnderline = true
                        }
                        "strike" -> if (inRPr) {
                            val v = getXmlAttr(parser, "val")
                            if (v == null || (v != "0" && !v.equals("false", true))) pStrike = true
                        }
                        "sz" -> if (inRPr) {
                            val halfPts = getXmlAttr(parser, "val")?.toIntOrNull()
                            if (halfPts != null && halfPts in 14..96) {
                                pFontSizeSp = (halfPts / 2).coerceIn(10, 36)
                            }
                        }
                        "color" -> if (inRPr) {
                            val v = getXmlAttr(parser, "val")
                            if (!v.isNullOrBlank() && !v.equals("auto", true) && v.length == 6) {
                                pColorHex = v.uppercase(Locale.ROOT)
                            }
                        }
                        "highlight" -> if (inRPr) {
                            val v = getXmlAttr(parser, "val")?.lowercase(Locale.ROOT)
                            pHighlightHex = wpsWordHighlightToHex(v)
                        }
                        "t" -> if (inParagraph) inText = true
                        "tab" -> if (inParagraph) currentText.append("    ")
                        "br" -> if (inParagraph) currentText.append('\n')
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inText && inParagraph) {
                        currentText.append(parser.text ?: "")
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = localTag(parser.name)
                    when (tag) {
                        "t" -> inText = false
                        "pPr" -> inPPr = false
                        "rPr" -> inRPr = false
                        "p" -> {
                            var rawText = currentText.toString()
                            if (inTableRow) {
                                if (rawText.isNotBlank()) tableRowCells.add(rawText.trim())
                            } else {
                                // Detect inline bullet/number markers saved by simple editors
                                if (pListType == DocListType.NONE) {
                                    when {
                                        rawText.startsWith("• ") -> {
                                            pListType = DocListType.BULLET
                                            rawText = rawText.removePrefix("• ")
                                        }
                                        Regex("^\\d+\\.\\s+").containsMatchIn(rawText) -> {
                                            pListType = DocListType.NUMBERED
                                            rawText = rawText.replaceFirst(Regex("^\\d+\\.\\s+"), "")
                                        }
                                    }
                                }
                                paragraphs.add(
                                    DocParagraph(
                                        id = nextId++,
                                        text = rawText,
                                        bold = pBold,
                                        italic = pItalic,
                                        underline = pUnderline,
                                        strikethrough = pStrike,
                                        fontSizeSp = pFontSizeSp,
                                        alignment = pAlignment,
                                        headingLevel = pHeading,
                                        textColorHex = pColorHex,
                                        highlightHex = pHighlightHex,
                                        listType = pListType,
                                        isHorizontalRule = pIsHr && rawText.isBlank()
                                    )
                                )
                            }
                            inParagraph = false
                        }
                        "tr" -> {
                            if (inTableRow && tableRowCells.isNotEmpty()) {
                                paragraphs.add(
                                    DocParagraph(
                                        id = nextId++,
                                        text = tableRowCells.joinToString("  |  "),
                                        fontSizeSp = 13
                                    )
                                )
                            }
                            inTableRow = false
                            tableRowCells.clear()
                        }
                    }
                }
            }
            event = parser.next()
        }
        return paragraphs
    }

    suspend fun writeRichDocx(file: File, paragraphsInput: List<DocParagraph>): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val paragraphs = paragraphsInput.ifEmpty { listOf(DocParagraph(id = 1L, text = "")) }
                val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
  <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
</Types>"""

                val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

                val docRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

                val stylesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:rPr><w:sz w:val="28"/></w:rPr></w:style>
  <w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:pPr><w:spacing w:before="240" w:after="120"/></w:pPr><w:rPr><w:b/><w:color w:val="1E4E8C"/><w:sz w:val="44"/></w:rPr></w:style>
  <w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:pPr><w:spacing w:before="200" w:after="80"/></w:pPr><w:rPr><w:b/><w:color w:val="2B579A"/><w:sz w:val="36"/></w:rPr></w:style>
  <w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:pPr><w:spacing w:before="160" w:after="60"/></w:pPr><w:rPr><w:b/><w:color w:val="334155"/><w:sz w:val="32"/></w:rPr></w:style>
</w:styles>"""

                var numberedCounter = 0
                val bodyXml = buildString {
                    for (p in paragraphs) {
                        if (p.listType == DocListType.NUMBERED) numberedCounter++ else numberedCounter = 0
                        append("<w:p>")
                        append("<w:pPr>")
                        when (p.headingLevel) {
                            1 -> append("<w:pStyle w:val=\"Heading1\"/>")
                            2 -> append("<w:pStyle w:val=\"Heading2\"/>")
                            3 -> append("<w:pStyle w:val=\"Heading3\"/>")
                        }
                        val jc = when (p.alignment) {
                            DocAlignment.CENTER -> "center"
                            DocAlignment.RIGHT -> "right"
                            DocAlignment.JUSTIFY -> "both"
                            DocAlignment.LEFT -> "left"
                        }
                        append("<w:jc w:val=\"$jc\"/>")
                        if (p.isHorizontalRule) {
                            append("<w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"1\" w:color=\"CBD5E1\"/></w:pBdr>")
                        }
                        append("<w:spacing w:after=\"120\" w:line=\"276\" w:lineRule=\"auto\"/>")
                        append("</w:pPr>")

                        val renderedText = when {
                            p.isHorizontalRule -> ""
                            p.listType == DocListType.BULLET -> "• ${p.text}"
                            p.listType == DocListType.NUMBERED -> "$numberedCounter. ${p.text}"
                            else -> p.text
                        }

                        if (renderedText.isNotEmpty() || !p.isHorizontalRule) {
                            append("<w:r><w:rPr>")
                            if (p.bold || p.headingLevel > 0) append("<w:b/>")
                            if (p.italic) append("<w:i/>")
                            if (p.underline) append("<w:u w:val=\"single\"/>")
                            if (p.strikethrough) append("<w:strike/>")
                            val halfPts = (p.effectiveFontSizeSp * 2).coerceIn(18, 72)
                            append("<w:sz w:val=\"$halfPts\"/><w:szCs w:val=\"$halfPts\"/>")
                            val hex = p.textColorHex?.takeIf { it.length == 6 }
                            if (hex != null) append("<w:color w:val=\"$hex\"/>")
                            val hl = hexToWordHighlightName(p.highlightHex)
                            if (hl != null) append("<w:highlight w:val=\"$hl\"/>")
                            append("</w:rPr><w:t xml:space=\"preserve\">")
                            append(escapeXml(renderedText))
                            append("</w:t></w:r>")
                        }
                        append("</w:p>")
                    }
                }

                val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
    $bodyXml
    <w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/></w:sectPr>
  </w:body>
</w:document>"""

                ZipOutputStream(BufferedOutputStream(FileOutputStream(file))).use { zos ->
                    putUtf8Entry(zos, "[Content_Types].xml", contentTypes)
                    putUtf8Entry(zos, "_rels/.rels", rootRels)
                    putUtf8Entry(zos, "word/_rels/document.xml.rels", docRels)
                    putUtf8Entry(zos, "word/styles.xml", stylesXml)
                    putUtf8Entry(zos, "word/document.xml", documentXml)
                }
                file
            }
        }

    suspend fun writeDocxText(file: File, text: String): Result<File> {
        val lines = if (text.isEmpty()) listOf("") else text.replace("\r\n", "\n").split("\n")
        val paragraphs = lines.mapIndexed { idx, line -> DocParagraph(id = idx + 1L, text = line) }
        return writeRichDocx(file, paragraphs)
    }

    suspend fun exportRichDocxToPdf(
        destFile: File,
        docTitle: String,
        paragraphs: List<DocParagraph>
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val pageWidth = 595
            val pageHeight = 842
            val marginH = 48
            val marginTop = 52
            val marginBottom = 50
            val contentWidth = pageWidth - marginH * 2

            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.GRAY
                textSize = 9.5f
            }
            val hrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(203, 213, 225)
                strokeWidth = 1.2f
            }

            val pdf = PdfDocument()
            try {
                var pageNum = 1
                var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                var canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                var cursorY = marginTop.toFloat()

                fun nextPage() {
                    canvas.drawText(
                        "$docTitle · Hal $pageNum",
                        marginH.toFloat(),
                        (pageHeight - 24).toFloat(),
                        footerPaint
                    )
                    pdf.finishPage(page)
                    pageNum++
                    page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                    canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    cursorY = marginTop.toFloat()
                }

                var numIdx = 0
                val safeParas = paragraphs.ifEmpty { listOf(DocParagraph(id = 1L, text = "")) }
                for (p in safeParas) {
                    if (p.listType == DocListType.NUMBERED) numIdx++ else numIdx = 0
                    if (p.isHorizontalRule) {
                        if (cursorY + 18f > pageHeight - marginBottom) nextPage()
                        cursorY += 8f
                        canvas.drawLine(marginH.toFloat(), cursorY, (pageWidth - marginH).toFloat(), cursorY, hrPaint)
                        cursorY += 12f
                        continue
                    }

                    val displayText = when (p.listType) {
                        DocListType.BULLET -> "•  ${p.text}"
                        DocListType.NUMBERED -> "$numIdx.  ${p.text}"
                        DocListType.NONE -> p.text
                    }.ifEmpty { " " }

                    val styleBits = when {
                        (p.bold || p.headingLevel > 0) && p.italic -> Typeface.BOLD_ITALIC
                        p.bold || p.headingLevel > 0 -> Typeface.BOLD
                        p.italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    }
                    val parsedColor = p.textColorHex?.let {
                        runCatching { Color.parseColor("#$it") }.getOrNull()
                    } ?: when (p.headingLevel) {
                        1 -> Color.rgb(30, 78, 140)
                        2 -> Color.rgb(43, 87, 154)
                        else -> Color.rgb(26, 32, 44)
                    }

                    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = parsedColor
                        textSize = (p.effectiveFontSizeSp * 0.85f).coerceIn(9.5f, 24f)
                        typeface = Typeface.create(Typeface.SANS_SERIF, styleBits)
                        isUnderlineText = p.underline
                        isStrikeThruText = p.strikethrough
                    }

                    val layoutAlign = when (p.alignment) {
                        DocAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
                        DocAlignment.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                        else -> Layout.Alignment.ALIGN_NORMAL
                    }

                    val layout = StaticLayout.Builder.obtain(displayText, 0, displayText.length, paint, contentWidth)
                        .setAlignment(layoutAlign)
                        .setLineSpacing(3.5f, 1.15f)
                        .build()

                    val blockH = layout.height.toFloat() + if (p.headingLevel > 0) 12f else 7f
                    if (cursorY + blockH > pageHeight - marginBottom && cursorY > marginTop + 20f) {
                        nextPage()
                    }

                    p.highlightHex?.let { hlHex ->
                        runCatching { Color.parseColor("#$hlHex") }.getOrNull()?.let { hlColor ->
                            val hlPaint = Paint().apply { color = hlColor }
                            canvas.drawRect(
                                marginH.toFloat() - 2f,
                                cursorY - 2f,
                                (pageWidth - marginH).toFloat() + 2f,
                                cursorY + layout.height + 2f,
                                hlPaint
                            )
                        }
                    }

                    canvas.save()
                    canvas.translate(marginH.toFloat(), cursorY)
                    layout.draw(canvas)
                    canvas.restore()
                    cursorY += blockH
                }

                canvas.drawText(
                    "$docTitle · Hal $pageNum",
                    marginH.toFloat(),
                    (pageHeight - 24).toFloat(),
                    footerPaint
                )
                pdf.finishPage(page)
                FileOutputStream(destFile).use { pdf.writeTo(it) }
            } finally {
                pdf.close()
            }
            destFile
        }
    }

    suspend fun exportSheetToPdf(destFile: File, sheet: SheetData): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val pageWidth = 842
                val pageHeight = 595
                val margin = 32f
                val maxCols = (sheet.rows.maxOfOrNull { r -> r.indexOfLast { it.isNotBlank() } + 1 } ?: 5)
                    .coerceIn(1, 10)
                val nonEmptyLastRow = (sheet.rows.indexOfLast { r -> r.any { it.isNotBlank() } } + 1)
                    .coerceAtLeast(1)
                val colW = (pageWidth - margin * 2) / maxCols
                val rowH = 22f

                val headerBg = Paint().apply { color = Color.rgb(232, 245, 233) }
                val borderPaint = Paint().apply {
                    color = Color.rgb(200, 210, 205)
                    style = Paint.Style.STROKE
                    strokeWidth = 0.8f
                }
                val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(33, 115, 70)
                    textSize = 15f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                }
                val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(30, 35, 34)
                    textSize = 9.5f
                }
                val boldCellPaint = Paint(cellPaint).apply {
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                }

                val pdf = PdfDocument()
                try {
                    var rowIdx = 0
                    var pageNum = 1
                    while (rowIdx < nonEmptyLastRow) {
                        val page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                        val canvas = page.canvas
                        canvas.drawColor(Color.WHITE)
                        canvas.drawText("${sheet.name} · Hal $pageNum", margin, margin + 12f, titlePaint)

                        var y = margin + 26f
                        while (rowIdx < nonEmptyLastRow && y + rowH <= pageHeight - margin) {
                            val row = sheet.rows.getOrNull(rowIdx).orEmpty()
                            for (c in 0 until maxCols) {
                                val x = margin + c * colW
                                if (rowIdx == 0) {
                                    canvas.drawRect(x, y, x + colW, y + rowH, headerBg)
                                }
                                canvas.drawRect(x, y, x + colW, y + rowH, borderPaint)
                                val raw = row.getOrNull(c).orEmpty()
                                val display = SpreadsheetFormulaEngine.evaluateDisplay(raw, sheet.rows)
                                val p = if (rowIdx == 0) boldCellPaint else cellPaint
                                val clipped = display.take((colW / 5.5f).toInt().coerceAtLeast(4))
                                canvas.drawText(clipped, x + 4f, y + 14.5f, p)
                            }
                            y += rowH
                            rowIdx++
                        }
                        pdf.finishPage(page)
                        pageNum++
                    }
                    FileOutputStream(destFile).use { pdf.writeTo(it) }
                } finally {
                    pdf.close()
                }
                destFile
            }
        }

    private fun getXmlAttr(parser: XmlPullParser, localName: String): String? {
        for (i in 0 until parser.attributeCount) {
            val attrName = parser.getAttributeName(i)
            if (attrName == localName || attrName.endsWith(":$localName")) {
                return parser.getAttributeValue(i)
            }
        }
        return null
    }

    private fun wpsWordHighlightToHex(name: String?): String? = when (name) {
        "yellow" -> "FFF59D"
        "green" -> "C8E6C9"
        "cyan" -> "B2EBF2"
        "magenta", "pink" -> "F8BBD0"
        "lightGray", "lightgray" -> "E2E8F0"
        else -> null
    }

    private fun hexToWordHighlightName(hex: String?): String? = when (hex?.uppercase(Locale.ROOT)) {
        "FFF59D" -> "yellow"
        "C8E6C9" -> "green"
        "B2EBF2" -> "cyan"
        "F8BBD0" -> "magenta"
        "E2E8F0" -> "lightGray"
        else -> null
    }

    // ========================== XLSX / CSV ==========================

    suspend fun readSpreadsheet(file: File): Result<List<SheetData>> = withContext(Dispatchers.IO) {
        runCatching {
            val ext = file.extension.lowercase(Locale.ROOT)
            if (ext == "csv" || ext == "tsv") {
                val sep = if (ext == "tsv") '\t' else ','
                val raw = file.readText(Charsets.UTF_8)
                val rows = parseDelimited(raw, sep)
                listOf(SheetData(name = file.nameWithoutExtension.ifBlank { "Sheet1" }, rows = normalizeGrid(rows)))
            } else {
                readXlsx(file)
            }
        }
    }

    private fun readXlsx(file: File): List<SheetData> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipFile(file).use { zf ->
            val enumEntries = zf.entries()
            while (enumEntries.hasMoreElements()) {
                val entry = enumEntries.nextElement()
                if (!entry.isDirectory && (
                        entry.name == "xl/sharedStrings.xml" ||
                            entry.name == "xl/workbook.xml" ||
                            entry.name.startsWith("xl/worksheets/sheet")
                        )
                ) {
                    entries[entry.name] = zf.getInputStream(entry).use { it.readBytes() }
                }
            }
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings) ?: emptyList()
        val sheetNames = entries["xl/workbook.xml"]?.let(::parseWorkbookSheetNames) ?: emptyList()
        val sheetFiles = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sortedBy { name ->
                name.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toIntOrNull() ?: 999
            }

        if (sheetFiles.isEmpty()) {
            return listOf(SheetData("Sheet1", normalizeGrid(emptyList())))
        }

        return sheetFiles.mapIndexed { idx, path ->
            val rows = parseWorksheetXml(entries[path]!!, sharedStrings)
            val name = sheetNames.getOrNull(idx) ?: "Sheet${idx + 1}"
            SheetData(name = name, rows = normalizeGrid(rows))
        }
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        val list = mutableListOf<String>()
        val cur = StringBuilder()
        var inSi = false
        var inT = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (localTag(parser.name)) {
                    "si" -> {
                        inSi = true
                        cur.setLength(0)
                    }
                    "t" -> if (inSi) inT = true
                }
                XmlPullParser.TEXT -> if (inSi && inT) cur.append(parser.text ?: "")
                XmlPullParser.END_TAG -> when (localTag(parser.name)) {
                    "t" -> inT = false
                    "si" -> {
                        list.add(cur.toString())
                        inSi = false
                    }
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun parseWorkbookSheetNames(xmlBytes: ByteArray): List<String> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        val names = mutableListOf<String>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && localTag(parser.name) == "sheet") {
                val n = parser.getAttributeValue(null, "name")
                if (!n.isNullOrBlank()) names.add(n)
            }
            event = parser.next()
        }
        return names
    }

    private fun parseWorksheetXml(xmlBytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        val rowMap = LinkedHashMap<Int, MutableMap<Int, String>>()
        var currentRowIndex = 0
        var currentColIndex = 0
        var currentCellType: String? = null
        var inValue = false
        var inFormula = false
        var inInlineText = false
        val cellBuffer = StringBuilder()
        val formulaBuffer = StringBuilder()
        var maxRow = -1
        var maxCol = -1

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (localTag(parser.name)) {
                        "row" -> {
                            val rAttr = parser.getAttributeValue(null, "r")?.toIntOrNull()
                            currentRowIndex = if (rAttr != null && rAttr > 0) rAttr - 1 else (maxRow + 1)
                            if (currentRowIndex > maxRow) maxRow = currentRowIndex
                            currentColIndex = 0
                        }
                        "c" -> {
                            val ref = parser.getAttributeValue(null, "r")
                            currentColIndex = if (!ref.isNullOrBlank()) colRefToIndex(ref) else currentColIndex
                            if (currentColIndex > maxCol) maxCol = currentColIndex
                            currentCellType = parser.getAttributeValue(null, "t")
                            cellBuffer.setLength(0)
                            formulaBuffer.setLength(0)
                        }
                        "f" -> inFormula = true
                        "v" -> inValue = true
                        "t" -> if (currentCellType == "inlineStr") inInlineText = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inFormula) {
                        formulaBuffer.append(parser.text ?: "")
                    } else if (inValue || inInlineText) {
                        cellBuffer.append(parser.text ?: "")
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (localTag(parser.name)) {
                        "f" -> inFormula = false
                        "v" -> inValue = false
                        "t" -> inInlineText = false
                        "c" -> {
                            val formulaRaw = formulaBuffer.toString().trim()
                            val raw = cellBuffer.toString()
                            val resolved = if (formulaRaw.isNotEmpty()) {
                                if (formulaRaw.startsWith("=")) formulaRaw else "=$formulaRaw"
                            } else {
                                when (currentCellType) {
                                    "s" -> raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: ""
                                    "b" -> if (raw == "1") "TRUE" else "FALSE"
                                    else -> raw
                                }
                            }
                            if (resolved.isNotEmpty()) {
                                val cols = rowMap.getOrPut(currentRowIndex) { mutableMapOf() }
                                cols[currentColIndex] = resolved
                            }
                            currentColIndex++
                        }
                    }
                }
            }
            event = parser.next()
        }

        if (maxRow < 0 || maxCol < 0) return emptyList()
        val cappedRows = (maxRow + 1).coerceAtMost(500)
        val cappedCols = (maxCol + 1).coerceAtMost(40)
        return List(cappedRows) { r ->
            val cols = rowMap[r]
            List(cappedCols) { c -> cols?.get(c).orEmpty() }
        }
    }

    suspend fun writeSpreadsheet(file: File, sheets: List<SheetData>): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val ext = file.extension.lowercase(Locale.ROOT)
                if (ext == "csv" || ext == "tsv") {
                    val sep = if (ext == "tsv") '\t' else ','
                    val rows = sheets.firstOrNull()?.rows.orEmpty()
                    val text = rows.joinToString("\n") { row ->
                        row.joinToString(sep.toString()) { cell ->
                            if (cell.contains(sep) || cell.contains('"') || cell.contains('\n')) {
                                "\"${cell.replace("\"", "\"\"")}\""
                            } else cell
                        }
                    }
                    file.writeText(text, Charsets.UTF_8)
                    file
                } else {
                    writeXlsx(file, sheets.ifEmpty { listOf(SheetData("Sheet1", normalizeGrid(emptyList()))) })
                }
            }
        }

    private fun writeXlsx(file: File, sheets: List<SheetData>): File {
        val sheetOverrides = sheets.indices.joinToString("\n") { idx ->
            """  <Override PartName="/xl/worksheets/sheet${idx + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
        }
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
$sheetOverrides
</Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

        val wbSheets = sheets.mapIndexed { idx, sheet ->
            """    <sheet name="${escapeXml(sheet.name.ifBlank { "Sheet${idx + 1}" })}" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>"""
        }.joinToString("\n")

        val workbookXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
$wbSheets
  </sheets>
</workbook>"""

        val wbRelsItems = sheets.indices.joinToString("\n") { idx ->
            """  <Relationship Id="rId${idx + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${idx + 1}.xml"/>"""
        }
        val workbookRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
$wbRelsItems
</Relationships>"""

        ZipOutputStream(BufferedOutputStream(FileOutputStream(file))).use { zos ->
            putUtf8Entry(zos, "[Content_Types].xml", contentTypes)
            putUtf8Entry(zos, "_rels/.rels", rootRels)
            putUtf8Entry(zos, "xl/workbook.xml", workbookXml)
            putUtf8Entry(zos, "xl/_rels/workbook.xml.rels", workbookRels)

            sheets.forEachIndexed { idx, sheet ->
                val rowsXml = buildString {
                    sheet.rows.forEachIndexed { rIdx, row ->
                        val nonEmpty = row.withIndex().filter { it.value.isNotEmpty() }
                        if (nonEmpty.isNotEmpty()) {
                            val rNum = rIdx + 1
                            append("<row r=\"$rNum\">")
                            for ((cIdx, value) in nonEmpty) {
                                val cellRef = "${colIndexToLetters(cIdx)}$rNum"
                                if (value.trim().startsWith("=")) {
                                    val expr = value.trim().substring(1)
                                    val evalNum = SpreadsheetFormulaEngine.evaluateNumeric(value, sheet.rows)
                                    if (evalNum != null) {
                                        append("<c r=\"$cellRef\"><f>${escapeXml(expr)}</f><v>$evalNum</v></c>")
                                    } else {
                                        append("<c r=\"$cellRef\"><f>${escapeXml(expr)}</f></c>")
                                    }
                                } else {
                                    val numeric = value.toDoubleOrNull()
                                    if ((numeric != null && !value.startsWith("0")) || value == "0") {
                                        append("<c r=\"$cellRef\"><v>${escapeXml(value)}</v></c>")
                                    } else {
                                        append("<c r=\"$cellRef\" t=\"inlineStr\"><is><t>${escapeXml(value)}</t></is></c>")
                                    }
                                }
                            }
                            append("</row>")
                        }
                    }
                }
                val sheetXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>$rowsXml</sheetData>
</worksheet>"""
                putUtf8Entry(zos, "xl/worksheets/sheet${idx + 1}.xml", sheetXml)
            }
        }
        return file
    }

    // ========================== PPTX (OOXML) ==========================

    suspend fun readPptx(file: File): Result<List<SlideData>> = withContext(Dispatchers.IO) {
        runCatching {
            val slideXmlMap = LinkedHashMap<Int, ByteArray>()
            ZipFile(file).use { zf ->
                val enumEntries = zf.entries()
                while (enumEntries.hasMoreElements()) {
                    val entry = enumEntries.nextElement()
                    if (!entry.isDirectory &&
                        entry.name.startsWith("ppt/slides/slide") &&
                        entry.name.endsWith(".xml")
                    ) {
                        val num = entry.name
                            .removePrefix("ppt/slides/slide")
                            .removeSuffix(".xml")
                            .toIntOrNull()
                        if (num != null) {
                            slideXmlMap[num] = zf.getInputStream(entry).use { it.readBytes() }
                        }
                    }
                }
            }
            if (slideXmlMap.isEmpty()) {
                return@runCatching listOf(SlideData(title = file.nameWithoutExtension, body = ""))
            }
            slideXmlMap.keys.sorted().mapIndexed { idx, slideNum ->
                parsePptxSlideXml(slideXmlMap[slideNum]!!, idx + 1)
            }
        }
    }

    private fun parsePptxSlideXml(xmlBytes: ByteArray, slideIndex: Int): SlideData {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        val shapeTexts = mutableListOf<Pair<Boolean, String>>() // isTitlePlaceholder to text
        var inShape = false
        var currentIsTitle = false
        var inParagraph = false
        var inText = false
        val shapeBuilder = StringBuilder()
        val paraBuilder = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (localTag(parser.name)) {
                        "sp" -> {
                            inShape = true
                            currentIsTitle = false
                            shapeBuilder.setLength(0)
                        }
                        "ph" -> {
                            if (inShape) {
                                val type = parser.getAttributeValue(null, "type")?.lowercase(Locale.ROOT)
                                if (type == "title" || type == "ctrtitle") {
                                    currentIsTitle = true
                                }
                            }
                        }
                        "p" -> {
                            if (inShape) {
                                inParagraph = true
                                paraBuilder.setLength(0)
                            }
                        }
                        "t" -> if (inParagraph) inText = true
                        "br" -> if (inParagraph) paraBuilder.append('\n')
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inText && inParagraph) {
                        paraBuilder.append(parser.text ?: "")
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (localTag(parser.name)) {
                        "t" -> inText = false
                        "p" -> {
                            if (inShape && inParagraph) {
                                if (shapeBuilder.isNotEmpty()) shapeBuilder.append('\n')
                                shapeBuilder.append(paraBuilder)
                                inParagraph = false
                            }
                        }
                        "sp" -> {
                            if (inShape) {
                                val txt = shapeBuilder.toString().trim()
                                if (txt.isNotEmpty()) {
                                    shapeTexts.add(currentIsTitle to txt)
                                }
                                inShape = false
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }

        val explicitTitle = shapeTexts.firstOrNull { it.first }?.second
        val title = explicitTitle ?: shapeTexts.firstOrNull()?.second ?: "Slide $slideIndex"
        val bodyParts = if (explicitTitle != null) {
            shapeTexts.filterNot { it.first && it.second == explicitTitle }.map { it.second }
        } else {
            shapeTexts.drop(1).map { it.second }
        }
        return SlideData(title = title, body = bodyParts.joinToString("\n\n"))
    }

    suspend fun writePptx(file: File, slidesInput: List<SlideData>): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val slides = slidesInput.ifEmpty {
                    listOf(SlideData(title = file.nameWithoutExtension.ifBlank { "Presentasi" }, body = ""))
                }

                val slideOverrides = slides.indices.joinToString("\n") { idx ->
                    """  <Override PartName="/ppt/slides/slide${idx + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/>"""
                }
                val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
  <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
  <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
  <Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>
$slideOverrides
</Types>"""

                val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
</Relationships>"""

                val slideIdList = slides.indices.joinToString("\n") { idx ->
                    """    <p:sldId id="${256 + idx}" r:id="rId${idx + 2}"/>"""
                }
                val presentationXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst>
  <p:sldIdLst>
$slideIdList
  </p:sldIdLst>
  <p:sldSz cx="12192000" cy="6858000" type="screen16x9"/>
  <p:notesSz cx="6858000" cy="9144000"/>
</p:presentation>"""

                val slideRelsItems = slides.indices.joinToString("\n") { idx ->
                    """  <Relationship Id="rId${idx + 2}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide${idx + 1}.xml"/>"""
                }
                val presentationRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>
$slideRelsItems
</Relationships>"""

                val slideMasterXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
  <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
  <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
</p:sldMaster>"""

                val slideMasterRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
</Relationships>"""

                val slideLayoutXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="obj" preserve="1">
  <p:cSld name="Title and Content"><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
</p:sldLayout>"""

                val slideLayoutRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
</Relationships>"""

                val themeXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Xplor">
  <a:themeElements>
    <a:clrScheme name="Xplor">
      <a:dk1><a:srgbClr val="111D1B"/></a:dk1><a:lt1><a:srgbClr val="FFFFFF"/></a:lt1>
      <a:dk2><a:srgbClr val="00574F"/></a:dk2><a:lt2><a:srgbClr val="F2F7F6"/></a:lt2>
      <a:accent1><a:srgbClr val="00574F"/></a:accent1><a:accent2><a:srgbClr val="D24726"/></a:accent2>
      <a:accent3><a:srgbClr val="1976D2"/></a:accent3><a:accent4><a:srgbClr val="388E3C"/></a:accent4>
      <a:accent5><a:srgbClr val="F57C00"/></a:accent5><a:accent6><a:srgbClr val="7B1FA2"/></a:accent6>
      <a:hlink><a:srgbClr val="00574F"/></a:hlink><a:folHlink><a:srgbClr val="5E35B1"/></a:folHlink>
    </a:clrScheme>
    <a:fontScheme name="Xplor">
      <a:majorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:majorFont>
      <a:minorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:minorFont>
    </a:fontScheme>
    <a:fmtScheme name="Xplor">
      <a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst>
      <a:lnStyleLst><a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln></a:lnStyleLst>
      <a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>
      <a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst>
    </a:fmtScheme>
  </a:themeElements>
</a:theme>"""

                val slideRelXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
</Relationships>"""

                ZipOutputStream(BufferedOutputStream(FileOutputStream(file))).use { zos ->
                    putUtf8Entry(zos, "[Content_Types].xml", contentTypes)
                    putUtf8Entry(zos, "_rels/.rels", rootRels)
                    putUtf8Entry(zos, "ppt/presentation.xml", presentationXml)
                    putUtf8Entry(zos, "ppt/_rels/presentation.xml.rels", presentationRels)
                    putUtf8Entry(zos, "ppt/slideMasters/slideMaster1.xml", slideMasterXml)
                    putUtf8Entry(zos, "ppt/slideMasters/_rels/slideMaster1.xml.rels", slideMasterRels)
                    putUtf8Entry(zos, "ppt/slideLayouts/slideLayout1.xml", slideLayoutXml)
                    putUtf8Entry(zos, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", slideLayoutRels)
                    putUtf8Entry(zos, "ppt/theme/theme1.xml", themeXml)

                    slides.forEachIndexed { idx, slide ->
                        val bodyParagraphs = slide.body.replace("\r\n", "\n").split("\n").joinToString("") { line ->
                            """<a:p><a:r><a:rPr lang="id-ID" sz="2000"/><a:t>${escapeXml(line)}</a:t></a:r></a:p>"""
                        }
                        val slideXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:cSld>
    <p:spTree>
      <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
      <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
      <p:sp>
        <p:nvSpPr><p:cNvPr id="2" name="Title 1"/><p:cNvSpPr><a:spLocks noGrp="1"/></p:cNvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
        <p:spPr><a:xfrm><a:off x="685800" y="457200"/><a:ext cx="10820400" cy="1143000"/></a:xfrm></p:spPr>
        <p:txBody>
          <a:bodyPr/>
          <a:lstStyle/>
          <a:p><a:r><a:rPr lang="id-ID" sz="3600" b="1"/><a:t>${escapeXml(slide.title)}</a:t></a:r></a:p>
        </p:txBody>
      </p:sp>
      <p:sp>
        <p:nvSpPr><p:cNvPr id="3" name="Content 2"/><p:cNvSpPr><a:spLocks noGrp="1"/></p:cNvSpPr><p:nvPr><p:ph idx="1"/></p:nvPr></p:nvSpPr>
        <p:spPr><a:xfrm><a:off x="685800" y="1828800"/><a:ext cx="10820400" cy="4343400"/></a:xfrm></p:spPr>
        <p:txBody>
          <a:bodyPr/>
          <a:lstStyle/>
          $bodyParagraphs
        </p:txBody>
      </p:sp>
    </p:spTree>
  </p:cSld>
</p:sld>"""
                        putUtf8Entry(zos, "ppt/slides/slide${idx + 1}.xml", slideXml)
                        putUtf8Entry(zos, "ppt/slides/_rels/slide${idx + 1}.xml.rels", slideRelXml)
                    }
                }
                file
            }
        }

    suspend fun exportPptxToPdf(
        destFile: File,
        deckTitle: String,
        slides: List<SlideData>
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val pageWidth = 842 // Landscape 16:9-ish slide PDF
            val pageHeight = 520
            val margin = 48f

            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0, 87, 79)
                textSize = 24f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(30, 38, 37)
                textSize = 15f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.GRAY
                textSize = 11f
            }
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(210, 71, 38)
            }

            val pdf = PdfDocument()
            try {
                val safeSlides = slides.ifEmpty { listOf(SlideData(deckTitle, "")) }
                safeSlides.forEachIndexed { idx, slide ->
                    val preset = SlideThemePreset.fromId(slide.themeId)
                    val bgColor = Color.parseColor("#${preset.bgRgb}")
                    val accentColor = Color.parseColor("#${preset.accentRgb}")
                    val titleColor = Color.parseColor("#${preset.titleRgb}")
                    val bodyColor = Color.parseColor("#${preset.bodyRgb}")

                    titlePaint.color = titleColor
                    bodyPaint.color = bodyColor
                    barPaint.color = accentColor

                    val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, idx + 1).create()
                    val page = pdf.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(bgColor)
                    canvas.drawRect(0f, 0f, pageWidth.toFloat(), 12f, barPaint)

                    val isCover = slide.layout == SlideLayoutType.TITLE_COVER
                    val titleAlign = if (isCover) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
                    val titleLayout = StaticLayout.Builder.obtain(
                        slide.title.ifBlank { "Slide ${idx + 1}" },
                        0,
                        slide.title.ifBlank { "Slide ${idx + 1}" }.length,
                        titlePaint,
                        (pageWidth - margin * 2).toInt()
                    ).setAlignment(titleAlign).build()

                    val titleY = if (isCover) 170f else 46f
                    canvas.save()
                    canvas.translate(margin, titleY)
                    titleLayout.draw(canvas)
                    canvas.restore()

                    val bodyStartY = titleY + titleLayout.height + 18f
                    if (slide.body.isNotBlank()) {
                        val bodyLayout = StaticLayout.Builder.obtain(
                            slide.body,
                            0,
                            slide.body.length,
                            bodyPaint,
                            (pageWidth - margin * 2).toInt()
                        ).setAlignment(titleAlign).setLineSpacing(5f, 1.18f).build()
                        canvas.save()
                        canvas.translate(margin, bodyStartY)
                        bodyLayout.draw(canvas)
                        canvas.restore()
                    }

                    canvas.drawText(
                        "$deckTitle · Slide ${idx + 1}/${safeSlides.size}",
                        margin,
                        pageHeight - 24f,
                        footerPaint
                    )
                    pdf.finishPage(page)
                }
                FileOutputStream(destFile).use { pdf.writeTo(it) }
            } finally {
                pdf.close()
            }
            destFile
        }
    }

    // ========================== PDF CREATION ==========================

    suspend fun createPdfDocument(
        destFile: File,
        title: String,
        bodyText: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val pageWidth = 595
            val pageHeight = 842
            val marginH = 48
            val marginTop = 54
            val marginBottom = 52
            val contentWidth = pageWidth - (marginH * 2)

            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0, 87, 79)
                textSize = 18f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(28, 35, 34)
                textSize = 11.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.GRAY
                textSize = 9.5f
            }
            val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(180, 210, 205)
                strokeWidth = 1.2f
            }

            val fullBody = bodyText.ifBlank { " " }
            val layout = StaticLayout.Builder.obtain(fullBody, 0, fullBody.length, bodyPaint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(4f, 1.1f)
                .build()

            val pdf = PdfDocument()
            try {
                var currentLine = 0
                var pageNumber = 1
                val totalLines = layout.lineCount.coerceAtLeast(1)

                while (currentLine < totalLines || pageNumber == 1) {
                    val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                    val page = pdf.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)

                    var cursorY = marginTop.toFloat()
                    if (pageNumber == 1 && title.isNotBlank()) {
                        canvas.drawText(title.take(70), marginH.toFloat(), cursorY, titlePaint)
                        cursorY += 14f
                        canvas.drawLine(
                            marginH.toFloat(),
                            cursorY,
                            (pageWidth - marginH).toFloat(),
                            cursorY,
                            dividerPaint
                        )
                        cursorY += 20f
                    }

                    val maxY = (pageHeight - marginBottom).toFloat()
                    while (currentLine < totalLines) {
                        val lineHeight = (layout.getLineBottom(currentLine) - layout.getLineTop(currentLine)).toFloat()
                        if (cursorY + lineHeight > maxY && cursorY > marginTop + 40f) break
                        val start = layout.getLineStart(currentLine)
                        val end = layout.getLineEnd(currentLine)
                        val lineText = fullBody.substring(start, end).trimEnd('\n', '\r')
                        canvas.drawText(lineText, marginH.toFloat(), cursorY + bodyPaint.textSize, bodyPaint)
                        cursorY += lineHeight
                        currentLine++
                    }

                    canvas.drawText(
                        "Xplor PDF · Hal $pageNumber",
                        marginH.toFloat(),
                        (pageHeight - 24).toFloat(),
                        footerPaint
                    )
                    pdf.finishPage(page)
                    pageNumber++
                    if (currentLine >= totalLines) break
                }

                FileOutputStream(destFile).use { fos ->
                    pdf.writeTo(fos)
                }
            } finally {
                pdf.close()
            }
            destFile
        }
    }

    // ========================== HELPERS ==========================

    fun normalizeGrid(rawRows: List<List<String>>, minRows: Int = 12, minCols: Int = 5): List<List<String>> {
        val colCount = maxOf(minCols, rawRows.maxOfOrNull { it.size } ?: 0)
        val rowCount = maxOf(minRows, rawRows.size)
        return List(rowCount) { r ->
            val src = rawRows.getOrNull(r)
            List(colCount) { c -> src?.getOrNull(c).orEmpty() }
        }
    }

    fun colIndexToLetters(index: Int): String {
        var n = index + 1
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.insert(0, ('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.toString()
    }

    private fun colRefToIndex(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
            } else {
                break
            }
        }
        return (col - 1).coerceAtLeast(0)
    }

    private fun parseDelimited(raw: String, sep: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when {
                inQuotes -> {
                    if (ch == '"') {
                        if (i + 1 < raw.length && raw[i + 1] == '"') {
                            cell.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        cell.append(ch)
                    }
                }
                ch == '"' -> inQuotes = true
                ch == sep -> {
                    currentRow.add(cell.toString())
                    cell.setLength(0)
                }
                ch == '\r' -> Unit
                ch == '\n' -> {
                    currentRow.add(cell.toString())
                    rows.add(currentRow.toList())
                    currentRow.clear()
                    cell.setLength(0)
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString())
            rows.add(currentRow.toList())
        }
        return rows
    }

    private fun putUtf8Entry(zos: ZipOutputStream, name: String, content: String) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun localTag(rawName: String?): String {
        val n = rawName ?: return ""
        val idx = n.indexOf(':')
        return if (idx >= 0) n.substring(idx + 1) else n
    }

    private fun escapeXml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
