package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PivotTableChart
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AiAuditReport
import com.example.data.AiBatchSplitResult
import com.example.data.AiChartSpec
import com.example.data.AiChartType
import com.example.data.AiDashboardReport
import com.example.data.AiForecastResult
import com.example.data.AiSemanticFilterResult
import com.example.data.AiSpreadsheetAndTableEngine
import com.example.data.AiSpreadsheetAnswer
import com.example.data.SheetData
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.launch
import java.io.File
import java.text.DecimalFormat
import java.util.Locale
import kotlin.math.abs

private val ChartPalette = listOf(
    Color(0xFF1E88E5),
    Color(0xFF00ACC1),
    Color(0xFF43A047),
    Color(0xFFFB8C00),
    Color(0xFF8E24AA),
    Color(0xFFE53935),
    Color(0xFF3949AB),
    Color(0xFF00897B)
)

private val SheetAccent = Color(0xFF1D6F42)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiSpreadsheetStudioSheet(
    filePath: String,
    fileName: String,
    currentSheet: SheetData,
    selectedCellRef: String,
    onApplyFormulaToCell: (String) -> Unit,
    onAddGeneratedSheet: (SheetData) -> Unit,
    onReplaceCurrentSheet: (SheetData) -> Unit,
    onOpenGeneratedFile: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableIntStateOf(0) }
    var isBusy by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Tab 0: Dashboard & Auto-Charts
    var dashboard by remember { mutableStateOf<AiDashboardReport?>(null) }

    // Tab 1: Ask / Formula / Pivot / What-If
    var assistantMode by remember { mutableIntStateOf(0) } // 0=Tanya&Rumus, 1=Pivot, 2=What-If
    var queryInput by remember { mutableStateOf("") }
    var qaAnswer by remember { mutableStateOf<AiSpreadsheetAnswer?>(null) }
    var pivotResult by remember { mutableStateOf<Pair<String, SheetData>?>(null) }
    var forecastResult by remember { mutableStateOf<AiForecastResult?>(null) }

    // Tab 2: Audit / Semantic Filter / Clean / Redact
    var auditReport by remember { mutableStateOf<AiAuditReport?>(null) }
    var semanticQuery by remember { mutableStateOf("") }
    var semanticResult by remember { mutableStateOf<AiSemanticFilterResult?>(null) }
    var cleanInstruction by remember { mutableStateOf("") }
    var redactedFile by remember { mutableStateOf<Pair<File, String>?>(null) }

    // Tab 3: Export DOCX/PPTX, Smart Split, Smart Merge
    var generatedDocFile by remember { mutableStateOf<File?>(null) }
    var generatedPptFile by remember { mutableStateOf<File?>(null) }
    var selectedSplitCol by remember { mutableIntStateOf(0) }
    var splitAsCsv by remember { mutableStateOf(false) }
    var splitResult by remember { mutableStateOf<AiBatchSplitResult?>(null) }
    val siblingTables = remember(filePath) {
        val current = File(filePath)
        current.parentFile?.listFiles()
            ?.filter {
                it.isFile && it.absolutePath != current.absolutePath &&
                    it.extension.lowercase(Locale.ROOT) in setOf("xlsx", "csv")
            }
            ?.sortedBy { it.name.lowercase(Locale.ROOT) }
            .orEmpty()
    }
    var selectedMergeTarget by remember(siblingTables) { mutableStateOf(siblingTables.firstOrNull()) }
    var mergeInstruction by remember { mutableStateOf("") }
    var mergedResult by remember { mutableStateOf<Pair<File, String>?>(null) }

    val headers = remember(currentSheet) {
        val first = currentSheet.rows.firstOrNull().orEmpty()
        val lastNonEmpty = first.indexOfLast { it.isNotBlank() }.coerceAtLeast(0)
        first.take(lastNonEmpty + 1).mapIndexed { i, h ->
            h.ifBlank { "Kolom ${i + 1}" }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            // Header
            Surface(color = SheetAccent) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = Color(0xFFFFF176),
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AI Data Studio",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = "$fileName · ${currentSheet.name} · Sel $selectedCellRef",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("ai_sheet_studio_close_btn")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Tutup", tint = Color.White)
                    }
                }
            }

            // Tabs
            val tabs = listOf(
                "Dashboard & Grafik",
                "Tanya, Pivot & What-If",
                "Audit, Filter & Privasi",
                "Laporan, Pecah & Gabung"
            )
            ScrollableTabRow(
                selectedTabIndex = activeTab,
                edgePadding = 12.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                tabs.forEachIndexed { idx, label ->
                    Tab(
                        selected = activeTab == idx,
                        onClick = { activeTab = idx },
                        text = {
                            Text(
                                text = label,
                                fontWeight = if (activeTab == idx) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 13.sp
                            )
                        }
                    )
                }
            }

            if (isBusy) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = "AI Gemini sedang menganalisis data Anda...",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            errorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Icon(
                            Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = err,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            statusBanner?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = msg,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(500.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                when (activeTab) {
                    0 -> {
                        // TAB 0: Dashboard 1-Tap KPI + Auto-Charts
                        Button(
                            onClick = {
                                errorMessage = null
                                statusBanner = null
                                isBusy = true
                                scope.launch {
                                    AiSpreadsheetAndTableEngine.generateDashboardAndCharts(currentSheet)
                                        .onSuccess { dashboard = it }
                                        .onFailure { errorMessage = it.message ?: "Gagal membuat dashboard AI." }
                                    isBusy = false
                                }
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = SheetAccent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_generate_dashboard_btn")
                        ) {
                            Icon(Icons.Filled.Analytics, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (dashboard == null) "Buat Dashboard KPI & Grafik Otomatis" else "Perbarui Dashboard & Grafik")
                        }

                        dashboard?.let { report ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = report.headline,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (report.executiveSummary.isNotBlank()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = report.executiveSummary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            // KPI Grid (2 columns)
                            if (report.kpis.isNotEmpty()) {
                                Text(
                                    text = "Kartu KPI Eksekutif",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                report.kpis.chunked(2).forEach { pair ->
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        pair.forEach { kpi ->
                                            Card(
                                                colors = CardDefaults.cardColors(
                                                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                                                ),
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Column(modifier = Modifier.padding(12.dp)) {
                                                    Text(
                                                        text = kpi.title,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Spacer(Modifier.height(4.dp))
                                                    Text(
                                                        text = kpi.value,
                                                        style = MaterialTheme.typography.titleMedium,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        color = when (kpi.trendPositive) {
                                                            true -> Color(0xFF1B5E20)
                                                            false -> MaterialTheme.colorScheme.error
                                                            null -> MaterialTheme.colorScheme.primary
                                                        },
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    if (kpi.subtitle.isNotBlank()) {
                                                        Text(
                                                            text = kpi.subtitle,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            fontSize = 11.sp,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }

                            // Auto-Charts
                            report.charts.forEach { spec ->
                                AiAutoChartCard(spec = spec)
                            }

                            if (report.keyRecommendations.isNotEmpty()) {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(12.dp)
                                    ) {
                                        Text(
                                            text = "Rekomendasi Strategis",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                        report.keyRecommendations.forEach { rec ->
                                            Text(
                                                text = "• $rec",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                }
                            }
                        } ?: Text(
                            text = "Ketuk tombol di atas untuk langsung menghasilkan ringkasan eksekutif, kartu KPI utama, dan grafik otomatis (Batang, Garis, Lingkaran) dari seluruh data tabel ini.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    1 -> {
                        // TAB 1: Tanya & Rumus | Pivot Table | Simulasi What-If
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = assistantMode == 0,
                                onClick = { assistantMode = 0 },
                                label = { Text("Tanya & Rumus") },
                                leadingIcon = { Icon(Icons.Filled.AutoAwesome, null, modifier = Modifier.size(16.dp)) }
                            )
                            FilterChip(
                                selected = assistantMode == 1,
                                onClick = { assistantMode = 1 },
                                label = { Text("Pivot Otomatis") },
                                leadingIcon = { Icon(Icons.Filled.PivotTableChart, null, modifier = Modifier.size(16.dp)) }
                            )
                            FilterChip(
                                selected = assistantMode == 2,
                                onClick = { assistantMode = 2 },
                                label = { Text("Simulasi What-If") },
                                leadingIcon = { Icon(Icons.Filled.TrendingUp, null, modifier = Modifier.size(16.dp)) }
                            )
                        }

                        val quickPrompts = when (assistantMode) {
                            0 -> listOf(
                                "Buat rumus total untuk sel $selectedCellRef",
                                "Apa nilai tertinggi, terendah, dan rata-rata tabel ini?",
                                "Buatkan rumus IF kategori Tinggi/Rendah"
                            )
                            1 -> listOf(
                                "Rekap total dan jumlah item per kategori",
                                "Buat ringkasan rata-rata dan kontribusi (%) tiap grup"
                            )
                            else -> listOf(
                                "Simulasi jika penjualan naik 15% dan biaya naik 5%",
                                "Prediksi tren 3 periode ke depan berdasarkan data ini"
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            quickPrompts.forEach { suggestion ->
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .clickable { queryInput = suggestion }
                                ) {
                                    Text(
                                        text = suggestion,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = queryInput,
                            onValueChange = { queryInput = it },
                            label = {
                                Text(
                                    when (assistantMode) {
                                        0 -> "Tanyakan analisis atau minta rumus Excel..."
                                        1 -> "Deskripsikan rekap Pivot Table yang diinginkan..."
                                        else -> "Masukkan skenario prediksi / What-If..."
                                    }
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 3
                        )

                        Button(
                            onClick = {
                                val q = queryInput.trim()
                                if (q.isBlank()) return@Button
                                errorMessage = null
                                statusBanner = null
                                isBusy = true
                                scope.launch {
                                    when (assistantMode) {
                                        0 -> AiSpreadsheetAndTableEngine.askAndGenerateFormula(currentSheet, selectedCellRef, q)
                                            .onSuccess { qaAnswer = it }
                                            .onFailure { errorMessage = it.message ?: "Gagal memproses pertanyaan." }
                                        1 -> AiSpreadsheetAndTableEngine.createPivotSheet(currentSheet, q)
                                            .onSuccess { pivotResult = it }
                                            .onFailure { errorMessage = it.message ?: "Gagal membuat tabel pivot." }
                                        else -> AiSpreadsheetAndTableEngine.forecastAndWhatIf(currentSheet, q)
                                            .onSuccess { forecastResult = it }
                                            .onFailure { errorMessage = it.message ?: "Gagal menjalankan simulasi What-If." }
                                    }
                                    isBusy = false
                                }
                            },
                            enabled = !isBusy && queryInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = SheetAccent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_sheet_run_query_btn")
                        ) {
                            Icon(Icons.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                when (assistantMode) {
                                    0 -> "Analisis & Buat Rumus"
                                    1 -> "Susun Tabel Pivot AI"
                                    else -> "Jalankan Prediksi & What-If"
                                }
                            )
                        }

                        if (assistantMode == 0 && qaAnswer != null) {
                            val ans = qaAnswer!!
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(14.dp)
                                ) {
                                    Text(ans.answer, style = MaterialTheme.typography.bodyMedium)
                                    ans.suggestedFormula?.let { formula ->
                                        Surface(
                                            color = MaterialTheme.colorScheme.surface,
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                text = formula,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                color = SheetAccent,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(10.dp)
                                            )
                                        }
                                        ans.formulaExplanation?.let { exp ->
                                            Text(
                                                text = exp,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        FilledTonalButton(
                                            onClick = {
                                                onApplyFormulaToCell(formula)
                                                statusBanner = "Rumus diterapkan ke sel $selectedCellRef."
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Terapkan Rumus ke Sel $selectedCellRef")
                                        }
                                    }
                                }
                            }
                        }

                        if (assistantMode == 1 && pivotResult != null) {
                            val (summary, pivotSheet) = pivotResult!!
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(14.dp)
                                ) {
                                    Text(summary, style = MaterialTheme.typography.bodySmall)
                                    CompactPreviewTable(rows = pivotSheet.rows.take(10))
                                    Button(
                                        onClick = {
                                            onAddGeneratedSheet(pivotSheet)
                                            statusBanner = "Sheet '${pivotSheet.name}' ditambahkan ke workbook!"
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = SheetAccent),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Tambahkan Sebagai Sheet Baru (${pivotSheet.name})")
                                    }
                                }
                            }
                        }

                        if (assistantMode == 2 && forecastResult != null) {
                            val fc = forecastResult!!
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(14.dp)
                                ) {
                                    Text(fc.scenarioTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(fc.summary, style = MaterialTheme.typography.bodySmall)
                                    if (fc.projectedRows.isNotEmpty()) {
                                        CompactPreviewTable(rows = fc.projectedRows.take(10))
                                    }
                                    fc.chart?.let { AiAutoChartCard(spec = it) }
                                    fc.risksAndNotes.forEach { note ->
                                        Text("• $note", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        // TAB 2: Audit Kualitas Data, Filter Semantik, Pembersih Massal, Privacy Redactor
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Text("1. Audit & Deteksi Anomali Data", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Button(
                                    onClick = {
                                        errorMessage = null
                                        isBusy = true
                                        scope.launch {
                                            AiSpreadsheetAndTableEngine.auditDataQuality(currentSheet)
                                                .onSuccess { auditReport = it }
                                                .onFailure { errorMessage = it.message ?: "Audit gagal." }
                                            isBusy = false
                                        }
                                    },
                                    enabled = !isBusy,
                                    colors = ButtonDefaults.buttonColors(containerColor = SheetAccent),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Filled.VerifiedUser, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Periksa Duplikat, Anomali & Format")
                                }
                                auditReport?.let { rep ->
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (rep.healthScore >= 80) Color(0xFF2E7D32) else Color(0xFFEF6C00)
                                        ) {
                                            Text(
                                                text = "Skor ${rep.healthScore}/100",
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                        Text(rep.summary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                    }
                                    rep.issues.forEach { issue ->
                                        Surface(
                                            color = MaterialTheme.colorScheme.surface,
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(
                                                        Icons.Filled.WarningAmber,
                                                        contentDescription = null,
                                                        tint = if (issue.severity.contains("Tinggi", true)) Color(0xFFD32F2F) else Color(0xFFF57C00),
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(
                                                        text = "[${issue.severity}] ${issue.title} (${issue.location})",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                                Text(issue.detail, style = MaterialTheme.typography.bodySmall)
                                                if (issue.fixSuggestion.isNotBlank()) {
                                                    Text(
                                                        text = "Saran: ${issue.fixSuggestion}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = SheetAccent
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Semantic Filter
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Text("2. Filter & Pencarian Semantik Tabel Besar", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                OutlinedTextField(
                                    value = semanticQuery,
                                    onValueChange = { semanticQuery = it },
                                    label = { Text("Contoh: Transaksi di atas 1 juta yang belum lunas") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                FilledTonalButton(
                                    onClick = {
                                        if (semanticQuery.isBlank()) return@FilledTonalButton
                                        errorMessage = null
                                        isBusy = true
                                        scope.launch {
                                            AiSpreadsheetAndTableEngine.semanticFilterRows(currentSheet, semanticQuery.trim())
                                                .onSuccess { semanticResult = it }
                                                .onFailure { errorMessage = it.message ?: "Filter semantik gagal." }
                                            isBusy = false
                                        }
                                    },
                                    enabled = !isBusy && semanticQuery.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Filled.FilterAlt, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Saring Baris Secara Semantik")
                                }
                                semanticResult?.let { res ->
                                    Text(res.summary, style = MaterialTheme.typography.bodySmall)
                                    CompactPreviewTable(rows = res.filteredSheet.rows.take(8))
                                    Button(
                                        onClick = {
                                            onAddGeneratedSheet(res.filteredSheet)
                                            statusBanner = "${res.matchedRowIndices.size} baris hasil filter ditambahkan sebagai sheet baru."
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = SheetAccent),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Simpan Hasil Filter (${res.matchedRowIndices.size} baris) ke Sheet Baru")
                                    }
                                }
                            }
                        }

                        // Batch Transform / Cleaner
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Text("3. Pembersih & Transformasi Massal AI", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                OutlinedTextField(
                                    value = cleanInstruction,
                                    onValueChange = { cleanInstruction = it },
                                    label = { Text("Misal: Hapus duplikat, rapikan kapitalisasi & format tanggal") },
                                    modifier = Modifier.fillMaxWidth(),
                                    maxLines = 2
                                )
                                OutlinedButton(
                                    onClick = {
                                        val instr = cleanInstruction.trim().ifBlank { "Hapus baris duplikat, rapikan spasi & kapitalisasi, serta samakan format angka dan tanggal." }
                                        errorMessage = null
                                        isBusy = true
                                        scope.launch {
                                            AiSpreadsheetAndTableEngine.cleanOrTransformSheet(currentSheet, instr)
                                                .onSuccess { (msg, updated) ->
                                                    onReplaceCurrentSheet(updated)
                                                    statusBanner = msg
                                                }
                                                .onFailure { errorMessage = it.message ?: "Transformasi gagal." }
                                            isBusy = false
                                        }
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Filled.CleaningServices, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Rapikan & Transformasi Sheet Ini")
                                }
                            }
                        }

                        // Privacy Redactor
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Text("4. Sensor & Anonimisasi Privasi (Privacy Redactor)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Otomatis menyensor NIK, nomor HP, email, alamat, dan rekening ke file Excel baru yang aman dibagikan.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FilledTonalButton(
                                    onClick = {
                                        errorMessage = null
                                        isBusy = true
                                        scope.launch {
                                            AiSpreadsheetAndTableEngine.redactSensitiveSheet(filePath, currentSheet)
                                                .onSuccess {
                                                    redactedFile = it
                                                    statusBanner = it.second
                                                }
                                                .onFailure { errorMessage = it.message ?: "Gagal menyensor data." }
                                            isBusy = false
                                        }
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Filled.PrivacyTip, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Buat Salinan Aman Tersensor (.xlsx)")
                                }
                                redactedFile?.let { (file, _) ->
                                    OutlinedButton(
                                        onClick = { onOpenGeneratedFile(file) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Buka ${file.name}")
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        // TAB 3: Generate DOCX/PPTX, Smart Split, Smart Merge
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Text("1. Buat Laporan & Presentasi Otomatis", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = {
                                            errorMessage = null
                                            isBusy = true
                                            scope.launch {
                                                AiSpreadsheetAndTableEngine.generateExecutiveReportDocx(filePath, currentSheet)
                                                    .onSuccess {
                                                        generatedDocFile = it
                                                        statusBanner = "Laporan Word berhasil dibuat: ${it.name}"
                                                    }
                                                    .onFailure { errorMessage = it.message ?: "Gagal membuat DOCX." }
                                                isBusy = false
                                            }
                                        },
                                        enabled = !isBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2B579A)),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Filled.Description, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Laporan DOCX", maxLines = 1)
                                    }
                                    Button(
                                        onClick = {
                                            errorMessage = null
                                            isBusy = true
                                            scope.launch {
                                                AiSpreadsheetAndTableEngine.generatePresentationPptx(filePath, currentSheet)
                                                    .onSuccess {
                                                        generatedPptFile = it
                                                        statusBanner = "Slide presentasi berhasil dibuat: ${it.name}"
                                                    }
                                                    .onFailure { errorMessage = it.message ?: "Gagal membuat PPTX." }
                                                isBusy = false
                                            }
                                        },
                                        enabled = !isBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD24726)),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Filled.Slideshow, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Slide PPTX", maxLines = 1)
                                    }
                                }
                                generatedDocFile?.let { f ->
                                    OutlinedButton(onClick = { onOpenGeneratedFile(f) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Buka ${f.name}")
                                    }
                                }
                                generatedPptFile?.let { f ->
                                    OutlinedButton(onClick = { onOpenGeneratedFile(f) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Buka ${f.name}")
                                    }
                                }
                            }
                        }

                        // Smart Split
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Text("2. Pecah Tabel Massal per Kolom (Smart Split)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text("Pilih kolom acuan pemecahan file:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    headers.forEachIndexed { idx, h ->
                                        FilterChip(
                                            selected = selectedSplitCol == idx,
                                            onClick = { selectedSplitCol = idx },
                                            label = { Text(h, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(selected = !splitAsCsv, onClick = { splitAsCsv = false }, label = { Text("Format .XLSX") })
                                    FilterChip(selected = splitAsCsv, onClick = { splitAsCsv = true }, label = { Text("Format .CSV") })
                                }
                                FilledTonalButton(
                                    onClick = {
                                        errorMessage = null
                                        isBusy = true
                                        scope.launch {
                                            AiSpreadsheetAndTableEngine.smartSplitSheetByColumn(
                                                sourceFilePath = filePath,
                                                sheet = currentSheet,
                                                columnIndex = selectedSplitCol,
                                                asCsv = splitAsCsv
                                            ).onSuccess {
                                                splitResult = it
                                                statusBanner = it.summary
                                            }.onFailure {
                                                errorMessage = it.message ?: "Gagal memecah tabel."
                                            }
                                            isBusy = false
                                        }
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Filled.CallSplit, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Pecah Jadi Banyak File Sekarang")
                                }
                                splitResult?.let { sr ->
                                    Text(
                                        text = "Folder hasil: ${File(sr.outputDirPath).name} (${sr.createdFiles.size} file)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SheetAccent
                                    )
                                }
                            }
                        }

                        // Smart Merge / Fuzzy VLOOKUP AI
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Text("3. Smart Merge / VLOOKUP AI (Gabung 2 Tabel)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                if (siblingTables.isEmpty()) {
                                    Text(
                                        "Belum ada file .xlsx/.csv lain di folder yang sama. Anda juga bisa menggabungkan 2 tabel lintas folder lewat AI Hub di layar utama.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    Text("Pilih tabel pasangan di folder ini:", style = MaterialTheme.typography.labelSmall)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        siblingTables.take(8).forEach { f ->
                                            FilterChip(
                                                selected = selectedMergeTarget?.absolutePath == f.absolutePath,
                                                onClick = { selectedMergeTarget = f },
                                                label = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                            )
                                        }
                                    }
                                    OutlinedTextField(
                                        value = mergeInstruction,
                                        onValueChange = { mergeInstruction = it },
                                        label = { Text("Instruksi pencocokan (opsional, misal cocokkan Nama / SKU)") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true
                                    )
                                    Button(
                                        onClick = {
                                            val target = selectedMergeTarget ?: return@Button
                                            errorMessage = null
                                            isBusy = true
                                            scope.launch {
                                                AiSpreadsheetAndTableEngine.smartMergeTwoSpreadsheets(
                                                    fileA = File(filePath),
                                                    fileB = target,
                                                    mergeInstruction = mergeInstruction
                                                ).onSuccess {
                                                    mergedResult = it
                                                    statusBanner = it.second
                                                }.onFailure {
                                                    errorMessage = it.message ?: "Gagal menggabungkan tabel."
                                                }
                                                isBusy = false
                                            }
                                        },
                                        enabled = !isBusy && selectedMergeTarget != null,
                                        colors = ButtonDefaults.buttonColors(containerColor = SheetAccent),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Filled.MergeType, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Gabungkan & Cocokkan Otomatis")
                                    }
                                    mergedResult?.let { (file, _) ->
                                        OutlinedButton(onClick = { onOpenGeneratedFile(file) }, modifier = Modifier.fillMaxWidth()) {
                                            Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Buka ${file.name}")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AiAutoChartCard(spec: AiChartSpec) {
    var displayType by remember(spec) { mutableStateOf(spec.type) }
    val numFmt = remember { DecimalFormat("#,##0.##") }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(spec.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (spec.subtitle.isNotBlank()) {
                        Text(spec.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    AiChartType.entries.forEach { t ->
                        val active = displayType == t
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { displayType = t }
                        ) {
                            Text(
                                text = t.label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            when (displayType) {
                AiChartType.BAR -> BarChartCanvas(spec)
                AiChartType.LINE -> LineChartCanvas(spec)
                AiChartType.PIE -> PieChartCanvas(spec)
            }

            // Clean Legend with exact values
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                spec.points.forEachIndexed { idx, pt ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(ChartPalette[idx % ChartPalette.size])
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = pt.label,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${numFmt.format(pt.value)}${if (spec.unit.isNotBlank()) " ${spec.unit}" else ""}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BarChartCanvas(spec: AiChartSpec) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val maxVal = spec.points.maxOfOrNull { abs(it.value) }?.coerceAtLeast(1.0) ?: 1.0
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(150.dp)
            .padding(top = 6.dp)
    ) {
        val count = spec.points.size.coerceAtLeast(1)
        val slotW = size.width / count
        val barW = (slotW * 0.56f).coerceIn(14f, 64f)
        for (i in 0..3) {
            val y = size.height * (i / 3f)
            drawLine(gridColor.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        spec.points.forEachIndexed { idx, pt ->
            val ratio = (abs(pt.value) / maxVal).toFloat().coerceIn(0.04f, 1f)
            val barH = ratio * (size.height - 12f)
            val left = idx * slotW + (slotW - barW) / 2f
            val top = size.height - barH
            drawRoundRect(
                color = ChartPalette[idx % ChartPalette.size],
                topLeft = Offset(left, top),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(10f, 10f)
            )
        }
    }
}

@Composable
private fun LineChartCanvas(spec: AiChartSpec) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val lineColor = ChartPalette[0]
    val minVal = spec.points.minOfOrNull { it.value } ?: 0.0
    val maxVal = spec.points.maxOfOrNull { it.value } ?: 1.0
    val range = (maxVal - minVal).takeIf { it > 0.0001 } ?: 1.0

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(150.dp)
            .padding(vertical = 8.dp)
    ) {
        for (i in 0..3) {
            val y = size.height * (i / 3f)
            drawLine(gridColor.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        val count = spec.points.size
        if (count == 0) return@Canvas
        val stepX = if (count > 1) size.width / (count - 1) else size.width / 2f
        val offsets = spec.points.mapIndexed { idx, pt ->
            val x = if (count > 1) idx * stepX else size.width / 2f
            val norm = ((pt.value - minVal) / range).toFloat().coerceIn(0f, 1f)
            val y = size.height - 12f - norm * (size.height - 24f)
            Offset(x, y)
        }
        if (offsets.size >= 2) {
            val fillPath = Path().apply {
                moveTo(offsets.first().x, size.height)
                offsets.forEach { lineTo(it.x, it.y) }
                lineTo(offsets.last().x, size.height)
                close()
            }
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f))
                )
            )
            val strokePath = Path().apply {
                moveTo(offsets.first().x, offsets.first().y)
                offsets.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(strokePath, color = lineColor, style = Stroke(width = 5f, cap = StrokeCap.Round))
        }
        offsets.forEachIndexed { idx, pt ->
            drawCircle(color = Color.White, radius = 8f, center = pt)
            drawCircle(color = ChartPalette[idx % ChartPalette.size], radius = 5.5f, center = pt)
        }
    }
}

@Composable
private fun PieChartCanvas(spec: AiChartSpec) {
    val total = spec.points.sumOf { abs(it.value) }.coerceAtLeast(0.0001)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp)
    ) {
        Canvas(modifier = Modifier.size(146.dp)) {
            var startAngle = -90f
            val strokeWidth = 34f
            val diameter = size.minDimension - strokeWidth
            val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
            spec.points.forEachIndexed { idx, pt ->
                val sweep = ((abs(pt.value) / total) * 360.0).toFloat().coerceAtLeast(2f)
                drawArc(
                    color = ChartPalette[idx % ChartPalette.size],
                    startAngle = startAngle,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = Size(diameter, diameter),
                    style = Stroke(width = strokeWidth)
                )
                startAngle += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${spec.points.size}", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            Text("Kategori", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun CompactPreviewTable(rows: List<List<String>>) {
    val nonEmpty = rows.filter { r -> r.any { it.isNotBlank() } }
    if (nonEmpty.isEmpty()) return
    val colCount = nonEmpty.maxOf { r ->
        val last = r.indexOfLast { it.isNotBlank() }
        if (last < 0) 1 else last + 1
    }.coerceAtMost(8)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(8.dp)
        ) {
            nonEmpty.forEachIndexed { rIdx, row ->
                Row(
                    modifier = Modifier
                        .background(
                            if (rIdx == 0) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            else if (rIdx % 2 == 0) MaterialTheme.colorScheme.surfaceContainerLowest
                            else Color.Transparent
                        )
                        .padding(vertical = 5.dp, horizontal = 4.dp)
                ) {
                    for (c in 0 until colCount) {
                        Text(
                            text = row.getOrNull(c).orEmpty().ifBlank { "—" },
                            fontSize = 11.sp,
                            fontWeight = if (rIdx == 0) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .width(110.dp)
                                .padding(horizontal = 4.dp)
                        )
                    }
                }
                if (rIdx == 0) HorizontalDivider()
            }
        }
    }
}
