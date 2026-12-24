package com.example

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.AppCheckManager
import com.example.data.AppIconCache
import com.example.data.ApkInstallerEngine
import com.example.data.ArchiveEngine
import com.example.data.UsbOtgHelper
import com.example.data.configureAppCheck
import com.example.ui.XplorDialog
import com.example.ui.XplorScreen
import com.example.ui.XplorViewModel
import com.example.ui.components.ArchivePasswordDialog
import com.example.ui.components.BusyOperationDialog
import com.example.ui.components.MinimizedTransferBar
import com.example.ui.components.TransferProgressDialog
import com.example.ui.screens.ArchiveBrowserScreen
import com.example.ui.screens.AudioPlayerScreen
import com.example.ui.screens.CustomizeButtonsScreen
import com.example.ui.screens.DocxEditorScreen
import com.example.ui.screens.DualPaneExplorerScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.PdfViewerScreen
import com.example.ui.screens.PhotoGalleryScreen
import com.example.ui.screens.PptxEditorScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SpreadsheetEditorScreen
import com.example.ui.screens.TailscaleManagerScreen
import com.example.ui.screens.TailscaleWebAppScreen
import com.example.ui.screens.TextEditorScreen
import com.example.ui.screens.TweaksScreen
import com.example.ui.screens.VideoPlayerScreen
import com.example.ui.theme.XplorTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var incomingShareEvent by mutableStateOf<Pair<Long, Intent>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        AppCheckManager.warmupAsync(applicationContext)
        if (savedInstanceState == null) {
            dispatchShareIntentIfPresent(intent)
        }
        enableEdgeToEdge()
        setContent {
            XplorApp(
                incomingShareEvent = incomingShareEvent,
                onShareEventHandled = { handledId ->
                    if (incomingShareEvent?.first == handledId) {
                        incomingShareEvent = null
                    }
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra("FIREBASE_APPCHECK_DEBUG_TOKEN")) {
            configureAppCheck(this, intent)
        }
        dispatchShareIntentIfPresent(intent)
    }

    private fun dispatchShareIntentIfPresent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE) {
            incomingShareEvent = System.nanoTime() to intent
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
                AppIconCache.trimMemory(evictAll = true)
                ArchiveEngine.trimMemoryCaches()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                AppIconCache.trimMemory(evictAll = false)
            }
        }
    }
}

@Composable
fun XplorApp(
    viewModel: XplorViewModel = viewModel(),
    incomingShareEvent: Pair<Long, Intent>? = null,
    onShareEventHandled: (Long) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(incomingShareEvent?.first) {
        val event = incomingShareEvent ?: return@LaunchedEffect
        viewModel.handleIncomingShareIntent(event.second)
        onShareEventHandled(event.first)
    }

    val leftListState = rememberLazyListState()
    val rightListState = rememberLazyListState()
    var lastLeftRestoreVersion by remember { mutableIntStateOf(0) }
    var lastRightRestoreVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(state.leftPane.scrollRestoreVersion, state.leftPane.nodes.isNotEmpty()) {
        val ver = state.leftPane.scrollRestoreVersion
        if (ver > lastLeftRestoreVersion && state.leftPane.nodes.isNotEmpty()) {
            lastLeftRestoreVersion = ver
            val targetIdx = state.leftPane.scrollIndex.coerceIn(0, state.leftPane.nodes.lastIndex)
            leftListState.scrollToItem(targetIdx, state.leftPane.scrollOffset.coerceAtLeast(0))
        }
    }

    LaunchedEffect(state.rightPane.scrollRestoreVersion, state.rightPane.nodes.isNotEmpty()) {
        val ver = state.rightPane.scrollRestoreVersion
        if (ver > lastRightRestoreVersion && state.rightPane.nodes.isNotEmpty()) {
            lastRightRestoreVersion = ver
            val targetIdx = state.rightPane.scrollIndex.coerceIn(0, state.rightPane.nodes.lastIndex)
            rightListState.scrollToItem(targetIdx, state.rightPane.scrollOffset.coerceAtLeast(0))
        }
    }

    LaunchedEffect(state.screen) {
        if (state.screen !is XplorScreen.Explorer) {
            viewModel.persistNavigationNow(
                leftScrollIndex = leftListState.firstVisibleItemIndex,
                leftScrollOffset = leftListState.firstVisibleItemScrollOffset,
                rightScrollIndex = rightListState.firstVisibleItemIndex,
                rightScrollOffset = rightListState.firstVisibleItemScrollOffset
            )
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.refreshStoragePermissionState()
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    viewModel.persistNavigationNow(
                        leftScrollIndex = leftListState.firstVisibleItemIndex,
                        leftScrollOffset = leftListState.firstVisibleItemScrollOffset,
                        rightScrollIndex = rightListState.firstVisibleItemIndex,
                        rightScrollOffset = rightListState.firstVisibleItemScrollOffset
                    )
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val onRequestAllFilesAccess: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appIntent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            val fallbackIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            runCatching { context.startActivity(appIntent) }
                .onFailure {
                    runCatching { context.startActivity(fallbackIntent) }
                        .onFailure {
                            viewModel.showToastMessage("Buka Pengaturan > Aplikasi > Xplor untuk mengizinkan akses file")
                        }
                }
        }
    }

    DisposableEffect(context) {
        val usbReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED,
                    Intent.ACTION_MEDIA_MOUNTED -> viewModel.onUsbStorageChanged(attached = true)
                    UsbManager.ACTION_USB_DEVICE_DETACHED,
                    Intent.ACTION_MEDIA_UNMOUNTED,
                    Intent.ACTION_MEDIA_EJECT -> viewModel.onUsbStorageChanged(attached = false)
                }
            }
        }
        val usbFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        val mediaFilter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addDataScheme("file")
        }
        runCatching {
            ContextCompat.registerReceiver(context, usbReceiver, usbFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
            ContextCompat.registerReceiver(context, usbReceiver, mediaFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        onDispose {
            runCatching { context.unregisterReceiver(usbReceiver) }
        }
    }

    val safPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.onSafFolderPicked(uri)
        }
    }

    val otgMountLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (uri != null) {
            viewModel.onSafFolderPicked(uri)
        }
    }

    val importFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importLocalUris(uris)
        }
    }

    var pendingZipImportTarget by remember { mutableStateOf<Triple<String, String, String?>?>(null) }
    val zipImportFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val target = pendingZipImportTarget
        pendingZipImportTarget = null
        if (uris.isNotEmpty() && target != null) {
            viewModel.importUrisIntoZip(
                archivePath = target.first,
                targetSubDir = target.second,
                uris = uris,
                password = target.third
            )
        }
    }

    val importMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importLocalUris(uris)
        }
    }

    val exportSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportSettingsToUri(uri)
        }
    }

    val importSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importSettingsFromUri(uri)
        }
    }

    LaunchedEffect(context) {
        viewModel.externalLaunchEvents.collect { request ->
            viewModel.executeExternalLaunch(context, request)
        }
    }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(
                message = msg,
                duration = SnackbarDuration.Short
            )
            viewModel.clearSnackbar()
        }
    }

    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    BackHandler(enabled = state.screen is XplorScreen.Explorer && state.settings.askToExit) {
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs < 2000L) {
            viewModel.persistNavigationNow(
                leftScrollIndex = leftListState.firstVisibleItemIndex,
                leftScrollOffset = leftListState.firstVisibleItemScrollOffset,
                rightScrollIndex = rightListState.firstVisibleItemIndex,
                rightScrollOffset = rightListState.firstVisibleItemScrollOffset
            )
            (context as? Activity)?.finish()
        } else {
            lastBackPressMs = now
            scope.launch {
                snackbarHostState.showSnackbar(
                    message = state.strings.pressBackAgainToExit,
                    duration = SnackbarDuration.Short
                )
            }
        }
    }

    val requestInstallPackagesPermission: () -> Unit = {
        runCatching {
            context.startActivity(ApkInstallerEngine.buildUnknownSourcesSettingsIntent(context))
        }.onFailure {
            viewModel.showToastMessage("Buka Pengaturan > Aplikasi > Pasang aplikasi tidak dikenal untuk Xplor")
        }
    }

    XplorTheme(
        themeMode = state.settings.themeMode,
        fontScalePercent = state.settings.fontScalePercent
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = state.screen,
                transitionSpec = {
                    val returningToExplorer = targetState is XplorScreen.Explorer
                    val enterOffset = if (returningToExplorer) -1 else 1
                    (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                        slideInHorizontally(tween(180, easing = FastOutSlowInEasing)) { width -> (width / 14) * enterOffset })
                        .togetherWith(
                            fadeOut(tween(130, easing = FastOutSlowInEasing)) +
                                slideOutHorizontally(tween(130, easing = FastOutSlowInEasing)) { width -> (-width / 18) * enterOffset }
                        )
                },
                label = "xplor_screen_transition"
            ) { screen ->
            when (screen) {
                is XplorScreen.Explorer -> {
                    DualPaneExplorerScreen(
                        state = state,
                        viewModel = viewModel,
                        snackbarHostState = snackbarHostState,
                        leftListState = leftListState,
                        rightListState = rightListState,
                        onLaunchSafPicker = { safPickerLauncher.launch(null) },
                        onImportFiles = { importFilesLauncher.launch(arrayOf("*/*")) },
                        onImportMedia = {
                            importMediaLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        onExportSettings = { exportSettingsLauncher.launch("xplor_settings.json") },
                        onImportSettings = { importSettingsLauncher.launch(arrayOf("application/json", "text/*")) },
                        onRequestAllFilesAccess = onRequestAllFilesAccess,
                        onRequestInstallPackagesPermission = requestInstallPackagesPermission,
                        onMountUsbOtg = { uuid ->
                            runCatching {
                                otgMountLauncher.launch(UsbOtgHelper.buildOtgMountIntent(context, uuid))
                            }.onFailure {
                                safPickerLauncher.launch(null)
                            }
                        },
                        onImportFilesIntoZip = { archivePath, targetSubDir ->
                            pendingZipImportTarget = Triple(archivePath, targetSubDir, null)
                            zipImportFilesLauncher.launch(arrayOf("*/*"))
                        },
                        onExitApp = {
                            viewModel.persistNavigationNow(
                                leftScrollIndex = leftListState.firstVisibleItemIndex,
                                leftScrollOffset = leftListState.firstVisibleItemScrollOffset,
                                rightScrollIndex = rightListState.firstVisibleItemIndex,
                                rightScrollOffset = rightListState.firstVisibleItemScrollOffset
                            )
                            (context as? Activity)?.finish()
                        }
                    )
                }

                is XplorScreen.Settings -> {
                    SettingsScreen(
                        settings = state.settings,
                        strings = state.strings,
                        onUpdate = viewModel::updateSettings,
                        onOpenCustomizeButtons = {
                            viewModel.navigateToScreen(XplorScreen.CustomizeButtons)
                        },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.Tweaks -> {
                    TweaksScreen(
                        settings = state.settings,
                        onUpdate = viewModel::updateSettings,
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.CustomizeButtons -> {
                    CustomizeButtonsScreen(
                        enabledActions = state.settings.enabledToolbarActions,
                        showHiddenActive = state.settings.showHiddenFiles,
                        strings = state.strings,
                        onToggleAction = viewModel::toggleToolbarAction,
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.History -> {
                    HistoryScreen(
                        historyPaths = state.settings.historyPaths,
                        strings = state.strings,
                        onSelectPath = viewModel::jumpToPathInActivePane,
                        onClearHistory = viewModel::clearHistory,
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.Search -> {
                    SearchScreen(
                        searchState = state.searchState,
                        strings = state.strings,
                        onQueryChange = viewModel::updateSearchQuery,
                        onResultClick = viewModel::jumpToPathInActivePane,
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.TextEditor -> {
                    TextEditorScreen(
                        filePath = screen.filePath,
                        fileName = screen.fileName,
                        initialContent = screen.initialContent,
                        encoding = state.settings.textEncoding,
                        strings = state.strings,
                        onSave = { updated -> viewModel.saveTextEditor(screen.filePath, updated) },
                        onOpenExternal = { viewModel.openExternal(screen.filePath) },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.DocxEditor -> {
                    DocxEditorScreen(
                        filePath = screen.filePath,
                        fileName = screen.fileName,
                        initialParagraphs = screen.initialParagraphs,
                        strings = state.strings,
                        onSaveDocx = { updated -> viewModel.saveDocx(screen.filePath, updated) },
                        onExportPdf = { paragraphs -> viewModel.exportDocxToPdf(screen.filePath, paragraphs) },
                        onOpenExternal = { viewModel.openExternal(screen.filePath) },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.SpreadsheetEditor -> {
                    SpreadsheetEditorScreen(
                        filePath = screen.filePath,
                        fileName = screen.fileName,
                        initialSheets = screen.sheets,
                        strings = state.strings,
                        onSave = { updated -> viewModel.saveSpreadsheet(screen.filePath, updated) },
                        onExportCsv = { sheet -> viewModel.exportSheetToCsv(screen.filePath, sheet) },
                        onExportPdf = { sheet -> viewModel.exportSheetToPdf(screen.filePath, sheet) },
                        onOpenExternal = { viewModel.openExternal(screen.filePath) },
                        onOpenGeneratedFile = { generated ->
                            viewModel.refreshBothPanes()
                            viewModel.openFile(generated)
                        },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.PptxEditor -> {
                    PptxEditorScreen(
                        filePath = screen.filePath,
                        fileName = screen.fileName,
                        initialSlides = screen.slides,
                        strings = state.strings,
                        onSavePptx = { slides -> viewModel.savePptx(screen.filePath, slides) },
                        onExportPdf = { slides -> viewModel.exportPptxToPdf(screen.filePath, slides) },
                        onOpenExternal = { viewModel.openExternal(screen.filePath) },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.PdfViewer -> {
                    PdfViewerScreen(
                        filePath = screen.filePath,
                        fileName = screen.fileName,
                        onOpenExternal = { viewModel.openExternal(screen.filePath) },
                        onOpenConvertedFile = { converted ->
                            viewModel.refreshBothPanes()
                            viewModel.openFile(converted)
                        },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.AudioPlayer -> {
                    AudioPlayerScreen(
                        playlist = screen.playlist,
                        initialIndex = screen.initialIndex,
                        onTranslateAudio = { audioFile ->
                            viewModel.openAiVoiceRecorder(
                                parentDirPath = audioFile.parentFile?.absolutePath,
                                initialBaseName = audioFile.nameWithoutExtension,
                                existingAudioPath = audioFile.absolutePath
                            )
                        },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.VideoPlayer -> {
                    VideoPlayerScreen(
                        playlist = screen.playlist,
                        initialIndex = screen.initialIndex,
                        onOpenExternal = { file -> viewModel.openExternal(file.absolutePath) },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.PhotoGallery -> {
                    PhotoGalleryScreen(
                        galleryPaths = screen.galleryPaths,
                        initialIndex = screen.initialIndex,
                        strings = state.strings,
                        onOpenConvertedFile = { converted ->
                            viewModel.refreshBothPanes()
                            viewModel.openFile(converted)
                        },
                        onShareFile = { file -> viewModel.shareFile(file) },
                        onOpenExternal = { file -> viewModel.openExternal(file.absolutePath) },
                        onDeleteFile = { file ->
                            viewModel.confirmDelete(
                                paths = listOf(file.absolutePath),
                                useTrash = state.settings.useTrashBin
                            )
                        },
                        onFilesChanged = { viewModel.refreshBothPanes(clearDirCache = true) },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.ArchiveBrowser -> {
                    ArchiveBrowserScreen(
                        filePath = screen.filePath,
                        fileName = screen.fileName,
                        listing = screen.listing,
                        password = screen.password,
                        strings = state.strings,
                        onExtractAll = { toOpposite ->
                            viewModel.extractArchive(
                                archivePath = screen.filePath,
                                toOppositePane = toOpposite,
                                password = screen.password
                            )
                        },
                        onExtractSelected = { selectedKeys, toOpposite ->
                            viewModel.extractArchive(
                                archivePath = screen.filePath,
                                selectedEntryNames = selectedKeys,
                                toOppositePane = toOpposite,
                                password = screen.password
                            )
                        },
                        onOpenEntry = { entry ->
                            viewModel.openArchiveEntry(screen.filePath, entry, password = screen.password)
                        },
                        onUnlockWithPassword = { pwd ->
                            viewModel.openArchiveBrowser(java.io.File(screen.filePath), password = pwd)
                        },
                        onOpenExternal = { viewModel.openExternal(screen.filePath) },
                        onInstallFromArchive = {
                            viewModel.installApkFile(
                                filePath = screen.filePath,
                                onPermissionRequired = requestInstallPackagesPermission
                            )
                        },
                        onDeleteSelected = { selectedKeys ->
                            viewModel.deleteArchiveEntries(
                                archivePath = screen.filePath,
                                relPaths = selectedKeys,
                                password = screen.password
                            )
                        },
                        onAddFiles = { targetSubDir ->
                            pendingZipImportTarget = Triple(screen.filePath, targetSubDir, screen.password)
                            zipImportFilesLauncher.launch(arrayOf("*/*"))
                        },
                        onCreateFolder = { parentSubDir, folderName ->
                            viewModel.createFolderInZip(
                                archivePath = screen.filePath,
                                parentSubDir = parentSubDir,
                                folderName = folderName,
                                password = screen.password
                            )
                        },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.TailscaleManager -> {
                    val activeDir = viewModel.resolveTargetDirectory(state.activePane) ?: viewModel.workspaceRoot
                    TailscaleManagerScreen(
                        editProfileId = screen.editProfileId,
                        activeLocalDir = activeDir,
                        onOpenInExplorer = viewModel::openTailscaleDriveInExplorer,
                        onOpenWebApp = viewModel::openTailscaleWebApp,
                        onShowMessage = viewModel::showToastMessage,
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.TailscaleWebApp -> {
                    val activeDir = viewModel.resolveTargetDirectory(state.activePane) ?: viewModel.workspaceRoot
                    TailscaleWebAppScreen(
                        profileId = screen.profileId,
                        initialUrl = screen.initialUrl,
                        activeLocalDir = activeDir,
                        onFileDownloaded = viewModel::refreshBothPanes,
                        onShowMessage = viewModel::showToastMessage,
                        onBack = viewModel::navigateBackToExplorer
                    )
                }

                is XplorScreen.AiVoiceRecorder -> {
                    com.example.ui.screens.AiVoiceRecorderScreen(
                        parentDirPath = screen.parentDirPath,
                        initialBaseName = screen.initialBaseName,
                        existingAudioPath = screen.existingAudioPath,
                        onFilesChanged = viewModel::refreshBothPanes,
                        onOpenGeneratedFile = { generated ->
                            viewModel.refreshBothPanes()
                            viewModel.openFile(generated)
                        },
                        onBack = viewModel::navigateBackToExplorer
                    )
                }
            }
            }

            val activeTransfer = state.transferProgress
            val busyMsg = state.busyMessage
            if (activeTransfer != null && !activeTransfer.isMinimized) {
                TransferProgressDialog(
                    progress = activeTransfer,
                    onMinimize = viewModel::minimizeTransfer,
                    onCancel = viewModel::cancelTransfer,
                    onDismiss = viewModel::dismissTransfer
                )
            } else if (state.isBusy && !busyMsg.isNullOrBlank() && activeTransfer == null) {
                BusyOperationDialog(message = busyMsg)
            }

            if (state.screen !is XplorScreen.Explorer) {
                val pwdDialog = state.dialog as? XplorDialog.ArchivePasswordPrompt
                if (pwdDialog != null) {
                    ArchivePasswordDialog(
                        fileName = pwdDialog.fileName,
                        errorMessage = pwdDialog.errorMessage,
                        strings = state.strings,
                        onDismiss = viewModel::dismissDialog,
                        onSubmit = { pwd ->
                            viewModel.submitArchivePassword(pwdDialog, pwd)
                        }
                    )
                }
            }

            val floatingMinimized = activeTransfer?.takeIf {
                it.isMinimized && state.screen !is XplorScreen.Explorer
            }
            AnimatedVisibility(
                visible = floatingMinimized != null,
                enter = slideInVertically(tween(180)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(150)) { it } + fadeOut(tween(140)),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                floatingMinimized?.let { progress ->
                    MinimizedTransferBar(
                        progress = progress,
                        onExpand = viewModel::expandTransfer,
                        onCancelOrDismiss = {
                            if (progress.isCompleted) viewModel.dismissTransfer()
                            else viewModel.cancelTransfer()
                        },
                        applyNavigationBarsPadding = true
                    )
                }
            }
        }
    }
}
