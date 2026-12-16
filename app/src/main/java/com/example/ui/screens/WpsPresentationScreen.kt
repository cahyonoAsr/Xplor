package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AiDocumentVoiceService
import com.example.data.DocumentVisualExtractor
import com.example.data.DocumentVoiceSource
import com.example.data.ExtractedVisualItem
import com.example.data.SlideData
import com.example.data.SlideLayoutType
import com.example.data.SlideThemePreset
import com.example.data.VoiceDocFormat
import com.example.data.VoiceSegment
import com.example.ui.components.AiVoiceReaderOverlayHost
import com.example.ui.components.AiVoiceTopBarButton
import com.example.ui.components.rememberDocumentVoiceController
import com.example.ui.i18n.XplorStrings
import com.example.ui.theme.JetBrainsMonoFontFamily

private val WpsCoral = Color(0xFFD24726)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PptxEditorScreen(
    filePath: String,
    fileName: String,
    initialSlides: List<SlideData>,
    strings: XplorStrings,
    onSavePptx: (List<SlideData>) -> Unit,
    onExportPdf: (List<SlideData>) -> Unit,
    onOpenExternal: () -> Unit,
    onBack: () -> Unit
) {
    var isSlideshowMode by remember(filePath) { mutableStateOf(false) }

    BackHandler {
        if (isSlideshowMode) isSlideshowMode = false else onBack()
    }

    var slides by remember(filePath, initialSlides) {
        mutableStateOf(
            initialSlides.ifEmpty {
                listOf(SlideData(title = fileName.substringBeforeLast('.'), body = ""))
            }
        )
    }
    var activeIndex by remember(filePath) { mutableIntStateOf(0) }
    var isDirty by remember(filePath) { mutableStateOf(false) }
    var editorTab by remember { mutableIntStateOf(0) } // 0=Edit, 1=Desain, 2=Catatan

    val safeIndex = activeIndex.coerceIn(0, slides.lastIndex)
    val currentSlide = slides[safeIndex]
    val activeTheme = SlideThemePreset.fromId(currentSlide.themeId)

    val voiceController = rememberDocumentVoiceController(key = filePath) {
        object : DocumentVoiceSource {
            override val filePath: String = filePath
            override val fileName: String = fileName
            override val format: VoiceDocFormat = VoiceDocFormat.PPTX
            override fun getCurrentPageOrIndex(): Int = safeIndex
            override fun getTotalPages(): Int = slides.size.coerceAtLeast(1)
            override fun getPlainTextForAi(includeNotes: Boolean): String {
                return slides.mapIndexed { idx, s ->
                    buildString {
                        append("Slide ${idx + 1}: ${s.title}\n${s.body}")
                        if (includeNotes && s.notes.isNotBlank()) {
                            append("\nCatatan pembicara: ${s.notes}")
                        }
                    }
                }.joinToString("\n\n")
            }
            override fun buildDirectSegments(startIndex: Int, includeNotes: Boolean): List<VoiceSegment> {
                return AiDocumentVoiceService.buildPptxSegments(
                    slides = slides,
                    startSlideIndex = startIndex,
                    includeSpeakerNotes = includeNotes
                )
            }
            override suspend fun extractEmbeddedVisuals(): List<ExtractedVisualItem> {
                return DocumentVisualExtractor.extractPptxEmbeddedImages(filePath)
            }
            override fun onHighlightSourceIndex(sourceIndex: Int) {
                if (sourceIndex in slides.indices) {
                    activeIndex = sourceIndex
                }
            }
        }
    }
    val voiceState by voiceController.state.collectAsStateWithLifecycle()
    var showAiStudySheet by remember { mutableStateOf(false) }

    fun updateCurrentSlide(transform: (SlideData) -> SlideData) {
        slides = slides.mapIndexed { idx, s -> if (idx == safeIndex) transform(s) else s }
        isDirty = true
    }

    fun applyThemeToAll(preset: SlideThemePreset) {
        slides = slides.map { it.copy(themeId = preset.id) }
        isDirty = true
    }

    fun addSlide() {
        val nextNum = slides.size + 1
        slides = slides + SlideData(
            title = "Slide $nextNum",
            body = "• Poin utama pertama\n• Poin utama kedua",
            themeId = currentSlide.themeId
        )
        activeIndex = slides.lastIndex
        isDirty = true
    }

    fun duplicateCurrentSlide() {
        val mutable = slides.toMutableList()
        mutable.add(safeIndex + 1, currentSlide.copy())
        slides = mutable
        activeIndex = safeIndex + 1
        isDirty = true
    }

    fun deleteCurrentSlide() {
        if (slides.size <= 1) return
        val mutable = slides.toMutableList()
        mutable.removeAt(safeIndex)
        slides = mutable
        activeIndex = safeIndex.coerceAtMost(slides.lastIndex)
        isDirty = true
    }

    fun moveCurrentSlide(delta: Int) {
        val target = safeIndex + delta
        if (target !in slides.indices) return
        val mutable = slides.toMutableList()
        val item = mutable.removeAt(safeIndex)
        mutable.add(target, item)
        slides = mutable
        activeIndex = target
        isDirty = true
    }

    if (isSlideshowMode) {
        // Full-Screen Interactive WPS Slideshow Mode
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B0E11))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            AnimatedContent(
                targetState = safeIndex,
                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(160)) },
                label = "wps_slideshow_slide",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 56.dp)
            ) { idx ->
                val slide = slides.getOrElse(idx) { currentSlide }
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    WpsSlideCanvasCard(
                        slide = slide,
                        slideNumber = idx + 1,
                        totalSlides = slides.size,
                        isFullScreen = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                    )
                }
            }

            // Tap left / right zones to navigate slides
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { if (safeIndex > 0) activeIndex = safeIndex - 1 }
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { if (safeIndex < slides.lastIndex) activeIndex = safeIndex + 1 }
                )
            }

            // Top overlay exit bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Surface(
                    color = Color.Black.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text(
                        text = "Presentasi · ${safeIndex + 1} / ${slides.size}",
                        color = Color.White,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.6f),
                        shape = CircleShape
                    ) {
                        AiVoiceTopBarButton(
                            isActive = voiceState.isActive,
                            isPlaying = voiceState.isPlaying,
                            tint = Color.White,
                            onClick = {
                                if (voiceState.isActive) voiceController.openSheet()
                                else voiceController.openAndStart(expandSheet = false)
                            }
                        )
                    }
                    IconButton(
                        onClick = { isSlideshowMode = false },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f))
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Keluar presentasi", tint = Color.White)
                    }
                }
            }

            // Bottom overlay controls
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
            ) {
                FilledTonalButton(
                    onClick = { if (safeIndex > 0) activeIndex = safeIndex - 1 },
                    enabled = safeIndex > 0
                ) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = "Sebelumnya")
                    Text("Sebelumnya")
                }
                FilledTonalButton(
                    onClick = { if (safeIndex < slides.lastIndex) activeIndex = safeIndex + 1 },
                    enabled = safeIndex < slides.lastIndex
                ) {
                    Text("Berikutnya")
                    Icon(Icons.Filled.ChevronRight, contentDescription = "Berikutnya")
                }
            }

            AiVoiceReaderOverlayHost(
                controller = voiceController,
                accentColor = WpsCoral,
                applyNavigationPadding = false,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 66.dp)
            )
        }
        return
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
                                    text = "P",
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
                            text = "Slide ${safeIndex + 1}/${slides.size} · ${activeTheme.label}" +
                                if (isDirty) " · Belum disimpan" else "",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("pptx_back_btn")) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = Color.White
                        )
                    }
                },
                actions = {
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
                        modifier = Modifier.testTag("pptx_ai_study_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Psychology,
                            contentDescription = "AI Mind Map, Kuis & Sensor Privasi",
                            tint = Color(0xFFFFF176)
                        )
                    }
                    IconButton(
                        onClick = { isSlideshowMode = true },
                        modifier = Modifier.testTag("pptx_play_btn")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Putar Presentasi", tint = Color.White)
                    }
                    IconButton(
                        onClick = { onExportPdf(slides) },
                        modifier = Modifier.testTag("pptx_export_pdf_btn")
                    ) {
                        Icon(Icons.Filled.PictureAsPdf, contentDescription = strings.exportPdf, tint = Color.White)
                    }
                    IconButton(onClick = onOpenExternal) {
                        Icon(Icons.Filled.OpenInNew, contentDescription = strings.openExternal, tint = Color.White)
                    }
                    IconButton(
                        onClick = {
                            onSavePptx(slides)
                            isDirty = false
                        },
                        modifier = Modifier.testTag("pptx_save_btn")
                    ) {
                        Icon(
                            Icons.Filled.Save,
                            contentDescription = stringResource(R.string.cd_save),
                            tint = if (isDirty) Color(0xFFFFF176) else Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = WpsCoral)
            )
        },
        bottomBar = {
            AiVoiceReaderOverlayHost(
                controller = voiceController,
                accentColor = WpsCoral,
                applyNavigationPadding = true
            )
        }
    ) { innerPadding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(14.dp)
        ) {
            // Live Styled 16:9 Slide Canvas
            WpsSlideCanvasCard(
                slide = currentSlide,
                slideNumber = safeIndex + 1,
                totalSlides = slides.size,
                isFullScreen = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            )

            // WPS Slide Filmstrip
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                slides.forEachIndexed { idx, slide ->
                    val selected = idx == safeIndex
                    val preset = SlideThemePreset.fromId(slide.themeId)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(preset.bgHex),
                        border = BorderStroke(
                            width = if (selected) 2.5.dp else 1.dp,
                            color = if (selected) WpsCoral else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .width(106.dp)
                            .height(62.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { activeIndex = idx }
                            .testTag("pptx_thumb_$idx")
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .background(Color(preset.accentHex))
                            )
                            Column(
                                verticalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(6.dp)
                            ) {
                                Text(
                                    text = slide.title.ifBlank { "Slide ${idx + 1}" },
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(preset.titleHex),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "#${idx + 1}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 9.5.sp,
                                    color = Color(preset.accentHex)
                                )
                            }
                        }
                    }
                }
                FilledTonalButton(
                    onClick = ::addSlide,
                    modifier = Modifier
                        .height(62.dp)
                        .testTag("pptx_add_slide_btn")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Slide")
                }
            }

            // Slide Reorder / Duplicate / Delete Row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = { moveCurrentSlide(-1) }, enabled = safeIndex > 0) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = "Geser kiri")
                }
                IconButton(onClick = { moveCurrentSlide(1) }, enabled = safeIndex < slides.lastIndex) {
                    Icon(Icons.Filled.ChevronRight, contentDescription = "Geser kanan")
                }
                TextButton(onClick = ::duplicateCurrentSlide) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Duplikat")
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = ::deleteCurrentSlide, enabled = slides.size > 1) {
                    Icon(
                        Icons.Filled.DeleteOutline,
                        contentDescription = null,
                        tint = if (slides.size > 1) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Hapus",
                        color = if (slides.size > 1) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
                    )
                }
            }

            // WPS Presentation Tabs: Edit / Desain / Catatan
            TabRow(
                selectedTabIndex = editorTab,
                contentColor = WpsCoral,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
            ) {
                listOf("Edit Isi", "Desain & Tata Letak", "Catatan").forEachIndexed { idx, lbl ->
                    Tab(
                        selected = editorTab == idx,
                        onClick = { editorTab = idx },
                        text = { Text(lbl, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                    )
                }
            }

            when (editorTab) {
                0 -> {
                    OutlinedTextField(
                        value = currentSlide.title,
                        onValueChange = { v -> updateCurrentSlide { it.copy(title = v) } },
                        label = { Text("Judul Slide") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pptx_title_input")
                    )
                    OutlinedTextField(
                        value = currentSlide.body,
                        onValueChange = { v -> updateCurrentSlide { it.copy(body = v) } },
                        label = { Text("Konten / Poin Slide") },
                        minLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pptx_body_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                updateCurrentSlide {
                                    val prefix = if (it.body.isBlank() || it.body.endsWith("\n")) "• " else "\n• "
                                    it.copy(body = it.body + prefix)
                                }
                            }
                        ) {
                            Text("+ Tambah Poin •", color = WpsCoral, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                1 -> {
                    Text("Tema Warna WPS", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        SlideThemePreset.entries.forEach { preset ->
                            val selected = preset.id == activeTheme.id
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(preset.bgHex),
                                border = BorderStroke(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) WpsCoral else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { applyThemeToAll(preset) }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(Color(preset.accentHex))
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = preset.label,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(preset.titleHex)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Text("Tata Letak Slide", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            SlideLayoutType.TITLE_AND_BODY to "Judul & Isi",
                            SlideLayoutType.TITLE_COVER to "Sampul Tengah",
                            SlideLayoutType.TWO_COLUMNS to "Dua Kolom"
                        ).forEach { (layout, label) ->
                            FilterChip(
                                selected = currentSlide.layout == layout,
                                onClick = { updateCurrentSlide { it.copy(layout = layout) } },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }
                }
                else -> {
                    OutlinedTextField(
                        value = currentSlide.notes,
                        onValueChange = { v -> updateCurrentSlide { it.copy(notes = v) } },
                        label = { Text("Catatan Pembicara (Speaker Notes)") },
                        placeholder = { Text("Tambahkan catatan untuk presentasi slide ini...") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (showAiStudySheet) {
        com.example.ui.components.AiStudyAndRedactorBottomSheet(
            filePath = filePath,
            documentTitle = fileName,
            loadSourceTextAndBitmaps = {
                val txt = slides.mapIndexed { i, s -> "Slide ${i + 1}: ${s.title}\n${s.body}\n${s.notes}" }
                    .joinToString("\n\n")
                val visuals = com.example.data.DocumentVisualExtractor.extractPptxEmbeddedImages(filePath)
                    .take(3).map { it.bitmap }
                txt to visuals
            },
            onDismiss = { showAiStudySheet = false }
        )
    }
}

@Composable
private fun WpsSlideCanvasCard(
    slide: SlideData,
    slideNumber: Int,
    totalSlides: Int,
    isFullScreen: Boolean,
    modifier: Modifier = Modifier
) {
    val preset = SlideThemePreset.fromId(slide.themeId)
    val bgColor = Color(preset.bgHex)
    val accentColor = Color(preset.accentHex)
    val titleColor = Color(preset.titleHex)
    val bodyColor = Color(preset.bodyHex)

    Card(
        shape = RoundedCornerShape(if (isFullScreen) 8.dp else 14.dp),
        colors = CardDefaults.cardColors(containerColor = bgColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        modifier = modifier
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isFullScreen) 10.dp else 8.dp)
                    .background(accentColor)
            )
            when (slide.layout) {
                SlideLayoutType.TITLE_COVER -> {
                    Column(
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 16.dp)
                    ) {
                        Text(
                            text = slide.title.ifBlank { "(Tanpa Judul)" },
                            color = titleColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (isFullScreen) 26.sp else 20.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .width(56.dp)
                                .height(3.dp)
                                .background(accentColor, RoundedCornerShape(2.dp))
                        )
                        if (slide.body.isNotBlank()) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = slide.body,
                                color = bodyColor,
                                fontSize = if (isFullScreen) 16.sp else 13.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                SlideLayoutType.TWO_COLUMNS -> {
                    val lines = slide.body.split("\n")
                    val half = (lines.size + 1) / 2
                    val leftText = lines.take(half).joinToString("\n")
                    val rightText = lines.drop(half).joinToString("\n")
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        Text(
                            text = slide.title.ifBlank { "(Tanpa Judul)" },
                            color = titleColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (isFullScreen) 22.sp else 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = leftText,
                                color = bodyColor,
                                fontSize = if (isFullScreen) 14.sp else 12.sp,
                                lineHeight = if (isFullScreen) 21.sp else 17.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .fillMaxHeight()
                                    .background(accentColor.copy(alpha = 0.25f))
                            )
                            Text(
                                text = rightText,
                                color = bodyColor,
                                fontSize = if (isFullScreen) 14.sp else 12.sp,
                                lineHeight = if (isFullScreen) 21.sp else 17.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Text(
                            text = "$slideNumber / $totalSlides",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            color = bodyColor.copy(alpha = 0.65f),
                            modifier = Modifier.align(Alignment.End)
                        )
                    }
                }
                SlideLayoutType.TITLE_AND_BODY -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        Text(
                            text = slide.title.ifBlank { "(Tanpa Judul)" },
                            color = titleColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (isFullScreen) 23.sp else 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = slide.body.ifBlank { "Ketuk tab Edit Isi di bawah untuk menulis konten slide..." },
                            color = if (slide.body.isBlank()) bodyColor.copy(alpha = 0.5f) else bodyColor,
                            fontSize = if (isFullScreen) 15.sp else 13.sp,
                            lineHeight = if (isFullScreen) 23.sp else 19.sp,
                            maxLines = if (isFullScreen) 9 else 6,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "$slideNumber / $totalSlides",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            color = bodyColor.copy(alpha = 0.65f),
                            modifier = Modifier.align(Alignment.End)
                        )
                    }
                }
            }
        }
    }
}
