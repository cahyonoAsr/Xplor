package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.DocumentVoiceController
import com.example.data.DocumentVoiceSource
import com.example.data.VoiceDocFormat
import com.example.data.VoiceLanguageOption
import com.example.data.VoiceReadMode
import com.example.data.VoiceReaderUiState
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun rememberDocumentVoiceController(
    key: String,
    sourceProvider: () -> DocumentVoiceSource
): DocumentVoiceController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestProvider by rememberUpdatedState(sourceProvider)
    val controller = remember(key) {
        DocumentVoiceController(
            context = context,
            scope = scope,
            sourceProvider = { latestProvider() }
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    return controller
}

/**
 * Compact AI Voice Reader trigger button for TopAppBars across PDF, DOCX, PPTX, TXT, and Photo viewers.
 */
@Composable
fun AiVoiceTopBarButton(
    isActive: Boolean,
    isPlaying: Boolean,
    tint: Color = Color.White,
    activeBadgeColor: Color = Color(0xFFFFF176),
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.testTag("ai_voice_reader_btn")
    ) {
        if (isPlaying) {
            AnimatedVoiceWaveIcon(
                color = activeBadgeColor,
                modifier = Modifier.size(22.dp)
            )
        } else {
            Icon(
                imageVector = if (isActive) Icons.Filled.GraphicEq else Icons.Filled.RecordVoiceOver,
                contentDescription = "AI Pembaca Suara",
                tint = if (isActive) activeBadgeColor else tint
            )
        }
    }
}

/**
 * Combined Mini-Player Bar + Full AI Voice Studio ModalBottomSheet.
 * Drop this inside any document viewer's Scaffold or Column overlay.
 */
@Composable
fun AiVoiceReaderOverlayHost(
    controller: DocumentVoiceController,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    applyNavigationPadding: Boolean = false,
    modifier: Modifier = Modifier
) {
    val state by controller.state.collectAsStateWithLifecycle()

    AnimatedVisibility(
        visible = state.isActive,
        enter = expandVertically(tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
        exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(140)),
        modifier = modifier
    ) {
        AiVoiceMiniPlayerBar(
            state = state,
            accentColor = accentColor,
            applyNavigationPadding = applyNavigationPadding,
            onTogglePlayPause = controller::togglePlayPause,
            onPrevious = controller::previousSegment,
            onNext = controller::nextSegment,
            onCycleSpeed = {
                val nextRate = when {
                    state.speechRate < 0.9f -> 1.0f
                    state.speechRate < 1.15f -> 1.25f
                    state.speechRate < 1.4f -> 1.5f
                    state.speechRate < 1.75f -> 1.75f
                    else -> 0.8f
                }
                controller.setSpeechRate(nextRate)
            },
            onExpand = controller::openSheet,
            onClose = controller::stopAndClose,
            onRetry = { controller.startReading(mode = state.mode, fromCurrentPosition = true) }
        )
    }

    if (state.isSheetExpanded) {
        AiVoiceStudioBottomSheet(
            state = state,
            controller = controller,
            accentColor = accentColor,
            onDismiss = controller::collapseSheet
        )
    }
}

@Composable
private fun AiVoiceMiniPlayerBar(
    state: VoiceReaderUiState,
    accentColor: Color,
    applyNavigationPadding: Boolean,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCycleSpeed: () -> Unit,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    onRetry: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.28f)),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (applyNavigationPadding) Modifier.navigationBarsPadding() else Modifier)
            .testTag("ai_voice_mini_player")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (state.isPreparingAi || state.isStreamingMore) {
                LinearProgressIndicator(
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.16f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                )
            } else if (state.segments.isNotEmpty()) {
                LinearProgressIndicator(
                    progress = { state.progressFraction },
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.16f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onExpand)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                // Status visual orb
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.14f))
                ) {
                    when {
                        state.isPreparingAi -> {
                            CircularProgressIndicator(
                                color = accentColor,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        state.isPlaying -> {
                            AnimatedVoiceWaveIcon(color = accentColor, modifier = Modifier.size(20.dp))
                        }
                        else -> {
                            Icon(
                                imageVector = Icons.Filled.VolumeUp,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = accentColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "AI Suara · ${state.mode.shortLabel}",
                                color = accentColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                        if (state.currentPageLabel.isNotBlank()) {
                            Text(
                                text = state.currentPageLabel,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        if (state.segments.isNotEmpty()) {
                            Text(
                                text = "${state.currentSegmentIndex + 1}/${state.segments.size}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    val lineText = when {
                        state.errorMessage != null -> state.errorMessage
                        state.isPreparingAi -> state.preparingMessage.ifBlank { "AI sedang memproses tulisan..." }
                        state.currentSegment != null -> state.currentSegment!!.text
                        state.isCompleted -> "Selesai dibacakan · Ketuk putar ulang"
                        else -> "Siap membacakan ${state.docTitle}"
                    }
                    Text(
                        text = lineText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (state.errorMessage != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }

                if (state.errorMessage != null) {
                    IconButton(onClick = onRetry, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Coba lagi", tint = accentColor)
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onCycleSpeed)
                    ) {
                        Text(
                            text = "${"%.2f".format(state.speechRate).trimEnd('0').trimEnd('.')}x",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                    IconButton(onClick = onPrevious, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.SkipPrevious, contentDescription = "Segmen sebelumnya", modifier = Modifier.size(20.dp))
                    }
                    FilledIconButton(
                        onClick = onTogglePlayPause,
                        enabled = !state.isPreparingAi,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = accentColor,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("ai_voice_mini_play_btn")
                    ) {
                        Icon(
                            imageVector = when {
                                state.isPlaying -> Icons.Filled.Pause
                                state.isCompleted -> Icons.Filled.Replay
                                else -> Icons.Filled.PlayArrow
                            },
                            contentDescription = if (state.isPlaying) "Jeda" else "Putar",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.SkipNext, contentDescription = "Segmen berikutnya", modifier = Modifier.size(20.dp))
                    }
                }

                IconButton(onClick = onExpand, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.ExpandLess, contentDescription = "Buka panel AI Suara", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Tutup pembaca suara", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiVoiceStudioBottomSheet(
    state: VoiceReaderUiState,
    controller: DocumentVoiceController,
    accentColor: Color,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val transcriptListState = rememberLazyListState()
    var qaInput by remember { mutableStateOf("") }

    LaunchedEffect(state.currentSegmentIndex) {
        if (state.currentSegmentIndex in state.segments.indices) {
            runCatching { transcriptListState.animateScrollToItem(state.currentSegmentIndex) }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                    color = accentColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(44.dp)
                    ) {
                        if (state.isPlaying) {
                            AnimatedVoiceWaveIcon(color = accentColor, modifier = Modifier.size(24.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Filled.RecordVoiceOver,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AI Pembaca Suara Dokumen",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = accentColor.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(5.dp)
                        ) {
                            Text(
                                text = state.format.badge,
                                color = accentColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                        Text(
                            text = state.docTitle,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                TextButton(onClick = controller::stopAndClose) {
                    Text("Hentikan", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }

            // TTS unavailable / download voice pack warning
            if (state.ttsUnavailableReason != null || state.needsVoiceDataDownload) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = state.ttsUnavailableReason
                                ?: "Paket suara bahasa ini belum terpasang di perangkat. Suara cadangan digunakan.",
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        FilledTonalButton(
                            onClick = {
                                runCatching { context.startActivity(controller.buildInstallTtsDataIntent()) }
                            }
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Unduh / Aktifkan Data Suara Android", fontSize = 12.sp)
                        }
                    }
                }
            }

            // Transparent AI / TTS Error Banner
            if (state.errorMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = state.errorMessage,
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = { controller.startReading(mode = state.mode, fromCurrentPosition = true) }
                        ) {
                            Text("Coba Lagi", fontSize = 12.sp)
                        }
                    }
                }
            }

            // 4 Smart AI Reading Modes
            Text(
                text = "Mode Pembacaan AI",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                VoiceReadMode.entries.forEach { mode ->
                    val icon = when (mode) {
                        VoiceReadMode.READ_DOCUMENT -> Icons.Filled.VolumeUp
                        VoiceReadMode.AI_NARRATION -> Icons.Filled.AutoAwesome
                        VoiceReadMode.AI_SUMMARY -> Icons.Filled.Summarize
                        VoiceReadMode.AI_TRANSLATE -> Icons.Filled.Translate
                    }
                    FilterChip(
                        selected = state.mode == mode,
                        onClick = { controller.selectMode(mode) },
                        leadingIcon = {
                            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(mode.label, fontSize = 12.sp) },
                        modifier = Modifier.testTag("ai_voice_mode_${mode.name.lowercase()}")
                    )
                }
            }

            // Live Interactive Transcript Card (Tap any paragraph to jump!)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (state.isStreamingMore) {
                                "Naskah Suara (AI sedang memindai...)"
                            } else {
                                "Naskah Suara · Ketuk untuk lompat"
                            },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accentColor
                        )
                        if (state.segments.isNotEmpty()) {
                            Text(
                                text = "${state.currentSegmentIndex + 1} / ${state.segments.size}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))

                    when {
                        state.isPreparingAi -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 18.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = accentColor,
                                    strokeWidth = 3.dp,
                                    modifier = Modifier.size(24.dp)
                                )
                                Text(
                                    text = state.preparingMessage.ifBlank { "AI sedang memindai tulisan di dokumen..." },
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        state.segments.isEmpty() -> {
                            Text(
                                text = "Tekan Putar untuk mulai membacakan dokumen ini.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                        else -> {
                            LazyColumn(
                                state = transcriptListState,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 90.dp, max = 210.dp)
                            ) {
                                itemsIndexed(state.segments, key = { _, seg -> seg.id }) { idx, seg ->
                                    val isCurrent = idx == state.currentSegmentIndex
                                    Surface(
                                        color = if (isCurrent) accentColor.copy(alpha = 0.13f) else Color.Transparent,
                                        shape = RoundedCornerShape(10.dp),
                                        border = if (isCurrent) {
                                            BorderStroke(1.dp, accentColor.copy(alpha = 0.45f))
                                        } else null,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { controller.jumpToSegment(idx) }
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                                            if (seg.sourceLabel.isNotBlank()) {
                                                Text(
                                                    text = seg.sourceLabel,
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isCurrent) accentColor else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            val displayAnnotated = remember(
                                                seg.text,
                                                isCurrent,
                                                state.spokenWordStart,
                                                state.spokenWordEnd
                                            ) {
                                                buildAnnotatedString {
                                                    if (isCurrent &&
                                                        state.spokenWordStart in 0 until seg.text.length &&
                                                        state.spokenWordEnd in (state.spokenWordStart + 1)..seg.text.length
                                                    ) {
                                                        append(seg.text.substring(0, state.spokenWordStart))
                                                        withStyle(
                                                            SpanStyle(
                                                                background = accentColor.copy(alpha = 0.28f),
                                                                fontWeight = FontWeight.Bold,
                                                                color = accentColor
                                                            )
                                                        ) {
                                                            append(seg.text.substring(state.spokenWordStart, state.spokenWordEnd))
                                                        }
                                                        append(seg.text.substring(state.spokenWordEnd))
                                                    } else {
                                                        append(seg.text)
                                                    }
                                                }
                                            }
                                            Text(
                                                text = displayAnnotated,
                                                fontSize = 13.sp,
                                                lineHeight = 19.sp,
                                                fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                                                color = if (isCurrent) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Primary Playback Controls
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = { controller.jumpToSegment(0) },
                    enabled = state.segments.isNotEmpty()
                ) {
                    Icon(Icons.Filled.Replay, contentDescription = "Ulangi dari awal")
                }
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = controller::previousSegment,
                    enabled = state.segments.isNotEmpty(),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
                    ),
                    modifier = Modifier.size(46.dp)
                ) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Sebelumnya")
                }
                Spacer(Modifier.width(14.dp))
                FilledIconButton(
                    onClick = controller::togglePlayPause,
                    enabled = !state.isPreparingAi,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = accentColor,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .size(58.dp)
                        .testTag("ai_voice_sheet_play_btn")
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isPlaying) "Jeda" else "Putar",
                        modifier = Modifier.size(30.dp)
                    )
                }
                Spacer(Modifier.width(14.dp))
                FilledIconButton(
                    onClick = controller::nextSegment,
                    enabled = state.segments.isNotEmpty(),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
                    ),
                    modifier = Modifier.size(46.dp)
                ) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Berikutnya")
                }
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = { controller.startReading(mode = state.mode, fromCurrentPosition = true) },
                    enabled = !state.isPreparingAi
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Muat ulang AI")
                }
            }

            HorizontalDivider()

            // Speed & Pitch Studio Controls
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Kecepatan Suara", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${"%.2f".format(state.speechRate)}x",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = accentColor
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f).forEach { speed ->
                        val selected = kotlin.math.abs(state.speechRate - speed) < 0.05f
                        FilterChip(
                            selected = selected,
                            onClick = { controller.setSpeechRate(speed) },
                            label = {
                                Text(
                                    text = "${"%.2f".format(speed).trimEnd('0').trimEnd('.')}x",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp
                                )
                            }
                        )
                    }
                }
                Slider(
                    value = state.speechRate,
                    onValueChange = controller::setSpeechRate,
                    valueRange = 0.5f..2.0f,
                    colors = SliderDefaults.colors(thumbColor = accentColor, activeTrackColor = accentColor)
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Nada Suara (Pitch)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${"%.2f".format(state.pitch)}x",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Slider(
                    value = state.pitch,
                    onValueChange = controller::setPitch,
                    valueRange = 0.75f..1.35f,
                    colors = SliderDefaults.colors(thumbColor = accentColor, activeTrackColor = accentColor)
                )
            }

            // Language & Voice Picker
            Text("Bahasa Suara", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                VoiceLanguageOption.entries.forEach { lang ->
                    FilterChip(
                        selected = state.language == lang,
                        onClick = { controller.selectLanguage(lang) },
                        label = { Text(lang.label, fontSize = 12.sp) }
                    )
                }
            }

            if (state.availableVoices.isNotEmpty()) {
                Text("Pilihan Suara Perangkat", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    state.availableVoices.forEach { voice ->
                        FilterChip(
                            selected = state.selectedVoiceName == voice.name,
                            onClick = { controller.selectVoice(voice.name) },
                            label = { Text(voice.displayLabel, fontSize = 11.5.sp) }
                        )
                    }
                }
            }

            // Smart Format Options (PDF/Photo Auto-turn, DOCX/PPTX/TXT Embedded Photo OCR, PPTX Speaker Notes)
            if (state.format == VoiceDocFormat.PDF || state.format == VoiceDocFormat.IMAGE) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (state.format == VoiceDocFormat.PDF) {
                                "Otomatis lanjut halaman berikutnya"
                            } else {
                                "Otomatis lanjut foto berikutnya"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "AI langsung memindai halaman/foto berikutnya di latar belakang tanpa jeda",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.autoAdvancePage,
                        onCheckedChange = controller::setAutoAdvancePage
                    )
                }
            }

            if (state.format == VoiceDocFormat.DOCX ||
                state.format == VoiceDocFormat.PPTX ||
                state.format == VoiceDocFormat.TXT
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Baca tulisan di dalam foto/gambar (AI OCR)",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (state.detectedPhotoCount > 0) {
                                "Terdeteksi ${state.detectedPhotoCount} foto di dokumen ini — dibaca jelas oleh AI"
                            } else {
                                "Otomatis membaca teks jika dokumen berisi foto atau hasil scan"
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.scanEmbeddedPhotos,
                        onCheckedChange = controller::setScanEmbeddedPhotos
                    )
                }
            }

            if (state.format == VoiceDocFormat.PPTX) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Sertakan Catatan Pembicara (Speaker Notes)", fontSize = 13.sp)
                    Switch(
                        checked = state.includeSpeakerNotes,
                        onCheckedChange = controller::setIncludeSpeakerNotes
                    )
                }
            }

            // Sleep Timer
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Filled.Timer, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
                Text(
                    text = if (state.sleepRemainingSeconds > 0) {
                        val m = state.sleepRemainingSeconds / 60
                        val s = state.sleepRemainingSeconds % 60
                        "Timer Tidur · ${"%02d:%02d".format(m, s)}"
                    } else "Timer Tidur",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                listOf(0 to "Mati", 5 to "5 mnt", 10 to "10 mnt", 15 to "15 mnt", 30 to "30 mnt").forEach { (min, lbl) ->
                    FilterChip(
                        selected = state.sleepTimerMinutes == min,
                        onClick = { controller.setSleepTimer(min) },
                        label = { Text(lbl, fontSize = 11.5.sp) }
                    )
                }
            }

            HorizontalDivider()

            // Quick AI Voice Q&A about the open document/photo
            Text(
                text = "Tanya AI tentang Dokumen Ini (Dijawab dengan Suara)",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = qaInput,
                    onValueChange = { qaInput = it },
                    placeholder = { Text("Misal: Apa poin penting dokumen ini?", fontSize = 12.5.sp) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_voice_qa_input")
                )
                Button(
                    onClick = {
                        if (qaInput.isNotBlank()) {
                            controller.askDocumentQuestion(qaInput)
                            qaInput = ""
                        }
                    },
                    enabled = qaInput.isNotBlank() && !state.isAskingAi,
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                    modifier = Modifier.testTag("ai_voice_qa_send_btn")
                ) {
                    if (state.isAskingAi) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Tanya AI", modifier = Modifier.size(18.dp))
                    }
                }
            }

            if (state.aiQaAnswer != null) {
                Surface(
                    color = accentColor.copy(alpha = 0.09f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Jawaban AI: ${state.aiQaQuestion}",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = accentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = controller::clearQaAnswer,
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Tutup jawaban", modifier = Modifier.size(14.dp))
                            }
                        }
                        Text(
                            text = state.aiQaAnswer,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
            }
        }
    }
}

/**
 * Custom Compose Canvas animated equalizer waveform bars for live voice playback feedback.
 */
@Composable
fun AnimatedVoiceWaveIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "voice_wave_transition")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "voice_wave_phase"
    )

    Canvas(modifier = modifier) {
        val barCount = 4
        val gap = size.width * 0.12f
        val barW = (size.width - gap * (barCount - 1)) / barCount
        for (i in 0 until barCount) {
            val wave = (sin(phase + i * 1.15f) + 1f) * 0.5f
            val hFraction = 0.28f + 0.68f * wave
            val barH = size.height * hFraction
            val left = i * (barW + gap)
            val top = (size.height - barH) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(left, top),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}
