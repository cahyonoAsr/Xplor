package com.example.data

import java.io.File
import java.text.DecimalFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 100% Offline, real statistical & algorithmic AI engine for spreadsheets and tables.
 * Handles Q&A + formula generation, executive KPI dashboards & charts, data quality audit,
 * dynamic pivot tables, semantic filtering, OLS linear regression & What-If simulation,
 * batch transformations, privacy PII redaction, fuzzy VLOOKUP merge, and DOCX/PPTX generation.
 */
object OfflineSpreadsheetAiEngine {

    private data class EvaluatedTable(
        val headers: List<String>,
        val dataRows: List<List<String>>,
        val originalRowIndices: List<Int>,
        val numericCols: Map<Int, List<Double>>,
        val textCols: List<Int>
    )

    private fun evaluateTable(sheet: SheetData): EvaluatedTable {
        val nonEmpty = sheet.rows.mapIndexedNotNull { idx, r ->
            if (r.any { it.isNotBlank() }) idx to r else null
        }
        if (nonEmpty.isEmpty()) {
            return EvaluatedTable(emptyList(), emptyList(), emptyList(), emptyMap(), emptyList())
        }
        val maxCol = nonEmpty.maxOf { (_, r) ->
            val last = r.indexOfLast { it.isNotBlank() }
            if (last < 0) 0 else last + 1
        }.coerceAtLeast(1)

        val headers = List(maxCol) { c ->
            val raw = nonEmpty.first().second.getOrNull(c).orEmpty()
            SpreadsheetFormulaEngine.evaluateDisplay(raw, sheet.rows).trim().ifBlank { "Kolom_${colLetter(c)}" }
        }
        val dataPairs = nonEmpty.drop(1)
        val dataRows = dataPairs.map { (_, r) ->
            List(maxCol) { c ->
                SpreadsheetFormulaEngine.evaluateDisplay(r.getOrNull(c).orEmpty(), sheet.rows).trim()
            }
        }
        val origIndices = dataPairs.map { it.first }

        val numericCols = mutableMapOf<Int, List<Double>>()
        val textCols = mutableListOf<Int>()
        for (c in 0 until maxCol) {
            val nums = dataRows.mapNotNull { parseFlexibleNumber(it.getOrNull(c).orEmpty()) }
            val nonBlank = dataRows.count { it.getOrNull(c).orEmpty().isNotBlank() }
            if (nonBlank > 0 && nums.size >= (nonBlank * 0.5).coerceAtLeast(1.0)) {
                numericCols[c] = nums
            } else if (nonBlank > 0) {
                textCols.add(c)
            }
        }
        return EvaluatedTable(headers, dataRows, origIndices, numericCols, textCols)
    }

    internal fun parseFlexibleNumber(raw: String): Double? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val cleaned = s
            .replace(Regex("(?i)^(rp|idr|usd|\\$|€|£)\\.?\\s*"), "")
            .replace("%", "")
            .replace(" ", "")
        if (cleaned.isEmpty()) return null

        // Indonesian format: 1.250.000,50 or 1.250.000
        val normalized = when {
            Regex("^-?\\d{1,3}(\\.\\d{3})+(,\\d+)?$").matches(cleaned) ->
                cleaned.replace(".", "").replace(",", ".")
            Regex("^-?\\d{1,3}(,\\d{3})+(\\.\\d+)?$").matches(cleaned) ->
                cleaned.replace(",", "")
            cleaned.count { it == ',' } == 1 && !cleaned.contains('.') ->
                cleaned.replace(",", ".")
            else -> cleaned
        }
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() }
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

    private fun fmtNum(v: Double): String {
        val absV = abs(v)
        return when {
            absV >= 1_000_000_000.0 -> "${DecimalFormat("#,##0.##").format(v / 1_000_000_000.0)} M"
            absV >= 1_000_000.0 -> "${DecimalFormat("#,##0.##").format(v / 1_000_000.0)} Jt"
            abs(v - v.toLong()) < 1e-6 -> DecimalFormat("#,##0").format(v.toLong())
            else -> DecimalFormat("#,##0.##").format(v)
        }
    }

    private fun matchColumnByQuery(table: EvaluatedTable, query: String, preferNumeric: Boolean): Int {
        val qLower = query.lowercase(Locale.ROOT)
        // Check explicit column letter e.g. "kolom c" or "col b"
        val letterMatch = Regex("(?i)\\b(?:kolom|col)\\s+([a-z]{1,2})\\b").find(query)
        if (letterMatch != null) {
            val letters = letterMatch.groupValues[1].uppercase(Locale.ROOT)
            var colIdx = 0
            for (ch in letters) colIdx = colIdx * 26 + (ch - 'A' + 1)
            val idx = colIdx - 1
            if (idx in table.headers.indices) return idx
        }
        // Match by header name overlap
        val bestByHeader = table.headers.indices
            .map { idx ->
                val h = table.headers[idx].lowercase(Locale.ROOT)
                val score = when {
                    h.length >= 2 && qLower.contains(h) -> 10 + h.length
                    h.split(Regex("\\W+")).any { tok -> tok.length >= 3 && qLower.contains(tok) } -> 6
                    else -> 0
                }
                idx to score
            }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first
        if (bestByHeader != null) return bestByHeader
        return if (preferNumeric) {
            table.numericCols.keys.lastOrNull() ?: 0
        } else {
            table.textCols.firstOrNull() ?: 0
        }
    }

    // -------------------------------------------------------------------------
    // Feature #1: Offline AI Spreadsheet Assistant & Formula Generator
    // -------------------------------------------------------------------------
    fun askAndGenerateFormulaOffline(
        sheet: SheetData,
        selectedCellRef: String,
        question: String
    ): AiSpreadsheetAnswer {
        val table = evaluateTable(sheet)
        if (table.dataRows.isEmpty()) {
            return AiSpreadsheetAnswer(
                answer = "Sheet \"${sheet.name}\" belum memiliki baris data untuk dianalisis.",
                suggestedFormula = null,
                formulaExplanation = null
            )
        }

        val q = question.lowercase(Locale.ROOT)
        val colIdx = matchColumnByQuery(table, question, preferNumeric = true)
        val colName = table.headers.getOrElse(colIdx) { "Kolom ${colLetter(colIdx)}" }
        val lastRow = (table.originalRowIndices.lastOrNull() ?: table.dataRows.size) + 1
        val range = "${colLetter(colIdx)}2:${colLetter(colIdx)}$lastRow"
        val nums = table.numericCols[colIdx].orEmpty()
        val labelCol = table.textCols.firstOrNull { it != colIdx } ?: 0

        return when {
            q.contains("rata") || q.contains("average") || q.contains("mean") -> {
                val avg = if (nums.isNotEmpty()) nums.average() else 0.0
                AiSpreadsheetAnswer(
                    answer = "Rata-rata kolom \"$colName\" dari ${nums.size} data numerik adalah ${fmtNum(avg)} (Mode Offline).",
                    suggestedFormula = "=AVERAGE($range)",
                    formulaExplanation = "Menghitung nilai rata-rata kolom $colName pada rentang $range."
                )
            }
            q.contains("tertinggi") || q.contains("terbesar") || q.contains("maks") || q.contains("max") || q.contains("top") -> {
                val maxPair = table.dataRows.mapNotNull { r ->
                    parseFlexibleNumber(r.getOrNull(colIdx).orEmpty())?.let { v -> r.getOrNull(labelCol).orEmpty() to v }
                }.maxByOrNull { it.second }
                val desc = if (maxPair != null) {
                    "Nilai tertinggi pada \"$colName\" adalah ${fmtNum(maxPair.second)} (${maxPair.first.ifBlank { "baris teratas" }})."
                } else "Tidak ditemukan nilai numerik pada kolom \"$colName\"."
                AiSpreadsheetAnswer(
                    answer = desc,
                    suggestedFormula = "=MAX($range)",
                    formulaExplanation = "Mencari angka maksimum pada rentang $range."
                )
            }
            q.contains("terendah") || q.contains("terkecil") || q.contains("min") -> {
                val minPair = table.dataRows.mapNotNull { r ->
                    parseFlexibleNumber(r.getOrNull(colIdx).orEmpty())?.let { v -> r.getOrNull(labelCol).orEmpty() to v }
                }.minByOrNull { it.second }
                val desc = if (minPair != null) {
                    "Nilai terendah pada \"$colName\" adalah ${fmtNum(minPair.second)} (${minPair.first.ifBlank { "baris terkait" }})."
                } else "Tidak ditemukan nilai numerik pada kolom \"$colName\"."
                AiSpreadsheetAnswer(
                    answer = desc,
                    suggestedFormula = "=MIN($range)",
                    formulaExplanation = "Mencari angka minimum pada rentang $range."
                )
            }
            q.contains("jumlah baris") || q.contains("berapa baris") || q.contains("berapa data") || q.contains("count") -> {
                val nonEmptyInCol = table.dataRows.count { it.getOrNull(colIdx).orEmpty().isNotBlank() }
                AiSpreadsheetAnswer(
                    answer = "Terdapat ${table.dataRows.size} baris data aktif ($nonEmptyInCol sel terisi di kolom \"$colName\").",
                    suggestedFormula = "=COUNTA($range)",
                    formulaExplanation = "Menghitung jumlah sel terisi pada rentang $range."
                )
            }
            else -> {
                val total = nums.sum()
                val avg = if (nums.isNotEmpty()) nums.average() else 0.0
                val maxV = nums.maxOrNull() ?: 0.0
                val minV = nums.minOrNull() ?: 0.0
                AiSpreadsheetAnswer(
                    answer = "Ringkasan kolom \"$colName\" (${nums.size} angka, sel aktif $selectedCellRef): Total = ${fmtNum(total)}, Rata-rata = ${fmtNum(avg)}, Tertinggi = ${fmtNum(maxV)}, Terendah = ${fmtNum(minV)}.",
                    suggestedFormula = if (nums.isNotEmpty()) "=SUM($range)" else "=COUNTA($range)",
                    formulaExplanation = if (nums.isNotEmpty()) {
                        "Menjumlahkan seluruh nilai pada kolom $colName ($range)."
                    } else {
                        "Menghitung jumlah entri terisi di kolom $colName."
                    }
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Features #2 & #12: Offline Executive KPI Dashboard + Auto-Charts
    // -------------------------------------------------------------------------
    fun generateDashboardAndChartsOffline(sheet: SheetData): AiDashboardReport {
        val table = evaluateTable(sheet)
        if (table.dataRows.isEmpty()) {
            return AiDashboardReport(
                headline = "Ringkasan ${sheet.name}",
                executiveSummary = "Tabel masih kosong. Tambahkan minimal 1 baris header dan 1 baris data.",
                kpis = emptyList(),
                charts = emptyList(),
                keyRecommendations = listOf("Isi data tabel terlebih dahulu untuk menghasilkan KPI dan grafik otomatis.")
            )
        }

        val primaryNumCol = table.numericCols.entries
            .maxByOrNull { (_, vals) -> vals.sumOf { abs(it) } }?.key
        val secondaryNumCol = table.numericCols.keys.firstOrNull { it != primaryNumCol }
        val labelCol = table.textCols.firstOrNull() ?: 0

        val kpis = mutableListOf<AiKpiCard>()
        kpis.add(
            AiKpiCard(
                title = "Total Baris Data",
                value = fmtNum(table.dataRows.size.toDouble()),
                subtitle = "${table.headers.size} kolom aktif",
                trendPositive = true
            )
        )

        val charts = mutableListOf<AiChartSpec>()
        val recs = mutableListOf<String>()

        if (primaryNumCol != null) {
            val colName = table.headers[primaryNumCol]
            val nums = table.numericCols[primaryNumCol].orEmpty()
            val total = nums.sum()
            val avg = nums.average()
            val maxV = nums.maxOrNull() ?: 0.0
            val trendUp = if (nums.size >= 4) nums.takeLast(nums.size / 2).average() >= nums.take(nums.size / 2).average() else true

            kpis.add(
                AiKpiCard(
                    title = "Total $colName",
                    value = fmtNum(total),
                    subtitle = "dari ${nums.size} entri",
                    trendPositive = trendUp
                )
            )
            kpis.add(
                AiKpiCard(
                    title = "Rata-rata $colName",
                    value = fmtNum(avg),
                    subtitle = "Maks: ${fmtNum(maxV)}",
                    trendPositive = trendUp
                )
            )

            // Group by category for BAR & PIE charts
            val grouped = linkedMapOf<String, Double>()
            table.dataRows.forEachIndexed { idx, row ->
                val v = parseFlexibleNumber(row.getOrNull(primaryNumCol).orEmpty()) ?: return@forEachIndexed
                val lbl = row.getOrNull(labelCol).orEmpty().ifBlank { "Baris ${idx + 2}" }.take(22)
                grouped[lbl] = (grouped[lbl] ?: 0.0) + v
            }
            val topGrouped = grouped.entries.sortedByDescending { it.value }.take(8)
            if (topGrouped.isNotEmpty()) {
                charts.add(
                    AiChartSpec(
                        title = "Top $colName per ${table.headers[labelCol]}",
                        subtitle = "Peringkat nilai tertinggi (Offline AI)",
                        type = AiChartType.BAR,
                        unit = "",
                        points = topGrouped.map { AiChartPoint(it.key, it.value) }
                    )
                )
                val top1 = topGrouped.first()
                val share = if (total > 0) (top1.value / total * 100.0) else 0.0
                kpis.add(
                    AiKpiCard(
                        title = "Kontributor Utama",
                        value = top1.key.take(14),
                        subtitle = "${fmtNum(top1.value)} (${DecimalFormat("0.#").format(share)}%)",
                        trendPositive = true
                    )
                )
                recs.add("Fokuskan perhatian pada \"${top1.key}\" yang menyumbang ${DecimalFormat("0.#").format(share)}% dari total $colName.")
            }

            // LINE chart for sequential trend
            val trendPoints = table.dataRows.mapIndexedNotNull { idx, row ->
                val v = parseFlexibleNumber(row.getOrNull(primaryNumCol).orEmpty()) ?: return@mapIndexedNotNull null
                val lbl = row.getOrNull(labelCol).orEmpty().ifBlank { "#${idx + 1}" }.take(12)
                AiChartPoint(lbl, v)
            }.take(10)
            if (trendPoints.size >= 3) {
                charts.add(
                    AiChartSpec(
                        title = "Tren $colName",
                        subtitle = "Pergerakan nilai berurutan antar baris",
                        type = AiChartType.LINE,
                        unit = "",
                        points = trendPoints
                    )
                )
            }

            // PIE chart for top 5 positive categories
            val piePts = topGrouped.filter { it.value > 0 }.take(5)
            if (piePts.size >= 2) {
                charts.add(
                    AiChartSpec(
                        title = "Proporsi $colName",
                        subtitle = "Distribusi 5 kategori teratas",
                        type = AiChartType.PIE,
                        unit = "",
                        points = piePts.map { AiChartPoint(it.key, it.value) }
                    )
                )
            }

            recs.add(
                if (trendUp) "Tren paruh akhir $colName menunjukkan arah positif dibanding awal periode."
                else "Tren paruh akhir $colName menurun dibanding awal; evaluasi item dengan nilai di bawah rata-rata (${fmtNum(avg)})."
            )
        }

        if (secondaryNumCol != null) {
            val secName = table.headers[secondaryNumCol]
            val secVals = table.numericCols[secondaryNumCol].orEmpty()
            if (kpis.size < 4 && secVals.isNotEmpty()) {
                kpis.add(
                    AiKpiCard(
                        title = "Total $secName",
                        value = fmtNum(secVals.sum()),
                        subtitle = "Rata-rata ${fmtNum(secVals.average())}",
                        trendPositive = true
                    )
                )
            }
        }

        val emptyCount = table.dataRows.sumOf { r -> r.count { it.isBlank() } }
        if (emptyCount > 0) {
            recs.add("Ditemukan $emptyCount sel kosong — jalankan Audit Kualitas Data untuk merapikan entri yang belum lengkap.")
        } else {
            recs.add("Seluruh sel pada kolom utama terisi lengkap tanpa kekosongan data.")
        }

        val summary = buildString {
            append("Analisis offline terhadap ${table.dataRows.size} baris dan ${table.headers.size} kolom pada sheet \"${sheet.name}\". ")
            if (primaryNumCol != null) {
                val vals = table.numericCols[primaryNumCol].orEmpty()
                append("Metrik utama \"${table.headers[primaryNumCol]}\" mencatat total ${fmtNum(vals.sum())} dengan rata-rata ${fmtNum(vals.average())}.")
            }
        }

        return AiDashboardReport(
            headline = "Dashboard Eksekutif ${sheet.name}",
            executiveSummary = summary,
            kpis = kpis.take(4),
            charts = charts,
            keyRecommendations = recs
        )
    }

    // -------------------------------------------------------------------------
    // Feature #10: Offline Statistical Data Quality Audit & Outlier Detection
    // -------------------------------------------------------------------------
    fun auditDataQualityOffline(sheet: SheetData): AiAuditReport {
        val table = evaluateTable(sheet)
        if (table.dataRows.isEmpty()) {
            return AiAuditReport(100, "Tabel masih kosong sehingga tidak ada anomali yang ditemukan.", emptyList())
        }

        val issues = mutableListOf<AiAuditIssue>()
        var penalty = 0

        // 1. Duplicate rows
        val seen = mutableMapOf<String, Int>()
        table.dataRows.forEachIndexed { idx, row ->
            val key = row.joinToString("|") { it.trim().lowercase(Locale.ROOT) }
            val firstIdx = seen[key]
            if (firstIdx != null) {
                issues.add(
                    AiAuditIssue(
                        severity = "Tinggi",
                        location = "Baris ${table.originalRowIndices[idx] + 1}",
                        title = "Baris Duplikat Terdeteksi",
                        detail = "Isi baris identik dengan Baris ${table.originalRowIndices[firstIdx] + 1}.",
                        fixSuggestion = "Jalankan Transformasi 'Hapus baris duplikat' untuk membersihkan."
                    )
                )
                penalty += 8
            } else {
                seen[key] = idx
            }
        }

        // 2. Empty cells per column & formula errors
        for (c in table.headers.indices) {
            val emptyRows = mutableListOf<Int>()
            table.dataRows.forEachIndexed { rIdx, row ->
                val v = row.getOrNull(c).orEmpty()
                if (v.isBlank()) {
                    emptyRows.add(table.originalRowIndices[rIdx] + 1)
                } else if (v.startsWith("#") && v.uppercase(Locale.ROOT) in setOf("#REF!", "#DIV/0!", "#VALUE!", "#NAME?", "#ERROR!")) {
                    issues.add(
                        AiAuditIssue(
                            severity = "Tinggi",
                            location = "Sel ${colLetter(c)}${table.originalRowIndices[rIdx] + 1}",
                            title = "Error Rumus ($v)",
                            detail = "Rumus pada sel ini menghasilkan error perhitungan.",
                            fixSuggestion = "Periksa referensi sel atau pembagian dengan angka nol."
                        )
                    )
                    penalty += 10
                }
            }
            if (emptyRows.isNotEmpty()) {
                val sampleRows = emptyRows.take(5).joinToString(", ")
                issues.add(
                    AiAuditIssue(
                        severity = if (emptyRows.size > table.dataRows.size / 4) "Sedang" else "Rendah",
                        location = "Kolom ${colLetter(c)} (${table.headers[c]})",
                        title = "${emptyRows.size} Sel Kosong",
                        detail = "Nilai kosong ditemukan pada baris: $sampleRows${if (emptyRows.size > 5) ", dll." else ""}.",
                        fixSuggestion = "Lengkapi nilai kosong atau isi dengan nilai default (0 / '-')."
                    )
                )
                penalty += (emptyRows.size * 2).coerceAtMost(12)
            }
        }

        // 3. Statistical Z-score / IQR Outliers & negative anomalies in numeric columns
        table.numericCols.forEach { (c, nums) ->
            if (nums.size < 4) return@forEach
            val mean = nums.average()
            val std = sqrt(nums.map { (it - mean).pow(2) }.average())
            if (std > 1e-9) {
                table.dataRows.forEachIndexed { rIdx, row ->
                    val v = parseFlexibleNumber(row.getOrNull(c).orEmpty()) ?: return@forEachIndexed
                    val z = abs(v - mean) / std
                    if (z >= 2.6) {
                        issues.add(
                            AiAuditIssue(
                                severity = "Sedang",
                                location = "Sel ${colLetter(c)}${table.originalRowIndices[rIdx] + 1}",
                                title = "Outlier Angka Ekstrem (${fmtNum(v)})",
                                detail = "Nilai di kolom \"${table.headers[c]}\" menyimpang jauh (${DecimalFormat("0.1").format(z)}σ) dari rata-rata ${fmtNum(mean)}.",
                                fixSuggestion = "Periksa kemungkinan salah ketik angka nol atau satuan."
                            )
                        )
                        penalty += 5
                    }
                }
            }
            val positiveCount = nums.count { it > 0 }
            val negCount = nums.count { it < 0 }
            if (negCount in 1..2 && positiveCount >= nums.size - 2) {
                issues.add(
                    AiAuditIssue(
                        severity = "Tinggi",
                        location = "Kolom ${colLetter(c)} (${table.headers[c]})",
                        title = "Nilai Negatif Tak Wajar",
                        detail = "Ditemukan $negCount angka negatif di tengah mayoritas data positif.",
                        fixSuggestion = "Verifikasi apakah angka negatif tersebut merupakan retur atau salah input tanda minus."
                    )
                )
                penalty += 7
            }
        }

        val score = (100 - penalty).coerceIn(25, 100)
        val summary = if (issues.isEmpty()) {
            "Kualitas data sangat baik (Skor $score/100). Tidak ditemukan duplikat, sel kosong, maupun outlier ekstrem pada ${table.dataRows.size} baris."
        } else {
            "Audit offline menemukan ${issues.size} temuan kualitas data dari ${table.dataRows.size} baris dengan skor kesehatan $score/100."
        }
        return AiAuditReport(score, summary, issues.take(25))
    }

    // -------------------------------------------------------------------------
    // Feature #18: Offline Batch Clean & Transform Sheet
    // -------------------------------------------------------------------------
    fun cleanOrTransformSheetOffline(
        sheet: SheetData,
        instruction: String
    ): Pair<String, SheetData> {
        val table = evaluateTable(sheet)
        require(table.headers.isNotEmpty()) { "Sheet kosong tidak dapat ditransformasi." }

        val inst = instruction.lowercase(Locale.ROOT)
        var rows = table.dataRows.map { it.toMutableList() }.toMutableList()
        val headers = table.headers.toMutableList()
        val actions = mutableListOf<String>()

        // Always trim excessive whitespace
        var trimmedCount = 0
        rows.forEach { r ->
            for (i in r.indices) {
                val cleaned = r[i].trim().replace(Regex("\\s{2,}"), " ")
                if (cleaned != r[i]) {
                    r[i] = cleaned
                    trimmedCount++
                }
            }
        }
        if (trimmedCount > 0) actions.add("merapikan spasi pada $trimmedCount sel")

        // Remove duplicate rows
        if (inst.contains("duplikat") || inst.contains("ganda") || inst.contains("bersih") || inst.contains("rapi")) {
            val before = rows.size
            val seen = HashSet<String>()
            rows = rows.filter { r ->
                seen.add(r.joinToString("|") { it.lowercase(Locale.ROOT) })
            }.toMutableList()
            val removed = before - rows.size
            if (removed > 0) actions.add("menghapus $removed baris duplikat")
        }

        // Case normalization
        when {
            inst.contains("kapital semua") || inst.contains("uppercase") || inst.contains("huruf besar") -> {
                rows.forEach { r -> for (i in r.indices) if (parseFlexibleNumber(r[i]) == null) r[i] = r[i].uppercase(Locale.ROOT) }
                actions.add("mengubah teks ke HURUF BESAR")
            }
            inst.contains("huruf kecil") || inst.contains("lowercase") -> {
                rows.forEach { r -> for (i in r.indices) if (parseFlexibleNumber(r[i]) == null) r[i] = r[i].lowercase(Locale.ROOT) }
                actions.add("mengubah teks ke huruf kecil")
            }
            inst.contains("kapital") || inst.contains("title") || inst.contains("rapi") -> {
                rows.forEach { r ->
                    for (i in r.indices) {
                        if (parseFlexibleNumber(r[i]) == null && r[i].isNotBlank()) {
                            r[i] = r[i].split(" ").joinToString(" ") { w ->
                                if (w.length <= 1) w.uppercase(Locale.ROOT)
                                else w.lowercase(Locale.ROOT).replaceFirstChar { it.uppercaseChar() }
                            }
                        }
                    }
                }
                actions.add("menyeragamkan huruf kapital (Title Case)")
            }
        }

        // Fill empty cells
        if (inst.contains("isi kosong") || inst.contains("kosong")) {
            var filled = 0
            rows.forEach { r ->
                for (i in r.indices) {
                    if (r[i].isBlank()) {
                        r[i] = if (i in table.numericCols) "0" else "-"
                        filled++
                    }
                }
            }
            if (filled > 0) actions.add("mengisi $filled sel kosong")
        }

        // Sort rows
        if (inst.contains("urut") || inst.contains("sort")) {
            val colIdx = matchColumnByQuery(table, instruction, preferNumeric = inst.contains("terbesar") || inst.contains("tertinggi") || inst.contains("terkecil"))
            val desc = inst.contains("z-a") || inst.contains("turun") || inst.contains("terbesar") || inst.contains("tertinggi") || inst.contains("desc")
            if (colIdx in table.numericCols) {
                rows.sortWith(compareBy<MutableList<String>> { parseFlexibleNumber(it.getOrNull(colIdx).orEmpty()) ?: 0.0 })
            } else {
                rows.sortWith(compareBy<MutableList<String>> { it.getOrNull(colIdx).orEmpty().lowercase(Locale.ROOT) })
            }
            if (desc) rows.reverse()
            actions.add("mengurutkan berdasarkan \"${headers.getOrElse(colIdx) { "Kolom" }}\" (${if (desc) "menurun" else "menaik"})")
        }

        // Optional percentage / tax / discount computed column
        val pctMatch = Regex("(\\d+(?:[.,]\\d+)?)\\s*%").find(inst)
        if (pctMatch != null && (inst.contains("diskon") || inst.contains("pajak") || inst.contains("ppn") || inst.contains("naik") || inst.contains("tambah kolom"))) {
            val pct = pctMatch.groupValues[1].replace(",", ".").toDoubleOrNull() ?: 10.0
            val numCol = table.numericCols.keys.lastOrNull()
            if (numCol != null) {
                val isDiscount = inst.contains("diskon") || inst.contains("potong")
                val mult = if (isDiscount) (1.0 - pct / 100.0) else (1.0 + pct / 100.0)
                val newColTitle = if (isDiscount) "Setelah_Diskon_${pct.roundToInt()}%" else "Setelah_+${pct.roundToInt()}%"
                headers.add(newColTitle)
                rows.forEach { r ->
                    val v = parseFlexibleNumber(r.getOrNull(numCol).orEmpty())
                    r.add(if (v != null) DecimalFormat("0.##").format(v * mult) else "")
                }
                actions.add("menambahkan kolom \"$newColTitle\"")
            }
        }

        val combined = listOf(headers) + rows
        val normalized = OfficeDocumentEngine.normalizeGrid(
            combined,
            minRows = maxOf(12, combined.size),
            minCols = maxOf(5, headers.size)
        )
        val summaryText = if (actions.isEmpty()) {
            "Data berhasil dibersihkan dan dinormalisasi (${rows.size} baris, Mode Offline)."
        } else {
            "Berhasil ${actions.joinToString(", ")} pada ${rows.size} baris (Mode Offline)."
        }
        return summaryText to SheetData(sheet.name, normalized)
    }

    // -------------------------------------------------------------------------
    // Feature #16: Offline Dynamic Pivot Table & Rekap Otomatis
    // -------------------------------------------------------------------------
    fun createPivotSheetOffline(
        sheet: SheetData,
        instruction: String
    ): Pair<String, SheetData> {
        val table = evaluateTable(sheet)
        require(table.dataRows.isNotEmpty()) { "Tidak ada data untuk dibuatkan Pivot Table." }

        val groupCol = matchColumnByQuery(table, instruction, preferNumeric = false)
        val valueCol = table.numericCols.keys.firstOrNull { it != groupCol }
            ?: table.numericCols.keys.firstOrNull()
        val groupHeader = table.headers.getOrElse(groupCol) { "Kategori" }

        val grouped = linkedMapOf<String, MutableList<Double>>()
        val counts = linkedMapOf<String, Int>()
        table.dataRows.forEach { row ->
            val key = row.getOrNull(groupCol).orEmpty().ifBlank { "(Kosong)" }
            counts[key] = (counts[key] ?: 0) + 1
            if (valueCol != null) {
                val num = parseFlexibleNumber(row.getOrNull(valueCol).orEmpty()) ?: 0.0
                grouped.getOrPut(key) { mutableListOf() }.add(num)
            }
        }

        val pivotRows = mutableListOf<List<String>>()
        if (valueCol != null) {
            val valHeader = table.headers[valueCol]
            val grandTotal = grouped.values.flatten().sum()
            pivotRows.add(listOf(groupHeader, "Jumlah Data", "Total $valHeader", "Rata-rata $valHeader", "Kontribusi (%)"))
            grouped.entries
                .sortedByDescending { it.value.sum() }
                .forEach { (k, vals) ->
                    val sum = vals.sum()
                    val avg = if (vals.isNotEmpty()) vals.average() else 0.0
                    val pct = if (abs(grandTotal) > 1e-9) (sum / grandTotal * 100.0) else 0.0
                    pivotRows.add(
                        listOf(
                            k,
                            (counts[k] ?: vals.size).toString(),
                            DecimalFormat("#,##0.##").format(sum),
                            DecimalFormat("#,##0.##").format(avg),
                            "${DecimalFormat("0.0").format(pct)}%"
                        )
                    )
                }
            val overallAvg = if (table.dataRows.isNotEmpty()) grandTotal / table.dataRows.size else 0.0
            pivotRows.add(
                listOf(
                    "TOTAL",
                    table.dataRows.size.toString(),
                    DecimalFormat("#,##0.##").format(grandTotal),
                    DecimalFormat("#,##0.##").format(overallAvg),
                    "100.0%"
                )
            )
        } else {
            pivotRows.add(listOf(groupHeader, "Jumlah Data", "Persentase (%)"))
            val total = table.dataRows.size.coerceAtLeast(1)
            counts.entries.sortedByDescending { it.value }.forEach { (k, cnt) ->
                val pct = cnt * 100.0 / total
                pivotRows.add(listOf(k, cnt.toString(), "${DecimalFormat("0.0").format(pct)}%"))
            }
            pivotRows.add(listOf("TOTAL", table.dataRows.size.toString(), "100.0%"))
        }

        val normalized = OfficeDocumentEngine.normalizeGrid(
            pivotRows,
            minRows = maxOf(12, pivotRows.size),
            minCols = maxOf(5, pivotRows.first().size)
        )
        val summary = "Pivot rekap otomatis berdasarkan \"$groupHeader\" menghasilkan ${counts.size} grup dari ${table.dataRows.size} baris (Mode Offline)."
        return summary to SheetData("Pivot_${groupHeader.take(18)}", normalized)
    }

    // -------------------------------------------------------------------------
    // Feature #21: Offline Semantic & Predicate Table Filter
    // -------------------------------------------------------------------------
    fun semanticFilterRowsOffline(
        sheet: SheetData,
        query: String
    ): AiSemanticFilterResult {
        val table = evaluateTable(sheet)
        val qLower = query.lowercase(Locale.ROOT).trim()
        val matchedZeroBased = mutableListOf<Int>()

        // Detect numeric predicate: > 100000, < 50, di atas 500, di bawah 100, antara 10 dan 50
        val betweenMatch = Regex("(?:antara|between)\\s+([\\d.,]+)\\s+(?:dan|sampai|hingga|and|-)\\s+([\\d.,]+)").find(qLower)
        val gtMatch = Regex("(?:>|>=|di\\s*atas|lebih\\s*dari|minimal|min)\\s*(?:rp\\.?\\s*)?([\\d.,]+(?:\\s*(?:jt|juta|rb|ribu))?)").find(qLower)
        val ltMatch = Regex("(?:<|<=|di\\s*bawah|kurang\\s*dari|maksimal|maks)\\s*(?:rp\\.?\\s*)?([\\d.,]+(?:\\s*(?:jt|juta|rb|ribu))?)").find(qLower)
        val wantsEmpty = qLower.contains("kosong") && !qLower.contains("tidak kosong")
        val wantsNotEmpty = qLower.contains("tidak kosong") || qLower.contains("terisi")
        val negatedWord = Regex("(?:bukan|kecuali|tidak|tanpa)\\s+([a-z0-9]+)").find(qLower)?.groupValues?.get(1)

        val targetNumCol = matchColumnByQuery(table, query, preferNumeric = true)
        val tokens = OfflineAiCoreEngine.tokenizeKeywords(qLower)
            .filterNot { it in setOf("tampilkan", "cari", "filter", "baris", "data", "yang", "nilai", "kolom", "atas", "bawah", "lebih", "kurang", "antara", "kosong", "bukan", "kecuali", "juta", "ribu") }

        fun parseScale(raw: String): Double? {
            val s = raw.lowercase(Locale.ROOT).trim()
            val mult = when {
                s.endsWith("juta") || s.endsWith("jt") -> 1_000_000.0
                s.endsWith("ribu") || s.endsWith("rb") -> 1_000.0
                else -> 1.0
            }
            val numStr = s.replace(Regex("(juta|jt|ribu|rb)$"), "").trim()
            return parseFlexibleNumber(numStr)?.times(mult)
        }

        val betweenLow = betweenMatch?.groupValues?.get(1)?.let { parseScale(it) }
        val betweenHigh = betweenMatch?.groupValues?.get(2)?.let { parseScale(it) }
        val gtVal = gtMatch?.groupValues?.get(1)?.let { parseScale(it) }
        val ltVal = ltMatch?.groupValues?.get(1)?.let { parseScale(it) }

        table.dataRows.forEachIndexed { idx, row ->
            val joined = row.joinToString(" ").lowercase(Locale.ROOT)
            var ok = true

            if (wantsEmpty) ok = ok && row.any { it.isBlank() }
            if (wantsNotEmpty) ok = ok && row.all { it.isNotBlank() }
            if (negatedWord != null) ok = ok && !joined.contains(negatedWord)

            if (betweenLow != null && betweenHigh != null) {
                val num = parseFlexibleNumber(row.getOrNull(targetNumCol).orEmpty())
                    ?: row.firstNotNullOfOrNull { parseFlexibleNumber(it) }
                ok = ok && num != null && num >= minOf(betweenLow, betweenHigh) && num <= maxOf(betweenLow, betweenHigh)
            }
            if (gtVal != null) {
                val num = parseFlexibleNumber(row.getOrNull(targetNumCol).orEmpty())
                    ?: row.firstNotNullOfOrNull { parseFlexibleNumber(it) }
                ok = ok && num != null && num > gtVal
            }
            if (ltVal != null) {
                val num = parseFlexibleNumber(row.getOrNull(targetNumCol).orEmpty())
                    ?: row.firstNotNullOfOrNull { parseFlexibleNumber(it) }
                ok = ok && num != null && num < ltVal
            }

            if (tokens.isNotEmpty() && betweenLow == null && gtVal == null && ltVal == null && !wantsEmpty && !wantsNotEmpty) {
                ok = ok && tokens.any { tok -> joined.contains(tok) }
            } else if (tokens.isNotEmpty() && negatedWord == null) {
                // Additional keyword narrowing if non-numeric tokens exist
                val textTokens = tokens.filter { it.none(Char::isDigit) && it.length >= 3 && table.headers.none { h -> h.lowercase(Locale.ROOT).contains(it) } }
                if (textTokens.isNotEmpty()) {
                    ok = ok && textTokens.any { joined.contains(it) }
                }
            }

            if (ok) {
                val origIdx = table.originalRowIndices[idx]
                if (origIdx in 1 until sheet.rows.size) matchedZeroBased.add(origIdx)
            }
        }

        val header = sheet.rows.firstOrNull() ?: emptyList()
        val filteredRows = buildList {
            if (header.isNotEmpty()) add(header)
            matchedZeroBased.forEach { add(sheet.rows[it]) }
        }
        val normalized = OfficeDocumentEngine.normalizeGrid(
            filteredRows,
            minRows = maxOf(10, filteredRows.size),
            minCols = maxOf(5, header.size)
        )
        return AiSemanticFilterResult(
            summary = "Filter offline menemukan ${matchedZeroBased.size} dari ${table.dataRows.size} baris yang cocok dengan \"$query\".",
            matchedRowIndices = matchedZeroBased,
            filteredSheet = SheetData("Filter_Offline", normalized)
        )
    }

    // -------------------------------------------------------------------------
    // Feature #17: Offline OLS Linear Regression Forecast & What-If Simulator
    // -------------------------------------------------------------------------
    fun forecastAndWhatIfOffline(
        sheet: SheetData,
        scenario: String
    ): AiForecastResult {
        val table = evaluateTable(sheet)
        val numCol = matchColumnByQuery(table, scenario, preferNumeric = true)
            .takeIf { it in table.numericCols }
            ?: table.numericCols.keys.lastOrNull()
        if (numCol == null) {
            return AiForecastResult(
                scenarioTitle = "Simulasi What-If",
                summary = "Tidak ditemukan kolom angka pada tabel untuk diproyeksikan.",
                projectedRows = listOf(listOf("Info", "Tambahkan kolom numerik terlebih dahulu")),
                chart = null,
                risksAndNotes = emptyList()
            )
        }

        val colName = table.headers[numCol]
        val ys = table.numericCols[numCol].orEmpty()
        val n = ys.size
        val baselineTotal = ys.sum()
        val baselineAvg = ys.average()

        // Check if scenario specifies a What-If percentage (e.g., "+20%", "naik 15%", "turun 10%")
        val pctMatch = Regex("([+-]?\\s*\\d+(?:[.,]\\d+)?)\\s*%").find(scenario)
        val isDecrease = scenario.lowercase(Locale.ROOT).let {
            it.contains("turun") || it.contains("kurang") || it.contains("hemat") || it.contains("diskon") || it.contains("-")
        }
        val whatIfPct = pctMatch?.groupValues?.get(1)?.replace(" ", "")?.replace(",", ".")?.toDoubleOrNull()?.let { raw ->
            if (isDecrease && raw > 0) -raw else raw
        }

        if (whatIfPct != null) {
            val mult = 1.0 + (whatIfPct / 100.0)
            val newTotal = baselineTotal * mult
            val delta = newTotal - baselineTotal
            val sign = if (whatIfPct >= 0) "+" else ""
            val rows = listOf(
                listOf("Skenario", "Total $colName", "Rata-rata/Baris", "Perubahan"),
                listOf("Baseline Saat Ini", fmtNum(baselineTotal), fmtNum(baselineAvg), "0%"),
                listOf("Konservatif (${sign}${DecimalFormat("0.#").format(whatIfPct * 0.5)}%)", fmtNum(baselineTotal * (1.0 + whatIfPct * 0.005)), fmtNum(baselineAvg * (1.0 + whatIfPct * 0.005)), "${sign}${DecimalFormat("0.#").format(whatIfPct * 0.5)}%"),
                listOf("Target (${sign}${DecimalFormat("0.#").format(whatIfPct)}%)", fmtNum(newTotal), fmtNum(baselineAvg * mult), "${sign}${DecimalFormat("0.#").format(whatIfPct)}%"),
                listOf("Optimis (${sign}${DecimalFormat("0.#").format(whatIfPct * 1.5)}%)", fmtNum(baselineTotal * (1.0 + whatIfPct * 0.015)), fmtNum(baselineAvg * (1.0 + whatIfPct * 0.015)), "${sign}${DecimalFormat("0.#").format(whatIfPct * 1.5)}%")
            )
            val chart = AiChartSpec(
                title = "Simulasi What-If $colName",
                subtitle = "Perbandingan skenario perubahan ${sign}${DecimalFormat("0.#").format(whatIfPct)}%",
                type = AiChartType.LINE,
                unit = "",
                points = listOf(
                    AiChartPoint("Baseline", baselineTotal),
                    AiChartPoint("Konservatif", baselineTotal * (1.0 + whatIfPct * 0.005)),
                    AiChartPoint("Target", newTotal),
                    AiChartPoint("Optimis", baselineTotal * (1.0 + whatIfPct * 0.015))
                )
            )
            return AiForecastResult(
                scenarioTitle = "Simulasi What-If: $colName (${sign}${DecimalFormat("0.#").format(whatIfPct)}%)",
                summary = "Dengan perubahan ${sign}${DecimalFormat("0.#").format(whatIfPct)}% pada $colName, total proyeksi menjadi ${fmtNum(newTotal)} (selisih ${if (delta >= 0) "+" else ""}${fmtNum(delta)} dari baseline ${fmtNum(baselineTotal)}).",
                projectedRows = rows,
                chart = chart,
                risksAndNotes = listOf(
                    "Perhitungan dilakukan secara deterministik offline dari $n baris data asli.",
                    "Simulasi mengasumsikan proporsi distribusi antar item tetap konstan."
                )
            )
        }

        // Ordinary Least Squares (OLS) linear regression trend forecast for next 3 periods
        val xMean = (n - 1) / 2.0
        val yMean = baselineAvg
        var num = 0.0
        var den = 0.0
        for (i in 0 until n) {
            val dx = i - xMean
            num += dx * (ys[i] - yMean)
            den += dx * dx
        }
        val slope = if (den > 1e-9) num / den else 0.0
        val intercept = yMean - slope * xMean
        val ssTot = ys.sumOf { (it - yMean).pow(2) }
        val ssRes = ys.indices.sumOf { i -> (ys[i] - (intercept + slope * i)).pow(2) }
        val r2 = if (ssTot > 1e-9) (1.0 - ssRes / ssTot).coerceIn(0.0, 1.0) else 0.0

        val projRows = mutableListOf(listOf("Periode", "Proyeksi $colName", "Perubahan vs Rata-rata"))
        val chartPts = mutableListOf<AiChartPoint>()
        ys.takeLast(4).forEachIndexed { idx, v ->
            chartPts.add(AiChartPoint("Data -${4 - idx}", v))
        }
        for (step in 1..3) {
            val xNext = (n - 1 + step).toDouble()
            val pred = (intercept + slope * xNext).coerceAtLeast(0.0)
            val pctDiff = if (abs(yMean) > 1e-9) ((pred - yMean) / yMean * 100.0) else 0.0
            val sign = if (pctDiff >= 0) "+" else ""
            projRows.add(listOf("Proyeksi +$step", fmtNum(pred), "${sign}${DecimalFormat("0.1").format(pctDiff)}%"))
            chartPts.add(AiChartPoint("Pred +$step", pred))
        }

        val direction = if (slope >= 0) "naik (+${fmtNum(slope)}/periode)" else "turun (${fmtNum(slope)}/periode)"
        return AiForecastResult(
            scenarioTitle = "Prediksi Regresi Linear $colName (Offline)",
            summary = "Berdasarkan regresi linear (OLS) dari $n titik data, tren \"$colName\" cenderung $direction dengan tingkat kecocokan R² = ${DecimalFormat("0.##").format(r2 * 100)}%.",
            projectedRows = projRows,
            chart = AiChartSpec(
                title = "Proyeksi Tren $colName",
                subtitle = "4 data terakhir + 3 periode prediksi OLS",
                type = AiChartType.LINE,
                unit = "",
                points = chartPts
            ),
            risksAndNotes = listOf(
                "Model regresi linear cocok untuk tren stabil; faktor musiman ekstrem dapat memengaruhi akurasi.",
                "Anda juga dapat mengetik angka persen seperti 'Bagaimana jika naik 20%?' untuk simulasi What-If instan."
            )
        )
    }

    // -------------------------------------------------------------------------
    // Feature #9: Offline Executive Report (DOCX) & Presentation (PPTX) Generator
    // -------------------------------------------------------------------------
    suspend fun generateExecutiveReportDocxOffline(sourceFilePath: String, sheet: SheetData): File {
        val dashboard = generateDashboardAndChartsOffline(sheet)
        val audit = auditDataQualityOffline(sheet)
        val forecast = forecastAndWhatIfOffline(sheet, "prediksi tren")

        var idSeq = 1L
        val paragraphs = mutableListOf<DocParagraph>()
        paragraphs.add(DocParagraph(id = idSeq++, text = dashboard.headline, bold = true, headingLevel = 1, textColorHex = "1E6FFF"))
        paragraphs.add(DocParagraph(id = idSeq++, text = "Dihasilkan secara otomatis (AI Analitik Offline Xplor)", italic = true, fontSizeSp = 12))
        paragraphs.add(DocParagraph(id = idSeq++, isHorizontalRule = true))

        paragraphs.add(DocParagraph(id = idSeq++, text = "1. Ringkasan Eksekutif", bold = true, headingLevel = 2))
        paragraphs.add(DocParagraph(id = idSeq++, text = dashboard.executiveSummary))
        dashboard.kpis.forEach { kpi ->
            paragraphs.add(DocParagraph(id = idSeq++, text = "${kpi.title}: ${kpi.value} (${kpi.subtitle})", listType = DocListType.BULLET))
        }

        paragraphs.add(DocParagraph(id = idSeq++, text = "2. Sorotan Data & Tren", bold = true, headingLevel = 2))
        paragraphs.add(DocParagraph(id = idSeq++, text = forecast.summary))
        dashboard.charts.firstOrNull()?.points?.take(5)?.forEach { pt ->
            paragraphs.add(DocParagraph(id = idSeq++, text = "${pt.label}: ${fmtNum(pt.value)}", listType = DocListType.BULLET))
        }

        paragraphs.add(DocParagraph(id = idSeq++, text = "3. Audit Kualitas Data (Skor ${audit.healthScore}/100)", bold = true, headingLevel = 2))
        paragraphs.add(DocParagraph(id = idSeq++, text = audit.summary))
        audit.issues.take(5).forEach { iss ->
            paragraphs.add(DocParagraph(id = idSeq++, text = "[${iss.severity}] ${iss.title} (${iss.location}): ${iss.detail}", listType = DocListType.BULLET))
        }

        paragraphs.add(DocParagraph(id = idSeq++, text = "4. Rekomendasi Strategis", bold = true, headingLevel = 2))
        dashboard.keyRecommendations.forEach { rec ->
            paragraphs.add(DocParagraph(id = idSeq++, text = rec, listType = DocListType.NUMBERED))
        }

        val sourceFile = File(sourceFilePath)
        val parent = sourceFile.parentFile ?: File(".")
        val baseName = sourceFile.nameWithoutExtension.ifBlank { "Data" }
        val outFile = AiSpreadsheetAndTableEngine.uniqueFile(parent, "Laporan_${baseName}_AI", "docx")
        OfficeDocumentEngine.writeRichDocx(outFile, paragraphs).getOrThrow()
        return outFile
    }

    suspend fun generatePresentationPptxOffline(sourceFilePath: String, sheet: SheetData): File {
        val dashboard = generateDashboardAndChartsOffline(sheet)
        val audit = auditDataQualityOffline(sheet)
        val forecast = forecastAndWhatIfOffline(sheet, "prediksi tren")

        val slides = listOf(
            SlideData(
                title = dashboard.headline,
                body = dashboard.executiveSummary,
                themeId = SlideThemePreset.NAVY.id,
                layout = SlideLayoutType.TITLE_COVER,
                notes = "Slide pembuka ringkasan data ${sheet.name}."
            ),
            SlideData(
                title = "Indikator Kinerja Utama (KPI)",
                body = dashboard.kpis.joinToString("\n") { "• ${it.title}: ${it.value} (${it.subtitle})" }
                    .ifBlank { "• Data siap dianalisis." },
                themeId = SlideThemePreset.ROYAL.id,
                layout = SlideLayoutType.TITLE_AND_BODY,
                notes = "Sorotan angka utama dari spreadsheet."
            ),
            SlideData(
                title = dashboard.charts.firstOrNull()?.title ?: "Peringkat Kategori Teratas",
                body = dashboard.charts.firstOrNull()?.points?.take(6)
                    ?.joinToString("\n") { "• ${it.label}: ${fmtNum(it.value)}" }
                    ?: "• Belum ada kolom kategori numerik.",
                themeId = SlideThemePreset.EMERALD.id,
                layout = SlideLayoutType.TITLE_AND_BODY,
                notes = "Kontributor terbesar pada data."
            ),
            SlideData(
                title = "Proyeksi & Tren Data",
                body = buildString {
                    append("• ").append(forecast.summary)
                    forecast.projectedRows.drop(1).take(3).forEach { r ->
                        append("\n• ").append(r.joinToString(" — "))
                    }
                },
                themeId = SlideThemePreset.CORAL.id,
                layout = SlideLayoutType.TITLE_AND_BODY,
                notes = "Estimasi arah tren berbasis regresi linear."
            ),
            SlideData(
                title = "Audit Kualitas Data (${audit.healthScore}/100)",
                body = buildString {
                    append("• ").append(audit.summary)
                    audit.issues.take(4).forEach { iss ->
                        append("\n• [${iss.severity}] ${iss.title} di ${iss.location}")
                    }
                },
                themeId = SlideThemePreset.NAVY.id,
                layout = SlideLayoutType.TITLE_AND_BODY,
                notes = "Temuan anomali yang perlu ditindaklanjuti."
            ),
            SlideData(
                title = "Rekomendasi Aksi",
                body = dashboard.keyRecommendations.joinToString("\n") { "• $it" },
                themeId = SlideThemePreset.EMERALD.id,
                layout = SlideLayoutType.TITLE_AND_BODY,
                notes = "Langkah strategis selanjutnya."
            )
        )

        val sourceFile = File(sourceFilePath)
        val parent = sourceFile.parentFile ?: File(".")
        val baseName = sourceFile.nameWithoutExtension.ifBlank { "Data" }
        val outFile = AiSpreadsheetAndTableEngine.uniqueFile(parent, "Presentasi_${baseName}_AI", "pptx")
        OfficeDocumentEngine.writePptx(outFile, slides).getOrThrow()
        return outFile
    }

    // -------------------------------------------------------------------------
    // Feature #13: Offline Privacy Redactor for Spreadsheets (100% Private!)
    // -------------------------------------------------------------------------
    suspend fun redactSensitiveSheetOffline(sourceFilePath: String, sheet: SheetData): Pair<File, String> {
        val table = evaluateTable(sheet)
        var totalRedacted = 0
        val categories = linkedSetOf<String>()

        val sensitiveColHints = table.headers.map { h ->
            val l = h.lowercase(Locale.ROOT)
            when {
                l.contains("nik") || l.contains("ktp") || l.contains("npwp") -> "[NIK-DISENSOR]" to "NIK/KTP"
                l.contains("hp") || l.contains("telp") || l.contains("phone") || l.contains("wa") -> "[HP-DISENSOR]" to "Telepon"
                l.contains("email") || l.contains("surel") -> "[EMAIL-DISENSOR]" to "Email"
                l.contains("rekening") || l.contains("kartu") || l.contains("rek") -> "[REKENING-DISENSOR]" to "Rekening"
                l.contains("alamat") || l.contains("address") -> "[ALAMAT-DISENSOR]" to "Alamat"
                else -> null
            }
        }

        val redactedData = table.dataRows.map { row ->
            row.mapIndexed { c, cell ->
                if (cell.isBlank()) return@mapIndexed cell
                val colHint = sensitiveColHints.getOrNull(c)
                if (colHint != null) {
                    totalRedacted++
                    categories.add(colHint.second)
                    colHint.first
                } else {
                    val (clean, cnt, cats) = OfflineDocumentAiEngine.redactStringPii(cell)
                    totalRedacted += cnt
                    categories.addAll(cats)
                    clean
                }
            }
        }

        val combined = listOf(table.headers) + redactedData
        val normalized = OfficeDocumentEngine.normalizeGrid(
            combined,
            minRows = maxOf(10, combined.size),
            minCols = maxOf(5, table.headers.size)
        )
        val sourceFile = File(sourceFilePath)
        val parent = sourceFile.parentFile ?: File(".")
        val baseName = sourceFile.nameWithoutExtension.ifBlank { "Tabel" }
        val outFile = AiSpreadsheetAndTableEngine.uniqueFile(parent, "${baseName}_SensorPrivasi", "xlsx")
        OfficeDocumentEngine.writeSpreadsheet(outFile, listOf(SheetData(sheet.name, normalized))).getOrThrow()

        val catText = if (categories.isEmpty()) "tidak ada pola sensitif" else categories.joinToString(", ")
        val summary = "Sensor privasi 100% offline selesai: $totalRedacted sel disensor ($catText). Data tidak pernah dikirim ke internet."
        return outFile to summary
    }

    // -------------------------------------------------------------------------
    // Feature #11: Offline Smart Merge / Fuzzy VLOOKUP
    // -------------------------------------------------------------------------
    suspend fun smartMergeTwoSpreadsheetsOffline(fileA: File, fileB: File, mergeInstruction: String): Pair<File, String> {
        val sheetA = OfficeDocumentEngine.readSpreadsheet(fileA).getOrThrow().firstOrNull() ?: error("File pertama kosong.")
        val sheetB = OfficeDocumentEngine.readSpreadsheet(fileB).getOrThrow().firstOrNull() ?: error("File kedua kosong.")
        val tabA = evaluateTable(sheetA)
        val tabB = evaluateTable(sheetB)
        require(tabA.headers.isNotEmpty() && tabB.headers.isNotEmpty()) { "Salah satu tabel kosong." }

        // Auto-detect best matching key column pair via header similarity + value overlap
        var bestKeyA = 0
        var bestKeyB = 0
        var bestScore = -1.0
        for (a in tabA.headers.indices) {
            val valsA = tabA.dataRows.map { normalizeKey(it.getOrNull(a).orEmpty()) }.filter { it.isNotEmpty() }.toSet()
            for (b in tabB.headers.indices) {
                val valsB = tabB.dataRows.map { normalizeKey(it.getOrNull(b).orEmpty()) }.filter { it.isNotEmpty() }.toSet()
                val headerBonus = if (normalizeKey(tabA.headers[a]) == normalizeKey(tabB.headers[b])) 5.0 else 0.0
                val instBonus = if (mergeInstruction.lowercase(Locale.ROOT).contains(tabA.headers[a].lowercase(Locale.ROOT))) 6.0 else 0.0
                val overlap = valsA.intersect(valsB).size.toDouble()
                val score = overlap * 2.0 + headerBonus + instBonus
                if (score > bestScore) {
                    bestScore = score
                    bestKeyA = a
                    bestKeyB = b
                }
            }
        }

        val extraColsB = tabB.headers.indices.filter { it != bestKeyB }
        val mergedHeaders = tabA.headers + extraColsB.map { colIdx ->
            val h = tabB.headers[colIdx]
            if (h in tabA.headers) "${h}_B" else h
        }

        val bLookup = tabB.dataRows.map { r -> normalizeKey(r.getOrNull(bestKeyB).orEmpty()) to r }
        var matchedCount = 0
        val mergedRows = mutableListOf<List<String>>()
        mergedRows.add(mergedHeaders)

        for (rowA in tabA.dataRows) {
            val keyA = normalizeKey(rowA.getOrNull(bestKeyA).orEmpty())
            val exact = bLookup.firstOrNull { it.first == keyA && keyA.isNotEmpty() }?.second
            val fuzzy = exact ?: if (keyA.length >= 3) {
                bLookup.firstOrNull { (kb, _) ->
                    kb.length >= 3 && (kb.contains(keyA) || keyA.contains(kb) || levenshtein(keyA, kb) <= 2)
                }?.second
            } else null

            if (fuzzy != null) matchedCount++
            val extraVals = extraColsB.map { fuzzy?.getOrNull(it).orEmpty() }
            mergedRows.add(rowA + extraVals)
        }

        val normalized = OfficeDocumentEngine.normalizeGrid(
            mergedRows,
            minRows = maxOf(12, mergedRows.size),
            minCols = maxOf(5, mergedHeaders.size)
        )
        val parent = fileA.parentFile ?: File(".")
        val outFile = AiSpreadsheetAndTableEngine.uniqueFile(
            parent,
            "Gabungan_${fileA.nameWithoutExtension}_${fileB.nameWithoutExtension}",
            "xlsx"
        )
        OfficeDocumentEngine.writeSpreadsheet(outFile, listOf(SheetData("Hasil_Merge_Offline", normalized))).getOrThrow()
        val summary = "Smart Merge Offline selesai: mencocokkan $matchedCount dari ${tabA.dataRows.size} baris dengan kunci \"${tabA.headers[bestKeyA]}\" ↔ \"${tabB.headers[bestKeyB]}\"."
        return outFile to summary
    }

    private fun normalizeKey(raw: String): String =
        raw.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")

    private fun levenshtein(a: String, b: String): Int {
        if (abs(a.length - b.length) > 3) return 4
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }
}
