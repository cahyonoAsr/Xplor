package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.example.data.FileFormatters
import com.example.data.HeifHevcMediaSupport
import com.example.data.XplorImageLoaderProvider
import com.example.ui.i18n.XplorStrings
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val ViewerBg = Color.Black
private val StripBlueBorder = Color(0xFF38BDF8)
private val StripCardBg = Color(0xFF1A2026)
private val StripInactiveBorder = Color(0xFF333B44)
private val ActionBarBg = Color(0xFF0A0D10)
private val ActionCenterPill = Color(0xFF0A3A5C)
private val ActionAccentCyan = Color(0xFF4FC3F7)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoGalleryScreen(
    galleryPaths: List<String>,
    initialIndex: Int,
    strings: XplorStrings,
    onOpenConvertedFile: (File) -> Unit = {},
    onShareFile: (File) -> Unit = {},
    onOpenExternal: (File) -> Unit = {},
    onDeleteFile: (File) -> Unit = {},
    onFilesChanged: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    val imageLoader = remember(context) { XplorImageLoaderProvider.get(context) }

    // Optimal full-screen decode cap so 12MP–50MP photos render crisp at 120fps without GPU stalls
    val fullDecodeMaxPx = remember(configuration, density) {
        val wPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
        val hPx = with(density) { configuration.screenHeightDp.dp.roundToPx() }
        (max(wPx, hPx) * 1.35f).roundToInt().coerceIn(1280, 2400)
    }

    val activePaths = remember(galleryPaths) {
        mutableStateListOf<String>().apply { addAll(galleryPaths) }
    }
    val safeInitial = remember(galleryPaths, initialIndex) {
        initialIndex.coerceIn(0, (galleryPaths.size - 1).coerceAtLeast(0))
    }

    val pagerState = rememberPagerState(
        initialPage = safeInitial,
        pageCount = { activePaths.size.coerceAtLeast(1) }
    )
    val stripState = rememberLazyListState(initialFirstVisibleItemIndex = safeInitial)
    val stripSlotWidthPx = remember(density) { with(density) { 88.dp.toPx() } }

    var showControls by remember { mutableStateOf(true) }
    var isCurrentZoomed by remember { mutableStateOf(false) }
    var isCurrentLoading by remember { mutableStateOf(false) }
    var slideshowActive by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showQuickActionsSheet by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var isCropMode by remember { mutableStateOf(false) }
    var isSavingCrop by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var showAiConverterSheet by remember { mutableStateOf(false) }
    var showAiTableSheet by remember { mutableStateOf(false) }

    val pageRotations = remember { mutableStateMapOf<String, Float>() }

    val currentIndex = pagerState.currentPage.coerceIn(0, (activePaths.size - 1).coerceAtLeast(0))
    val currentPath = activePaths.getOrNull(currentIndex)
    val currentFile = remember(currentPath) { currentPath?.let { File(it) } }
    val currentRotation = currentPath?.let { pageRotations[it] ?: 0f } ?: 0f

    BackHandler {
        when {
            isCropMode -> isCropMode = false
            showQuickActionsSheet -> showQuickActionsSheet = false
            showInfoDialog -> showInfoDialog = false
            else -> onBack()
        }
    }

    // 1:1 real-time lockstep sync: as the user swipes the main photo left/right,
    // the 3D CoverFlow filmstrip tracks every pixel smoothly in real time.
    LaunchedEffect(pagerState, stripState, stripSlotWidthPx) {
        snapshotFlow {
            Triple(
                pagerState.currentPage,
                pagerState.currentPageOffsetFraction,
                pagerState.isScrollInProgress
            )
        }
            .distinctUntilChanged()
            .collect { (page, offsetFraction, pagerScrolling) ->
                if (activePaths.isEmpty() || page !in activePaths.indices) return@collect
                if (stripState.isScrollInProgress && !pagerScrolling) return@collect
                val totalOffsetPx = (offsetFraction * stripSlotWidthPx).roundToInt()
                if (pagerScrolling) {
                    val targetIdx = if (totalOffsetPx < 0 && page > 0) page - 1 else page
                    val pixelOffset = if (totalOffsetPx < 0 && page > 0) {
                        (stripSlotWidthPx + totalOffsetPx).roundToInt().coerceAtLeast(0)
                    } else {
                        totalOffsetPx.coerceAtLeast(0)
                    }
                    stripState.scrollToItem(targetIdx, pixelOffset)
                } else {
                    stripState.animateScrollToItem(page, 0)
                }
            }
    }

    // Bi-directional sync: when the user swipes the bottom 3D filmstrip directly,
    // smoothly sync the main photo to the centered thumbnail.
    LaunchedEffect(stripState, pagerState) {
        snapshotFlow { stripState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { stripScrolling ->
                if (!stripScrolling && !pagerState.isScrollInProgress && activePaths.isNotEmpty()) {
                    val info = stripState.layoutInfo
                    val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2
                    val centered = info.visibleItemsInfo.minByOrNull { item ->
                        abs((item.offset + item.size / 2) - viewportCenter)
                    }
                    val targetPage = centered?.index ?: return@collect
                    if (targetPage in activePaths.indices && targetPage != pagerState.currentPage) {
                        pagerState.scrollToPage(targetPage)
                    }
                }
            }
    }

    // Aggressive background pre-decoding of neighboring photos and thumbnails
    // so rapid left/right swipes hit RAM cache on frame 1 with zero stutter.
    LaunchedEffect(currentIndex, activePaths.size, fullDecodeMaxPx) {
        isCurrentZoomed = false
        if (activePaths.isEmpty()) return@LaunchedEffect
        val fullRange = (currentIndex - 3).coerceAtLeast(0)..(currentIndex + 3).coerceAtMost(activePaths.lastIndex)
        for (i in fullRange) {
            if (i == currentIndex) continue
            val p = activePaths.getOrNull(i) ?: continue
            val req = ImageRequest.Builder(context)
                .data(File(p))
                .size(fullDecodeMaxPx)
                .precision(Precision.INEXACT)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .allowHardware(!HeifHevcMediaSupport.isHeifExtension(p))
                .build()
            imageLoader.enqueue(req)
        }
        val thumbRange = (currentIndex - 8).coerceAtLeast(0)..(currentIndex + 8).coerceAtMost(activePaths.lastIndex)
        for (i in thumbRange) {
            val p = activePaths.getOrNull(i) ?: continue
            val thumbReq = ImageRequest.Builder(context)
                .data(File(p))
                .size(160)
                .precision(Precision.INEXACT)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .allowHardware(!HeifHevcMediaSupport.isHeifExtension(p))
                .build()
            imageLoader.enqueue(thumbReq)
        }
    }

    LaunchedEffect(slideshowActive, currentIndex, activePaths.size) {
        if (slideshowActive && activePaths.size > 1 && !isCropMode) {
            delay(3000L)
            val next = (currentIndex + 1) % activePaths.size
            pagerState.animateScrollToPage(
                page = next,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    LaunchedEffect(statusBanner) {
        if (statusBanner != null) {
            delay(2600L)
            statusBanner = null
        }
    }

    val voiceController = com.example.ui.components.rememberDocumentVoiceController(
        key = activePaths.firstOrNull() ?: "photo_gallery"
    ) {
        object : com.example.data.DocumentVoiceSource {
            override val filePath: String = currentFile?.absolutePath.orEmpty()
            override val fileName: String = currentFile?.name ?: "Foto Dokumen"
            override val format: com.example.data.VoiceDocFormat = com.example.data.VoiceDocFormat.IMAGE
            override fun getCurrentPageOrIndex(): Int = currentIndex
            override fun getTotalPages(): Int = activePaths.size.coerceAtLeast(1)
            override suspend fun renderVisualPageBitmap(pageIndex: Int): Bitmap? {
                val path = activePaths.getOrNull(pageIndex) ?: return null
                return withContext(Dispatchers.IO) {
                    HeifHevcMediaSupport.decodeImageSampled(File(path), maxDimension = 1280)
                }
            }
            override fun onTurnToPage(pageIndex: Int) {
                if (pageIndex in activePaths.indices) {
                    scope.launch { pagerState.animateScrollToPage(pageIndex) }
                }
            }
        }
    }
    val voiceState by voiceController.state.collectAsStateWithLifecycle()

    // Responsive, zero-bounce spring fling physics for effortless left/right swiping
    val smoothPagerFling = PagerDefaults.flingBehavior(
        state = pagerState,
        pagerSnapDistance = PagerSnapDistance.atMost(1),
        snapAnimationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        snapPositionalThreshold = 0.25f
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ViewerBg)
    ) {
        // 1. Main Full-Screen Swipeable Photo Pager (ultra-smooth left/right gesture)
        if (activePaths.isNotEmpty()) {
            HorizontalPager(
                state = pagerState,
                flingBehavior = smoothPagerFling,
                pageSpacing = 12.dp,
                userScrollEnabled = !isCurrentZoomed && !isCropMode,
                beyondViewportPageCount = 2,
                key = { idx -> activePaths.getOrNull(idx) ?: idx },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("photo_horizontal_pager")
            ) { page ->
                val path = activePaths.getOrNull(page)
                if (path != null) {
                    val file = remember(path) { File(path) }
                    val rotation = pageRotations[path] ?: 0f
                    ZoomablePhotoPage(
                        file = file,
                        rotationDeg = rotation,
                        fullDecodeMaxPx = fullDecodeMaxPx,
                        imageLoader = imageLoader,
                        isActivePage = page == currentIndex,
                        isCropMode = isCropMode && page == currentIndex,
                        onZoomChanged = { zoomed ->
                            if (page == currentIndex) isCurrentZoomed = zoomed
                        },
                        onLoadingChanged = { loading ->
                            if (page == currentIndex) isCurrentLoading = loading
                        },
                        onSingleTap = {
                            if (!isCropMode) showControls = !showControls
                        }
                    )
                }
            }
        }

        // 2. Top-Left Minimal Circular Loading Indicator (matches video frames 00:04–00:11)
        if (isCurrentLoading || isSavingCrop) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 14.dp, top = 12.dp)
            ) {
                CircularProgressIndicator(
                    color = ActionAccentCyan,
                    trackColor = Color(0x33FFFFFF),
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .size(18.dp)
                        .testTag("photo_loading_spinner")
                )
            }
        }

        // 3. Top-Right 3-Dot Overflow Icon (matches video exactly)
        AnimatedVisibility(
            visible = showControls && !isCropMode,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(150)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 4.dp, end = 4.dp)
        ) {
            Box {
                IconButton(
                    onClick = { showOverflowMenu = true },
                    modifier = Modifier.testTag("photo_overflow_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "Menu foto",
                        tint = Color.White
                    )
                }

                DropdownMenu(
                    expanded = showOverflowMenu,
                    onDismissRequest = { showOverflowMenu = false },
                    containerColor = Color(0xFF1A2026)
                ) {
                    if (currentFile != null) {
                        DropdownMenuItem(
                            text = { Text(strings.rotateImage, color = Color.White) },
                            leadingIcon = {
                                Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null, tint = ActionAccentCyan)
                            },
                            onClick = {
                                showOverflowMenu = false
                                val nextRot = ((pageRotations[currentFile.absolutePath] ?: 0f) + 90f) % 360f
                                pageRotations[currentFile.absolutePath] = nextRot
                            }
                        )
                        if (activePaths.size > 1) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (slideshowActive) strings.slideshowStop else strings.slideshowPlay,
                                        color = Color.White
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Slideshow,
                                        contentDescription = null,
                                        tint = if (slideshowActive) ActionAccentCyan else Color.White
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    slideshowActive = !slideshowActive
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Info & Detail Foto", color = Color.White) },
                            leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null, tint = Color.White) },
                            onClick = {
                                showOverflowMenu = false
                                showInfoDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Bagikan Foto", color = Color.White) },
                            leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null, tint = Color.White) },
                            onClick = {
                                showOverflowMenu = false
                                onShareFile(currentFile)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Buka di Aplikasi Lain", color = Color.White) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = Color.White) },
                            onClick = {
                                showOverflowMenu = false
                                onOpenExternal(currentFile)
                            }
                        )
                        HorizontalDivider(color = Color(0xFF2D3640))
                        DropdownMenuItem(
                            text = { Text("Baca Foto dengan Suara AI", color = Color.White) },
                            leadingIcon = {
                                Icon(
                                    Icons.Filled.RecordVoiceOver,
                                    contentDescription = null,
                                    tint = if (voiceState.isActive) ActionAccentCyan else Color(0xFF80CBC4)
                                )
                            },
                            onClick = {
                                showOverflowMenu = false
                                if (voiceState.isActive) voiceController.openSheet()
                                else voiceController.openAndStart(expandSheet = false)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Konversi Foto ke DOCX / TXT", color = Color.White) },
                            leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = Color(0xFFFFF176)) },
                            onClick = {
                                showOverflowMenu = false
                                showAiConverterSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Ekstrak Tabel / KTP ke Excel", color = Color.White) },
                            leadingIcon = { Icon(Icons.Filled.TableChart, contentDescription = null, tint = Color(0xFF81C784)) },
                            onClick = {
                                showOverflowMenu = false
                                showAiTableSheet = true
                            }
                        )
                        HorizontalDivider(color = Color(0xFF2D3640))
                        DropdownMenuItem(
                            text = { Text("Hapus Foto", color = Color(0xFFFF8A80)) },
                            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = Color(0xFFFF8A80)) },
                            onClick = {
                                showOverflowMenu = false
                                showDeleteConfirm = true
                            }
                        )
                    }
                }
            }
        }

        // Transient status pill (e.g., after crop saved)
        statusBanner?.let { banner ->
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xE6102A3A),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp)
            ) {
                Text(
                    text = banner,
                    color = Color(0xFFE0F7FA),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }

        // 4. Interactive Crop Overlay when Crop icon is tapped
        if (isCropMode && currentFile != null) {
            PhotoCropOverlay(
                file = currentFile,
                rotationDeg = currentRotation,
                isSaving = isSavingCrop,
                onRotate = {
                    val nextRot = ((pageRotations[currentFile.absolutePath] ?: 0f) + 90f) % 360f
                    pageRotations[currentFile.absolutePath] = nextRot
                },
                onCancel = { isCropMode = false },
                onConfirmCrop = { normRect ->
                    scope.launch {
                        isSavingCrop = true
                        val saved = saveCroppedCopy(
                            sourceFile = currentFile,
                            rotationDeg = pageRotations[currentFile.absolutePath] ?: 0f,
                            normRect = normRect
                        )
                        isSavingCrop = false
                        isCropMode = false
                        if (saved != null) {
                            onFilesChanged()
                            val insertAt = (currentIndex + 1).coerceAtMost(activePaths.size)
                            activePaths.add(insertAt, saved.absolutePath)
                            pagerState.animateScrollToPage(insertAt)
                            statusBanner = "Disimpan: ${saved.name}"
                        } else {
                            statusBanner = "Gagal menyimpan hasil potong"
                        }
                    }
                }
            )
        }

        // 5. Bottom Overlay: Counter + 3D Perspective CoverFlow Filmstrip + 3-Segment Action Bar
        AnimatedVisibility(
            visible = showControls && !isCropMode,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xD9000000))
            ) {
                // AI Voice reader mini bar (if active)
                com.example.ui.components.AiVoiceReaderOverlayHost(
                    controller = voiceController,
                    accentColor = Color(0xFF00897B),
                    applyNavigationPadding = false
                )

                // Counter ("1/997") aligned left right above the filmstrip, matching the video
                Text(
                    text = "${currentIndex + 1}/${activePaths.size.coerceAtLeast(1)}",
                    color = Color(0xFFB8C0C8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier
                        .padding(start = 10.dp, top = 4.dp, bottom = 2.dp)
                        .testTag("photo_counter_label")
                )

                // 3D Perspective CoverFlow Thumbnail Filmstrip
                if (activePaths.isNotEmpty()) {
                    CoverFlowThumbnailStrip(
                        paths = activePaths,
                        currentIndex = currentIndex,
                        stripState = stripState,
                        imageLoader = imageLoader,
                        onSelectIndex = { idx ->
                            scope.launch {
                                pagerState.animateScrollToPage(idx)
                            }
                        }
                    )
                }

                Spacer(Modifier.height(4.dp))

                // Bottom 3-Segment Action Bar: [ < ]  [ ••• (blue pill) ]  [ Crop ]
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ActionBarBg)
                        .navigationBarsPadding()
                        .height(48.dp)
                ) {
                    // Left: Back "<"
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .clickable(onClick = onBack)
                            .testTag("image_viewer_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Kembali",
                            tint = Color(0xFFB4BCC4),
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    // Center: Deep-blue highlighted "•••" quick actions button
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .background(ActionCenterPill)
                            .clickable { showQuickActionsSheet = true }
                            .testTag("photo_center_more_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreHoriz,
                            contentDescription = "Aksi cepat foto",
                            tint = ActionAccentCyan,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    // Right: Crop icon
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .clickable(enabled = currentFile != null) {
                                isCropMode = true
                            }
                            .testTag("photo_crop_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Crop,
                            contentDescription = "Potong & Putar Foto",
                            tint = Color(0xFFB4BCC4),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    // Center "•••" Quick Actions Bottom Sheet
    if (showQuickActionsSheet && currentFile != null) {
        ModalBottomSheet(
            onDismissRequest = { showQuickActionsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF141A20),
            contentColor = Color.White
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = currentFile.name,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${currentIndex + 1}/${activePaths.size} · ${FileFormatters.formatBytes(currentFile.length())} · ${currentFile.extension.uppercase(Locale.ROOT)}",
                    color = Color(0xFF90A4AE),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.5.sp
                )
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = Color(0xFF26323C))

                PhotoSheetActionRow(
                    icon = Icons.AutoMirrored.Filled.RotateRight,
                    label = strings.rotateImage,
                    tint = ActionAccentCyan
                ) {
                    showQuickActionsSheet = false
                    val nextRot = ((pageRotations[currentFile.absolutePath] ?: 0f) + 90f) % 360f
                    pageRotations[currentFile.absolutePath] = nextRot
                }
                PhotoSheetActionRow(
                    icon = Icons.Filled.Crop,
                    label = "Potong & Simpan Salinan",
                    tint = Color(0xFF81D4FA)
                ) {
                    showQuickActionsSheet = false
                    isCropMode = true
                }
                if (activePaths.size > 1) {
                    PhotoSheetActionRow(
                        icon = Icons.Filled.Slideshow,
                        label = if (slideshowActive) strings.slideshowStop else strings.slideshowPlay,
                        tint = if (slideshowActive) ActionAccentCyan else Color.White
                    ) {
                        showQuickActionsSheet = false
                        slideshowActive = !slideshowActive
                    }
                }
                PhotoSheetActionRow(
                    icon = Icons.Filled.Share,
                    label = "Bagikan Foto",
                    tint = Color.White
                ) {
                    showQuickActionsSheet = false
                    onShareFile(currentFile)
                }
                PhotoSheetActionRow(
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    label = "Buka di Aplikasi Lain",
                    tint = Color.White
                ) {
                    showQuickActionsSheet = false
                    onOpenExternal(currentFile)
                }
                PhotoSheetActionRow(
                    icon = Icons.Filled.Info,
                    label = "Info & Resolusi Foto",
                    tint = Color.White
                ) {
                    showQuickActionsSheet = false
                    showInfoDialog = true
                }
                HorizontalDivider(color = Color(0xFF26323C))
                PhotoSheetActionRow(
                    icon = Icons.Filled.RecordVoiceOver,
                    label = "Baca Foto dengan Suara AI",
                    tint = Color(0xFF80CBC4)
                ) {
                    showQuickActionsSheet = false
                    if (voiceState.isActive) voiceController.openSheet()
                    else voiceController.openAndStart(expandSheet = false)
                }
                PhotoSheetActionRow(
                    icon = Icons.Filled.AutoAwesome,
                    label = "Konversi Foto ke DOCX / TXT AI",
                    tint = Color(0xFFFFF176)
                ) {
                    showQuickActionsSheet = false
                    showAiConverterSheet = true
                }
                PhotoSheetActionRow(
                    icon = Icons.Filled.TableChart,
                    label = "Ekstrak Tabel / Nota / KTP ke Excel",
                    tint = Color(0xFF81C784)
                ) {
                    showQuickActionsSheet = false
                    showAiTableSheet = true
                }
                HorizontalDivider(color = Color(0xFF26323C))
                PhotoSheetActionRow(
                    icon = Icons.Filled.Delete,
                    label = "Hapus Foto",
                    tint = Color(0xFFFF8A80)
                ) {
                    showQuickActionsSheet = false
                    showDeleteConfirm = true
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    // Photo Info & EXIF/Format Dialog
    if (showInfoDialog && currentFile != null) {
        var dims by remember(currentFile.absolutePath) { mutableStateOf<Pair<Int, Int>?>(null) }
        LaunchedEffect(currentFile.absolutePath) {
            dims = withContext(Dispatchers.IO) {
                HeifHevcMediaSupport.readImageDimensions(currentFile)
            }
        }
        AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            containerColor = Color(0xFF161D24),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFCFD8DC),
            title = { Text("Detail Foto", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InfoLine("Nama", currentFile.name)
                    InfoLine(
                        "Format",
                        if (HeifHevcMediaSupport.isHeifFile(currentFile)) {
                            "HEIF / HEIC (${currentFile.extension.uppercase(Locale.ROOT)})"
                        } else {
                            currentFile.extension.uppercase(Locale.ROOT).ifBlank { "Gambar" }
                        }
                    )
                    dims?.let { (w, h) ->
                        val mp = (w.toLong() * h.toLong()) / 1_000_000.0
                        InfoLine("Resolusi", "$w × $h (${String.format(Locale.US, "%.1f", mp)} MP)")
                    }
                    InfoLine("Ukuran", FileFormatters.formatBytes(currentFile.length()))
                    InfoLine("Diubah", FileFormatters.formatFullDateWithSeconds(currentFile.lastModified()))
                    InfoLine("Lokasi", currentFile.parent.orEmpty())
                }
            },
            confirmButton = {
                TextButton(onClick = { showInfoDialog = false }) {
                    Text("Tutup", color = ActionAccentCyan)
                }
            }
        )
    }

    // Confirm Delete Dialog
    if (showDeleteConfirm && currentFile != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = Color(0xFF161D24),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFCFD8DC),
            title = { Text("Hapus Foto?", fontWeight = FontWeight.Bold) },
            text = { Text("Hapus \"${currentFile.name}\"?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        val toDelete = currentFile
                        onDeleteFile(toDelete)
                        activePaths.remove(toDelete.absolutePath)
                        if (activePaths.isEmpty()) {
                            onBack()
                        }
                    }
                ) {
                    Text("Hapus", color = Color(0xFFFF8A80), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Batal", color = Color(0xFFB0BEC5))
                }
            }
        )
    }

    if (showAiConverterSheet && currentFile != null) {
        com.example.ui.components.AiPdfConverterBottomSheet(
            filePath = currentFile.absolutePath,
            fileName = currentFile.name,
            currentPageIndex = currentIndex,
            totalPages = activePaths.size.coerceAtLeast(1),
            renderPageBitmap = { idx ->
                val path = activePaths.getOrNull(idx) ?: currentFile.absolutePath
                withContext(Dispatchers.IO) {
                    HeifHevcMediaSupport.decodeImageSampled(File(path), maxDimension = 1280)
                }
            },
            onOpenConvertedFile = onOpenConvertedFile,
            onDismiss = { showAiConverterSheet = false }
        )
    }

    if (showAiTableSheet && currentFile != null) {
        com.example.ui.components.AiTableExtractorBottomSheet(
            sourceFiles = listOf(currentFile),
            onOpenGeneratedFile = { file ->
                showAiTableSheet = false
                onOpenConvertedFile(file)
            },
            onDismiss = { showAiTableSheet = false }
        )
    }
}

@Composable
private fun ZoomablePhotoPage(
    file: File,
    rotationDeg: Float,
    fullDecodeMaxPx: Int,
    imageLoader: ImageLoader,
    isActivePage: Boolean,
    isCropMode: Boolean,
    onZoomChanged: (Boolean) -> Unit,
    onLoadingChanged: (Boolean) -> Unit,
    onSingleTap: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val animScale = remember(file.absolutePath) { Animatable(1f) }
    val animOffsetX = remember(file.absolutePath) { Animatable(0f) }
    val animOffsetY = remember(file.absolutePath) { Animatable(0f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var loadState by remember(file.absolutePath) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }

    LaunchedEffect(isActivePage) {
        if (!isActivePage && animScale.value > 1f) {
            animScale.snapTo(1f)
            animOffsetX.snapTo(0f)
            animOffsetY.snapTo(0f)
        }
    }

    LaunchedEffect(loadState, isActivePage) {
        if (isActivePage) {
            onLoadingChanged(loadState is AsyncImagePainter.State.Loading)
        }
    }

    val isHeif = remember(file.name) { HeifHevcMediaSupport.isHeifExtension(file.name) }
    val request = remember(file.absolutePath, file.lastModified(), fullDecodeMaxPx) {
        ImageRequest.Builder(context)
            .data(file)
            .size(fullDecodeMaxPx)
            .precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .allowHardware(!isHeif)
            .crossfade(false)
            .build()
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(file.absolutePath, isCropMode) {
                if (isCropMode) return@pointerInput
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = { tapOffset ->
                        scope.launch {
                            val zoomSpring = spring<Float>(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium
                            )
                            if (animScale.value > 1.05f) {
                                onZoomChanged(false)
                                launch { animScale.animateTo(1f, zoomSpring) }
                                launch { animOffsetX.animateTo(0f, zoomSpring) }
                                launch { animOffsetY.animateTo(0f, zoomSpring) }
                            } else {
                                val targetScale = 2.6f
                                val cx = containerSize.width / 2f
                                val cy = containerSize.height / 2f
                                val maxX = (containerSize.width * (targetScale - 1f)) / 2f
                                val maxY = (containerSize.height * (targetScale - 1f)) / 2f
                                val targetX = ((cx - tapOffset.x) * (targetScale - 1f)).coerceIn(-maxX, maxX)
                                val targetY = ((cy - tapOffset.y) * (targetScale - 1f)).coerceIn(-maxY, maxY)
                                onZoomChanged(true)
                                launch { animScale.animateTo(targetScale, zoomSpring) }
                                launch { animOffsetX.animateTo(targetX, zoomSpring) }
                                launch { animOffsetY.animateTo(targetY, zoomSpring) }
                            }
                        }
                    }
                )
            }
            .pointerInput(file.absolutePath, isCropMode) {
                if (isCropMode) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        val currentScale = animScale.value

                        // At 1x zoom with a single finger, leave every event untouched
                        // so HorizontalPager receives raw, zero-latency swipe tracking.
                        if (pressedCount < 2 && currentScale <= 1.02f) {
                            continue
                        }

                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val nextScale = (currentScale * zoomChange).coerceIn(1f, 5f)
                        val maxX = (size.width * (nextScale - 1f)) / 2f
                        val maxY = (size.height * (nextScale - 1f)) / 2f

                        // Edge-release handoff: if zoomed in and user swipes past left/right edge
                        // with 1 finger, release horizontal gesture back to HorizontalPager!
                        val atLeftEdge = animOffsetX.value >= maxX - 1.5f && panChange.x > 0f
                        val atRightEdge = animOffsetX.value <= -maxX + 1.5f && panChange.x < 0f
                        val horizontalDominant = abs(panChange.x) > abs(panChange.y) * 1.25f
                        if (pressedCount == 1 && nextScale > 1.02f && horizontalDominant && (atLeftEdge || atRightEdge)) {
                            onZoomChanged(false)
                            continue
                        }

                        val nextX = if (nextScale > 1.02f) {
                            (animOffsetX.value + panChange.x).coerceIn(-maxX, maxX)
                        } else 0f
                        val nextY = if (nextScale > 1.02f) {
                            (animOffsetY.value + panChange.y).coerceIn(-maxY, maxY)
                        } else 0f

                        scope.launch {
                            animScale.snapTo(nextScale)
                            animOffsetX.snapTo(nextX)
                            animOffsetY.snapTo(nextY)
                        }
                        onZoomChanged(nextScale > 1.02f)
                        if (pressedCount >= 2 || nextScale > 1.02f) {
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        // Subtle dark rectangle placeholder while decoding (matches video frames 00:05 & 00:07)
        if (loadState is AsyncImagePainter.State.Loading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .background(Color(0xFF252627))
            )
        }

        if (loadState is AsyncImagePainter.State.Error) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.BrokenImage,
                    contentDescription = null,
                    tint = Color(0xFF78909C),
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = "Tidak dapat menampilkan ${file.name}",
                    color = Color(0xFFB0BEC5),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Draw-phase graphicsLayer lambda skips composition & layout during every zoom/pan frame
        AsyncImage(
            model = request,
            imageLoader = imageLoader,
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            onState = { st -> loadState = st },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = animScale.value
                    scaleY = animScale.value
                    translationX = animOffsetX.value
                    translationY = animOffsetY.value
                    rotationZ = rotationDeg
                }
        )
    }
}

/**
 * 3D Perspective CoverFlow Thumbnail Filmstrip matching the video:
 * - Active centered card is flat with a crisp sky-blue/cyan rounded border
 * - Left and right cards tilt symmetrically in 3D perspective around the Y-axis
 * - Tracks main photo swipes 1:1 in real time AND supports direct smooth snap-swiping
 */
@Composable
private fun CoverFlowThumbnailStrip(
    paths: List<String>,
    currentIndex: Int,
    stripState: androidx.compose.foundation.lazy.LazyListState,
    imageLoader: ImageLoader,
    onSelectIndex: (Int) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val cardWidth = 84.dp
    val cardHeight = 84.dp
    val itemSpacing = 4.dp
    val snapFling = rememberSnapFlingBehavior(lazyListState = stripState)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(92.dp)
            .testTag("photo_coverflow_strip")
    ) {
        val sidePadding = ((maxWidth - cardWidth) / 2f).coerceAtLeast(8.dp)
        val slotWidthPx = with(density) { (cardWidth + itemSpacing).toPx().coerceAtLeast(1f) }
        val cameraDist = with(density) { 11f * density.density }

        LazyRow(
            state = stripState,
            flingBehavior = snapFling,
            contentPadding = PaddingValues(horizontal = sidePadding),
            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(
                items = paths,
                key = { idx, p -> "${idx}_$p" }
            ) { index, path ->
                val file = remember(path) { File(path) }
                val isSelected = index == currentIndex
                val isHeif = remember(path) { HeifHevcMediaSupport.isHeifExtension(path) }
                val thumbRequest = remember(path) {
                    ImageRequest.Builder(context)
                        .data(file)
                        .size(160)
                        .precision(Precision.INEXACT)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .allowHardware(!isHeif)
                        .crossfade(false)
                        .build()
                }

                Box(
                    modifier = Modifier
                        .size(width = cardWidth, height = cardHeight)
                        .zIndex(if (isSelected) 2f else 1f)
                        .graphicsLayer {
                            val layoutInfo = stripState.layoutInfo
                            val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                            val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2f
                            val delta = if (itemInfo != null) {
                                val itemCenter = itemInfo.offset + itemInfo.size / 2f
                                ((itemCenter - viewportCenter) / slotWidthPx).coerceIn(-2.2f, 2.2f)
                            } else {
                                (index - currentIndex).toFloat().coerceIn(-2.2f, 2.2f)
                            }
                            val absDelta = abs(delta)
                            // Center card stays flat; side cards angle inward cleanly like the video
                            val angleFactor = if (absDelta < 0.25f) 0f else {
                                val sign = if (delta < 0f) 1f else -1f
                                sign * ((absDelta - 0.15f).coerceIn(0f, 1.4f) * 24f).coerceAtMost(36f)
                            }
                            rotationY = angleFactor
                            cameraDistance = cameraDist
                            val scaleFactor = (1f - (absDelta * 0.055f)).coerceIn(0.84f, 1f)
                            scaleX = scaleFactor
                            scaleY = scaleFactor
                            alpha = (1f - (absDelta * 0.12f)).coerceIn(0.68f, 1f)
                        }
                        .clip(RoundedCornerShape(9.dp))
                        .background(StripCardBg)
                        .border(
                            width = if (isSelected) 1.8.dp else 1.dp,
                            color = if (isSelected) StripBlueBorder else StripInactiveBorder,
                            shape = RoundedCornerShape(9.dp)
                        )
                        .clickable { onSelectIndex(index) }
                        .testTag("photo_thumb_$index")
                ) {
                    AsyncImage(
                        model = thumbRequest,
                        imageLoader = imageLoader,
                        contentDescription = file.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = 14.dp)
                            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                            .background(Color(0xFF282D32))
                    )

                    // Filename bar at bottom of each thumbnail card (matches video)
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(16.dp)
                            .background(Color(0xE60B0E11))
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = file.name,
                            color = if (isSelected) Color(0xFFE1F5FE) else Color(0xFFB0B8C0),
                            fontSize = 8.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoCropOverlay(
    file: File,
    rotationDeg: Float,
    isSaving: Boolean,
    onRotate: () -> Unit,
    onCancel: () -> Unit,
    onConfirmCrop: (Rect) -> Unit
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var leftNorm by remember { mutableFloatStateOf(0.12f) }
    var topNorm by remember { mutableFloatStateOf(0.16f) }
    var rightNorm by remember { mutableFloatStateOf(0.88f) }
    var bottomNorm by remember { mutableFloatStateOf(0.82f) }
    var activePreset by remember { mutableStateOf("Bebas") }

    fun applyAspectPreset(label: String, ratio: Float?) {
        activePreset = label
        if (ratio == null) {
            leftNorm = 0.10f
            topNorm = 0.14f
            rightNorm = 0.90f
            bottomNorm = 0.84f
            return
        }
        val cx = (leftNorm + rightNorm) / 2f
        val cy = (topNorm + bottomNorm) / 2f
        val containerAspect = if (boxSize.height > 0) boxSize.width.toFloat() / boxSize.height.toFloat() else 0.56f
        var w = 0.78f
        var h = (w * containerAspect) / ratio
        if (h > 0.72f) {
            h = 0.72f
            w = (h * ratio) / containerAspect
        }
        leftNorm = (cx - w / 2f).coerceIn(0.04f, 0.75f)
        rightNorm = (leftNorm + w).coerceIn(leftNorm + 0.15f, 0.96f)
        topNorm = (cy - h / 2f).coerceIn(0.08f, 0.75f)
        bottomNorm = (topNorm + h).coerceIn(topNorm + 0.15f, 0.90f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { boxSize = it }
            .pointerInput(Unit) {
                var dragMode = 0 // 0=move, 1=TL, 2=TR, 3=BL, 4=BR
                detectDragGestures(
                    onDragStart = { pos ->
                        if (boxSize.width <= 0 || boxSize.height <= 0) return@detectDragGestures
                        val lx = leftNorm * boxSize.width
                        val rx = rightNorm * boxSize.width
                        val ty = topNorm * boxSize.height
                        val by = bottomNorm * boxSize.height
                        val touchR = 72f
                        dragMode = when {
                            (pos - Offset(lx, ty)).getDistance() < touchR -> 1
                            (pos - Offset(rx, ty)).getDistance() < touchR -> 2
                            (pos - Offset(lx, by)).getDistance() < touchR -> 3
                            (pos - Offset(rx, by)).getDistance() < touchR -> 4
                            else -> 0
                        }
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        if (boxSize.width <= 0 || boxSize.height <= 0) return@detectDragGestures
                        val dx = dragAmount.x / boxSize.width
                        val dy = dragAmount.y / boxSize.height
                        val minSpan = 0.14f
                        when (dragMode) {
                            1 -> {
                                leftNorm = (leftNorm + dx).coerceIn(0.02f, rightNorm - minSpan)
                                topNorm = (topNorm + dy).coerceIn(0.06f, bottomNorm - minSpan)
                            }
                            2 -> {
                                rightNorm = (rightNorm + dx).coerceIn(leftNorm + minSpan, 0.98f)
                                topNorm = (topNorm + dy).coerceIn(0.06f, bottomNorm - minSpan)
                            }
                            3 -> {
                                leftNorm = (leftNorm + dx).coerceIn(0.02f, rightNorm - minSpan)
                                bottomNorm = (bottomNorm + dy).coerceIn(topNorm + minSpan, 0.92f)
                            }
                            4 -> {
                                rightNorm = (rightNorm + dx).coerceIn(leftNorm + minSpan, 0.98f)
                                bottomNorm = (bottomNorm + dy).coerceIn(topNorm + minSpan, 0.92f)
                            }
                            else -> {
                                val w = rightNorm - leftNorm
                                val h = bottomNorm - topNorm
                                val nextL = (leftNorm + dx).coerceIn(0.02f, 0.98f - w)
                                val nextT = (topNorm + dy).coerceIn(0.06f, 0.92f - h)
                                leftNorm = nextL
                                rightNorm = nextL + w
                                topNorm = nextT
                                bottomNorm = nextT + h
                            }
                        }
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val l = leftNorm * size.width
            val t = topNorm * size.height
            val r = rightNorm * size.width
            val b = bottomNorm * size.height
            val w = (r - l).coerceAtLeast(1f)
            val h = (b - t).coerceAtLeast(1f)
            val scrim = Color(0xAA000000)

            // Dim outside crop rectangle
            drawRect(scrim, Offset.Zero, Size(size.width, t))
            drawRect(scrim, Offset(0f, b), Size(size.width, size.height - b))
            drawRect(scrim, Offset(0f, t), Size(l, h))
            drawRect(scrim, Offset(r, t), Size(size.width - r, h))

            // Rule-of-thirds grid
            val gridColor = Color(0x66FFFFFF)
            drawLine(gridColor, Offset(l + w / 3f, t), Offset(l + w / 3f, b), strokeWidth = 1.dp.toPx())
            drawLine(gridColor, Offset(l + 2f * w / 3f, t), Offset(l + 2f * w / 3f, b), strokeWidth = 1.dp.toPx())
            drawLine(gridColor, Offset(l, t + h / 3f), Offset(r, t + h / 3f), strokeWidth = 1.dp.toPx())
            drawLine(gridColor, Offset(l, t + 2f * h / 3f), Offset(r, t + 2f * h / 3f), strokeWidth = 1.dp.toPx())

            // Crisp cyan frame + corner handles
            drawRect(
                color = StripBlueBorder,
                topLeft = Offset(l, t),
                size = Size(w, h),
                style = Stroke(width = 2.dp.toPx())
            )
            val handleLen = 20.dp.toPx()
            val handleStroke = 3.5.dp.toPx()
            // TL
            drawLine(Color.White, Offset(l, t), Offset(l + handleLen, t), handleStroke)
            drawLine(Color.White, Offset(l, t), Offset(l, t + handleLen), handleStroke)
            // TR
            drawLine(Color.White, Offset(r, t), Offset(r - handleLen, t), handleStroke)
            drawLine(Color.White, Offset(r, t), Offset(r, t + handleLen), handleStroke)
            // BL
            drawLine(Color.White, Offset(l, b), Offset(l + handleLen, b), handleStroke)
            drawLine(Color.White, Offset(l, b), Offset(l, b - handleLen), handleStroke)
            // BR
            drawLine(Color.White, Offset(r, b), Offset(r - handleLen, b), handleStroke)
            drawLine(Color.White, Offset(r, b), Offset(r, b - handleLen), handleStroke)
        }

        // Top crop header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Color(0xCC0A0D10))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            IconButton(onClick = onCancel, enabled = !isSaving) {
                Icon(Icons.Filled.Close, contentDescription = "Batal potong", tint = Color.White)
            }
            Text(
                text = "Potong & Putar (${rotationDeg.roundToInt()}°)",
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onRotate, enabled = !isSaving) {
                    Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = "Putar 90°", tint = ActionAccentCyan)
                }
                IconButton(
                    onClick = { onConfirmCrop(Rect(leftNorm, topNorm, rightNorm, bottomNorm)) },
                    enabled = !isSaving,
                    modifier = Modifier.testTag("photo_crop_save_btn")
                ) {
                    Icon(Icons.Filled.Check, contentDescription = "Simpan salinan", tint = Color(0xFF69F0AE))
                }
            }
        }

        // Bottom aspect ratio presets
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xDD0A0D10))
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            listOf(
                "Bebas" to null,
                "1:1" to 1f,
                "4:3" to (4f / 3f),
                "16:9" to (16f / 9f)
            ).forEach { (label, ratio) ->
                FilterChip(
                    selected = activePreset == label,
                    onClick = { applyAspectPreset(label, ratio) },
                    label = { Text(label, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ActionCenterPill,
                        selectedLabelColor = ActionAccentCyan,
                        containerColor = Color(0xFF1A2026),
                        labelColor = Color(0xFFCFD8DC)
                    )
                )
            }
        }
    }
}

private suspend fun saveCroppedCopy(
    sourceFile: File,
    rotationDeg: Float,
    normRect: Rect
): File? = withContext(Dispatchers.IO) {
    runCatching {
        val raw = HeifHevcMediaSupport.decodeImageSampled(sourceFile, maxDimension = 3000) ?: return@runCatching null
        val rotated = if (rotationDeg % 360f != 0f) {
            val matrix = Matrix().apply { postRotate(rotationDeg) }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
                if (it !== raw) raw.recycle()
            }
        } else {
            raw
        }
        val x = (normRect.left * rotated.width).roundToInt().coerceIn(0, (rotated.width - 1).coerceAtLeast(0))
        val y = (normRect.top * rotated.height).roundToInt().coerceIn(0, (rotated.height - 1).coerceAtLeast(0))
        val w = ((normRect.right - normRect.left) * rotated.width).roundToInt().coerceIn(1, rotated.width - x)
        val h = ((normRect.bottom - normRect.top) * rotated.height).roundToInt().coerceIn(1, rotated.height - y)
        val cropped = Bitmap.createBitmap(rotated, x, y, w, h)
        if (cropped !== rotated) rotated.recycle()

        val parent = sourceFile.parentFile ?: return@runCatching null
        val baseName = sourceFile.nameWithoutExtension.ifBlank { "foto" }
        var outFile = File(parent, "${baseName}_crop.jpg")
        var suffix = 2
        while (outFile.exists()) {
            outFile = File(parent, "${baseName}_crop_${suffix++}.jpg")
        }
        FileOutputStream(outFile).use { fos ->
            cropped.compress(Bitmap.CompressFormat.JPEG, 92, fos)
        }
        cropped.recycle()
        outFile
    }.getOrNull()
}

@Composable
private fun PhotoSheetActionRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Text(text = label, color = Color.White, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "$label:",
            color = Color(0xFF90A4AE),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(68.dp)
        )
        Text(
            text = value,
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
    }
}
