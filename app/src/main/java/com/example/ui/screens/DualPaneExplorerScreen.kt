package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.PaneLayoutMode
import com.example.data.PaneSide
import com.example.ui.XplorScreen
import com.example.ui.XplorUiState
import com.example.ui.XplorViewModel
import com.example.ui.components.CenterActionRail
import com.example.ui.components.ExplorerDialogHost
import com.example.ui.components.FileTreePane
import com.example.ui.components.MinimizedTransferBar
import java.io.File
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DualPaneExplorerScreen(
    state: XplorUiState,
    viewModel: XplorViewModel,
    snackbarHostState: SnackbarHostState,
    leftListState: LazyListState = rememberLazyListState(),
    rightListState: LazyListState = rememberLazyListState(),
    onLaunchSafPicker: () -> Unit,
    onImportFiles: () -> Unit,
    onImportMedia: () -> Unit,
    onExportSettings: () -> Unit,
    onImportSettings: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onRequestInstallPackagesPermission: () -> Unit = {},
    onMountUsbOtg: (String?) -> Unit = {},
    onImportFilesIntoZip: (archivePath: String, targetSubDir: String) -> Unit = { _, _ -> },
    onExitApp: () -> Unit
) {
    val strings = state.strings
    var overflowExpanded by remember { mutableStateOf(false) }
    var showMoreSubmenu by remember { mutableStateOf(false) }
    var showAiWorkspaceHub by remember { mutableStateOf(false) }

    val oppositeFocusedPath = state.oppositePaneState.focusedPath
    val oppositeFolderName = remember(oppositeFocusedPath, state.oppositePaneState.nodes) {
        state.oppositePaneState.nodes.firstOrNull { it.path == oppositeFocusedPath }?.name
            ?: File(oppositeFocusedPath).name.ifBlank {
                if (state.oppositePane == PaneSide.LEFT) strings.leftPaneLabel else strings.rightPaneLabel
            }
    }

    val hasActionTargets = remember(state.activePane, state.currentPaneState.selectedPaths, state.currentPaneState.focusedPath) {
        viewModel.hasActionTargetsFast(state)
    }

    val selectedCount = state.currentPaneState.selectedPaths.size
    val showBottomBar = state.settings.showClipboardBar && (selectedCount > 0 || state.clipboard != null)

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = strings.appTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (selectedCount > 0) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer
                            ) {
                                Text(
                                    text = "$selectedCount✓",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                actions = {
                    if (selectedCount > 0) {
                        IconButton(
                            onClick = { viewModel.clearSelection() },
                            modifier = Modifier.testTag("clear_selection_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = strings.clearSelection
                            )
                        }
                    }
                    IconButton(
                        onClick = { viewModel.openAiVoiceRecorder() },
                        modifier = Modifier.testTag("top_voice_recorder_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Mic,
                            contentDescription = "Rekaman Suara & Terjemahan AI Baru",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                    IconButton(
                        onClick = { showAiWorkspaceHub = true },
                        modifier = Modifier.testTag("top_ai_hub_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "Xplor AI Data Hub",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = onLaunchSafPicker,
                        modifier = Modifier.testTag("top_mount_saf_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FolderSpecial,
                            contentDescription = stringResource(R.string.cd_mount_folder),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = viewModel::swapPanes,
                        modifier = Modifier.testTag("top_swap_panes_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SwapHoriz,
                            contentDescription = stringResource(R.string.cd_swap_panes),
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    Box {
                        IconButton(
                            onClick = {
                                showMoreSubmenu = false
                                overflowExpanded = true
                            },
                            modifier = Modifier.testTag("top_more_menu_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = stringResource(R.string.cd_more_options)
                            )
                        }
                        DropdownMenu(
                            expanded = overflowExpanded,
                            onDismissRequest = {
                                overflowExpanded = false
                                showMoreSubmenu = false
                            }
                        ) {
                            if (!showMoreSubmenu) {
                                DropdownMenuItem(
                                    text = { Text(strings.configuration) },
                                    leadingIcon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        viewModel.navigateToScreen(XplorScreen.Settings)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.moreMenu) },
                                    trailingIcon = { Icon(Icons.Filled.ChevronRight, contentDescription = null) },
                                    onClick = { showMoreSubmenu = true }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.importFiles) },
                                    leadingIcon = { Icon(Icons.Filled.FileOpen, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        onImportFiles()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.importMedia) },
                                    leadingIcon = { Icon(Icons.Filled.PermMedia, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        onImportMedia()
                                    }
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(strings.selectAll) },
                                    leadingIcon = { Icon(Icons.Filled.SelectAll, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        viewModel.selectAllInFocusedDir()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.refresh) },
                                    leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        viewModel.manualRefresh()
                                    }
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(strings.aboutMenu) },
                                    leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        viewModel.openAboutDialog()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.exitMenu, color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.ExitToApp,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onExitApp()
                                    }
                                )
                            } else {
                                // "Lainnya >" submenu matching reference screenshots
                                DropdownMenuItem(
                                    text = { Text(strings.moreMenu, fontWeight = FontWeight.SemiBold) },
                                    leadingIcon = {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                                    },
                                    onClick = { showMoreSubmenu = false }
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(strings.keyboardShortcuts) },
                                    leadingIcon = { Icon(Icons.Filled.Keyboard, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        showMoreSubmenu = false
                                        viewModel.openKeyboardShortcutsDialog()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.customizeButtons) },
                                    leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        showMoreSubmenu = false
                                        viewModel.navigateToScreen(XplorScreen.CustomizeButtons)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.exportSettings) },
                                    leadingIcon = { Icon(Icons.Filled.Upload, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        showMoreSubmenu = false
                                        onExportSettings()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.importSettings) },
                                    leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        showMoreSubmenu = false
                                        onImportSettings()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.helpMenu) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        showMoreSubmenu = false
                                        viewModel.openHelpDialog()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.tweaksMenu) },
                                    leadingIcon = { Icon(Icons.Filled.Build, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        showMoreSubmenu = false
                                        viewModel.navigateToScreen(XplorScreen.Tweaks)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(strings.linkStorage) },
                                    leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null) },
                                    onClick = {
                                        overflowExpanded = false
                                        showMoreSubmenu = false
                                        onLaunchSafPicker()
                                    }
                                )
                            }
                        }
                    }
                }
            )
        },
        bottomBar = {
            val minimizedTransfer = state.transferProgress?.takeIf { it.isMinimized }
            Column(modifier = Modifier.fillMaxWidth()) {
                AnimatedVisibility(
                    visible = minimizedTransfer != null,
                    enter = slideInVertically(tween(180)) { it } + fadeIn(tween(180)),
                    exit = slideOutVertically(tween(150)) { it } + fadeOut(tween(140))
                ) {
                    minimizedTransfer?.let { progress ->
                        MinimizedTransferBar(
                            progress = progress,
                            onExpand = viewModel::expandTransfer,
                            onCancelOrDismiss = {
                                if (progress.isCompleted) viewModel.dismissTransfer()
                                else viewModel.cancelTransfer()
                            },
                            applyNavigationBarsPadding = !showBottomBar
                        )
                    }
                }
                AnimatedVisibility(
                    visible = showBottomBar,
                    enter = slideInVertically(tween(180)) { it } + fadeIn(tween(180)),
                    exit = slideOutVertically(tween(150)) { it } + fadeOut(tween(140))
                ) {
                    ClipboardQuickBar(
                        selectedCount = selectedCount,
                        clipboard = state.clipboard,
                        strings = strings,
                        onCopyToClip = {
                            val hasArchiveSelection = state.currentPaneState.selectedPaths.any { it.startsWith("archive://") }
                            if (hasArchiveSelection) {
                                viewModel.onToolbarAction(com.example.data.ToolbarActionId.COPY)
                            } else {
                                viewModel.copyToClipboard(viewModel.resolveActionTargets(), isCut = false)
                            }
                        },
                        onCutToClip = {
                            val hasArchiveSelection = state.currentPaneState.selectedPaths.any { it.startsWith("archive://") }
                            if (hasArchiveSelection) {
                                viewModel.showToastMessage("Gunakan tombol Salin untuk mengekstrak isi ZIP, atau Hapus untuk menghapus dari ZIP")
                            } else {
                                viewModel.copyToClipboard(viewModel.resolveActionTargets(), isCut = true)
                            }
                        },
                        onDeleteSelected = {
                            viewModel.onToolbarAction(com.example.data.ToolbarActionId.DELETE)
                        },
                        onPasteHere = { viewModel.pasteFromClipboard() },
                        onClearClipboard = viewModel::clearClipboard,
                        onSelectAllInFolder = { viewModel.selectAllInFocusedDir() },
                        onClearSelection = { viewModel.clearSelection() }
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (state.isBusy) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            AnimatedVisibility(visible = !state.hasAllFilesAccess) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("all_files_access_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LockOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Izinkan Akses Semua File",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Aktifkan agar semua file di HP dapat dibaca & dibuka",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = onRequestAllFilesAccess,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.testTag("grant_all_files_btn")
                        ) {
                            Text(
                                text = "Izinkan",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            val density = LocalDensity.current
            val swipeThresholdPx = with(density) { 36.dp.toPx() }
            val swipeAllowed = !state.settings.disablePaneSwitchGesture
            val coroutineScope = rememberCoroutineScope()

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                val isWideScreen = maxWidth >= 600.dp
                val layoutMode = if (isWideScreen) state.settings.landscapeLayout else state.settings.portraitLayout
                val useSlidingDualPane = state.settings.singlePaneMode ||
                    (!isWideScreen && layoutMode != PaneLayoutMode.EQUAL_SPLIT)

                if (useSlidingDualPane) {
                    val cols = state.settings.buttonColumns.coerceIn(1, 2)
                    val railWidthDp = if (cols == 2) 98.dp else 54.dp
                    val dividerWidthDp = 0.5.dp
                    val paneWidthDp = (maxWidth - railWidthDp - dividerWidthDp).coerceAtLeast(180.dp)
                    val paneWidthPx = with(density) { paneWidthDp.toPx() }.roundToInt()
                    val railWidthPx = with(density) { railWidthDp.toPx() }.roundToInt()
                    val dividerWidthPx = with(density) { dividerWidthDp.toPx() }.roundToInt().coerceAtLeast(1)
                    val maxSlidePx = (paneWidthPx + dividerWidthPx).toFloat().coerceAtLeast(1f)

                    val slideOffset = remember {
                        Animatable(if (state.activePane == PaneSide.LEFT) 0f else maxSlidePx)
                    }
                    var dragStartOffsetPx by remember { mutableFloatStateOf(0f) }

                    LaunchedEffect(state.activePane, maxSlidePx) {
                        val target = if (state.activePane == PaneSide.LEFT) 0f else maxSlidePx
                        // Avoid interrupting an active finger-fling spring already heading to the same target
                        if (abs(slideOffset.targetValue - target) <= 1f && abs(slideOffset.value - target) > 1f) {
                            return@LaunchedEffect
                        }
                        slideOffset.animateTo(
                            targetValue = target,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium
                            )
                        )
                    }

                    val draggableState = rememberDraggableState { delta ->
                        coroutineScope.launch {
                            slideOffset.snapTo((slideOffset.value - delta).coerceIn(0f, maxSlidePx))
                        }
                    }

                    val slideDragModifier = if (swipeAllowed) {
                        Modifier.draggable(
                            state = draggableState,
                            orientation = Orientation.Horizontal,
                            onDragStarted = {
                                dragStartOffsetPx = slideOffset.value
                            },
                            onDragStopped = { velocityPxPerSec ->
                                val current = slideOffset.value
                                val deltaFromStart = current - dragStartOffsetPx
                                val targetPane = when {
                                    velocityPxPerSec < -280f -> PaneSide.RIGHT
                                    velocityPxPerSec > 280f -> PaneSide.LEFT
                                    deltaFromStart > swipeThresholdPx -> PaneSide.RIGHT
                                    deltaFromStart < -swipeThresholdPx -> PaneSide.LEFT
                                    current > maxSlidePx * 0.5f -> PaneSide.RIGHT
                                    else -> PaneSide.LEFT
                                }
                                val targetPx = if (targetPane == PaneSide.LEFT) 0f else maxSlidePx
                                coroutineScope.launch {
                                    slideOffset.animateTo(
                                        targetValue = targetPx,
                                        initialVelocity = -velocityPxPerSec,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMedium
                                        )
                                    )
                                }
                                if (targetPane != state.activePane) {
                                    viewModel.setActivePane(targetPane)
                                }
                            }
                        )
                    } else {
                        Modifier
                    }

                    // Smooth zero-recomposition horizontal sliding layout matching X-plore video:
                    // [ Left Pane (paneWidth) | Divider | Center Rail (railWidth) | Divider | Right Pane (paneWidth) ]
                    Layout(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(slideDragModifier),
                        content = {
                            FileTreePane(
                                side = PaneSide.LEFT,
                                paneState = state.leftPane,
                                isActive = state.activePane == PaneSide.LEFT,
                                settings = state.settings,
                                strings = strings,
                                listState = leftListState,
                                onScrollPositionChanged = { idx, off ->
                                    viewModel.onPaneScrollChanged(PaneSide.LEFT, idx, off)
                                },
                                onPendingScrollConsumed = {
                                    viewModel.clearPendingScrollToPath(PaneSide.LEFT)
                                },
                                onActivatePane = { viewModel.setActivePane(PaneSide.LEFT) },
                                onNodeClick = { viewModel.onNodeClick(it, PaneSide.LEFT) },
                                onNodeLongPress = { viewModel.onNodeLongPress(it, PaneSide.LEFT) },
                                onToggleSelect = { viewModel.toggleSelection(it, PaneSide.LEFT) },
                                onSelectAllInFocusedDir = { viewModel.toggleSelectAllInFocusedDir(PaneSide.LEFT) },
                                onToggleFilter = { viewModel.togglePaneFilter(PaneSide.LEFT) },
                                onFilterChange = { viewModel.updatePaneFilter(PaneSide.LEFT, it) },
                                onMountSafFolder = onLaunchSafPicker,
                                onOpenShowToggles = viewModel::openShowTogglesDialog,
                                hasAllFilesAccess = state.hasAllFilesAccess,
                                onRequestAllFilesAccess = onRequestAllFilesAccess,
                                referencePaneWidthDp = paneWidthDp.value,
                                keepFullBrightness = true
                            )

                            VerticalDivider(
                                thickness = dividerWidthDp,
                                color = MaterialTheme.colorScheme.outlineVariant
                            )

                            CenterActionRail(
                                activePane = state.activePane,
                                oppositeFolderName = oppositeFolderName,
                                enabledActions = state.settings.enabledToolbarActions,
                                buttonColumns = state.settings.buttonColumns,
                                hasActionTargets = hasActionTargets,
                                showHiddenActive = state.settings.showHiddenFiles,
                                clipboardCount = state.clipboard?.sourcePaths?.size ?: 0,
                                strings = strings,
                                onDirectionHeaderClick = {
                                    viewModel.setActivePane(state.oppositePane)
                                },
                                onActionClick = viewModel::onToolbarAction,
                                isFlushEdgeMode = true,
                                slideProgressProvider = { (slideOffset.value / maxSlidePx).coerceIn(0f, 1f) }
                            )

                            VerticalDivider(
                                thickness = dividerWidthDp,
                                color = MaterialTheme.colorScheme.outlineVariant
                            )

                            FileTreePane(
                                side = PaneSide.RIGHT,
                                paneState = state.rightPane,
                                isActive = state.activePane == PaneSide.RIGHT,
                                settings = state.settings,
                                strings = strings,
                                listState = rightListState,
                                onScrollPositionChanged = { idx, off ->
                                    viewModel.onPaneScrollChanged(PaneSide.RIGHT, idx, off)
                                },
                                onPendingScrollConsumed = {
                                    viewModel.clearPendingScrollToPath(PaneSide.RIGHT)
                                },
                                onActivatePane = { viewModel.setActivePane(PaneSide.RIGHT) },
                                onNodeClick = { viewModel.onNodeClick(it, PaneSide.RIGHT) },
                                onNodeLongPress = { viewModel.onNodeLongPress(it, PaneSide.RIGHT) },
                                onToggleSelect = { viewModel.toggleSelection(it, PaneSide.RIGHT) },
                                onSelectAllInFocusedDir = { viewModel.toggleSelectAllInFocusedDir(PaneSide.RIGHT) },
                                onToggleFilter = { viewModel.togglePaneFilter(PaneSide.RIGHT) },
                                onFilterChange = { viewModel.updatePaneFilter(PaneSide.RIGHT, it) },
                                onMountSafFolder = onLaunchSafPicker,
                                onOpenShowToggles = viewModel::openShowTogglesDialog,
                                hasAllFilesAccess = state.hasAllFilesAccess,
                                onRequestAllFilesAccess = onRequestAllFilesAccess,
                                referencePaneWidthDp = paneWidthDp.value,
                                keepFullBrightness = true
                            )
                        }
                    ) { measurables, constraints ->
                        val height = constraints.maxHeight
                        val leftPlaceable = measurables[0].measure(Constraints.fixed(paneWidthPx, height))
                        val leftDivPlaceable = measurables[1].measure(Constraints.fixed(dividerWidthPx, height))
                        val railPlaceable = measurables[2].measure(Constraints.fixed(railWidthPx, height))
                        val rightDivPlaceable = measurables[3].measure(Constraints.fixed(dividerWidthPx, height))
                        val rightPlaceable = measurables[4].measure(Constraints.fixed(paneWidthPx, height))

                        layout(constraints.maxWidth, height) {
                            val shiftPx = slideOffset.value.roundToInt()
                            var x = -shiftPx
                            leftPlaceable.placeRelative(x, 0)
                            x += paneWidthPx
                            leftDivPlaceable.placeRelative(x, 0)
                            x += dividerWidthPx
                            railPlaceable.placeRelative(x, 0)
                            x += railWidthPx
                            rightDivPlaceable.placeRelative(x, 0)
                            x += dividerWidthPx
                            rightPlaceable.placeRelative(x, 0)
                        }
                    }
                } else {
                    val splitGestureModifier = if (swipeAllowed) {
                        Modifier.pointerInput(state.activePane, swipeThresholdPx) {
                            var totalDragX = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { totalDragX = 0f },
                                onHorizontalDrag = { _, dragAmount -> totalDragX += dragAmount },
                                onDragEnd = {
                                    if (totalDragX < -swipeThresholdPx && state.activePane == PaneSide.LEFT) {
                                        viewModel.setActivePane(PaneSide.RIGHT)
                                    } else if (totalDragX > swipeThresholdPx && state.activePane == PaneSide.RIGHT) {
                                        viewModel.setActivePane(PaneSide.LEFT)
                                    }
                                    totalDragX = 0f
                                }
                            )
                        }
                    } else {
                        Modifier
                    }

                    val targetLeftWeight = when (layoutMode) {
                        PaneLayoutMode.EQUAL_SPLIT -> 0.50f
                        PaneLayoutMode.ASYMMETRIC -> if (state.activePane == PaneSide.LEFT) 0.65f else 0.35f
                        PaneLayoutMode.AUTOMATIC -> 0.50f
                    }
                    val animatedLeftWeight by animateFloatAsState(
                        targetValue = targetLeftWeight,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "dual_pane_split_weight"
                    )
                    val rightWeight = (1f - animatedLeftWeight).coerceAtLeast(0.24f)
                    val railDp = if (state.settings.buttonColumns.coerceIn(1, 2) == 2) 100f else 58f
                    val sharedSplitPaneWidthDp = ((maxWidth.value - railDp) * 0.5f).coerceAtLeast(180f)

                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(splitGestureModifier)
                    ) {
                        FileTreePane(
                            side = PaneSide.LEFT,
                            paneState = state.leftPane,
                            isActive = state.activePane == PaneSide.LEFT,
                            settings = state.settings,
                            strings = strings,
                            listState = leftListState,
                            onScrollPositionChanged = { idx, off ->
                                viewModel.onPaneScrollChanged(PaneSide.LEFT, idx, off)
                            },
                            onPendingScrollConsumed = {
                                viewModel.clearPendingScrollToPath(PaneSide.LEFT)
                            },
                            onActivatePane = { viewModel.setActivePane(PaneSide.LEFT) },
                            onNodeClick = { viewModel.onNodeClick(it, PaneSide.LEFT) },
                            onNodeLongPress = { viewModel.onNodeLongPress(it, PaneSide.LEFT) },
                            onToggleSelect = { viewModel.toggleSelection(it, PaneSide.LEFT) },
                            onSelectAllInFocusedDir = { viewModel.toggleSelectAllInFocusedDir(PaneSide.LEFT) },
                            onToggleFilter = { viewModel.togglePaneFilter(PaneSide.LEFT) },
                            onFilterChange = { viewModel.updatePaneFilter(PaneSide.LEFT, it) },
                            onMountSafFolder = onLaunchSafPicker,
                            onOpenShowToggles = viewModel::openShowTogglesDialog,
                            hasAllFilesAccess = state.hasAllFilesAccess,
                            onRequestAllFilesAccess = onRequestAllFilesAccess,
                            referencePaneWidthDp = sharedSplitPaneWidthDp,
                            modifier = Modifier.weight(animatedLeftWeight)
                        )

                        VerticalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )

                        CenterActionRail(
                            activePane = state.activePane,
                            oppositeFolderName = oppositeFolderName,
                            enabledActions = state.settings.enabledToolbarActions,
                            buttonColumns = state.settings.buttonColumns,
                            hasActionTargets = hasActionTargets,
                            showHiddenActive = state.settings.showHiddenFiles,
                            clipboardCount = state.clipboard?.sourcePaths?.size ?: 0,
                            strings = strings,
                            onDirectionHeaderClick = {
                                viewModel.setActivePane(state.oppositePane)
                            },
                            onActionClick = viewModel::onToolbarAction,
                            isFlushEdgeMode = false
                        )

                        VerticalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )

                        FileTreePane(
                            side = PaneSide.RIGHT,
                            paneState = state.rightPane,
                            isActive = state.activePane == PaneSide.RIGHT,
                            settings = state.settings,
                            strings = strings,
                            listState = rightListState,
                            onScrollPositionChanged = { idx, off ->
                                viewModel.onPaneScrollChanged(PaneSide.RIGHT, idx, off)
                            },
                            onPendingScrollConsumed = {
                                viewModel.clearPendingScrollToPath(PaneSide.RIGHT)
                            },
                            onActivatePane = { viewModel.setActivePane(PaneSide.RIGHT) },
                            onNodeClick = { viewModel.onNodeClick(it, PaneSide.RIGHT) },
                            onNodeLongPress = { viewModel.onNodeLongPress(it, PaneSide.RIGHT) },
                            onToggleSelect = { viewModel.toggleSelection(it, PaneSide.RIGHT) },
                            onSelectAllInFocusedDir = { viewModel.toggleSelectAllInFocusedDir(PaneSide.RIGHT) },
                            onToggleFilter = { viewModel.togglePaneFilter(PaneSide.RIGHT) },
                            onFilterChange = { viewModel.updatePaneFilter(PaneSide.RIGHT, it) },
                            onMountSafFolder = onLaunchSafPicker,
                            onOpenShowToggles = viewModel::openShowTogglesDialog,
                            hasAllFilesAccess = state.hasAllFilesAccess,
                            onRequestAllFilesAccess = onRequestAllFilesAccess,
                            referencePaneWidthDp = sharedSplitPaneWidthDp,
                            modifier = Modifier.weight(rightWeight)
                        )
                    }
                }
            }
        }
    }

    ExplorerDialogHost(
        state = state,
        viewModel = viewModel,
        onMountUsbOtg = onMountUsbOtg,
        onRequestInstallPackagesPermission = onRequestInstallPackagesPermission,
        onRequestAllFilesAccess = onRequestAllFilesAccess,
        onImportFilesIntoZip = onImportFilesIntoZip
    )

    if (showAiWorkspaceHub) {
        val activeDir = viewModel.resolveTargetDirectory(state.activePane) ?: viewModel.workspaceRoot
        val leftDir = viewModel.resolveTargetDirectory(PaneSide.LEFT) ?: viewModel.workspaceRoot
        val rightDir = viewModel.resolveTargetDirectory(PaneSide.RIGHT) ?: viewModel.workspaceRoot
        val selectedPaths = state.currentPaneState.selectedPaths
        com.example.ui.components.AiWorkspaceHubSheet(
            activeDir = activeDir,
            leftDir = leftDir,
            rightDir = rightDir,
            preselectedPaths = selectedPaths,
            onOpenFile = { file ->
                showAiWorkspaceHub = false
                viewModel.refreshBothPanes()
                viewModel.openFile(file)
            },
            onFilesChanged = { viewModel.refreshBothPanes() },
            onDismiss = { showAiWorkspaceHub = false }
        )
    }
}

@Composable
private fun ClipboardQuickBar(
    selectedCount: Int,
    clipboard: com.example.data.ClipboardState?,
    strings: com.example.ui.i18n.XplorStrings,
    onCopyToClip: () -> Unit,
    onCutToClip: () -> Unit,
    onDeleteSelected: () -> Unit,
    onPasteHere: () -> Unit,
    onClearClipboard: () -> Unit,
    onSelectAllInFolder: () -> Unit = {},
    onClearSelection: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .testTag("clipboard_quick_bar")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (clipboard != null) {
                Text(
                    text = strings.clipboardReady(clipboard.sourcePaths.size, clipboard.isCut),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = onPasteHere,
                    modifier = Modifier.testTag("clipboard_paste_btn")
                ) {
                    Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(strings.pasteHere)
                }
                IconButton(onClick = onClearClipboard) {
                    Icon(Icons.Filled.Close, contentDescription = strings.clearClipboard)
                }
            } else if (selectedCount > 0) {
                Text(
                    text = strings.selectedCount(selectedCount),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onSelectAllInFolder,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("quickbar_select_all_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SelectAll,
                        contentDescription = strings.selectAll,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                FilledTonalButton(
                    onClick = onCopyToClip,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("quickbar_copy_btn")
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(strings.copy, maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onCutToClip,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("quickbar_cut_btn")
                ) {
                    Icon(Icons.Filled.ContentCut, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(strings.cut, maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onDeleteSelected,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("quickbar_delete_btn")
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(strings.delete, maxLines = 1)
                }
                IconButton(onClick = onClearSelection) {
                    Icon(Icons.Filled.Close, contentDescription = strings.clearSelection)
                }
            }
        }
    }
}
