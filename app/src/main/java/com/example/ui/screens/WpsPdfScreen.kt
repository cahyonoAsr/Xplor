package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.DocumentVisualExtractor
import com.example.data.DocumentVoiceSource
import com.example.data.ReadingChapterMarker
import com.example.data.ReadingProgressRepository
import com.example.data.VoiceDocFormat
import com.example.ui.components.AiPdfConverterBottomSheet
import com.example.ui.components.AiVoiceReaderOverlayHost
import com.example.ui.components.AiVoiceTopBarButton
import com.example.ui.components.ReadingMarkerTopBarButton
import com.example.ui.components.ReadingProgressSheet
import com.example.ui.components.ReadingReadGreen
import com.example.ui.components.ReadingStatusRibbon
import com.example.ui.components.rememberDocumentVoiceController
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private val WpsRed = Color(0xFFC62828)

private class PdfSession(
    private val fd: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) {
    val pageCount: Int = renderer.pageCount
    private val mutex = Mutex()
    private val cache = object : LruCache<Int, Bitmap>(8) {
        override fun entryRemoved(evicted: Boolean, key: Int, oldValue: Bitmap, newValue: Bitmap?) {
            // Let GC reclaim safely after UI stops referencing it
        }
    }

    suspend fun renderPage(index: Int, targetWidth: Int = 1120): Bitmap? {
        if (index !in 0 until pageCount) return null
        cache.get(index)?.let { if (!it.isRecycled) return it }
        return mutex.withLock {
            cache.get(index)?.let { if (!it.isRecycled) return@withLock it }
            withContext(Dispatchers.IO) {
                runCatching {
                    val page = renderer.openPage(index)
                    val ratio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                    val targetH = (ratio * targetWidth).toInt().coerceIn(220, 2400)
                    val bmp = Bitmap.createBitmap(targetWidth, targetH, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()
                    cache.put(index, bmp)
                    bmp
                }.getOrNull()
            }
        }
    }

    fun close() {
        cache.evictAll()
        runCatching { renderer.close() }
        runCatching { fd.close() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfViewerScreen(
    filePath: String,
    fileName: String,
    onOpenExternal: () -> Unit,
    onOpenConvertedFile: (File) -> Unit = {},
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    var session by remember(filePath) { mutableStateOf<PdfSession?>(null) }
    var fallbackPhotoBitmap by remember(filePath) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(filePath) { mutableStateOf(true) }
    var errorMsg by remember(filePath) { mutableStateOf<String?>(null) }

    var zoomScale by remember(filePath) { mutableFloatStateOf(1f) }
    var nightMode by remember { mutableStateOf(false) }
    var singlePageMode by remember { mutableStateOf(false) }
    var singlePageIndex by remember(filePath) { mutableIntStateOf(0) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var jumpInput by remember { mutableStateOf("") }
    var showAiConverterSheet by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val currentVisiblePage by remember(singlePageMode, singlePageIndex) {
        derivedStateOf {
            if (singlePageMode) singlePageIndex else listState.firstVisibleItemIndex
        }
    }

    val nightFilter = remember {
        ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    -0.88f, 0f, 0f, 0f, 232f,
                    0f, -0.88f, 0f, 0f, 228f,
                    0f, 0f, -0.82f, 0f, 215f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }

    LaunchedEffect(filePath) {
        isLoading = true
        errorMsg = null
        fallbackPhotoBitmap = null
        val opened = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(filePath)
                val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(fd)
                PdfSession(fd, renderer)
            }
        }
        opened.onSuccess { session = it }.onFailure { pdfErr ->
            // Graceful fallback if this .pdf file is actually a raw photo/image!
            val photoBmp = withContext(Dispatchers.IO) {
                val f = File(filePath)
                if (DocumentVisualExtractor.isRawImageFile(f)) {
                    DocumentVisualExtractor.decodeFileSampled(f, maxDimension = 1440)
                } else null
            }
            if (photoBmp != null) {
                fallbackPhotoBitmap = photoBmp
            } else {
                errorMsg = pdfErr.message ?: "Gagal membuka dokumen PDF"
            }
        }
        isLoading = false
    }

    DisposableEffect(filePath) {
        onDispose {
            session?.close()
            session = null
            fallbackPhotoBitmap?.let { if (!it.isRecycled) it.recycle() }
            fallbackPhotoBitmap = null
        }
    }

    val context = LocalContext.current
    LaunchedEffect(context) {
        ReadingProgressRepository.ensureInitialized(context)
    }
    val allReadingProgress by ReadingProgressRepository.progressFlow.collectAsStateWithLifecycle()
    val readingState = allReadingProgress[filePath]
    var showReadingSheet by remember { mutableStateOf(false) }
    var hasAutoResumed by remember(filePath) { mutableStateOf(false) }

    val totalPages = session?.pageCount ?: if (fallbackPhotoBitmap != null) 1 else 0

    // Automatically resume to the last read page when reopening this PDF
    LaunchedEffect(session, totalPages) {
        if (!hasAutoResumed && totalPages > 1) {
            hasAutoResumed = true
            val savedPage = ReadingProgressRepository.getState(filePath)?.lastPositionIndex ?: 0
            if (savedPage in 1 until totalPages) {
                singlePageIndex = savedPage
                listState.scrollToItem(savedPage)
            }
        }
    }

    // Automatically remember the furthest/current reading page so reading never restarts from scratch
    LaunchedEffect(currentVisiblePage, totalPages, hasAutoResumed) {
        if (totalPages > 0 && (hasAutoResumed || totalPages == 1)) {
            val clamped = currentVisiblePage.coerceIn(0, totalPages - 1)
            if (clamped > 0 || readingState != null) {
                ReadingProgressRepository.updateLastPosition(
                    context = context,
                    filePath = filePath,
                    fileName = fileName,
                    unitLabel = "Hal",
                    positionIndex = clamped,
                    totalUnits = totalPages
                )
            }
        }
    }

    fun jumpToPdfPage(pageIdx: Int) {
        val target = pageIdx.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        if (singlePageMode) {
            singlePageIndex = target
        } else {
            scope.launch { listState.animateScrollToItem(target) }
        }
    }

    val voiceController = rememberDocumentVoiceController(key = filePath) {
        object : DocumentVoiceSource {
            override val filePath: String = filePath
            override val fileName: String = fileName
            override val format: VoiceDocFormat = VoiceDocFormat.PDF
            override fun getCurrentPageOrIndex(): Int = currentVisiblePage.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
            override fun getTotalPages(): Int = totalPages.coerceAtLeast(1)
            override suspend fun renderVisualPageBitmap(pageIndex: Int): Bitmap? {
                return session?.renderPage(pageIndex, targetWidth = 1152) ?: fallbackPhotoBitmap
            }
            override fun onTurnToPage(pageIndex: Int) {
                jumpToPdfPage(pageIndex)
            }
        }
    }
    val voiceState by voiceController.state.collectAsStateWithLifecycle()
    var showAiTableSheet by remember { mutableStateOf(false) }
    var showAiStudySheet by remember { mutableStateOf(false) }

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
                                    text = "PDF",
                                    color = Color.White,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 10.sp,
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
                        if (totalPages > 0) {
                            Text(
                                text = "Hal ${(currentVisiblePage + 1).coerceIn(1, totalPages)} / $totalPages · ${(zoomScale * 100).toInt()}%",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.5.sp,
                                color = Color.White.copy(alpha = 0.85f)
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("pdf_back_btn")) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = Color.White
                        )
                    }
                },
                actions = {
                    if (totalPages > 0) {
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
                            onClick = { showAiConverterSheet = true },
                            modifier = Modifier.testTag("pdf_ai_convert_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = "Konversi PDF ke DOCX/TXT & Salin AI",
                                tint = Color(0xFFFFF176)
                            )
                        }
                        IconButton(
                            onClick = { showAiTableSheet = true },
                            modifier = Modifier.testTag("pdf_ai_table_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.TableChart,
                                contentDescription = "Ekstrak Tabel / Nota PDF ke Excel",
                                tint = Color.White
                            )
                        }
                        IconButton(
                            onClick = { showAiStudySheet = true },
                            modifier = Modifier.testTag("pdf_ai_study_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Psychology,
                                contentDescription = "AI Mind Map, Kuis & Sensor Privasi",
                                tint = Color.White
                            )
                        }
                    }
                    IconButton(onClick = { nightMode = !nightMode }) {
                        Icon(
                            imageVector = if (nightMode) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                            contentDescription = "Mode malam",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = {
                        if (!singlePageMode) singlePageIndex = listState.firstVisibleItemIndex
                        singlePageMode = !singlePageMode
                    }) {
                        Icon(
                            imageVector = if (singlePageMode) Icons.Filled.ViewAgenda else Icons.Filled.ViewCarousel,
                            contentDescription = "Ubah mode halaman",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = onOpenExternal) {
                        Icon(Icons.Filled.OpenInNew, contentDescription = "Buka di aplikasi lain", tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = WpsRed)
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                AiVoiceReaderOverlayHost(
                    controller = voiceController,
                    accentColor = WpsRed,
                    applyNavigationPadding = totalPages == 0
                )
                if (totalPages > 0) {
                    Surface(
                        color = if (nightMode) Color(0xFF1A1D22) else MaterialTheme.colorScheme.surfaceContainerHighest,
                        tonalElevation = 4.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        if (totalPages > 1) {
                            Slider(
                                value = currentVisiblePage.toFloat().coerceIn(0f, (totalPages - 1).toFloat()),
                                onValueChange = { v ->
                                    val target = v.toInt().coerceIn(0, totalPages - 1)
                                    if (singlePageMode) {
                                        singlePageIndex = target
                                    } else {
                                        scope.launch { listState.scrollToItem(target) }
                                    }
                                },
                                valueRange = 0f..(totalPages - 1).toFloat(),
                                colors = SliderDefaults.colors(thumbColor = WpsRed, activeTrackColor = WpsRed),
                                modifier = Modifier.height(26.dp)
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            TextButton(
                                onClick = {
                                    jumpInput = "${(currentVisiblePage + 1).coerceIn(1, totalPages)}"
                                    showJumpDialog = true
                                }
                            ) {
                                Text(
                                    text = "Hal ${currentVisiblePage + 1} / $totalPages",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = WpsRed
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (singlePageMode) {
                                    IconButton(
                                        onClick = { if (singlePageIndex > 0) singlePageIndex-- },
                                        enabled = singlePageIndex > 0
                                    ) { Icon(Icons.Filled.ChevronLeft, contentDescription = "Sebelumnya") }
                                    IconButton(
                                        onClick = { if (singlePageIndex < totalPages - 1) singlePageIndex++ },
                                        enabled = singlePageIndex < totalPages - 1
                                    ) { Icon(Icons.Filled.ChevronRight, contentDescription = "Berikutnya") }
                                }
                                IconButton(onClick = { zoomScale = (zoomScale - 0.25f).coerceAtLeast(1f) }) {
                                    Icon(Icons.Filled.Remove, contentDescription = "Perkecil")
                                }
                                Text(
                                    text = "${(zoomScale * 100).toInt()}%",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                IconButton(onClick = { zoomScale = (zoomScale + 0.25f).coerceAtMost(3f) }) {
                                    Icon(Icons.Filled.Add, contentDescription = "Perbesar")
                                }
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
        ) {
            if (totalPages > 0) {
                val safePage = currentVisiblePage.coerceIn(0, totalPages - 1)
                val isCurPageRead = readingState?.isCompleted == true ||
                    (readingState?.readUnitIndices?.contains(safePage) == true) ||
                    (readingState?.chapters?.any { it.isRead && it.positionIndex == safePage } == true)
                ReadingStatusRibbon(
                    readingState = readingState,
                    currentPositionIndex = safePage,
                    totalUnits = totalPages,
                    unitLabel = "Hal",
                    accentColor = WpsRed,
                    isCurrentUnitRead = isCurPageRead,
                    onQuickMarkNextChapter = { babTitle ->
                        ReadingProgressRepository.addOrUpdateChapterMarker(
                            context = context,
                            filePath = filePath,
                            fileName = fileName,
                            unitLabel = "Hal",
                            title = babTitle,
                            positionIndex = safePage,
                            totalUnits = totalPages,
                            isRead = true
                        )
                    },
                    onToggleCurrentUnitRead = {
                        ReadingProgressRepository.toggleUnitRead(
                            context = context,
                            filePath = filePath,
                            fileName = fileName,
                            unitLabel = "Hal",
                            positionIndex = safePage,
                            totalUnits = totalPages
                        )
                    },
                    onJumpToLastRead = {
                        val saved = readingState?.lastPositionIndex ?: 0
                        jumpToPdfPage(saved)
                    },
                    onOpenSheet = { showReadingSheet = true }
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(if (nightMode) Color(0xFF101216) else Color(0xFFE4E8EE))
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoom, _ ->
                            zoomScale = (zoomScale * zoom).coerceIn(1f, 3f)
                        }
                    }
            ) {
                when {
                    isLoading -> {
                        CircularProgressIndicator(color = WpsRed, modifier = Modifier.align(Alignment.Center))
                    }
                    errorMsg != null -> {
                        Text(
                            text = errorMsg ?: "",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        )
                    }
                    session != null -> {
                        val activeSession = session!!
                        if (singlePageMode) {
                            val pageChapters = readingState?.chapters?.filter { it.positionIndex == singlePageIndex }.orEmpty()
                            val isPageRead = readingState?.isCompleted == true ||
                                (readingState?.readUnitIndices?.contains(singlePageIndex) == true) ||
                                pageChapters.any { it.isRead }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp)
                                    .graphicsLayer(scaleX = zoomScale, scaleY = zoomScale)
                            ) {
                                PdfLazyPageCard(
                                    session = activeSession,
                                    pageIndex = singlePageIndex,
                                    totalPages = totalPages,
                                    colorFilter = if (nightMode) nightFilter else null,
                                    isPageRead = isPageRead,
                                    chapterMarkers = pageChapters,
                                    onTogglePageRead = {
                                        ReadingProgressRepository.toggleUnitRead(
                                            context = context,
                                            filePath = filePath,
                                            fileName = fileName,
                                            unitLabel = "Hal",
                                            positionIndex = singlePageIndex,
                                            totalUnits = totalPages
                                        )
                                    }
                                )
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer(scaleX = zoomScale, scaleY = zoomScale)
                            ) {
                                items(count = totalPages, key = { it }) { idx ->
                                    val pageChapters = readingState?.chapters?.filter { it.positionIndex == idx }.orEmpty()
                                    val isPageRead = readingState?.isCompleted == true ||
                                        (readingState?.readUnitIndices?.contains(idx) == true) ||
                                        pageChapters.any { it.isRead }
                                    PdfLazyPageCard(
                                        session = activeSession,
                                        pageIndex = idx,
                                        totalPages = totalPages,
                                        colorFilter = if (nightMode) nightFilter else null,
                                        isPageRead = isPageRead,
                                        chapterMarkers = pageChapters,
                                        onTogglePageRead = {
                                            ReadingProgressRepository.toggleUnitRead(
                                                context = context,
                                                filePath = filePath,
                                                fileName = fileName,
                                                unitLabel = "Hal",
                                                positionIndex = idx,
                                                totalUnits = totalPages
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                    fallbackPhotoBitmap != null -> {
                        val photo = fallbackPhotoBitmap!!
                        if (!photo.isRecycled) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp)
                                    .graphicsLayer(scaleX = zoomScale, scaleY = zoomScale)
                            ) {
                                Image(
                                    bitmap = photo.asImageBitmap(),
                                    contentDescription = fileName,
                                    contentScale = ContentScale.Fit,
                                    colorFilter = if (nightMode) nightFilter else null,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showReadingSheet && totalPages > 0) {
        val safePage = currentVisiblePage.coerceIn(0, totalPages - 1)
        ReadingProgressSheet(
            fileName = fileName,
            readingState = readingState,
            currentPositionIndex = safePage,
            totalUnits = totalPages,
            unitLabel = "Hal",
            accentColor = WpsRed,
            onAddChapterMarker = { title, note, posIdx ->
                ReadingProgressRepository.addOrUpdateChapterMarker(
                    context = context,
                    filePath = filePath,
                    fileName = fileName,
                    unitLabel = "Hal",
                    title = title,
                    positionIndex = posIdx,
                    totalUnits = totalPages,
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
            onMarkUpToCurrentRead = {
                ReadingProgressRepository.markUpToCurrentAsRead(
                    context = context,
                    filePath = filePath,
                    fileName = fileName,
                    unitLabel = "Hal",
                    upToIndex = safePage,
                    totalUnits = totalPages
                )
            },
            onToggleDocumentCompleted = { done ->
                ReadingProgressRepository.setDocumentCompleted(
                    context = context,
                    filePath = filePath,
                    fileName = fileName,
                    unitLabel = "Hal",
                    totalUnits = totalPages,
                    completed = done
                )
            },
            onJumpToPosition = { pos -> jumpToPdfPage(pos) },
            onResetProgress = { ReadingProgressRepository.resetProgress(context, filePath) },
            onDismiss = { showReadingSheet = false }
        )
    }

    if (showAiConverterSheet && totalPages > 0) {
        AiPdfConverterBottomSheet(
            filePath = filePath,
            fileName = fileName,
            currentPageIndex = currentVisiblePage,
            totalPages = totalPages,
            renderPageBitmap = { idx ->
                session?.renderPage(idx, targetWidth = 1280) ?: fallbackPhotoBitmap
            },
            onOpenConvertedFile = onOpenConvertedFile,
            onDismiss = { showAiConverterSheet = false }
        )
    }

    if (showJumpDialog) {
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            title = { Text("Lompat ke Halaman") },
            text = {
                OutlinedTextField(
                    value = jumpInput,
                    onValueChange = { jumpInput = it.filter(Char::isDigit) },
                    label = { Text("Nomor halaman (1–$totalPages)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pageNum = (jumpInput.toIntOrNull() ?: 1).coerceIn(1, totalPages.coerceAtLeast(1)) - 1
                        if (singlePageMode) singlePageIndex = pageNum
                        else scope.launch { listState.scrollToItem(pageNum) }
                        showJumpDialog = false
                    }
                ) { Text("Buka") }
            },
            dismissButton = {
                TextButton(onClick = { showJumpDialog = false }) { Text("Batal") }
            }
        )
    }

    if (showAiTableSheet) {
        com.example.ui.components.AiTableExtractorBottomSheet(
            sourceFiles = listOf(File(filePath)),
            onOpenGeneratedFile = { file ->
                showAiTableSheet = false
                onOpenConvertedFile(file)
            },
            onDismiss = { showAiTableSheet = false }
        )
    }

    if (showAiStudySheet) {
        com.example.ui.components.AiStudyAndRedactorBottomSheet(
            filePath = filePath,
            documentTitle = fileName,
            loadSourceTextAndBitmaps = {
                val pages = buildList {
                    val maxP = totalPages.coerceAtMost(4)
                    for (i in 0 until maxP) {
                        val bmp = session?.renderPage(i, targetWidth = 1024)
                            ?: if (i == 0) fallbackPhotoBitmap?.let { it.copy(it.config ?: Bitmap.Config.ARGB_8888, false) } else null
                        if (bmp != null) add(bmp)
                    }
                }
                "" to pages
            },
            onOpenGeneratedFile = { file ->
                showAiStudySheet = false
                onOpenConvertedFile(file)
            },
            onDismiss = { showAiStudySheet = false }
        )
    }
}

@Composable
private fun PdfLazyPageCard(
    session: PdfSession,
    pageIndex: Int,
    totalPages: Int,
    colorFilter: ColorFilter?,
    isPageRead: Boolean = false,
    chapterMarkers: List<ReadingChapterMarker> = emptyList(),
    onTogglePageRead: () -> Unit = {}
) {
    var bitmap by remember(session, pageIndex) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(session, pageIndex) {
        bitmap = session.renderPage(pageIndex)
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        shadowElevation = 3.dp,
        color = Color.White,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            if (chapterMarkers.isNotEmpty() || isPageRead) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ReadingReadGreen.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "Sudah dibaca",
                        tint = ReadingReadGreen,
                        modifier = Modifier.size(14.dp)
                    )
                    val label = if (chapterMarkers.isNotEmpty()) {
                        chapterMarkers.joinToString(" · ") { ch ->
                            if (ch.isRead) "${ch.title} (Sudah Dibaca)" else ch.title
                        }
                    } else {
                        "Halaman ${pageIndex + 1} Sudah Dibaca"
                    }
                    Text(
                        text = label,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = ReadingReadGreen,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            val bmp = bitmap
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Halaman ${pageIndex + 1}",
                    contentScale = ContentScale.FillWidth,
                    colorFilter = colorFilter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat())
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.707f)
                ) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onTogglePageRead)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("pdf_page_read_toggle_$pageIndex")
                ) {
                    Icon(
                        imageVector = if (isPageRead) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                        contentDescription = "Tandai halaman dibaca",
                        tint = if (isPageRead) ReadingReadGreen else Color.Gray,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (isPageRead) "Sudah Dibaca" else "Tandai Dibaca",
                        fontSize = 10.5.sp,
                        fontWeight = if (isPageRead) FontWeight.Bold else FontWeight.Medium,
                        color = if (isPageRead) ReadingReadGreen else Color.Gray
                    )
                }
                Text(
                    text = "${pageIndex + 1} / $totalPages",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    color = Color.Gray
                )
            }
        }
    }
}
