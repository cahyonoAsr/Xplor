package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatAlignJustify
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AiDocumentVoiceService
import com.example.data.DocAlignment
import com.example.data.DocListType
import com.example.data.DocParagraph
import com.example.data.DocumentVisualExtractor
import com.example.data.DocumentVoiceSource
import com.example.data.ExtractedVisualItem
import com.example.data.ReadingProgressRepository
import com.example.data.VoiceDocFormat
import com.example.data.VoiceSegment
import com.example.ui.components.AiVoiceReaderOverlayHost
import com.example.ui.components.AiVoiceTopBarButton
import com.example.ui.components.ReadingMarkerTopBarButton
import com.example.ui.components.ReadingProgressSheet
import com.example.ui.components.ReadingReadGreen
import com.example.ui.components.ReadingStatusRibbon
import com.example.ui.components.rememberDocumentVoiceController
import com.example.ui.i18n.XplorStrings
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val WpsBlue = Color(0xFF1F5BD8)
private val WpsBlueDark = Color(0xFF1643A3)

private enum class PaperTheme(val label: String, val deskBg: Color, val paperBg: Color, val defaultText: Color) {
    WHITE("Putih", Color(0xFFE7ECF2), Color(0xFFFFFFFF), Color(0xFF1B2430)),
    SEPIA("Sepia", Color(0xFFE2D8C4), Color(0xFFFBF5E6), Color(0xFF3E3022)),
    NIGHT("Malam", Color(0xFF10141A), Color(0xFF1C222B), Color(0xFFE2E8F0))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocxEditorScreen(
    filePath: String,
    fileName: String,
    initialParagraphs: List<DocParagraph>,
    strings: XplorStrings,
    onSaveDocx: (List<DocParagraph>) -> Unit,
    onExportPdf: (List<DocParagraph>) -> Unit,
    onOpenExternal: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val safeInit = remember(filePath, initialParagraphs) {
        initialParagraphs.ifEmpty { listOf(DocParagraph(id = 1L, text = "")) }
    }
    var paragraphs by remember(filePath, initialParagraphs) { mutableStateOf(safeInit) }
    var nextId by remember(filePath, initialParagraphs) {
        mutableLongStateOf((safeInit.maxOfOrNull { it.id } ?: 1L) + 1L)
    }
    var activeIndex by remember(filePath) { mutableIntStateOf(0) }
    var isEditMode by remember(filePath) { mutableStateOf(true) }
    var isDirty by remember(filePath) { mutableStateOf(false) }

    var undoStack by remember(filePath) { mutableStateOf<List<List<DocParagraph>>>(emptyList()) }
    var redoStack by remember(filePath) { mutableStateOf<List<List<DocParagraph>>>(emptyList()) }

    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var ribbonTab by remember { mutableIntStateOf(0) } // 0=Beranda, 1=Sisipkan, 2=Tampilan
    var paperTheme by remember { mutableStateOf(PaperTheme.WHITE) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var spokenParaIndex by remember(filePath) { mutableIntStateOf(-1) }

    val docListState = rememberLazyListState()
    val docScope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(context) {
        ReadingProgressRepository.ensureInitialized(context)
    }
    val allReadingProgress by ReadingProgressRepository.progressFlow.collectAsStateWithLifecycle()
    val readingState = allReadingProgress[filePath]
    var showReadingSheet by remember { mutableStateOf(false) }
    var hasAutoResumed by remember(filePath) { mutableStateOf(false) }

    val currentVisiblePara by remember {
        derivedStateOf { docListState.firstVisibleItemIndex.coerceIn(0, paragraphs.lastIndex.coerceAtLeast(0)) }
    }
    val detectedDocxChapters = remember(paragraphs) {
        ReadingProgressRepository.detectChaptersFromDocx(paragraphs)
    }

    // Auto-resume DOCX to last read paragraph
    LaunchedEffect(filePath, paragraphs.size) {
        if (!hasAutoResumed && paragraphs.size > 1) {
            hasAutoResumed = true
            val savedIdx = ReadingProgressRepository.getState(filePath)?.lastPositionIndex ?: 0
            if (savedIdx in 1 until paragraphs.size) {
                activeIndex = savedIdx
                docListState.scrollToItem(savedIdx)
            }
        }
    }

    // Auto-save reading position as user scrolls or taps paragraphs
    LaunchedEffect(currentVisiblePara, paragraphs.size, hasAutoResumed) {
        if (paragraphs.isNotEmpty() && (hasAutoResumed || paragraphs.size == 1)) {
            if (currentVisiblePara > 0 || readingState != null) {
                ReadingProgressRepository.updateLastPosition(
                    context = context,
                    filePath = filePath,
                    fileName = fileName,
                    unitLabel = "Par",
                    positionIndex = currentVisiblePara,
                    totalUnits = paragraphs.size
                )
            }
        }
    }

    val voiceController = rememberDocumentVoiceController(key = filePath) {
        object : DocumentVoiceSource {
            override val filePath: String = filePath
            override val fileName: String = fileName
            override val format: VoiceDocFormat = VoiceDocFormat.DOCX
            override fun getCurrentPageOrIndex(): Int = activeIndex.coerceIn(0, paragraphs.lastIndex.coerceAtLeast(0))
            override fun getTotalPages(): Int = paragraphs.size.coerceAtLeast(1)
            override fun getPlainTextForAi(includeNotes: Boolean): String {
                return paragraphs.filter { !it.isHorizontalRule && it.text.isNotBlank() }
                    .joinToString("\n\n") { it.text }
            }
            override fun buildDirectSegments(startIndex: Int, includeNotes: Boolean): List<VoiceSegment> {
                return AiDocumentVoiceService.buildDocxSegments(paragraphs)
            }
            override suspend fun extractEmbeddedVisuals(): List<ExtractedVisualItem> {
                return DocumentVisualExtractor.extractDocxEmbeddedImages(filePath)
            }
            override fun onHighlightSourceIndex(sourceIndex: Int) {
                spokenParaIndex = sourceIndex
                if (sourceIndex in paragraphs.indices) {
                    docScope.launch { docListState.animateScrollToItem(sourceIndex) }
                }
            }
        }
    }
    val voiceState by voiceController.state.collectAsStateWithLifecycle()
    var showAiStudySheet by remember { mutableStateOf(false) }

    val safeActiveIndex = activeIndex.coerceIn(0, paragraphs.lastIndex.coerceAtLeast(0))
    val activePara = paragraphs.getOrElse(safeActiveIndex) { DocParagraph(id = 1L) }

    val wordCount = remember(paragraphs) {
        paragraphs.sumOf { p ->
            p.text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        }
    }
    val charCount = remember(paragraphs) { paragraphs.sumOf { it.text.length } }
    val estPages = ((wordCount / 320) + 1).coerceAtLeast(1)

    val findMatchCount = remember(paragraphs, findQuery) {
        if (findQuery.isBlank()) 0
        else paragraphs.count { it.text.contains(findQuery, ignoreCase = true) }
    }

    fun pushUndo(snapshot: List<DocParagraph>) {
        undoStack = (undoStack + listOf(snapshot)).takeLast(25)
        redoStack = emptyList()
    }

    fun applyMutation(recordUndo: Boolean = true, transform: (List<DocParagraph>) -> List<DocParagraph>) {
        if (recordUndo) pushUndo(paragraphs)
        val updated = transform(paragraphs).ifEmpty { listOf(DocParagraph(id = nextId++, text = "")) }
        paragraphs = updated
        activeIndex = activeIndex.coerceIn(0, updated.lastIndex)
        isDirty = true
    }

    fun updateActiveParagraph(recordUndo: Boolean = true, transform: (DocParagraph) -> DocParagraph) {
        applyMutation(recordUndo = recordUndo) { list ->
            list.mapIndexed { idx, p -> if (idx == safeActiveIndex) transform(p) else p }
        }
    }

    fun insertParagraphAfterActive(newPara: DocParagraph) {
        applyMutation { list ->
            val mutable = list.toMutableList()
            val insertAt = (safeActiveIndex + 1).coerceIn(0, mutable.size)
            mutable.add(insertAt, newPara)
            activeIndex = insertAt
            mutable
        }
    }

    fun doUndo() {
        val prev = undoStack.lastOrNull() ?: return
        redoStack = (redoStack + listOf(paragraphs)).takeLast(25)
        undoStack = undoStack.dropLast(1)
        paragraphs = prev
        activeIndex = activeIndex.coerceIn(0, prev.lastIndex)
        isDirty = true
    }

    fun doRedo() {
        val next = redoStack.lastOrNull() ?: return
        undoStack = (undoStack + listOf(paragraphs)).takeLast(25)
        redoStack = redoStack.dropLast(1)
        paragraphs = next
        activeIndex = activeIndex.coerceIn(0, next.lastIndex)
        isDirty = true
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = Color.White.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(5.dp)
                            ) {
                                Text(
                                    text = "W",
                                    color = Color.White,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = fileName,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "$wordCount kata · $estPages hal" + if (isDirty) " · Belum disimpan" else "",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("docx_back_btn")) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = Color.White
                        )
                    }
                },
                actions = {
                    Surface(
                        color = if (isEditMode) Color.White else Color.White.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { isEditMode = !isEditMode }
                            .testTag("docx_mode_toggle")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = if (isEditMode) Icons.Filled.Edit else Icons.Filled.Visibility,
                                contentDescription = null,
                                tint = if (isEditMode) WpsBlue else Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (isEditMode) "Edit" else "Baca",
                                color = if (isEditMode) WpsBlue else Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    ReadingMarkerTopBarButton(
                        readingState = readingState,
                        tint = Color.White,
                        onClick = { showReadingSheet = true }
                    )
                    AiVoiceTopBarButton(
                        isActive = voiceState.isActive,
                        isPlaying = voiceState.isPlaying,
                        tint = Color.White,
                        onClick = {
                            if (voiceState.isActive) voiceController.openSheet()
                            else voiceController.openAndStart(expandSheet = false)
                        }
                    )
                    IconButton(
                        onClick = { showAiStudySheet = true },
                        modifier = Modifier.testTag("docx_ai_study_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Psychology,
                            contentDescription = "AI Mind Map, Kuis & Sensor Privasi",
                            tint = Color(0xFFFFF176)
                        )
                    }
                    IconButton(onClick = { showFindBar = !showFindBar }) {
                        Icon(Icons.Filled.Search, contentDescription = "Cari", tint = Color.White)
                    }
                    if (isEditMode) {
                        IconButton(onClick = ::doUndo, enabled = undoStack.isNotEmpty()) {
                            Icon(
                                Icons.AutoMirrored.Filled.Undo,
                                contentDescription = "Urungkan",
                                tint = if (undoStack.isNotEmpty()) Color.White else Color.White.copy(alpha = 0.35f)
                            )
                        }
                    }
                    IconButton(
                        onClick = { onExportPdf(paragraphs) },
                        modifier = Modifier.testTag("docx_export_pdf_btn")
                    ) {
                        Icon(Icons.Filled.PictureAsPdf, contentDescription = strings.exportPdf, tint = Color.White)
                    }
                    IconButton(
                        onClick = {
                            onSaveDocx(paragraphs)
                            isDirty = false
                        },
                        modifier = Modifier.testTag("docx_save_btn")
                    ) {
                        Icon(
                            Icons.Filled.Save,
                            contentDescription = stringResource(R.string.cd_save),
                            tint = if (isDirty) Color(0xFFFFF176) else Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = WpsBlue)
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                AiVoiceReaderOverlayHost(
                    controller = voiceController,
                    accentColor = WpsBlue,
                    applyNavigationPadding = false
                )
                if (isEditMode) {
                    WpsWordBottomRibbon(
                    activePara = activePara,
                    ribbonTab = ribbonTab,
                    onSelectTab = { ribbonTab = it },
                    paperTheme = paperTheme,
                    onSelectTheme = { paperTheme = it },
                    zoomScale = zoomScale,
                    onZoomChange = { zoomScale = it.coerceIn(0.8f, 1.8f) },
                    wordCount = wordCount,
                    charCount = charCount,
                    paraCount = paragraphs.size,
                    estPages = estPages,
                    canRedo = redoStack.isNotEmpty(),
                    onRedo = ::doRedo,
                    onUpdatePara = { transform -> updateActiveParagraph(true, transform) },
                    onInsertParagraph = { heading, listType, hr, presetText ->
                        insertParagraphAfterActive(
                            DocParagraph(
                                id = nextId++,
                                text = presetText,
                                bold = heading > 0,
                                headingLevel = heading,
                                fontSizeSp = when (heading) {
                                    1 -> 22
                                    2 -> 18
                                    3 -> 16
                                    else -> 14
                                },
                                listType = listType,
                                isHorizontalRule = hr
                            )
                        )
                    },
                    onDeleteActivePara = {
                        if (paragraphs.size > 1) {
                            applyMutation { list -> list.filterIndexed { idx, _ -> idx != safeActiveIndex } }
                        }
                    },
                    onOpenExternal = onOpenExternal
                )
            } else {
                // Clean WPS Reading Mode Bottom Bar
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    tonalElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PaperTheme.entries.forEach { t ->
                                FilterChip(
                                    selected = paperTheme == t,
                                    onClick = { paperTheme = t },
                                    label = { Text(t.label, fontSize = 11.5.sp) }
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { zoomScale = (zoomScale - 0.1f).coerceAtLeast(0.8f) }) {
                                Icon(Icons.Filled.Remove, contentDescription = "Perkecil")
                            }
                            Text(
                                text = "${(zoomScale * 100).toInt()}%",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(onClick = { zoomScale = (zoomScale + 0.1f).coerceAtMost(1.8f) }) {
                                Icon(Icons.Filled.Add, contentDescription = "Perbesar")
                            }
                            IconButton(onClick = onOpenExternal) {
                                Icon(Icons.Filled.OpenInNew, contentDescription = strings.openExternal)
                            }
                        }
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
                .background(paperTheme.deskBg)
        ) {
            val activeReadPos = if (isEditMode) safeActiveIndex else currentVisiblePara
            val isCurParaRead = readingState?.isCompleted == true ||
                (readingState?.readUnitIndices?.contains(activeReadPos) == true) ||
                (readingState?.chapters?.any { it.isRead && it.positionIndex == activeReadPos } == true)
            ReadingStatusRibbon(
                readingState = readingState,
                currentPositionIndex = activeReadPos,
                totalUnits = paragraphs.size.coerceAtLeast(1),
                unitLabel = "Par",
                accentColor = WpsBlue,
                isCurrentUnitRead = isCurParaRead,
                onQuickMarkNextChapter = { babTitle ->
                    ReadingProgressRepository.addOrUpdateChapterMarker(
                        context = context,
                        filePath = filePath,
                        fileName = fileName,
                        unitLabel = "Par",
                        title = babTitle,
                        positionIndex = activeReadPos,
                        totalUnits = paragraphs.size.coerceAtLeast(1),
                        isRead = true
                    )
                },
                onToggleCurrentUnitRead = {
                    ReadingProgressRepository.toggleUnitRead(
                        context = context,
                        filePath = filePath,
                        fileName = fileName,
                        unitLabel = "Par",
                        positionIndex = activeReadPos,
                        totalUnits = paragraphs.size.coerceAtLeast(1)
                    )
                },
                onJumpToLastRead = {
                    val target = (readingState?.lastPositionIndex ?: 0).coerceIn(0, paragraphs.lastIndex.coerceAtLeast(0))
                    activeIndex = target
                    docScope.launch { docListState.animateScrollToItem(target) }
                },
                onOpenSheet = { showReadingSheet = true }
            )

            // Find & Replace Bar
            AnimatedVisibility(visible = showFindBar) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = findQuery,
                                onValueChange = { findQuery = it },
                                placeholder = { Text("Cari teks...", fontSize = 12.5.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (findQuery.isBlank()) "" else "$findMatchCount cocok",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = WpsBlue
                            )
                            IconButton(onClick = { showFindBar = false }) {
                                Icon(Icons.Filled.Close, contentDescription = "Tutup")
                            }
                        }
                        if (isEditMode) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = replaceQuery,
                                    onValueChange = { replaceQuery = it },
                                    placeholder = { Text("Ganti dengan...", fontSize = 12.5.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    enabled = findQuery.isNotBlank() && findMatchCount > 0,
                                    onClick = {
                                        applyMutation { list ->
                                            list.map { p ->
                                                p.copy(text = p.text.replace(findQuery, replaceQuery, ignoreCase = true))
                                            }
                                        }
                                    }
                                ) {
                                    Text("Ganti Semua", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }

            // A4 Paper Canvas Workspace
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Surface(
                    color = paperTheme.paperBg,
                    shape = RoundedCornerShape(4.dp),
                    shadowElevation = 4.dp,
                    border = BorderStroke(0.5.dp, Color.Black.copy(alpha = 0.08f)),
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxSize()
                ) {
                    val numberedIndices = remember(paragraphs) {
                        var seq = 0
                        paragraphs.map { p ->
                            if (p.listType == DocListType.NUMBERED) ++seq else {
                                seq = 0; 0
                            }
                        }
                    }

                    val listContent: @Composable () -> Unit = {
                        LazyColumn(
                            state = docListState,
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 26.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("docx_editor_field")
                        ) {
                            itemsIndexed(paragraphs, key = { _, p -> p.id }) { idx, para ->
                                val isSelected = isEditMode && idx == safeActiveIndex
                                val isSpokenNow = voiceState.isActive && voiceState.isPlaying && idx == spokenParaIndex
                                val isSearchHit = findQuery.isNotBlank() && para.text.contains(findQuery, ignoreCase = true)

                                val paraColor = para.textColorHex?.let {
                                    runCatching { Color(android.graphics.Color.parseColor("#$it")) }.getOrNull()
                                } ?: when {
                                    para.headingLevel == 1 -> if (paperTheme == PaperTheme.NIGHT) Color(0xFF93C5FD) else WpsBlueDark
                                    para.headingLevel == 2 -> if (paperTheme == PaperTheme.NIGHT) Color(0xFFBFDBFE) else WpsBlue
                                    else -> paperTheme.defaultText
                                }

                                val hlColor = when {
                                    isSpokenNow -> WpsBlue.copy(alpha = 0.18f)
                                    isSearchHit -> Color(0xFFFFEB3B).copy(alpha = 0.45f)
                                    para.highlightHex != null -> runCatching {
                                        Color(android.graphics.Color.parseColor("#${para.highlightHex}"))
                                    }.getOrDefault(Color.Transparent)
                                    else -> Color.Transparent
                                }

                                val decoration = when {
                                    para.underline && para.strikethrough -> TextDecoration.combine(
                                        listOf(TextDecoration.Underline, TextDecoration.LineThrough)
                                    )
                                    para.underline -> TextDecoration.Underline
                                    para.strikethrough -> TextDecoration.LineThrough
                                    else -> TextDecoration.None
                                }

                                val textAlign = when (para.alignment) {
                                    DocAlignment.CENTER -> TextAlign.Center
                                    DocAlignment.RIGHT -> TextAlign.End
                                    DocAlignment.JUSTIFY -> TextAlign.Justify
                                    DocAlignment.LEFT -> TextAlign.Start
                                }

                                val scaledSp = (para.effectiveFontSizeSp * zoomScale).coerceIn(10f, 38f)
                                val style = TextStyle(
                                    color = paraColor,
                                    fontSize = scaledSp.sp,
                                    lineHeight = (scaledSp * 1.48f).sp,
                                    fontWeight = if (para.bold || para.headingLevel > 0) FontWeight.Bold else FontWeight.Normal,
                                    fontStyle = if (para.italic) FontStyle.Italic else FontStyle.Normal,
                                    textDecoration = decoration,
                                    textAlign = textAlign
                                )

                                val paraMarkers = readingState?.chapters?.filter { it.positionIndex == idx }.orEmpty()
                                val isParaMarkedRead = readingState?.readUnitIndices?.contains(idx) == true ||
                                    paraMarkers.any { it.isRead }

                                Column(modifier = Modifier.fillMaxWidth()) {
                                    if (paraMarkers.isNotEmpty() || isParaMarkedRead) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier
                                                .padding(bottom = 2.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(ReadingReadGreen.copy(alpha = 0.14f))
                                                .clickable { showReadingSheet = true }
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.CheckCircle,
                                                contentDescription = "Sudah dibaca",
                                                tint = ReadingReadGreen,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            val tagText = if (paraMarkers.isNotEmpty()) {
                                                paraMarkers.joinToString(" · ") { ch ->
                                                    if (ch.isRead) "${ch.title} · Sudah Dibaca" else ch.title
                                                }
                                            } else {
                                                "Sudah Dibaca"
                                            }
                                            Text(
                                                text = tagText,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = ReadingReadGreen
                                            )
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(hlColor)
                                            .then(
                                                if (isSelected) {
                                                    Modifier.border(
                                                        width = 1.dp,
                                                        color = WpsBlue.copy(alpha = 0.45f),
                                                        shape = RoundedCornerShape(4.dp)
                                                    )
                                                } else Modifier
                                            )
                                            .clickable(enabled = isEditMode) { activeIndex = idx }
                                            .padding(horizontal = 6.dp, vertical = 4.dp)
                                    ) {
                                    if (para.isHorizontalRule) {
                                        HorizontalDivider(
                                            thickness = 1.5.dp,
                                            color = paperTheme.defaultText.copy(alpha = 0.25f),
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        )
                                    } else {
                                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                                            when (para.listType) {
                                                DocListType.BULLET -> {
                                                    Text(
                                                        text = "•  ",
                                                        style = style,
                                                        modifier = Modifier.padding(start = 6.dp)
                                                    )
                                                }
                                                DocListType.NUMBERED -> {
                                                    Text(
                                                        text = "${numberedIndices[idx]}.  ",
                                                        style = style,
                                                        modifier = Modifier.padding(start = 4.dp)
                                                    )
                                                }
                                                DocListType.NONE -> Unit
                                            }

                                            if (isEditMode) {
                                                BasicTextField(
                                                    value = para.text,
                                                    onValueChange = { updated ->
                                                        activeIndex = idx
                                                        if (updated.contains('\n')) {
                                                            val parts = updated.split('\n')
                                                            applyMutation { list ->
                                                                val mutable = list.toMutableList()
                                                                mutable[idx] = para.copy(text = parts.first())
                                                                var insertPos = idx + 1
                                                                for (extra in parts.drop(1)) {
                                                                    mutable.add(
                                                                        insertPos++,
                                                                        DocParagraph(
                                                                            id = nextId++,
                                                                            text = extra,
                                                                            fontSizeSp = para.fontSizeSp,
                                                                            alignment = para.alignment,
                                                                            listType = para.listType
                                                                        )
                                                                    )
                                                                }
                                                                activeIndex = (insertPos - 1).coerceIn(0, mutable.lastIndex)
                                                                mutable
                                                            }
                                                        } else {
                                                            paragraphs = paragraphs.mapIndexed { i, item ->
                                                                if (i == idx) item.copy(text = updated) else item
                                                            }
                                                            isDirty = true
                                                        }
                                                    },
                                                    textStyle = style,
                                                    cursorBrush = SolidColor(WpsBlue),
                                                    decorationBox = { inner ->
                                                        if (para.text.isEmpty() && idx == safeActiveIndex) {
                                                            Text(
                                                                text = if (para.headingLevel > 0) "Ketik judul..." else "Ketik paragraf di sini...",
                                                                style = style.copy(color = paperTheme.defaultText.copy(alpha = 0.35f))
                                                            )
                                                        }
                                                        inner()
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            } else {
                                                Text(
                                                    text = para.text.ifEmpty { " " },
                                                    style = style,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                        }
                                    }
                                }
                                }
                            }

                            if (isEditMode) {
                                item(key = "add_para_footer") {
                                    TextButton(
                                        onClick = {
                                            insertParagraphAfterActive(DocParagraph(id = nextId++, text = ""))
                                        },
                                        modifier = Modifier.padding(top = 12.dp)
                                    ) {
                                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Tambah Paragraf Baru", color = WpsBlue, fontSize = 12.5.sp)
                                    }
                                }
                            }
                        }
                    }

                    if (!isEditMode) {
                        SelectionContainer { listContent() }
                    } else {
                        listContent()
                    }
                }
            }
        }
    }

    if (showReadingSheet) {
        val activeReadPos = if (isEditMode) safeActiveIndex else currentVisiblePara
        ReadingProgressSheet(
            fileName = fileName,
            readingState = readingState,
            currentPositionIndex = activeReadPos,
            totalUnits = paragraphs.size.coerceAtLeast(1),
            unitLabel = "Par",
            accentColor = WpsBlue,
            detectedChapters = detectedDocxChapters,
            onAddChapterMarker = { title, note, posIdx ->
                ReadingProgressRepository.addOrUpdateChapterMarker(
                    context = context,
                    filePath = filePath,
                    fileName = fileName,
                    unitLabel = "Par",
                    title = title,
                    positionIndex = posIdx,
                    totalUnits = paragraphs.size.coerceAtLeast(1),
                    note = note,
                    isRead = true
                )
            },
            onToggleChapterRead = { chapterId ->
                ReadingProgressRepository.toggleChapterRead(context, filePath, chapterId)
            },
            onDeleteChapter = { chapterId ->
                ReadingProgressRepository.deleteChapterMarker(context, filePath, chapterId)
            },
            onImportDetectedChapters = {
                ReadingProgressRepository.importDetectedChapters(
                    context = context,
                    filePath = filePath,
                    fileName = fileName,
                    unitLabel = "Par",
                    totalUnits = paragraphs.size.coerceAtLeast(1),
                    candidates = detectedDocxChapters
                )
            },
            onMarkUpToCurrentRead = {
                ReadingProgressRepository.markUpToCurrentAsRead(
                    context = context,
                    filePath = filePath,
                    fileName = fileName,
                    unitLabel = "Par",
                    upToIndex = activeReadPos,
                    totalUnits = paragraphs.size.coerceAtLeast(1)
                )
            },
            onToggleDocumentCompleted = { done ->
                ReadingProgressRepository.setDocumentCompleted(
                    context = context,
                    filePath = filePath,
                    fileName = fileName,
                    unitLabel = "Par",
                    totalUnits = paragraphs.size.coerceAtLeast(1),
                    completed = done
                )
            },
            onJumpToPosition = { posIdx ->
                val target = posIdx.coerceIn(0, paragraphs.lastIndex.coerceAtLeast(0))
                activeIndex = target
                docScope.launch { docListState.animateScrollToItem(target) }
            },
            onResetProgress = { ReadingProgressRepository.resetProgress(context, filePath) },
            onDismiss = { showReadingSheet = false }
        )
    }

    if (showAiStudySheet) {
        com.example.ui.components.AiStudyAndRedactorBottomSheet(
            filePath = filePath,
            documentTitle = fileName,
            loadSourceTextAndBitmaps = {
                val txt = paragraphs.filter { !it.isHorizontalRule && it.text.isNotBlank() }
                    .joinToString("\n\n") { it.text }
                val visuals = com.example.data.DocumentVisualExtractor.extractDocxEmbeddedImages(filePath)
                    .take(3).map { it.bitmap }
                txt to visuals
            },
            onDismiss = { showAiStudySheet = false }
        )
    }
}

@Composable
private fun WpsWordBottomRibbon(
    activePara: DocParagraph,
    ribbonTab: Int,
    onSelectTab: (Int) -> Unit,
    paperTheme: PaperTheme,
    onSelectTheme: (PaperTheme) -> Unit,
    zoomScale: Float,
    onZoomChange: (Float) -> Unit,
    wordCount: Int,
    charCount: Int,
    paraCount: Int,
    estPages: Int,
    canRedo: Boolean,
    onRedo: () -> Unit,
    onUpdatePara: ((DocParagraph) -> DocParagraph) -> Unit,
    onInsertParagraph: (heading: Int, listType: DocListType, hr: Boolean, presetText: String) -> Unit,
    onDeleteActivePara: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val textColors = listOf(
        null to Color(0xFF1B2430),
        "1F5BD8" to Color(0xFF1F5BD8),
        "D32F2F" to Color(0xFFD32F2F),
        "2E7D32" to Color(0xFF2E7D32),
        "E65100" to Color(0xFFE65100),
        "6A1B9A" to Color(0xFF6A1B9A)
    )
    val highlightColors = listOf(
        null to Color.Transparent,
        "FFF59D" to Color(0xFFFFF59D),
        "C8E6C9" to Color(0xFFC8E6C9),
        "B2EBF2" to Color(0xFFB2EBF2),
        "F8BBD0" to Color(0xFFF8BBD0)
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider()
            TabRow(
                selectedTabIndex = ribbonTab,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = WpsBlue,
                modifier = Modifier.height(38.dp)
            ) {
                listOf("Beranda", "Sisipkan", "Tampilan").forEachIndexed { idx, label ->
                    Tab(
                        selected = ribbonTab == idx,
                        onClick = { onSelectTab(idx) },
                        text = {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (ribbonTab == idx) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    )
                }
            }

            when (ribbonTab) {
                0 -> {
                    // Beranda (Home): B/I/U/S, Font size, Headings, Alignment, Lists, Colors
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            WpsFormatToggle(
                                active = activePara.bold,
                                icon = Icons.Filled.FormatBold,
                                desc = "Tebal"
                            ) { onUpdatePara { it.copy(bold = !it.bold) } }
                            WpsFormatToggle(
                                active = activePara.italic,
                                icon = Icons.Filled.FormatItalic,
                                desc = "Miring"
                            ) { onUpdatePara { it.copy(italic = !it.italic) } }
                            WpsFormatToggle(
                                active = activePara.underline,
                                icon = Icons.Filled.FormatUnderlined,
                                desc = "Garis bawah"
                            ) { onUpdatePara { it.copy(underline = !it.underline) } }
                            WpsFormatToggle(
                                active = activePara.strikethrough,
                                icon = Icons.Filled.FormatStrikethrough,
                                desc = "Coret"
                            ) { onUpdatePara { it.copy(strikethrough = !it.strikethrough) } }

                            Spacer(Modifier.width(4.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { onUpdatePara { it.copy(fontSizeSp = (it.fontSizeSp - 2).coerceAtLeast(10)) } },
                                        modifier = Modifier.size(32.dp)
                                    ) { Icon(Icons.Filled.Remove, contentDescription = "Perkecil huruf", modifier = Modifier.size(15.dp)) }
                                    Text(
                                        text = "${activePara.effectiveFontSizeSp}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    IconButton(
                                        onClick = { onUpdatePara { it.copy(fontSizeSp = (it.fontSizeSp + 2).coerceAtMost(32)) } },
                                        modifier = Modifier.size(32.dp)
                                    ) { Icon(Icons.Filled.Add, contentDescription = "Perbesar huruf", modifier = Modifier.size(15.dp)) }
                                }
                            }

                            Spacer(Modifier.width(4.dp))
                            WpsFormatToggle(
                                active = activePara.alignment == DocAlignment.LEFT,
                                icon = Icons.AutoMirrored.Filled.FormatAlignLeft,
                                desc = "Rata kiri"
                            ) { onUpdatePara { it.copy(alignment = DocAlignment.LEFT) } }
                            WpsFormatToggle(
                                active = activePara.alignment == DocAlignment.CENTER,
                                icon = Icons.Filled.FormatAlignCenter,
                                desc = "Rata tengah"
                            ) { onUpdatePara { it.copy(alignment = DocAlignment.CENTER) } }
                            WpsFormatToggle(
                                active = activePara.alignment == DocAlignment.RIGHT,
                                icon = Icons.AutoMirrored.Filled.FormatAlignRight,
                                desc = "Rata kanan"
                            ) { onUpdatePara { it.copy(alignment = DocAlignment.RIGHT) } }
                            WpsFormatToggle(
                                active = activePara.alignment == DocAlignment.JUSTIFY,
                                icon = Icons.Filled.FormatAlignJustify,
                                desc = "Rata kiri kanan"
                            ) { onUpdatePara { it.copy(alignment = DocAlignment.JUSTIFY) } }

                            Spacer(Modifier.width(4.dp))
                            WpsFormatToggle(
                                active = activePara.listType == DocListType.BULLET,
                                icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                                desc = "Poin"
                            ) {
                                onUpdatePara {
                                    it.copy(listType = if (it.listType == DocListType.BULLET) DocListType.NONE else DocListType.BULLET)
                                }
                            }
                            WpsFormatToggle(
                                active = activePara.listType == DocListType.NUMBERED,
                                icon = Icons.Filled.FormatListNumbered,
                                desc = "Bernomor"
                            ) {
                                onUpdatePara {
                                    it.copy(listType = if (it.listType == DocListType.NUMBERED) DocListType.NONE else DocListType.NUMBERED)
                                }
                            }
                            if (canRedo) {
                                IconButton(onClick = onRedo, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Ulangi", modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            listOf(0 to "Normal", 1 to "H1", 2 to "H2", 3 to "H3").forEach { (lvl, lbl) ->
                                val selected = activePara.headingLevel == lvl
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (selected) WpsBlue else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            onUpdatePara {
                                                it.copy(
                                                    headingLevel = lvl,
                                                    bold = lvl > 0,
                                                    fontSizeSp = when (lvl) {
                                                        1 -> 22
                                                        2 -> 18
                                                        3 -> 16
                                                        else -> 14
                                                    }
                                                )
                                            }
                                        }
                                ) {
                                    Text(
                                        text = lbl,
                                        color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }
                            }

                            Spacer(Modifier.width(4.dp))
                            textColors.forEach { (hex, col) ->
                                val picked = activePara.textColorHex == hex
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(col)
                                        .border(
                                            width = if (picked) 2.dp else 1.dp,
                                            color = if (picked) WpsBlue else Color.Gray.copy(alpha = 0.4f),
                                            shape = CircleShape
                                        )
                                        .clickable { onUpdatePara { it.copy(textColorHex = hex) } }
                                )
                            }

                            Spacer(Modifier.width(4.dp))
                            highlightColors.forEach { (hex, col) ->
                                val picked = activePara.highlightHex == hex
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(if (hex == null) MaterialTheme.colorScheme.surfaceContainerHighest else col)
                                        .border(
                                            width = if (picked) 2.dp else 1.dp,
                                            color = if (picked) WpsBlue else Color.Gray.copy(alpha = 0.4f),
                                            shape = RoundedCornerShape(5.dp)
                                        )
                                        .clickable { onUpdatePara { it.copy(highlightHex = hex) } }
                                ) {
                                    if (hex == null) {
                                        Text("✕", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
                1 -> {
                    // Sisipkan (Insert)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        WpsRibbonActionChip("Paragraf") { onInsertParagraph(0, DocListType.NONE, false, "") }
                        WpsRibbonActionChip("Judul H1") { onInsertParagraph(1, DocListType.NONE, false, "Judul Bagian") }
                        WpsRibbonActionChip("Subjudul H2") { onInsertParagraph(2, DocListType.NONE, false, "Subjudul") }
                        WpsRibbonActionChip("• Daftar") { onInsertParagraph(0, DocListType.BULLET, false, "") }
                        WpsRibbonActionChip("1. Nomor") { onInsertParagraph(0, DocListType.NUMBERED, false, "") }
                        WpsRibbonActionChip("Garis ───") { onInsertParagraph(0, DocListType.NONE, true, "") }
                        WpsRibbonActionChip("Tanggal") {
                            val today = SimpleDateFormat("dd MMMM yyyy", Locale.forLanguageTag("id-ID")).format(Date())
                            onInsertParagraph(0, DocListType.NONE, false, today)
                        }
                        WpsRibbonActionChip("Hapus Baris", isDestructive = true, onClick = onDeleteActivePara)
                    }
                }
                else -> {
                    // Tampilan (View & Stats)
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            PaperTheme.entries.forEach { t ->
                                FilterChip(
                                    selected = paperTheme == t,
                                    onClick = { onSelectTheme(t) },
                                    label = { Text(t.label, fontSize = 11.5.sp) }
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { onZoomChange(zoomScale - 0.1f) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Remove, contentDescription = "Perkecil")
                            }
                            Text(
                                text = "${(zoomScale * 100).toInt()}%",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(onClick = { onZoomChange(zoomScale + 0.1f) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Add, contentDescription = "Perbesar")
                            }
                            IconButton(onClick = onOpenExternal, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.OpenInNew, contentDescription = "Buka eksternal", modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(
                            text = "Statistik: $wordCount kata · $charCount karakter · $paraCount paragraf · ~$estPages halaman",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WpsFormatToggle(
    active: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (active) WpsBlue.copy(alpha = 0.16f) else Color.Transparent,
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = desc,
                tint = if (active) WpsBlue else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun WpsRibbonActionChip(
    label: String,
    isDestructive: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isDestructive) MaterialTheme.colorScheme.errorContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isDestructive) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}
