package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.TableChart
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AiArchiveAnalysis
import com.example.data.AiCodeAction
import com.example.data.AiCodeAssistResult
import com.example.data.AiDocumentAndWorkspaceEngine
import com.example.data.AiMindMapBranch
import com.example.data.AiRedactionResult
import com.example.data.AiSpreadsheetAndTableEngine
import com.example.data.AiStudyPack
import com.example.data.ArchiveListing
import com.example.data.SheetData
import com.example.data.TableExtractMode
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.launch
import java.io.File

// =============================================================================
// 1. AI Table & Receipt/KTP Extractor Sheet (PDF / Photo -> XLSX / CSV)
// =============================================================================
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiTableExtractorBottomSheet(
    sourceFiles: List<File>,
    onOpenGeneratedFile: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var selectedMode by remember { mutableStateOf(TableExtractMode.GENERAL_TABLE) }
    var isBusy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var extracted by remember { mutableStateOf<Pair<String, SheetData>?>(null) }
    var savedFile by remember { mutableStateOf<File?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            AiToolSheetHeader(
                title = "Ekstrak Tabel / Nota ke Excel",
                subtitle = "${sourceFiles.size} file · ${sourceFiles.firstOrNull()?.name.orEmpty()}",
                icon = Icons.Filled.TableChart,
                accent = Color(0xFF1D6F42),
                onDismiss = onDismiss
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(470.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Text("Pilih mode ekstraksi AI:", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TableExtractMode.entries.forEach { mode ->
                        FilterChip(
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode },
                            label = { Text(mode.label, fontSize = 12.sp) }
                        )
                    }
                }
                Text(selectedMode.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Button(
                    onClick = {
                        errorMsg = null
                        savedFile = null
                        isBusy = true
                        scope.launch {
                            AiDocumentAndWorkspaceEngine.extractVisualFilesToSheet(sourceFiles, selectedMode)
                                .onSuccess { extracted = it }
                                .onFailure { errorMsg = it.message ?: "Ekstraksi gagal." }
                            isBusy = false
                        }
                    },
                    enabled = !isBusy && sourceFiles.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D6F42)),
                    modifier = Modifier.fillMaxWidth().testTag("ai_extract_table_run_btn")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text("Membaca Foto/PDF dengan Gemini AI...")
                    } else {
                        Icon(Icons.Filled.AutoAwesome, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Ekstrak Otomatis Sekarang")
                    }
                }

                errorMsg?.let { AiErrorBox(it) }

                extracted?.let { (summary, sheet) ->
                    AiSuccessBox(summary)
                    CompactPreviewTable(rows = sheet.rows.take(12))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                val ref = sourceFiles.firstOrNull() ?: return@Button
                                scope.launch {
                                    AiDocumentAndWorkspaceEngine.saveExtractedSheet(ref, sheet, asCsv = false)
                                        .onSuccess { savedFile = it }
                                        .onFailure { errorMsg = it.message }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D6F42)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Save, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Simpan .XLSX")
                        }
                        FilledTonalButton(
                            onClick = {
                                val ref = sourceFiles.firstOrNull() ?: return@FilledTonalButton
                                scope.launch {
                                    AiDocumentAndWorkspaceEngine.saveExtractedSheet(ref, sheet, asCsv = true)
                                        .onSuccess { savedFile = it }
                                        .onFailure { errorMsg = it.message }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Save, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Simpan .CSV")
                        }
                    }
                    savedFile?.let { f ->
                        OutlinedButton(onClick = { onOpenGeneratedFile(f) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Buka ${f.name}")
                        }
                    }
                }
            }
        }
    }
}


// =============================================================================
// 3. AI Code, JSON/XML/Log Analyzer & Error Fixer Sheet
// =============================================================================
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiCodeAssistantBottomSheet(
    filePath: String,
    fileName: String,
    currentContent: String,
    onApplyUpdatedContent: (String) -> Unit,
    onOpenGeneratedFile: ((File) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var selectedAction by remember { mutableStateOf(AiCodeAction.FIX_ERRORS) }
    var extraInstruction by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var assistResult by remember { mutableStateOf<AiCodeAssistResult?>(null) }
    var redactionResult by remember { mutableStateOf<AiRedactionResult?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            AiToolSheetHeader(
                title = "AI Asisten Kode, JSON & Log",
                subtitle = fileName,
                icon = Icons.Filled.Code,
                accent = Color(0xFF283593),
                onDismiss = onDismiss
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(490.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AiCodeAction.entries.forEach { act ->
                        FilterChip(
                            selected = selectedAction == act,
                            onClick = { selectedAction = act },
                            label = { Text(act.label, fontSize = 12.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = extraInstruction,
                    onValueChange = { extraInstruction = it },
                    label = { Text("Instruksi tambahan (opsional)...") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 2
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            errorMsg = null
                            statusMsg = null
                            redactionResult = null
                            isBusy = true
                            scope.launch {
                                AiDocumentAndWorkspaceEngine.assistCodeOrDataFile(
                                    fileName = fileName,
                                    contentText = currentContent,
                                    action = selectedAction,
                                    customInstruction = extraInstruction.trim()
                                ).onSuccess { assistResult = it }
                                    .onFailure { errorMsg = it.message ?: "Analisis kode gagal." }
                                isBusy = false
                            }
                        },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF283593)),
                        modifier = Modifier.weight(1.3f).testTag("ai_code_run_btn")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Memproses...")
                        } else {
                            Icon(Icons.Filled.BugReport, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Jalankan AI")
                        }
                    }
                    FilledTonalButton(
                        onClick = {
                            errorMsg = null
                            statusMsg = null
                            assistResult = null
                            isBusy = true
                            scope.launch {
                                AiDocumentAndWorkspaceEngine.redactSensitiveText(fileName, currentContent)
                                    .onSuccess { redactionResult = it }
                                    .onFailure { errorMsg = it.message ?: "Sensor privasi gagal." }
                                isBusy = false
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.PrivacyTip, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sensor PII", maxLines = 1)
                    }
                }

                errorMsg?.let { AiErrorBox(it) }
                statusMsg?.let { AiSuccessBox(it) }

                assistResult?.let { res ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
                            Text(res.summary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            res.findings.forEach { f ->
                                Text("• $f", style = MaterialTheme.typography.bodySmall)
                            }
                            res.updatedCode?.let { code ->
                                Surface(color = Color(0xFF1A1D24), shape = RoundedCornerShape(8.dp)) {
                                    Text(
                                        text = code.take(2200) + if (code.length > 2200) "\n... (${code.length} karakter)" else "",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.sp,
                                        color = Color(0xFFCFD8DC),
                                        modifier = Modifier.fillMaxWidth().padding(10.dp)
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = {
                                            onApplyUpdatedContent(code)
                                            statusMsg = "Kode/hasil AI berhasil diterapkan ke editor!"
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF283593)),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Terapkan ke Editor")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            copyPlainText(context, fileName, code)
                                            statusMsg = "Hasil disalin ke clipboard."
                                        }
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(16.dp))
                                    }
                                }
                                if (res.suggestedExportExt != null) {
                                    FilledTonalButton(
                                        onClick = {
                                            val src = File(filePath)
                                            val parent = src.parentFile ?: File(".")
                                            val out = AiSpreadsheetAndTableEngine.uniqueFile(parent, "${src.nameWithoutExtension}_AI", res.suggestedExportExt)
                                            runCatching {
                                                out.writeText(code)
                                                statusMsg = "Disimpan sebagai ${out.name}"
                                                onOpenGeneratedFile?.invoke(out)
                                            }.onFailure { errorMsg = it.message }
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Filled.Save, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Simpan Sebagai File .${res.suggestedExportExt.uppercase()}")
                                    }
                                }
                            }
                        }
                    }
                }

                redactionResult?.let { red ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
                            Text("Sensor Privasi: ${red.redactedCount} data disensor", fontWeight = FontWeight.Bold)
                            Text(red.summary, style = MaterialTheme.typography.bodySmall)
                            Button(
                                onClick = {
                                    onApplyUpdatedContent(red.redactedText)
                                    statusMsg = "Teks tersensor diterapkan ke editor."
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Terapkan Teks Tersensor ke Editor")
                            }
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// 4. AI Archive Analyzer Sheet (ZIP / RAR / 7Z / TGZ Tanpa Ekstrak)
// =============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiArchiveAnalyzerBottomSheet(
    fileName: String,
    listing: ArchiveListing,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var isBusy by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var analysis by remember { mutableStateOf<AiArchiveAnalysis?>(null) }

    LaunchedEffect(fileName, listing.entries.size) {
        isBusy = true
        errorMsg = null
        AiDocumentAndWorkspaceEngine.analyzeArchiveWithoutExtract(fileName, listing)
            .onSuccess { analysis = it }
            .onFailure { errorMsg = it.message ?: "Gagal menganalisis isi arsip." }
        isBusy = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            AiToolSheetHeader(
                title = "AI Analis Arsip Tanpa Ekstrak",
                subtitle = "$fileName · ${listing.entries.size} item (${listing.formatLabel})",
                icon = Icons.Filled.Archive,
                accent = Color(0xFF6A1B9A),
                onDismiss = onDismiss
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(450.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                if (isBusy) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Memindai struktur & isi arsip dengan Gemini AI...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                errorMsg?.let { AiErrorBox(it) }
                analysis?.let { a ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(12.dp)) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Ringkasan Isi Arsip", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                            Text(a.overview, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (a.categoryBreakdown.isNotEmpty()) {
                        AiBulletCard("Komposisi File", a.categoryBreakdown)
                    }
                    if (a.importantFiles.isNotEmpty()) {
                        AiBulletCard("File Paling Penting", a.importantFiles)
                    }
                    if (a.duplicatesOrBloat.isNotEmpty()) {
                        AiBulletCard("File Besar / Duplikat / Sampah", a.duplicatesOrBloat)
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                            Icon(Icons.Filled.Security, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                            Spacer(Modifier.width(10.dp))
                            Text(a.safetyNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// 5. AI Study Pack (Mind Map, Flashcard, Quiz) + Privacy Redactor Sheet
// =============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiStudyAndRedactorBottomSheet(
    filePath: String,
    documentTitle: String,
    loadSourceTextAndBitmaps: suspend () -> Pair<String, List<Bitmap>>,
    onOpenGeneratedFile: ((File) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var activeTab by remember { mutableIntStateOf(0) } // 0=MindMap, 1=Flashcard, 2=Kuis, 3=Sensor Privasi
    var isBusy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var studyPack by remember { mutableStateOf<AiStudyPack?>(null) }
    var redaction by remember { mutableStateOf<AiRedactionResult?>(null) }
    var savedRedactedFile by remember { mutableStateOf<File?>(null) }

    // Flashcard & Quiz interactive state
    var flashcardIdx by remember { mutableIntStateOf(0) }
    var showFlashcardBack by remember { mutableStateOf(false) }
    val selectedQuizAnswers = remember { mutableStateMapOf<Int, Int>() }

    fun generateStudy() {
        errorMsg = null
        isBusy = true
        scope.launch {
            val (text, bitmaps) = runCatching { loadSourceTextAndBitmaps() }.getOrDefault("" to emptyList())
            try {
                AiDocumentAndWorkspaceEngine.generateStudyPack(documentTitle, text, bitmaps)
                    .onSuccess {
                        studyPack = it
                        flashcardIdx = 0
                        showFlashcardBack = false
                        selectedQuizAnswers.clear()
                    }
                    .onFailure { errorMsg = it.message ?: "Gagal membuat materi belajar." }
            } finally {
                bitmaps.forEach { if (!it.isRecycled) it.recycle() }
                isBusy = false
            }
        }
    }

    fun runRedactor() {
        errorMsg = null
        statusMsg = null
        savedRedactedFile = null
        isBusy = true
        scope.launch {
            val (text, bitmaps) = runCatching { loadSourceTextAndBitmaps() }.getOrDefault("" to emptyList())
            try {
                AiDocumentAndWorkspaceEngine.redactSensitiveText(documentTitle, text, bitmaps)
                    .onSuccess { redaction = it }
                    .onFailure { errorMsg = it.message ?: "Gagal menyensor dokumen." }
            } finally {
                bitmaps.forEach { if (!it.isRecycled) it.recycle() }
                isBusy = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            AiToolSheetHeader(
                title = "AI Belajar & Sensor Privasi",
                subtitle = documentTitle,
                icon = Icons.Filled.Psychology,
                accent = Color(0xFF4527A0),
                onDismiss = onDismiss
            )
            val tabs = listOf("Mind Map", "Flashcard", "Kuis", "Sensor Privasi")
            ScrollableTabRow(selectedTabIndex = activeTab, edgePadding = 12.dp) {
                tabs.forEachIndexed { idx, label ->
                    Tab(
                        selected = activeTab == idx,
                        onClick = { activeTab = idx },
                        text = { Text(label, fontSize = 13.sp, fontWeight = if (activeTab == idx) FontWeight.Bold else FontWeight.Medium) }
                    )
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(480.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                if (activeTab < 3 && studyPack == null) {
                    Button(
                        onClick = { generateStudy() },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4527A0)),
                        modifier = Modifier.fillMaxWidth().testTag("ai_generate_study_pack_btn")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Menyusun Mind Map, Flashcard & Kuis...")
                        } else {
                            Icon(Icons.Filled.AutoAwesome, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Buat Mind Map, Flashcard & Kuis dari Dokumen")
                        }
                    }
                }

                errorMsg?.let { AiErrorBox(it) }
                statusMsg?.let { AiSuccessBox(it) }

                when (activeTab) {
                    0 -> studyPack?.let { pack ->
                        Text(pack.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        MindMapVisualCard(centralTopic = pack.centralTopic, branches = pack.mindMapBranches)
                    }

                    1 -> studyPack?.let { pack ->
                        if (pack.flashcards.isNotEmpty()) {
                            val card = pack.flashcards[flashcardIdx.coerceIn(0, pack.flashcards.lastIndex)]
                            Text(
                                text = "Kartu ${flashcardIdx + 1} / ${pack.flashcards.size} · Ketuk kartu untuk membalik",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = if (showFlashcardBack) Color(0xFFE8F5E9) else Color(0xFFEDE7F6)
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(190.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { showFlashcardBack = !showFlashcardBack }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.fillMaxWidth().height(190.dp).padding(18.dp)
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = if (showFlashcardBack) "JAWABAN" else "PERTANYAAN",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (showFlashcardBack) Color(0xFF2E7D32) else Color(0xFF4527A0)
                                        )
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            text = if (showFlashcardBack) card.back else card.front,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF1A1A1A)
                                        )
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = {
                                        flashcardIdx = (flashcardIdx - 1 + pack.flashcards.size) % pack.flashcards.size
                                        showFlashcardBack = false
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Sebelumnya") }
                                Button(
                                    onClick = {
                                        flashcardIdx = (flashcardIdx + 1) % pack.flashcards.size
                                        showFlashcardBack = false
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4527A0)),
                                    modifier = Modifier.weight(1f)
                                ) { Text("Berikutnya") }
                            }
                        }
                    }

                    2 -> studyPack?.let { pack ->
                        val answeredCount = selectedQuizAnswers.size
                        val correctCount = pack.quiz.indices.count { i ->
                            selectedQuizAnswers[i] == pack.quiz[i].correctIndex
                        }
                        if (answeredCount > 0) {
                            AiSuccessBox("Skor Sementara: $correctCount / ${pack.quiz.size} benar ($answeredCount dijawab)")
                        }
                        pack.quiz.forEachIndexed { qIdx, q ->
                            val picked = selectedQuizAnswers[qIdx]
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(12.dp)) {
                                    Text("${qIdx + 1}. ${q.question}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                                    q.options.forEachIndexed { oIdx, opt ->
                                        val isPicked = picked == oIdx
                                        val isCorrect = oIdx == q.correctIndex
                                        val bgColor = when {
                                            picked == null -> MaterialTheme.colorScheme.surface
                                            isCorrect -> Color(0xFFC8E6C9)
                                            isPicked -> Color(0xFFFFCDD2)
                                            else -> MaterialTheme.colorScheme.surface
                                        }
                                        Surface(
                                            color = bgColor,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { selectedQuizAnswers[qIdx] = oIdx }
                                        ) {
                                            Text(
                                                text = "${('A' + oIdx)}. $opt",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (picked != null && (isCorrect || isPicked)) Color(0xFF1A1A1A) else MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(10.dp)
                                            )
                                        }
                                    }
                                    if (picked != null && q.explanation.isNotBlank()) {
                                        Text(
                                            text = "Pembahasan: ${q.explanation}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF4527A0)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        // TAB 3: Privacy Redactor
                        Text(
                            "Sensor otomatis NIK, nomor HP, email, rekening, dan alamat sensitif sebelum membagikan dokumen ini.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { runRedactor() },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4527A0)),
                            modifier = Modifier.fillMaxWidth().testTag("ai_doc_redact_btn")
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Mendeteksi & Menyensor Data Sensitif...")
                            } else {
                                Icon(Icons.Filled.PrivacyTip, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Sensor Data Pribadi Sekarang")
                            }
                        }
                        redaction?.let { red ->
                            AiSuccessBox("${red.summary} (${red.redactedCount} item disensor)")
                            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(10.dp)) {
                                Text(
                                    text = red.redactedText.take(2000),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.fillMaxWidth().padding(12.dp)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            AiDocumentAndWorkspaceEngine.saveRedactedDocument(filePath, red.redactedText, asDocx = true)
                                                .onSuccess {
                                                    savedRedactedFile = it
                                                    statusMsg = "Disimpan: ${it.name}"
                                                }
                                                .onFailure { errorMsg = it.message }
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Simpan DOCX") }
                                FilledTonalButton(
                                    onClick = {
                                        scope.launch {
                                            AiDocumentAndWorkspaceEngine.saveRedactedDocument(filePath, red.redactedText, asDocx = false)
                                                .onSuccess {
                                                    savedRedactedFile = it
                                                    statusMsg = "Disimpan: ${it.name}"
                                                }
                                                .onFailure { errorMsg = it.message }
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Simpan TXT") }
                                OutlinedButton(
                                    onClick = {
                                        copyPlainText(context, documentTitle, red.redactedText)
                                        statusMsg = "Teks aman disalin ke clipboard."
                                    }
                                ) { Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(16.dp)) }
                            }
                            savedRedactedFile?.let { f ->
                                if (onOpenGeneratedFile != null) {
                                    OutlinedButton(onClick = { onOpenGeneratedFile(f) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Buka ${f.name}")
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
private fun MindMapVisualCard(
    centralTopic: String,
    branches: List<AiMindMapBranch>
) {
    val branchColors = listOf(
        Color(0xFF1E88E5),
        Color(0xFF43A047),
        Color(0xFFFB8C00),
        Color(0xFF8E24AA),
        Color(0xFFE53935)
    )
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(14.dp)) {
            // Central Topic Node
            Surface(
                color = Color(0xFF4527A0),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(Icons.Filled.AccountTree, null, tint = Color(0xFFFFF176), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(centralTopic, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                }
            }
            // Branch Nodes with connector line
            branches.forEachIndexed { idx, branch ->
                val color = branchColors[idx % branchColors.size]
                Row(modifier = Modifier.fillMaxWidth()) {
                    Canvas(modifier = Modifier.width(18.dp).height(64.dp)) {
                        drawLine(color = color, start = Offset(6f, 0f), end = Offset(6f, size.height), strokeWidth = 4f)
                        drawLine(color = color, start = Offset(6f, 22f), end = Offset(size.width, 22f), strokeWidth = 4f)
                    }
                    Surface(
                        color = color.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(branch.topic, fontWeight = FontWeight.Bold, color = color, style = MaterialTheme.typography.labelLarge)
                            branch.subtopics.forEach { sub ->
                                Text("• $sub", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AiToolSheetHeader(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onDismiss: () -> Unit
) {
    Surface(color = accent) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = Color(0xFFFFF176), modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.5.sp)
                Text(
                    text = subtitle,
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "Tutup", tint = Color.White)
            }
        }
    }
}

@Composable
internal fun AiErrorBox(message: String) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(10.dp)) {
            Icon(Icons.Filled.ErrorOutline, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

@Composable
internal fun AiSuccessBox(message: String) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(10.dp)) {
            Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
        }
    }
}

@Composable
private fun AiBulletCard(title: String, items: List<String>) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = RoundedCornerShape(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            items.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private fun copyPlainText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
}
