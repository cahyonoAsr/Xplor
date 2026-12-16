package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerateContentResponse
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ThinkingLevel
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

private const val SPREADSHEET_AI_TAG = "AiSpreadsheetEngine"
private const val SPREADSHEET_AI_TIMEOUT = 60_000L

/**
 * Gemini AI engine (Firebase AI Logic, gemini-4-hydrogen / gemini-3.5-flash-lite) for spreadsheet, table,
 * auto-chart, executive dashboard, audit, pivot, what-if forecasting, semantic filtering,
 * privacy redaction, smart split/merge, and DOCX/PPTX report generation.
 */
object AiSpreadsheetAndTableEngine {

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
    }

    private val jsonModel = GuardedJsonModel

    /**
     * Converts a SheetData into a compact TSV snapshot with evaluated display values
     * and Excel column letters (A, B, C...) so Gemini can reason accurately without token bloat.
     */
    fun serializeSheetForPrompt(sheet: SheetData, maxRows: Int = 120, maxCols: Int = 16): String {
        val nonEmptyRows = sheet.rows.mapIndexedNotNull { idx, row ->
            if (row.any { it.isNotBlank() }) idx to row else null
        }
        if (nonEmptyRows.isEmpty()) return "(Sheet kosong)"
        val effectiveCols = nonEmptyRows.maxOf { (_, r) ->
            val last = r.indexOfLast { it.isNotBlank() }
            if (last < 0) 0 else last + 1
        }.coerceIn(1, maxCols)

        val sb = StringBuilder()
        sb.append("Nama Sheet: ").append(sheet.name)
            .append(" | Total baris terisi: ").append(nonEmptyRows.size)
            .append(" | Kolom: A..").append(colLetter(effectiveCols - 1)).append('\n')
        sb.append("Baris\\Kolom\t")
        for (c in 0 until effectiveCols) {
            if (c > 0) sb.append('\t')
            sb.append(colLetter(c))
        }
        sb.append('\n')

        val taken = nonEmptyRows.take(maxRows)
        for ((rowIdx, row) in taken) {
            sb.append(rowIdx + 1).append('\t')
            for (c in 0 until effectiveCols) {
                if (c > 0) sb.append('\t')
                val raw = row.getOrNull(c).orEmpty()
                val display = SpreadsheetFormulaEngine.evaluateDisplay(raw, sheet.rows)
                val cellText = if (raw.startsWith("=") && display != raw) "$display [$raw]" else display
                sb.append(cellText.replace('\t', ' ').replace('\n', ' ').take(80))
            }
            sb.append('\n')
        }
        if (nonEmptyRows.size > maxRows) {
            sb.append("... (").append(nonEmptyRows.size - maxRows).append(" baris lainnya diringkas)\n")
        }
        return sb.toString()
    }

    private fun colLetter(index: Int): String {
        var n = index + 1
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    // -------------------------------------------------------------------------
    // Feature #1: AI Asisten Spreadsheet (Q&A + Generator Rumus)
    // -------------------------------------------------------------------------
    suspend fun askAndGenerateFormula(
        sheet: SheetData,
        selectedCellRef: String,
        question: String
    ): Result<AiSpreadsheetAnswer> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineSpreadsheetAiEngine.askAndGenerateFormulaOffline(sheet, selectedCellRef, question) }
        }
        try {
            val tableContext = serializeSheetForPrompt(sheet)
            val prompt = """
                Anda adalah analis data & pakar spreadsheet profesional (berbahasa Indonesia).
                Sel aktif saat ini: $selectedCellRef
                Data spreadsheet:
                $tableContext

                Permintaan pengguna: "$question"

                Jawab dalam JSON valid dengan struktur PERSIS berikut:
                {
                  "answer": "Jawaban singkat, akurat, berbasis angka nyata dari tabel di atas dalam Bahasa Indonesia.",
                  "suggestedFormula": "Rumus spreadsheet standar yang siap dimasukkan ke sel (misal =SUM(B2:B20), =AVERAGE(C2:C10), =MAX(D2:D15), =IF(B2>100,\"Tinggi\",\"Rendah\")), atau string kosong jika tidak perlu rumus.",
                  "formulaExplanation": "Penjelasan singkat cara kerja rumus tersebut (atau kosong)."
                }
            """.trimIndent()

            val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = parseJsonObject(response.text.orEmpty())
            Result.success(
                AiSpreadsheetAnswer(
                    answer = json.optString("answer", "Analisis selesai.").trim(),
                    suggestedFormula = json.optString("suggestedFormula").trim().ifBlank { null },
                    formulaExplanation = json.optString("formulaExplanation").trim().ifBlank { null }
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(SPREADSHEET_AI_TAG, "Cloud askAndGenerateFormula failed; falling back offline", e)
            runCatching { OfflineSpreadsheetAiEngine.askAndGenerateFormulaOffline(sheet, selectedCellRef, question) }
        }
    }

    // -------------------------------------------------------------------------
    // Features #2 & #12: AI Dashboard Ringkasan Eksekutif + Auto-Chart (Bar/Line/Pie)
    // -------------------------------------------------------------------------
    suspend fun generateDashboardAndCharts(sheet: SheetData): Result<AiDashboardReport> =
        withContext(Dispatchers.IO) {
            if (AiRuntimeConfig.isOfflineFirst) {
                return@withContext runCatching { OfflineSpreadsheetAiEngine.generateDashboardAndChartsOffline(sheet) }
            }
            try {
                val tableContext = serializeSheetForPrompt(sheet)
                val prompt = """
                    Anda adalah Direktur Analitik Bisnis. Buat Dashboard Eksekutif & Grafik Otomatis dari data spreadsheet ini dalam Bahasa Indonesia.
                    Data spreadsheet:
                    $tableContext

                    Kembalikan JSON valid PERSIS dengan struktur ini:
                    {
                      "headline": "Judul ringkasan eksekutif singkat",
                      "executiveSummary": "Ringkasan 2-3 kalimat tentang performa dan pola utama data.",
                      "kpis": [
                        {
                          "title": "Nama Metrik (mis. Total Penjualan)",
                          "value": "Nilai ringkas terformat (mis. Rp 45,2 Jt atau 1.240)",
                          "subtitle": "Keterangan singkat (mis. dari 25 transaksi)",
                          "trendPositive": true
                        }
                      ],
                      "charts": [
                        {
                          "title": "Judul Grafik",
                          "subtitle": "Deskripsi singkat sumbu",
                          "type": "BAR atau LINE atau PIE",
                          "unit": "Satuan (mis. Rp, Unit, %, Orang)",
                          "points": [
                            {"label": "Label 1", "value": 120.5}
                          ]
                        }
                      ],
                      "keyRecommendations": [
                        "Rekomendasi aksi konkret 1",
                        "Rekomendasi aksi konkret 2"
                      ]
                    }
                    Aturan:
                    - Buat 3 sampai 4 KPI akurat berdasarkan data asli.
                    - Buat 2 sampai 3 grafik beragam (BAR, LINE, PIE) dengan 3-8 titik data numerik nyata dari tabel.
                    - Pastikan value pada points berupa angka (double) positif/nyata, bukan string.
                """.trimIndent()

                val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                    jsonModel.generateContent(prompt)
                }
                val json = parseJsonObject(response.text.orEmpty())
                val kpis = parseKpis(json.optJSONArray("kpis"))
                val charts = parseCharts(json.optJSONArray("charts"))
                val recs = parseStringList(json.optJSONArray("keyRecommendations"))

                Result.success(
                    AiDashboardReport(
                        headline = json.optString("headline", "Ringkasan Eksekutif ${sheet.name}"),
                        executiveSummary = json.optString("executiveSummary", ""),
                        kpis = kpis,
                        charts = charts,
                        keyRecommendations = recs
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(SPREADSHEET_AI_TAG, "Cloud generateDashboardAndCharts failed; falling back offline", e)
                runCatching { OfflineSpreadsheetAiEngine.generateDashboardAndChartsOffline(sheet) }
            }
        }

    // -------------------------------------------------------------------------
    // Feature #10: AI Audit & Deteksi Anomali Data (Data Quality Checker)
    // -------------------------------------------------------------------------
    suspend fun auditDataQuality(sheet: SheetData): Result<AiAuditReport> =
        withContext(Dispatchers.IO) {
            if (AiRuntimeConfig.isOfflineFirst) {
                return@withContext runCatching { OfflineSpreadsheetAiEngine.auditDataQualityOffline(sheet) }
            }
            try {
                val tableContext = serializeSheetForPrompt(sheet)
                val prompt = """
                    Anda adalah auditor kualitas data. Periksa data spreadsheet berikut untuk mendeteksi:
                    1. Duplikat baris atau ID ganda
                    2. Nilai kosong pada kolom penting
                    3. Anomali / outlier angka (misal harga negatif, lonjakan tak wajar, salah ketik nol)
                    4. Format tanggal/teks/angka yang tidak konsisten
                    5. Salah rumus atau inkonsistensi kategori

                    Data spreadsheet:
                    $tableContext

                    Kembalikan JSON valid PERSIS dengan struktur ini:
                    {
                      "healthScore": 85,
                      "summary": "Ringkasan kondisi kualitas data dalam 2 kalimat (Bahasa Indonesia).",
                      "issues": [
                        {
                          "severity": "Tinggi atau Sedang atau Rendah",
                          "location": "Contoh: Baris 7 / Kolom C atau Sel D12",
                          "title": "Judul temuan singkat",
                          "detail": "Penjelasan anomali yang ditemukan",
                          "fixSuggestion": "Saran perbaikan cepat"
                        }
                      ]
                    }
                """.trimIndent()

                val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                    jsonModel.generateContent(prompt)
                }
                val json = parseJsonObject(response.text.orEmpty())
                val arr = json.optJSONArray("issues") ?: JSONArray()
                val issues = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            AiAuditIssue(
                                severity = o.optString("severity", "Sedang"),
                                location = o.optString("location", "Umum"),
                                title = o.optString("title", "Temuan Data"),
                                detail = o.optString("detail", ""),
                                fixSuggestion = o.optString("fixSuggestion", "")
                            )
                        )
                    }
                }
                Result.success(
                    AiAuditReport(
                        healthScore = json.optInt("healthScore", 80).coerceIn(0, 100),
                        summary = json.optString("summary", "Audit selesai."),
                        issues = issues
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(SPREADSHEET_AI_TAG, "Cloud auditDataQuality failed; falling back offline", e)
                runCatching { OfflineSpreadsheetAiEngine.auditDataQualityOffline(sheet) }
            }
        }

    // -------------------------------------------------------------------------
    // Features #1 & #18: AI Pembersih & Transformasi Massal Sheet (Batch Transform)
    // -------------------------------------------------------------------------
    suspend fun cleanOrTransformSheet(
        sheet: SheetData,
        instruction: String
    ): Result<Pair<String, SheetData>> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineSpreadsheetAiEngine.cleanOrTransformSheetOffline(sheet, instruction) }
        }
        try {
            val tableContext = serializeSheetForPrompt(sheet, maxRows = 100, maxCols = 14)
            val prompt = """
                Anda adalah mesin transformasi dan pembersihan data spreadsheet.
                Data awal:
                $tableContext

                Instruksi pengguna: "$instruction"

                Terapkan perubahan secara akurat ke seluruh baris data (misal: rapikan huruf kapital, hapus duplikat, samakan format tanggal/mata uang, tambahkan kolom perhitungan baru, atau transformasi teks massal).
                Kembalikan JSON valid PERSIS seperti ini:
                {
                  "summary": "Ringkasan singkat perubahan yang dilakukan (Bahasa Indonesia)",
                  "sheetName": "${sheet.name}",
                  "rows": [
                    ["Header1", "Header2"],
                    ["Nilai1", "Nilai2"]
                  ]
                }
                Semua elemen di dalam rows harus berupa string.
            """.trimIndent()

            val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = parseJsonObject(response.text.orEmpty())
            val parsedRows = parseRowsMatrix(json.optJSONArray("rows"))
            require(parsedRows.isNotEmpty()) { "AI tidak mengembalikan baris tabel yang valid." }
            val normalized = OfficeDocumentEngine.normalizeGrid(parsedRows, minRows = maxOf(12, parsedRows.size), minCols = maxOf(5, parsedRows.maxOf { it.size }))
            val updatedSheet = SheetData(
                name = json.optString("sheetName", sheet.name).ifBlank { sheet.name },
                rows = normalized
            )
            Result.success(json.optString("summary", "Transformasi selesai.") to updatedSheet)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(SPREADSHEET_AI_TAG, "Cloud cleanOrTransformSheet failed; falling back offline", e)
            runCatching { OfflineSpreadsheetAiEngine.cleanOrTransformSheetOffline(sheet, instruction) }
        }
    }

    // -------------------------------------------------------------------------
    // Feature #16: AI Pivot Table & Rekap Otomatis dengan Bahasa Natural
    // -------------------------------------------------------------------------
    suspend fun createPivotSheet(
        sheet: SheetData,
        instruction: String
    ): Result<Pair<String, SheetData>> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineSpreadsheetAiEngine.createPivotSheetOffline(sheet, instruction) }
        }
        try {
            val tableContext = serializeSheetForPrompt(sheet, maxRows = 150, maxCols = 16)
            val prompt = """
                Buat tabel Pivot / Rekapitulasi otomatis dari data berikut berdasarkan permintaan bahasa natural pengguna.
                Data sumber:
                $tableContext

                Permintaan Pivot: "$instruction"

                Hitung agregasi (SUM, COUNT, AVERAGE, persentase, dll.) dengan akurat berdasarkan data asli, sertakan baris "Total" di bawah jika relevan.
                Kembalikan JSON valid PERSIS dengan struktur ini:
                {
                  "summary": "Penjelasan singkat hasil rekap pivot dalam Bahasa Indonesia",
                  "sheetName": "Pivot_Rekap",
                  "rows": [
                    ["Kategori", "Jumlah Transaksi", "Total Nilai"],
                    ["Contoh", "5", "1500000"],
                    ["TOTAL", "5", "1500000"]
                  ]
                }
            """.trimIndent()

            val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = parseJsonObject(response.text.orEmpty())
            val parsedRows = parseRowsMatrix(json.optJSONArray("rows"))
            require(parsedRows.isNotEmpty()) { "Gagal menyusun tabel pivot dari data ini." }
            val pivotName = json.optString("sheetName", "Pivot AI").ifBlank { "Pivot AI" }.take(28)
            val normalized = OfficeDocumentEngine.normalizeGrid(parsedRows, minRows = maxOf(12, parsedRows.size), minCols = maxOf(5, parsedRows.maxOf { it.size }))
            Result.success(json.optString("summary", "Tabel pivot berhasil dibuat.") to SheetData(pivotName, normalized))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(SPREADSHEET_AI_TAG, "Cloud createPivotSheet failed; falling back offline", e)
            runCatching { OfflineSpreadsheetAiEngine.createPivotSheetOffline(sheet, instruction) }
        }
    }

    // -------------------------------------------------------------------------
    // Feature #21: AI Filter & Pencarian Semantik di Tabel Besar
    // -------------------------------------------------------------------------
    suspend fun semanticFilterRows(
        sheet: SheetData,
        query: String
    ): Result<AiSemanticFilterResult> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineSpreadsheetAiEngine.semanticFilterRowsOffline(sheet, query) }
        }
        try {
            val tableContext = serializeSheetForPrompt(sheet, maxRows = 180, maxCols = 16)
            val prompt = """
                Anda adalah mesin filter semantik untuk tabel besar.
                Data tabel (nomor baris ditampilkan di kolom paling kiri, dimulai dari 1 untuk header):
                $tableContext

                Kriteria pencarian semantik pengguna: "$query"

                Identifikasi SEMUA nomor baris data (mulai dari 2 ke atas; jangan sertakan header baris 1) yang cocok dengan maksud pertanyaan pengguna (termasuk sinonim, kondisi numerik, rentang waktu, atau status).
                Kembalikan JSON valid PERSIS seperti ini:
                {
                  "summary": "Penjelasan singkat berapa baris yang cocok dan kriteria yang dipakai (Bahasa Indonesia)",
                  "matchedSpreadsheetRows": [2, 5, 8]
                }
            """.trimIndent()

            val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = parseJsonObject(response.text.orEmpty())
            val arr = json.optJSONArray("matchedSpreadsheetRows") ?: JSONArray()
            val zeroBasedIndices = buildList {
                for (i in 0 until arr.length()) {
                    val oneBased = arr.optInt(i, -1)
                    val idx = oneBased - 1
                    if (idx in 1 until sheet.rows.size) add(idx)
                }
            }.distinct().sorted()

            val header = sheet.rows.firstOrNull() ?: emptyList()
            val filteredRows = buildList {
                if (header.isNotEmpty()) add(header)
                zeroBasedIndices.forEach { idx -> add(sheet.rows[idx]) }
            }
            val normalized = OfficeDocumentEngine.normalizeGrid(
                filteredRows,
                minRows = maxOf(10, filteredRows.size),
                minCols = maxOf(5, header.size)
            )
            Result.success(
                AiSemanticFilterResult(
                    summary = json.optString("summary", "Ditemukan ${zeroBasedIndices.size} baris cocok."),
                    matchedRowIndices = zeroBasedIndices,
                    filteredSheet = SheetData("Filter_AI", normalized)
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(SPREADSHEET_AI_TAG, "Cloud semanticFilterRows failed; falling back offline", e)
            runCatching { OfflineSpreadsheetAiEngine.semanticFilterRowsOffline(sheet, query) }
        }
    }

    // -------------------------------------------------------------------------
    // Feature #17: AI Prediksi & Simulasi "What-If" Data
    // -------------------------------------------------------------------------
    suspend fun forecastAndWhatIf(
        sheet: SheetData,
        scenario: String
    ): Result<AiForecastResult> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineSpreadsheetAiEngine.forecastAndWhatIfOffline(sheet, scenario) }
        }
        try {
            val tableContext = serializeSheetForPrompt(sheet, maxRows = 120, maxCols = 14)
            val prompt = """
                Anda adalah analis peramalan (forecasting) dan simulasi bisnis "What-If".
                Data historis:
                $tableContext

                Skenario / Pertanyaan What-If pengguna: "$scenario"

                Lakukan perhitungan proyeksi / simulasi realistis berdasarkan data historis di atas.
                Kembalikan JSON valid PERSIS dengan struktur ini:
                {
                  "scenarioTitle": "Judul Skenario Simulasi",
                  "summary": "Ringkasan dampak angka utama (Bahasa Indonesia, 2-3 kalimat).",
                  "projectedRows": [
                    ["Periode / Skenario", "Metrik Utama", "Perubahan (%)"],
                    ["Saat Ini", "1000000", "0%"],
                    ["Proyeksi +1", "1120000", "+12%"]
                  ],
                  "chart": {
                    "title": "Grafik Proyeksi",
                    "subtitle": "Perbandingan baseline vs proyeksi",
                    "type": "LINE",
                    "unit": "Nilai",
                    "points": [
                      {"label": "Saat Ini", "value": 1000000},
                      {"label": "Proyeksi +1", "value": 1120000}
                    ]
                  },
                  "risksAndNotes": [
                    "Asumsi utama atau risiko 1",
                    "Saran mitigasi 2"
                  ]
                }
            """.trimIndent()

            val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = parseJsonObject(response.text.orEmpty())
            val rows = parseRowsMatrix(json.optJSONArray("projectedRows"))
            val chartObj = json.optJSONObject("chart")
            val chart = chartObj?.let { parseSingleChart(it) }
            val notes = parseStringList(json.optJSONArray("risksAndNotes"))
            Result.success(
                AiForecastResult(
                    scenarioTitle = json.optString("scenarioTitle", "Simulasi What-If"),
                    summary = json.optString("summary", ""),
                    projectedRows = rows,
                    chart = chart,
                    risksAndNotes = notes
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(SPREADSHEET_AI_TAG, "Cloud forecastAndWhatIf failed; falling back offline", e)
            runCatching { OfflineSpreadsheetAiEngine.forecastAndWhatIfOffline(sheet, scenario) }
        }
    }

    // -------------------------------------------------------------------------
    // Feature #9: AI Pembuat Laporan (DOCX) & Presentasi (PPTX) Otomatis dari Data
    // -------------------------------------------------------------------------
    suspend fun generateExecutiveReportDocx(
        sourceFilePath: String,
        sheet: SheetData
    ): Result<File> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineSpreadsheetAiEngine.generateExecutiveReportDocxOffline(sourceFilePath, sheet) }
        }
        try {
            val tableContext = serializeSheetForPrompt(sheet, maxRows = 120, maxCols = 14)
            val prompt = """
                Susun laporan bisnis formal dan lengkap dalam Bahasa Indonesia berdasarkan data tabel berikut.
                Data:
                $tableContext

                Kembalikan JSON valid PERSIS dengan struktur ini:
                {
                  "title": "Judul Laporan Profesional",
                  "subtitle": "Subjudul & Ringkasan Periode",
                  "sections": [
                    {
                      "heading": "1. Ringkasan Eksekutif",
                      "paragraphs": ["Paragraf narasi analisis...", "Paragraf kedua..."],
                      "bullets": ["Poin temuan 1", "Poin temuan 2"]
                    }
                  ]
                }
                Buat minimal 4 bagian: Ringkasan Eksekutif, Analisis Data & Tren Utama, Temuan Penting / Anomali, dan Rekomendasi Strategis.
            """.trimIndent()

            val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = parseJsonObject(response.text.orEmpty())
            var nextId = 1L
            val paragraphs = mutableListOf<DocParagraph>()
            paragraphs.add(
                DocParagraph(
                    id = nextId++,
                    text = json.optString("title", "Laporan Analisis ${sheet.name}"),
                    bold = true,
                    headingLevel = 1,
                    textColorHex = "1E6FFF"
                )
            )
            val sub = json.optString("subtitle").trim()
            if (sub.isNotBlank()) {
                paragraphs.add(DocParagraph(id = nextId++, text = sub, italic = true, fontSizeSp = 13))
            }
            paragraphs.add(DocParagraph(id = nextId++, isHorizontalRule = true))

            val sections = json.optJSONArray("sections") ?: JSONArray()
            for (i in 0 until sections.length()) {
                val sec = sections.optJSONObject(i) ?: continue
                val heading = sec.optString("heading").trim()
                if (heading.isNotBlank()) {
                    paragraphs.add(DocParagraph(id = nextId++, text = heading, bold = true, headingLevel = 2))
                }
                val paras = sec.optJSONArray("paragraphs") ?: JSONArray()
                for (p in 0 until paras.length()) {
                    val text = paras.optString(p).trim()
                    if (text.isNotBlank()) {
                        paragraphs.add(DocParagraph(id = nextId++, text = text))
                    }
                }
                val bullets = sec.optJSONArray("bullets") ?: JSONArray()
                for (b in 0 until bullets.length()) {
                    val text = bullets.optString(b).trim()
                    if (text.isNotBlank()) {
                        paragraphs.add(DocParagraph(id = nextId++, text = text, listType = DocListType.BULLET))
                    }
                }
            }

            val sourceFile = File(sourceFilePath)
            val parent = sourceFile.parentFile ?: File(".")
            val baseName = sourceFile.nameWithoutExtension.ifBlank { "Data" }
            val outFile = uniqueFile(parent, "Laporan_${baseName}_AI", "docx")
            OfficeDocumentEngine.writeRichDocx(outFile, paragraphs).getOrThrow()
            Result.success(outFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(SPREADSHEET_AI_TAG, "Cloud generateExecutiveReportDocx failed; falling back offline", e)
            runCatching { OfflineSpreadsheetAiEngine.generateExecutiveReportDocxOffline(sourceFilePath, sheet) }
        }
    }

    suspend fun generatePresentationPptx(
        sourceFilePath: String,
        sheet: SheetData
    ): Result<File> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineSpreadsheetAiEngine.generatePresentationPptxOffline(sourceFilePath, sheet) }
        }
        try {
            val tableContext = serializeSheetForPrompt(sheet, maxRows = 120, maxCols = 14)
            val prompt = """
                Susun deck presentasi eksekutif 6 slide dalam Bahasa Indonesia dari data spreadsheet berikut.
                Data:
                $tableContext

                Kembalikan JSON valid PERSIS dengan struktur ini:
                {
                  "slides": [
                    {
                      "title": "Judul Slide Singkat & Kuat",
                      "bullets": ["Poin ringkas 1 dengan angka", "Poin ringkas 2", "Poin ringkas 3"],
                      "notes": "Catatan pembicara singkat"
                    }
                  ]
                }
                Buat 5 sampai 7 slide: Judul, Ringkasan KPI, Tren & Performa, Sorotan Kategori Teratas, Risiko/Perbaikan, dan Rekomendasi Aksi.
            """.trimIndent()

            val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = parseJsonObject(response.text.orEmpty())
            val arr = json.optJSONArray("slides") ?: JSONArray()
            val themes = listOf(
                SlideThemePreset.NAVY.id,
                SlideThemePreset.CORAL.id,
                SlideThemePreset.EMERALD.id,
                SlideThemePreset.ROYAL.id
            )
            val slides = buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val title = s.optString("title", "Slide ${i + 1}")
                    val bullets = parseStringList(s.optJSONArray("bullets"))
                    val body = bullets.joinToString("\n") { "• $it" }
                    add(
                        SlideData(
                            title = title,
                            body = body,
                            themeId = themes[i % themes.size],
                            layout = if (i == 0) SlideLayoutType.TITLE_COVER else SlideLayoutType.TITLE_AND_BODY,
                            notes = s.optString("notes", "")
                        )
                    )
                }
            }
            require(slides.isNotEmpty()) { "AI tidak menghasilkan slide presentasi." }
            val sourceFile = File(sourceFilePath)
            val parent = sourceFile.parentFile ?: File(".")
            val baseName = sourceFile.nameWithoutExtension.ifBlank { "Data" }
            val outFile = uniqueFile(parent, "Presentasi_${baseName}_AI", "pptx")
            OfficeDocumentEngine.writePptx(outFile, slides).getOrThrow()
            Result.success(outFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(SPREADSHEET_AI_TAG, "Cloud generatePresentationPptx failed; falling back offline", e)
            runCatching { OfflineSpreadsheetAiEngine.generatePresentationPptxOffline(sourceFilePath, sheet) }
        }
    }

    // -------------------------------------------------------------------------
    // Feature #13: AI Privacy Redactor untuk Tabel (Sensor NIK, HP, Email, Rekening)
    // -------------------------------------------------------------------------
    suspend fun redactSensitiveSheet(
        sourceFilePath: String,
        sheet: SheetData
    ): Result<Pair<File, String>> = withContext(Dispatchers.IO) {
        // Privacy Redactor always works 100% offline first so sensitive data never leaves the device!
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineSpreadsheetAiEngine.redactSensitiveSheetOffline(sourceFilePath, sheet) }
        }
        try {
            val tableContext = serializeSheetForPrompt(sheet, maxRows = 120, maxCols = 14)
            val prompt = """
                Anda adalah sistem Privacy Redactor. Sensor / anonimkan seluruh data pribadi sensitif di tabel ini:
                - Nomor KTP / NIK / NPWP -> [NIK-DISENSOR]
                - Nomor Telepon / HP / WhatsApp -> [HP-DISENSOR]
                - Alamat Email -> [EMAIL-DISENSOR]
                - Nomor Rekening / Kartu -> [REKENING-DISENSOR]
                - Alamat rumah spesifik -> [ALAMAT-DISENSOR]
                Pertahankan semua angka bisnis, nama produk, kategori, dan header agar tabel tetap bisa dianalisis.

                Data tabel:
                $tableContext

                Kembalikan JSON valid PERSIS dengan struktur ini:
                {
                  "summary": "Ringkasan jenis & jumlah data sensitif yang berhasil disensor (Bahasa Indonesia)",
                  "rows": [
                    ["Header1", "Header2"],
                    ["NilaiAman", "[NIK-DISENSOR]"]
                  ]
                }
            """.trimIndent()

            val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = parseJsonObject(response.text.orEmpty())
            val parsedRows = parseRowsMatrix(json.optJSONArray("rows"))
            require(parsedRows.isNotEmpty()) { "Gagal menghasilkan tabel hasil sensor privasi." }
            val normalized = OfficeDocumentEngine.normalizeGrid(parsedRows, minRows = maxOf(10, parsedRows.size), minCols = maxOf(5, parsedRows.maxOf { it.size }))

            val sourceFile = File(sourceFilePath)
            val parent = sourceFile.parentFile ?: File(".")
            val baseName = sourceFile.nameWithoutExtension.ifBlank { "Tabel" }
            val outFile = uniqueFile(parent, "${baseName}_SensorPrivasi", "xlsx")
            OfficeDocumentEngine.writeSpreadsheet(outFile, listOf(SheetData(sheet.name, normalized))).getOrThrow()
            Result.success(outFile to json.optString("summary", "Data sensitif berhasil disensor dan disimpan."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(SPREADSHEET_AI_TAG, "Cloud redactSensitiveSheet failed; falling back offline", e)
            runCatching { OfflineSpreadsheetAiEngine.redactSensitiveSheetOffline(sourceFilePath, sheet) }
        }
    }

    // -------------------------------------------------------------------------
    // Feature #18: Smart Split Massal (Pecah 1 Tabel Besar Jadi Banyak File per Kolom)
    // -------------------------------------------------------------------------
    suspend fun smartSplitSheetByColumn(
        sourceFilePath: String,
        sheet: SheetData,
        columnIndex: Int,
        asCsv: Boolean = false
    ): Result<AiBatchSplitResult> = withContext(Dispatchers.IO) {
        runCatching {
            val nonEmpty = sheet.rows.filter { r -> r.any { it.isNotBlank() } }
            require(nonEmpty.size >= 2) { "Minimal dibutuhkan 1 baris header dan 1 baris data." }
            val header = nonEmpty.first()
            val dataRows = nonEmpty.drop(1)
            val groups = dataRows.groupBy { row ->
                val raw = row.getOrNull(columnIndex).orEmpty()
                SpreadsheetFormulaEngine.evaluateDisplay(raw, sheet.rows).trim().ifBlank { "Tanpa_Kategori" }
            }
            require(groups.isNotEmpty()) { "Tidak ada nilai kategori untuk dipecah." }

            val sourceFile = File(sourceFilePath)
            val parent = sourceFile.parentFile ?: File(".")
            val colTitle = header.getOrNull(columnIndex)?.trim().orEmpty().ifBlank { "Kolom_${columnIndex + 1}" }
            val folderName = sanitizeFileSegment("${sourceFile.nameWithoutExtension}_Pecah_${colTitle}")
            val outDir = File(parent, folderName).apply { mkdirs() }
            val ext = if (asCsv) "csv" else "xlsx"

            val createdPaths = mutableListOf<String>()
            groups.entries.sortedBy { it.key }.forEach { (groupKey, rows) ->
                val safeName = sanitizeFileSegment(groupKey).ifBlank { "Grup" }
                val dest = uniqueFile(outDir, safeName, ext)
                val groupSheet = SheetData(safeName.take(28), listOf(header) + rows)
                OfficeDocumentEngine.writeSpreadsheet(dest, listOf(groupSheet)).getOrThrow()
                createdPaths.add(dest.absolutePath)
            }
            AiBatchSplitResult(
                outputDirPath = outDir.absolutePath,
                createdFiles = createdPaths,
                summary = "Berhasil memecah ${dataRows.size} baris menjadi ${createdPaths.size} file .$ext berdasarkan kolom \"$colTitle\"."
            )
        }
    }

    // -------------------------------------------------------------------------
    // Feature #11: AI Smart Merge / VLOOKUP Cerdas (Gabung 2 Tabel XLSX/CSV)
    // -------------------------------------------------------------------------
    suspend fun smartMergeTwoSpreadsheets(
        fileA: File,
        fileB: File,
        mergeInstruction: String
    ): Result<Pair<File, String>> = withContext(Dispatchers.IO) {
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext runCatching { OfflineSpreadsheetAiEngine.smartMergeTwoSpreadsheetsOffline(fileA, fileB, mergeInstruction) }
        }
        try {
            val sheetsA = OfficeDocumentEngine.readSpreadsheet(fileA).getOrThrow()
            val sheetsB = OfficeDocumentEngine.readSpreadsheet(fileB).getOrThrow()
            val sheetA = sheetsA.firstOrNull() ?: error("File pertama kosong.")
            val sheetB = sheetsB.firstOrNull() ?: error("File kedua kosong.")

            val ctxA = serializeSheetForPrompt(sheetA, maxRows = 90, maxCols = 12)
            val ctxB = serializeSheetForPrompt(sheetB, maxRows = 90, maxCols = 12)
            val prompt = """
                Anda adalah mesin AI Smart Merge & Fuzzy VLOOKUP untuk menggabungkan 2 tabel.
                Cocokkan baris antara Tabel A dan Tabel B meskipun penulisan nama/ID sedikit berbeda (misal huruf besar/kecil, spasi, singkatan umum) sesuai instruksi pengguna.

                === TABEL A (${fileA.name}) ===
                $ctxA

                === TABEL B (${fileB.name}) ===
                $ctxB

                Instruksi penggabungan: "${mergeInstruction.ifBlank { "Cocokkan otomatis berdasarkan kolom kunci yang paling relevan (VLOOKUP / LEFT JOIN) dan gabungkan semua kolom pentingnya." }}"

                Kembalikan JSON valid PERSIS dengan struktur ini:
                {
                  "summary": "Ringkasan hasil pencocokan, kolom kunci yang dipakai, dan jumlah baris cocok (Bahasa Indonesia)",
                  "rows": [
                    ["Kolom1", "Kolom2", "KolomGabungan"],
                    ["Data1", "Data2", "Data3"]
                  ]
                }
            """.trimIndent()

            val response = withTimeout(SPREADSHEET_AI_TIMEOUT) {
                jsonModel.generateContent(prompt)
            }
            val json = parseJsonObject(response.text.orEmpty())
            val mergedRows = parseRowsMatrix(json.optJSONArray("rows"))
            require(mergedRows.isNotEmpty()) { "AI tidak menghasilkan tabel gabungan." }

            val normalized = OfficeDocumentEngine.normalizeGrid(
                mergedRows,
                minRows = maxOf(12, mergedRows.size),
                minCols = maxOf(5, mergedRows.maxOf { it.size })
            )
            val parent = fileA.parentFile ?: File(".")
            val outFile = uniqueFile(parent, "Gabungan_${fileA.nameWithoutExtension}_${fileB.nameWithoutExtension}", "xlsx")
            OfficeDocumentEngine.writeSpreadsheet(outFile, listOf(SheetData("Hasil_Merge_AI", normalized))).getOrThrow()
            Result.success(outFile to json.optString("summary", "Dua tabel berhasil digabungkan."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(SPREADSHEET_AI_TAG, "Cloud smartMergeTwoSpreadsheets failed; falling back offline", e)
            runCatching { OfflineSpreadsheetAiEngine.smartMergeTwoSpreadsheetsOffline(fileA, fileB, mergeInstruction) }
        }
    }

    // -------------------------------------------------------------------------
    // JSON & File Helpers
    // -------------------------------------------------------------------------
    internal fun parseJsonObject(raw: String): JSONObject {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        val slice = if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
        return JSONObject(slice)
    }

    internal fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotBlank()) add(s)
            }
        }
    }

    internal fun parseRowsMatrix(arr: JSONArray?): List<List<String>> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val rowArr = arr.optJSONArray(i) ?: continue
                val row = List(rowArr.length()) { c ->
                    val v = rowArr.opt(c)
                    if (v == null || v == JSONObject.NULL) "" else v.toString()
                }
                add(row)
            }
        }
    }

    private fun parseKpis(arr: JSONArray?): List<AiKpiCard> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val trend: Boolean? = if (o.has("trendPositive") && !o.isNull("trendPositive")) {
                    o.optBoolean("trendPositive")
                } else null
                add(
                    AiKpiCard(
                        title = o.optString("title", "Metrik"),
                        value = o.optString("value", "-"),
                        subtitle = o.optString("subtitle", ""),
                        trendPositive = trend
                    )
                )
            }
        }
    }

    private fun parseCharts(arr: JSONArray?): List<AiChartSpec> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                parseSingleChart(o)?.let { add(it) }
            }
        }
    }

    private fun parseSingleChart(o: JSONObject): AiChartSpec? {
        val ptsArr = o.optJSONArray("points") ?: return null
        val points = buildList {
            for (j in 0 until ptsArr.length()) {
                val p = ptsArr.optJSONObject(j) ?: continue
                val label = p.optString("label").trim()
                val num = p.optDouble("value", Double.NaN)
                if (label.isNotBlank() && !num.isNaN() && num.isFinite()) {
                    add(AiChartPoint(label, num))
                }
            }
        }
        if (points.isEmpty()) return null
        val typeStr = o.optString("type", "BAR").uppercase(Locale.ROOT)
        val type = when {
            typeStr.contains("PIE") -> AiChartType.PIE
            typeStr.contains("LINE") -> AiChartType.LINE
            else -> AiChartType.BAR
        }
        return AiChartSpec(
            title = o.optString("title", "Grafik Data"),
            subtitle = o.optString("subtitle", ""),
            type = type,
            unit = o.optString("unit", ""),
            points = points
        )
    }

    internal fun sanitizeFileSegment(raw: String): String {
        return raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|]+"), "_")
            .replace(Regex("\\s+"), "_")
            .take(40)
    }

    internal fun uniqueFile(dir: File, baseName: String, ext: String): File {
        val cleanBase = sanitizeFileSegment(baseName).ifBlank { "Output" }
        var candidate = File(dir, "$cleanBase.$ext")
        var idx = 2
        while (candidate.exists()) {
            candidate = File(dir, "${cleanBase}_$idx.$ext")
            idx++
        }
        return candidate
    }
}
