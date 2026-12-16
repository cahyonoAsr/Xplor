package com.example.data

import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.compose.runtime.Immutable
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val VOICE_TRANSLATOR_TAG = "AiVoiceTranslator"
private const val VOICE_TRANSLATOR_TIMEOUT_MS = 60_000L
private const val MAX_INLINE_AUDIO_BYTES = 18 * 1024 * 1024L // Safe under 20MB inline limit

enum class VoiceTargetLanguage(
    val code: String,
    val label: String,
    val bcp47: String,
    val aiName: String
) {
    INDONESIAN("id", "Indonesia", "id-ID", "Bahasa Indonesia yang alami, jelas, dan rapi"),
    ENGLISH("en", "Inggris (English)", "en-US", "natural, clear English"),
    ARABIC("ar", "Arab (العربية)", "ar-SA", "clear Modern Standard Arabic"),
    JAPANESE("ja", "Jepang (日本語)", "ja-JP", "natural Japanese"),
    KOREAN("ko", "Korea (한국어)", "ko-KR", "natural Korean"),
    MANDARIN("zh", "Mandarin (中文)", "zh-CN", "Simplified Chinese (Mandarin)"),
    MALAY("ms", "Melayu", "ms-MY", "Bahasa Melayu yang alami"),
    JAVANESE("jv", "Jawa", "jv-ID", "Bahasa Jawa yang sopan dan alami"),
    SUNDANESE("su", "Sunda", "su-ID", "Bahasa Sunda yang sopan dan alami"),
    FRENCH("fr", "Prancis", "fr-FR", "natural French"),
    GERMAN("de", "Jerman", "de-DE", "natural German"),
    SPANISH("es", "Spanyol", "es-ES", "natural Spanish"),
    RUSSIAN("ru", "Rusia", "ru-RU", "natural Russian"),
    HINDI("hi", "Hindi", "hi-IN", "natural Hindi"),
    THAI("th", "Thailand", "th-TH", "natural Thai"),
    VIETNAMESE("vi", "Vietnam", "vi-VN", "natural Vietnamese"),
    TURKISH("tr", "Turki", "tr-TR", "natural Turkish"),
    PORTUGUESE("pt", "Portugis", "pt-BR", "natural Portuguese")
}

@Immutable
data class VoiceTranslationResult(
    val detectedSourceLanguage: String,
    val targetLanguageLabel: String,
    val originalTranscript: String,
    val translatedText: String,
    val keySummary: String
)

/**
 * Reliable Android MediaRecorder wrapper saving crisp AAC M4A voice recordings
 * with pause/resume support and live amplitude metering for waveform visualization.
 */
class VoiceAudioRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var currentOutputFile: File? = null
    private var active = false
    private var paused = false

    val isRecording: Boolean get() = active
    val isPaused: Boolean get() = paused
    val outputFile: File? get() = currentOutputFile

    fun start(destFile: File): Result<File> = runCatching {
        stopAndReleaseInternal()
        destFile.parentFile?.mkdirs()
        if (destFile.exists()) destFile.delete()

        val mr = createConfiguredRecorder(destFile, MediaRecorder.AudioSource.VOICE_RECOGNITION)
            ?: createConfiguredRecorder(destFile, MediaRecorder.AudioSource.MIC)
            ?: error("Mikrofon tidak tersedia atau sedang dipakai aplikasi lain.")

        recorder = mr
        currentOutputFile = destFile
        active = true
        paused = false
        destFile
    }

    private fun createConfiguredRecorder(destFile: File, audioSource: Int): MediaRecorder? {
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        return try {
            mr.setAudioSource(audioSource)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(44_100)
            mr.setAudioEncodingBitRate(96_000)
            mr.setAudioChannels(1)
            mr.setOutputFile(destFile.absolutePath)
            mr.prepare()
            mr.start()
            mr
        } catch (e: Exception) {
            Log.w(VOICE_TRANSLATOR_TAG, "AudioSource $audioSource failed: ${e.message}")
            runCatching { mr.reset() }
            runCatching { mr.release() }
            null
        }
    }

    fun pause(): Boolean {
        if (!active || paused) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                recorder?.pause()
                paused = true
                true
            }.getOrDefault(false)
        } else {
            false
        }
    }

    fun resume(): Boolean {
        if (!active || !paused) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                recorder?.resume()
                paused = false
                true
            }.getOrDefault(false)
        } else {
            false
        }
    }

    fun readAmplitudeNormalized(): Float {
        if (!active || paused) return 0f
        val raw = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
        // Map typical voice amplitude (300..22000) smoothly into 0.08..1.0
        return (raw.toFloat() / 18_000f).coerceIn(0.05f, 1f)
    }

    fun stop(): Result<File> = runCatching {
        val out = currentOutputFile ?: error("Tidak ada rekaman aktif.")
        val mr = recorder
        active = false
        paused = false
        recorder = null
        try {
            mr?.stop()
        } catch (e: Exception) {
            Log.w(VOICE_TRANSLATOR_TAG, "MediaRecorder.stop warning: ${e.message}")
        } finally {
            runCatching { mr?.reset() }
            runCatching { mr?.release() }
        }
        require(out.exists() && out.length() > 256L) {
            "Rekaman suara terlalu singkat atau kosong. Silakan rekam minimal 1 detik."
        }
        out
    }

    fun cancelAndDelete() {
        val out = currentOutputFile
        stopAndReleaseInternal()
        if (out != null && out.exists()) {
            runCatching { out.delete() }
        }
        currentOutputFile = null
    }

    fun release() {
        stopAndReleaseInternal()
    }

    private fun stopAndReleaseInternal() {
        val mr = recorder
        recorder = null
        active = false
        paused = false
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.reset() }
            runCatching { mr.release() }
        }
    }
}

/**
 * 100% On-Device / Offline-Preferred Live Speech-to-Text wrapper built on Android's native
 * SpeechRecognizer with EXTRA_PREFER_OFFLINE = true and continuous utterance stitching.
 * Runs all SpeechRecognizer API calls safely on the Main Looper.
 */
class OfflineLiveSpeechTranscriber(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var active = false
    private var accumulatedText = StringBuilder()

    val isListening: Boolean get() = active

    fun isAvailable(): Boolean = runCatching {
        SpeechRecognizer.isRecognitionAvailable(context)
    }.getOrDefault(false)

    fun start(
        sourceBcp47: String,
        onPartialOrFinalText: (fullText: String, isFinal: Boolean) -> Unit,
        onRmsNormalized: (Float) -> Unit,
        onFinished: (finalText: String) -> Unit,
        onError: (String) -> Unit
    ) {
        mainHandler.post {
            stopInternal(notifyFinish = false)
            if (!isAvailable()) {
                onError("Layanan pengenalan suara offline belum aktif di perangkat ini. Gunakan tombol Rekam Suara atau aktifkan Google Speech Services.")
                return@post
            }
            accumulatedText = StringBuilder()
            active = true

            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            speechRecognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f)
                    onRmsNormalized(norm)
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        val combined = buildCombined(partial)
                        onPartialOrFinalText(combined, false)
                    }
                }

                override fun onResults(results: Bundle?) {
                    val best = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (best.isNotEmpty()) {
                        if (accumulatedText.isNotEmpty()) accumulatedText.append(" ")
                        accumulatedText.append(best)
                    }
                    val finalStr = accumulatedText.toString().trim()
                    active = false
                    cleanupRecognizer()
                    onPartialOrFinalText(finalStr, true)
                    onFinished(finalStr)
                }

                override fun onError(error: Int) {
                    val currentText = accumulatedText.toString().trim()
                    active = false
                    cleanupRecognizer()
                    if (currentText.isNotBlank() && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        onFinished(currentText)
                        return
                    }
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Gagal membaca input audio mikrofon."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Izin mikrofon belum diberikan."
                        SpeechRecognizer.ERROR_NO_MATCH -> "Ucapan belum terdeteksi jelas. Coba bicara lebih dekat ke mikrofon."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Tidak ada suara yang masuk. Coba ulangi dikte."
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Paket suara offline bahasa ini belum terpasang di HP. Unduh paket suara offline di Setelan HP (Google Speech) atau aktifkan internet."
                        else -> "Pengenalan suara berhenti (kode $error). Coba ulangi."
                    }
                    onError(msg)
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, sourceBcp47)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, sourceBcp47)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            runCatching {
                sr.startListening(intent)
            }.onFailure { err ->
                active = false
                cleanupRecognizer()
                onError("Gagal memulai dikte offline: ${err.localizedMessage ?: "perangkat tidak mendukung"}")
            }
        }
    }

    fun stopAndFinalize(onFinalized: (String) -> Unit) {
        mainHandler.post {
            val sr = speechRecognizer
            if (active && sr != null) {
                runCatching { sr.stopListening() }
                // Fallback finalize if engine doesn't fire onResults promptly
                mainHandler.postDelayed({
                    if (active) {
                        val txt = accumulatedText.toString().trim()
                        active = false
                        cleanupRecognizer()
                        onFinalized(txt)
                    }
                }, 700L)
            } else {
                val txt = accumulatedText.toString().trim()
                stopInternal(notifyFinish = false)
                onFinalized(txt)
            }
        }
    }

    fun release() {
        mainHandler.post {
            stopInternal(notifyFinish = false)
        }
    }

    private fun buildCombined(partial: String): String {
        val base = accumulatedText.toString().trim()
        return if (base.isEmpty()) partial else "$base $partial"
    }

    private fun stopInternal(notifyFinish: Boolean) {
        active = false
        cleanupRecognizer()
        if (!notifyFinish) accumulatedText = StringBuilder()
    }

    private fun cleanupRecognizer() {
        val sr = speechRecognizer
        speechRecognizer = null
        if (sr != null) {
            runCatching { sr.cancel() }
            runCatching { sr.destroy() }
        }
    }
}

/**
 * Gemini multimodal audio transcription & instant multi-language translation engine
 * built on Firebase AI Logic (gemini-4-hydrogen / gemini-3.5-flash-lite) with structured JSON schema output.
 */
object AiVoiceTranslatorEngine {

    private val translationSchema = Schema.obj(
        properties = mapOf(
            "detectedSourceLanguage" to Schema.string(description = "Detected spoken language name in Indonesian"),
            "originalTranscript" to Schema.string(description = "Accurate verbatim transcription of the spoken audio"),
            "translatedText" to Schema.string(description = "Clean, natural translation into the requested target language"),
            "keySummary" to Schema.string(description = "1-sentence concise summary in Indonesian")
        )
    )

    private fun translationConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = translationSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = translationConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = translationConfig(ThinkingLevel.MINIMAL)
        )
    }

    fun detectAudioMimeType(file: File): String {
        return when (file.extension.lowercase(Locale.ROOT)) {
            "m4a", "mp4", "aac" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "ogg", "oga", "opus" -> "audio/ogg"
            "flac" -> "audio/flac"
            "webm" -> "audio/webm"
            "3gp", "amr" -> "audio/3gpp"
            else -> "audio/mp4"
        }
    }

    suspend fun transcribeAndTranslateAudio(
        audioFile: File,
        targetLanguage: VoiceTargetLanguage,
        customLanguageName: String = ""
    ): Result<VoiceTranslationResult> = withContext(Dispatchers.IO) {
        try {
            require(audioFile.exists() && audioFile.length() > 0L) {
                "File rekaman audio tidak ditemukan atau kosong."
            }
            require(audioFile.length() <= MAX_INLINE_AUDIO_BYTES) {
                "Ukuran audio melebihi batas 18 MB untuk transkripsi langsung."
            }

            val audioBytes = audioFile.readBytes()
            val mimeType = detectAudioMimeType(audioFile)
            val effectiveTargetLabel = customLanguageName.trim().ifBlank { targetLanguage.label }
            val effectiveTargetAiName = customLanguageName.trim().ifBlank { targetLanguage.aiName }

            val prompt = content {
                text(
                    """
                    Dengarkan rekaman audio ini dengan sangat teliti.
                    Tugas Anda:
                    1. Deteksi bahasa asli yang diucapkan pada audio (tulis nama bahasanya dalam Bahasa Indonesia, misalnya "Bahasa Inggris", "Bahasa Indonesia", "Bahasa Jepang", dll.).
                    2. Buat transkrip teks lengkap dan akurat (originalTranscript) sesuai ucapan asli pada audio dengan tanda baca yang rapi. Jika audio hanya hening/noise tanpa ucapan jelas, jelaskan singkat bahwa tidak ada suara ucapan yang terdeteksi.
                    3. Terjemahkan seluruh isi transkrip tersebut secara langsung, natural, dan akurat ke dalam bahasa tujuan: $effectiveTargetAiName (translatedText).
                       Jika bahasa asli sudah sama dengan bahasa tujuan, tetap rapikan teks hasil transkrip dengan ejaan dan tanda baca sempurna di field translatedText.
                    4. Buat ringkasan 1 kalimat singkat dalam Bahasa Indonesia di field keySummary.
                    """.trimIndent()
                )
                inlineData(bytes = audioBytes, mimeType = mimeType)
            }

            val rawJson = AppCheckManager.runCloudAiWithRecovery(
                primary = primaryModel,
                fallback = fallbackModel
            ) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("AI tidak mengembalikan respons transkripsi.")

            val json = JSONObject(rawJson)
            Result.success(
                VoiceTranslationResult(
                    detectedSourceLanguage = json.optString("detectedSourceLanguage", "Otomatis").trim(),
                    targetLanguageLabel = effectiveTargetLabel,
                    originalTranscript = json.optString("originalTranscript", "").trim(),
                    translatedText = json.optString("translatedText", "").trim(),
                    keySummary = json.optString("keySummary", "").trim()
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(VOICE_TRANSLATOR_TAG, "Audio transcription/translation timed out", e)
            Result.failure(Exception("Waktu pemrosesan AI habis (60 detik). Coba rekam audio lebih singkat atau ulangi."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(VOICE_TRANSLATOR_TAG, "transcribeAndTranslateAudio failed", e)
            val msg = e.localizedMessage ?: e.message.orEmpty()
            val friendly = if (AppCheckManager.isAppCheckTokenError(e) ||
                msg.contains("Unable to resolve host", ignoreCase = true) ||
                msg.contains("network", ignoreCase = true)
            ) {
                "Verifikasi Cloud Gemini belum aktif di perangkat ini (pastikan koneksi internet & jam perangkat otomatis aktif). Untuk mode 100% OFFLINE tanpa token cloud, gunakan tombol 'Dikte Langsung Offline' — ucapan langsung berubah jadi teks & diterjemahkan offline!"
            } else {
                msg.ifBlank { "Gagal mentranskrip audio. Coba gunakan 'Dikte Langsung Offline'." }
            }
            Result.failure(Exception(friendly))
        }
    }

    /**
     * Ultra-fast re-translation of an already transcribed speech text into any other target language.
     * - Offline-First (default): translates on-device via Google ML Kit Neural Translation (zero internet once pack is cached!).
     * - Cloud mode: uses Gemini 3.8 Flash and automatically falls back to ML Kit Offline if cloud fails.
     */
    suspend fun retranslateTranscript(
        originalTranscript: String,
        detectedSourceLanguage: String,
        targetLanguage: VoiceTargetLanguage,
        customLanguageName: String = ""
    ): Result<VoiceTranslationResult> = withContext(Dispatchers.IO) {
        val cleanText = originalTranscript.trim()
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Transkrip asli masih kosong."))
        }
        val effectiveTargetLabel = customLanguageName.trim().ifBlank { targetLanguage.label }
        val effectiveTargetCode = customLanguageName.trim().ifBlank { targetLanguage.code }

        suspend fun runOfflineTranslate(): Result<VoiceTranslationResult> {
            val res = OfflineAiCoreEngine.translateTextOffline(cleanText, effectiveTargetCode)
            return res.map { (srcIso, translated) ->
                val srcLabel = detectedSourceLanguage.takeIf { it.isNotBlank() && it != "Otomatis" }
                    ?: OfflineAiCoreEngine.isoToIndonesianLanguageName(srcIso)
                val summary = OfflineAiCoreEngine.summarizeOffline(translated, maxSentences = 1)
                VoiceTranslationResult(
                    detectedSourceLanguage = srcLabel,
                    targetLanguageLabel = effectiveTargetLabel,
                    originalTranscript = cleanText,
                    translatedText = translated,
                    keySummary = summary
                )
            }
        }

        if (AiRuntimeConfig.isOfflineFirst) {
            val offline = runOfflineTranslate()
            if (offline.isSuccess) return@withContext offline
            // If language pack isn't supported offline (e.g. regional language), try Gemini Cloud seamlessly
            Log.w(VOICE_TRANSLATOR_TAG, "Offline translate unavailable for '$effectiveTargetCode', trying Gemini Cloud...")
        }

        try {
            val effectiveTargetAiName = customLanguageName.trim().ifBlank { targetLanguage.aiName }

            val prompt = """
                Terjemahkan teks hasil rekaman suara berikut secara akurat, alami, dan dengan tanda baca rapi ke dalam: $effectiveTargetAiName.
                Pertahankan makna, nada bicara, dan rincian angka/nama dengan tepat.

                Bahasa sumber: $detectedSourceLanguage
                Teks asli:
                $cleanText

                Isi JSON sesuai skema:
                - detectedSourceLanguage: "$detectedSourceLanguage"
                - originalTranscript: pertahankan teks asli persis
                - translatedText: hasil terjemahan lengkap ke $effectiveTargetAiName
                - keySummary: ringkasan 1 kalimat singkat dalam Bahasa Indonesia
            """.trimIndent()

            val rawJson = AppCheckManager.runCloudAiWithRecovery(
                primary = primaryModel,
                fallback = fallbackModel
            ) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("AI tidak mengembalikan hasil terjemahan.")
            val json = JSONObject(rawJson)
            Result.success(
                VoiceTranslationResult(
                    detectedSourceLanguage = json.optString("detectedSourceLanguage", detectedSourceLanguage).trim(),
                    targetLanguageLabel = effectiveTargetLabel,
                    originalTranscript = cleanText,
                    translatedText = json.optString("translatedText", "").trim(),
                    keySummary = json.optString("keySummary", "").trim()
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.w(VOICE_TRANSLATOR_TAG, "Cloud retranslation timed out; falling back offline", e)
            runOfflineTranslate()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(VOICE_TRANSLATOR_TAG, "Cloud retranslateTranscript failed; falling back offline", e)
            runOfflineTranslate().recoverCatching { offlineErr ->
                throw IllegalStateException("${offlineErr.message}\n(Cloud: ${e.localizedMessage ?: "tidak tersedia"})")
            }
        }
    }

    /**
     * Saves the translated text (and optionally original transcript) as a real .TXT or .DOCX document
     * inside the target folder.
     */
    suspend fun exportTranslationToDocument(
        destDir: File,
        baseName: String,
        sourceLanguage: String,
        targetLanguageLabel: String,
        originalTranscript: String,
        translatedText: String,
        includeOriginal: Boolean,
        asDocx: Boolean
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            destDir.mkdirs()
            val cleanLang = AiSpreadsheetAndTableEngine.sanitizeFileSegment(targetLanguageLabel)
                .ifBlank { "Terjemahan" }
            val cleanBase = AiSpreadsheetAndTableEngine.sanitizeFileSegment(baseName)
                .ifBlank { "Rekaman_Suara" }
            val ext = if (asDocx) "docx" else "txt"
            val outFile = AiSpreadsheetAndTableEngine.uniqueFile(destDir, "${cleanBase}_${cleanLang}", ext)
            val timestamp = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("id", "ID")).format(Date())

            if (asDocx) {
                var idSeq = 1L
                val paragraphs = mutableListOf<DocParagraph>()
                paragraphs.add(
                    DocParagraph(
                        id = idSeq++,
                        text = "Transkrip & Terjemahan Suara AI",
                        bold = true,
                        headingLevel = 1,
                        textColorHex = "1565C0"
                    )
                )
                paragraphs.add(
                    DocParagraph(
                        id = idSeq++,
                        text = "Dibuat: $timestamp · Bahasa Asal: $sourceLanguage → Tujuan: $targetLanguageLabel",
                        italic = true,
                        fontSizeSp = 12
                    )
                )
                paragraphs.add(DocParagraph(id = idSeq++, isHorizontalRule = true))
                paragraphs.add(
                    DocParagraph(
                        id = idSeq++,
                        text = "Hasil Terjemahan ($targetLanguageLabel)",
                        bold = true,
                        headingLevel = 2,
                        textColorHex = "1B5E20"
                    )
                )
                translatedText.lines().filter { it.isNotBlank() }.ifEmpty { listOf(translatedText) }.forEach { line ->
                    paragraphs.add(DocParagraph(id = idSeq++, text = line))
                }
                if (includeOriginal && originalTranscript.isNotBlank()) {
                    paragraphs.add(DocParagraph(id = idSeq++, isHorizontalRule = true))
                    paragraphs.add(
                        DocParagraph(
                            id = idSeq++,
                            text = "Transkrip Suara Asli ($sourceLanguage)",
                            bold = true,
                            headingLevel = 2
                        )
                    )
                    originalTranscript.lines().filter { it.isNotBlank() }.ifEmpty { listOf(originalTranscript) }.forEach { line ->
                        paragraphs.add(DocParagraph(id = idSeq++, text = line))
                    }
                }
                OfficeDocumentEngine.writeRichDocx(outFile, paragraphs).getOrThrow()
            } else {
                val txtContent = buildString {
                    if (includeOriginal && originalTranscript.isNotBlank()) {
                        append("=== TERJEMAHAN ($targetLanguageLabel) ===\n")
                        append(translatedText.trim()).append("\n\n")
                        append("=== TRANSKRIP ASLI ($sourceLanguage) ===\n")
                        append(originalTranscript.trim()).append("\n")
                    } else {
                        append(translatedText.trim()).append("\n")
                    }
                }
                outFile.writeText(txtContent)
            }
            outFile
        }
    }
}
