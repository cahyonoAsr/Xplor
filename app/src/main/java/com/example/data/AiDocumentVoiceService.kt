package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import android.util.LruCache
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.zip.ZipFile

private const val TAG = "AiDocVoiceService"
private const val AI_TIMEOUT_MS = 60_000L

enum class VoiceDocFormat(val badge: String, val displayName: String) {
    PDF("PDF", "Dokumen PDF"),
    DOCX("DOCX", "Dokumen Word"),
    PPTX("PPTX", "Presentasi Slide"),
    TXT("TXT", "Catatan & Teks"),
    IMAGE("FOTO", "Foto Dokumen")
}

enum class VoiceReadMode(val label: String, val shortLabel: String, val requiresAi: Boolean) {
    READ_DOCUMENT("Baca Dokumen", "Baca", false),
    AI_NARRATION("Narasi AI", "Narasi AI", true),
    AI_SUMMARY("Ringkasan AI", "Ringkas AI", true),
    AI_TRANSLATE("Terjemah & Baca", "Terjemah AI", true)
}

enum class VoiceLanguageOption(
    val label: String,
    val shortLabel: String,
    val bcp47: String?,
    val aiLanguageName: String
) {
    AUTO("Otomatis", "Auto", null, "bahasa asli dokumen (Bahasa Indonesia jika teksnya berbahasa Indonesia)"),
    INDONESIAN("Indonesia", "ID", "id-ID", "Bahasa Indonesia yang alami, jelas, dan enak didengar"),
    ENGLISH("English", "EN", "en-US", "natural, clear English"),
    JAPANESE("Jepang", "JP", "ja-JP", "natural Japanese"),
    ARABIC("Arab", "AR", "ar-SA", "clear Modern Standard Arabic")
}

data class VoiceSegment(
    val id: Int,
    val text: String,
    val sourceLabel: String = "",
    val sourceIndex: Int = -1
)

data class AvailableVoiceOption(
    val name: String,
    val displayLabel: String,
    val localeTag: String,
    val isHighQuality: Boolean
)

data class AiSpeechScript(
    val detectedLanguageCode: String,
    val segments: List<String>
)

data class ExtractedVisualItem(
    val label: String,
    val sourceIndex: Int,
    val bitmap: Bitmap
)

/**
 * Extracts photos/images embedded inside DOCX (`word/media/`), PPTX (`ppt/media/`),
 * Base64-encoded images inside TXT, raw image files (including photos renamed to .pdf/.docx/.pptx/.txt),
 * with OOM-safe downsampling (`inSampleSize`).
 */
object DocumentVisualExtractor {
    private val imageExts = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "hif", "avif")

    fun isRawImageFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 12L) return false
        val header = ByteArray(64)
        val read = runCatching {
            FileInputStream(file).use { it.read(header) }
        }.getOrDefault(0)
        if (read < 4) return false

        // JPEG: FF D8 FF
        if ((header[0].toInt() and 0xFF) == 0xFF &&
            (header[1].toInt() and 0xFF) == 0xD8 &&
            (header[2].toInt() and 0xFF) == 0xFF
        ) return true

        // PNG: 89 50 4E 47
        if ((header[0].toInt() and 0xFF) == 0x89 &&
            header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() &&
            header[3] == 0x47.toByte()
        ) return true

        // GIF: GIF8
        if (header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte()) return true

        // BMP: BM
        if (header[0] == 'B'.code.toByte() && header[1] == 'M'.code.toByte()) return true

        // WEBP: RIFF....WEBP
        if (read >= 12 &&
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) return true

        // HEIF / HEIC / AVIF: ISO-BMFF ftyp box
        if (HeifHevcMediaSupport.isHeifHeaderBytes(header, read)) return true

        return false
    }

    fun decodeFileSampled(file: File, maxDimension: Int = 1152): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        return HeifHevcMediaSupport.decodeImageSampled(
            file = file,
            maxDimension = maxDimension,
            preferRgb565 = !HeifHevcMediaSupport.isHeifFile(file)
        )
    }

    fun decodeBytesSampled(bytes: ByteArray, maxDimension: Int = 1152): Bitmap? {
        if (bytes.isEmpty()) return null
        return HeifHevcMediaSupport.decodeImageBytesSampled(bytes, maxDimension = maxDimension)
    }

    fun countEmbeddedImagesInZip(filePath: String, mediaPrefix: String): Int {
        val file = File(filePath)
        if (!file.exists()) return 0
        if (isRawImageFile(file)) return 1
        return runCatching {
            ZipFile(file).use { zip ->
                zip.entries().asSequence().count { entry ->
                    !entry.isDirectory &&
                        entry.name.startsWith(mediaPrefix, ignoreCase = true) &&
                        entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in imageExts
                }
            }
        }.getOrDefault(0)
    }

    /**
     * Extracts up to [maxImages] embedded photos from DOCX (`word/media/`).
     * Also transparently handles if the file itself is a raw image renamed to `.docx`.
     */
    fun extractDocxEmbeddedImages(filePath: String, maxImages: Int = 12): List<ExtractedVisualItem> {
        val file = File(filePath)
        if (!file.exists()) return emptyList()
        if (isRawImageFile(file)) {
            val bmp = decodeFileSampled(file) ?: return emptyList()
            return listOf(ExtractedVisualItem("Foto Dokumen", 0, bmp))
        }
        return runCatching {
            ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence()
                    .filter { entry ->
                        !entry.isDirectory &&
                            entry.name.startsWith("word/media/", ignoreCase = true) &&
                            entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in imageExts
                    }
                    .sortedBy { extractNaturalNumber(it.name) }
                    .take(maxImages)
                    .toList()

                entries.mapIndexedNotNull { idx, entry ->
                    val bytes = runCatching { zip.getInputStream(entry).use { it.readBytes() } }.getOrNull()
                        ?: return@mapIndexedNotNull null
                    val bmp = decodeBytesSampled(bytes) ?: return@mapIndexedNotNull null
                    ExtractedVisualItem(
                        label = "Foto ${idx + 1}",
                        sourceIndex = idx,
                        bitmap = bmp
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Extracts embedded photos from PPTX (`ppt/media/`), mapping them to slide indices
     * via `ppt/slides/_rels/slideN.xml.rels` when available so slide auto-advance stays in sync!
     */
    fun extractPptxEmbeddedImages(filePath: String, maxImages: Int = 16): List<ExtractedVisualItem> {
        val file = File(filePath)
        if (!file.exists()) return emptyList()
        if (isRawImageFile(file)) {
            val bmp = decodeFileSampled(file) ?: return emptyList()
            return listOf(ExtractedVisualItem("Foto Slide", 0, bmp))
        }
        return runCatching {
            ZipFile(file).use { zip ->
                // Map media filename -> slideIndex (0-based) from slide rels
                val mediaToSlide = mutableMapOf<String, Int>()
                val relEntries = zip.entries().asSequence()
                    .filter { it.name.startsWith("ppt/slides/_rels/slide") && it.name.endsWith(".xml.rels") }
                    .toList()
                val targetRegex = Regex("""Target\s*=\s*"\.\./media/([^"]+)"""")
                for (rel in relEntries) {
                    val slideNum = extractNaturalNumber(rel.name)
                    if (slideNum <= 0) continue
                    val relXml = runCatching { zip.getInputStream(rel).bufferedReader().use { it.readText() } }
                        .getOrDefault("")
                    targetRegex.findAll(relXml).forEach { m ->
                        val mediaName = m.groupValues[1].lowercase(Locale.ROOT)
                        mediaToSlide.putIfAbsent(mediaName, slideNum - 1)
                    }
                }

                val entries = zip.entries().asSequence()
                    .filter { entry ->
                        !entry.isDirectory &&
                            entry.name.startsWith("ppt/media/", ignoreCase = true) &&
                            entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in imageExts
                    }
                    .sortedWith(
                        compareBy<java.util.zip.ZipEntry> {
                            mediaToSlide[it.name.substringAfterLast('/').lowercase(Locale.ROOT)] ?: Int.MAX_VALUE
                        }.thenBy { extractNaturalNumber(it.name) }
                    )
                    .take(maxImages)
                    .toList()

                entries.mapIndexedNotNull { idx, entry ->
                    val bytes = runCatching { zip.getInputStream(entry).use { it.readBytes() } }.getOrNull()
                        ?: return@mapIndexedNotNull null
                    val bmp = decodeBytesSampled(bytes) ?: return@mapIndexedNotNull null
                    val slideIdx = mediaToSlide[entry.name.substringAfterLast('/').lowercase(Locale.ROOT)] ?: idx
                    ExtractedVisualItem(
                        label = "Foto Slide ${slideIdx + 1}",
                        sourceIndex = slideIdx,
                        bitmap = bmp
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Checks if a `.txt` file is actually a raw image file (renamed photo)
     * OR contains an embedded `data:image/...;base64,...` image payload.
     */
    fun extractTxtVisualImages(filePath: String, content: String): List<ExtractedVisualItem> {
        val file = File(filePath)
        if (isRawImageFile(file)) {
            val bmp = decodeFileSampled(file) ?: return emptyList()
            return listOf(ExtractedVisualItem("Foto Dokumen", 0, bmp))
        }
        val dataUriRegex = Regex("""data:image/(?:png|jpe?g|webp|bmp);base64,([A-Za-z0-9+/=\s]{64,})""")
        val matches = dataUriRegex.findAll(content).take(6).toList()
        if (matches.isEmpty()) return emptyList()
        return matches.mapIndexedNotNull { idx, match ->
            val b64 = match.groupValues[1].replace(Regex("\\s+"), "")
            val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return@mapIndexedNotNull null
            val bmp = decodeBytesSampled(bytes) ?: return@mapIndexedNotNull null
            ExtractedVisualItem("Gambar ${idx + 1}", idx, bmp)
        }
    }

    private fun extractNaturalNumber(name: String): Int {
        return Regex("(\\d+)").find(name.substringAfterLast('/'))?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
    }

    private fun computeSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        val largest = maxOf(width, height)
        while ((largest / (sample * 2)) >= maxDim) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun scaleDownIfNeeded(source: Bitmap, maxDim: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxDim && h <= maxDim) return source
        val scale = maxDim.toFloat() / maxOf(w, h).toFloat()
        val newW = (w * scale).toInt().coerceAtLeast(1)
        val newH = (h * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, newW, newH, true)
        if (scaled !== source && !source.isRecycled) source.recycle()
        return scaled
    }
}

/**
 * Firebase AI Logic (Gemini 3.8 Flash) service for ultra-fast, clear document voice reading:
 * - Streaming Multimodal Vision OCR (`generateContentStream`) so first sentence speaks in ~1s
 *   for scanned PDFs, photos of documents, handwritten notes, and images embedded in DOCX/PPTX/TXT!
 * - Structured AI narration, AI summary, and AI translation
 * - Voice Q&A about the open document (text or photo)
 */
object AiDocumentVoiceService {

    private val speechScriptSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "languageCode" to Schema.string(
                    description = "BCP-47 language code of the output speech, e.g. id-ID, en-US, ja-JP, ar-SA"
                ),
                "segments" to Schema.array(
                    items = Schema.string(
                        description = "Natural spoken paragraph/sentence group ready for TTS without markdown symbols"
                    ),
                    description = "Ordered list of clean speech segments (each 1-3 sentences, max ~350 characters)"
                )
            )
        )
    }

    private val structuredModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = speechScriptSchema
                maxOutputTokens = 4096
                temperature = 0.2f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fastStreamModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                temperature = 0.2f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fallbackStreamModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                temperature = 0.2f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private val visionCache = LruCache<String, AiSpeechScript>(48)

    fun clearCacheForFile(filePath: String) {
        val snapshot = visionCache.snapshot()
        snapshot.keys.filter { it.startsWith("$filePath|") }.forEach { visionCache.remove(it) }
    }

    fun getCachedVisualPage(
        filePath: String,
        itemKey: String,
        mode: VoiceReadMode,
        language: VoiceLanguageOption
    ): AiSpeechScript? {
        return visionCache.get("$filePath|$itemKey|${mode.name}|${language.name}")
    }

    /**
     * Ultra-fast OCR & Speech pipeline for scanned PDFs, photos, camera shots, and embedded images.
     * - Offline-First (default): uses bundled Google ML Kit OCR + offline NLP/Translation (<300ms/page!).
     * - Cloud mode: streams via Gemini Vision and seamlessly falls back to ML Kit OCR on any error.
     */
    suspend fun streamVisualImageForSpeech(
        filePath: String,
        itemKey: String,
        pageBitmap: Bitmap,
        contextLabel: String,
        mode: VoiceReadMode,
        language: VoiceLanguageOption,
        onSegmentStreamed: suspend (String) -> Unit
    ): Result<AiSpeechScript> {
        val cacheKey = "$filePath|$itemKey|${mode.name}|${language.name}"
        visionCache.get(cacheKey)?.let { cached ->
            cached.segments.forEach { onSegmentStreamed(it) }
            return Result.success(cached)
        }

        if (AiRuntimeConfig.isOfflineFirst) {
            return processVisualOfflineForSpeech(
                cacheKey = cacheKey,
                pageBitmap = pageBitmap,
                mode = mode,
                language = language,
                onSegmentStreamed = onSegmentStreamed
            )
        }

        return withContext(Dispatchers.IO) {
            var preparedBitmap: Bitmap? = null
            try {
                preparedBitmap = downscaleForVision(pageBitmap, maxDimension = 1080)
                val instruction = buildFastStreamingVisionPrompt(contextLabel, mode, language)
                val emittedSegments = mutableListOf<String>()
                val pendingBuffer = StringBuilder()

                suspend fun flushReadyChunks(forceAll: Boolean) {
                    val raw = pendingBuffer.toString()
                    if (raw.isBlank()) return
                    if (forceAll) {
                        pendingBuffer.clear()
                        chunkParagraphForTts(raw, maxChunkChars = 340).forEach { seg ->
                            emittedSegments.add(seg)
                            onSegmentStreamed(seg)
                        }
                        return
                    }
                    val splitIdx = findFastStreamBoundary(raw)
                    if (splitIdx > 0) {
                        val readyPart = raw.substring(0, splitIdx)
                        val remainder = raw.substring(splitIdx).trimStart()
                        pendingBuffer.clear()
                        pendingBuffer.append(remainder)
                        chunkParagraphForTts(readyPart, maxChunkChars = 340).forEach { seg ->
                            emittedSegments.add(seg)
                            onSegmentStreamed(seg)
                        }
                    }
                }

                AppCheckManager.runCloudAiWithRecovery(
                    primary = fastStreamModel,
                    fallback = fallbackStreamModel
                ) { model ->
                    model.generateContentStream(
                        content {
                            image(preparedBitmap)
                            text(instruction)
                        }
                    ).collect { chunk ->
                        val piece = chunk.text.orEmpty()
                        if (piece.isNotEmpty()) {
                            pendingBuffer.append(piece)
                            flushReadyChunks(forceAll = false)
                        }
                    }
                }
                flushReadyChunks(forceAll = true)

                if (emittedSegments.isEmpty()) {
                    return@withContext processVisualOfflineForSpeech(
                        cacheKey = cacheKey,
                        pageBitmap = pageBitmap,
                        mode = mode,
                        language = language,
                        onSegmentStreamed = onSegmentStreamed
                    )
                }

                val detectedLang = language.bcp47
                    ?: detectLanguageCode(emittedSegments.take(4).joinToString(" "))
                val script = AiSpeechScript(detectedLang, emittedSegments)
                visionCache.put(cacheKey, script)
                Result.success(script)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cloud Vision OCR failed for $itemKey (${e.localizedMessage}); falling back to On-Device ML Kit OCR.")
                processVisualOfflineForSpeech(
                    cacheKey = cacheKey,
                    pageBitmap = pageBitmap,
                    mode = mode,
                    language = language,
                    onSegmentStreamed = onSegmentStreamed
                )
            } finally {
                if (preparedBitmap != null && preparedBitmap !== pageBitmap && !preparedBitmap.isRecycled) {
                    preparedBitmap.recycle()
                }
            }
        }
    }

    private suspend fun processVisualOfflineForSpeech(
        cacheKey: String,
        pageBitmap: Bitmap,
        mode: VoiceReadMode,
        language: VoiceLanguageOption,
        onSegmentStreamed: suspend (String) -> Unit
    ): Result<AiSpeechScript> = withContext(Dispatchers.IO) {
        var prepared: Bitmap? = null
        try {
            prepared = downscaleForVision(pageBitmap, maxDimension = 1400)
            val ocrText = OfflineAiCoreEngine.recognizeBitmapToPlainText(prepared)
            if (ocrText.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("OCR Offline tidak menemukan tulisan yang terbaca pada halaman/gambar ini.")
                )
            }
            val transformed = applyOfflineSpeechTransform(ocrText, mode, language)
            val segments = chunkParagraphForTts(transformed, maxChunkChars = 340)
            if (segments.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Tidak ditemukan kalimat terbaca pada gambar ini.")
                )
            }
            segments.forEach { onSegmentStreamed(it) }
            val detectedIso = OfflineAiCoreEngine.identifyLanguageCode(transformed)
            val bcp47 = language.bcp47 ?: isoToBcp47(detectedIso)
            val script = AiSpeechScript(bcp47, segments)
            visionCache.put(cacheKey, script)
            Result.success(script)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Offline ML Kit OCR failed", e)
            Result.failure(IllegalStateException("Gagal membaca gambar secara offline: ${e.localizedMessage ?: "Error"}"))
        } finally {
            if (prepared != null && prepared !== pageBitmap && !prepared.isRecycled) {
                prepared.recycle()
            }
        }
    }

    private suspend fun applyOfflineSpeechTransform(
        rawText: String,
        mode: VoiceReadMode,
        language: VoiceLanguageOption
    ): String {
        val base = when (mode) {
            VoiceReadMode.READ_DOCUMENT -> OfflineAiCoreEngine.formatForNaturalNarrationOffline(rawText)
            VoiceReadMode.AI_NARRATION -> OfflineAiCoreEngine.formatForNaturalNarrationOffline(rawText)
            VoiceReadMode.AI_SUMMARY -> OfflineAiCoreEngine.formatForNaturalNarrationOffline(
                OfflineAiCoreEngine.summarizeOffline(rawText, maxSentences = 5)
            )
            VoiceReadMode.AI_TRANSLATE -> {
                val targetIso = language.bcp47?.substringBefore('-') ?: "id"
                OfflineAiCoreEngine.translateTextOffline(rawText, targetIso)
                    .map { OfflineAiCoreEngine.formatForNaturalNarrationOffline(it.second) }
                    .getOrElse { OfflineAiCoreEngine.formatForNaturalNarrationOffline(rawText) }
            }
        }
        if (mode != VoiceReadMode.AI_TRANSLATE && language != VoiceLanguageOption.AUTO && language.bcp47 != null) {
            val targetIso = language.bcp47.substringBefore('-')
            val srcIso = OfflineAiCoreEngine.identifyLanguageCode(base)
            if (srcIso != targetIso) {
                return OfflineAiCoreEngine.translateTextOffline(base, targetIso, srcIso)
                    .map { it.second }
                    .getOrDefault(base)
            }
        }
        return base
    }

    private fun isoToBcp47(iso: String): String = when (iso.lowercase(Locale.ROOT)) {
        "id" -> "id-ID"
        "en" -> "en-US"
        "ja" -> "ja-JP"
        "ar" -> "ar-SA"
        else -> "id-ID"
    }

    /**
     * Silent background Vision OCR used for pre-fetching the next PDF page or next photo
     * so page turns have ZERO waiting delay.
     */
    suspend fun prefetchVisualImage(
        filePath: String,
        itemKey: String,
        pageBitmap: Bitmap,
        contextLabel: String,
        mode: VoiceReadMode,
        language: VoiceLanguageOption
    ): Result<AiSpeechScript> {
        return streamVisualImageForSpeech(
            filePath = filePath,
            itemKey = itemKey,
            pageBitmap = pageBitmap,
            contextLabel = contextLabel,
            mode = mode,
            language = language,
            onSegmentStreamed = {}
        )
    }

    /**
     * Text transformation (AI Narration / Summary / Translation) for DOCX/PPTX/TXT.
     * Runs 100% offline by default via real extractive summarization, narration formatter, and ML Kit Translate.
     */
    suspend fun streamTextForSpeech(
        docTitle: String,
        format: VoiceDocFormat,
        rawText: String,
        mode: VoiceReadMode,
        language: VoiceLanguageOption,
        onSegmentStreamed: suspend (String) -> Unit
    ): Result<AiSpeechScript> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Dokumen tidak memiliki teks untuk dibaca."))
        }

        suspend fun runOffline(): Result<AiSpeechScript> = withContext(Dispatchers.IO) {
            runCatching {
                val transformed = applyOfflineSpeechTransform(trimmed, mode, language)
                val segs = chunkParagraphForTts(transformed, maxChunkChars = 340)
                require(segs.isNotEmpty()) { "Teks dokumen kosong." }
                segs.forEach { onSegmentStreamed(it) }
                val lang = language.bcp47 ?: isoToBcp47(OfflineAiCoreEngine.identifyLanguageCode(transformed))
                AiSpeechScript(lang, segs)
            }
        }

        if (AiRuntimeConfig.isOfflineFirst) {
            return runOffline()
        }

        val cappedText = if (trimmed.length > 22_000) {
            trimmed.take(22_000) + "\n[...sebagian teks dipotong agar proses AI tetap cepat...]"
        } else {
            trimmed
        }

        return withContext(Dispatchers.IO) {
            try {
                val prompt = buildFastStreamingTextPrompt(docTitle, format, cappedText, mode, language)
                val emittedSegments = mutableListOf<String>()
                val pendingBuffer = StringBuilder()

                suspend fun flushReadyChunks(forceAll: Boolean) {
                    val raw = pendingBuffer.toString()
                    if (raw.isBlank()) return
                    if (forceAll) {
                        pendingBuffer.clear()
                        chunkParagraphForTts(raw, maxChunkChars = 340).forEach { seg ->
                            emittedSegments.add(seg)
                            onSegmentStreamed(seg)
                        }
                        return
                    }
                    val splitIdx = findFastStreamBoundary(raw)
                    if (splitIdx > 0) {
                        val readyPart = raw.substring(0, splitIdx)
                        val remainder = raw.substring(splitIdx).trimStart()
                        pendingBuffer.clear()
                        pendingBuffer.append(remainder)
                        chunkParagraphForTts(readyPart, maxChunkChars = 340).forEach { seg ->
                            emittedSegments.add(seg)
                            onSegmentStreamed(seg)
                        }
                    }
                }

                AppCheckManager.runCloudAiWithRecovery(
                    primary = fastStreamModel,
                    fallback = fallbackStreamModel
                ) { model ->
                    model.generateContentStream(prompt).collect { chunk ->
                        val piece = chunk.text.orEmpty()
                        if (piece.isNotEmpty()) {
                            pendingBuffer.append(piece)
                            flushReadyChunks(forceAll = false)
                        }
                    }
                }
                flushReadyChunks(forceAll = true)

                if (emittedSegments.isEmpty()) {
                    return@withContext runOffline()
                }

                val detectedLang = language.bcp47
                    ?: detectLanguageCode(emittedSegments.take(4).joinToString(" "))
                Result.success(AiSpeechScript(detectedLang, emittedSegments))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cloud streaming text failed (${e.localizedMessage}); falling back to offline NLP.")
                runOffline()
            }
        }
    }

    suspend fun askAboutDocument(
        docTitle: String,
        format: VoiceDocFormat,
        question: String,
        rawText: String? = null,
        pageBitmap: Bitmap? = null,
        language: VoiceLanguageOption = VoiceLanguageOption.INDONESIAN
    ): Result<String> {
        val cleanQuestion = question.trim()
        if (cleanQuestion.isEmpty()) {
            return Result.failure(IllegalArgumentException("Ketik pertanyaan terlebih dahulu."))
        }

        suspend fun runOfflineQa(): Result<String> = withContext(Dispatchers.IO) {
            runCatching {
                val contextText = when {
                    !rawText.isNullOrBlank() -> rawText
                    pageBitmap != null -> OfflineAiCoreEngine.recognizeBitmapToPlainText(pageBitmap)
                    else -> ""
                }
                OfflineAiCoreEngine.answerQuestionFromTextOffline(docTitle, contextText, cleanQuestion)
            }
        }

        if (AiRuntimeConfig.isOfflineFirst) {
            return runOfflineQa()
        }

        return withContext(Dispatchers.IO) {
            try {
                val targetLang = if (language == VoiceLanguageOption.AUTO) {
                    "Bahasa Indonesia (atau ikuti bahasa pertanyaan pengguna)"
                } else {
                    language.aiLanguageName
                }
                val systemRules = """
                    Anda adalah asisten AI pembaca dokumen yang ramah, akurat, dan ringkas.
                    Jawab pertanyaan pengguna berdasarkan dokumen "$docTitle" (${format.displayName}).
                    Gunakan $targetLang.
                    Tulis jawaban dalam kalimat percakapan alami yang enak didengar saat dibacakan (TANPA simbol markdown *, #, **, atau daftar kode).
                    Maksimal 5 kalimat padat dan jelas.
                """.trimIndent()

                val response = if (pageBitmap != null) {
                    val prepared = downscaleForVision(pageBitmap, maxDimension = 1080)
                    try {
                        AppCheckManager.runCloudAiWithRecovery(
                            primary = fastStreamModel,
                            fallback = fallbackStreamModel
                        ) { model ->
                            model.generateContent(
                                content {
                                    image(prepared)
                                    text("$systemRules\n\nPertanyaan pengguna: $cleanQuestion")
                                }
                            )
                        }
                    } finally {
                        if (prepared !== pageBitmap && !prepared.isRecycled) {
                            prepared.recycle()
                        }
                    }
                } else {
                    val excerpt = rawText.orEmpty().trim().take(20_000)
                    AppCheckManager.runCloudAiWithRecovery(
                        primary = fastStreamModel,
                        fallback = fallbackStreamModel
                    ) { model ->
                        model.generateContent(
                            "$systemRules\n\nIsi Dokumen:\n$excerpt\n\nPertanyaan pengguna: $cleanQuestion"
                        )
                    }
                }
                val answer = cleanSpeechArtifacts(response.text.orEmpty())
                if (answer.isBlank()) runOfflineQa() else Result.success(answer)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cloud askAboutDocument failed (${e.localizedMessage}); falling back to offline BM25 Q&A.")
                runOfflineQa()
            }
        }
    }

    /**
     * Finds an early natural sentence/paragraph boundary while streaming so TTS begins
     * speaking the first sentence almost immediately without cutting mid-word.
     */
    private fun findFastStreamBoundary(text: String): Int {
        val nlIdx = text.indexOf('\n')
        if (nlIdx >= 25) return nlIdx + 1

        if (text.length >= 65) {
            for (i in 45 until text.length - 1) {
                val c = text[i]
                val next = text[i + 1]
                if ((c == '.' || c == '!' || c == '?' || c == '。' || c == '؟') &&
                    (next == ' ' || next == '\n')
                ) {
                    // Avoid splitting right after short abbreviations like "No." or "Dr." or numbers "1."
                    val prevChar = if (i > 0) text[i - 1] else ' '
                    if (c == '.' && prevChar.isDigit()) continue
                    return i + 1
                }
            }
        }
        if (text.length >= 300) {
            val lastSpace = text.lastIndexOf(' ', 280)
            if (lastSpace > 120) return lastSpace + 1
        }
        return -1
    }

    private fun buildFastStreamingVisionPrompt(
        contextLabel: String,
        mode: VoiceReadMode,
        language: VoiceLanguageOption
    ): String {
        val taskInstruction = when (mode) {
            VoiceReadMode.READ_DOCUMENT -> """
                Baca dan transkripsikan SEMUA tulisan yang terlihat pada gambar/foto ($contextLabel) ini dengan sangat jelas, teliti, dan berurutan dari atas ke bawah (termasuk tulisan cetak, tangkapan layar, struk, formulir, tabel, maupun tulisan tangan).
                Sambungkan kata yang terpotong tanda hubung di akhir baris, perbaiki salah potong spasi agar lancar saat dibacakan dengan suara, dan abaikan nomor halaman berulang.
                Jika hanya ada gambar/diagram tanpa tulisan, jelaskan isi gambar tersebut secara singkat dan jelas.
                Gunakan ${language.aiLanguageName}.
            """.trimIndent()
            VoiceReadMode.AI_NARRATION -> """
                Baca seluruh tulisan yang ada di gambar/foto ($contextLabel) ini, lalu sampaikan ulang sebagai narasi suara alami yang mengalir lancar dan nyaman didengar tanpa kehilangan informasi penting.
                Gunakan ${language.aiLanguageName}.
            """.trimIndent()
            VoiceReadMode.AI_SUMMARY -> """
                Baca seluruh tulisan yang ada di gambar/foto ($contextLabel) ini lalu buat ringkasan lisan yang padat, jelas, dan mudah dipahami.
                Gunakan ${language.aiLanguageName}.
            """.trimIndent()
            VoiceReadMode.AI_TRANSLATE -> {
                val translateTarget = if (language == VoiceLanguageOption.AUTO) {
                    "Bahasa Indonesia yang alami, akurat, dan enak didengar"
                } else {
                    language.aiLanguageName
                }
                """
                    Baca seluruh tulisan di gambar/foto ($contextLabel) ini lalu terjemahkan sepenuhnya ke dalam $translateTarget agar siap dibacakan dengan suara.
                """.trimIndent()
            }
        }
        return """
            $taskInstruction
            Aturan ketat output suara:
            - Langsung tulis teks bacaannya saja TANPA kalimat pembuka seperti "Berikut adalah teksnya:" atau komentar meta.
            - JANGAN gunakan simbol markdown (*, **, #, _, `, |, atau bullet simbol aneh).
            - Pisahkan paragraf dengan satu baris baru dan gunakan tanda baca titik/koma yang tepat agar intonasi pembaca suara terdengar lancar dan alami.
        """.trimIndent()
    }

    private fun buildFastStreamingTextPrompt(
        docTitle: String,
        format: VoiceDocFormat,
        text: String,
        mode: VoiceReadMode,
        language: VoiceLanguageOption
    ): String {
        val taskInstruction = when (mode) {
            VoiceReadMode.AI_NARRATION -> """
                Ubah isi ${format.displayName} berjudul "$docTitle" berikut menjadi naskah narasi suara yang alami, mengalir lancar, dan enak didengar seperti narator profesional.
                Pertahankan semua informasi penting dan perhalus poin-poin agar alami diucapkan.
                Gunakan ${language.aiLanguageName}.
            """.trimIndent()
            VoiceReadMode.AI_SUMMARY -> """
                Buat ringkasan lisan yang jelas, terstruktur, dan padat dari ${format.displayName} berjudul "$docTitle" berikut agar nyaman didengarkan.
                Gunakan ${language.aiLanguageName}.
            """.trimIndent()
            VoiceReadMode.AI_TRANSLATE -> {
                val translateTarget = if (language == VoiceLanguageOption.AUTO) {
                    "Bahasa Indonesia yang alami, tepat, dan enak didengar"
                } else {
                    language.aiLanguageName
                }
                """
                    Terjemahkan isi ${format.displayName} berjudul "$docTitle" berikut ke dalam $translateTarget agar siap dibacakan dengan suara.
                """.trimIndent()
            }
            VoiceReadMode.READ_DOCUMENT -> """
                Rapikan isi ${format.displayName} berjudul "$docTitle" berikut agar lancar dibacakan suara tanpa mengubah makna aslinya.
                Gunakan ${language.aiLanguageName}.
            """.trimIndent()
        }
        return """
            $taskInstruction
            Aturan ketat output suara:
            - Langsung mulai isi bacaan tanpa komentar pembuka/penutup.
            - JANGAN gunakan markdown (*, **, #, _, `, |).
            - Gunakan tanda baca titik dan koma yang baik serta pisahkan paragraf dengan baris baru.

            Isi dokumen:
            $text
        """.trimIndent()
    }

    private fun downscaleForVision(source: Bitmap, maxDimension: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxDimension && h <= maxDimension) return source
        val scale = maxDimension.toFloat() / maxOf(w, h).toFloat()
        val newW = (w * scale).toInt().coerceAtLeast(1)
        val newH = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }

    fun cleanSpeechArtifacts(raw: String): String {
        return raw
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("[*_`~#|]+"), "")
            .replace(Regex("^\\s*[-•▪◦]+\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("^\\s*-\\s*\\[[xX ]\\]\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    /**
     * Splits raw text safely into sentence-aligned TTS chunks under [maxChunkChars]
     * so long documents never exceed Android TTS input limits and highlight accurately.
     */
    fun chunkParagraphForTts(paragraph: String, maxChunkChars: Int = 360): List<String> {
        val clean = cleanSpeechArtifacts(paragraph).replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= maxChunkChars) return listOf(clean)

        val sentences = clean.split(Regex("(?<=[.!?。؟])\\s+"))
        val out = mutableListOf<String>()
        val current = StringBuilder()

        fun flush() {
            val s = current.toString().trim()
            if (s.isNotEmpty()) out.add(s)
            current.clear()
        }

        for (sentence in sentences) {
            val trimmed = sentence.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.length > maxChunkChars) {
                flush()
                var start = 0
                while (start < trimmed.length) {
                    val endLimit = (start + maxChunkChars).coerceAtMost(trimmed.length)
                    var splitAt = endLimit
                    if (endLimit < trimmed.length) {
                        val lastComma = trimmed.lastIndexOf(',', endLimit)
                        val lastSpace = trimmed.lastIndexOf(' ', endLimit)
                        splitAt = when {
                            lastComma > start + 110 -> lastComma + 1
                            lastSpace > start + 70 -> lastSpace
                            else -> endLimit
                        }
                    }
                    val piece = trimmed.substring(start, splitAt).trim()
                    if (piece.isNotEmpty()) out.add(piece)
                    start = splitAt
                }
            } else if (current.length + trimmed.length + 1 > maxChunkChars && current.isNotEmpty()) {
                flush()
                current.append(trimmed)
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(trimmed)
            }
        }
        flush()
        return out
    }

    fun buildDocxSegments(paragraphs: List<DocParagraph>): List<VoiceSegment> {
        val result = mutableListOf<VoiceSegment>()
        var nextId = 0
        paragraphs.forEachIndexed { paraIdx, para ->
            if (para.isHorizontalRule) return@forEachIndexed
            val chunks = chunkParagraphForTts(para.text, maxChunkChars = 360)
            chunks.forEach { chunk ->
                result.add(
                    VoiceSegment(
                        id = nextId++,
                        text = chunk,
                        sourceLabel = "Paragraf ${paraIdx + 1}",
                        sourceIndex = paraIdx
                    )
                )
            }
        }
        return result
    }

    fun buildPptxSegments(
        slides: List<SlideData>,
        startSlideIndex: Int = 0,
        includeSpeakerNotes: Boolean = true
    ): List<VoiceSegment> {
        val result = mutableListOf<VoiceSegment>()
        var nextId = 0
        val safeStart = startSlideIndex.coerceIn(0, (slides.size - 1).coerceAtLeast(0))
        for (slideIdx in safeStart until slides.size) {
            val slide = slides[slideIdx]
            val parts = mutableListOf<String>()
            val title = cleanSpeechArtifacts(slide.title)
            val body = cleanSpeechArtifacts(slide.body)
            val notes = if (includeSpeakerNotes) cleanSpeechArtifacts(slide.notes) else ""
            if (title.isNotBlank()) parts.add("Slide ${slideIdx + 1}. $title.")
            if (body.isNotBlank()) parts.add(body)
            if (notes.isNotBlank()) parts.add("Catatan pembicara: $notes")

            val combined = parts.joinToString("\n")
            val chunks = chunkParagraphForTts(combined, maxChunkChars = 340)
            chunks.forEach { chunk ->
                result.add(
                    VoiceSegment(
                        id = nextId++,
                        text = chunk,
                        sourceLabel = "Slide ${slideIdx + 1}",
                        sourceIndex = slideIdx
                    )
                )
            }
        }
        return result
    }

    fun buildPlainTextSegments(content: String): List<VoiceSegment> {
        val result = mutableListOf<VoiceSegment>()
        var nextId = 0
        val blocks = content.split(Regex("\\n\\s*\\n"))
        blocks.forEachIndexed { blockIdx, block ->
            val chunks = chunkParagraphForTts(block, maxChunkChars = 360)
            chunks.forEach { chunk ->
                result.add(
                    VoiceSegment(
                        id = nextId++,
                        text = chunk,
                        sourceLabel = "Bagian ${blockIdx + 1}",
                        sourceIndex = blockIdx
                    )
                )
            }
        }
        return result
    }

    fun detectLanguageCode(sample: String): String {
        val text = sample.take(1500)
        if (text.any { it in '\u0600'..'\u06FF' }) return "ar-SA"
        if (text.any { it in '\u3040'..'\u30FF' || it in '\u4E00'..'\u9FFF' }) return "ja-JP"

        val words = text.lowercase(Locale.ROOT)
            .split(Regex("[^a-z]+"))
            .filter { it.length >= 2 }
        if (words.isEmpty()) return "id-ID"

        val idMarkers = setOf(
            "yang", "dan", "di", "ke", "dari", "ini", "itu", "untuk", "dengan",
            "tidak", "adalah", "pada", "dalam", "akan", "atau", "juga", "dapat",
            "oleh", "sebagai", "tersebut", "karena", "kita", "kami", "anda", "saya",
            "sudah", "belum", "harus", "bisa", "semua", "halaman", "dokumen", "catatan"
        )
        val enMarkers = setOf(
            "the", "and", "of", "to", "in", "is", "for", "that", "with", "this",
            "are", "from", "was", "were", "have", "has", "not", "you", "your",
            "will", "can", "all", "about", "which", "their", "there", "been", "document"
        )

        var idHits = 0
        var enHits = 0
        for (w in words) {
            if (w in idMarkers) idHits++
            if (w in enMarkers) enHits++
        }
        return if (enHits > idHits + 2) "en-US" else "id-ID"
    }

    private fun formatFriendlyAiError(e: Exception): String {
        val raw = e.localizedMessage.orEmpty()
        return when {
            AppCheckManager.isAppCheckTokenError(e) ->
                "Verifikasi keamanan Firebase App Check belum aktif. Pastikan koneksi internet & jam perangkat otomatis aktif, lalu coba lagi."
            raw.contains("unable to resolve host", ignoreCase = true) ||
                raw.contains("network", ignoreCase = true) ||
                raw.contains("timeout", ignoreCase = true) ->
                "Tidak dapat terhubung ke layanan AI. Periksa koneksi internet Anda."
            raw.contains("quota", ignoreCase = true) || raw.contains("429", ignoreCase = true) ->
                "Kuota layanan AI sedang penuh. Tunggu sebentar lalu coba lagi."
            raw.isNotBlank() -> "Gagal memproses AI: $raw"
            else -> "Terjadi kendala saat menghubungi AI pembaca dokumen."
        }
    }
}
