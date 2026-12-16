package com.example.data

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.StringReader
import java.util.Locale

/**
 * 100% Offline AI Engine for Documents, Visual Tables/Receipts/KTP (via ML Kit OCR),
 * SQLite NL-to-SQL, Code/JSON/XML/Log Analysis & Repair, Smart Diff, Multi-Doc Q&A,
 * Smart Folder Organizer, Archive Inspector, Study Pack (Mind Map/Flashcards/Quiz),
 * and Privacy PII Redactor.
 */
object OfflineDocumentAiEngine {

    // -------------------------------------------------------------------------
    // Features #3 & #8: Offline Photo/PDF Table, Receipt, & KTP Extractor (ML Kit OCR)
    // -------------------------------------------------------------------------
    suspend fun extractVisualFilesToSheetOffline(
        files: List<File>,
        mode: TableExtractMode,
        maxPdfPagesPerFile: Int = 5
    ): Pair<String, SheetData> {
        require(files.isNotEmpty()) { "Pilih minimal 1 file foto atau PDF." }
        val bitmapsToRecycle = mutableListOf<Bitmap>()
        try {
            val visualParts = mutableListOf<Pair<String, Bitmap>>()
            for (file in files.take(12)) {
                val ext = file.extension.lowercase(Locale.ROOT)
                if (ext == "pdf") {
                    renderPdfPagesOffline(file, maxPdfPagesPerFile).forEachIndexed { idx, bmp ->
                        bitmapsToRecycle.add(bmp)
                        visualParts.add("${file.name} (Hal ${idx + 1})" to bmp)
                    }
                } else {
                    val bmp = DocumentVisualExtractor.decodeFileSampled(file, maxDimension = 1400)
                    if (bmp != null) {
                        bitmapsToRecycle.add(bmp)
                        visualParts.add(file.name to bmp)
                    }
                }
            }
            require(visualParts.isNotEmpty()) { "Tidak ada halaman/gambar yang bisa dibaca dari file terpilih." }

            val rows = mutableListOf<List<String>>()
            when (mode) {
                TableExtractMode.GENERAL_TABLE -> {
                    for ((_, bmp) in visualParts) {
                        val matrix = OfflineAiCoreEngine.recognizeBitmapAsTableMatrix(bmp)
                        rows.addAll(matrix)
                    }
                }
                TableExtractMode.RECEIPTS_INVOICES -> {
                    rows.add(listOf("File Sumber", "Tanggal", "Toko / Vendor", "Daftar Item Utama", "Subtotal", "Pajak / Diskon", "Total", "Metode Bayar"))
                    for ((label, bmp) in visualParts) {
                        val raw = OfflineAiCoreEngine.recognizeBitmapToPlainText(bmp)
                        rows.add(parseReceiptRow(label, raw))
                    }
                }
                TableExtractMode.ID_FORMS -> {
                    rows.add(listOf("File Sumber", "Jenis Dokumen", "Nama Lengkap", "NIK / Nomor ID", "Tempat & Tgl Lahir", "Alamat / Instansi", "Keterangan"))
                    for ((label, bmp) in visualParts) {
                        val raw = OfflineAiCoreEngine.recognizeBitmapToPlainText(bmp)
                        rows.add(parseIdFormRow(label, raw))
                    }
                }
            }

            require(rows.isNotEmpty()) { "OCR offline tidak menemukan teks pada gambar/PDF terpilih." }
            val normalized = OfficeDocumentEngine.normalizeGrid(
                rows,
                minRows = maxOf(10, rows.size),
                minCols = maxOf(5, rows.maxOf { it.size })
            )
            val dataCount = (rows.size - 1).coerceAtLeast(1)
            val summary = "Ekstraksi OCR Offline (ML Kit) berhasil memproses ${visualParts.size} gambar/halaman menjadi $dataCount baris tabel."
            return summary to SheetData("Ekstrak_Offline", normalized)
        } finally {
            bitmapsToRecycle.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun parseReceiptRow(sourceLabel: String, raw: String): List<String> {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val vendor = lines.firstOrNull { it.length in 3..48 && !it.matches(Regex("^[\\d\\s:/.-]+$")) } ?: "-"
        val date = Regex("\\b(\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}|\\d{4}[/-]\\d{1,2}[/-]\\d{1,2})\\b")
            .find(raw)?.value ?: "-"
        val total = Regex("(?i)(?:grand\\s*total|total\\s*bayar|total|jumlah)\\s*[:=]?\\s*(?:rp\\.?\\s*)?([\\d.,]+)")
            .findAll(raw).lastOrNull()?.groupValues?.get(1) ?: "-"
        val subtotal = Regex("(?i)(?:sub\\s*total|subtotal)\\s*[:=]?\\s*(?:rp\\.?\\s*)?([\\d.,]+)")
            .find(raw)?.groupValues?.get(1) ?: "-"
        val taxOrDisc = Regex("(?i)(?:pajak|ppn|tax|diskon|disc)\\s*[:=]?\\s*(?:rp\\.?\\s*)?([\\d.,%-]+)")
            .find(raw)?.groupValues?.get(1) ?: "-"
        val payment = Regex("(?i)\\b(tunai|cash|qris|debit|kredit|transfer|ovo|gopay|dana|shopeepay|bca|mandiri|bri|bni)\\b")
            .find(raw)?.value?.uppercase(Locale.ROOT) ?: "-"
        val items = lines.drop(1)
            .filterNot { it.contains("total", ignoreCase = true) || it.contains("terima kasih", ignoreCase = true) }
            .take(4)
            .joinToString("; ")
            .take(120)
            .ifBlank { "-" }
        return listOf(sourceLabel, date, vendor, items, subtotal, taxOrDisc, total, payment)
    }

    private fun parseIdFormRow(sourceLabel: String, raw: String): List<String> {
        val docType = when {
            raw.contains("NIK", ignoreCase = true) || raw.contains("PROVINSI", ignoreCase = true) -> "KTP"
            raw.contains("SIM", ignoreCase = true) -> "SIM"
            raw.contains("NPWP", ignoreCase = true) -> "NPWP"
            else -> "Formulir / Kartu"
        }
        val nik = Regex("\\b\\d{16}\\b").find(raw)?.value
            ?: Regex("(?i)(?:nik|no\\.?\\s*id|nomor)\\s*[:=]?\\s*([A-Z0-9.-]{6,22})").find(raw)?.groupValues?.get(1)
            ?: "-"
        val nama = Regex("(?i)(?:nama(?:\\s*lengkap)?)\\s*[:=]?\\s*([^\\n]{3,60})").find(raw)?.groupValues?.get(1)?.trim() ?: "-"
        val ttl = Regex("(?i)(?:tempat/tgl\\s*lahir|ttl|lahir)\\s*[:=]?\\s*([^\\n]{4,60})").find(raw)?.groupValues?.get(1)?.trim() ?: "-"
        val alamat = Regex("(?i)(?:alamat|instansi)\\s*[:=]?\\s*([^\\n]{4,90})").find(raw)?.groupValues?.get(1)?.trim() ?: "-"
        val extra = Regex("(?i)(?:pekerjaan|agama|jabatan)\\s*[:=]?\\s*([^\\n]{3,50})").find(raw)?.groupValues?.get(1)?.trim() ?: "-"
        return listOf(sourceLabel, docType, nama, nik, ttl, alamat, extra)
    }

    private fun renderPdfPagesOffline(pdfFile: File, maxPages: Int): List<Bitmap> {
        val result = mutableListOf<Bitmap>()
        runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount.coerceAtMost(maxPages)
                    for (i in 0 until count) {
                        renderer.openPage(i).use { page ->
                            val targetW = 1280
                            val ratio = targetW.toFloat() / page.width.coerceAtLeast(1)
                            val targetH = (page.height * ratio).toInt().coerceIn(320, 2200)
                            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            result.add(bmp)
                        }
                    }
                }
            }
        }
        return result
    }


    // -------------------------------------------------------------------------
    // Features #5 & #14: Offline Code, JSON, XML & Log Analyzer / Fixer / Converter
    // -------------------------------------------------------------------------
    fun assistCodeOrDataFileOffline(
        fileName: String,
        contentText: String,
        action: AiCodeAction
    ): AiCodeAssistResult {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val lines = contentText.lines()
        val findings = mutableListOf<String>()

        return when (action) {
            AiCodeAction.CONVERT_CSV -> {
                if (ext == "csv") {
                    val rows = contentText.lines().filter { it.isNotBlank() }.map { line -> line.split(",").map { it.trim().trim('"') } }
                    val headers = rows.firstOrNull().orEmpty()
                    val arr = JSONArray()
                    rows.drop(1).forEach { r ->
                        val obj = JSONObject()
                        headers.forEachIndexed { idx, h -> obj.put(h.ifBlank { "col_$idx" }, r.getOrNull(idx).orEmpty()) }
                        arr.put(obj)
                    }
                    AiCodeAssistResult(
                        summary = "Berhasil mengonversi ${rows.size - 1} baris CSV menjadi JSON terformat (Offline).",
                        findings = listOf("Jumlah kolom: ${headers.size}", "Jumlah objek JSON: ${arr.length()}"),
                        updatedCode = arr.toString(2),
                        suggestedExportExt = "json"
                    )
                } else {
                    val csv = convertJsonOrXmlToCsvOffline(contentText, ext)
                    AiCodeAssistResult(
                        summary = "Berhasil mengonversi file $fileName menjadi format CSV siap buka di Excel/Spreadsheet (Offline).",
                        findings = listOf("Baris CSV dihasilkan: ${csv.lines().size}"),
                        updatedCode = csv,
                        suggestedExportExt = "csv"
                    )
                }
            }
            AiCodeAction.FIX_ERRORS -> {
                when (ext) {
                    "json" -> fixJsonOffline(contentText)
                    "xml", "html", "htm" -> fixXmlOrHtmlOffline(contentText, ext)
                    else -> {
                        val cleaned = contentText.replace("\r\n", "\n").lines().joinToString("\n") { it.trimEnd() }
                        val braceDiff = cleaned.count { it == '{' } - cleaned.count { it == '}' }
                        val parenDiff = cleaned.count { it == '(' } - cleaned.count { it == ')' }
                        if (braceDiff != 0) findings.add("Jumlah kurung kurawal '{' dan '}' tidak seimbang (selisih $braceDiff).")
                        if (parenDiff != 0) findings.add("Jumlah tanda kurung '(' dan ')' tidak seimbang (selisih $parenDiff).")
                        if (findings.isEmpty()) findings.add("Struktur blok kode seimbang; trailing whitespace telah dirapikan.")
                        AiCodeAssistResult(
                            summary = "Pemeriksaan sintaks offline selesai pada ${lines.size} baris $fileName.",
                            findings = findings,
                            updatedCode = cleaned,
                            suggestedExportExt = null
                        )
                    }
                }
            }
            AiCodeAction.ANALYZE_DATA_LOG -> {
                val errorLines = lines.mapIndexedNotNull { i, l -> if (Regex("(?i)\\b(error|exception|fatal|crash|failed|500|502|503|403|404)\\b").containsMatchIn(l)) i + 1 to l.trim() else null }
                val warnLines = lines.count { Regex("(?i)\\b(warn|warning|deprecated|timeout)\\b").containsMatchIn(it) }
                findings.add("Total baris: ${lines.size} · Ukuran: ${contentText.length} karakter")
                findings.add("Terdeteksi ${errorLines.size} baris ERROR/Exception dan $warnLines baris WARNING.")
                errorLines.take(5).forEach { (lnNo, txt) -> findings.add("Baris $lnNo: ${txt.take(110)}") }
                if (ext == "json") {
                    runCatching {
                        val trimmed = contentText.trim()
                        if (trimmed.startsWith("[")) {
                            val a = JSONArray(trimmed)
                            findings.add("JSON Array valid berisi ${a.length()} elemen.")
                        } else {
                            val o = JSONObject(trimmed)
                            findings.add("JSON Object valid dengan ${o.length()} key utama: ${o.keys().asSequence().take(8).joinToString(", ")}.")
                        }
                    }.onFailure { err ->
                        findings.add("JSON tidak valid: ${err.message}")
                    }
                }
                AiCodeAssistResult(
                    summary = "Analisis log/data offline menemukan ${errorLines.size} error dan $warnLines peringatan dari ${lines.size} baris.",
                    findings = findings,
                    updatedCode = null,
                    suggestedExportExt = null
                )
            }
            AiCodeAction.EXPLAIN -> {
                val funcs = Regex("(?i)\\b(fun|function|def|class|interface|SELECT|CREATE TABLE|<body>|<head>)\\s+([a-zA-Z0-9_]+)?")
                    .findAll(contentText).map { it.value.trim() }.distinct().take(8).toList()
                findings.add("Format: .${ext.uppercase(Locale.ROOT)} · ${lines.size} baris · ${contentText.length} karakter")
                if (funcs.isNotEmpty()) findings.add("Elemen/struktur utama: ${funcs.joinToString(", ")}")
                val preview = OfflineAiCoreEngine.summarizeOffline(contentText, maxSentences = 3)
                AiCodeAssistResult(
                    summary = "Penjelasan offline $fileName: file terdiri dari ${lines.size} baris. $preview",
                    findings = findings,
                    updatedCode = null,
                    suggestedExportExt = null
                )
            }
        }
    }

    private fun fixJsonOffline(raw: String): AiCodeAssistResult {
        val findings = mutableListOf<String>()
        var attempt = raw.trim()
            .replace(Regex(",\\s*([}\\]])"), "$1") // Strip trailing commas
            .replace(Regex("(?<=[:\\[,\\s])'([^']*)'(?=\\s*[,}\\]])"), "\"$1\"") // Fix single-quoted values
        return try {
            val formatted = if (attempt.startsWith("[")) JSONArray(attempt).toString(2) else JSONObject(attempt).toString(2)
            findings.add("JSON berhasil divalidasi, diperbaiki (trailing comma/kutip), dan diformat rapi.")
            AiCodeAssistResult(
                summary = "JSON valid dan telah dirapikan secara offline.",
                findings = findings,
                updatedCode = formatted,
                suggestedExportExt = "json"
            )
        } catch (e: Exception) {
            findings.add("Kesalahan sintaks JSON: ${e.message}")
            AiCodeAssistResult(
                summary = "Ditemukan error sintaks JSON yang perlu dicek manual.",
                findings = findings,
                updatedCode = attempt,
                suggestedExportExt = null
            )
        }
    }

    private fun fixXmlOrHtmlOffline(raw: String, ext: String): AiCodeAssistResult {
        val findings = mutableListOf<String>()
        if (ext == "xml") {
            runCatching {
                val parser = XmlPullParserFactory.newInstance().newPullParser()
                parser.setInput(StringReader(raw))
                while (parser.next() != XmlPullParser.END_DOCUMENT) { /* validate */ }
                findings.add("Struktur XML valid (well-formed) tanpa tag yang rusak.")
            }.onFailure { e ->
                findings.add("Error XML ditemukan: ${e.message}")
            }
        } else {
            val openTags = Regex("<(div|p|section|table|tr|td|ul|li|span|a|h1|h2|h3)\\b", RegexOption.IGNORE_CASE).findAll(raw).count()
            val closeTags = Regex("</(div|p|section|table|tr|td|ul|li|span|a|h1|h2|h3)>", RegexOption.IGNORE_CASE).findAll(raw).count()
            if (openTags != closeTags) {
                findings.add("Tag HTML pembuka ($openTags) dan penutup ($closeTags) tidak seimbang.")
            } else {
                findings.add("Tag struktur HTML utama seimbang ($openTags pasang tag).")
            }
        }
        return AiCodeAssistResult(
            summary = "Pemeriksaan ${ext.uppercase(Locale.ROOT)} offline selesai.",
            findings = findings,
            updatedCode = raw.trim(),
            suggestedExportExt = null
        )
    }

    private fun convertJsonOrXmlToCsvOffline(raw: String, ext: String): String {
        val trimmed = raw.trim()
        if (ext == "json" || trimmed.startsWith("[") || trimmed.startsWith("{")) {
            val arr = runCatching {
                if (trimmed.startsWith("[")) JSONArray(trimmed)
                else {
                    val obj = JSONObject(trimmed)
                    val firstArrKey = obj.keys().asSequence().firstOrNull { obj.optJSONArray(it) != null }
                    if (firstArrKey != null) obj.getJSONArray(firstArrKey) else JSONArray().put(obj)
                }
            }.getOrNull()
            if (arr != null && arr.length() > 0) {
                val keys = linkedSetOf<String>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.keys()?.forEachRemaining { keys.add(it) }
                }
                if (keys.isNotEmpty()) {
                    val headerList = keys.toList()
                    val sb = StringBuilder()
                    sb.append(headerList.joinToString(",") { csvEscape(it) }).append('\n')
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        sb.append(headerList.joinToString(",") { k -> csvEscape(o.opt(k)?.toString().orEmpty()) }).append('\n')
                    }
                    return sb.toString().trim()
                }
            }
        }
        // Fallback key-value CSV
        val sb = StringBuilder("Baris,Isi\n")
        raw.lines().filter { it.isNotBlank() }.forEachIndexed { idx, l ->
            sb.append(idx + 1).append(',').append(csvEscape(l.trim())).append('\n')
        }
        return sb.toString().trim()
    }

    private fun csvEscape(v: String): String {
        return if (v.contains(',') || v.contains('"') || v.contains('\n')) {
            "\"${v.replace("\"", "\"\"")}\""
        } else v
    }

    // -------------------------------------------------------------------------
    // Feature #7: Offline Smart Diff Dual-Pane
    // -------------------------------------------------------------------------
    suspend fun compareTwoFilesSmartDiffOffline(fileA: File, fileB: File): AiSmartDiffReport {
        val textA = extractReadableFileTextOffline(fileA, maxChars = 18_000)
        val textB = extractReadableFileTextOffline(fileB, maxChars = 18_000)
        val linesA = textA.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val linesB = textB.lines().map { it.trim() }.filter { it.isNotEmpty() }

        val setA = linesA.toSet()
        val setB = linesB.toSet()
        val intersection = setA.intersect(setB).size
        val union = setA.union(setB).size.coerceAtLeast(1)
        val similarity = ((intersection.toDouble() / union.toDouble()) * 100.0).toInt().coerceIn(0, 100)

        val items = mutableListOf<AiSmartDiffItem>()
        val maxLen = maxOf(linesA.size, linesB.size)
        for (i in 0 until maxLen) {
            val a = linesA.getOrNull(i)
            val b = linesB.getOrNull(i)
            when {
                a == b -> Unit
                a != null && b != null && a !in setB && b !in setA -> {
                    items.add(AiSmartDiffItem("Berubah", "Baris ${i + 1}", "A: \"${a.take(80)}\" → B: \"${b.take(80)}\""))
                }
                a != null && a !in setB -> {
                    items.add(AiSmartDiffItem("Dihapus", "Hanya di ${fileA.name} (Baris ${i + 1})", a.take(120)))
                }
                b != null && b !in setA -> {
                    items.add(AiSmartDiffItem("Ditambah", "Baru di ${fileB.name} (Baris ${i + 1})", b.take(120)))
                }
            }
            if (items.size >= 30) break
        }

        val summary = if (items.isEmpty()) {
            "Kedua dokumen identik (kemiripan 100%). Tidak ditemukan perbedaan isi."
        } else {
            "Perbandingan offline antara \"${fileA.name}\" dan \"${fileB.name}\" mencatat kemiripan $similarity% dengan ${items.size} perbedaan utama."
        }
        return AiSmartDiffReport(
            headline = "Smart Diff Offline (${similarity}% Mirip)",
            summary = summary,
            similarityPercent = similarity,
            items = items
        )
    }

    // -------------------------------------------------------------------------
    // Feature #15: Offline Multi-Document Chat with Citations (BM25)
    // -------------------------------------------------------------------------
    suspend fun chatAcrossDocumentsOffline(files: List<File>, question: String): AiMultiDocAnswer {
        require(files.isNotEmpty()) { "Pilih minimal 1 dokumen untuk ditanyakan." }
        val qTokens = OfflineAiCoreEngine.tokenizeKeywords(question)
        val perFileAnswers = mutableListOf<Pair<String, String>>()
        val citations = mutableListOf<String>()

        for (file in files.take(8)) {
            val txt = extractReadableFileTextOffline(file, maxChars = 14_000)
            val matchCount = OfflineAiCoreEngine.tokenizeKeywords(txt).count { w -> qTokens.any { qt -> w.contains(qt) || qt.contains(w) } }
            val snippet = OfflineAiCoreEngine.answerQuestionFromTextOffline(file.name, txt, question, maxPassages = 2)
            if (matchCount > 0 || files.size == 1) {
                perFileAnswers.add(file.name to snippet)
                citations.add("${file.name} — ${snippet.take(110)}")
            }
        }

        val answer = if (perFileAnswers.isEmpty()) {
            "Pencarian offline lintas ${files.size} file tidak menemukan kecocokan kata kunci persis. Coba gunakan istilah yang ada di dalam dokumen."
        } else {
            perFileAnswers.joinToString("\n\n") { (name, ans) -> "[$name]\n$ans" }
        }
        return AiMultiDocAnswer(answer = answer, citations = citations)
    }

    // -------------------------------------------------------------------------
    // Feature #6: Offline Smart Folder Organizer & Semantic Search
    // -------------------------------------------------------------------------
    fun analyzeAndOrganizeFolderOffline(folder: File, semanticQuery: String): AiOrganizePlan {
        val files = folder.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }?.take(80).orEmpty()
        require(files.isNotEmpty()) { "Folder ini tidak memiliki file untuk dianalisis." }

        val qTokens = OfflineAiCoreEngine.tokenizeKeywords(semanticQuery)
        val suggestions = files.map { file ->
            val ext = file.extension.lowercase(Locale.ROOT)
            val lowerName = file.name.lowercase(Locale.ROOT)
            val snippet = if (ext in setOf("txt", "md", "csv", "json", "xml", "log", "html", "sql")) {
                runCatching { file.readText().take(600).lowercase(Locale.ROOT) }.getOrDefault("")
            } else ""

            val category = when {
                lowerName.contains("nota") || lowerName.contains("invoice") || lowerName.contains("kwitansi") ||
                    lowerName.contains("keuangan") || lowerName.contains("gaji") || lowerName.contains("pajak") -> "Keuangan"
                ext in setOf("xlsx", "xls", "csv", "ods") -> "Data_Tabel"
                ext in setOf("pdf", "docx", "doc", "rtf") -> "Dokumen_Kerja"
                ext in setOf("pptx", "ppt") -> "Presentasi"
                ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic") -> "Foto_dan_Gambar"
                ext in setOf("mp3", "m4a", "wav", "ogg", "flac", "aac") -> "Audio_dan_Rekaman"
                ext in setOf("mp4", "mkv", "avi", "mov", "webm") -> "Video"
                ext in setOf("zip", "rar", "7z", "tar", "gz", "tgz", "xz") -> "Arsip"
                ext in setOf("json", "xml", "sql", "db", "sqlite", "html", "css", "js", "kt", "java", "py", "php", "log") -> "Kode_dan_Log"
                ext == "apk" -> "Aplikasi_APK"
                else -> "Catatan_dan_Lainnya"
            }

            val relevance = if (qTokens.isEmpty()) true else {
                qTokens.any { tok -> lowerName.contains(tok) || category.lowercase(Locale.ROOT).contains(tok) || snippet.contains(tok) }
            }
            val reason = if (qTokens.isEmpty()) {
                "Dikelompokkan otomatis ke $category berdasarkan format .${ext.ifBlank { "file" }}"
            } else if (relevance) {
                "Cocok dengan kata kunci pencarian \"$semanticQuery\""
            } else {
                "Kategori $category"
            }
            AiOrganizeSuggestion(
                filePath = file.absolutePath,
                currentName = file.name,
                targetFolder = category,
                suggestedName = file.name,
                reason = reason,
                relevanceMatch = relevance
            )
        }.let { list ->
            if (qTokens.isNotEmpty()) list.sortedByDescending { it.relevanceMatch } else list
        }

        val matchCnt = suggestions.count { it.relevanceMatch }
        val summary = if (qTokens.isEmpty()) {
            "Smart Organizer Offline mengelompokkan ${suggestions.size} file ke dalam ${suggestions.map { it.targetFolder }.distinct().size} folder kategori."
        } else {
            "Pencarian pintar offline menemukan $matchCnt file relevan untuk \"$semanticQuery\"."
        }
        return AiOrganizePlan(summary = summary, suggestions = suggestions)
    }

    // -------------------------------------------------------------------------
    // Feature #19: Offline Archive Analyzer (ZIP / RAR / 7Z / TGZ) Without Extract
    // -------------------------------------------------------------------------
    fun analyzeArchiveWithoutExtractOffline(fileName: String, listing: ArchiveListing): AiArchiveAnalysis {
        val filesOnly = listing.entries.filter { !it.isDirectory }
        val totalSize = filesOnly.sumOf { it.uncompressedSize.coerceAtLeast(0L) }

        val catCounts = linkedMapOf<String, Int>()
        val bloat = mutableListOf<String>()
        val risky = mutableListOf<String>()
        val seenNames = mutableMapOf<String, Int>()

        filesOnly.forEach { e ->
            val ext = e.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val shortName = e.name.substringAfterLast('/')
            seenNames[shortName.lowercase(Locale.ROOT)] = (seenNames[shortName.lowercase(Locale.ROOT)] ?: 0) + 1

            val cat = when (ext) {
                "pdf", "docx", "doc", "xlsx", "csv", "pptx", "txt", "md" -> "Dokumen & Office"
                "jpg", "jpeg", "png", "webp", "gif", "svg" -> "Gambar & Media"
                "mp4", "mkv", "mp3", "m4a", "wav" -> "Audio & Video"
                "kt", "java", "py", "js", "ts", "html", "css", "php", "json", "xml", "sql", "gradle" -> "Kode & Konfigurasi"
                "apk", "dex", "so", "exe", "sh", "bat", "dll" -> "Eksekusi / Sistem"
                else -> "Lainnya"
            }
            catCounts[cat] = (catCounts[cat] ?: 0) + 1

            if (shortName.equals(".DS_Store", true) || shortName.equals("Thumbs.db", true) ||
                e.name.contains("__MACOSX/") || e.name.contains("node_modules/")
            ) {
                if (bloat.size < 6) bloat.add("File sampah/cache: ${e.name}")
            }
            if (ext in setOf("exe", "bat", "cmd", "sh", "apk", "dll", "vbs", "ps1") || e.name.contains("../")) {
                if (risky.size < 6) risky.add("${e.name} (format .$ext perlu diperiksa sebelum dijalankan)")
            }
        }

        val topCategory = catCounts.maxByOrNull { it.value }?.key ?: "Campuran"
        val largest = filesOnly.sortedByDescending { it.uncompressedSize }.take(5).map {
            "${it.name} (${FileFormatters.formatBytes(it.uncompressedSize.coerceAtLeast(0L))})"
        }
        val dupNames = seenNames.filterValues { it > 1 }.entries.take(4).map { "Nama duplikat '${it.key}' (${it.value}x)" }
        bloat.addAll(dupNames)

        val safety = if (risky.isEmpty()) {
            "Arsip terlihat aman (Offline Scan): tidak ditemukan skrip atau file eksekusi berbahaya (.exe/.sh/.apk)."
        } else {
            "Perhatian Keamanan: ditemukan ${risky.size} file eksekusi/berisiko (${risky.take(3).joinToString("; ")})."
        }

        return AiArchiveAnalysis(
            overview = "Arsip \"$fileName\" (${listing.formatLabel}) berisi ${filesOnly.size} file (total ${FileFormatters.formatBytes(totalSize)} tak terkompresi), didominasi kategori $topCategory.",
            categoryBreakdown = catCounts.entries.sortedByDescending { it.value }.map { "${it.key}: ${it.value} file" },
            importantFiles = largest,
            duplicatesOrBloat = bloat.ifEmpty { listOf("Tidak ditemukan file sampah atau duplikat mencolok.") },
            safetyNote = safety
        )
    }

    // -------------------------------------------------------------------------
    // Feature #20: Offline Study Pack (Mind Map, Flashcards & Quiz)
    // -------------------------------------------------------------------------
    suspend fun generateStudyPackOffline(
        documentTitle: String,
        sourceText: String,
        sampleBitmaps: List<Bitmap> = emptyList()
    ): AiStudyPack {
        val combinedText = buildString {
            if (sourceText.isNotBlank()) append(sourceText.trim())
            if (length < 200 && sampleBitmaps.isNotEmpty()) {
                sampleBitmaps.take(4).forEach { bmp ->
                    val ocr = runCatching { OfflineAiCoreEngine.recognizeBitmapToPlainText(bmp) }.getOrDefault("")
                    if (ocr.isNotBlank()) {
                        if (isNotEmpty()) append("\n\n")
                        append(ocr)
                    }
                }
            }
        }.trim()

        require(combinedText.isNotBlank()) { "Dokumen tidak memiliki teks yang bisa diekstrak secara offline." }

        val sentences = OfflineAiCoreEngine.splitSentences(combinedText)
        val summary = OfflineAiCoreEngine.summarizeOffline(combinedText, maxSentences = 3)
        val topKeywords = OfflineAiCoreEngine.tokenizeKeywords(combinedText)
            .filter { it.length >= 4 && it.none(Char::isDigit) }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key.replaceFirstChar { ch -> ch.uppercaseChar() } }
            .take(20)

        // Mind map branches from top concepts + associated sentences/terms
        val branches = topKeywords.take(5).map { kw ->
            val related = sentences.filter { it.contains(kw, ignoreCase = true) }
                .take(3)
                .map { it.take(75) + if (it.length > 75) "…" else "" }
                .ifEmpty { listOf("Konsep terkait \"$kw\"") }
            AiMindMapBranch(topic = kw, subtopics = related)
        }.ifEmpty {
            listOf(AiMindMapBranch("Poin Utama", sentences.take(3).map { it.take(75) }))
        }

        // Flashcards from key informative sentences
        val flashcards = sentences.take(5).mapIndexed { idx, sent ->
            val focus = topKeywords.getOrNull(idx) ?: "Poin ${idx + 1}"
            AiFlashcard(
                front = "Apa informasi penting tentang \"$focus\" dalam dokumen ini?",
                back = sent
            )
        }

        // Multiple-choice quiz using cloze / keyword verification from real sentences
        val quiz = mutableListOf<AiQuizQuestion>()
        val candidateSents = sentences.filter { it.length in 35..220 }.take(12)
        for (sent in candidateSents) {
            if (quiz.size >= 5) break
            val answerWord = OfflineAiCoreEngine.tokenizeKeywords(sent)
                .firstOrNull { w -> w.length >= 5 && w.none(Char::isDigit) }
                ?: continue
            val distractors = topKeywords
                .filterNot { it.equals(answerWord, ignoreCase = true) }
                .shuffled()
                .take(3)
            if (distractors.size < 3) continue
            val blanked = sent.replaceFirst(Regex("\\b${Regex.escape(answerWord)}\\b", RegexOption.IGNORE_CASE), "________")
            if (blanked == sent) continue
            val answerDisplay = answerWord.replaceFirstChar { it.uppercaseChar() }
            val allOptions = (distractors + answerDisplay).shuffled()
            val correctIdx = allOptions.indexOf(answerDisplay).coerceAtLeast(0)
            quiz.add(
                AiQuizQuestion(
                    question = "Lengkapi pernyataan dari dokumen berikut:\n\"$blanked\"",
                    options = allOptions,
                    correctIndex = correctIdx,
                    explanation = "Sesuai teks asli dokumen: \"$sent\""
                )
            )
        }

        return AiStudyPack(
            documentTitle = documentTitle,
            centralTopic = documentTitle.substringBeforeLast('.'),
            summary = summary,
            mindMapBranches = branches,
            flashcards = flashcards,
            quiz = quiz
        )
    }

    // -------------------------------------------------------------------------
    // Feature #13: Offline Privacy PII Redactor for Text / DOCX / PDF
    // -------------------------------------------------------------------------
    suspend fun redactSensitiveTextOffline(
        documentTitle: String,
        rawText: String,
        sampleBitmaps: List<Bitmap> = emptyList()
    ): AiRedactionResult {
        val textToRedact = buildString {
            if (rawText.isNotBlank()) append(rawText.trim())
            else if (sampleBitmaps.isNotEmpty()) {
                sampleBitmaps.take(6).forEach { bmp ->
                    val ocr = runCatching { OfflineAiCoreEngine.recognizeBitmapToPlainText(bmp) }.getOrDefault("")
                    if (ocr.isNotBlank()) {
                        if (isNotEmpty()) append("\n\n")
                        append(ocr)
                    }
                }
            }
        }.trim()
        require(textToRedact.isNotBlank()) { "Tidak ada teks yang dapat disensor pada \"$documentTitle\"." }

        val (redacted, count, categories) = redactStringPii(textToRedact)
        val summary = if (count == 0) {
            "Pemindaian privasi 100% offline selesai: tidak ditemukan NIK, nomor HP, email, rekening, atau alamat pribadi."
        } else {
            "Sensor privasi 100% offline berhasil menyamarkan $count data sensitif (${categories.joinToString(", ")}). Data tetap aman di perangkat."
        }
        return AiRedactionResult(
            summary = summary,
            redactedCount = count,
            categoriesFound = categories.toList(),
            redactedText = redacted
        )
    }

    internal fun redactStringPii(input: String): Triple<String, Int, Set<String>> {
        var text = input
        var count = 0
        val cats = linkedSetOf<String>()

        fun applyRule(regex: Regex, replacement: String, catName: String) {
            val matches = regex.findAll(text).count()
            if (matches > 0) {
                text = regex.replace(text, replacement)
                count += matches
                cats.add(catName)
            }
        }

        // Email addresses
        applyRule(Regex("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b"), "[EMAIL-DISENSOR]", "Email")
        // Indonesian NPWP (15-16 digits with dots/dashes)
        applyRule(Regex("\\b\\d{2}\\.\\d{3}\\.\\d{3}\\.\\d-\\d{3}\\.\\d{3}\\b"), "[NPWP-DISENSOR]", "NPWP")
        // 16-digit NIK / KTP / Credit Card
        applyRule(Regex("\\b\\d{16}\\b"), "[NIK-DISENSOR]", "NIK / Kartu")
        applyRule(Regex("\\b\\d{4}[- ]\\d{4}[- ]\\d{4}[- ]\\d{4}\\b"), "[REKENING-DISENSOR]", "Kartu / Rekening")
        // Phone / WhatsApp (+62 / 08xx / international)
        applyRule(Regex("(?<!\\d)(?:\\+62|62|0)8[1-9][0-9\\s-]{7,12}\\b"), "[TELEPON-DISENSOR]", "Nomor HP / WA")
        // Bank account labeled
        applyRule(Regex("(?i)(rekening|rek\\.?|no\\.?\\s*rek)\\s*[:=]?\\s*\\d{8,16}"), "$1: [REKENING-DISENSOR]", "Rekening Bank")
        // Indonesian street address
        applyRule(Regex("(?i)\\b(Jl\\.?|Jalan)\\s+[A-Za-z0-9.,\\s/-]{6,55}(?:RT\\s*\\d+/RW\\s*\\d+)?"), "[ALAMAT-DISENSOR]", "Alamat")
        // Passwords / API keys / tokens
        applyRule(Regex("(?i)(password|sandi|pin|token|secret|api[_-]?key)\\s*[:=]\\s*\\S+"), "$1: [RAHASIA-DISENSOR]", "Sandi / Token")

        return Triple(text, count, cats)
    }

    // -------------------------------------------------------------------------
    // Universal Offline File Text Extractor (DOCX, XLSX, CSV, PPTX, PDF/Photos via ML Kit OCR, TXT)
    // -------------------------------------------------------------------------
    suspend fun extractReadableFileTextOffline(file: File, maxChars: Int = 12_000): String {
        val ext = file.extension.lowercase(Locale.ROOT)
        val raw = when (ext) {
            "docx" -> OfficeDocumentEngine.readDocxText(file).getOrDefault("")
            "xlsx", "csv" -> {
                val sheets = OfficeDocumentEngine.readSpreadsheet(file).getOrDefault(emptyList())
                sheets.joinToString("\n\n") { s ->
                    AiSpreadsheetAndTableEngine.serializeSheetForPrompt(s, maxRows = 70, maxCols = 12)
                }
            }
            "pptx" -> {
                val slides = OfficeDocumentEngine.readPptx(file).getOrDefault(emptyList())
                slides.mapIndexed { idx, s -> "Slide ${idx + 1}: ${s.title}\n${s.body}\n${s.notes}" }.joinToString("\n\n")
            }
            "pdf" -> {
                val pages = renderPdfPagesOffline(file, maxPages = 4)
                try {
                    pages.mapIndexedNotNull { idx, bmp ->
                        val t = runCatching { OfflineAiCoreEngine.recognizeBitmapToPlainText(bmp) }.getOrDefault("")
                        if (t.isNotBlank()) "Halaman ${idx + 1}:\n$t" else null
                    }.joinToString("\n\n")
                } finally {
                    pages.forEach { if (!it.isRecycled) it.recycle() }
                }
            }
            "jpg", "jpeg", "png", "webp", "bmp" -> {
                val bmp = DocumentVisualExtractor.decodeFileSampled(file, maxDimension = 1280)
                try {
                    if (bmp == null) "" else runCatching { OfflineAiCoreEngine.recognizeBitmapToPlainText(bmp) }.getOrDefault("")
                } finally {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                }
            }
            else -> runCatching { file.readText() }.getOrDefault("")
        }
        return raw.trim().take(maxChars).ifBlank { "(Isi file ${file.name} kosong atau biner)" }
    }
}
