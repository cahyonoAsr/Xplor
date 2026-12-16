package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.DetectedChapterCandidate
import com.example.data.DocumentReadingState
import com.example.data.ReadingChapterMarker
import com.example.ui.theme.JetBrainsMonoFontFamily

val ReadingReadGreen = Color(0xFF2E7D32)
val ReadingReadGreenLight = Color(0xFF4CAF50)

@Composable
fun ReadingMarkerTopBarButton(
    readingState: DocumentReadingState?,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    val hasProgress = readingState?.hasAnyProgress == true
    val isDone = readingState?.isCompleted == true
    Box(contentAlignment = Alignment.Center) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.testTag("doc_reading_marker_btn")
        ) {
            Icon(
                imageVector = if (hasProgress) Icons.Filled.BookmarkAdded else Icons.Filled.BookmarkBorder,
                contentDescription = "Penanda Bacaan & Bab",
                tint = if (isDone) Color(0xFFA5D6A7) else tint
            )
        }
        if (hasProgress) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 8.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(ReadingReadGreenLight)
            )
        }
    }
}

@Composable
fun ReadingStatusRibbon(
    readingState: DocumentReadingState?,
    currentPositionIndex: Int,
    totalUnits: Int,
    unitLabel: String,
    accentColor: Color,
    isCurrentUnitRead: Boolean,
    onQuickMarkNextChapter: (String) -> Unit,
    onToggleCurrentUnitRead: () -> Unit,
    onJumpToLastRead: () -> Unit,
    onOpenSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val nextBabTitle = readingState?.nextSuggestedChapterTitle ?: "Bab 1"
    val lastReadChapter = readingState?.lastReadChapter
    val lastSavedPos = readingState?.lastPositionIndex ?: 0
    val progressPct = readingState?.progressPercent ?: 0
    val isCompleted = readingState?.isCompleted == true
    val showResumeButton = lastSavedPos > 0 && kotlin.math.abs(lastSavedPos - currentPositionIndex) >= 1

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("reading_status_ribbon")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                // Status summary (clickable to open full chapter list)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenSheet)
                        .padding(vertical = 2.dp, horizontal = 4.dp)
                        .testTag("reading_status_open_sheet")
                ) {
                    Icon(
                        imageVector = if (isCompleted || lastReadChapter != null || isCurrentUnitRead) {
                            Icons.Filled.CheckCircle
                        } else {
                            Icons.Filled.MenuBook
                        },
                        contentDescription = "Status bacaan",
                        tint = if (isCompleted || lastReadChapter != null || isCurrentUnitRead) ReadingReadGreen else accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        val headline = when {
                            isCompleted -> "Dokumen Selesai Dibaca (100%)"
                            lastReadChapter != null -> "Sudah dibaca: ${lastReadChapter.title} (${readingState.readChapterCount} bab · $progressPct%)"
                            isCurrentUnitRead -> "$unitLabel ${currentPositionIndex + 1} sudah dibaca · $progressPct%"
                            readingState?.hasAnyProgress == true -> "Terakhir: $unitLabel ${lastSavedPos + 1}/$totalUnits ($progressPct%)"
                            else -> "Belum ditandai · $unitLabel ${currentPositionIndex + 1}/$totalUnits"
                        }
                        Text(
                            text = headline,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (showResumeButton) {
                    Surface(
                        color = accentColor.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onJumpToLastRead)
                            .testTag("reading_jump_last_btn")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FastForward,
                                contentDescription = "Lanjut terakhir",
                                tint = accentColor,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "Lanjut ${lastSavedPos + 1}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = accentColor
                            )
                        }
                    }
                }

                // Quick 1-tap toggle for current page/unit
                Surface(
                    color = if (isCurrentUnitRead) ReadingReadGreen.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onToggleCurrentUnitRead)
                        .testTag("reading_toggle_current_unit_btn")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (isCurrentUnitRead) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                            contentDescription = "Tandai posisi ini dibaca",
                            tint = if (isCurrentUnitRead) ReadingReadGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (isCurrentUnitRead) "Dibaca" else "$unitLabel ${currentPositionIndex + 1}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isCurrentUnitRead) ReadingReadGreen else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Quick 1-tap "Tandai Bab N"
                Surface(
                    color = ReadingReadGreen,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onQuickMarkNextChapter(nextBabTitle) }
                        .testTag("reading_quick_mark_bab_btn")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = "Tandai $nextBabTitle",
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            text = nextBabTitle,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
            }

            if (progressPct > 0) {
                LinearProgressIndicator(
                    progress = { (progressPct / 100f).coerceIn(0f, 1f) },
                    color = if (isCompleted) ReadingReadGreen else accentColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                )
            } else {
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingProgressSheet(
    fileName: String,
    readingState: DocumentReadingState?,
    currentPositionIndex: Int,
    totalUnits: Int,
    unitLabel: String,
    accentColor: Color,
    detectedChapters: List<DetectedChapterCandidate> = emptyList(),
    onAddChapterMarker: (title: String, note: String, positionIndex: Int) -> Unit,
    onToggleChapterRead: (chapterId: String) -> Unit,
    onDeleteChapter: (chapterId: String) -> Unit,
    onImportDetectedChapters: () -> Unit = {},
    onMarkUpToCurrentRead: () -> Unit,
    onToggleDocumentCompleted: (Boolean) -> Unit,
    onJumpToPosition: (Int) -> Unit,
    onResetProgress: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val suggestedTitle = readingState?.nextSuggestedChapterTitle ?: "Bab 1"
    var chapterTitleInput by remember(suggestedTitle) { mutableStateOf(suggestedTitle) }
    var chapterNoteInput by remember { mutableStateOf("") }

    val chapters = readingState?.chapters.orEmpty()
    val progressPct = readingState?.progressPercent ?: 0
    val isCompleted = readingState?.isCompleted == true
    val lastPos = readingState?.lastPositionIndex ?: 0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Filled.BookmarkAdded,
                    contentDescription = null,
                    tint = ReadingReadGreen,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Penanda Bacaan & Daftar Bab",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isCompleted) ReadingReadGreen else accentColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "$progressPct%",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = if (isCompleted) Color.White else accentColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Progress summary + quick actions
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Posisi sekarang: $unitLabel ${currentPositionIndex + 1} / $totalUnits",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${readingState?.readChapterCount ?: 0}/${chapters.size} bab dibaca",
                            style = MaterialTheme.typography.labelMedium,
                            color = ReadingReadGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (progressPct / 100f).coerceIn(0f, 1f) },
                        color = ReadingReadGreen,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilledTonalButton(
                            onClick = {
                                onMarkUpToCurrentRead()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sheet_mark_up_to_current_btn")
                        ) {
                            Icon(Icons.Filled.DoneAll, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Dibaca s/d $unitLabel ${currentPositionIndex + 1}", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { onToggleDocumentCompleted(!isCompleted) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("sheet_toggle_completed_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = if (isCompleted) ReadingReadGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (isCompleted) "Selesai ✓" else "Tandai Selesai", fontSize = 11.sp)
                        }
                    }
                    if (lastPos > 0 && lastPos != currentPositionIndex) {
                        TextButton(
                            onClick = {
                                onJumpToPosition(lastPos)
                                onDismiss()
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier.testTag("sheet_jump_last_pos_btn")
                        ) {
                            Icon(Icons.Filled.FastForward, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Lompat ke posisi terakhir dibaca ($unitLabel ${lastPos + 1})")
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Add new Bab / Chapter marker at current position
            Text(
                text = "Tandai Bab / Bagian di $unitLabel ${currentPositionIndex + 1}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = chapterTitleInput,
                    onValueChange = { chapterTitleInput = it },
                    singleLine = true,
                    label = { Text("Nama Bab (mis. Bab 1)") },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("sheet_chapter_title_input")
                )
                Button(
                    onClick = {
                        onAddChapterMarker(
                            chapterTitleInput.ifBlank { suggestedTitle },
                            chapterNoteInput,
                            currentPositionIndex
                        )
                        chapterNoteInput = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ReadingReadGreen),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                    modifier = Modifier.testTag("sheet_save_chapter_btn")
                ) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Tandai")
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = chapterNoteInput,
                onValueChange = { chapterNoteInput = it },
                singleLine = true,
                placeholder = { Text("Catatan opsional (mis. Lanjut halaman berikutnya)", fontSize = 12.sp) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sheet_chapter_note_input")
            )

            if (detectedChapters.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onImportDetectedChapters,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sheet_auto_detect_chapters_btn")
                ) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Deteksi Otomatis ${detectedChapters.size} Bab / Judul dari Dokumen")
                }
            }

            Spacer(Modifier.height(12.dp))

            // Chapter list
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Daftar Bab & Penanda (${chapters.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                if (readingState?.hasAnyProgress == true) {
                    TextButton(
                        onClick = onResetProgress,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        modifier = Modifier.testTag("sheet_reset_progress_btn")
                    ) {
                        Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Reset", fontSize = 11.5.sp)
                    }
                }
            }

            if (chapters.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = "Belum ada penanda bab. Ketuk \"Tandai\" di atas untuk menandai Bab 1, Bab 2, dan seterusnya agar bacaan tidak terulang.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .padding(top = 6.dp)
                ) {
                    items(chapters, key = { it.id }) { chapter ->
                        ChapterMarkerRow(
                            chapter = chapter,
                            isCurrent = chapter.positionIndex == currentPositionIndex,
                            onToggleRead = { onToggleChapterRead(chapter.id) },
                            onJump = {
                                onJumpToPosition(chapter.positionIndex)
                                onDismiss()
                            },
                            onDelete = { onDeleteChapter(chapter.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterMarkerRow(
    chapter: ReadingChapterMarker,
    isCurrent: Boolean,
    onToggleRead: () -> Unit,
    onJump: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = when {
            chapter.isRead -> ReadingReadGreen.copy(alpha = 0.11f)
            isCurrent -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (isCurrent) 1.25.dp else 0.75.dp,
            color = if (chapter.isRead) ReadingReadGreen.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onJump)
            .testTag("chapter_marker_row_${chapter.title}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            Checkbox(
                checked = chapter.isRead,
                onCheckedChange = { onToggleRead() },
                modifier = Modifier.testTag("chapter_checkbox_${chapter.title}")
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = chapter.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = if (chapter.isRead) TextDecoration.LineThrough else TextDecoration.None,
                        color = if (chapter.isRead) ReadingReadGreen else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (chapter.isRead) ReadingReadGreen else MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = if (chapter.isRead) "Sudah Dibaca · ${chapter.positionLabel}" else chapter.positionLabel,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (chapter.isRead) Color.White else MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (chapter.note.isNotBlank()) {
                    Text(
                        text = chapter.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "Hapus penanda ${chapter.title}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
