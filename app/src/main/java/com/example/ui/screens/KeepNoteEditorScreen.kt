package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AiDocumentVoiceService
import com.example.data.DocumentVisualExtractor
import com.example.data.DocumentVoiceSource
import com.example.data.ExtractedVisualItem
import com.example.data.VoiceDocFormat
import com.example.data.VoiceSegment
import com.example.ui.components.AiVoiceReaderOverlayHost
import com.example.ui.components.AiVoiceTopBarButton
import com.example.ui.components.rememberDocumentVoiceController
import com.example.ui.i18n.XplorStrings
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.ceil

private data class KeepNoteTheme(
    val id: String,
    val label: String,
    val background: Color,
    val barBg: Color,
    val textColor: Color,
    val mutedColor: Color,
    val accentColor: Color,
    val swatch: Color
)

private val KeepNoteThemes = listOf(
    KeepNoteTheme(
        id = "keep_default",
        label = "Putih",
        background = Color(0xFFFFFFFF),
        barBg = Color(0xFFF6F7F9),
        textColor = Color(0xFF1F2328),
        mutedColor = Color(0xFF5F6368),
        accentColor = Color(0xFFF9AB00),
        swatch = Color(0xFFFFFFFF)
    ),
    KeepNoteTheme(
        id = "keep_yellow",
        label = "Kuning",
        background = Color(0xFFFFF8E1),
        barBg = Color(0xFFFFECB3),
        textColor = Color(0xFF2B2100),
        mutedColor = Color(0xFF795548),
        accentColor = Color(0xFFEF6C00),
        swatch = Color(0xFFFFF176)
    ),
    KeepNoteTheme(
        id = "keep_peach",
        label = "Persik",
        background = Color(0xFFFFF3E0),
        barBg = Color(0xFFFFE0B2),
        textColor = Color(0xFF331B00),
        mutedColor = Color(0xFF8D5A36),
        accentColor = Color(0xFFD84315),
        swatch = Color(0xFFFFCC80)
    ),
    KeepNoteTheme(
        id = "keep_mint",
        label = "Mint",
        background = Color(0xFFE8F5E9),
        barBg = Color(0xFFC8E6C9),
        textColor = Color(0xFF112915),
        mutedColor = Color(0xFF3E6B46),
        accentColor = Color(0xFF2E7D32),
        swatch = Color(0xFFA5D6A7)
    ),
    KeepNoteTheme(
        id = "keep_sky",
        label = "Langit",
        background = Color(0xFFE3F2FD),
        barBg = Color(0xFFBBDEFB),
        textColor = Color(0xFF0D2136),
        mutedColor = Color(0xFF45698A),
        accentColor = Color(0xFF1565C0),
        swatch = Color(0xFF90CAF9)
    ),
    KeepNoteTheme(
        id = "keep_lavender",
        label = "Lavender",
        background = Color(0xFFF3E5F5),
        barBg = Color(0xFFE1BEE7),
        textColor = Color(0xFF2A1233),
        mutedColor = Color(0xFF6A4875),
        accentColor = Color(0xFF7B1FA2),
        swatch = Color(0xFFCE93D8)
    ),
    KeepNoteTheme(
        id = "keep_rose",
        label = "Mawar",
        background = Color(0xFFFCE4EC),
        barBg = Color(0xFFF8BBD0),
        textColor = Color(0xFF33101E),
        mutedColor = Color(0xFF80475B),
        accentColor = Color(0xFFC2185B),
        swatch = Color(0xFFF48FB1)
    ),
    KeepNoteTheme(
        id = "keep_night",
        label = "Malam",
        background = Color(0xFF1D1F24),
        barBg = Color(0xFF262930),
        textColor = Color(0xFFECEFF4),
        mutedColor = Color(0xFF9AA3B2),
        accentColor = Color(0xFFFFCA28),
        swatch = Color(0xFF2C303A)
    )
)

private data class KeepChecklistItem(
    val id: Long,
    val text: String,
    val checked: Boolean
)

private fun parseChecklist(content: String): List<KeepChecklistItem> {
    if (content.isBlank()) return listOf(KeepChecklistItem(1L, "", false))
    var seq = 1L
    return content.lines().map { raw ->
        val trimmed = raw.trimStart()
        when {
            trimmed.startsWith("- [x] ", ignoreCase = true) ->
                KeepChecklistItem(seq++, trimmed.drop(6), true)
            trimmed.startsWith("[x] ", ignoreCase = true) ->
                KeepChecklistItem(seq++, trimmed.drop(4), true)
            trimmed.startsWith("☑ ") ->
                KeepChecklistItem(seq++, trimmed.drop(2), true)
            trimmed.startsWith("- [ ] ") ->
                KeepChecklistItem(seq++, trimmed.drop(6), false)
            trimmed.startsWith("[ ] ") ->
                KeepChecklistItem(seq++, trimmed.drop(4), false)
            trimmed.startsWith("☐ ") ->
                KeepChecklistItem(seq++, trimmed.drop(2), false)
            else ->
                KeepChecklistItem(seq++, raw, false)
        }
    }
}

private fun serializeChecklist(items: List<KeepChecklistItem>): String {
    return items.joinToString("\n") { item ->
        if (item.checked) "- [x] ${item.text}" else "- [ ] ${item.text}"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeepNoteEditorScreen(
    filePath: String,
    fileName: String,
    initialContent: String,
    encoding: String,
    strings: XplorStrings,
    onSave: (String) -> Unit,
    onOpenExternal: () -> Unit,
    onBack: () -> Unit
) {
    var sharedContent by remember(filePath, initialContent) { mutableStateOf(initialContent) }

    KeepNoteSurface(
        filePath = filePath,
        fileName = fileName,
        content = sharedContent,
        encoding = encoding,
        strings = strings,
        onContentChange = { sharedContent = it },
        onSave = { updated ->
            sharedContent = updated
            onSave(updated)
        },
        onOpenExternal = onOpenExternal,
        onBack = onBack
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeepNoteSurface(
    filePath: String,
    fileName: String,
    content: String,
    encoding: String,
    strings: XplorStrings,
    onContentChange: (String) -> Unit,
    onSave: (String) -> Unit,
    onOpenExternal: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val clipboardManager = LocalClipboardManager.current
    var savedSnapshot by remember(filePath) { mutableStateOf(content) }
    val isDirty = content != savedSnapshot

    var themeIndex by remember { mutableIntStateOf(0) }
    val activeTheme = KeepNoteThemes[themeIndex]

    val voiceController = rememberDocumentVoiceController(key = filePath) {
        object : DocumentVoiceSource {
            override val filePath: String = filePath
            override val fileName: String = fileName
            override val format: VoiceDocFormat = VoiceDocFormat.TXT
            override fun getPlainTextForAi(includeNotes: Boolean): String = content
            override fun buildDirectSegments(startIndex: Int, includeNotes: Boolean): List<VoiceSegment> {
                return AiDocumentVoiceService.buildPlainTextSegments(content)
            }
            override suspend fun extractEmbeddedVisuals(): List<ExtractedVisualItem> {
                return DocumentVisualExtractor.extractTxtVisualImages(filePath, content)
            }
        }
    }
    val voiceState by voiceController.state.collectAsStateWithLifecycle()

    val animBg by animateColorAsState(
        targetValue = activeTheme.background,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "keep_bg_anim"
    )
    val animBarBg by animateColorAsState(
        targetValue = activeTheme.barBg,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "keep_bar_anim"
    )
    val animText by animateColorAsState(
        targetValue = activeTheme.textColor,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "keep_text_anim"
    )
    val animMuted by animateColorAsState(
        targetValue = activeTheme.mutedColor,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "keep_muted_anim"
    )

    val initialHasChecklist = remember(filePath) {
        content.lines().any { l ->
            val t = l.trimStart()
            t.startsWith("- [ ] ") || t.startsWith("- [x] ", ignoreCase = true) || t.startsWith("[ ] ") || t.startsWith("[x] ", ignoreCase = true)
        }
    }
    var checklistMode by remember(filePath) { mutableStateOf(initialHasChecklist) }
    var checklistItems by remember(filePath) { mutableStateOf(parseChecklist(content)) }
    var nextItemId by remember(filePath) { mutableStateOf((checklistItems.maxOfOrNull { it.id } ?: 1L) + 1L) }

    var showPaletteBar by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var fontSizeSp by remember { mutableFloatStateOf(16f) }
    var copiedNotice by remember { mutableStateOf(false) }

    val undoStack = remember(filePath) { mutableStateListOf<String>() }
    val redoStack = remember(filePath) { mutableStateListOf<String>() }

    fun pushTextEdit(updated: String) {
        if (updated != content) {
            if (undoStack.lastOrNull() != content) {
                undoStack.add(content)
                if (undoStack.size > 40) undoStack.removeAt(0)
            }
            redoStack.clear()
            onContentChange(updated)
        }
    }

    fun syncChecklist(updatedItems: List<KeepChecklistItem>) {
        checklistItems = updatedItems
        pushTextEdit(serializeChecklist(updatedItems))
    }

    val wordCount by remember(content) {
        derivedStateOf {
            content.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        }
    }
    val lineCount by remember(content) {
        derivedStateOf {
            if (content.isEmpty()) 1 else content.count { it == '\n' } + 1
        }
    }
    val readMinutes = remember(wordCount) { ceil(wordCount / 200.0).toInt().coerceAtLeast(1) }
    val searchHits by remember(content, searchQuery) {
        derivedStateOf {
            if (searchQuery.isBlank()) 0
            else {
                var count = 0
                var idx = content.indexOf(searchQuery, 0, ignoreCase = true)
                while (idx >= 0) {
                    count++
                    idx = content.indexOf(searchQuery, idx + searchQuery.length, ignoreCase = true)
                }
                count
            }
        }
    }

    var showAiStudySheet by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = animBg,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = activeTheme.accentColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.StickyNote2,
                                contentDescription = null,
                                tint = activeTheme.accentColor,
                                modifier = Modifier
                                    .padding(6.dp)
                                    .size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f, fill = false)) {
                            Text(
                                text = fileName.substringBeforeLast('.').ifBlank { fileName },
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = animText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isDirty) "$fileName · Belum disimpan" else "$fileName · Keep Catatan",
                                fontSize = 11.sp,
                                color = if (isDirty) activeTheme.accentColor else animMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("keep_back_btn")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = animText
                        )
                    }
                },
                actions = {
                    AiVoiceTopBarButton(
                        isActive = voiceState.isActive,
                        isPlaying = voiceState.isPlaying,
                        tint = animText,
                        activeBadgeColor = activeTheme.accentColor,
                        onClick = {
                            if (voiceState.isActive) voiceController.openSheet()
                            else voiceController.openAndStart(expandSheet = false)
                        }
                    )
                    IconButton(
                        onClick = { showAiStudySheet = true },
                        modifier = Modifier.testTag("keep_ai_study_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Psychology,
                            contentDescription = "AI Mind Map, Kuis & Sensor Privasi",
                            tint = activeTheme.accentColor
                        )
                    }
                    IconButton(
                        onClick = onOpenExternal,
                        modifier = Modifier.testTag("keep_open_external_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "Buka di aplikasi lain",
                            tint = animText
                        )
                    }
                    IconButton(
                        onClick = {
                            onSave(content)
                            savedSnapshot = content
                        },
                        modifier = Modifier.testTag("editor_save_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Save,
                            contentDescription = stringResource(R.string.cd_save),
                            tint = if (isDirty) activeTheme.accentColor else animMuted
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = animBg,
                    titleContentColor = animText
                )
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
            ) {
                AiVoiceReaderOverlayHost(
                    controller = voiceController,
                    accentColor = activeTheme.accentColor,
                    applyNavigationPadding = false
                )
                // Animated Keep Color Swatch Drawer
                AnimatedVisibility(
                    visible = showPaletteBar,
                    enter = expandVertically(tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(140))
                ) {
                    Surface(color = animBarBg, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            KeepNoteThemes.forEachIndexed { idx, theme ->
                                val selected = idx == themeIndex
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(theme.swatch)
                                        .border(
                                            width = if (selected) 2.5.dp else 1.dp,
                                            color = if (selected) activeTheme.accentColor else animMuted.copy(alpha = 0.35f),
                                            shape = CircleShape
                                        )
                                        .clickable { themeIndex = idx }
                                        .testTag("keep_color_${theme.id}")
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = theme.label,
                                            tint = if (theme.id == "keep_night") Color.White else Color(0xFF1F2328),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = animMuted.copy(alpha = 0.16f))

                // Google Keep Bottom Action Bar
                Surface(color = animBarBg, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        IconButton(
                            onClick = {
                                if (!checklistMode) {
                                    checklistItems = parseChecklist(content)
                                    nextItemId = (checklistItems.maxOfOrNull { it.id } ?: 1L) + 1L
                                    checklistMode = true
                                } else {
                                    checklistMode = false
                                }
                            },
                            modifier = Modifier.testTag("keep_checklist_toggle")
                        ) {
                            Icon(
                                imageVector = if (checklistMode) Icons.Filled.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                                contentDescription = "Mode Daftar Centang",
                                tint = if (checklistMode) activeTheme.accentColor else animText
                            )
                        }
                        IconButton(
                            onClick = { showPaletteBar = !showPaletteBar },
                            modifier = Modifier.testTag("keep_palette_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Palette,
                                contentDescription = "Warna Catatan",
                                tint = if (showPaletteBar) activeTheme.accentColor else animText
                            )
                        }
                        IconButton(
                            onClick = { showSearchBar = !showSearchBar },
                            modifier = Modifier.testTag("keep_search_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = "Cari teks",
                                tint = if (showSearchBar) activeTheme.accentColor else animText
                            )
                        }
                        IconButton(
                            onClick = {
                                fontSizeSp = when {
                                    fontSizeSp < 16f -> 16f
                                    fontSizeSp < 19f -> 19f
                                    else -> 14f
                                }
                            },
                            modifier = Modifier.testTag("keep_font_size_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FormatSize,
                                contentDescription = "Ukuran Teks",
                                tint = animText
                            )
                        }
                        IconButton(
                            onClick = {
                                if (undoStack.isNotEmpty()) {
                                    redoStack.add(content)
                                    val prev = undoStack.removeAt(undoStack.lastIndex)
                                    onContentChange(prev)
                                    if (checklistMode) checklistItems = parseChecklist(prev)
                                }
                            },
                            enabled = undoStack.isNotEmpty()
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Undo,
                                contentDescription = "Undo",
                                tint = if (undoStack.isNotEmpty()) animText else animMuted.copy(alpha = 0.35f)
                            )
                        }
                        IconButton(
                            onClick = {
                                if (redoStack.isNotEmpty()) {
                                    undoStack.add(content)
                                    val next = redoStack.removeAt(redoStack.lastIndex)
                                    onContentChange(next)
                                    if (checklistMode) checklistItems = parseChecklist(next)
                                }
                            },
                            enabled = redoStack.isNotEmpty()
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Redo,
                                contentDescription = "Redo",
                                tint = if (redoStack.isNotEmpty()) animText else animMuted.copy(alpha = 0.35f)
                            )
                        }

                        Spacer(Modifier.weight(1f))

                        Text(
                            text = if (copiedNotice) "Disalin!" else "$wordCount kata · ${readMinutes}m",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = if (copiedNotice) activeTheme.accentColor else animMuted,
                            maxLines = 1
                        )

                        IconButton(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(content))
                                copiedNotice = true
                            },
                            modifier = Modifier.testTag("keep_copy_all_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = "Salin semua",
                                tint = animMuted,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(animBg)
        ) {
            // Smooth inline Search Bar
            AnimatedVisibility(
                visible = showSearchBar,
                enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(160)) + fadeOut(tween(140))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(animBarBg)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Cari kata di catatan...", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("keep_search_input")
                    )
                    if (searchQuery.isNotBlank()) {
                        Text(
                            text = "$searchHits hasil",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = activeTheme.accentColor
                        )
                    }
                    IconButton(onClick = {
                        searchQuery = ""
                        showSearchBar = false
                    }) {
                        Icon(Icons.Filled.Close, contentDescription = "Tutup", tint = animText)
                    }
                }
            }

            // Main Note Body: Smoothly switches between Keep Note Text & Keep Checklist
            AnimatedContent(
                targetState = checklistMode,
                transitionSpec = {
                    fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(150, easing = FastOutSlowInEasing))
                },
                label = "keep_mode_anim",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { isChecklist ->
                if (isChecklist) {
                    val doneCount = checklistItems.count { it.checked }
                    val totalCount = checklistItems.size.coerceAtLeast(1)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 680.dp)
                            .align(Alignment.CenterHorizontally)
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Daftar Centang · $doneCount/$totalCount selesai",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = animMuted
                            )
                            TextButton(
                                onClick = {
                                    val newItem = KeepChecklistItem(nextItemId++, "", false)
                                    syncChecklist(checklistItems + newItem)
                                },
                                modifier = Modifier.testTag("keep_add_item_btn")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Tambah Item")
                            }
                        }
                        LinearProgressIndicator(
                            progress = { doneCount.toFloat() / totalCount.toFloat() },
                            color = activeTheme.accentColor,
                            trackColor = animMuted.copy(alpha = 0.18f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                        )
                        Spacer(Modifier.height(10.dp))

                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            itemsIndexed(checklistItems, key = { _, item -> item.id }) { idx, item ->
                                val matchesFilter = searchQuery.isBlank() ||
                                    item.text.contains(searchQuery, ignoreCase = true)
                                if (matchesFilter) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                if (item.checked) animBarBg.copy(alpha = 0.55f)
                                                else Color.Transparent
                                            )
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    ) {
                                        Checkbox(
                                            checked = item.checked,
                                            onCheckedChange = { checked ->
                                                val updated = checklistItems.toMutableList()
                                                updated[idx] = item.copy(checked = checked)
                                                syncChecklist(updated)
                                            },
                                            colors = CheckboxDefaults.colors(
                                                checkedColor = activeTheme.accentColor,
                                                uncheckedColor = animMuted
                                            )
                                        )
                                        BasicTextField(
                                            value = item.text,
                                            onValueChange = { txt ->
                                                val updated = checklistItems.toMutableList()
                                                updated[idx] = item.copy(text = txt)
                                                syncChecklist(updated)
                                            },
                                            textStyle = TextStyle(
                                                fontSize = fontSizeSp.sp,
                                                lineHeight = (fontSizeSp * 1.45f).sp,
                                                color = if (item.checked) animMuted else animText,
                                                textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None
                                            ),
                                            cursorBrush = SolidColor(activeTheme.accentColor),
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(vertical = 8.dp)
                                        )
                                        IconButton(
                                            onClick = {
                                                val updated = checklistItems.toMutableList().apply { removeAt(idx) }
                                                syncChecklist(updated.ifEmpty { listOf(KeepChecklistItem(nextItemId++, "", false)) })
                                            },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Hapus item",
                                                tint = animMuted.copy(alpha = 0.7f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    ) {
                        // Subtle metadata pill like Google Keep
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(bottom = 12.dp)
                        ) {
                            Surface(
                                color = animBarBg,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Article,
                                        contentDescription = null,
                                        tint = animMuted,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "$lineCount baris · $encoding",
                                        fontSize = 11.sp,
                                        color = animMuted
                                    )
                                }
                            }
                            Surface(
                                color = activeTheme.accentColor.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        checklistItems = parseChecklist(content)
                                        nextItemId = (checklistItems.maxOfOrNull { it.id } ?: 1L) + 1L
                                        checklistMode = true
                                    }
                            ) {
                                Text(
                                    text = "+ Ubah ke Checklist",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = activeTheme.accentColor,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Box(modifier = Modifier.fillMaxWidth()) {
                            if (content.isEmpty()) {
                                Text(
                                    text = "Tulis catatan Anda di sini...",
                                    fontSize = fontSizeSp.sp,
                                    color = animMuted.copy(alpha = 0.6f)
                                )
                            }
                            BasicTextField(
                                value = content,
                                onValueChange = {
                                    copiedNotice = false
                                    pushTextEdit(it)
                                },
                                textStyle = TextStyle(
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.55f).sp,
                                    color = animText
                                ),
                                cursorBrush = SolidColor(activeTheme.accentColor),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("text_editor_field")
                            )
                        }
                        Spacer(Modifier.height(120.dp))
                    }
                }
            }
        }
    }

    if (showAiStudySheet) {
        com.example.ui.components.AiStudyAndRedactorBottomSheet(
            filePath = filePath,
            documentTitle = fileName,
            loadSourceTextAndBitmaps = {
                val visuals = com.example.data.DocumentVisualExtractor.extractTxtVisualImages(filePath, content)
                    .take(3).map { it.bitmap }
                content to visuals
            },
            onDismiss = { showAiStudySheet = false }
        )
    }
}
