package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AiPdfConverterService
import com.example.data.AiRuntimeConfig
import com.example.data.AppCheckManager
import com.example.data.PdfConversionOutput
import com.example.data.PdfConversionProgress
import com.example.data.PdfConvertFormat
import com.example.data.PdfPageScope
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

private val PdfAiAccent = Color(0xFFC62828)

/**
 * Gemini AI PDF Converter & Full-Content Copy Bottom Sheet:
 * - Converts PDF (including photo/scanned PDFs) into formatted .docx or clean .txt
 * - Lets user copy entire extracted PDF text to clipboard in 1 tap
 * - Lets user preview extracted text, save as BOTH .docx and .txt, and open immediately in Xplor!
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiPdfConverterBottomSheet(
    filePath: String,
    fileName: String,
    currentPageIndex: Int,
    totalPages: Int,
    renderPageBitmap: suspend (Int) -> Bitmap?,
    onOpenConvertedFile: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val offlineFirst by AiRuntimeConfig.offlineFirst.collectAsStateWithLifecycle()

    var pageScope by remember(totalPages) {
        mutableStateOf(if (totalPages > 20) PdfPageScope.CURRENT_PAGE else PdfPageScope.ALL_PAGES)
    }
    var fromPageInput by remember { mutableStateOf("1") }
    var toPageInput by remember { mutableStateOf(totalPages.coerceAtLeast(1).coerceAtMost(20).toString()) }

    var isRunning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<PdfConversionProgress?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var extractedOutput by remember { mutableStateOf<PdfConversionOutput?>(null) }
    var savedDocxFile by remember { mutableStateOf<File?>(null) }
    var savedTxtFile by remember { mutableStateOf<File?>(null) }
    var copiedNotice by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    fun resolveSelectedPageIndices(): List<Int> {
        val safeTotal = totalPages.coerceAtLeast(1)
        return when (pageScope) {
            PdfPageScope.ALL_PAGES -> (0 until safeTotal).toList()
            PdfPageScope.CURRENT_PAGE -> listOf(currentPageIndex.coerceIn(0, safeTotal - 1))
            PdfPageScope.CUSTOM_RANGE -> {
                val start = (fromPageInput.toIntOrNull() ?: 1).coerceIn(1, safeTotal)
                val end = (toPageInput.toIntOrNull() ?: safeTotal).coerceIn(start, safeTotal)
                ((start - 1) until end).toList()
            }
        }
    }

    fun runExtractionAndAction(autoSaveFormat: PdfConvertFormat?, autoCopy: Boolean) {
        activeJob?.cancel()
        copiedNotice = false
        errorMsg = null

        val existing = extractedOutput
        if (existing != null && autoSaveFormat != null) {
            scope.launch {
                val saved = AiPdfConverterService.saveConvertedOutput(filePath, existing, autoSaveFormat)
                saved.onSuccess { file ->
                    if (autoSaveFormat == PdfConvertFormat.DOCX) savedDocxFile = file
                    else savedTxtFile = file
                }.onFailure { err ->
                    errorMsg = err.message ?: "Gagal menyimpan file hasil konversi."
                }
            }
            return
        }
        if (existing != null && autoCopy) {
            clipboard.setText(AnnotatedString(existing.cleanPlainText))
            copiedNotice = true
            return
        }

        val indices = resolveSelectedPageIndices()
        isRunning = true
        progress = PdfConversionProgress(
            0,
            indices.size,
            if (offlineFirst) "Menjalankan AI OCR Offline di perangkat..." else "Menyiapkan halaman untuk Gemini AI..."
        )

        activeJob = scope.launch {
            val res = AiPdfConverterService.extractPdfPagesWithAi(
                fileName = fileName,
                pageIndices = indices,
                totalDocumentPages = totalPages.coerceAtLeast(1),
                renderPage = renderPageBitmap,
                onProgress = { p -> progress = p }
            )
            res.onSuccess { output ->
                extractedOutput = output
                if (autoCopy) {
                    clipboard.setText(AnnotatedString(output.cleanPlainText))
                    copiedNotice = true
                }
                if (autoSaveFormat != null) {
                    val saved = AiPdfConverterService.saveConvertedOutput(filePath, output, autoSaveFormat)
                    saved.onSuccess { file ->
                        if (autoSaveFormat == PdfConvertFormat.DOCX) savedDocxFile = file
                        else savedTxtFile = file
                    }.onFailure { err ->
                        errorMsg = err.message ?: "Berhasil ekstrak teks, namun gagal menyimpan file."
                    }
                }
            }.onFailure { err ->
                errorMsg = err.message ?: "Gagal mengekstrak isi PDF dengan Gemini AI."
            }
            isRunning = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            activeJob?.cancel()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    color = PdfAiAccent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = PdfAiAccent,
                        modifier = Modifier
                            .padding(10.dp)
                            .size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (offlineFirst) "Konverter & Salin PDF AI Offline" else "Konverter & Salin PDF Gemini AI",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = "$fileName · ${totalPages.coerceAtLeast(1)} halaman (OCR teks & foto/scan)",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // AI Mode Selector (Offline ML Kit vs Gemini Cloud with automatic offline fallback)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilterChip(
                    selected = offlineFirst,
                    enabled = !isRunning,
                    onClick = { AppCheckManager.setAiOfflineFirst(context, true) },
                    leadingIcon = {
                        Icon(Icons.Filled.CloudOff, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text("AI Offline (Cepat · 0 Kuota)", fontSize = 11.5.sp) },
                    modifier = Modifier.testTag("pdf_ai_mode_offline_chip")
                )
                FilterChip(
                    selected = !offlineFirst,
                    enabled = !isRunning,
                    onClick = { AppCheckManager.setAiOfflineFirst(context, false) },
                    leadingIcon = {
                        Icon(Icons.Filled.Cloud, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text("Gemini Cloud", fontSize = 11.5.sp) },
                    modifier = Modifier.testTag("pdf_ai_mode_cloud_chip")
                )
            }

            // Page scope selector
            Text("Pilih Halaman", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                PdfPageScope.entries.forEach { scopeOpt ->
                    FilterChip(
                        selected = pageScope == scopeOpt,
                        enabled = !isRunning,
                        onClick = {
                            pageScope = scopeOpt
                            extractedOutput = null
                            savedDocxFile = null
                            savedTxtFile = null
                            copiedNotice = false
                        },
                        label = {
                            Text(
                                text = when (scopeOpt) {
                                    PdfPageScope.ALL_PAGES -> "Semua ($totalPages)"
                                    PdfPageScope.CURRENT_PAGE -> "Hal ${currentPageIndex + 1}"
                                    PdfPageScope.CUSTOM_RANGE -> "Rentang"
                                },
                                fontSize = 12.sp
                            )
                        }
                    )
                }
            }

            if (pageScope == PdfPageScope.CUSTOM_RANGE) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = fromPageInput,
                        onValueChange = {
                            fromPageInput = it.filter(Char::isDigit)
                            extractedOutput = null
                        },
                        label = { Text("Dari Hal") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = toPageInput,
                        onValueChange = {
                            toPageInput = it.filter(Char::isDigit)
                            extractedOutput = null
                        },
                        label = { Text("Sampai Hal") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Primary Action Buttons: Convert to DOCX / Convert to TXT / Copy Entire Content
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = { runExtractionAndAction(PdfConvertFormat.DOCX, autoCopy = false) },
                        enabled = !isRunning,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F5BD8)),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pdf_convert_docx_btn")
                    ) {
                        Icon(Icons.Filled.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Konversi DOCX", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { runExtractionAndAction(PdfConvertFormat.TXT, autoCopy = false) },
                        enabled = !isRunning,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pdf_convert_txt_btn")
                    ) {
                        Icon(Icons.Filled.TextSnippet, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Konversi TXT", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                FilledTonalButton(
                    onClick = { runExtractionAndAction(autoSaveFormat = null, autoCopy = true) },
                    enabled = !isRunning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pdf_copy_all_ai_btn")
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (copiedNotice) "Seluruh Isi PDF Disalin ke Clipboard!" else "Salin Seluruh Isi PDF (AI OCR Foto & Teks)",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Live Progress Banner
            if (isRunning) {
                Surface(
                    color = PdfAiAccent.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, PdfAiAccent.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = PdfAiAccent,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = progress?.statusText ?: "Gemini AI sedang memproses PDF...",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    activeJob?.cancel()
                                    isRunning = false
                                }
                            ) {
                                Text("Batal", color = PdfAiAccent, fontSize = 12.sp)
                            }
                        }
                        val p = progress
                        if (p != null && p.totalTargetPages > 0) {
                            LinearProgressIndicator(
                                progress = {
                                    (p.completedPages.toFloat() / p.totalTargetPages.toFloat()).coerceIn(0.05f, 1f)
                                },
                                color = PdfAiAccent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                            )
                        }
                    }
                }
            }

            // Transparent Error Banner
            if (errorMsg != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMsg ?: "",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Saved File Success Cards (1-tap open directly in Xplor!)
            savedDocxFile?.let { file ->
                ConvertedFileReadyCard(
                    file = file,
                    badge = "DOCX",
                    badgeColor = Color(0xFF1F5BD8),
                    onOpen = {
                        onDismiss()
                        onOpenConvertedFile(file)
                    }
                )
            }
            savedTxtFile?.let { file ->
                ConvertedFileReadyCard(
                    file = file,
                    badge = "TXT",
                    badgeColor = Color(0xFF2E7D32),
                    onOpen = {
                        onDismiss()
                        onOpenConvertedFile(file)
                    }
                )
            }

            // Live Extracted Content Preview + Instant Re-Copy / Save
            extractedOutput?.let { output ->
                HorizontalDivider()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Pratinjau Hasil AI (${output.processedPageCount} hal · ${output.cleanPlainText.length} karakter)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PdfAiAccent
                    )
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(output.cleanPlainText))
                            copiedNotice = true
                        }
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (copiedNotice) "Disalin!" else "Salin Teks", fontSize = 11.5.sp)
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            text = output.cleanPlainText,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 90.dp, max = 230.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConvertedFileReadyCard(
    file: File,
    badge: String,
    badgeColor: Color,
    onOpen: () -> Unit
) {
    Surface(
        color = badgeColor.copy(alpha = 0.09f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = badgeColor, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Berhasil disimpan ke $badge",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor
                )
                Text(
                    text = file.name,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FilledTonalButton(onClick = onOpen) {
                Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Buka", fontSize = 12.sp)
            }
        }
    }
}
