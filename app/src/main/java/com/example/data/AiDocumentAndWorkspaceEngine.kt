package com.example.data

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerateContentResponse
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

private const val DOC_AI_TAG = "AiDocWorkspaceEngine"
private const val DOC_AI_TIMEOUT = 60_000L

/**
 * Gemini AI engine (Firebase AI Logic, gemini-4-hydrogen / gemini-3.5-flash-lite) for:
 * - Photo/PDF table & batch receipt/KTP/form extraction to XLSX/CSV
 * - SQLite NL-to-SQL Query Builder & live execution
 * - Code / JSON / XML / Log Analyzer & Fixer
 * - Dual-pane Smart Diff across documents & tables
 * - Multi-document AI Chat with citations
 * - Smart Folder Search & Auto-Organizer
 * - Archive Analyzer (ZIP/RAR/7Z/TGZ) without extraction
 * - Mind Map, Flashcards & Quiz generator
 * - Privacy Redactor for text/DOCX/PDF
 */
object AiDocumentAndWorkspaceEngine {

    private val primaryJsonModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fallbackJsonModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private object GuardedJsonModel {
        suspend fun generateContent(prompt: String): GenerateContentResponse =
            AppCheckManager.runCloudAiWithRecovery(
                primary = primaryJsonModel,
                fallback = fallbackJsonModel
            ) { model ->
                model.generateContent(prompt)
            }

        suspend fun generateContent(prompt: Content): GenerateContentResponse =
            AppCheckManager.runCloudAiWithRecovery(
                primary = primaryJsonModel,
                fallback = fallbackJsonModel
            ) { model ->
                model.generateContent(prompt)
            }
    }

    private val jsonModel = GuardedJsonModel

    // -------------------------------------------------------------------------
    // Features #3 & #8: Foto / PDF Tabel & Nota/Kwitansi/KTP Massal ke XLSX/CSV
    // -------------------------------------------------------------------------
    suspend fun extractVisualFilesToSheet(
        files: List<File>,
        mode: TableExtractMode,
        maxPdfPagesPerFile: Int = 5
    ): Result<Pair<String, SheetData>> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching {
                OfflineDocumentAiEngine.extractVisualFilesToSheetOffline(files, mode, maxPdfPagesPerFile)
            }
        }
        val bitmapsToRecycle = mutableListOf<Bitmap>()
        try {
            require(files.isNotEmpty()) { "Pilih minimal 1 file foto atau PDF." }
            val visualParts = mutableListOf<Pair<String, Bitmap>>()

            for (file in files.take(10)) {
                val ext = file.extension.lowercase(Locale.ROOT)
                if (ext == "pdf") {
                    renderPdfPagesForTable(file, maxPages = maxPdfPagesPerFile).forEachIndexed { idx, bmp ->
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

            val modeInstruction = when (mode) {
                TableExtractMode.GENERAL_TABLE ->
                    "Ekstrak SEMUA tabel dari gambar/PDF ini menjadi 1 tabel rapi dengan header kolom yang akurat dan konsisten."
                TableExtractMode.RECEIPTS_INVOICES ->
                    "Ekstrak setiap nota/kwitansi/struk menjadi baris tabel terstruktur dengan kolom: [File Sumber, Tanggal, Toko/Vendor, Daftar Item Utama, Subtotal, Pajak/Diskon, Total, Metode Bayar]."
                TableExtractMode.ID_FORMS ->
                    "Ekstrak data dari KTP/kartu identitas/formulir menjadi baris tabel terstruktur dengan kolom: [File Sumber, Jenis Dokumen, Nama Lengkap, NIK/Nomor ID, Tempat & Tgl Lahir, Alamat/Instansi, Keterangan Tambahan]."
            }

            val prompt = content {
                text(
                    """
                    Anda adalah mesin OCR & ekstraksi tabel presisi tinggi (Bahasa Indonesia).
                    $modeInstruction
                    Aturan:
                    - Baca semua teks walaupun foto agak miring atau berupa scan.
                    - Jika ada beberapa gambar/halaman, gabungkan semuanya secara rapi dalam 1 matriks `rows` dengan baris pertama adalah header.
                    - Kembalikan JSON valid PERSIS seperti ini:
                    {
                      "summary": "Ringkasan jumlah dokumen dan baris tabel yang berhasil diekstrak",
                      "sheetName": "Hasil_Ekstrak",
                      "rows": [
                        ["Kolom1", "Kolom2"],
                        ["Nilai1", "Nilai2"]
                      ]
                    }
                    """.trimIndent()
                )
                visualParts.take(12).forEach { (label, bmp) ->
                    text("Dokumen: $label")
                    image(bmp)
                }
            }

            val response = withTimeout(DOC_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = AiSpreadsheetAndTableEngine.parseJsonObject(response.text.orEmpty())
            val parsedRows = AiSpreadsheetAndTableEngine.parseRowsMatrix(json.optJSONArray("rows"))
            require(parsedRows.isNotEmpty()) { "Tidak ditemukan data tabel/dokumen yang terbaca." }
            val normalized = OfficeDocumentEngine.normalizeGrid(
                parsedRows,
                minRows = maxOf(10, parsedRows.size),
                minCols = maxOf(5, parsedRows.maxOf { it.size })
            )
            val sheetName = json.optString("sheetName", "Ekstrak_AI").ifBlank { "Ekstrak_AI" }.take(28)
            Result.success(
                json.optString("summary", "Berhasil mengekstrak ${parsedRows.size - 1} baris data.") to
                    SheetData(sheetName, normalized)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(DOC_AI_TAG, "Cloud extractVisualFilesToSheet failed; falling back offline ML Kit OCR", e)
            runCatching { OfflineDocumentAiEngine.extractVisualFilesToSheetOffline(files, mode, maxPdfPagesPerFile) }
        } finally {
            bitmapsToRecycle.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    suspend fun saveExtractedSheet(
        referenceFile: File,
        sheet: SheetData,
        asCsv: Boolean
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val parent = referenceFile.parentFile ?: File(".")
            val ext = if (asCsv) "csv" else "xlsx"
            val outFile = AiSpreadsheetAndTableEngine.uniqueFile(
                parent,
                "Tabel_${referenceFile.nameWithoutExtension}_AI",
                ext
            )
            OfficeDocumentEngine.writeSpreadsheet(outFile, listOf(sheet)).getOrThrow()
            outFile
        }
    }

    private fun renderPdfPagesForTable(pdfFile: File, maxPages: Int): List<Bitmap> {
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
    // Features #5 & #14: AI Analis JSON/XML/Log & Asisten Kode / Perbaikan Error
    // -------------------------------------------------------------------------
    suspend fun assistCodeOrDataFile(
        fileName: String,
        contentText: String,
        action: AiCodeAction,
        customInstruction: String = ""
    ): Result<AiCodeAssistResult> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineDocumentAiEngine.assistCodeOrDataFileOffline(fileName, contentText, action) }
        }
        try {
            val snippet = contentText.take(18_000)
            val taskSpec = when (action) {
                AiCodeAction.EXPLAIN ->
                    "Jelaskan fungsi, alur kerja, dan struktur penting dari file kode/konfigurasi ini dengan bahasa sederhana. Kosongkan updatedCode jika tidak ada modifikasi."
                AiCodeAction.FIX_ERRORS ->
                    "Temukan semua error sintaks, bug logika, tag HTML/XML tidak tertutup, JSON tidak valid, atau kelemahan keamanan pada file ini, lalu berikan versi KODE LENGKAP yang sudah diperbaiki di field updatedCode."
                AiCodeAction.ANALYZE_DATA_LOG ->
                    "Analisis mendalam file JSON, XML, atau Log ini: cari pola error/exception/peringatan, struktur field kunci, anomali, dan saran perbaikan cepat."
                AiCodeAction.CONVERT_CSV ->
                    "Konversikan data JSON/XML ini menjadi format CSV yang rapi (atau sebaliknya jika input CSV, konversikan menjadi JSON yang rapi dan terformat). Taruh hasil konversi lengkap di field updatedCode dan isi suggestedExportExt dengan 'csv' atau 'json'."
            }

            val extra = if (customInstruction.isNotBlank()) "\nPermintaan tambahan pengguna: $customInstruction" else ""
            val prompt = """
                Anda adalah Senior Software Engineer & Data Log Analyst (Bahasa Indonesia).
                Nama file: $fileName
                Tugas: $taskSpec$extra

                Isi file:
                $snippet

                Kembalikan JSON valid PERSIS dengan struktur ini:
                {
                  "summary": "Ringkasan hasil analisis/perbaikan (2-3 kalimat, Bahasa Indonesia)",
                  "findings": ["Temuan / poin penting 1", "Temuan 2", "Temuan 3"],
                  "updatedCode": "Isi file lengkap hasil perbaikan atau konversi (atau string kosong jika tidak perlu)",
                  "suggestedExportExt": "csv atau json atau kosong"
                }
            """.trimIndent()

            val response = withTimeout(DOC_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = AiSpreadsheetAndTableEngine.parseJsonObject(response.text.orEmpty())
            Result.success(
                AiCodeAssistResult(
                    summary = json.optString("summary", "Analisis selesai."),
                    findings = AiSpreadsheetAndTableEngine.parseStringList(json.optJSONArray("findings")),
                    updatedCode = json.optString("updatedCode").takeIf { it.isNotBlank() },
                    suggestedExportExt = json.optString("suggestedExportExt").trim().ifBlank { null }
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(DOC_AI_TAG, "Cloud assistCodeOrDataFile failed; falling back offline", e)
            runCatching { OfflineDocumentAiEngine.assistCodeOrDataFileOffline(fileName, contentText, action) }
        }
    }

    // -------------------------------------------------------------------------
    // Feature #7: AI Smart Diff Dual-Pane (Pembanding 2 Dokumen / Tabel)
    // -------------------------------------------------------------------------
    suspend fun compareTwoFilesSmartDiff(fileA: File, fileB: File): Result<AiSmartDiffReport> =
        withContext(Dispatchers.IO) {
            if (AiRuntimeConfig.isOfflineFirst) {
                return@withContext runCatching { OfflineDocumentAiEngine.compareTwoFilesSmartDiffOffline(fileA, fileB) }
            }
            try {
                val textA = extractReadableFileText(fileA, maxChars = 11_000)
                val textB = extractReadableFileText(fileB, maxChars = 11_000)
                val prompt = """
                    Anda adalah auditor pembanding dokumen dan data (Smart Diff) berbahasa Indonesia.
                    Bandingkan DOKUMEN A dan DOKUMEN B berikut ini secara semantik (bukan sekadar beda spasi, tapi fokus pada perubahan angka, pasal, baris data, penambahan, dan penghapusan penting).

                    === DOKUMEN A: ${fileA.name} ===
                    $textA

                    === DOKUMEN B: ${fileB.name} ===
                    $textB

                    Kembalikan JSON valid PERSIS dengan struktur ini:
                    {
                      "headline": "Ringkasan perbandingan singkat",
                      "summary": "Penjelasan 2-3 kalimat tentang perubahan paling krusial antara file A dan B.",
                      "similarityPercent": 78,
                      "items": [
                        {
                          "category": "Berubah atau Ditambah atau Dihapus",
                          "location": "Bagian / Baris / Kolom terkait",
                          "detail": "Penjelasan spesifik apa yang berubah dari A ke B"
                        }
                      ]
                    }
                """.trimIndent()

                val response = withTimeout(DOC_AI_TIMEOUT) {
                    jsonModel.generateContent(prompt)
                }
                val json = AiSpreadsheetAndTableEngine.parseJsonObject(response.text.orEmpty())
                val arr = json.optJSONArray("items") ?: JSONArray()
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            AiSmartDiffItem(
                                category = o.optString("category", "Berubah"),
                                location = o.optString("location", "Umum"),
                                detail = o.optString("detail", "")
                            )
                        )
                    }
                }
                Result.success(
                    AiSmartDiffReport(
                        headline = json.optString("headline", "Hasil Smart Diff"),
                        summary = json.optString("summary", ""),
                        similarityPercent = json.optInt("similarityPercent", 50).coerceIn(0, 100),
                        items = items
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(DOC_AI_TAG, "Cloud compareTwoFilesSmartDiff failed; falling back offline", e)
                runCatching { OfflineDocumentAiEngine.compareTwoFilesSmartDiffOffline(fileA, fileB) }
            }
        }

    // -------------------------------------------------------------------------
    // Feature #15: AI Chat Multi-Dokumen (Tanya Gabungan Banyak File Sekaligus)
    // -------------------------------------------------------------------------
    suspend fun chatAcrossDocuments(
        files: List<File>,
        question: String
    ): Result<AiMultiDocAnswer> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineDocumentAiEngine.chatAcrossDocumentsOffline(files, question) }
        }
        try {
            require(files.isNotEmpty()) { "Pilih minimal 1 dokumen untuk ditanyakan." }
            val perFileBudget = (22_000 / files.size.coerceAtLeast(1)).coerceIn(2500, 12_000)
            val combined = buildString {
                files.take(8).forEachIndexed { idx, f ->
                    append("=== FILE ").append(idx + 1).append(": ").append(f.name).append(" ===\n")
                    append(extractReadableFileText(f, maxChars = perFileBudget))
                    append("\n\n")
                }
            }
            val prompt = """
                Anda adalah asisten riset multi-dokumen berbahasa Indonesia.
                Jawab pertanyaan pengguna berdasarkan gabungan isi dokumen berikut. Sebutkan dengan jelas nama file sumbernya.

                $combined

                Pertanyaan pengguna: "$question"

                Kembalikan JSON valid PERSIS dengan struktur ini:
                {
                  "answer": "Jawaban komprehensif, jelas, dan akurat berdasarkan isi dokumen-dokumen di atas (Bahasa Indonesia).",
                  "citations": [
                    "NamaFile1.xlsx — kutipan/alasan singkat",
                    "NamaFile2.docx — kutipan/alasan singkat"
                  ]
                }
            """.trimIndent()

            val response = withTimeout(DOC_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = AiSpreadsheetAndTableEngine.parseJsonObject(response.text.orEmpty())
            Result.success(
                AiMultiDocAnswer(
                    answer = json.optString("answer", ""),
                    citations = AiSpreadsheetAndTableEngine.parseStringList(json.optJSONArray("citations"))
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(DOC_AI_TAG, "Cloud chatAcrossDocuments failed; falling back offline", e)
            runCatching { OfflineDocumentAiEngine.chatAcrossDocumentsOffline(files, question) }
        }
    }

    // -------------------------------------------------------------------------
    // Feature #6: AI Pencarian Pintar & Pengelompokan File (Smart Organizer)
    // -------------------------------------------------------------------------
    suspend fun analyzeAndOrganizeFolder(
        folder: File,
        semanticQuery: String
    ): Result<AiOrganizePlan> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineDocumentAiEngine.analyzeAndOrganizeFolderOffline(folder, semanticQuery) }
        }
        try {
            val files = folder.listFiles()
                ?.filter { it.isFile }
                ?.sortedByDescending { it.lastModified() }
                ?.take(60)
                .orEmpty()
            require(files.isNotEmpty()) { "Folder ini tidak memiliki file untuk dianalisis." }

            val catalog = buildString {
                files.forEachIndexed { idx, f ->
                    val ext = f.extension.lowercase(Locale.ROOT)
                    val previewSnippet = if (ext in setOf("txt", "md", "csv", "json", "xml", "log", "html", "sql")) {
                        runCatching { f.readText().replace('\n', ' ').take(120) }.getOrDefault("")
                    } else ""
                    append(idx).append("|")
                        .append(f.name).append("|")
                        .append(FileFormatters.formatBytes(f.length()))
                    if (previewSnippet.isNotBlank()) append("|Cuplikan: ").append(previewSnippet)
                    append('\n')
                }
            }

            val modeText = if (semanticQuery.isBlank()) {
                "Kelompokkan semua file ke folder kategori yang rapi (misal: Keuangan, Dokumen_Kerja, Data_Tabel, Kode, Media, Arsip) dan sarankan nama file yang lebih rapi jika perlu."
            } else {
                "Cari file yang paling relevan secara semantik dengan pencarian: \"$semanticQuery\", tandai relevanceMatch=true untuk yang cocok, dan berikan kategori folder yang rapi."
            }

            val prompt = """
                Anda adalah AI Smart Organizer untuk file manager Android (Bahasa Indonesia).
                Tugas: $modeText

                Daftar file di folder `${folder.name}` (format: index|namaFile|ukuran|cuplikan):
                $catalog

                Kembalikan JSON valid PERSIS dengan struktur ini:
                {
                  "summary": "Ringkasan hasil pencarian/pengelompokan dalam Bahasa Indonesia",
                  "suggestions": [
                    {
                      "index": 0,
                      "targetFolder": "Nama_Folder_Kategori",
                      "suggestedName": "nama_file_tetap_atau_rapi.ext",
                      "reason": "Alasan singkat penempatan/kecocokan",
                      "relevanceMatch": true
                    }
                  ]
                }
                Aturan: Pertahankan ekstensi asli pada suggestedName. Jika mode pencarian aktif, tampilkan file yang paling cocok terlebih dahulu.
            """.trimIndent()

            val response = withTimeout(DOC_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = AiSpreadsheetAndTableEngine.parseJsonObject(response.text.orEmpty())
            val arr = json.optJSONArray("suggestions") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val idx = o.optInt("index", -1)
                    val file = files.getOrNull(idx) ?: continue
                    val targetFolder = AiSpreadsheetAndTableEngine.sanitizeFileSegment(
                        o.optString("targetFolder", "Lainnya")
                    ).ifBlank { "Lainnya" }
                    val suggestedName = o.optString("suggestedName", file.name).trim().ifBlank { file.name }
                    add(
                        AiOrganizeSuggestion(
                            filePath = file.absolutePath,
                            currentName = file.name,
                            targetFolder = targetFolder,
                            suggestedName = suggestedName,
                            reason = o.optString("reason", ""),
                            relevanceMatch = o.optBoolean("relevanceMatch", true)
                        )
                    )
                }
            }
            Result.success(
                AiOrganizePlan(
                    summary = json.optString("summary", "Rencana pengelompokan siap."),
                    suggestions = list
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(DOC_AI_TAG, "Cloud analyzeAndOrganizeFolder failed; falling back offline", e)
            runCatching { OfflineDocumentAiEngine.analyzeAndOrganizeFolderOffline(folder, semanticQuery) }
        }
    }

    suspend fun applyOrganizePlan(folder: File, suggestions: List<AiOrganizeSuggestion>): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                var moved = 0
                suggestions.forEach { item ->
                    val src = File(item.filePath)
                    if (!src.exists() || !src.isFile) return@forEach
                    val subDir = File(folder, item.targetFolder).apply { mkdirs() }
                    val ext = src.extension
                    val safeName = if (ext.isNotBlank() && !item.suggestedName.endsWith(".$ext", ignoreCase = true)) {
                        "${item.suggestedName}.$ext"
                    } else item.suggestedName
                    val cleanName = safeName.replace(Regex("[\\\\/:*?\"<>|]+"), "_")
                    var dest = File(subDir, cleanName)
                    if (dest.exists() && dest.absolutePath != src.absolutePath) {
                        dest = AiSpreadsheetAndTableEngine.uniqueFile(subDir, dest.nameWithoutExtension, ext)
                    }
                    if (src.renameTo(dest)) {
                        moved++
                    } else {
                        src.copyTo(dest, overwrite = false)
                        if (dest.exists() && dest.length() == src.length()) {
                            src.delete()
                            moved++
                        }
                    }
                }
                moved
            }
        }

    // -------------------------------------------------------------------------
    // Feature #19: AI Analis Isi Arsip (ZIP / RAR / 7Z / TGZ) Tanpa Ekstrak
    // -------------------------------------------------------------------------
    suspend fun analyzeArchiveWithoutExtract(
        fileName: String,
        listing: ArchiveListing
    ): Result<AiArchiveAnalysis> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineDocumentAiEngine.analyzeArchiveWithoutExtractOffline(fileName, listing) }
        }
        try {
            val totalUncompressed = listing.entries.sumOf { it.uncompressedSize.coerceAtLeast(0L) }
            val entriesSummary = buildString {
                append("Arsip: ").append(fileName)
                    .append(" | Format: ").append(listing.formatLabel)
                    .append(" | Total item: ").append(listing.entries.size)
                    .append(" | Total ukuran tak terkompresi: ")
                    .append(FileFormatters.formatBytes(totalUncompressed)).append('\n')
                listing.entries.take(150).forEach { e ->
                    append(if (e.isDirectory) "[DIR] " else "[FILE] ")
                        .append(e.name)
                        .append(" (").append(FileFormatters.formatBytes(e.uncompressedSize.coerceAtLeast(0L))).append(")\n")
                }
                if (listing.entries.size > 150) {
                    append("... dan ").append(listing.entries.size - 150).append(" entri lainnya.\n")
                }
            }

            val prompt = """
                Anda adalah analis arsip cerdas (ZIP / RAR / 7Z / TGZ) yang dapat memahami struktur arsip TANPA mengekstraknya.
                Analisis daftar isi arsip berikut dalam Bahasa Indonesia:
                $entriesSummary

                Kembalikan JSON valid PERSIS dengan struktur ini:
                {
                  "overview": "Ringkasan 2-3 kalimat tentang apa isi arsip ini (misal proyek kode, backup dokumen kantor, kumpulan foto, paket instalasi).",
                  "categoryBreakdown": ["Dokumen Office: 12 file", "Gambar: 34 file", "Kode/Konfigurasi: 8 file"],
                  "importantFiles": ["path/file_paling_penting_1 — alasan", "path/file_2 — alasan"],
                  "duplicatesOrBloat": ["File berukuran paling besar / duplikat / file sampah seperti .DS_Store atau node_modules jika ada"],
                  "safetyNote": "Catatan keamanan singkat (misal ada file eksekusi .exe/.sh/.apk atau arsip aman berisi dokumen standar)."
                }
            """.trimIndent()

            val response = withTimeout(DOC_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = AiSpreadsheetAndTableEngine.parseJsonObject(response.text.orEmpty())
            Result.success(
                AiArchiveAnalysis(
                    overview = json.optString("overview", "Analisis arsip selesai."),
                    categoryBreakdown = AiSpreadsheetAndTableEngine.parseStringList(json.optJSONArray("categoryBreakdown")),
                    importantFiles = AiSpreadsheetAndTableEngine.parseStringList(json.optJSONArray("importantFiles")),
                    duplicatesOrBloat = AiSpreadsheetAndTableEngine.parseStringList(json.optJSONArray("duplicatesOrBloat")),
                    safetyNote = json.optString("safetyNote", "Tidak ditemukan pola mencurigakan dari daftar nama file.")
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(DOC_AI_TAG, "Cloud analyzeArchiveWithoutExtract failed; falling back offline", e)
            runCatching { OfflineDocumentAiEngine.analyzeArchiveWithoutExtractOffline(fileName, listing) }
        }
    }

    // -------------------------------------------------------------------------
    // Feature #20: AI Pembuat Kuis, Flashcard & Peta Pikiran (Mind Map)
    // -------------------------------------------------------------------------
    suspend fun generateStudyPack(
        documentTitle: String,
        sourceText: String,
        sampleBitmaps: List<Bitmap> = emptyList()
    ): Result<AiStudyPack> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineDocumentAiEngine.generateStudyPackOffline(documentTitle, sourceText, sampleBitmaps) }
        }
        try {
            val trimmed = sourceText.trim().take(16_000)
            require(trimmed.isNotBlank() || sampleBitmaps.isNotEmpty()) {
                "Dokumen tidak memiliki teks atau halaman yang bisa dipelajari."
            }
            val prompt = content {
                text(
                    """
                    Anda adalah tutor belajar cerdas berbahasa Indonesia.
                    Dari dokumen "$documentTitle" berikut, buatkan:
                    1. Peta Pikiran (Mind Map): 1 topik pusat + 4 sampai 5 cabang utama, masing-masing 2-4 subtopik singkat.
                    2. Flashcard: 5 kartu tanya-jawab ringkas untuk menghafal konsep inti.
                    3. Kuis Pilihan Ganda: 5 pertanyaan berkualitas dengan 4 pilihan (A-D), indeks jawaban benar (0-3), dan penjelasan singkat.

                    Kembalikan JSON valid PERSIS dengan struktur ini:
                    {
                      "centralTopic": "Topik Utama Singkat",
                      "summary": "Ringkasan materi 2 kalimat",
                      "mindMapBranches": [
                        {"topic": "Cabang 1", "subtopics": ["Sub 1", "Sub 2"]}
                      ],
                      "flashcards": [
                        {"front": "Pertanyaan / Konsep", "back": "Jawaban singkat & jelas"}
                      ],
                      "quiz": [
                        {
                          "question": "Pertanyaan kuis?",
                          "options": ["Pilihan A", "Pilihan B", "Pilihan C", "Pilihan D"],
                          "correctIndex": 0,
                          "explanation": "Alasan mengapa pilihan ini benar"
                        }
                      ]
                    }
                    """.trimIndent()
                )
                if (trimmed.isNotBlank()) {
                    text("Isi dokumen:\n$trimmed")
                }
                sampleBitmaps.take(4).forEachIndexed { idx, bmp ->
                    text("Halaman visual ${idx + 1}:")
                    image(bmp)
                }
            }

            val response = withTimeout(DOC_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = AiSpreadsheetAndTableEngine.parseJsonObject(response.text.orEmpty())

            val branchesArr = json.optJSONArray("mindMapBranches") ?: JSONArray()
            val branches = buildList {
                for (i in 0 until branchesArr.length()) {
                    val b = branchesArr.optJSONObject(i) ?: continue
                    val topic = b.optString("topic").trim()
                    if (topic.isNotBlank()) {
                        add(
                            AiMindMapBranch(
                                topic = topic,
                                subtopics = AiSpreadsheetAndTableEngine.parseStringList(b.optJSONArray("subtopics"))
                            )
                        )
                    }
                }
            }

            val fcArr = json.optJSONArray("flashcards") ?: JSONArray()
            val flashcards = buildList {
                for (i in 0 until fcArr.length()) {
                    val f = fcArr.optJSONObject(i) ?: continue
                    val front = f.optString("front").trim()
                    val back = f.optString("back").trim()
                    if (front.isNotBlank() && back.isNotBlank()) {
                        add(AiFlashcard(front, back))
                    }
                }
            }

            val qArr = json.optJSONArray("quiz") ?: JSONArray()
            val quiz = buildList {
                for (i in 0 until qArr.length()) {
                    val q = qArr.optJSONObject(i) ?: continue
                    val question = q.optString("question").trim()
                    val opts = AiSpreadsheetAndTableEngine.parseStringList(q.optJSONArray("options"))
                    if (question.isNotBlank() && opts.size >= 2) {
                        add(
                            AiQuizQuestion(
                                question = question,
                                options = opts,
                                correctIndex = q.optInt("correctIndex", 0).coerceIn(0, opts.lastIndex),
                                explanation = q.optString("explanation", "")
                            )
                        )
                    }
                }
            }

            Result.success(
                AiStudyPack(
                    documentTitle = documentTitle,
                    centralTopic = json.optString("centralTopic", documentTitle),
                    summary = json.optString("summary", ""),
                    mindMapBranches = branches,
                    flashcards = flashcards,
                    quiz = quiz
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(DOC_AI_TAG, "Cloud generateStudyPack failed; falling back offline", e)
            runCatching { OfflineDocumentAiEngine.generateStudyPackOffline(documentTitle, sourceText, sampleBitmaps) }
        }
    }

    // -------------------------------------------------------------------------
    // Feature #13: AI Sensor & Anonimisasi Data Sensitif untuk Teks / Dokumen
    // -------------------------------------------------------------------------
    suspend fun redactSensitiveText(
        documentTitle: String,
        rawText: String,
        sampleBitmaps: List<Bitmap> = emptyList()
    ): Result<AiRedactionResult> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineDocumentAiEngine.redactSensitiveTextOffline(documentTitle, rawText, sampleBitmaps) }
        }
        try {
            val trimmed = rawText.trim().take(18_000)
            require(trimmed.isNotBlank() || sampleBitmaps.isNotEmpty()) {
                "Tidak ada teks yang bisa disensor."
            }
            val prompt = content {
                text(
                    """
                    Anda adalah mesin AI Privacy Redactor (Sensor Data Pribadi) berbahasa Indonesia.
                    Baca dokumen "$documentTitle" dan sensor SELURUH informasi sensitif seperti:
                    - NIK / KTP / Paspor / NPWP -> [NIK-DISENSOR]
                    - Nomor HP / Telepon / WA -> [TELEPON-DISENSOR]
                    - Alamat Email -> [EMAIL-DISENSOR]
                    - Nomor Rekening / Kartu Kredit -> [REKENING-DISENSOR]
                    - Alamat rumah pribadi detail -> [ALAMAT-DISENSOR]
                    - Gaji pribadi / sandi / token rahasia -> [RAHASIA-DISENSOR]
                    Pertahankan struktur dan teks non-sensitif agar dokumen tetap utuh & siap dibagikan.

                    Kembalikan JSON valid PERSIS dengan struktur ini:
                    {
                      "summary": "Ringkasan data sensitif yang ditemukan dan disensor",
                      "redactedCount": 5,
                      "categoriesFound": ["NIK", "Nomor Telepon", "Email"],
                      "redactedText": "Seluruh teks dokumen yang sudah aman setelah disensor"
                    }
                    """.trimIndent()
                )
                if (trimmed.isNotBlank()) text("Teks sumber:\n$trimmed")
                sampleBitmaps.take(4).forEachIndexed { idx, bmp ->
                    text("Halaman dokumen ${idx + 1}:")
                    image(bmp)
                }
            }

            val response = withTimeout(DOC_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = AiSpreadsheetAndTableEngine.parseJsonObject(response.text.orEmpty())
            Result.success(
                AiRedactionResult(
                    summary = json.optString("summary", "Sensor privasi selesai."),
                    redactedCount = json.optInt("redactedCount", 0).coerceAtLeast(0),
                    categoriesFound = AiSpreadsheetAndTableEngine.parseStringList(json.optJSONArray("categoriesFound")),
                    redactedText = json.optString("redactedText", "")
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(DOC_AI_TAG, "Cloud redactSensitiveText failed; falling back offline", e)
            runCatching { OfflineDocumentAiEngine.redactSensitiveTextOffline(documentTitle, rawText, sampleBitmaps) }
        }
    }

    suspend fun saveRedactedDocument(
        sourceFilePath: String,
        redactedText: String,
        asDocx: Boolean
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val src = File(sourceFilePath)
            val parent = src.parentFile ?: File(".")
            val ext = if (asDocx) "docx" else "txt"
            val outFile = AiSpreadsheetAndTableEngine.uniqueFile(
                parent,
                "${src.nameWithoutExtension}_SensorPrivasi",
                ext
            )
            if (asDocx) {
                OfficeDocumentEngine.writeDocxText(outFile, redactedText).getOrThrow()
            } else {
                outFile.writeText(redactedText)
            }
            outFile
        }
    }

    // -------------------------------------------------------------------------
    // Universal File Text Extractor (supports XLSX, CSV, DOCX, PPTX, PDF, TXT, JSON, XML, SQL)
    // -------------------------------------------------------------------------
    suspend fun extractReadableFileText(file: File, maxChars: Int = 12_000): String =
        withContext(Dispatchers.IO) {
            if (AiRuntimeConfig.isOfflineFirst) {
                return@withContext OfflineDocumentAiEngine.extractReadableFileTextOffline(file, maxChars)
            }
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
                    slides.mapIndexed { idx, s ->
                        "Slide ${idx + 1}: ${s.title}\n${s.body}\n${s.notes}"
                    }.joinToString("\n\n")
                }
                "pdf", "jpg", "jpeg", "png", "webp" -> {
                    OfflineDocumentAiEngine.extractReadableFileTextOffline(file, maxChars)
                }
                else -> runCatching { file.readText() }.getOrDefault("")
            }
            raw.trim().take(maxChars).ifBlank { "(Isi file ${file.name} kosong atau biner)" }
        }
}
