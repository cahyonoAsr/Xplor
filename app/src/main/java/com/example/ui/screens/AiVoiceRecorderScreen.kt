package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.AiSpreadsheetAndTableEngine
import com.example.data.AiVoiceTranslatorEngine
import com.example.data.FileFormatters
import com.example.data.OfflineAiCoreEngine
import com.example.data.OfflineLiveSpeechTranscriber
import com.example.data.VoiceAudioRecorder
import com.example.data.VoiceTargetLanguage
import com.example.data.VoiceTranslationResult
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val StudioIdleColor = Color(0xFF1A237E)
private val StudioRecordingColor = Color(0xFFC62828)
private val StudioTealColor = Color(0xFF00695C)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiVoiceRecorderScreen(
    parentDirPath: String,
    initialBaseName: String = "",
    existingAudioPath: String? = null,
    onFilesChanged: () -> Unit,
    onOpenGeneratedFile: (File) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recorder = remember { VoiceAudioRecorder(context) }
    val offlineSpeech = remember { OfflineLiveSpeechTranscriber(context) }

    val defaultBaseName = remember(initialBaseName, existingAudioPath) {
        when {
            !existingAudioPath.isNullOrBlank() -> File(existingAudioPath).nameWithoutExtension
            initialBaseName.isNotBlank() -> initialBaseName.substringBeforeLast('.')
            else -> "Rekaman_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())}"
        }
    }
    var recordingBaseName by remember(defaultBaseName) { mutableStateOf(defaultBaseName) }

    // Recording & Offline Dictation state
    var isRecording by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var isOfflineDictating by remember { mutableStateOf(false) }
    var pendingActionAfterMicPerm by remember { mutableStateOf("record") }
    var dictationSourceLang by remember { mutableStateOf(VoiceTargetLanguage.INDONESIAN) }
    var offlinePackReady by remember { mutableStateOf(false) }
    var isDownloadingPack by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var recordedFile by remember(existingAudioPath) {
        mutableStateOf(existingAudioPath?.let { File(it) }?.takeIf { it.exists() })
    }
    val waveformBars = remember { mutableStateListOf<Float>().apply { repeat(36) { add(0.08f) } } }

    // Playback state
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlayingAudio by remember { mutableStateOf(false) }
    var playPositionMs by remember { mutableLongStateOf(0L) }
    var playDurationMs by remember { mutableLongStateOf(1L) }

    // Language & translation state
    var targetLanguage by remember { mutableStateOf(VoiceTargetLanguage.INDONESIAN) }
    var useCustomLanguage by remember { mutableStateOf(false) }
    var customLanguageInput by remember { mutableStateOf("") }
    var autoTranslateOnStop by remember { mutableStateOf(true) }

    var isTranslating by remember { mutableStateOf(false) }
    var detectedSourceLang by remember { mutableStateOf("") }
    var originalTranscript by remember { mutableStateOf("") }
    var translatedText by remember { mutableStateOf("") }
    var summaryText by remember { mutableStateOf("") }
    var activeTranslatedLangLabel by remember { mutableStateOf(VoiceTargetLanguage.INDONESIAN.label) }
    val translationCache = remember { mutableStateMapOf<String, VoiceTranslationResult>() }

    // Export & feedback state
    var includeOriginalInExport by remember { mutableStateOf(true) }
    var lastExportedFile by remember { mutableStateOf<File?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var permissionDeniedNote by remember { mutableStateOf(false) }

    // TTS for reading translated text aloud
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var isSpeakingTts by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                instance?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        isSpeakingTts = true
                    }
                    override fun onDone(utteranceId: String?) {
                        isSpeakingTts = false
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        isSpeakingTts = false
                    }
                })
                ttsEngine = instance
            }
        }
        onDispose {
            runCatching { instance?.stop() }
            runCatching { instance?.shutdown() }
            ttsEngine = null
        }
    }

    fun stopPlayback() {
        mediaPlayer?.let { mp ->
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
        mediaPlayer = null
        isPlayingAudio = false
        playPositionMs = 0L
    }

    fun stopTts() {
        runCatching { ttsEngine?.stop() }
        isSpeakingTts = false
    }

    DisposableEffect(Unit) {
        onDispose {
            recorder.release()
            offlineSpeech.release()
            stopPlayback()
            stopTts()
        }
    }

    BackHandler {
        if (isRecording) {
            recorder.cancelAndDelete()
            isRecording = false
            isPaused = false
        }
        if (isOfflineDictating) {
            offlineSpeech.release()
            isOfflineDictating = false
        }
        stopPlayback()
        stopTts()
        onBack()
    }

    fun effectiveLangKey(): String =
        if (useCustomLanguage && customLanguageInput.isNotBlank()) "custom:${customLanguageInput.trim().lowercase(Locale.ROOT)}"
        else targetLanguage.code

    fun effectiveCustomLangName(): String =
        if (useCustomLanguage) customLanguageInput.trim() else ""

    fun runTranscribeAndTranslate(file: File) {
        isTranslating = true
        errorMessage = null
        statusMessage = null
        stopTts()
        scope.launch {
            AiVoiceTranslatorEngine.transcribeAndTranslateAudio(
                audioFile = file,
                targetLanguage = targetLanguage,
                customLanguageName = effectiveCustomLangName()
            ).onSuccess { res ->
                detectedSourceLang = res.detectedSourceLanguage
                originalTranscript = res.originalTranscript
                translatedText = res.translatedText
                summaryText = res.keySummary
                activeTranslatedLangLabel = res.targetLanguageLabel
                translationCache[effectiveLangKey()] = res
                statusMessage = "Transkrip & terjemahan ke ${res.targetLanguageLabel} selesai!"
            }.onFailure { err ->
                errorMessage = err.message ?: "Gagal menerjemahkan rekaman suara."
            }
            isTranslating = false
        }
    }

    fun runRetranslateOnly(lang: VoiceTargetLanguage, customName: String = "") {
        val srcText = originalTranscript.trim()
        if (srcText.isBlank()) {
            recordedFile?.let { runTranscribeAndTranslate(it) }
            return
        }
        val cacheKey = if (customName.isNotBlank()) "custom:${customName.lowercase(Locale.ROOT)}" else lang.code
        translationCache[cacheKey]?.let { cached ->
            translatedText = cached.translatedText
            summaryText = cached.keySummary
            activeTranslatedLangLabel = cached.targetLanguageLabel
            statusMessage = "Terjemahan ${cached.targetLanguageLabel} ditampilkan."
            return
        }
        isTranslating = true
        errorMessage = null
        statusMessage = null
        stopTts()
        scope.launch {
            AiVoiceTranslatorEngine.retranslateTranscript(
                originalTranscript = srcText,
                detectedSourceLanguage = detectedSourceLang.ifBlank { "Otomatis" },
                targetLanguage = lang,
                customLanguageName = customName
            ).onSuccess { res ->
                translatedText = res.translatedText
                summaryText = res.keySummary
                activeTranslatedLangLabel = res.targetLanguageLabel
                translationCache[cacheKey] = res
                statusMessage = "Berhasil diterjemahkan ke ${res.targetLanguageLabel}!"
            }.onFailure { err ->
                errorMessage = err.message ?: "Gagal menerjemahkan ulang."
            }
            isTranslating = false
        }
    }

    fun startRecordingNow() {
        stopPlayback()
        stopTts()
        errorMessage = null
        statusMessage = null
        permissionDeniedNote = false
        lastExportedFile = null
        translationCache.clear()

        val parentDir = File(parentDirPath).apply { mkdirs() }
        val cleanBase = AiSpreadsheetAndTableEngine.sanitizeFileSegment(recordingBaseName)
            .ifBlank { "Rekaman_${SimpleDateFormat("HHmmss", Locale.ROOT).format(Date())}" }
        val targetFile = AiSpreadsheetAndTableEngine.uniqueFile(parentDir, cleanBase, "m4a")

        recorder.start(targetFile)
            .onSuccess {
                recordedFile = null
                elapsedMs = 0L
                isRecording = true
                isPaused = false
                for (i in waveformBars.indices) waveformBars[i] = 0.08f
            }
            .onFailure { err ->
                errorMessage = err.message ?: "Gagal memulai perekam suara."
            }
    }

    fun startOfflineDictationNow() {
        stopPlayback()
        stopTts()
        errorMessage = null
        statusMessage = "Mendengarkan suara offline (${dictationSourceLang.label})..."
        permissionDeniedNote = false
        translationCache.clear()
        isOfflineDictating = true
        elapsedMs = 0L
        for (i in waveformBars.indices) waveformBars[i] = 0.08f

        offlineSpeech.start(
            sourceBcp47 = dictationSourceLang.bcp47,
            onPartialOrFinalText = { text, _ ->
                originalTranscript = text
                detectedSourceLang = dictationSourceLang.label
            },
            onRmsNormalized = { amp ->
                if (waveformBars.size >= 36) waveformBars.removeAt(0)
                waveformBars.add(amp)
            },
            onFinished = { finalText ->
                isOfflineDictating = false
                if (finalText.isNotBlank()) {
                    originalTranscript = finalText
                    detectedSourceLang = dictationSourceLang.label
                    if (autoTranslateOnStop) {
                        runRetranslateOnly(targetLanguage, effectiveCustomLangName())
                    } else {
                        statusMessage = "Dikte offline selesai (${finalText.length} karakter)."
                    }
                } else {
                    statusMessage = "Tidak ada ucapan yang tertangkap."
                }
            },
            onError = { msg ->
                isOfflineDictating = false
                errorMessage = msg
            }
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            permissionDeniedNote = false
            if (pendingActionAfterMicPerm == "dictate") startOfflineDictationNow()
            else startRecordingNow()
        } else {
            permissionDeniedNote = true
            errorMessage = "Izin mikrofon diperlukan untuk merekam atau mendikte suara."
        }
    }

    fun requestMicAndRecord() {
        pendingActionAfterMicPerm = "record"
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startRecordingNow()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun requestMicAndOfflineDictate() {
        pendingActionAfterMicPerm = "dictate"
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startOfflineDictationNow()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun finishRecording() {
        recorder.stop()
            .onSuccess { file ->
                isRecording = false
                isPaused = false
                recordedFile = file
                onFilesChanged()
                statusMessage = "Rekaman tersimpan: ${file.name}"
                if (autoTranslateOnStop) {
                    runTranscribeAndTranslate(file)
                }
            }
            .onFailure { err ->
                isRecording = false
                isPaused = false
                errorMessage = err.message ?: "Gagal menyimpan rekaman suara."
            }
    }

    fun toggleAudioPlayback() {
        val file = recordedFile ?: return
        if (isPlayingAudio) {
            runCatching { mediaPlayer?.pause() }
            isPlayingAudio = false
            return
        }
        val existing = mediaPlayer
        if (existing != null) {
            runCatching {
                existing.start()
                isPlayingAudio = true
            }
            return
        }
        runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnPreparedListener {
                    playDurationMs = it.duration.toLong().coerceAtLeast(1L)
                    it.start()
                    isPlayingAudio = true
                }
                setOnCompletionListener {
                    isPlayingAudio = false
                    playPositionMs = 0L
                }
                prepareAsync()
            }
            mediaPlayer = mp
        }.onFailure { err ->
            errorMessage = "Gagal memutar audio: ${err.message}"
        }
    }

    fun speakTranslatedText() {
        val text = translatedText.trim()
        if (text.isBlank()) return
        if (isSpeakingTts) {
            stopTts()
            return
        }
        val tts = ttsEngine ?: return
        val locale = Locale.forLanguageTag(targetLanguage.bcp47)
        tts.language = locale
        tts.speak(text.take(3800), TextToSpeech.QUEUE_FLUSH, null, "ai_voice_tr_${System.currentTimeMillis()}")
    }

    // Check offline ML Kit translation pack availability whenever target language changes
    LaunchedEffect(targetLanguage, useCustomLanguage) {
        offlinePackReady = if (useCustomLanguage) {
            false
        } else {
            OfflineAiCoreEngine.isTranslationModelDownloaded(targetLanguage.code)
        }
    }

    // Live timer + waveform amplitude polling during active recording or offline dictation
    LaunchedEffect(isRecording, isPaused, isOfflineDictating) {
        while (isRecording || isOfflineDictating) {
            delay(65L)
            if (isRecording && !isPaused) {
                elapsedMs += 65L
                val amp = recorder.readAmplitudeNormalized()
                if (waveformBars.size >= 36) waveformBars.removeAt(0)
                waveformBars.add(amp)
            } else if (isOfflineDictating) {
                elapsedMs += 65L
            }
        }
    }

    // Playback progress polling
    LaunchedEffect(isPlayingAudio, mediaPlayer) {
        while (isPlayingAudio) {
            delay(200L)
            mediaPlayer?.let { mp ->
                runCatching {
                    if (mp.isPlaying) playPositionMs = mp.currentPosition.toLong()
                }
            }
        }
    }

    // Auto-transcribe if opened directly from AudioPlayerScreen on an existing audio file
    LaunchedEffect(existingAudioPath) {
        if (!existingAudioPath.isNullOrBlank()) {
            val f = File(existingAudioPath)
            if (f.exists() && originalTranscript.isBlank() && !isTranslating) {
                runTranscribeAndTranslate(f)
            }
        }
    }

    val headerColor by animateColorAsState(
        targetValue = if (isRecording && !isPaused) StudioRecordingColor else StudioIdleColor,
        label = "voice_studio_header_color"
    )

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.Mic,
                                contentDescription = null,
                                tint = Color(0xFFFFF176),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Rekaman & Terjemahan Suara AI",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "Folder: ${File(parentDirPath).name} · Target: ${
                                if (useCustomLanguage && customLanguageInput.isNotBlank()) customLanguageInput.trim()
                                else targetLanguage.label
                            }",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (isRecording) {
                                recorder.cancelAndDelete()
                                isRecording = false
                            }
                            stopPlayback()
                            stopTts()
                            onBack()
                        },
                        modifier = Modifier.testTag("voice_rec_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = headerColor)
            )
        }
    ) { innerPadding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // 1. Target Language Picker Strip
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Translate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Terjemahkan Langsung ke Bahasa:",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        VoiceTargetLanguage.entries.forEach { lang ->
                            val selected = !useCustomLanguage && targetLanguage == lang
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    useCustomLanguage = false
                                    targetLanguage = lang
                                    if (originalTranscript.isNotBlank() && !isRecording && !isTranslating) {
                                        runRetranslateOnly(lang)
                                    }
                                },
                                label = { Text(lang.label, fontSize = 12.sp) },
                                modifier = Modifier.testTag("voice_lang_${lang.code}")
                            )
                        }
                        FilterChip(
                            selected = useCustomLanguage,
                            onClick = { useCustomLanguage = true },
                            label = { Text("Bahasa Lainnya...", fontSize = 12.sp) }
                        )
                    }

                    if (useCustomLanguage) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = customLanguageInput,
                                onValueChange = { customLanguageInput = it },
                                label = { Text("Ketik bahasa (mis. Italia, Belanda, Bali)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            if (originalTranscript.isNotBlank() && customLanguageInput.isNotBlank()) {
                                FilledTonalButton(
                                    onClick = { runRetranslateOnly(targetLanguage, customLanguageInput.trim()) },
                                    enabled = !isTranslating
                                ) {
                                    Text("Terjemah")
                                }
                            }
                        }
                    } else {
                        // Offline ML Kit language pack status + 1-tap prefetch
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = if (offlinePackReady) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                                contentDescription = null,
                                tint = if (offlinePackReady) StudioTealColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (offlinePackReady) {
                                    "Paket Terjemahan Offline ${targetLanguage.label} siap (tanpa internet)"
                                } else {
                                    "Unduh paket offline ${targetLanguage.label} (~30 MB, sekali saja)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            if (!offlinePackReady) {
                                OutlinedButton(
                                    enabled = !isDownloadingPack,
                                    onClick = {
                                        isDownloadingPack = true
                                        scope.launch {
                                            val dlRes = OfflineAiCoreEngine.downloadTranslationModel(targetLanguage.code)
                                            val ok = dlRes.isSuccess
                                            offlinePackReady = ok
                                            isDownloadingPack = false
                                            statusMessage = if (ok) {
                                                "Paket terjemahan offline ${targetLanguage.label} siap digunakan tanpa internet!"
                                            } else {
                                                dlRes.exceptionOrNull()?.message
                                                    ?: "Gagal mengunduh paket offline. Pastikan terhubung internet saat mengunduh pertama kali."
                                            }
                                        }
                                    }
                                ) {
                                    if (isDownloadingPack) {
                                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                                    } else {
                                        Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (isDownloadingPack) "Mengunduh..." else "Unduh", fontSize = 11.5.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 2. Voice Recorder Studio Card (with Live Waveform & Playback)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    if (existingAudioPath == null) {
                        OutlinedTextField(
                            value = recordingBaseName,
                            onValueChange = { recordingBaseName = it },
                            label = { Text("Nama File Rekaman") },
                            enabled = !isRecording,
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("voice_rec_filename_input")
                        )
                    }

                    // Live Waveform Visualizer
                    val activeBarColor = if (isRecording && !isPaused) StudioRecordingColor else MaterialTheme.colorScheme.primary
                    val idleBarColor = MaterialTheme.colorScheme.outlineVariant
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(82.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val count = waveformBars.size.coerceAtLeast(1)
                            val slotW = size.width / count
                            val barW = (slotW * 0.56f).coerceIn(4f, 12f)
                            val centerY = size.height / 2f
                            waveformBars.forEachIndexed { idx, amp ->
                                val h = (amp * size.height * 0.9f).coerceAtLeast(8f)
                                val left = idx * slotW + (slotW - barW) / 2f
                                drawRoundRect(
                                    color = if (isRecording) activeBarColor else idleBarColor,
                                    topLeft = Offset(left, centerY - h / 2f),
                                    size = Size(barW, h),
                                    cornerRadius = CornerRadius(6f, 6f)
                                )
                            }
                        }
                    }

                    // Timer + Status Pill
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = when {
                                isRecording && !isPaused -> StudioRecordingColor
                                isPaused -> Color(0xFFEF6C00)
                                recordedFile != null -> StudioTealColor
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Text(
                                text = when {
                                    isRecording && !isPaused -> "● MEREKAM"
                                    isPaused -> "DIJEDA"
                                    recordedFile != null -> "SIAP DITERJEMAHKAN"
                                    else -> "SIAP REKAM"
                                },
                                color = if (isRecording || isPaused || recordedFile != null) Color.White
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Text(
                            text = formatRecorderTimer(elapsedMs),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isRecording && !isPaused) StudioRecordingColor else MaterialTheme.colorScheme.onSurface
                        )
                    }

                    // Primary Record / Pause / Stop Controls
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (isOfflineDictating) {
                            Button(
                                onClick = {
                                    offlineSpeech.stopAndFinalize { finalText ->
                                        isOfflineDictating = false
                                        if (finalText.isNotBlank()) {
                                            originalTranscript = finalText
                                            detectedSourceLang = dictationSourceLang.label
                                            if (autoTranslateOnStop) {
                                                runRetranslateOnly(targetLanguage, effectiveCustomLangName())
                                            }
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = StudioTealColor),
                                shape = RoundedCornerShape(28.dp),
                                modifier = Modifier
                                    .height(56.dp)
                                    .testTag("voice_dictate_stop_btn")
                            ) {
                                Icon(Icons.Filled.Stop, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Selesai Dikte & Terjemah Offline", fontWeight = FontWeight.Bold)
                            }
                        } else if (isRecording) {
                            FilledIconButton(
                                onClick = {
                                    recorder.cancelAndDelete()
                                    isRecording = false
                                    isPaused = false
                                    elapsedMs = 0L
                                    statusMessage = "Rekaman dibatalkan."
                                },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                ),
                                modifier = Modifier
                                    .size(52.dp)
                                    .testTag("voice_rec_cancel_btn")
                            ) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Batal rekam")
                            }

                            FilledIconButton(
                                onClick = {
                                    if (isPaused) {
                                        if (recorder.resume()) isPaused = false
                                    } else {
                                        if (recorder.pause()) isPaused = true
                                    }
                                },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = Color(0xFFEF6C00),
                                    contentColor = Color.White
                                ),
                                modifier = Modifier
                                    .size(56.dp)
                                    .testTag("voice_rec_pause_btn")
                            ) {
                                Icon(
                                    imageVector = if (isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                    contentDescription = if (isPaused) "Lanjutkan rekam" else "Jeda rekam",
                                    modifier = Modifier.size(28.dp)
                                )
                            }

                            Button(
                                onClick = { finishRecording() },
                                colors = ButtonDefaults.buttonColors(containerColor = StudioTealColor),
                                shape = RoundedCornerShape(28.dp),
                                modifier = Modifier
                                    .height(56.dp)
                                    .testTag("voice_rec_stop_btn")
                            ) {
                                Icon(Icons.Filled.Stop, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Selesai & Terjemah", fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Button(
                                    onClick = { requestMicAndOfflineDictate() },
                                    colors = ButtonDefaults.buttonColors(containerColor = StudioTealColor),
                                    shape = RoundedCornerShape(30.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(54.dp)
                                        .testTag("voice_dictate_offline_btn")
                                ) {
                                    Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Dikte Langsung Offline (Tanpa Internet)",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                }
                                OutlinedButton(
                                    onClick = { requestMicAndRecord() },
                                    shape = RoundedCornerShape(30.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("voice_rec_start_btn")
                                ) {
                                    Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(20.dp), tint = StudioRecordingColor)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (recordedFile == null) "Rekam File Audio (.m4a) + AI" else "Rekam Ulang File Audio (.m4a)",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp
                                    )
                                }
                            }
                        }
                    }

                    // Auto-translate switch
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Langsung terjemahkan otomatis saat selesai rekam",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = autoTranslateOnStop,
                            onCheckedChange = { autoTranslateOnStop = it }
                        )
                    }

                    // Playback Preview for Recorded/Loaded Audio
                    recordedFile?.let { audioFile ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FilledIconButton(
                                        onClick = { toggleAudioPlayback() },
                                        modifier = Modifier
                                            .size(44.dp)
                                            .testTag("voice_rec_play_btn")
                                    ) {
                                        Icon(
                                            imageVector = if (isPlayingAudio) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                            contentDescription = if (isPlayingAudio) "Jeda putar" else "Putar rekaman"
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = audioFile.name,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = FileFormatters.formatBytes(audioFile.length()),
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = { runTranscribeAndTranslate(audioFile) },
                                        enabled = !isTranslating,
                                        modifier = Modifier.testTag("voice_rec_translate_now_btn")
                                    ) {
                                        Icon(Icons.Filled.AutoAwesome, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Terjemahkan", fontSize = 12.sp)
                                    }
                                }
                                if (playDurationMs > 1L) {
                                    Slider(
                                        value = playPositionMs.toFloat().coerceIn(0f, playDurationMs.toFloat()),
                                        onValueChange = { pos ->
                                            playPositionMs = pos.toLong()
                                            runCatching { mediaPlayer?.seekTo(pos.toInt()) }
                                        },
                                        valueRange = 0f..playDurationMs.toFloat(),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Loading Indicator
            if (isTranslating) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Column {
                            Text(
                                text = "Gemini AI sedang mendengarkan & menerjemahkan...",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Membuat transkrip asli dan teks terjemahan sesuai bahasa pilihan Anda.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            )
                        }
                    }
                }
            }

            // Error / Permission Notice
            errorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.ErrorOutline, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                            Spacer(Modifier.width(8.dp))
                            Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                        if (permissionDeniedNote) {
                            OutlinedButton(onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }) {
                                Text("Minta Izin Mikrofon Lagi")
                            }
                        } else if (recordedFile != null && !isTranslating) {
                            OutlinedButton(onClick = { recordedFile?.let { runTranscribeAndTranslate(it) } }) {
                                Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Coba Terjemahkan Lagi")
                            }
                        }
                    }
                }
            }

            statusMessage?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                        Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                    }
                }
            }

            // 3. Translation & Original Transcript Results + Export to TXT / DOCX
            if (translatedText.isNotBlank() || originalTranscript.isNotBlank()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = StudioTealColor
                            ) {
                                Text(
                                    text = "${detectedSourceLang.ifBlank { "Auto" }} → $activeTranslatedLangLabel",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(
                                onClick = { speakTranslatedText() },
                                modifier = Modifier.testTag("voice_rec_tts_btn")
                            ) {
                                Icon(
                                    imageVector = if (isSpeakingTts) Icons.Filled.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = if (isSpeakingTts) "Hentikan suara" else "Bacakan hasil terjemahan",
                                    tint = StudioTealColor
                                )
                            }
                            IconButton(
                                onClick = {
                                    copyToClipboard(context, "Terjemahan AI", translatedText)
                                    statusMessage = "Teks terjemahan disalin ke clipboard."
                                },
                                modifier = Modifier.testTag("voice_rec_copy_tr_btn")
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Salin terjemahan")
                            }
                        }

                        if (summaryText.isNotBlank()) {
                            Text(
                                text = "Ringkasan: $summaryText",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        OutlinedTextField(
                            value = translatedText,
                            onValueChange = { translatedText = it },
                            label = { Text("Hasil Terjemahan ($activeTranslatedLangLabel) — bisa diedit") },
                            minLines = 4,
                            maxLines = 10,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("voice_rec_translated_field")
                        )

                        OutlinedTextField(
                            value = originalTranscript,
                            onValueChange = { originalTranscript = it },
                            label = { Text("Transkrip Suara Asli (${detectedSourceLang.ifBlank { "Asli" }})") },
                            minLines = 3,
                            maxLines = 8,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    translationCache.clear()
                                    runRetranslateOnly(targetLanguage, effectiveCustomLangName())
                                },
                                enabled = !isTranslating && originalTranscript.isNotBlank(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Terjemah Ulang", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    val combined = "=== TERJEMAHAN ($activeTranslatedLangLabel) ===\n$translatedText\n\n=== ASLI ($detectedSourceLang) ===\n$originalTranscript"
                                    copyToClipboard(context, "Transkrip & Terjemahan", combined)
                                    statusMessage = "Teks 2 bahasa disalin ke clipboard."
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Salin 2 Bahasa", fontSize = 12.sp)
                            }
                        }
                    }
                }

                // 4. Create Text / Document File from Translation
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Description, null, tint = StudioIdleColor, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Buat File Teks & Dokumen dari Terjemahan",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !includeOriginalInExport,
                                onClick = { includeOriginalInExport = false },
                                label = { Text("Terjemahan Saja", fontSize = 12.sp) }
                            )
                            FilterChip(
                                selected = includeOriginalInExport,
                                onClick = { includeOriginalInExport = true },
                                label = { Text("2 Bahasa (Terjemahan + Asli)", fontSize = 12.sp) }
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        AiVoiceTranslatorEngine.exportTranslationToDocument(
                                            destDir = File(parentDirPath),
                                            baseName = recordingBaseName,
                                            sourceLanguage = detectedSourceLang.ifBlank { "Otomatis" },
                                            targetLanguageLabel = activeTranslatedLangLabel,
                                            originalTranscript = originalTranscript,
                                            translatedText = translatedText,
                                            includeOriginal = includeOriginalInExport,
                                            asDocx = false
                                        ).onSuccess { saved ->
                                            lastExportedFile = saved
                                            statusMessage = "File teks berhasil dibuat: ${saved.name}"
                                            onFilesChanged()
                                        }.onFailure { err ->
                                            errorMessage = err.message ?: "Gagal menyimpan file TXT."
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = StudioTealColor),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("voice_rec_save_txt_btn")
                            ) {
                                Icon(Icons.Filled.Save, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Buat File .TXT")
                            }
                            Button(
                                onClick = {
                                    scope.launch {
                                        AiVoiceTranslatorEngine.exportTranslationToDocument(
                                            destDir = File(parentDirPath),
                                            baseName = recordingBaseName,
                                            sourceLanguage = detectedSourceLang.ifBlank { "Otomatis" },
                                            targetLanguageLabel = activeTranslatedLangLabel,
                                            originalTranscript = originalTranscript,
                                            translatedText = translatedText,
                                            includeOriginal = includeOriginalInExport,
                                            asDocx = true
                                        ).onSuccess { saved ->
                                            lastExportedFile = saved
                                            statusMessage = "Dokumen Word berhasil dibuat: ${saved.name}"
                                            onFilesChanged()
                                        }.onFailure { err ->
                                            errorMessage = err.message ?: "Gagal menyimpan file DOCX."
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1565C0)),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("voice_rec_save_docx_btn")
                            ) {
                                Icon(Icons.Filled.Description, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Buat .DOCX")
                            }
                        }

                        lastExportedFile?.let { file ->
                            OutlinedButton(
                                onClick = { onOpenGeneratedFile(file) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("voice_rec_open_exported_btn")
                            ) {
                                Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Buka ${file.name}")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun formatRecorderTimer(ms: Long): String {
    val totalTenths = (ms / 100L).coerceAtLeast(0L)
    val tenths = totalTenths % 10
    val totalSec = totalTenths / 10
    val sec = totalSec % 60
    val min = totalSec / 60
    return String.format(Locale.ROOT, "%02d:%02d.%d", min, sec, tenths)
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
}
