package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

private const val PDF_CONV_TAG = "AiPdfConverter"
private const val BATCH_TIMEOUT_MS = 60_000L

enum class PdfConvertFormat(val ext: String, val label: String) {
    DOCX("docx", "Word (.docx)"),
    TXT("txt", "Teks (.txt)")
}

enum class PdfPageScope(val label: String) {
    ALL_PAGES("Semua Halaman"),
    CURRENT_PAGE("Halaman Ini Saja"),
    CUSTOM_RANGE("Rentang Halaman")
}

data class PdfConversionProgress(
    val completedPages: Int,
    val totalTargetPages: Int,
    val statusText: String
)

data class PdfConversionOutput(
    val extractedRawMarkdown: String,
    val cleanPlainText: String,
    val richParagraphs: List<DocParagraph>,
    val processedPageCount: Int,
    val savedFile: File? = null
)

/**
 * Gemini AI (gemini-4-hydrogen / gemini-3.5-flash-lite) multimodal converter for PDFs (including scanned/photo PDFs
 * and raw image files renamed to .pdf):
 * - Extracts EVERY word cleanly via batched Vision OCR (up to 3 pages per call for speed!)
 * - Preserves headings, bullet lists, numbered lists, and tables
 * - Exports directly to richly formatted .docx (OOXML) or clean UTF-8 .txt
 * - Supports instant "Copy entire PDF content" even when the PDF consists purely of photos
 */
object AiPdfConverterService {

    private val primaryConverterModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                temperature = 0.15f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fallbackConverterModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                temperature = 0.15f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    /**
     * Extracts text & document structure from the requested PDF page indices.
     * - When Offline-First is active (default): runs 100% on-device via Google ML Kit OCR
     *   with layout/heading/table reconstruction (fast, zero network, zero 403 errors!).
     * - When Cloud mode is active: tries Gemini Vision and automatically falls back to
     *   on-device ML Kit OCR if offline or any cloud/App Check error occurs.
     */
    suspend fun extractPdfPagesWithAi(
        fileName: String,
        pageIndices: List<Int>,
        totalDocumentPages: Int,
        renderPage: suspend (Int) -> Bitmap?,
        onProgress: (PdfConversionProgress) -> Unit
    ): Result<PdfConversionOutput> = withContext(Dispatchers.IO) {
        if (pageIndices.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Tidak ada halaman yang dipilih."))
        }
        if (AiRuntimeConfig.isOfflineFirst) {
            return@withContext extractPdfPagesOffline(
                pageIndices = pageIndices,
                totalDocumentPages = totalDocumentPages,
                renderPage = renderPage,
                onProgress = onProgress
            )
        }

        val totalTarget = pageIndices.size
        val combinedSections = mutableListOf<String>()
        val batchSize = 3
        val batches = pageIndices.chunked(batchSize)
        var doneCount = 0

        try {
            for (batch in batches) {
                if (!isActive) throw CancellationException("Konversi dibatalkan")
                val rangeLabel = if (batch.size == 1) {
                    "Halaman ${batch.first() + 1}"
                } else {
                    "Halaman ${batch.first() + 1}–${batch.last() + 1}"
                }
                onProgress(
                    PdfConversionProgress(
                        completedPages = doneCount,
                        totalTargetPages = totalTarget,
                        statusText = "Gemini Cloud mengekstrak $rangeLabel dari $totalDocumentPages..."
                    )
                )

                val bitmaps = mutableListOf<Pair<Int, Bitmap>>()
                val ownedBitmaps = mutableListOf<Bitmap>()
                try {
                    for (pageIdx in batch) {
                        val bmp = renderPage(pageIdx)
                        if (bmp != null && !bmp.isRecycled) {
                            val scaled = scaleForConversion(bmp, maxDim = 1280)
                            if (scaled !== bmp) ownedBitmaps.add(scaled)
                            bitmaps.add(pageIdx to scaled)
                        }
                    }

                    if (bitmaps.isEmpty()) {
                        doneCount += batch.size
                        continue
                    }

                    val prompt = buildBatchExtractionPrompt(
                        fileName = fileName,
                        pageNumbers = bitmaps.map { it.first + 1 },
                        totalPages = totalDocumentPages
                    )

                    val response = AppCheckManager.runCloudAiWithRecovery(
                        primary = primaryConverterModel,
                        fallback = fallbackConverterModel
                    ) { model ->
                        model.generateContent(
                            content {
                                bitmaps.forEach { (pIdx, bmp) ->
                                    text("--- Gambar Halaman ${pIdx + 1} ---")
                                    image(bmp)
                                }
                                text(prompt)
                            }
                        )
                    }

                    val extracted = response.text.orEmpty().trim()
                    if (extracted.isNotBlank()) {
                        combinedSections.add(extracted)
                    }
                    doneCount += batch.size
                    onProgress(
                        PdfConversionProgress(
                            completedPages = doneCount.coerceAtMost(totalTarget),
                            totalTargetPages = totalTarget,
                            statusText = "Selesai mengekstrak $doneCount / $totalTarget halaman"
                        )
                    )
                } finally {
                    ownedBitmaps.forEach { b ->
                        runCatching { if (!b.isRecycled) b.recycle() }
                    }
                }
            }

            val fullRaw = combinedSections.joinToString("\n\n")
            if (fullRaw.isBlank()) {
                return@withContext extractPdfPagesOffline(pageIndices, totalDocumentPages, renderPage, onProgress)
            }

            val richParagraphs = markdownToRichDocParagraphs(fullRaw)
            val cleanPlain = markdownToCleanPlainText(fullRaw)
            Result.success(
                PdfConversionOutput(
                    extractedRawMarkdown = fullRaw,
                    cleanPlainText = cleanPlain,
                    richParagraphs = richParagraphs,
                    processedPageCount = totalTarget
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(PDF_CONV_TAG, "Cloud PDF extraction failed (${e.localizedMessage}); seamlessly falling back to On-Device Offline OCR.")
            onProgress(
                PdfConversionProgress(
                    completedPages = 0,
                    totalTargetPages = totalTarget,
                    statusText = "Beralih otomatis ke AI OCR Offline (ML Kit)..."
                )
            )
            extractPdfPagesOffline(
                pageIndices = pageIndices,
                totalDocumentPages = totalDocumentPages,
                renderPage = renderPage,
                onProgress = onProgress
            )
        }
    }

    /**
     * 100% On-Device Offline PDF OCR converter using Google ML Kit Bundled Text Recognition.
     * Works on text PDFs, scanned/photo PDFs, and raw photos with ZERO internet and ZERO 403 errors.
     */
    suspend fun extractPdfPagesOffline(
        pageIndices: List<Int>,
        totalDocumentPages: Int,
        renderPage: suspend (Int) -> Bitmap?,
        onProgress: (PdfConversionProgress) -> Unit
    ): Result<PdfConversionOutput> = withContext(Dispatchers.IO) {
        val totalTarget = pageIndices.size
        val sections = mutableListOf<String>()
        var doneCount = 0
        try {
            for (pageIdx in pageIndices) {
                if (!isActive) throw CancellationException("Konversi dibatalkan")
                onProgress(
                    PdfConversionProgress(
                        completedPages = doneCount,
                        totalTargetPages = totalTarget,
                        statusText = "AI Offline (ML Kit OCR) membaca Hal ${pageIdx + 1} dari $totalDocumentPages..."
                    )
                )
                val bmp = renderPage(pageIdx)
                var scaled: Bitmap? = null
                try {
                    if (bmp != null && !bmp.isRecycled) {
                        scaled = scaleForConversion(bmp, maxDim = 1500)
                        val md = OfflineAiCoreEngine.recognizeBitmapToMarkdown(scaled)
                        if (md.isNotBlank()) {
                            if (sections.isNotEmpty()) sections.add("---")
                            sections.add(md)
                        }
                    }
                } finally {
                    if (scaled != null && scaled !== bmp && !scaled.isRecycled) {
                        runCatching { scaled.recycle() }
                    }
                }
                doneCount++
                onProgress(
                    PdfConversionProgress(
                        completedPages = doneCount,
                        totalTargetPages = totalTarget,
                        statusText = "AI Offline selesai $doneCount / $totalTarget halaman"
                    )
                )
            }

            val fullRaw = sections.joinToString("\n\n").trim()
            if (fullRaw.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("OCR Offline tidak menemukan tulisan yang terbaca pada halaman tersebut.")
                )
            }
            Result.success(
                PdfConversionOutput(
                    extractedRawMarkdown = fullRaw,
                    cleanPlainText = markdownToCleanPlainText(fullRaw),
                    richParagraphs = markdownToRichDocParagraphs(fullRaw),
                    processedPageCount = totalTarget
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(PDF_CONV_TAG, "Offline PDF OCR failed", e)
            Result.failure(IllegalStateException("Gagal memproses OCR Offline: ${e.localizedMessage ?: "Kesalahan tidak diketahui"}"))
        }
    }

    /**
     * Saves extracted content to a real `.docx` (OOXML) or `.txt` file beside the source PDF.
     */
    suspend fun saveConvertedOutput(
        sourcePdfPath: String,
        output: PdfConversionOutput,
        targetFormat: PdfConvertFormat
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val sourceFile = File(sourcePdfPath)
            val parentDir = sourceFile.parentFile?.takeIf { it.exists() && it.canWrite() }
                ?: error("Folder tujuan tidak dapat ditulis.")
            val baseName = sourceFile.nameWithoutExtension.ifBlank { "Dokumen_PDF" }
            val destFile = resolveUniqueFile(parentDir, "${baseName}_AI", targetFormat.ext)

            when (targetFormat) {
                PdfConvertFormat.DOCX -> {
                    OfficeDocumentEngine.writeRichDocx(destFile, output.richParagraphs).getOrThrow()
                }
                PdfConvertFormat.TXT -> {
                    destFile.writeText(output.cleanPlainText, Charsets.UTF_8)
                    destFile
                }
            }
        }
    }

    private fun resolveUniqueFile(dir: File, baseName: String, ext: String): File {
        var candidate = File(dir, "$baseName.$ext")
        var counter = 2
        while (candidate.exists()) {
            candidate = File(dir, "${baseName}_$counter.$ext")
            counter++
        }
        return candidate
    }

    private fun buildBatchExtractionPrompt(
        fileName: String,
        pageNumbers: List<Int>,
        totalPages: Int
    ): String {
        val pagesStr = pageNumbers.joinToString(", ")
        return """
            Anda adalah konverter OCR & dokumen tingkat profesional untuk file "$fileName" (halaman $pagesStr dari $totalPages).
            Tugas Anda: Ekstrak dan salin SELURUH isi teks dari setiap gambar halaman di atas dengan akurasi 100% — termasuk jika dokumen berupa hasil foto kamera, scan gambar, tangkapan layar, tabel, formulir, ataupun tulisan tangan.

            Aturan format rapi (untuk dikonversi ke DOCX & TXT):
            - Pertahankan bahasa asli dokumen secara tepat (jangan diterjemahkan).
            - Gunakan "# Judul Utama" untuk judul besar, "## Subjudul" untuk subbab, dan "### Bagian" untuk subbagian.
            - Gunakan "- item" untuk daftar poin dan "1. item" untuk daftar bernomor.
            - Untuk tabel, susun baris-barisnya rapi menggunakan pemisah " | ".
            - Gabungkan kata yang terpotong tanda hubung di akhir baris agar menjadi paragraf utuh dan bersih.
            - Jika ada lebih dari satu halaman dalam batch ini, pisahkan antar halaman dengan satu baris "---" saja.
            - LANGSUNG tulis isi dokumen tanpa kata pengantar seperti "Berikut adalah hasil ekstraksi:".
        """.trimIndent()
    }

    /**
     * Converts Gemini structured markdown output into rich WPS/OOXML [DocParagraph] blocks
     * (H1/H2/H3 headings, bold headers, bullet/numbered lists, horizontal rules, body paragraphs).
     */
    fun markdownToRichDocParagraphs(raw: String): List<DocParagraph> {
        val lines = raw.replace("\r\n", "\n").split("\n")
        val result = mutableListOf<DocParagraph>()
        var nextId = 1L

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            when {
                trimmed == "---" || trimmed == "***" -> {
                    result.add(DocParagraph(id = nextId++, text = "", isHorizontalRule = true))
                }
                trimmed.startsWith("### ") -> {
                    result.add(
                        DocParagraph(
                            id = nextId++,
                            text = stripInlineMd(trimmed.drop(4)),
                            bold = true,
                            headingLevel = 3,
                            fontSizeSp = 16
                        )
                    )
                }
                trimmed.startsWith("## ") -> {
                    result.add(
                        DocParagraph(
                            id = nextId++,
                            text = stripInlineMd(trimmed.drop(3)),
                            bold = true,
                            headingLevel = 2,
                            fontSizeSp = 18
                        )
                    )
                }
                trimmed.startsWith("# ") -> {
                    result.add(
                        DocParagraph(
                            id = nextId++,
                            text = stripInlineMd(trimmed.drop(2)),
                            bold = true,
                            headingLevel = 1,
                            fontSizeSp = 22
                        )
                    )
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                    result.add(
                        DocParagraph(
                            id = nextId++,
                            text = stripInlineMd(trimmed.drop(2)),
                            listType = DocListType.BULLET,
                            fontSizeSp = 14
                        )
                    )
                }
                Regex("^\\d+[.)]\\s+.*").matches(trimmed) -> {
                    val body = trimmed.replaceFirst(Regex("^\\d+[.)]\\s+"), "")
                    result.add(
                        DocParagraph(
                            id = nextId++,
                            text = stripInlineMd(body),
                            listType = DocListType.NUMBERED,
                            fontSizeSp = 14
                        )
                    )
                }
                else -> {
                    val isAllBold = trimmed.startsWith("**") && trimmed.endsWith("**") && trimmed.length > 4
                    result.add(
                        DocParagraph(
                            id = nextId++,
                            text = stripInlineMd(trimmed),
                            bold = isAllBold,
                            fontSizeSp = 14
                        )
                    )
                }
            }
        }
        return result.ifEmpty { listOf(DocParagraph(id = 1L, text = raw.trim())) }
    }

    /**
     * Converts structured output into clean, copy-ready UTF-8 plain text (.txt).
     */
    fun markdownToCleanPlainText(raw: String): String {
        val lines = raw.replace("\r\n", "\n").split("\n")
        val out = StringBuilder()
        for (line in lines) {
            val trimmed = line.trim()
            val formatted = when {
                trimmed == "---" || trimmed == "***" -> "----------------------------------------"
                trimmed.startsWith("### ") -> stripInlineMd(trimmed.drop(4))
                trimmed.startsWith("## ") -> stripInlineMd(trimmed.drop(3))
                trimmed.startsWith("# ") -> stripInlineMd(trimmed.drop(2)).uppercase()
                trimmed.startsWith("* ") -> "• ${stripInlineMd(trimmed.drop(2))}"
                trimmed.startsWith("- ") -> "• ${stripInlineMd(trimmed.drop(2))}"
                else -> stripInlineMd(trimmed)
            }
            out.append(formatted).append('\n')
        }
        return out.toString().replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    private fun stripInlineMd(text: String): String {
        return text
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
            .replace(Regex("__([^_]+)__"), "$1")
            .replace(Regex("\\*([^*]+)\\*"), "$1")
            .replace("`", "")
            .trim()
    }

    private fun scaleForConversion(source: Bitmap, maxDim: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxDim && h <= maxDim) return source
        val scale = maxDim.toFloat() / maxOf(w, h).toFloat()
        val newW = (w * scale).toInt().coerceAtLeast(1)
        val newH = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }
}
