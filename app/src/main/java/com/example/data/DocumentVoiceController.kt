package com.example.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private const val TTS_TAG = "DocVoiceController"

data class VoiceReaderUiState(
    val isActive: Boolean = false,
    val isSheetExpanded: Boolean = false,
    val docTitle: String = "",
    val format: VoiceDocFormat = VoiceDocFormat.TXT,
    val mode: VoiceReadMode = VoiceReadMode.READ_DOCUMENT,
    val language: VoiceLanguageOption = VoiceLanguageOption.AUTO,
    val activeLocaleTag: String = "id-ID",
    val speechRate: Float = 1.0f,
    val pitch: Float = 1.0f,
    val segments: List<VoiceSegment> = emptyList(),
    val currentSegmentIndex: Int = 0,
    val spokenWordStart: Int = -1,
    val spokenWordEnd: Int = -1,
    val isPreparingAi: Boolean = false,
    val isStreamingMore: Boolean = false,
    val preparingMessage: String = "",
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val isCompleted: Boolean = false,
    val ttsReady: Boolean = false,
    val ttsUnavailableReason: String? = null,
    val needsVoiceDataDownload: Boolean = false,
    val availableVoices: List<AvailableVoiceOption> = emptyList(),
    val selectedVoiceName: String? = null,
    val autoAdvancePage: Boolean = true,
    val includeSpeakerNotes: Boolean = true,
    val scanEmbeddedPhotos: Boolean = true,
    val detectedPhotoCount: Int = 0,
    val sleepTimerMinutes: Int = 0,
    val sleepRemainingSeconds: Int = 0,
    val isAskingAi: Boolean = false,
    val aiQaQuestion: String = "",
    val aiQaAnswer: String? = null,
    val errorMessage: String? = null,
    val currentPageLabel: String = ""
) {
    val currentSegment: VoiceSegment?
        get() = segments.getOrNull(currentSegmentIndex)

    val progressFraction: Float
        get() = if (segments.isEmpty()) 0f
        else ((currentSegmentIndex + 1).toFloat() / segments.size.toFloat()).coerceIn(0f, 1f)
}

/**
 * Source adapter supplied by each document/photo viewer (PDF, DOCX, PPTX, TXT, Photo)
 * so one rock-solid voice controller handles text, scanned PDFs, embedded photos, and raw photo files.
 */
interface DocumentVoiceSource {
    val filePath: String
    val fileName: String
    val format: VoiceDocFormat
    fun getCurrentPageOrIndex(): Int = 0
    fun getTotalPages(): Int = 1
    fun getPlainTextForAi(includeNotes: Boolean): String = ""
    fun buildDirectSegments(startIndex: Int, includeNotes: Boolean): List<VoiceSegment> = emptyList()
    suspend fun renderVisualPageBitmap(pageIndex: Int): Bitmap? = null
    suspend fun extractEmbeddedVisuals(): List<ExtractedVisualItem> = emptyList()
    fun onHighlightSourceIndex(sourceIndex: Int) {}
    fun onTurnToPage(pageIndex: Int) {}
}

/**
 * Orchestrates ultra-fast streaming Firebase AI Vision OCR + Text AI + Android TextToSpeech synthesis,
 * AudioFocus, hardware media volume, live word/segment tracking, embedded photo OCR (DOCX/PPTX/TXT),
 * PDF/Photo page pre-fetching, auto page/slide advance, sleep timer, and Voice Q&A.
 */
class DocumentVoiceController(
    context: Context,
    private val scope: CoroutineScope,
    private val sourceProvider: () -> DocumentVoiceSource
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _state = MutableStateFlow(
        VoiceReaderUiState(
            docTitle = sourceProvider().fileName,
            format = sourceProvider().format
        )
    )
    val state: StateFlow<VoiceReaderUiState> = _state.asStateFlow()

    private var tts: TextToSpeech? = null
    private var allVoices: List<Voice> = emptyList()
    private var ttsInitComplete = false
    private var pendingSpeakAfterInit: (() -> Unit)? = null
    private var activeUtteranceId: String = ""
    private var utteranceCounter: Long = 0L
    private var speakingQaAnswer = false
    private var activeVisualPageIndex: Int = 0
    private var waitingForStreamedSegment = false

    private var prepareJob: Job? = null
    private var prefetchJob: Job? = null
    private var askJob: Job? = null
    private var sleepTimerJob: Job? = null

    private var focusRequest: AudioFocusRequest? = null
    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                scope.launch(Dispatchers.Main.immediate) {
                    if (_state.value.isPlaying) pause()
                }
            }
        }
    }

    init {
        initTtsEngine()
    }

    private fun initTtsEngine() {
        try {
            tts = TextToSpeech(appContext) { status ->
                scope.launch(Dispatchers.Main.immediate) {
                    if (status == TextToSpeech.SUCCESS) {
                        ttsInitComplete = true
                        configureAudioAttributes()
                        installUtteranceListener()
                        refreshVoices()
                        applyLocaleAndVoice(_state.value.activeLocaleTag, _state.value.selectedVoiceName)
                        _state.update {
                            it.copy(
                                ttsReady = true,
                                ttsUnavailableReason = null
                            )
                        }
                        pendingSpeakAfterInit?.let { action ->
                            pendingSpeakAfterInit = null
                            action()
                        }
                    } else {
                        ttsInitComplete = false
                        Log.e(TTS_TAG, "TextToSpeech init failed with status=$status")
                        _state.update {
                            it.copy(
                                ttsReady = false,
                                isPlaying = false,
                                ttsUnavailableReason = "Mesin suara (TTS) perangkat tidak tersedia atau belum aktif. Ketuk tombol di bawah untuk mengunduh/mengaktifkan Google TTS.",
                                needsVoiceDataDownload = true
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TTS_TAG, "TextToSpeech construction failed", e)
            _state.update {
                it.copy(
                    ttsReady = false,
                    ttsUnavailableReason = "Gagal menyiapkan mesin suara: ${e.localizedMessage ?: "Kesalahan sistem"}",
                    needsVoiceDataDownload = true
                )
            }
        }
    }

    private fun configureAudioAttributes() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        runCatching { tts?.setAudioAttributes(attrs) }
    }

    private fun installUtteranceListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId != activeUtteranceId) return
                scope.launch(Dispatchers.Main.immediate) {
                    val seg = _state.value.currentSegment
                    if (!speakingQaAnswer && seg != null && seg.sourceIndex >= 0) {
                        sourceProvider().onHighlightSourceIndex(seg.sourceIndex)
                    }
                    _state.update {
                        it.copy(
                            isPlaying = true,
                            isPaused = false,
                            isCompleted = false,
                            errorMessage = null
                        )
                    }
                }
            }

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                if (utteranceId != activeUtteranceId || speakingQaAnswer) return
                scope.launch(Dispatchers.Main.immediate) {
                    _state.update { it.copy(spokenWordStart = start, spokenWordEnd = end) }
                }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId != activeUtteranceId) return
                scope.launch(Dispatchers.Main.immediate) {
                    handleUtteranceCompleted()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId != activeUtteranceId) return
                scope.launch(Dispatchers.Main.immediate) {
                    Log.e(TTS_TAG, "TTS error on utterance=$utteranceId")
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            isPaused = true,
                            errorMessage = "Suara terhenti saat membacakan segmen ini. Coba ganti suara atau tekan Putar lagi."
                        )
                    }
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId != activeUtteranceId) return
                scope.launch(Dispatchers.Main.immediate) {
                    Log.e(TTS_TAG, "TTS errorCode=$errorCode on utterance=$utteranceId")
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            isPaused = true,
                            errorMessage = "Kendala sintesis suara (kode $errorCode). Pastikan bahasa suara tersedia di perangkat."
                        )
                    }
                }
            }
        })
    }

    private fun refreshVoices() {
        val engine = tts ?: return
        val voices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        allVoices = voices
        updateFilteredVoiceList(_state.value.activeLocaleTag)
    }

    private fun updateFilteredVoiceList(localeTag: String) {
        val targetLang = localeTag.substringBefore('-').lowercase(Locale.ROOT)
        val matching = allVoices
            .filter { voice ->
                val vLang = voice.locale?.language?.lowercase(Locale.ROOT).orEmpty()
                if (targetLang == "id" || targetLang == "in") {
                    vLang == "id" || vLang == "in"
                } else {
                    vLang == targetLang
                }
            }
            .sortedWith(
                compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                    .thenByDescending { it.quality }
                    .thenBy { it.latency }
            )
            .take(10)

        val displayList = matching.mapIndexed { idx, v ->
            val tag = v.locale?.toLanguageTag().orEmpty()
            val qualityTag = if (v.quality >= Voice.QUALITY_HIGH) "HD" else "Standar"
            val netTag = if (v.isNetworkConnectionRequired) "Online" else "Offline"
            AvailableVoiceOption(
                name = v.name,
                displayLabel = "Suara ${idx + 1} · $qualityTag ($netTag)",
                localeTag = tag,
                isHighQuality = v.quality >= Voice.QUALITY_HIGH
            )
        }

        val currentSel = _state.value.selectedVoiceName
        val validSelection = if (currentSel != null && displayList.any { it.name == currentSel }) {
            currentSel
        } else {
            displayList.firstOrNull()?.name
        }

        _state.update {
            it.copy(
                availableVoices = displayList,
                selectedVoiceName = validSelection
            )
        }
    }

    private fun applyLocaleAndVoice(localeTag: String, preferredVoiceName: String?) {
        val engine = tts ?: return
        val localeCandidates = buildLocaleCandidates(localeTag)
        var applied = false
        var missingData = false

        for (loc in localeCandidates) {
            val res = runCatching { engine.setLanguage(loc) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (res == TextToSpeech.LANG_AVAILABLE ||
                res == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
                res == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
            ) {
                applied = true
                break
            } else if (res == TextToSpeech.LANG_MISSING_DATA) {
                missingData = true
            }
        }

        if (!applied) {
            val fallbackRes = runCatching { engine.setLanguage(Locale.getDefault()) }
                .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (fallbackRes < TextToSpeech.LANG_AVAILABLE) {
                runCatching { engine.setLanguage(Locale.US) }
            }
        }

        if (preferredVoiceName != null) {
            allVoices.firstOrNull { it.name == preferredVoiceName }?.let { chosen ->
                runCatching { engine.voice = chosen }
            }
        } else {
            val langPrefix = localeTag.substringBefore('-').lowercase(Locale.ROOT)
            val bestVoice = allVoices
                .filter { v ->
                    val vl = v.locale?.language?.lowercase(Locale.ROOT).orEmpty()
                    if (langPrefix == "id" || langPrefix == "in") vl == "id" || vl == "in"
                    else vl == langPrefix
                }
                .sortedWith(
                    compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                        .thenByDescending { it.quality }
                )
                .firstOrNull()
            if (bestVoice != null) {
                runCatching { engine.voice = bestVoice }
            }
        }

        engine.setSpeechRate(_state.value.speechRate)
        engine.setPitch(_state.value.pitch)
        _state.update { it.copy(needsVoiceDataDownload = missingData && !applied) }
    }

    private fun buildLocaleCandidates(localeTag: String): List<Locale> {
        val lower = localeTag.lowercase(Locale.ROOT)
        return when {
            lower.startsWith("id") || lower.startsWith("in") -> listOf(
                Locale.forLanguageTag("id-ID"),
                Locale("in", "ID"),
                Locale("id"),
                Locale("in")
            )
            lower.startsWith("en") -> listOf(Locale.US, Locale.UK, Locale.ENGLISH)
            lower.startsWith("ja") -> listOf(Locale.JAPAN, Locale.JAPANESE)
            lower.startsWith("ar") -> listOf(Locale.forLanguageTag("ar-SA"), Locale("ar"))
            else -> listOf(Locale.forLanguageTag(localeTag), Locale.getDefault())
        }
    }

    fun openAndStart(expandSheet: Boolean = false) {
        val src = sourceProvider()
        _state.update {
            it.copy(
                isActive = true,
                isSheetExpanded = expandSheet,
                docTitle = src.fileName,
                format = src.format,
                errorMessage = null
            )
        }
        if (!_state.value.isPlaying && !_state.value.isPreparingAi) {
            if (_state.value.segments.isNotEmpty() && _state.value.isPaused) {
                resume()
            } else {
                startReading(mode = _state.value.mode, fromCurrentPosition = true)
            }
        }
    }

    fun openSheet() {
        val src = sourceProvider()
        val wasActive = _state.value.isActive
        _state.update {
            it.copy(
                isActive = true,
                isSheetExpanded = true,
                docTitle = src.fileName,
                format = src.format
            )
        }
        if (!wasActive && _state.value.segments.isEmpty() && !_state.value.isPreparingAi) {
            startReading(mode = _state.value.mode, fromCurrentPosition = true)
        }
    }

    fun collapseSheet() {
        _state.update { it.copy(isSheetExpanded = false) }
    }

    fun selectMode(mode: VoiceReadMode) {
        if (_state.value.mode == mode && _state.value.segments.isNotEmpty() && _state.value.errorMessage == null) {
            return
        }
        _state.update { it.copy(mode = mode, errorMessage = null) }
        startReading(mode = mode, fromCurrentPosition = true)
    }

    fun selectLanguage(lang: VoiceLanguageOption) {
        val prev = _state.value.language
        _state.update {
            it.copy(
                language = lang,
                selectedVoiceName = null
            )
        }
        val fmt = _state.value.format
        if (_state.value.mode == VoiceReadMode.AI_TRANSLATE ||
            ((fmt == VoiceDocFormat.PDF || fmt == VoiceDocFormat.IMAGE) && prev != lang)
        ) {
            startReading(mode = _state.value.mode, fromCurrentPosition = true)
        } else {
            val tag = lang.bcp47 ?: AiDocumentVoiceService.detectLanguageCode(
                _state.value.segments.take(3).joinToString(" ") { it.text }
            )
            _state.update { it.copy(activeLocaleTag = tag) }
            updateFilteredVoiceList(tag)
            applyLocaleAndVoice(tag, null)
            if (_state.value.isPlaying) {
                speakCurrentSegment()
            }
        }
    }

    fun selectVoice(voiceName: String) {
        _state.update { it.copy(selectedVoiceName = voiceName) }
        applyLocaleAndVoice(_state.value.activeLocaleTag, voiceName)
        if (_state.value.isPlaying) {
            speakCurrentSegment()
        }
    }

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.5f, 2.0f)
        _state.update { it.copy(speechRate = clamped) }
        tts?.setSpeechRate(clamped)
        if (_state.value.isPlaying) {
            speakCurrentSegment()
        }
    }

    fun setPitch(pitch: Float) {
        val clamped = pitch.coerceIn(0.75f, 1.35f)
        _state.update { it.copy(pitch = clamped) }
        tts?.setPitch(clamped)
        if (_state.value.isPlaying) {
            speakCurrentSegment()
        }
    }

    fun setAutoAdvancePage(enabled: Boolean) {
        _state.update { it.copy(autoAdvancePage = enabled) }
    }

    fun setIncludeSpeakerNotes(enabled: Boolean) {
        _state.update { it.copy(includeSpeakerNotes = enabled) }
        if (_state.value.format == VoiceDocFormat.PPTX && _state.value.mode == VoiceReadMode.READ_DOCUMENT) {
            startReading(mode = VoiceReadMode.READ_DOCUMENT, fromCurrentPosition = true)
        }
    }

    fun setScanEmbeddedPhotos(enabled: Boolean) {
        _state.update { it.copy(scanEmbeddedPhotos = enabled) }
        if (_state.value.isActive) {
            startReading(mode = _state.value.mode, fromCurrentPosition = true)
        }
    }

    fun setSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _state.update { it.copy(sleepTimerMinutes = 0, sleepRemainingSeconds = 0) }
            return
        }
        val totalSec = minutes * 60
        _state.update { it.copy(sleepTimerMinutes = minutes, sleepRemainingSeconds = totalSec) }
        sleepTimerJob = scope.launch {
            var remaining = totalSec
            while (remaining > 0 && isActive) {
                delay(1000L)
                remaining--
                _state.update { it.copy(sleepRemainingSeconds = remaining) }
            }
            if (isActive && remaining == 0) {
                pause()
                _state.update { it.copy(sleepTimerMinutes = 0, sleepRemainingSeconds = 0) }
            }
        }
    }

    /**
     * Master entry point: supports PDF (text or scanned photo), Photo/Image gallery,
     * DOCX (text AND/OR embedded photos), PPTX (text AND/OR embedded slide photos),
     * and TXT (text AND/OR raw/base64 photo) — with ultra-fast streaming first-sentence playback!
     */
    fun startReading(
        mode: VoiceReadMode = _state.value.mode,
        fromCurrentPosition: Boolean = true,
        overridePageIndex: Int? = null
    ) {
        prepareJob?.cancel()
        prefetchJob?.cancel()
        waitingForStreamedSegment = false
        stopSpeakingOnly()

        val src = sourceProvider()
        val langOpt = _state.value.language

        prepareJob = scope.launch {
            _state.update {
                it.copy(
                    isActive = true,
                    docTitle = src.fileName,
                    format = src.format,
                    mode = mode,
                    segments = emptyList(),
                    currentSegmentIndex = 0,
                    isCompleted = false,
                    isPaused = false,
                    isStreamingMore = false,
                    errorMessage = null,
                    spokenWordStart = -1,
                    spokenWordEnd = -1
                )
            }

            // 1. Visual-first formats (PDF pages, Photo Gallery, OR any file that is actually a raw photo!)
            val isRawPhoto = withContext(Dispatchers.IO) {
                DocumentVisualExtractor.isRawImageFile(File(src.filePath))
            }
            if (src.format == VoiceDocFormat.PDF || src.format == VoiceDocFormat.IMAGE || isRawPhoto) {
                val targetPage = (overridePageIndex ?: src.getCurrentPageOrIndex())
                    .coerceIn(0, (src.getTotalPages() - 1).coerceAtLeast(0))
                activeVisualPageIndex = targetPage
                streamAndSpeakVisualPage(src, targetPage, mode, langOpt, isRawPhotoFallback = isRawPhoto)
                return@launch
            }

            // 2. Document formats (DOCX, PPTX, TXT) — check for BOTH text AND embedded photos!
            val startIdx = if (fromCurrentPosition) src.getCurrentPageOrIndex() else 0
            val directTextSegments = src.buildDirectSegments(startIdx, _state.value.includeSpeakerNotes)
            val embeddedVisuals = withContext(Dispatchers.IO) { src.extractEmbeddedVisuals() }
            _state.update { it.copy(detectedPhotoCount = embeddedVisuals.size) }

            val shouldScanPhotos = embeddedVisuals.isNotEmpty() &&
                (_state.value.scanEmbeddedPhotos || directTextSegments.isEmpty())

            if (!mode.requiresAi) {
                if (directTextSegments.isEmpty() && !shouldScanPhotos) {
                    recycleVisuals(embeddedVisuals)
                    _state.update {
                        it.copy(
                            isPreparingAi = false,
                            isPlaying = false,
                            errorMessage = "Dokumen belum memiliki teks atau foto bertulisan untuk dibacakan."
                        )
                    }
                    return@launch
                }

                // If document has direct text, start speaking INSTANTLY (0ms latency!)
                if (directTextSegments.isNotEmpty()) {
                    val localeTag = langOpt.bcp47
                        ?: AiDocumentVoiceService.detectLanguageCode(
                            directTextSegments.take(4).joinToString(" ") { it.text }
                        )
                    applyReadySegments(
                        segments = directTextSegments,
                        localeTag = localeTag,
                        pageLabel = buildPageLabel(src, startIdx, embeddedVisuals.size)
                    )
                }

                // And if DOCX/PPTX/TXT also has embedded photos (or is photo-only!),
                // stream Gemini Vision OCR on every photo and append seamlessly to live queue!
                if (shouldScanPhotos) {
                    streamEmbeddedPhotosIntoQueue(
                        src = src,
                        visuals = embeddedVisuals,
                        mode = mode,
                        langOpt = langOpt,
                        alreadyHasText = directTextSegments.isNotEmpty()
                    )
                } else {
                    recycleVisuals(embeddedVisuals)
                }
            } else {
                // AI Narration / AI Summary / AI Translation mode for DOCX, PPTX, TXT
                val rawText = src.getPlainTextForAi(_state.value.includeSpeakerNotes)
                if (rawText.isBlank() && !shouldScanPhotos) {
                    recycleVisuals(embeddedVisuals)
                    _state.update {
                        it.copy(
                            isPreparingAi = false,
                            errorMessage = "Dokumen kosong, tidak ada teks atau foto untuk diproses AI."
                        )
                    }
                    return@launch
                }

                if (rawText.isNotBlank()) {
                    streamAndSpeakAiText(src, rawText, mode, langOpt)
                    // If there are also embedded photos, append their AI Vision OCR right after!
                    if (shouldScanPhotos) {
                        streamEmbeddedPhotosIntoQueue(
                            src = src,
                            visuals = embeddedVisuals,
                            mode = mode,
                            langOpt = langOpt,
                            alreadyHasText = true
                        )
                    } else {
                        recycleVisuals(embeddedVisuals)
                    }
                } else {
                    // Photo-only DOCX/PPTX/TXT in AI Narration / Summary / Translate mode!
                    streamEmbeddedPhotosIntoQueue(
                        src = src,
                        visuals = embeddedVisuals,
                        mode = mode,
                        langOpt = langOpt,
                        alreadyHasText = false
                    )
                }
            }
        }
    }

    /**
     * Ultra-fast STREAMING Vision OCR for PDF pages or Photo files:
     * Starts speaking the VERY FIRST sentence as soon as Gemini streams it (~1 second)!
     */
    private suspend fun streamAndSpeakVisualPage(
        src: DocumentVoiceSource,
        pageIndex: Int,
        mode: VoiceReadMode,
        langOpt: VoiceLanguageOption,
        isRawPhotoFallback: Boolean
    ) {
        val totalPages = src.getTotalPages().coerceAtLeast(1)
        val unitLabel = if (src.format == VoiceDocFormat.IMAGE || isRawPhotoFallback) "Foto" else "Hal"
        val itemKey = if (src.format == VoiceDocFormat.IMAGE) src.filePath else "page_$pageIndex"
        val pageLabel = if (totalPages > 1) "$unitLabel ${pageIndex + 1}/$totalPages" else unitLabel

        val cached = AiDocumentVoiceService.getCachedVisualPage(src.filePath, itemKey, mode, langOpt)
        if (cached == null) {
            _state.update {
                it.copy(
                    isPreparingAi = true,
                    isStreamingMore = true,
                    preparingMessage = "AI sedang memindai tulisan pada $pageLabel...",
                    currentPageLabel = pageLabel
                )
            }
        }

        val bitmap = if (isRawPhotoFallback && src.format != VoiceDocFormat.IMAGE && src.format != VoiceDocFormat.PDF) {
            withContext(Dispatchers.IO) { DocumentVisualExtractor.decodeFileSampled(File(src.filePath)) }
        } else {
            src.renderVisualPageBitmap(pageIndex)
                ?: withContext(Dispatchers.IO) { DocumentVisualExtractor.decodeFileSampled(File(src.filePath)) }
        }

        if (bitmap == null) {
            _state.update {
                it.copy(
                    isPreparingAi = false,
                    isStreamingMore = false,
                    isPlaying = false,
                    errorMessage = "Gagal memuat gambar/$unitLabel ${pageIndex + 1}."
                )
            }
            return
        }

        var startedSpeaking = false
        val result = AiDocumentVoiceService.streamVisualImageForSpeech(
            filePath = src.filePath,
            itemKey = itemKey,
            pageBitmap = bitmap,
            contextLabel = "$unitLabel ${pageIndex + 1} dari $totalPages (${src.fileName})",
            mode = mode,
            language = langOpt,
            onSegmentStreamed = { textChunk ->
                withContext(Dispatchers.Main.immediate) {
                    val newId = _state.value.segments.size
                    val seg = VoiceSegment(
                        id = newId,
                        text = textChunk,
                        sourceLabel = "$unitLabel ${pageIndex + 1} · Bagian ${newId + 1}",
                        sourceIndex = pageIndex
                    )
                    val updatedList = _state.value.segments + seg
                    if (!startedSpeaking) {
                        startedSpeaking = true
                        val localeTag = langOpt.bcp47 ?: AiDocumentVoiceService.detectLanguageCode(textChunk)
                        _state.update {
                            it.copy(
                                isPreparingAi = false,
                                preparingMessage = "",
                                segments = updatedList,
                                currentSegmentIndex = 0,
                                activeLocaleTag = localeTag,
                                currentPageLabel = pageLabel,
                                errorMessage = null
                            )
                        }
                        updateFilteredVoiceList(localeTag)
                        applyLocaleAndVoice(localeTag, _state.value.selectedVoiceName)
                        speakSegmentAt(0)
                    } else {
                        _state.update { it.copy(segments = updatedList) }
                        // If TTS already finished the previous chunk while waiting for this one, speak immediately!
                        if (waitingForStreamedSegment && !_state.value.isPaused) {
                            waitingForStreamedSegment = false
                            speakSegmentAt(updatedList.lastIndex)
                        }
                    }
                }
            }
        )

        _state.update { it.copy(isPreparingAi = false, isStreamingMore = false) }

        result.onSuccess {
            if (waitingForStreamedSegment && !_state.value.isPaused) {
                waitingForStreamedSegment = false
                handleUtteranceCompleted()
            }
            // Pre-fetch next PDF page or next gallery photo quietly in the background!
            if (_state.value.autoAdvancePage && pageIndex + 1 < totalPages) {
                scheduleVisualPrefetch(src, pageIndex + 1, mode, langOpt)
            }
        }.onFailure { err ->
            waitingForStreamedSegment = false
            if (!startedSpeaking) {
                _state.update {
                    it.copy(
                        isPlaying = false,
                        errorMessage = err.message ?: "AI gagal membaca tulisan pada $pageLabel."
                    )
                }
            }
        }
    }

    /**
     * Streams AI Narration / Summary / Translation for text documents so first sentence speaks in ~1s!
     */
    private suspend fun streamAndSpeakAiText(
        src: DocumentVoiceSource,
        rawText: String,
        mode: VoiceReadMode,
        langOpt: VoiceLanguageOption
    ) {
        val prepMsg = when (mode) {
            VoiceReadMode.AI_NARRATION -> "AI sedang menyusun narasi suara alami..."
            VoiceReadMode.AI_SUMMARY -> "AI sedang merangkum isi dokumen..."
            VoiceReadMode.AI_TRANSLATE -> "AI sedang menerjemahkan dokumen..."
            VoiceReadMode.READ_DOCUMENT -> "Memproses dokumen..."
        }
        _state.update {
            it.copy(
                isPreparingAi = true,
                isStreamingMore = true,
                preparingMessage = prepMsg,
                currentPageLabel = mode.label
            )
        }

        var startedSpeaking = false
        val res = AiDocumentVoiceService.streamTextForSpeech(
            docTitle = src.fileName,
            format = src.format,
            rawText = rawText,
            mode = mode,
            language = langOpt,
            onSegmentStreamed = { textChunk ->
                withContext(Dispatchers.Main.immediate) {
                    val newId = _state.value.segments.size
                    val seg = VoiceSegment(
                        id = newId,
                        text = textChunk,
                        sourceLabel = "${mode.shortLabel} ${newId + 1}",
                        sourceIndex = -1
                    )
                    val updatedList = _state.value.segments + seg
                    if (!startedSpeaking) {
                        startedSpeaking = true
                        val localeTag = langOpt.bcp47 ?: AiDocumentVoiceService.detectLanguageCode(textChunk)
                        _state.update {
                            it.copy(
                                isPreparingAi = false,
                                preparingMessage = "",
                                segments = updatedList,
                                currentSegmentIndex = 0,
                                activeLocaleTag = localeTag,
                                errorMessage = null
                            )
                        }
                        updateFilteredVoiceList(localeTag)
                        applyLocaleAndVoice(localeTag, _state.value.selectedVoiceName)
                        speakSegmentAt(0)
                    } else {
                        _state.update { it.copy(segments = updatedList) }
                        if (waitingForStreamedSegment && !_state.value.isPaused) {
                            waitingForStreamedSegment = false
                            speakSegmentAt(updatedList.lastIndex)
                        }
                    }
                }
            }
        )

        _state.update { it.copy(isPreparingAi = false, isStreamingMore = false) }
        res.onSuccess {
            if (waitingForStreamedSegment && !_state.value.isPaused) {
                waitingForStreamedSegment = false
                handleUtteranceCompleted()
            }
        }.onFailure { err ->
            waitingForStreamedSegment = false
            if (!startedSpeaking) {
                _state.update {
                    it.copy(
                        isPlaying = false,
                        errorMessage = err.message ?: "Gagal memproses dokumen dengan AI."
                    )
                }
            }
        }
    }

    /**
     * Streams Gemini Vision OCR on embedded photos inside DOCX / PPTX / TXT files,
     * either as the primary reader (when the DOCX/PPTX/TXT is photo-only!) or appended
     * smoothly after the plain text segments.
     */
    private suspend fun streamEmbeddedPhotosIntoQueue(
        src: DocumentVoiceSource,
        visuals: List<ExtractedVisualItem>,
        mode: VoiceReadMode,
        langOpt: VoiceLanguageOption,
        alreadyHasText: Boolean
    ) {
        var startedSpeaking = alreadyHasText
        _state.update {
            it.copy(
                isPreparingAi = !alreadyHasText,
                isStreamingMore = true,
                preparingMessage = if (!alreadyHasText) {
                    "AI sedang membaca tulisan dari ${visuals.size} foto di dalam dokumen..."
                } else ""
            )
        }

        try {
            var anySuccess = alreadyHasText
            var lastErr: String? = null
            for ((idx, visual) in visuals.withIndex()) {
                if (!scope.isActive) break
                val itemKey = "embed_${idx}_${visual.label}"
                val res = AiDocumentVoiceService.streamVisualImageForSpeech(
                    filePath = src.filePath,
                    itemKey = itemKey,
                    pageBitmap = visual.bitmap,
                    contextLabel = "${visual.label} dalam ${src.fileName}",
                    mode = mode,
                    language = langOpt,
                    onSegmentStreamed = { textChunk ->
                        withContext(Dispatchers.Main.immediate) {
                            val newId = _state.value.segments.size
                            val seg = VoiceSegment(
                                id = newId,
                                text = textChunk,
                                sourceLabel = "${visual.label} (AI OCR)",
                                sourceIndex = visual.sourceIndex
                            )
                            val updatedList = _state.value.segments + seg
                            if (!startedSpeaking) {
                                startedSpeaking = true
                                val localeTag = langOpt.bcp47 ?: AiDocumentVoiceService.detectLanguageCode(textChunk)
                                _state.update {
                                    it.copy(
                                        isPreparingAi = false,
                                        preparingMessage = "",
                                        segments = updatedList,
                                        currentSegmentIndex = 0,
                                        activeLocaleTag = localeTag,
                                        currentPageLabel = "AI OCR · ${visuals.size} foto",
                                        errorMessage = null
                                    )
                                }
                                updateFilteredVoiceList(localeTag)
                                applyLocaleAndVoice(localeTag, _state.value.selectedVoiceName)
                                speakSegmentAt(0)
                            } else {
                                _state.update { it.copy(segments = updatedList) }
                                if (waitingForStreamedSegment && !_state.value.isPaused) {
                                    waitingForStreamedSegment = false
                                    speakSegmentAt(updatedList.lastIndex)
                                }
                            }
                        }
                    }
                )
                res.onSuccess { anySuccess = true }.onFailure { lastErr = it.message }
            }

            _state.update { it.copy(isPreparingAi = false, isStreamingMore = false) }
            if (!anySuccess) {
                _state.update {
                    it.copy(
                        isPlaying = false,
                        errorMessage = lastErr ?: "Tidak ditemukan tulisan yang terbaca pada foto di dokumen ini."
                    )
                }
            } else if (waitingForStreamedSegment && !_state.value.isPaused) {
                waitingForStreamedSegment = false
                handleUtteranceCompleted()
            }
        } finally {
            recycleVisuals(visuals)
        }
    }

    private fun scheduleVisualPrefetch(
        src: DocumentVoiceSource,
        nextPageIndex: Int,
        mode: VoiceReadMode,
        langOpt: VoiceLanguageOption
    ) {
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            try {
                val itemKey = if (src.format == VoiceDocFormat.IMAGE) "${src.filePath}_$nextPageIndex" else "page_$nextPageIndex"
                if (AiDocumentVoiceService.getCachedVisualPage(src.filePath, itemKey, mode, langOpt) != null) {
                    return@launch
                }
                val bmp = src.renderVisualPageBitmap(nextPageIndex) ?: return@launch
                val unitLabel = if (src.format == VoiceDocFormat.IMAGE) "Foto" else "Hal"
                AiDocumentVoiceService.prefetchVisualImage(
                    filePath = src.filePath,
                    itemKey = itemKey,
                    pageBitmap = bmp,
                    contextLabel = "$unitLabel ${nextPageIndex + 1} dari ${src.getTotalPages().coerceAtLeast(1)} (${src.fileName})",
                    mode = mode,
                    language = langOpt
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TTS_TAG, "Background prefetch skipped for page ${nextPageIndex + 1}: ${e.message}")
            }
        }
    }

    private fun buildPageLabel(src: DocumentVoiceSource, startIdx: Int, photoCount: Int): String {
        val base = when (src.format) {
            VoiceDocFormat.PPTX -> "Slide ${startIdx + 1}/${src.getTotalPages()}"
            else -> src.format.badge
        }
        return if (photoCount > 0) "$base · +$photoCount foto" else base
    }

    private fun recycleVisuals(visuals: List<ExtractedVisualItem>) {
        visuals.forEach { item ->
            runCatching { if (!item.bitmap.isRecycled) item.bitmap.recycle() }
        }
    }

    private fun applyReadySegments(
        segments: List<VoiceSegment>,
        localeTag: String,
        pageLabel: String
    ) {
        _state.update {
            it.copy(
                isPreparingAi = false,
                preparingMessage = "",
                segments = segments,
                currentSegmentIndex = 0,
                spokenWordStart = -1,
                spokenWordEnd = -1,
                activeLocaleTag = localeTag,
                currentPageLabel = pageLabel,
                isCompleted = false,
                errorMessage = null
            )
        }
        updateFilteredVoiceList(localeTag)
        applyLocaleAndVoice(localeTag, _state.value.selectedVoiceName)
        speakSegmentAt(0)
    }

    fun togglePlayPause() {
        val current = _state.value
        when {
            current.isPreparingAi -> Unit
            current.isPlaying -> pause()
            current.isPaused && current.segments.isNotEmpty() -> resume()
            current.isCompleted && current.segments.isNotEmpty() -> speakSegmentAt(0)
            current.segments.isEmpty() -> startReading(mode = current.mode, fromCurrentPosition = true)
            else -> speakSegmentAt(current.currentSegmentIndex)
        }
    }

    fun pause() {
        waitingForStreamedSegment = false
        stopSpeakingOnly()
        abandonAudioFocus()
        _state.update {
            it.copy(
                isPlaying = false,
                isPaused = it.segments.isNotEmpty()
            )
        }
    }

    fun resume() {
        val s = _state.value
        if (s.segments.isEmpty()) {
            startReading(mode = s.mode, fromCurrentPosition = true)
        } else {
            speakSegmentAt(s.currentSegmentIndex.coerceIn(0, s.segments.lastIndex))
        }
    }

    fun nextSegment() {
        val s = _state.value
        if (s.segments.isEmpty()) return
        if (s.currentSegmentIndex + 1 < s.segments.size) {
            speakSegmentAt(s.currentSegmentIndex + 1)
        } else if (s.format == VoiceDocFormat.PDF || s.format == VoiceDocFormat.IMAGE) {
            val src = sourceProvider()
            if (activeVisualPageIndex + 1 < src.getTotalPages()) {
                val nextPage = activeVisualPageIndex + 1
                src.onTurnToPage(nextPage)
                startReading(mode = s.mode, fromCurrentPosition = false, overridePageIndex = nextPage)
            }
        }
    }

    fun previousSegment() {
        val s = _state.value
        if (s.segments.isEmpty()) return
        if (s.currentSegmentIndex > 0) {
            speakSegmentAt(s.currentSegmentIndex - 1)
        } else if ((s.format == VoiceDocFormat.PDF || s.format == VoiceDocFormat.IMAGE) && activeVisualPageIndex > 0) {
            val prevPage = activeVisualPageIndex - 1
            sourceProvider().onTurnToPage(prevPage)
            startReading(mode = s.mode, fromCurrentPosition = false, overridePageIndex = prevPage)
        } else {
            speakSegmentAt(0)
        }
    }

    fun jumpToSegment(index: Int) {
        val s = _state.value
        if (index in s.segments.indices) {
            speakSegmentAt(index)
        }
    }

    fun stopAndClose() {
        prepareJob?.cancel()
        prefetchJob?.cancel()
        askJob?.cancel()
        sleepTimerJob?.cancel()
        waitingForStreamedSegment = false
        stopSpeakingOnly()
        abandonAudioFocus()
        _state.update {
            it.copy(
                isActive = false,
                isSheetExpanded = false,
                isPlaying = false,
                isPaused = false,
                isPreparingAi = false,
                isStreamingMore = false,
                isAskingAi = false,
                spokenWordStart = -1,
                spokenWordEnd = -1,
                sleepTimerMinutes = 0,
                sleepRemainingSeconds = 0
            )
        }
    }

    fun askDocumentQuestion(question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty()) return
        askJob?.cancel()
        pause()

        val src = sourceProvider()
        askJob = scope.launch {
            _state.update {
                it.copy(
                    isAskingAi = true,
                    aiQaQuestion = trimmed,
                    aiQaAnswer = null,
                    errorMessage = null
                )
            }
            val isRawPhoto = withContext(Dispatchers.IO) {
                DocumentVisualExtractor.isRawImageFile(File(src.filePath))
            }
            val useVisual = src.format == VoiceDocFormat.PDF || src.format == VoiceDocFormat.IMAGE || isRawPhoto
            val bitmap = if (useVisual) {
                src.renderVisualPageBitmap(src.getCurrentPageOrIndex())
                    ?: withContext(Dispatchers.IO) { DocumentVisualExtractor.decodeFileSampled(File(src.filePath)) }
            } else {
                // If DOCX/PPTX/TXT is photo-only, pass its first embedded photo to Q&A!
                val txt = src.getPlainTextForAi(includeNotes = true)
                if (txt.isBlank()) {
                    withContext(Dispatchers.IO) { src.extractEmbeddedVisuals().firstOrNull()?.bitmap }
                } else null
            }
            val text = if (bitmap == null) {
                val raw = src.getPlainTextForAi(includeNotes = true)
                raw.ifBlank { _state.value.segments.joinToString("\n") { it.text } }
            } else null

            val res = AiDocumentVoiceService.askAboutDocument(
                docTitle = src.fileName,
                format = src.format,
                question = trimmed,
                rawText = text,
                pageBitmap = bitmap,
                language = _state.value.language
            )
            res.onSuccess { answer ->
                _state.update {
                    it.copy(
                        isAskingAi = false,
                        aiQaAnswer = answer
                    )
                }
                speakRawTextOneShot(answer)
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isAskingAi = false,
                        errorMessage = err.message ?: "Gagal menjawab pertanyaan."
                    )
                }
            }
        }
    }

    fun clearQaAnswer() {
        if (speakingQaAnswer) stopSpeakingOnly()
        _state.update { it.copy(aiQaAnswer = null, aiQaQuestion = "") }
    }

    fun buildInstallTtsDataIntent(): Intent {
        return Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun speakCurrentSegment() {
        val idx = _state.value.currentSegmentIndex
        if (idx in _state.value.segments.indices) {
            speakSegmentAt(idx)
        }
    }

    private fun speakSegmentAt(index: Int) {
        val segments = _state.value.segments
        if (index !in segments.indices) return
        val segment = segments[index]

        if (!ttsInitComplete || tts == null) {
            pendingSpeakAfterInit = { speakSegmentAt(index) }
            _state.update {
                it.copy(
                    currentSegmentIndex = index,
                    isPreparingAi = false
                )
            }
            return
        }

        speakingQaAnswer = false
        waitingForStreamedSegment = false
        requestAudioFocus()

        val uttId = "xplor_doc_utt_${++utteranceCounter}"
        activeUtteranceId = uttId

        _state.update {
            it.copy(
                currentSegmentIndex = index,
                spokenWordStart = -1,
                spokenWordEnd = -1,
                isPlaying = true,
                isPaused = false,
                isCompleted = false,
                errorMessage = null
            )
        }

        val engine = tts ?: return
        engine.setSpeechRate(_state.value.speechRate)
        engine.setPitch(_state.value.pitch)
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val status = engine.speak(segment.text, TextToSpeech.QUEUE_FLUSH, params, uttId)
        if (status == TextToSpeech.ERROR) {
            Log.e(TTS_TAG, "engine.speak returned ERROR for segment $index")
            _state.update {
                it.copy(
                    isPlaying = false,
                    isPaused = true,
                    errorMessage = "Tidak dapat memutar suara di perangkat ini. Pastikan Google Speech Services aktif."
                )
            }
        }
    }

    private fun speakRawTextOneShot(text: String) {
        if (!ttsInitComplete || tts == null) return
        speakingQaAnswer = true
        requestAudioFocus()
        val langTag = _state.value.language.bcp47 ?: AiDocumentVoiceService.detectLanguageCode(text)
        applyLocaleAndVoice(langTag, _state.value.selectedVoiceName)

        val uttId = "xplor_qa_utt_${++utteranceCounter}"
        activeUtteranceId = uttId
        val engine = tts ?: return
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        engine.speak(text.take(3500), TextToSpeech.QUEUE_FLUSH, params, uttId)
    }

    private fun handleUtteranceCompleted() {
        if (speakingQaAnswer) {
            speakingQaAnswer = false
            abandonAudioFocus()
            _state.update { it.copy(isPlaying = false) }
            return
        }

        val s = _state.value
        val nextIdx = s.currentSegmentIndex + 1
        if (nextIdx < s.segments.size) {
            speakSegmentAt(nextIdx)
            return
        }

        // If Gemini is still actively streaming the next sentence, wait seamlessly without stopping!
        if (s.isStreamingMore) {
            waitingForStreamedSegment = true
            return
        }

        // Auto-advance to next PDF page or next gallery photo!
        if ((s.format == VoiceDocFormat.PDF || s.format == VoiceDocFormat.IMAGE) && s.autoAdvancePage) {
            val src = sourceProvider()
            val nextPage = activeVisualPageIndex + 1
            if (nextPage < src.getTotalPages()) {
                src.onTurnToPage(nextPage)
                startReading(mode = s.mode, fromCurrentPosition = false, overridePageIndex = nextPage)
                return
            }
        }

        abandonAudioFocus()
        _state.update {
            it.copy(
                isPlaying = false,
                isPaused = false,
                isCompleted = true,
                spokenWordStart = -1,
                spokenWordEnd = -1
            )
        }
    }

    private fun stopSpeakingOnly() {
        activeUtteranceId = ""
        speakingQaAnswer = false
        runCatching { tts?.stop() }
    }

    private fun requestAudioFocus() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(focusChangeListener)
                    .build()
                    .also { focusRequest = it }
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        }
    }

    private fun abandonAudioFocus() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(focusChangeListener)
            }
        }
    }

    fun release() {
        prepareJob?.cancel()
        prefetchJob?.cancel()
        askJob?.cancel()
        sleepTimerJob?.cancel()
        waitingForStreamedSegment = false
        pendingSpeakAfterInit = null
        stopSpeakingOnly()
        abandonAudioFocus()
        runCatching { tts?.shutdown() }
        tts = null
    }
}
