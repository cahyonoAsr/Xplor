package com.example.data

import androidx.compose.runtime.Immutable

enum class AiChartType(val label: String) {
    BAR("Batang"),
    LINE("Garis"),
    PIE("Lingkaran")
}

@Immutable
data class AiChartPoint(
    val label: String,
    val value: Double
)

@Immutable
data class AiChartSpec(
    val title: String,
    val subtitle: String,
    val type: AiChartType,
    val unit: String,
    val points: List<AiChartPoint>
)

@Immutable
data class AiKpiCard(
    val title: String,
    val value: String,
    val subtitle: String,
    val trendPositive: Boolean? = null
)

@Immutable
data class AiDashboardReport(
    val headline: String,
    val executiveSummary: String,
    val kpis: List<AiKpiCard>,
    val charts: List<AiChartSpec>,
    val keyRecommendations: List<String>
)

@Immutable
data class AiSpreadsheetAnswer(
    val answer: String,
    val suggestedFormula: String?,
    val formulaExplanation: String?
)

@Immutable
data class AiAuditIssue(
    val severity: String, // "Tinggi", "Sedang", "Rendah"
    val location: String,
    val title: String,
    val detail: String,
    val fixSuggestion: String
)

@Immutable
data class AiAuditReport(
    val healthScore: Int,
    val summary: String,
    val issues: List<AiAuditIssue>
)

@Immutable
data class AiSemanticFilterResult(
    val summary: String,
    val matchedRowIndices: List<Int>, // 1-based data row indices inside sheet.rows (row 0 is header)
    val filteredSheet: SheetData
)

@Immutable
data class AiForecastResult(
    val scenarioTitle: String,
    val summary: String,
    val projectedRows: List<List<String>>,
    val chart: AiChartSpec?,
    val risksAndNotes: List<String>
)


enum class AiCodeAction(val label: String) {
    EXPLAIN("Jelaskan Kode / File"),
    FIX_ERRORS("Perbaiki Error & Bug"),
    ANALYZE_DATA_LOG("Analis JSON / XML / Log"),
    CONVERT_CSV("Konversi JSON <-> CSV")
}

@Immutable
data class AiCodeAssistResult(
    val summary: String,
    val findings: List<String>,
    val updatedCode: String?,
    val suggestedExportExt: String? = null
)

@Immutable
data class AiSmartDiffItem(
    val category: String, // "Berubah", "Ditambah", "Dihapus", "Konsisten"
    val location: String,
    val detail: String
)

@Immutable
data class AiSmartDiffReport(
    val headline: String,
    val summary: String,
    val similarityPercent: Int,
    val items: List<AiSmartDiffItem>
)

@Immutable
data class AiOrganizeSuggestion(
    val filePath: String,
    val currentName: String,
    val targetFolder: String,
    val suggestedName: String,
    val reason: String,
    val relevanceMatch: Boolean = true
)

@Immutable
data class AiOrganizePlan(
    val summary: String,
    val suggestions: List<AiOrganizeSuggestion>
)

@Immutable
data class AiArchiveAnalysis(
    val overview: String,
    val categoryBreakdown: List<String>,
    val importantFiles: List<String>,
    val duplicatesOrBloat: List<String>,
    val safetyNote: String
)

@Immutable
data class AiMindMapBranch(
    val topic: String,
    val subtopics: List<String>
)

@Immutable
data class AiFlashcard(
    val front: String,
    val back: String
)

@Immutable
data class AiQuizQuestion(
    val question: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String
)

@Immutable
data class AiStudyPack(
    val documentTitle: String,
    val centralTopic: String,
    val summary: String,
    val mindMapBranches: List<AiMindMapBranch>,
    val flashcards: List<AiFlashcard>,
    val quiz: List<AiQuizQuestion>
)

@Immutable
data class AiMultiDocAnswer(
    val answer: String,
    val citations: List<String>
)

@Immutable
data class AiRedactionResult(
    val summary: String,
    val redactedCount: Int,
    val categoriesFound: List<String>,
    val redactedText: String
)

@Immutable
data class AiBatchSplitResult(
    val outputDirPath: String,
    val createdFiles: List<String>,
    val summary: String
)

enum class TableExtractMode(val label: String, val hint: String) {
    GENERAL_TABLE("Tabel Umum (PDF / Foto)", "Ekstrak semua kolom dan baris tabel ke Excel"),
    RECEIPTS_INVOICES("Nota & Kwitansi Massal", "Tanggal, Toko/Vendor, Item, Subtotal, Pajak, Total"),
    ID_FORMS("KTP, Kartu & Formulir", "Nama, NIK/Nomor, Tanggal Lahir, Alamat, Keterangan")
}
