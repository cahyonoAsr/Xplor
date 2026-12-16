package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AiDocumentAndWorkspaceEngine
import com.example.data.AiMultiDocAnswer
import com.example.data.AiOrganizePlan
import com.example.data.AiSmartDiffReport
import com.example.data.AiSpreadsheetAndTableEngine
import com.example.data.SheetData
import com.example.data.TableExtractMode
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

private val HubAccent = Color(0xFF0D47A1)

/**
 * Explorer-level AI Data Hub covering multi-file AI capabilities:
 * - Tab 0: AI Chat Multi-Dokumen (Feature #15)
 * - Tab 1: AI Smart Diff Dual-Pane (Feature #7)
 * - Tab 2: AI Smart Organizer & Pencarian Pintar (Feature #6)
 * - Tab 3: AI Ekstraktor Nota, Kwitansi, KTP & Tabel Massal ke Excel (Features #3 & #8)
 * - Tab 4: AI Smart Merge / VLOOKUP 2 Tabel (Feature #11)
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiWorkspaceHubSheet(
    activeDir: File,
    leftDir: File,
    rightDir: File,
    preselectedPaths: Set<String>,
    onOpenFile: (File) -> Unit,
    onFilesChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableIntStateOf(0) }
    var isBusy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val leftFiles = remember(leftDir) {
        leftDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }?.take(30).orEmpty()
    }
    val rightFiles = remember(rightDir) {
        rightDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }?.take(30).orEmpty()
    }
    val activeFiles = remember(activeDir) {
        activeDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }?.take(40).orEmpty()
    }
    val allAvailableFiles = remember(leftFiles, rightFiles, activeFiles) {
        (activeFiles + leftFiles + rightFiles).distinctBy { it.absolutePath }
    }

    // Tab 0: Multi-Doc Chat
    val selectedChatPaths = remember(preselectedPaths, activeFiles) {
        val init = preselectedPaths.map { File(it) }.filter { it.isFile }.map { it.absolutePath }
            .ifEmpty { activeFiles.take(3).map { it.absolutePath } }
        mutableStateListOf<String>().apply { addAll(init) }
    }
    var chatQuestion by remember { mutableStateOf("") }
    var chatAnswer by remember { mutableStateOf<AiMultiDocAnswer?>(null) }

    // Tab 1: Smart Diff Dual-Pane
    var diffFileA by remember(leftFiles, allAvailableFiles) {
        mutableStateOf(leftFiles.firstOrNull() ?: allAvailableFiles.getOrNull(0))
    }
    var diffFileB by remember(rightFiles, allAvailableFiles) {
        mutableStateOf(
            rightFiles.firstOrNull { it.absolutePath != diffFileA?.absolutePath }
                ?: allAvailableFiles.firstOrNull { it.absolutePath != diffFileA?.absolutePath }
        )
    }
    var diffReport by remember { mutableStateOf<AiSmartDiffReport?>(null) }

    // Tab 2: Smart Organizer & Search
    var organizeQuery by remember { mutableStateOf("") }
    var organizePlan by remember { mutableStateOf<AiOrganizePlan?>(null) }

    // Tab 3: Batch Receipts / KTP / Tables -> Excel
    val visualCandidates = remember(allAvailableFiles) {
        val exts = setOf("jpg", "jpeg", "png", "webp", "pdf")
        allAvailableFiles.filter { it.extension.lowercase(Locale.ROOT) in exts }
    }
    val selectedVisualPaths = remember(preselectedPaths, visualCandidates) {
        val init = preselectedPaths.filter { p -> visualCandidates.any { it.absolutePath == p } }
            .ifEmpty { visualCandidates.take(4).map { it.absolutePath } }
        mutableStateListOf<String>().apply { addAll(init) }
    }
    var batchExtractMode by remember { mutableStateOf(TableExtractMode.RECEIPTS_INVOICES) }
    var batchExtracted by remember { mutableStateOf<Pair<String, SheetData>?>(null) }
    var batchSavedFile by remember { mutableStateOf<File?>(null) }

    // Tab 4: Smart Merge 2 Tables
    val tableCandidates = remember(allAvailableFiles) {
        allAvailableFiles.filter { it.extension.lowercase(Locale.ROOT) in setOf("xlsx", "csv") }
    }
    var mergeFileA by remember(tableCandidates) { mutableStateOf(tableCandidates.getOrNull(0)) }
    var mergeFileB by remember(tableCandidates) { mutableStateOf(tableCandidates.getOrNull(1)) }
    var mergeHint by remember { mutableStateOf("") }
    var mergeOutput by remember { mutableStateOf<Pair<File, String>?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            AiToolSheetHeader(
                title = "Xplor AI Data Hub",
                subtitle = "Folder aktif: ${activeDir.name} · ${activeFiles.size} file",
                icon = Icons.Filled.AutoAwesome,
                accent = HubAccent,
                onDismiss = onDismiss
            )

            val tabs = listOf(
                "Chat Multi-File",
                "Smart Diff",
                "Smart Organizer",
                "Nota/KTP Massal",
                "Smart Merge"
            )
            ScrollableTabRow(selectedTabIndex = activeTab, edgePadding = 12.dp) {
                tabs.forEachIndexed { idx, label ->
                    Tab(
                        selected = activeTab == idx,
                        onClick = {
                            activeTab = idx
                            errorMsg = null
                            statusMsg = null
                        },
                        text = {
                            Text(
                                text = label,
                                fontSize = 13.sp,
                                fontWeight = if (activeTab == idx) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    )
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
                errorMsg?.let { AiErrorBox(it) }
                statusMsg?.let { AiSuccessBox(it) }

                when (activeTab) {
                    0 -> {
                        // TAB 0: AI Chat Multi-Dokumen
                        Text(
                            "Pilih beberapa file (PDF, DOCX, XLSX, CSV, TXT, PPTX, Foto) lalu tanyakan sekaligus:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            allAvailableFiles.take(14).forEach { f ->
                                val selected = f.absolutePath in selectedChatPaths
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        if (selected) selectedChatPaths.remove(f.absolutePath)
                                        else if (selectedChatPaths.size < 8) selectedChatPaths.add(f.absolutePath)
                                    },
                                    label = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.5.sp) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = chatQuestion,
                            onValueChange = { chatQuestion = it },
                            label = { Text("Tanya lintas ${selectedChatPaths.size} dokumen terpilih...") },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 3
                        )
                        Button(
                            onClick = {
                                val files = selectedChatPaths.map { File(it) }.filter { it.isFile }
                                if (files.isEmpty() || chatQuestion.isBlank()) return@Button
                                errorMsg = null
                                isBusy = true
                                scope.launch {
                                    AiDocumentAndWorkspaceEngine.chatAcrossDocuments(files, chatQuestion.trim())
                                        .onSuccess { chatAnswer = it }
                                        .onFailure { errorMsg = it.message ?: "Gagal menganalisis multi-dokumen." }
                                    isBusy = false
                                }
                            },
                            enabled = !isBusy && selectedChatPaths.isNotEmpty() && chatQuestion.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = HubAccent),
                            modifier = Modifier.fillMaxWidth().testTag("ai_hub_multidoc_send_btn")
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Membaca ${selectedChatPaths.size} File...")
                            } else {
                                Icon(Icons.Filled.Forum, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Tanya Gabungan ${selectedChatPaths.size} Dokumen")
                            }
                        }
                        chatAnswer?.let { ans ->
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(12.dp)) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                                    Text(ans.answer, style = MaterialTheme.typography.bodyMedium)
                                    if (ans.citations.isNotEmpty()) {
                                        Text("Sumber Dokumen:", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                        ans.citations.forEach { c ->
                                            Text("• $c", style = MaterialTheme.typography.bodySmall, color = HubAccent)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        // TAB 1: Smart Diff Dual-Pane
                        Text("Bandingkan 2 dokumen/tabel secara semantik (Panel Kiri vs Panel Kanan):", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("File A (Panel Kiri):", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            (leftFiles.ifEmpty { allAvailableFiles }).take(8).forEach { f ->
                                FilterChip(
                                    selected = diffFileA?.absolutePath == f.absolutePath,
                                    onClick = { diffFileA = f },
                                    label = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.5.sp) }
                                )
                            }
                        }
                        Text("File B (Panel Kanan):", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            (rightFiles.ifEmpty { allAvailableFiles }).take(8).forEach { f ->
                                FilterChip(
                                    selected = diffFileB?.absolutePath == f.absolutePath,
                                    onClick = { diffFileB = f },
                                    label = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.5.sp) }
                                )
                            }
                        }
                        Button(
                            onClick = {
                                val a = diffFileA ?: return@Button
                                val b = diffFileB ?: return@Button
                                errorMsg = null
                                isBusy = true
                                scope.launch {
                                    AiDocumentAndWorkspaceEngine.compareTwoFilesSmartDiff(a, b)
                                        .onSuccess { diffReport = it }
                                        .onFailure { errorMsg = it.message ?: "Perbandingan Smart Diff gagal." }
                                    isBusy = false
                                }
                            },
                            enabled = !isBusy && diffFileA != null && diffFileB != null,
                            colors = ButtonDefaults.buttonColors(containerColor = HubAccent),
                            modifier = Modifier.fillMaxWidth().testTag("ai_hub_smart_diff_btn")
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Membandingkan Isi Kedua File...")
                            } else {
                                Icon(Icons.Filled.CompareArrows, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Bandingkan Smart Diff Sekarang")
                            }
                        }
                        diffReport?.let { rep ->
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(12.dp)) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Surface(color = HubAccent, shape = RoundedCornerShape(8.dp)) {
                                            Text(
                                                "Kemiripan ${rep.similarityPercent}%",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                        Text(rep.headline, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                    }
                                    Text(rep.summary, style = MaterialTheme.typography.bodySmall)
                                    rep.items.forEach { item ->
                                        Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp)) {
                                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                                Text(
                                                    "[${item.category}] ${item.location}",
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp,
                                                    color = when {
                                                        item.category.contains("Hapus", true) -> Color(0xFFC62828)
                                                        item.category.contains("Tambah", true) -> Color(0xFF2E7D32)
                                                        else -> Color(0xFFEF6C00)
                                                    }
                                                )
                                                Text(item.detail, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        // TAB 2: Smart Organizer & Pencarian Pintar
                        Text("Cari file berdasarkan makna/topik atau rapikan otomatis folder '${activeDir.name}' ke subfolder kategori:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = organizeQuery,
                            onValueChange = { organizeQuery = it },
                            label = { Text("Kosongkan untuk auto-rapikan, atau ketik topik pencarian...") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Button(
                            onClick = {
                                errorMsg = null
                                statusMsg = null
                                isBusy = true
                                scope.launch {
                                    AiDocumentAndWorkspaceEngine.analyzeAndOrganizeFolder(activeDir, organizeQuery.trim())
                                        .onSuccess { organizePlan = it }
                                        .onFailure { errorMsg = it.message ?: "Analisis folder gagal." }
                                    isBusy = false
                                }
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = HubAccent),
                            modifier = Modifier.fillMaxWidth().testTag("ai_hub_organize_btn")
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Menganalisis ${activeFiles.size} File...")
                            } else {
                                Icon(if (organizeQuery.isBlank()) Icons.Filled.FolderCopy else Icons.Filled.Search, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (organizeQuery.isBlank()) "Susun Rencana Pengelompokan AI" else "Cari File Secara Semantik")
                            }
                        }
                        organizePlan?.let { plan ->
                            AiSuccessBox(plan.summary)
                            plan.suggestions.forEach { s ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onOpenFile(File(s.filePath)) }
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(s.currentName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                                        Text("→ ${s.targetFolder}/${s.suggestedName}", style = MaterialTheme.typography.labelSmall, color = HubAccent)
                                        if (s.reason.isNotBlank()) {
                                            Text(s.reason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                            if (plan.suggestions.isNotEmpty()) {
                                FilledTonalButton(
                                    onClick = {
                                        isBusy = true
                                        scope.launch {
                                            AiDocumentAndWorkspaceEngine.applyOrganizePlan(activeDir, plan.suggestions)
                                                .onSuccess { moved ->
                                                    statusMsg = "Berhasil merapikan $moved file ke folder kategorinya!"
                                                    onFilesChanged()
                                                }
                                                .onFailure { errorMsg = it.message ?: "Gagal memindahkan file." }
                                            isBusy = false
                                        }
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Filled.DriveFileMove, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Terapkan Pengelompokan ke Folder Sekarang")
                                }
                            }
                        }
                    }

                    3 -> {
                        // TAB 3: Batch Receipts / KTP / Forms / PDF Tables -> Excel
                        Text("Pilih beberapa foto nota/kwitansi/KTP atau PDF untuk direkap sekaligus ke 1 file Excel:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TableExtractMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = batchExtractMode == mode,
                                    onClick = { batchExtractMode = mode },
                                    label = { Text(mode.label, fontSize = 11.5.sp) }
                                )
                            }
                        }
                        if (visualCandidates.isEmpty()) {
                            Text("Belum ada file foto (JPG/PNG) atau PDF di folder aktif.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                visualCandidates.take(12).forEach { f ->
                                    val selected = f.absolutePath in selectedVisualPaths
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            if (selected) selectedVisualPaths.remove(f.absolutePath)
                                            else if (selectedVisualPaths.size < 10) selectedVisualPaths.add(f.absolutePath)
                                        },
                                        label = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.5.sp) }
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    val files = selectedVisualPaths.map { File(it) }.filter { it.isFile }
                                    if (files.isEmpty()) return@Button
                                    errorMsg = null
                                    batchSavedFile = null
                                    isBusy = true
                                    scope.launch {
                                        AiDocumentAndWorkspaceEngine.extractVisualFilesToSheet(files, batchExtractMode)
                                            .onSuccess { batchExtracted = it }
                                            .onFailure { errorMsg = it.message ?: "Ekstraksi massal gagal." }
                                        isBusy = false
                                    }
                                },
                                enabled = !isBusy && selectedVisualPaths.isNotEmpty(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D6F42)),
                                modifier = Modifier.fillMaxWidth().testTag("ai_hub_batch_extract_btn")
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Membaca ${selectedVisualPaths.size} Dokumen...")
                                } else {
                                    Icon(Icons.Filled.ReceiptLong, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Ekstrak ${selectedVisualPaths.size} File ke Tabel Excel")
                                }
                            }
                            batchExtracted?.let { (summary, sheet) ->
                                AiSuccessBox(summary)
                                CompactPreviewTable(rows = sheet.rows.take(12))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    Button(
                                        onClick = {
                                            val ref = File(selectedVisualPaths.firstOrNull() ?: activeDir.absolutePath)
                                            scope.launch {
                                                AiDocumentAndWorkspaceEngine.saveExtractedSheet(ref, sheet, asCsv = false)
                                                    .onSuccess {
                                                        batchSavedFile = it
                                                        onFilesChanged()
                                                    }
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
                                            val ref = File(selectedVisualPaths.firstOrNull() ?: activeDir.absolutePath)
                                            scope.launch {
                                                AiDocumentAndWorkspaceEngine.saveExtractedSheet(ref, sheet, asCsv = true)
                                                    .onSuccess {
                                                        batchSavedFile = it
                                                        onFilesChanged()
                                                    }
                                                    .onFailure { errorMsg = it.message }
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Simpan .CSV") }
                                }
                                batchSavedFile?.let { f ->
                                    OutlinedButton(onClick = { onOpenFile(f) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Buka ${f.name}")
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        // TAB 4: Smart Merge / VLOOKUP AI 2 Tables
                        Text("Gabungkan 2 file XLSX/CSV lintas panel dengan pencocokan kolom otomatis (Fuzzy VLOOKUP AI):", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (tableCandidates.size < 2) {
                            Text("Buka folder yang memiliki minimal 2 file .xlsx atau .csv di panel kiri/kanan.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text("Tabel Utama (A):", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                tableCandidates.take(8).forEach { f ->
                                    FilterChip(
                                        selected = mergeFileA?.absolutePath == f.absolutePath,
                                        onClick = { mergeFileA = f },
                                        label = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.5.sp) }
                                    )
                                }
                            }
                            Text("Tabel Pasangan (B):", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                tableCandidates.take(8).forEach { f ->
                                    FilterChip(
                                        selected = mergeFileB?.absolutePath == f.absolutePath,
                                        onClick = { mergeFileB = f },
                                        label = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.5.sp) }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = mergeHint,
                                onValueChange = { mergeHint = it },
                                label = { Text("Instruksi pencocokan (opsional, misal gabung berdasar Nama/Kode)") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Button(
                                onClick = {
                                    val a = mergeFileA ?: return@Button
                                    val b = mergeFileB ?: return@Button
                                    errorMsg = null
                                    isBusy = true
                                    scope.launch {
                                        AiSpreadsheetAndTableEngine.smartMergeTwoSpreadsheets(a, b, mergeHint.trim())
                                            .onSuccess {
                                                mergeOutput = it
                                                statusMsg = it.second
                                                onFilesChanged()
                                            }
                                            .onFailure { errorMsg = it.message ?: "Penggabungan tabel gagal." }
                                        isBusy = false
                                    }
                                },
                                enabled = !isBusy && mergeFileA != null && mergeFileB != null && mergeFileA != mergeFileB,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D6F42)),
                                modifier = Modifier.fillMaxWidth().testTag("ai_hub_merge_btn")
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Mencocokkan & Menggabungkan Tabel...")
                                } else {
                                    Icon(Icons.Filled.MergeType, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Gabungkan 2 Tabel Sekarang")
                                }
                            }
                            mergeOutput?.let { (file, _) ->
                                OutlinedButton(onClick = { onOpenFile(file) }, modifier = Modifier.fillMaxWidth()) {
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
