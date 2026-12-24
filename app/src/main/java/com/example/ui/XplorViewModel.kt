package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ApkInstallEventBus
import com.example.data.ApkInstallLaunchOutcome
import com.example.data.ApkInstallerEngine
import com.example.data.ArchiveEngine
import com.example.data.ArchiveEntryInfo
import com.example.data.ClipboardState
import com.example.data.DocParagraph
import com.example.data.ExtensionOpenMode
import com.example.data.FileFormatters
import com.example.data.LocalFileRepository
import com.example.data.MountedSafFolder
import com.example.data.NewFileType
import com.example.data.OfficeDocumentEngine
import com.example.data.PaneSide
import com.example.data.PreferencesRepository
import com.example.data.RootSectionType
import com.example.data.SheetData
import com.example.data.SlideData
import com.example.data.StorageCleanupManager
import com.example.data.TailscaleDriveEngine
import com.example.data.TailscaleDriveProfile
import com.example.data.TailscaleDriveRepository
import com.example.data.TailscaleProtocolMode
import com.example.data.ToolbarActionId
import com.example.data.TransferDestination
import com.example.data.TransferProgressUpdate
import com.example.data.TreeNode
import com.example.data.UsbOtgHelper
import com.example.data.XplorSettings
import com.example.ui.delegates.ArchiveExplorerCoordinator
import com.example.ui.delegates.TailscaleExplorerCoordinator
import com.example.ui.i18n.XplorStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

sealed interface ExternalFileLaunchRequest {
    data class LocalFile(val filePath: String, val isShare: Boolean) : ExternalFileLaunchRequest
    data class SafDocument(
        val treeUri: String,
        val docId: String,
        val displayName: String,
        val isShare: Boolean
    ) : ExternalFileLaunchRequest
}

class XplorViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = LocalFileRepository(application.applicationContext)
    private val prefs = PreferencesRepository(application.applicationContext)

    val workspaceRoot: File
        get() = repo.workspaceRoot

    private val _uiState = MutableStateFlow(XplorUiState())
    val uiState: StateFlow<XplorUiState> = _uiState.asStateFlow()

    private val _externalLaunchEvents = MutableSharedFlow<ExternalFileLaunchRequest>(extraBufferCapacity = 8)
    val externalLaunchEvents: SharedFlow<ExternalFileLaunchRequest> = _externalLaunchEvents.asSharedFlow()

    private var refreshJob: Job? = null
    private var leftRefreshJob: Job? = null
    private var rightRefreshJob: Job? = null
    private var leftTreeGen: Long = 0L
    private var rightTreeGen: Long = 0L
    private var navPersistJob: Job? = null
    private var searchJob: Job? = null
    private var transferJob: Job? = null
    private var transferAutoDismissJob: Job? = null

    private val tailscaleCoordinator = TailscaleExplorerCoordinator(
        appContext = application.applicationContext,
        scope = viewModelScope,
        uiState = _uiState,
        repo = repo,
        updatePane = ::updatePane,
        refreshPane = ::refreshPane,
        refreshBothPanes = ::refreshBothPanes,
        resolveTargetDirectory = ::resolveTargetDirectory,
        revealLocalDestInPane = ::revealLocalDestInPane,
        clearSelection = ::clearSelection,
        openFile = ::openFile,
        startTransferSession = ::startTransferSession,
        setTransferJob = { job -> transferJob = job },
        publishTransferUpdate = ::publishTransferUpdate,
        updateTransferDestinationName = ::updateTransferDestinationName,
        finishTransferSession = ::finishTransferSession,
        dismissTransfer = ::dismissTransfer,
        onVibrate = ::vibrateIfEnabled,
        onShowMessage = ::showMessage
    )

    private val archiveCoordinator = ArchiveExplorerCoordinator(
        appContext = application.applicationContext,
        scope = viewModelScope,
        uiState = _uiState,
        repo = repo,
        getTreeGen = { pane -> if (pane == PaneSide.LEFT) leftTreeGen else rightTreeGen },
        updatePane = ::updatePane,
        refreshPane = ::refreshPane,
        refreshBothPanes = ::refreshBothPanes,
        scheduleNavPersist = ::scheduleNavPersist,
        resolveTargetDirectory = ::resolveTargetDirectory,
        clearSelection = ::clearSelection,
        openFile = ::openFile,
        startTransferSession = ::startTransferSession,
        setTransferJob = { job -> transferJob = job },
        publishTransferUpdate = ::publishTransferUpdate,
        updateTransferDestinationName = ::updateTransferDestinationName,
        finishTransferSession = ::finishTransferSession,
        dismissTransfer = ::dismissTransfer,
        onVibrate = ::vibrateIfEnabled,
        onShowMessage = ::showMessage
    )

    override fun onCleared() {
        super.onCleared()
        transferJob?.cancel()
        transferAutoDismissJob?.cancel()
    }

    init {
        TailscaleDriveRepository.ensureInitialized(application.applicationContext)

        viewModelScope.launch {
            var firstEmit = true
            TailscaleDriveRepository.profilesFlow.collect {
                if (firstEmit) {
                    firstEmit = false
                } else {
                    refreshBothPanes(clearDirCache = false)
                }
            }
        }

        viewModelScope.launch {
            ApkInstallEventBus.events.collect { event ->
                showMessage(event.message)
                if (event.success) {
                    vibrateIfEnabled()
                    repo.invalidateCaches()
                    refreshBothPanes()
                }
            }
        }

        viewModelScope.launch {
            launch {
                val report = StorageCleanupManager.runAutomaticMaintenance(getApplication())
                if (report.freedBytes >= 10L * 1024L * 1024L) {
                    showMessage("Pembersihan otomatis: ${FileFormatters.formatBytes(report.freedBytes)} sampah/cache dibebaskan")
                    refreshBothPanes()
                }
            }
            val initialSettings = prefs.settingsFlow.first()
            val defaultDir = StorageCleanupManager.getPublicDownloadDirOrNull() ?: repo.workspaceRoot
            val workspacePath = defaultDir.absolutePath

            val remember = initialSettings.rememberLastPath
            fun isValidStoredPath(p: String?): Boolean {
                if (p.isNullOrBlank()) return false
                if (p.startsWith("tailscale://") || p.startsWith("tailscale_webapp://")) return false
                if (p.startsWith("saf://") || p.startsWith("virtual://")) return true
                return File(p).exists()
            }

            val initialLeftFocus = if (remember && isValidStoredPath(initialSettings.lastLeftPath)) {
                initialSettings.lastLeftPath!!
            } else {
                workspacePath
            }

            val initialRightFocus = if (remember && isValidStoredPath(initialSettings.lastRightPath)) {
                initialSettings.lastRightPath!!
            } else {
                workspacePath
            }

            fun restoreExpanded(saved: Set<String>, focus: String): Set<String> {
                val restored = if (remember && saved.isNotEmpty()) {
                    saved.filter { isValidStoredPath(it) }.toMutableSet()
                } else {
                    mutableSetOf()
                }
                if (restored.isEmpty()) {
                    restored.addAll(buildAncestorsSet(focus))
                } else if (!focus.startsWith("saf://") && !focus.startsWith("virtual://") && !focus.startsWith("tailscale://")) {
                    // Ensure parent directories of the focused item remain visible
                    val parentDir = File(focus).let { if (it.isDirectory) it else it.parentFile }
                    if (parentDir != null && parentDir.exists()) {
                        restored.addAll(buildAncestorsSet(parentDir.absolutePath))
                    }
                }
                return restored
            }

            val leftExpanded = restoreExpanded(initialSettings.lastLeftExpandedPaths, initialLeftFocus)
            val rightExpanded = restoreExpanded(initialSettings.lastRightExpandedPaths, initialRightFocus)
            val leftScrollIdx = if (remember) initialSettings.lastLeftScrollIndex.coerceAtLeast(0) else 0
            val leftScrollOff = if (remember) initialSettings.lastLeftScrollOffset.coerceAtLeast(0) else 0
            val rightScrollIdx = if (remember) initialSettings.lastRightScrollIndex.coerceAtLeast(0) else 0
            val rightScrollOff = if (remember) initialSettings.lastRightScrollOffset.coerceAtLeast(0) else 0
            val restoredActivePane = if (remember) initialSettings.lastActivePane else PaneSide.LEFT

            _uiState.update {
                it.copy(
                    settings = initialSettings,
                    activePane = restoredActivePane,
                    hasAllFilesAccess = repo.hasAllFilesAccess(),
                    leftPane = PaneState(
                        expandedPaths = leftExpanded,
                        focusedPath = initialLeftFocus,
                        scrollIndex = leftScrollIdx,
                        scrollOffset = leftScrollOff,
                        scrollRestoreVersion = if (leftScrollIdx > 0 || leftScrollOff > 0) 1 else 0
                    ),
                    rightPane = PaneState(
                        expandedPaths = rightExpanded,
                        focusedPath = initialRightFocus,
                        scrollIndex = rightScrollIdx,
                        scrollOffset = rightScrollOff,
                        scrollRestoreVersion = if (rightScrollIdx > 0 || rightScrollOff > 0) 1 else 0
                    )
                )
            }
            refreshBothPanes(clearDirCache = false)

            prefs.settingsFlow.collect { latest ->
                val previous = _uiState.value.settings
                if (previous != latest) {
                    val needsTreeRebuild = treeAffectingSettingsChanged(previous, latest)
                    _uiState.update { it.copy(settings = latest) }
                    if (needsTreeRebuild) {
                        refreshBothPanes(clearDirCache = false)
                    }
                }
            }
        }
    }

    private fun treeAffectingSettingsChanged(old: XplorSettings, new: XplorSettings): Boolean {
        return old.showHiddenFiles != new.showHiddenFiles ||
            old.showFolderDetails != new.showFolderDetails ||
            old.sortBy != new.sortBy ||
            old.folderSortBy != new.folderSortBy ||
            old.reverseSort != new.reverseSort ||
            old.language != new.language ||
            old.showInternalStorage != new.showInternalStorage ||
            old.showUsbOtg != new.showUsbOtg ||
            old.showRootFs != new.showRootFs ||
            old.showRecentFiles != new.showRecentFiles ||
            old.showFavorites != new.showFavorites ||
            old.showTrashSection != new.showTrashSection ||
            old.showTailscaleDrive != new.showTailscaleDrive ||
            old.recentFilesLimit != new.recentFilesLimit ||
            old.favorites != new.favorites ||
            old.mountedSafFolders != new.mountedSafFolders
    }

    fun refreshStoragePermissionState() {
        val granted = repo.hasAllFilesAccess()
        val previous = _uiState.value.hasAllFilesAccess
        if (granted != previous) {
            _uiState.update { it.copy(hasAllFilesAccess = granted) }
            repo.invalidateCaches()
            refreshBothPanes(clearDirCache = true)
            if (granted) {
                showMessage("Akses semua file aktif")
            }
        }
    }

    private fun buildAncestorsSet(targetPath: String): Set<String> {
        val result = mutableSetOf<String>()
        result.add(repo.workspaceRoot.absolutePath)
        var current: File? = File(targetPath)
        var guard = 0
        while (current != null && guard < 12) {
            if (current.isDirectory) result.add(current.absolutePath)
            if (current.absolutePath == repo.workspaceRoot.absolutePath) break
            current = current.parentFile
            guard++
        }
        return result
    }

    fun manualRefresh() {
        repo.invalidateCaches()
        refreshBothPanes(clearDirCache = true)
    }

    fun refreshPane(side: PaneSide) {
        val targetJob = if (side == PaneSide.LEFT) leftRefreshJob else rightRefreshJob
        targetJob?.cancel()
        if (side == PaneSide.LEFT) leftTreeGen++ else rightTreeGen++
        val job = viewModelScope.launch {
            val state = _uiState.value
            val pane = state.paneState(side)
            val nodes = repo.buildTreeNodes(
                expandedPaths = pane.expandedPaths,
                settings = state.settings,
                strings = state.strings,
                filterQuery = pane.filterQuery
            )
            updatePane(side) { it.copy(nodes = nodes) }
        }
        if (side == PaneSide.LEFT) leftRefreshJob = job else rightRefreshJob = job
    }

    fun refreshBothPanes(clearDirCache: Boolean = true) {
        if (clearDirCache) {
            repo.invalidateCaches()
        }
        refreshJob?.cancel()
        leftRefreshJob?.cancel()
        rightRefreshJob?.cancel()
        leftTreeGen++
        rightTreeGen++
        refreshJob = viewModelScope.launch {
            val state = _uiState.value
            val (leftNodes, rightNodes) = coroutineScope {
                val leftDeferred = async {
                    repo.buildTreeNodes(
                        expandedPaths = state.leftPane.expandedPaths,
                        settings = state.settings,
                        strings = state.strings,
                        filterQuery = state.leftPane.filterQuery
                    )
                }
                val rightDeferred = async {
                    repo.buildTreeNodes(
                        expandedPaths = state.rightPane.expandedPaths,
                        settings = state.settings,
                        strings = state.strings,
                        filterQuery = state.rightPane.filterQuery
                    )
                }
                leftDeferred.await() to rightDeferred.await()
            }
            _uiState.update { cur ->
                cur.copy(
                    leftPane = cur.leftPane.copy(nodes = leftNodes),
                    rightPane = cur.rightPane.copy(nodes = rightNodes)
                )
            }
            scheduleNavPersist()
        }
    }

    fun setActivePane(side: PaneSide) {
        if (_uiState.value.activePane != side) {
            _uiState.update { it.copy(activePane = side) }
            scheduleNavPersist()
        }
    }

    fun onPaneScrollChanged(side: PaneSide, index: Int, offset: Int) {
        val safeIdx = index.coerceAtLeast(0)
        val safeOff = offset.coerceAtLeast(0)
        val cur = _uiState.value.paneState(side)
        if (cur.scrollIndex == safeIdx && cur.scrollOffset == safeOff) return
        updatePane(side) {
            it.copy(scrollIndex = safeIdx, scrollOffset = safeOff)
        }
        scheduleNavPersist()
    }

    fun clearPendingScrollToPath(side: PaneSide) {
        if (_uiState.value.paneState(side).pendingScrollToPath != null) {
            updatePane(side) { it.copy(pendingScrollToPath = null) }
        }
    }

    fun swapPanes() {
        _uiState.update { cur ->
            val newLeft = cur.rightPane.copy(scrollRestoreVersion = cur.rightPane.scrollRestoreVersion + 1)
            val newRight = cur.leftPane.copy(scrollRestoreVersion = cur.leftPane.scrollRestoreVersion + 1)
            cur.copy(
                leftPane = newLeft,
                rightPane = newRight,
                activePane = if (cur.activePane == PaneSide.LEFT) PaneSide.RIGHT else PaneSide.LEFT
            )
        }
        scheduleNavPersist()
    }

    fun onNodeClick(node: TreeNode, pane: PaneSide) {
        setActivePane(pane)
        if (node.isRestrictedEmpty && !node.isRootSection) return

        // Handle dedicated USB OTG manager, network, WiFi Share, Vault, and File Sync root entries
        if (node.path == LocalFileRepository.VIRTUAL_USB_OTG_ID) {
            openUsbOtgSheet()
            return
        }

        if (node.path == TailscaleDriveRepository.VIRTUAL_TAILSCALE_SETUP_ID) {
            navigateToScreen(XplorScreen.TailscaleManager())
            return
        }

        if (node.path.startsWith("tailscale_webapp://")) {
            val profileId = node.tailscaleProfileId
                ?: node.path.removePrefix("tailscale_webapp://")
            openTailscaleWebApp(profileId)
            return
        }

        if (node.path.startsWith("tailscale_error::")) {
            navigateToScreen(XplorScreen.TailscaleManager(editProfileId = node.tailscaleProfileId))
            return
        }

        if (node.appPackageName != null) {
            updatePane(pane) { it.copy(focusedPath = node.path) }
            _uiState.update { it.copy(dialog = XplorDialog.AppOptions(node, pane)) }
            return
        }

        if (node.isDirectory) {
            // Favorite folder: jump and expand its real directory path in the storage tree
            if (node.id.startsWith("fav::")) {
                val ancestors = buildAncestorsSet(node.path)
                updatePane(pane) {
                    it.copy(
                        expandedPaths = it.expandedPaths + ancestors,
                        focusedPath = node.path
                    )
                }
                scheduleNavPersist(visitedDirPath = node.path)
                refreshPane(pane)
                return
            }

            val expandKey = node.id
            val paneState = _uiState.value.paneState(pane)
            val wasExpanded = expandKey in paneState.expandedPaths

            if (wasExpanded) {
                // Instant 0ms pure in-memory collapse — zero disk I/O
                updatePane(pane) { cur ->
                    val nextExpanded = cur.expandedPaths - expandKey
                    val idx = cur.nodes.indexOfFirst { it.id == expandKey }
                    if (idx < 0) {
                        cur.copy(expandedPaths = nextExpanded, focusedPath = node.path)
                    } else {
                        val baseDepth = cur.nodes[idx].depth
                        val nextNodes = ArrayList<TreeNode>(cur.nodes.size)
                        for (i in 0 until idx) nextNodes.add(cur.nodes[i])
                        nextNodes.add(cur.nodes[idx].copy(isExpanded = false))
                        var j = idx + 1
                        while (j < cur.nodes.size && cur.nodes[j].depth > baseDepth) {
                            j++
                        }
                        while (j < cur.nodes.size) {
                            nextNodes.add(cur.nodes[j])
                            j++
                        }
                        cur.copy(
                            nodes = nextNodes,
                            expandedPaths = nextExpanded,
                            focusedPath = node.path
                        )
                    }
                }
                scheduleNavPersist()
            } else {
                // Instant visual chevron feedback, then incremental single-folder splice on IO
                val genSnapshot = if (pane == PaneSide.LEFT) leftTreeGen else rightTreeGen
                val expandedSnapshot = paneState.expandedPaths + expandKey
                val filterSnapshot = paneState.filterQuery
                val settingsSnapshot = _uiState.value.settings
                val stringsSnapshot = _uiState.value.strings

                updatePane(pane) { cur ->
                    val idx = cur.nodes.indexOfFirst { it.id == expandKey }
                    val updatedNodes = if (idx >= 0) {
                        cur.nodes.toMutableList().apply {
                            this[idx] = this[idx].copy(isExpanded = true)
                        }
                    } else {
                        cur.nodes
                    }
                    cur.copy(
                        nodes = updatedNodes,
                        expandedPaths = cur.expandedPaths + expandKey,
                        focusedPath = node.path
                    )
                }

                scheduleNavPersist(visitedDirPath = if (!repo.isVirtualPath(node.path)) node.path else null)

                viewModelScope.launch {
                    val children = repo.buildChildrenForNode(
                        node = node,
                        expandedPaths = expandedSnapshot,
                        settings = settingsSnapshot,
                        strings = stringsSnapshot,
                        filterQuery = filterSnapshot
                    )
                    val currentGen = if (pane == PaneSide.LEFT) leftTreeGen else rightTreeGen
                    if (currentGen != genSnapshot) return@launch

                    var foundNode = false
                    updatePane(pane) { cur ->
                        if (expandKey !in cur.expandedPaths) return@updatePane cur
                        val idx = cur.nodes.indexOfFirst { it.id == expandKey }
                        if (idx < 0) return@updatePane cur
                        foundNode = true
                        val parentNode = cur.nodes[idx]
                        val baseDepth = parentNode.depth
                        val directDepth = baseDepth + 1
                        var directDirs = 0
                        var directFiles = 0
                        var hasRestricted = false
                        for (child in children) {
                            if (child.isRestrictedEmpty) {
                                hasRestricted = true
                            } else if (child.depth == directDepth) {
                                if (child.isDirectory) directDirs++ else directFiles++
                            }
                        }
                        val updatedParent = if (!hasRestricted && filterSnapshot.isBlank()) {
                            parentNode.copy(
                                isExpanded = true,
                                childDirCount = directDirs,
                                childFileCount = directFiles
                            )
                        } else {
                            parentNode.copy(isExpanded = true)
                        }
                        val nextNodes = ArrayList<TreeNode>(cur.nodes.size + children.size)
                        for (i in 0 until idx) nextNodes.add(cur.nodes[i])
                        nextNodes.add(updatedParent)
                        nextNodes.addAll(children)
                        var j = idx + 1
                        while (j < cur.nodes.size && cur.nodes[j].depth > baseDepth) {
                            j++
                        }
                        while (j < cur.nodes.size) {
                            nextNodes.add(cur.nodes[j])
                            j++
                        }
                        cur.copy(nodes = nextNodes)
                    }
                    if (!foundNode) {
                        refreshPane(pane)
                    }
                }
            }
        } else if (node.isArchiveRoot) {
            toggleInlineArchiveNode(node, pane)
        } else {
            updatePane(pane) { it.copy(focusedPath = node.path) }
            scheduleNavPersist()
            openFileNode(node)
        }
    }

    fun toggleInlineArchiveNode(node: TreeNode, pane: PaneSide, explicitPassword: String? = null) =
        archiveCoordinator.toggleInlineArchiveNode(node, pane, explicitPassword)

    fun submitArchivePassword(dialog: XplorDialog.ArchivePasswordPrompt, password: String) =
        archiveCoordinator.submitArchivePassword(dialog, password)

    fun extractInlineArchiveNode(node: TreeNode, toOppositePane: Boolean) =
        archiveCoordinator.extractInlineArchiveNode(node, toOppositePane)

    private fun extractInlineArchivePaths(
        archivePath: String,
        relPaths: Set<String>,
        toOppositePane: Boolean
    ) = archiveCoordinator.extractInlineArchivePaths(archivePath, relPaths, toOppositePane)

    fun onNodeLongPress(node: TreeNode, pane: PaneSide) {
        if (node.isRestrictedEmpty && !node.isRootSection) return
        setActivePane(pane)
        updatePane(pane) { it.copy(focusedPath = node.path) }
        scheduleNavPersist()
        if (node.appPackageName != null) {
            _uiState.update { it.copy(dialog = XplorDialog.AppOptions(node, pane)) }
        } else {
            _uiState.update { it.copy(dialog = XplorDialog.ContextMenu(node, pane)) }
        }
    }

    fun toggleSelection(node: TreeNode, pane: PaneSide) {
        val isArchiveChild = node.path.startsWith("archive://")
        val isTailscaleChild = node.path.startsWith("tailscale://") && !node.isRootSection
        if (node.isRootSection || (repo.isVirtualPath(node.path) && !isArchiveChild && !isTailscaleChild)) return
        setActivePane(pane)
        updatePane(pane) { state ->
            val next = state.selectedPaths.toMutableSet()
            if (node.path in next) next.remove(node.path) else next.add(node.path)
            state.copy(selectedPaths = next, focusedPath = node.path)
        }
    }

    fun clearSelection(pane: PaneSide = _uiState.value.activePane) {
        updatePane(pane) { it.copy(selectedPaths = emptySet()) }
    }

    fun selectAllInsideFolder(
        node: TreeNode,
        pane: PaneSide = _uiState.value.activePane,
        filesOnly: Boolean = false
    ) {
        _uiState.update { it.copy(dialog = null) }
        setActivePane(pane)
        val paneState = _uiState.value.paneState(pane)
        val settings = _uiState.value.settings
        val filterQuery = paneState.filterQuery

        viewModelScope.launch {
            if (node.rootType == RootSectionType.TRASH_BIN || node.id == LocalFileRepository.VIRTUAL_TRASH_ID) {
                val paths = repo.listSelectableTrashPaths(filterQuery = filterQuery, filesOnly = filesOnly)
                if (paths.isEmpty()) {
                    showMessage("Keranjang sampah kosong")
                    return@launch
                }
                val needsExpand = LocalFileRepository.VIRTUAL_TRASH_ID !in _uiState.value.paneState(pane).expandedPaths
                updatePane(pane) { cur ->
                    cur.copy(
                        selectedPaths = paths,
                        expandedPaths = cur.expandedPaths + LocalFileRepository.VIRTUAL_TRASH_ID,
                        focusedPath = node.path
                    )
                }
                if (needsExpand) refreshPane(pane)
                showMessage("${paths.size} item sampah ditandai")
                return@launch
            }

            if (node.path.startsWith("tailscale://")) {
                val targetFolderId = if (node.isDirectory) node.id else (node.parentPath ?: node.id)
                val needsExpand = targetFolderId !in _uiState.value.paneState(pane).expandedPaths
                if (needsExpand) {
                    updatePane(pane) { it.copy(expandedPaths = it.expandedPaths + targetFolderId) }
                    refreshPane(pane)
                }
                val childPaths = _uiState.value.paneState(pane).nodes
                    .filter {
                        it.parentPath == targetFolderId &&
                            it.path.startsWith("tailscale://") &&
                            !it.isRootSection &&
                            (!filesOnly || !it.isDirectory)
                    }
                    .map { it.path }
                    .toSet()
                if (childPaths.isEmpty()) {
                    showMessage("Folder Tailscale kosong atau belum dimuat")
                } else {
                    updatePane(pane) { it.copy(selectedPaths = childPaths, focusedPath = targetFolderId) }
                    showMessage("${childPaths.size} item Tailscale ditandai")
                }
                return@launch
            }

            if (!node.isDirectory) {
                selectAllInParentOf(node, pane, filesOnly = filesOnly)
                return@launch
            }

            val dir = File(node.path)
            if (!dir.exists() || !dir.isDirectory) {
                showMessage("Folder tidak dapat dibaca")
                return@launch
            }
            val paths = repo.listSelectablePathsInDirectory(
                dir = dir,
                settings = settings,
                filterQuery = filterQuery,
                filesOnly = filesOnly
            )
            if (paths.isEmpty()) {
                showMessage(
                    if (filesOnly) "Tidak ada file langsung di dalam ${node.name}"
                    else "Folder ${node.name} kosong"
                )
                return@launch
            }

            val expandAdditions = buildAncestorsSet(dir.absolutePath) +
                if (node.id.startsWith("fav::")) emptySet() else setOf(node.id)
            val needsExpand = dir.absolutePath !in _uiState.value.paneState(pane).expandedPaths ||
                node.id.startsWith("fav::")

            updatePane(pane) { cur ->
                cur.copy(
                    selectedPaths = paths,
                    expandedPaths = cur.expandedPaths + expandAdditions,
                    focusedPath = dir.absolutePath
                )
            }
            if (needsExpand) {
                refreshPane(pane)
            }
            showMessage(
                if (filesOnly) "${paths.size} file di dalam ${node.name} ditandai"
                else "${paths.size} item di dalam ${node.name} ditandai"
            )
        }
    }

    fun selectAllInParentOf(
        node: TreeNode,
        pane: PaneSide = _uiState.value.activePane,
        filesOnly: Boolean = false
    ) {
        _uiState.update { it.copy(dialog = null) }
        setActivePane(pane)
        val paneState = _uiState.value.paneState(pane)

        if (node.id.startsWith("trash::") || repo.isTrashPath(node.path)) {
            viewModelScope.launch {
                val paths = repo.listSelectableTrashPaths(filterQuery = paneState.filterQuery, filesOnly = filesOnly)
                if (paths.isEmpty()) {
                    showMessage("Keranjang sampah kosong")
                    return@launch
                }
                updatePane(pane) { it.copy(selectedPaths = paths) }
                showMessage("${paths.size} item sampah ditandai")
            }
            return
        }

        if (node.id.startsWith("fav::") || node.id.startsWith("recent::")) {
            val prefix = if (node.id.startsWith("fav::")) "fav::" else "recent::"
            val paths = paneState.nodes
                .filter {
                    it.id.startsWith(prefix) &&
                        !repo.isVirtualPath(it.path) &&
                        (!filesOnly || !it.isDirectory)
                }
                .map { it.path }
                .toSet()
            if (paths.isEmpty()) return
            updatePane(pane) { it.copy(selectedPaths = paths) }
            showMessage("${paths.size} item ditandai")
            return
        }

        val parentDir = File(node.path).parentFile ?: return
        selectOrToggleDirInternal(
            dir = parentDir,
            pane = pane,
            filesOnly = filesOnly,
            toggleIfAllSelected = false
        )
    }

    fun toggleSelectAllInFocusedDir(pane: PaneSide = _uiState.value.activePane) {
        selectAllInFocusedDirInternal(pane = pane, toggleIfAllSelected = true)
    }

    fun selectAllInFocusedDir(pane: PaneSide = _uiState.value.activePane) {
        selectAllInFocusedDirInternal(pane = pane, toggleIfAllSelected = false)
    }

    private fun selectAllInFocusedDirInternal(pane: PaneSide, toggleIfAllSelected: Boolean) {
        val paneState = _uiState.value.paneState(pane)
        val focused = paneState.focusedPath
        val focusedNode = paneState.nodes.firstOrNull { it.path == focused || it.id == focused }

        if (focusedNode?.rootType == RootSectionType.TRASH_BIN ||
            focusedNode?.id == LocalFileRepository.VIRTUAL_TRASH_ID ||
            repo.isTrashPath(focused)
        ) {
            viewModelScope.launch {
                val trashPaths = repo.listSelectableTrashPaths(filterQuery = paneState.filterQuery)
                if (trashPaths.isEmpty()) {
                    showMessage("Keranjang sampah kosong")
                    return@launch
                }
                val current = _uiState.value.paneState(pane).selectedPaths
                if (toggleIfAllSelected && trashPaths.all { it in current }) {
                    updatePane(pane) { it.copy(selectedPaths = it.selectedPaths - trashPaths) }
                    showMessage("Penandaan dibersihkan")
                } else {
                    val needsExpand = LocalFileRepository.VIRTUAL_TRASH_ID !in _uiState.value.paneState(pane).expandedPaths
                    updatePane(pane) {
                        it.copy(
                            selectedPaths = trashPaths,
                            expandedPaths = it.expandedPaths + LocalFileRepository.VIRTUAL_TRASH_ID
                        )
                    }
                    if (needsExpand) refreshPane(pane)
                    showMessage("${trashPaths.size} item sampah ditandai")
                }
            }
            return
        }

        if (focusedNode != null && (focusedNode.id.startsWith("fav::") || focusedNode.id.startsWith("recent::"))) {
            val prefix = if (focusedNode.id.startsWith("fav::")) "fav::" else "recent::"
            val paths = paneState.nodes
                .filter { it.id.startsWith(prefix) && !repo.isVirtualPath(it.path) }
                .map { it.path }
                .toSet()
            if (paths.isEmpty()) return
            if (toggleIfAllSelected && paths.all { it in paneState.selectedPaths }) {
                updatePane(pane) { it.copy(selectedPaths = it.selectedPaths - paths) }
                showMessage("Penandaan dibersihkan")
            } else {
                updatePane(pane) { it.copy(selectedPaths = paths) }
                showMessage("${paths.size} item ditandai")
            }
            return
        }

        if (focused.startsWith("tailscale://")) {
            val targetFolderId = if (focusedNode != null && focusedNode.isDirectory) {
                focusedNode.id
            } else {
                focusedNode?.parentPath ?: focused
            }
            val childPaths = paneState.nodes
                .filter {
                    it.parentPath == targetFolderId &&
                        it.path.startsWith("tailscale://") &&
                        !it.isRootSection
                }
                .map { it.path }
                .toSet()
            if (childPaths.isEmpty()) {
                showMessage("Tidak ada item Tailscale untuk ditandai")
                return
            }
            if (toggleIfAllSelected && childPaths.all { it in paneState.selectedPaths }) {
                updatePane(pane) { it.copy(selectedPaths = it.selectedPaths - childPaths) }
                showMessage("Penandaan dibersihkan")
            } else {
                updatePane(pane) { it.copy(selectedPaths = childPaths) }
                showMessage("${childPaths.size} item Tailscale ditandai")
            }
            return
        }

        val dir = resolveTargetDirectory(pane) ?: return
        selectOrToggleDirInternal(
            dir = dir,
            pane = pane,
            filesOnly = false,
            toggleIfAllSelected = toggleIfAllSelected
        )
    }

    private fun selectOrToggleDirInternal(
        dir: File,
        pane: PaneSide,
        filesOnly: Boolean,
        toggleIfAllSelected: Boolean
    ) {
        val settings = _uiState.value.settings
        val filterQuery = _uiState.value.paneState(pane).filterQuery
        viewModelScope.launch {
            val selectable = repo.listSelectablePathsInDirectory(
                dir = dir,
                settings = settings,
                filterQuery = filterQuery,
                filesOnly = filesOnly
            )
            if (selectable.isEmpty()) {
                showMessage("Folder ${dir.name.ifBlank { "ini" }} kosong")
                return@launch
            }
            val currentSelected = _uiState.value.paneState(pane).selectedPaths
            if (toggleIfAllSelected && selectable.all { it in currentSelected }) {
                updatePane(pane) { it.copy(selectedPaths = it.selectedPaths - selectable) }
                showMessage("Penandaan dibersihkan")
            } else {
                val dirAbs = dir.absolutePath
                val needsExpand = dirAbs !in _uiState.value.paneState(pane).expandedPaths
                val ancestors = buildAncestorsSet(dirAbs)
                updatePane(pane) {
                    it.copy(
                        selectedPaths = selectable,
                        expandedPaths = it.expandedPaths + ancestors
                    )
                }
                if (needsExpand) {
                    refreshPane(pane)
                }
                val label = dir.name.ifBlank { "folder" }
                showMessage("${selectable.size} item di dalam $label ditandai")
            }
        }
    }

    fun togglePaneFilter(pane: PaneSide) {
        setActivePane(pane)
        updatePane(pane) {
            val nextVisible = !it.isFilterVisible
            it.copy(isFilterVisible = nextVisible, filterQuery = if (nextVisible) it.filterQuery else "")
        }
        refreshPane(pane)
    }

    fun updatePaneFilter(pane: PaneSide, query: String) {
        updatePane(pane) { it.copy(filterQuery = query) }
        refreshPane(pane)
    }

    fun openFileNode(node: TreeNode) {
        if (node.safTreeUri != null && node.safDocumentId != null) {
            val transferId = startTransferSession(
                operationLabel = "Menyiapkan file",
                destDir = repo.workspaceRoot,
                initialFileName = node.name,
                initialTotalFiles = 1
            ) ?: return
            transferJob = viewModelScope.launch {
                try {
                    val staged = repo.stageSafFileToCache(
                        treeUri = Uri.parse(node.safTreeUri),
                        docId = node.safDocumentId,
                        displayName = node.name,
                        sizeBytes = node.sizeBytes,
                        onProgress = { update -> publishTransferUpdate(transferId, update) }
                    )
                    dismissTransfer()
                    staged.onSuccess { cachedFile ->
                        openFile(cachedFile)
                    }.onFailure { err ->
                        showMessage(err.message ?: "Gagal membuka file SAF")
                    }
                } catch (_: CancellationException) {
                    dismissTransfer()
                    showMessage("Penyiapan file dibatalkan")
                }
            }
            return
        }
        if (node.archiveFilePath != null && node.archiveEntryInfo != null) {
            _uiState.update { it.copy(dialog = null) }
            openArchiveEntry(
                archivePath = node.archiveFilePath,
                entry = node.archiveEntryInfo,
                password = repo.getArchivePassword(node.archiveFilePath)
            )
            return
        }
        if (node.tailscaleProfileId != null && node.tailscaleRemotePath != null && !node.isDirectory) {
            openTailscaleFileNode(node)
            return
        }
        if (repo.isVirtualPath(node.path)) {
            showMessage("Item ini tidak dapat dibuka langsung")
            return
        }
        val file = File(node.path)
        if (!file.exists()) {
            showMessage("File tidak ditemukan")
            return
        }
        openFile(file)
    }

    fun copySafNodeToOppositePane(node: TreeNode, fromPane: PaneSide) {
        val treeUriStr = node.safTreeUri ?: return
        val docId = node.safDocumentId ?: return
        val targetPane = if (fromPane == PaneSide.LEFT) PaneSide.RIGHT else PaneSide.LEFT
        val targetPaneState = _uiState.value.paneState(targetPane)
        val initialDest = resolveTargetDirectory(targetPane) ?: repo.workspaceRoot
        val transferId = startTransferSession(
            operationLabel = "Menyalin",
            destDir = initialDest,
            initialFileName = node.name,
            initialTotalFiles = 1
        ) ?: return

        transferJob = viewModelScope.launch {
            try {
                val resolvedDest = repo.resolveWritableDestination(
                    focusedPath = targetPaneState.focusedPath,
                    paneNodes = targetPaneState.nodes,
                    preferDownloadsFallback = false
                )
                updateTransferDestinationName(transferId, resolvedDest.displayName)
                val result = repo.copySafFileToDestination(
                    treeUri = Uri.parse(treeUriStr),
                    docId = docId,
                    displayName = node.name,
                    sizeBytes = node.sizeBytes,
                    destination = resolvedDest,
                    onProgress = { update -> publishTransferUpdate(transferId, update) }
                )
                result.onSuccess { outcome ->
                    updateTransferDestinationName(transferId, outcome.destinationLabel)
                    finishTransferSession(transferId)
                    revealLocalDestInPane(targetPane, outcome.localDestDir)
                    vibrateIfEnabled()
                    showMessage("${outcome.lastFileName} disalin ke ${outcome.destinationLabel}")
                    refreshBothPanes()
                }.onFailure { err ->
                    dismissTransfer()
                    showMessage(err.message ?: "Gagal menyalin file SAF")
                }
            } catch (_: CancellationException) {
                dismissTransfer()
                showMessage("Proses salin dibatalkan")
                refreshBothPanes()
            }
        }
    }

    fun openUsbOtgSheet() {
        val ctx = getApplication<Application>().applicationContext
        val status = UsbOtgHelper.detectUsbOtg(ctx)
        _uiState.update { it.copy(dialog = XplorDialog.UsbOtgSheet(status)) }
    }

    fun onUsbStorageChanged(attached: Boolean) {
        repo.invalidateCaches()
        refreshBothPanes(clearDirCache = true)
        val ctx = getApplication<Application>().applicationContext
        val status = UsbOtgHelper.detectUsbOtg(ctx)
        if (_uiState.value.dialog is XplorDialog.UsbOtgSheet) {
            _uiState.update { it.copy(dialog = XplorDialog.UsbOtgSheet(status)) }
        }
        if (attached) {
            val label = status.volumes.firstOrNull()?.label
                ?: status.usbMassStorageDevices.firstOrNull()
                ?: "USB OTG"
            showMessage("Perangkat terhubung: $label")
        } else {
            showMessage("Perangkat USB OTG dilepas")
        }
    }

    fun openOtgDirectPath(mountPath: String) {
        val dir = File(mountPath)
        if (!dir.exists() || !dir.canRead()) {
            showMessage("Gunakan tombol 'Tautkan USB OTG' untuk memberikan izin akses Android")
            return
        }
        val active = _uiState.value.activePane
        updatePane(active) {
            it.copy(
                expandedPaths = it.expandedPaths + dir.absolutePath,
                focusedPath = dir.absolutePath
            )
        }
        _uiState.update { it.copy(dialog = null) }
        refreshPane(active)
    }

    fun openAsExtensionDialog(file: File) {
        val ext = file.extension.lowercase(Locale.ROOT)
        _uiState.update {
            it.copy(
                dialog = XplorDialog.OpenAsExtension(
                    filePath = file.absolutePath,
                    fileName = file.name,
                    extension = ext
                )
            )
        }
    }

    fun removeExtensionAssociation(ext: String) {
        val clean = ext.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return
        updateSettings { it.copy(extensionAssociations = it.extensionAssociations - clean) }
        showMessage("Asosiasi default .$clean dihapus")
    }

    fun openFileAsMode(
        filePath: String,
        mode: ExtensionOpenMode,
        saveAsDefaultForExt: String? = null,
        onNeedUnknownSourcesPermission: () -> Unit = {}
    ) {
        val cleanExt = saveAsDefaultForExt?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        if (cleanExt != null) {
            updateSettings {
                it.copy(extensionAssociations = it.extensionAssociations + (cleanExt to mode.name))
            }
        }
        val file = File(filePath)
        if (!file.exists()) {
            showMessage("File tidak ditemukan")
            return
        }
        _uiState.update { it.copy(dialog = null) }
        when (mode) {
            ExtensionOpenMode.TEXT -> openInTextEditor(file)
            ExtensionOpenMode.ARCHIVE -> openArchiveBrowser(file)
            ExtensionOpenMode.IMAGE -> {
                val siblings = collectSiblingMedia(file) { FileFormatters.isImageFile(it.name) }
                val idx = siblings.indexOf(file.absolutePath).coerceAtLeast(0)
                _uiState.update { it.copy(screen = XplorScreen.PhotoGallery(siblings, idx)) }
            }
            ExtensionOpenMode.AUDIO -> {
                val siblings = collectSiblingMedia(file) { FileFormatters.isAudioFile(it.name) }
                val idx = siblings.indexOf(file.absolutePath).coerceAtLeast(0)
                _uiState.update { it.copy(screen = XplorScreen.AudioPlayer(siblings, idx)) }
            }
            ExtensionOpenMode.VIDEO -> {
                val siblings = collectSiblingMedia(file) { FileFormatters.isVideoFile(it.name) }
                val idx = siblings.indexOf(file.absolutePath).coerceAtLeast(0)
                _uiState.update { it.copy(screen = XplorScreen.VideoPlayer(siblings, idx)) }
            }
            ExtensionOpenMode.PDF -> {
                _uiState.update { it.copy(screen = XplorScreen.PdfViewer(file.absolutePath, file.name)) }
            }
            ExtensionOpenMode.DOCX -> {
                viewModelScope.launch {
                    _uiState.update { it.copy(isBusy = true, busyMessage = "Membuka dokumen DOCX...") }
                    val res = OfficeDocumentEngine.readRichDocx(file)
                    _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                    res.onSuccess { paragraphs ->
                        _uiState.update {
                            it.copy(screen = XplorScreen.DocxEditor(file.absolutePath, file.name, paragraphs))
                        }
                    }.onFailure { err -> showMessage(err.message ?: "Gagal membuka DOCX") }
                }
            }
            ExtensionOpenMode.SPREADSHEET -> {
                viewModelScope.launch {
                    _uiState.update { it.copy(isBusy = true, busyMessage = "Membuka spreadsheet...") }
                    val res = OfficeDocumentEngine.readSpreadsheet(file)
                    _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                    res.onSuccess { sheets ->
                        _uiState.update { it.copy(screen = XplorScreen.SpreadsheetEditor(file.absolutePath, file.name, sheets)) }
                    }.onFailure { err -> showMessage(err.message ?: "Gagal membuka spreadsheet") }
                }
            }
            ExtensionOpenMode.PPTX -> {
                viewModelScope.launch {
                    _uiState.update { it.copy(isBusy = true, busyMessage = "Membuka presentasi PPTX...") }
                    val res = OfficeDocumentEngine.readPptx(file)
                    _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                    res.onSuccess { slides ->
                        _uiState.update { it.copy(screen = XplorScreen.PptxEditor(file.absolutePath, file.name, slides)) }
                    }.onFailure { err -> showMessage(err.message ?: "Gagal membuka PPTX") }
                }
            }
            ExtensionOpenMode.APK_INSTALL -> {
                installApkFile(file.absolutePath, onPermissionRequired = onNeedUnknownSourcesPermission)
            }
            ExtensionOpenMode.EXTERNAL -> {
                openExternal(file.absolutePath)
            }
        }
    }

    fun openFile(file: File) {
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext.isNotEmpty()) {
            val savedModeName = _uiState.value.settings.extensionAssociations[ext]
            val savedMode = savedModeName?.let { m -> ExtensionOpenMode.entries.firstOrNull { it.name == m } }
            if (savedMode != null) {
                openFileAsMode(file.absolutePath, savedMode)
                return
            }
        }
        when {
            FileFormatters.isImageFile(file.name) -> {
                val siblings = collectSiblingMedia(file) { FileFormatters.isImageFile(it.name) }
                val idx = siblings.indexOf(file.absolutePath).coerceAtLeast(0)
                _uiState.update {
                    it.copy(dialog = null, screen = XplorScreen.PhotoGallery(siblings, idx))
                }
            }
            FileFormatters.isAudioFile(file.name) -> {
                val siblings = collectSiblingMedia(file) { FileFormatters.isAudioFile(it.name) }
                val idx = siblings.indexOf(file.absolutePath).coerceAtLeast(0)
                _uiState.update {
                    it.copy(dialog = null, screen = XplorScreen.AudioPlayer(siblings, idx))
                }
            }
            FileFormatters.isVideoFile(file.name) -> {
                val siblings = collectSiblingMedia(file) { FileFormatters.isVideoFile(it.name) }
                val idx = siblings.indexOf(file.absolutePath).coerceAtLeast(0)
                _uiState.update {
                    it.copy(dialog = null, screen = XplorScreen.VideoPlayer(siblings, idx))
                }
            }
            FileFormatters.isPdfFile(file.name) -> {
                _uiState.update {
                    it.copy(dialog = null, screen = XplorScreen.PdfViewer(file.absolutePath, file.name))
                }
            }
            FileFormatters.isDocxFile(file.name) -> {
                viewModelScope.launch {
                    _uiState.update { it.copy(isBusy = true, busyMessage = "Membuka dokumen DOCX...", dialog = null) }
                    val res = OfficeDocumentEngine.readRichDocx(file)
                    _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                    res.onSuccess { paragraphs ->
                        _uiState.update {
                            it.copy(screen = XplorScreen.DocxEditor(file.absolutePath, file.name, paragraphs))
                        }
                    }.onFailure { err ->
                        showMessage(err.message ?: "Gagal membuka DOCX")
                    }
                }
            }
            FileFormatters.isSpreadsheetFile(file.name) -> {
                viewModelScope.launch {
                    _uiState.update { it.copy(isBusy = true, busyMessage = "Membuka spreadsheet...", dialog = null) }
                    val res = OfficeDocumentEngine.readSpreadsheet(file)
                    _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                    res.onSuccess { sheets ->
                        _uiState.update {
                            it.copy(screen = XplorScreen.SpreadsheetEditor(file.absolutePath, file.name, sheets))
                        }
                    }.onFailure { err ->
                        showMessage(err.message ?: "Gagal membuka spreadsheet")
                    }
                }
            }
            FileFormatters.isPptxFile(file.name) -> {
                viewModelScope.launch {
                    _uiState.update { it.copy(isBusy = true, busyMessage = "Membuka presentasi PPTX...", dialog = null) }
                    val res = OfficeDocumentEngine.readPptx(file)
                    _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                    res.onSuccess { slides ->
                        _uiState.update {
                            it.copy(screen = XplorScreen.PptxEditor(file.absolutePath, file.name, slides))
                        }
                    }.onFailure { err ->
                        showMessage(err.message ?: "Gagal membuka presentasi PPTX")
                    }
                }
            }
            FileFormatters.isApkPackageFile(file.name) -> {
                if (_uiState.value.settings.openApkAsZip) {
                    openArchiveBrowser(file)
                } else {
                    openApkActionsSheet(file)
                }
            }
            FileFormatters.isSupportedArchive(file.name) -> {
                openArchiveBrowser(file)
            }
            FileFormatters.isTextEditable(file.name) || FileFormatters.isHtmlFile(file.name) -> {
                openInTextEditor(file)
            }
            else -> {
                openAsExtensionDialog(file)
            }
        }
    }

    fun openApkActionsSheet(file: File) {
        _uiState.update {
            it.copy(
                dialog = XplorDialog.ApkFileActions(
                    filePath = file.absolutePath,
                    fileName = file.name,
                    metadata = null
                )
            )
        }
        viewModelScope.launch {
            val meta = ApkInstallerEngine.inspectPackageFile(getApplication(), file)
            _uiState.update { cur ->
                val active = cur.dialog as? XplorDialog.ApkFileActions
                if (active != null && active.filePath == file.absolutePath) {
                    cur.copy(dialog = active.copy(metadata = meta))
                } else {
                    cur
                }
            }
        }
    }

    fun installApkFile(filePath: String, onPermissionRequired: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update { it.copy(dialog = null, isBusy = true, busyMessage = "Menyiapkan pemasangan paket...") }
            val outcome = ApkInstallerEngine.installPackageFile(
                context = getApplication(),
                file = File(filePath),
                allowSplitBundles = _uiState.value.settings.supportSplitApk
            )
            _uiState.update { it.copy(isBusy = false, busyMessage = null) }
            when (outcome) {
                is ApkInstallLaunchOutcome.PermissionRequired -> {
                    showMessage("Aktifkan izin 'Pasang aplikasi tidak dikenal' untuk Xplor, lalu coba lagi")
                    onPermissionRequired()
                }
                is ApkInstallLaunchOutcome.Launched -> {
                    showMessage(outcome.message)
                }
                is ApkInstallLaunchOutcome.Failed -> {
                    showMessage(outcome.error)
                }
                is ApkInstallLaunchOutcome.AabRequiresConversion -> {
                    if (_uiState.value.screen !is XplorScreen.Explorer) {
                        navigateBackToExplorer()
                    }
                    showMessage(outcome.message)
                    openApkActionsSheet(File(outcome.filePath))
                }
            }
        }
    }

    fun extractAabPackage(filePath: String, deviceAbiOnly: Boolean) {
        val aabFile = File(filePath)
        val parent = aabFile.parentFile ?: run {
            showMessage("Folder induk tidak ditemukan")
            return
        }
        val suffix = if (deviceAbiOnly) "_aab_device" else "_aab_extracted"
        val targetDir = File(parent, "${aabFile.nameWithoutExtension}$suffix")
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    dialog = null,
                    isBusy = true,
                    busyMessage = if (deviceAbiOnly) "Mengekstrak AAB (ABI perangkat)..." else "Mengekstrak seluruh isi AAB..."
                )
            }
            val result = com.example.data.AabBundleEngine.extractAabContents(
                aabFile = aabFile,
                targetDir = targetDir,
                deviceAbiOnly = deviceAbiOnly
            )
            _uiState.update { it.copy(isBusy = false, busyMessage = null) }
            result.onSuccess { count ->
                vibrateIfEnabled()
                revealLocalDestInPane(_uiState.value.activePane, targetDir)
                refreshBothPanes()
                showMessage("$count file diekstrak ke ${targetDir.name}")
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal mengekstrak file AAB")
            }
        }
    }

    fun launchInstalledApp(packageName: String) {
        _uiState.update { it.copy(dialog = null) }
        ApkInstallerEngine.launchInstalledApp(getApplication(), packageName).onFailure { err ->
            showMessage(err.message ?: "Gagal membuka aplikasi")
        }
    }

    fun openInstalledAppInfo(packageName: String) {
        _uiState.update { it.copy(dialog = null) }
        ApkInstallerEngine.openAppInfoSettings(getApplication(), packageName).onFailure { err ->
            showMessage(err.message ?: "Gagal membuka info aplikasi")
        }
    }

    fun uninstallInstalledApp(packageName: String) {
        _uiState.update { it.copy(dialog = null) }
        ApkInstallerEngine.uninstallApp(getApplication(), packageName).onFailure { err ->
            showMessage(err.message ?: "Gagal membuka dialog hapus aplikasi")
        }
    }

    fun backupInstalledAppToOppositePane(packageName: String, sourcePane: PaneSide) {
        val oppositePane = if (sourcePane == PaneSide.LEFT) PaneSide.RIGHT else PaneSide.LEFT
        val targetDir = resolveTargetDirectory(oppositePane)
            ?: File(repo.workspaceRoot, "Downloads").apply { if (!exists()) mkdirs() }
        val bundleSplits = _uiState.value.settings.supportSplitApk
        viewModelScope.launch {
            _uiState.update { it.copy(dialog = null, isBusy = true, busyMessage = "Mencadangkan APK...") }
            val result = repo.backupAppApk(packageName, targetDir, bundleSplits = bundleSplits)
            _uiState.update { it.copy(isBusy = false, busyMessage = null) }
            result.onSuccess { savedFile ->
                vibrateIfEnabled()
                revealLocalDestInPane(oppositePane, targetDir)
                refreshBothPanes()
                showMessage("APK dicadangkan: ${savedFile.name}")
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal mencadangkan APK")
            }
        }
    }

    private fun collectSiblingMedia(file: File, predicate: (File) -> Boolean): List<String> {
        val parent = file.parentFile ?: return listOf(file.absolutePath)
        val matches = parent.listFiles()
            ?.filter { it.isFile && predicate(it) }
            ?.sortedBy { it.name.lowercase(Locale.ROOT) }
            ?.map { it.absolutePath }
            .orEmpty()
        return if (file.absolutePath in matches) matches else listOf(file.absolutePath)
    }

    fun openInTextEditor(file: File) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Membuka ${file.name}...") }
            val result = repo.readTextFile(file, _uiState.value.settings.textEncoding)
            _uiState.update { it.copy(isBusy = false, busyMessage = null) }
            result.onSuccess { content ->
                _uiState.update {
                    it.copy(
                        dialog = null,
                        screen = XplorScreen.TextEditor(
                            filePath = file.absolutePath,
                            fileName = file.name,
                            initialContent = content
                        )
                    )
                }
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal membuka file teks")
            }
        }
    }

    fun saveTextEditor(filePath: String, newContent: String) {
        viewModelScope.launch {
            val file = File(filePath)
            val result = repo.writeTextFile(file, newContent, _uiState.value.settings.textEncoding)
            result.onSuccess {
                vibrateIfEnabled()
                showMessage(_uiState.value.strings.editorSaved)
                refreshBothPanes()
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal menyimpan file")
            }
        }
    }

    fun onToolbarAction(actionId: ToolbarActionId) {
        val state = _uiState.value
        val activeDir = resolveTargetDirectory(state.activePane)
        val targets = resolveActionTargets()

        when (actionId) {
            ToolbarActionId.COPY -> {
                val archiveTargets = resolveSelectedArchiveTargets()
                if (archiveTargets != null) {
                    extractInlineArchivePaths(
                        archivePath = archiveTargets.first,
                        relPaths = archiveTargets.second,
                        toOppositePane = true
                    )
                    return
                }
                val tsTargets = resolveSelectedTailscaleNodes()
                if (tsTargets.isNotEmpty()) {
                    copyTailscaleNodesToPane(tsTargets, state.oppositePane, deleteSourceAfter = false)
                    return
                }
                if (targets.isEmpty()) {
                    showMessage("Pilih atau tandai file/folder terlebih dahulu")
                    return
                }
                performCopyToPane(targets, state.oppositePane)
            }
            ToolbarActionId.MOVE -> {
                val tsTargets = resolveSelectedTailscaleNodes()
                if (tsTargets.isNotEmpty()) {
                    copyTailscaleNodesToPane(tsTargets, state.oppositePane, deleteSourceAfter = true)
                    return
                }
                if (targets.isEmpty()) {
                    showMessage("Pilih atau tandai file/folder terlebih dahulu")
                    return
                }
                val oppFocus = state.oppositePaneState.focusedPath
                if (oppFocus.startsWith("tailscale://")) {
                    uploadLocalFilesToTailscale(
                        sources = targets,
                        tailscaleDestPath = oppFocus,
                        targetPane = state.oppositePane,
                        deleteSourceAfter = true
                    )
                    return
                }
                val zipDest = resolveWritableZipDestination(state.oppositePaneState)
                if (zipDest != null) {
                    archiveCoordinator.addLocalFilesToZip(
                        archivePath = zipDest.first,
                        targetSubDir = zipDest.second,
                        sources = targets,
                        deleteSourceAfter = true
                    )
                    return
                }
                val dest = resolveTargetDirectory(state.oppositePane) ?: repo.workspaceRoot
                performMove(targets, dest)
            }
            ToolbarActionId.CLIPBOARD -> {
                if (targets.isNotEmpty()) {
                    copyToClipboard(targets, isCut = false)
                } else if (state.clipboard != null) {
                    pasteFromClipboard(state.activePane)
                } else {
                    showMessage("Papan klip kosong — tandai file untuk disalin")
                }
            }
            ToolbarActionId.MAKE_ZIP -> {
                if (targets.isEmpty()) {
                    showMessage("Pilih file atau folder untuk dikompresi")
                    return
                }
                val dest = resolveTargetDirectory(state.oppositePane) ?: activeDir ?: repo.workspaceRoot
                val defaultName = if (targets.size == 1) "${targets.first().nameWithoutExtension}.zip" else "arsip.zip"
                _uiState.update {
                    it.copy(
                        dialog = XplorDialog.CreateZip(
                            sourcePaths = targets.map { f -> f.absolutePath },
                            destDirPath = dest.absolutePath,
                            defaultName = defaultName
                        )
                    )
                }
            }
            ToolbarActionId.DELETE -> {
                val archiveTargets = resolveSelectedArchiveTargets()
                if (archiveTargets != null) {
                    val (arcPath, rels) = archiveTargets
                    val virtualPaths = rels.map { rel -> "archive://$arcPath::$rel" }
                    _uiState.update {
                        it.copy(
                            dialog = XplorDialog.DeleteConfirm(
                                targetPaths = virtualPaths,
                                useTrash = false
                            )
                        )
                    }
                    return
                }
                val tsTargets = resolveSelectedTailscaleNodes()
                if (tsTargets.isNotEmpty()) {
                    _uiState.update {
                        it.copy(
                            dialog = XplorDialog.DeleteConfirm(
                                targetPaths = tsTargets.map { n -> n.path },
                                useTrash = false
                            )
                        )
                    }
                    return
                }
                if (targets.isEmpty()) {
                    showMessage("Pilih item yang akan dihapus")
                    return
                }
                _uiState.update {
                    it.copy(
                        dialog = XplorDialog.DeleteConfirm(
                            targetPaths = targets.map { f -> f.absolutePath },
                            useTrash = state.settings.useTrashBin
                        )
                    )
                }
            }
            ToolbarActionId.SELECT_ALL -> {
                toggleSelectAllInFocusedDir(state.activePane)
            }
            ToolbarActionId.NEW_FOLDER -> {
                val activeFocus = state.currentPaneState.focusedPath
                val zipDest = resolveWritableZipDestination(state.currentPaneState)
                if (zipDest != null) {
                    _uiState.update {
                        it.copy(dialog = XplorDialog.CreateFolder("archive://${zipDest.first}::${zipDest.second}"))
                    }
                    return
                }
                val tsParent = resolveTailscaleTargetDir(activeFocus, state.currentPaneState.nodes)
                val parentPath = tsParent ?: (activeDir ?: repo.workspaceRoot).absolutePath
                _uiState.update { it.copy(dialog = XplorDialog.CreateFolder(parentPath)) }
            }
            ToolbarActionId.NEW_TEXT_FILE -> {
                val parent = activeDir ?: repo.workspaceRoot
                _uiState.update { it.copy(dialog = XplorDialog.CreateNewFile(parent.absolutePath)) }
            }
            ToolbarActionId.TOGGLE_HIDDEN -> {
                updateSettings { it.copy(showHiddenFiles = !it.showHiddenFiles) }
            }
            ToolbarActionId.SORT -> {
                _uiState.update { it.copy(dialog = XplorDialog.SortPicker) }
            }
            ToolbarActionId.SEARCH -> {
                val root = activeDir ?: repo.workspaceRoot
                openSearch(root.absolutePath)
            }
            ToolbarActionId.SETTINGS -> {
                _uiState.update { it.copy(screen = XplorScreen.Settings) }
            }
            ToolbarActionId.CUSTOMIZE_BUTTONS -> {
                _uiState.update { it.copy(screen = XplorScreen.CustomizeButtons) }
            }
            ToolbarActionId.HISTORY -> {
                _uiState.update { it.copy(screen = XplorScreen.History) }
            }
        }
    }

    private fun resolveWritableZipDestination(paneState: PaneState): Pair<String, String>? {
        val focused = paneState.focusedPath
        if (focused.isBlank()) return null
        val parsed = repo.parseArchiveVirtualPath(focused)
        if (parsed != null) {
            val (arcPath, relPath) = parsed
            if (!ArchiveEngine.isWritableZipExtension(arcPath)) return null
            val focusedNode = paneState.nodes.firstOrNull { it.path == focused || it.id == focused }
            val subDir = if (focusedNode?.isDirectory == true) {
                relPath.trim('/')
            } else {
                relPath.trim('/').substringBeforeLast('/', "")
            }
            return arcPath to subDir
        }
        val focusedNode = paneState.nodes.firstOrNull { it.path == focused && it.isArchiveRoot && it.isExpanded }
        if (focusedNode != null && ArchiveEngine.isWritableZipExtension(focusedNode.path)) {
            return focusedNode.path to ""
        }
        return null
    }

    private fun resolveSelectedArchiveTargets(): Pair<String, Set<String>>? {
        val state = _uiState.value
        val activePane = state.currentPaneState
        val selectedArchive = activePane.selectedPaths.mapNotNull { repo.parseArchiveVirtualPath(it) }
        if (selectedArchive.isNotEmpty()) {
            val archivePath = selectedArchive.first().first
            val rels = selectedArchive.filter { it.first == archivePath }.map { it.second }.toSet()
            return archivePath to rels
        }
        val focusedParsed = repo.parseArchiveVirtualPath(activePane.focusedPath)
        if (focusedParsed != null) {
            return focusedParsed.first to setOf(focusedParsed.second)
        }
        return null
    }

    fun hasActionTargetsFast(state: XplorUiState): Boolean {
        val pane = state.currentPaneState
        if (pane.selectedPaths.any { !repo.isVirtualPath(it) || it.startsWith("archive://") || it.startsWith("tailscale://") }) return true
        val opposite = state.oppositePaneState
        if (opposite.selectedPaths.any { !repo.isVirtualPath(it) || it.startsWith("archive://") || it.startsWith("tailscale://") }) return true
        val focused = pane.focusedPath
        if (focused.startsWith("archive://")) return true
        if (focused.startsWith("tailscale://")) {
            val parsed = TailscaleDriveRepository.parseVirtualPath(focused)
            return parsed != null && parsed.second != "/"
        }
        if (focused.isBlank() || repo.isVirtualPath(focused)) return false
        return focused !in repo.getPrimaryRootPathsFast()
    }

    fun resolveActionTargets(): List<File> {
        val state = _uiState.value
        val activePane = state.currentPaneState
        if (activePane.selectedPaths.isNotEmpty()) {
            val selected = activePane.selectedPaths
                .filter { !repo.isVirtualPath(it) }
                .map { File(it) }
                .filter { it.exists() }
            if (selected.isNotEmpty()) return selected
        }
        val oppositePane = state.oppositePaneState
        if (oppositePane.selectedPaths.isNotEmpty()) {
            val oppSelected = oppositePane.selectedPaths
                .filter { !repo.isVirtualPath(it) }
                .map { File(it) }
                .filter { it.exists() }
            if (oppSelected.isNotEmpty()) return oppSelected
        }
        val focused = activePane.focusedPath
        if (focused.isBlank() || repo.isVirtualPath(focused)) return emptyList()
        val focusedFile = File(focused)
        val isRoot = focusedFile.absolutePath in repo.getPrimaryRootPathsFast()
        return if (!isRoot && focusedFile.exists()) listOf(focusedFile) else emptyList()
    }

    fun resolveTargetDirectory(side: PaneSide): File? {
        val focused = _uiState.value.paneState(side).focusedPath
        if (focused.isNotBlank() && !repo.isVirtualPath(focused)) {
            val f = File(focused)
            if (f.exists()) {
                return if (f.isDirectory) f else f.parentFile
            }
        }
        return StorageCleanupManager.getPublicDownloadDirOrNull() ?: repo.workspaceRoot
    }

    fun copyToClipboard(files: List<File>, isCut: Boolean) {
        if (files.isEmpty()) return
        _uiState.update {
            it.copy(
                clipboard = ClipboardState(files.map { f -> f.absolutePath }, isCut),
                dialog = null
            )
        }
        showMessage("${files.size} item masuk papan klip")
    }

    fun clearClipboard() {
        _uiState.update { it.copy(clipboard = null) }
    }

    fun minimizeTransfer() {
        _uiState.update { cur ->
            val tp = cur.transferProgress ?: return@update cur
            cur.copy(transferProgress = tp.copy(isMinimized = true))
        }
    }

    fun expandTransfer() {
        _uiState.update { cur ->
            val tp = cur.transferProgress ?: return@update cur
            cur.copy(transferProgress = tp.copy(isMinimized = false))
        }
    }

    fun dismissTransfer() {
        transferAutoDismissJob?.cancel()
        _uiState.update { it.copy(transferProgress = null) }
    }

    fun cancelTransfer() {
        val activeJob = transferJob
        if (activeJob != null && activeJob.isActive) {
            activeJob.cancel()
        } else {
            dismissTransfer()
        }
    }

    private fun startTransferSession(
        operationLabel: String,
        destDir: File,
        initialFileName: String,
        initialTotalFiles: Int
    ): Long? {
        if (transferJob?.isActive == true) {
            showMessage("Proses transfer lain sedang berjalan")
            expandTransfer()
            return null
        }
        transferAutoDismissJob?.cancel()
        val id = System.currentTimeMillis()
        _uiState.update {
            it.copy(
                isBusy = false,
                busyMessage = null,
                dialog = null,
                transferProgress = TransferProgressState(
                    transferId = id,
                    operationLabel = operationLabel,
                    destinationName = destDir.name.ifBlank { destDir.absolutePath },
                    currentFileName = initialFileName,
                    completedFiles = 0,
                    totalFiles = initialTotalFiles.coerceAtLeast(1),
                    bytesTransferred = 0L,
                    totalBytes = 0L,
                    speedBytesPerSec = 0L,
                    elapsedMs = 0L,
                    etaMs = -1L,
                    isMinimized = false,
                    isCompleted = false
                )
            )
        }
        return id
    }

    private fun publishTransferUpdate(transferId: Long, update: TransferProgressUpdate) {
        _uiState.update { cur ->
            val existing = cur.transferProgress ?: return@update cur
            if (existing.transferId != transferId) return@update cur
            cur.copy(
                transferProgress = existing.copy(
                    currentFileName = update.currentFileName.ifBlank { existing.currentFileName },
                    completedFiles = update.completedFiles,
                    totalFiles = update.totalFiles.coerceAtLeast(1),
                    bytesTransferred = update.bytesTransferred,
                    totalBytes = update.totalBytes,
                    speedBytesPerSec = update.speedBytesPerSec,
                    elapsedMs = update.elapsedMs,
                    etaMs = update.etaMs
                )
            )
        }
    }

    private fun finishTransferSession(transferId: Long) {
        _uiState.update { cur ->
            val existing = cur.transferProgress ?: return@update cur
            if (existing.transferId != transferId) return@update cur
            val finalTotal = maxOf(existing.totalBytes, existing.bytesTransferred)
            cur.copy(
                transferProgress = existing.copy(
                    completedFiles = existing.totalFiles,
                    bytesTransferred = finalTotal,
                    totalBytes = finalTotal,
                    etaMs = 0L,
                    isCompleted = true
                )
            )
        }
        transferAutoDismissJob?.cancel()
        transferAutoDismissJob = viewModelScope.launch {
            delay(2400L)
            _uiState.update { cur ->
                if (cur.transferProgress?.transferId == transferId && cur.transferProgress.isCompleted) {
                    cur.copy(transferProgress = null)
                } else {
                    cur
                }
            }
        }
    }

    private fun updateTransferDestinationName(transferId: Long, destinationName: String) {
        _uiState.update { cur ->
            val existing = cur.transferProgress ?: return@update cur
            if (existing.transferId != transferId) return@update cur
            cur.copy(transferProgress = existing.copy(destinationName = destinationName))
        }
    }

    private fun revealLocalDestInPane(pane: PaneSide, localDir: File?) {
        if (localDir == null || !localDir.exists()) return
        val ancestors = buildAncestorsSet(localDir.absolutePath)
        updatePane(pane) {
            it.copy(expandedPaths = it.expandedPaths + ancestors)
        }
    }

    fun pasteFromClipboard(targetPane: PaneSide = _uiState.value.activePane) {
        val clip = _uiState.value.clipboard ?: return
        val files = clip.sourcePaths.map { File(it) }.filter { it.exists() }
        if (files.isEmpty()) {
            clearClipboard()
            return
        }
        val zipDest = resolveWritableZipDestination(_uiState.value.paneState(targetPane))
        if (zipDest != null) {
            archiveCoordinator.addLocalFilesToZip(
                archivePath = zipDest.first,
                targetSubDir = zipDest.second,
                sources = files,
                deleteSourceAfter = clip.isCut,
                clearClip = true
            )
            return
        }
        if (clip.isCut) {
            val dest = resolveTargetDirectory(targetPane) ?: repo.workspaceRoot
            performMove(files, dest, clearClip = true, operationLabel = "Menempel (Pindah)")
        } else {
            performCopyToPane(files, targetPane, clearClip = true, operationLabel = "Menempel")
        }
    }

    fun performCopyToPane(
        sources: List<File>,
        targetPane: PaneSide,
        clearClip: Boolean = false,
        operationLabel: String = "Menyalin"
    ) {
        val targetPaneState = _uiState.value.paneState(targetPane)
        val zipDest = resolveWritableZipDestination(targetPaneState)
        if (zipDest != null) {
            archiveCoordinator.addLocalFilesToZip(
                archivePath = zipDest.first,
                targetSubDir = zipDest.second,
                sources = sources,
                deleteSourceAfter = false,
                clearClip = clearClip
            )
            return
        }
        val tsDest = resolveTailscaleTargetDir(targetPaneState.focusedPath, targetPaneState.nodes)
        if (tsDest != null) {
            uploadLocalFilesToTailscale(
                sources = sources,
                tailscaleDestPath = tsDest,
                targetPane = targetPane,
                deleteSourceAfter = false,
                clearClip = clearClip
            )
            return
        }
        val initialDest = resolveTargetDirectory(targetPane) ?: repo.workspaceRoot
        val transferId = startTransferSession(
            operationLabel = operationLabel,
            destDir = initialDest,
            initialFileName = sources.firstOrNull()?.name.orEmpty(),
            initialTotalFiles = sources.size
        ) ?: return

        transferJob = viewModelScope.launch {
            try {
                val resolvedDest = repo.resolveWritableDestination(
                    focusedPath = targetPaneState.focusedPath,
                    paneNodes = targetPaneState.nodes,
                    preferDownloadsFallback = false
                )
                updateTransferDestinationName(transferId, resolvedDest.displayName)
                val result = repo.copyItems(sources, resolvedDest) { update ->
                    publishTransferUpdate(transferId, update)
                }
                if (clearClip) {
                    _uiState.update { it.copy(clipboard = null) }
                }
                result.onSuccess { outcome ->
                    updateTransferDestinationName(transferId, outcome.destinationLabel)
                    finishTransferSession(transferId)
                    clearSelection()
                    revealLocalDestInPane(targetPane, outcome.localDestDir)
                    vibrateIfEnabled()
                    val msg = if (outcome.itemCount == 1 && outcome.lastFileName.isNotBlank()) {
                        "${outcome.lastFileName} disalin ke ${outcome.destinationLabel}"
                    } else {
                        "${outcome.itemCount} item disalin ke ${outcome.destinationLabel}"
                    }
                    showMessage(msg)
                    refreshBothPanes()
                }.onFailure { err ->
                    dismissTransfer()
                    showMessage(err.message ?: "Gagal menyalin")
                }
            } catch (_: CancellationException) {
                dismissTransfer()
                showMessage("Proses salin dibatalkan")
                refreshBothPanes()
            }
        }
    }

    fun performMove(
        sources: List<File>,
        destDir: File,
        clearClip: Boolean = false,
        operationLabel: String = "Memindahkan"
    ) {
        val transferId = startTransferSession(
            operationLabel = operationLabel,
            destDir = destDir,
            initialFileName = sources.firstOrNull()?.name.orEmpty(),
            initialTotalFiles = sources.size
        ) ?: return

        transferJob = viewModelScope.launch {
            try {
                val result = repo.moveItems(sources, destDir) { update ->
                    publishTransferUpdate(transferId, update)
                }
                if (clearClip) {
                    _uiState.update { it.copy(clipboard = null) }
                }
                result.onSuccess { count ->
                    finishTransferSession(transferId)
                    clearSelection()
                    vibrateIfEnabled()
                    showMessage("$count item dipindahkan ke ${destDir.name}")
                    refreshBothPanes()
                }.onFailure { err ->
                    dismissTransfer()
                    showMessage(err.message ?: "Gagal memindahkan")
                }
            } catch (_: CancellationException) {
                dismissTransfer()
                showMessage("Proses pindah dibatalkan")
                refreshBothPanes()
            }
        }
    }

    fun createFolder(parentPath: String, name: String) {
        if (parentPath.startsWith("archive://")) {
            val parsed = repo.parseArchiveVirtualPath(parentPath)
            if (parsed != null) {
                archiveCoordinator.createFolderInZip(
                    archivePath = parsed.first,
                    parentSubDir = parsed.second,
                    folderName = name
                )
            } else {
                _uiState.update { it.copy(dialog = null) }
                showMessage("Target folder ZIP tidak valid")
            }
            return
        }
        if (parentPath.startsWith("tailscale://")) {
            val parsed = TailscaleDriveRepository.parseVirtualPath(parentPath)
            val profile = parsed?.first?.let { TailscaleDriveRepository.getProfileById(it) }
            if (parsed != null && profile != null) {
                viewModelScope.launch {
                    val res = TailscaleDriveEngine.createFolder(profile, parsed.second, name)
                    _uiState.update { it.copy(dialog = null) }
                    res.onSuccess {
                        vibrateIfEnabled()
                        showMessage("Folder dibuat di ${profile.name}: $name")
                        refreshTailscaleNode(profile.id, parsed.second)
                    }.onFailure { err ->
                        showMessage(err.message ?: "Gagal membuat folder di Tailscale")
                    }
                }
            } else {
                _uiState.update { it.copy(dialog = null) }
                showMessage("Profil Tailscale tidak ditemukan")
            }
            return
        }
        viewModelScope.launch {
            val result = repo.createFolder(File(parentPath), name)
            _uiState.update { it.copy(dialog = null) }
            result.onSuccess { created ->
                updatePane(_uiState.value.activePane) {
                    it.copy(
                        expandedPaths = it.expandedPaths + parentPath,
                        focusedPath = created.absolutePath
                    )
                }
                vibrateIfEnabled()
                showMessage("Folder dibuat: ${created.name}")
                refreshBothPanes()
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal membuat folder")
            }
        }
    }

    fun openAiVoiceRecorder(
        parentDirPath: String? = null,
        initialBaseName: String = "",
        existingAudioPath: String? = null
    ) {
        val targetDir = parentDirPath?.takeIf { it.isNotBlank() }
            ?: (resolveTargetDirectory(_uiState.value.activePane) ?: workspaceRoot).absolutePath
        _uiState.update {
            it.copy(
                dialog = null,
                screen = XplorScreen.AiVoiceRecorder(
                    parentDirPath = targetDir,
                    initialBaseName = initialBaseName,
                    existingAudioPath = existingAudioPath
                )
            )
        }
    }

    fun createTypedFile(
        parentPath: String,
        type: NewFileType,
        rawName: String,
        pdfTitle: String = "",
        pdfBody: String = ""
    ) {
        if (type == NewFileType.VOICE_AI) {
            val cleanBase = rawName.trim().substringBeforeLast('.').ifBlank { type.defaultBaseName }
            openAiVoiceRecorder(parentDirPath = parentPath, initialBaseName = cleanBase)
            return
        }
        val trimmed = rawName.trim().ifBlank { "${type.defaultBaseName}.${type.extension}" }
        val finalName = if (trimmed.lowercase(Locale.ROOT).endsWith(".${type.extension}")) {
            trimmed
        } else {
            "$trimmed.${type.extension}"
        }
        if (type == NewFileType.RAR) {
            val targets = resolveActionTargets()
            if (targets.isEmpty()) {
                _uiState.update { it.copy(dialog = null) }
                showMessage("Tandai file atau folder terlebih dahulu untuk dibuat RAR")
                return
            }
            createRar(
                sourcePaths = targets.map { it.absolutePath },
                destDirPath = parentPath,
                archiveName = finalName
            )
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Membuat $finalName...", dialog = null) }
            val parentDir = File(parentPath)
            val destFile = File(parentDir, finalName)

            val result: Result<File> = when (type) {
                NewFileType.VOICE_AI, NewFileType.RAR -> Result.success(destFile)
                NewFileType.DOCX -> OfficeDocumentEngine.writeDocxText(destFile, "")
                NewFileType.XLSX -> OfficeDocumentEngine.writeSpreadsheet(
                    destFile,
                    listOf(
                        SheetData(
                            name = "Sheet1",
                            rows = OfficeDocumentEngine.normalizeGrid(
                                listOf(listOf("No", "Nama", "Kategori", "Nilai", "Catatan"))
                            )
                        )
                    )
                )
                NewFileType.PPTX -> OfficeDocumentEngine.writePptx(
                    destFile,
                    listOf(
                        SlideData(
                            title = destFile.nameWithoutExtension,
                            body = "Presentasi baru dibuat di Xplor"
                        ),
                        SlideData(
                            title = "Poin Utama",
                            body = "• Poin pertama\n• Poin kedua\n• Poin ketiga"
                        )
                    )
                )
                NewFileType.PDF -> OfficeDocumentEngine.createPdfDocument(
                    destFile = destFile,
                    title = pdfTitle.ifBlank { destFile.nameWithoutExtension },
                    bodyText = pdfBody.ifBlank { "Dokumen PDF baru dibuat di Xplor." }
                )
                NewFileType.CSV -> {
                    val starterCsv = "No,Nama,Kategori,Nilai\n1,Item A,Umum,100\n2,Item B,Umum,250\n"
                    repo.createTextFile(parentDir, finalName, starterCsv, _uiState.value.settings.textEncoding)
                }
                NewFileType.JSON -> {
                    val starterJson = "{\n  \"judul\": \"${destFile.nameWithoutExtension}\",\n  \"data\": []\n}\n"
                    repo.createTextFile(parentDir, finalName, starterJson, _uiState.value.settings.textEncoding)
                }
                NewFileType.TXT -> repo.createTextFile(
                    parentDir = parentDir,
                    name = finalName,
                    initialContent = "",
                    encoding = _uiState.value.settings.textEncoding
                )
            }

            _uiState.update { it.copy(isBusy = false, busyMessage = null) }
            result.onSuccess { created ->
                updatePane(_uiState.value.activePane) {
                    it.copy(
                        expandedPaths = it.expandedPaths + parentPath,
                        focusedPath = created.absolutePath
                    )
                }
                vibrateIfEnabled()
                showMessage("File dibuat: ${created.name}")
                refreshBothPanes()
                openFile(created)
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal membuat file")
            }
        }
    }

    fun saveDocx(filePath: String, paragraphs: List<DocParagraph>) {
        viewModelScope.launch {
            OfficeDocumentEngine.writeRichDocx(File(filePath), paragraphs)
                .onSuccess {
                    vibrateIfEnabled()
                    showMessage(_uiState.value.strings.editorSaved)
                    refreshBothPanes()
                }
                .onFailure { err -> showMessage(err.message ?: "Gagal menyimpan DOCX") }
        }
    }

    fun exportDocxToPdf(docxPath: String, paragraphs: List<DocParagraph>) {
        viewModelScope.launch {
            val src = File(docxPath)
            val destPdf = File(src.parentFile ?: repo.workspaceRoot, "${src.nameWithoutExtension}.pdf")
            _uiState.update { it.copy(isBusy = true, busyMessage = "Mengekspor dokumen ke PDF...") }
            val res = OfficeDocumentEngine.exportRichDocxToPdf(destPdf, src.nameWithoutExtension, paragraphs)
            _uiState.update { it.copy(isBusy = false, busyMessage = null) }
            res.onSuccess { pdf ->
                vibrateIfEnabled()
                showMessage("Diekspor ke PDF: ${pdf.name}")
                refreshBothPanes()
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal mengekspor PDF")
            }
        }
    }

    fun saveSpreadsheet(filePath: String, sheets: List<SheetData>) {
        viewModelScope.launch {
            OfficeDocumentEngine.writeSpreadsheet(File(filePath), sheets)
                .onSuccess {
                    vibrateIfEnabled()
                    showMessage(_uiState.value.strings.editorSaved)
                    refreshBothPanes()
                }
                .onFailure { err -> showMessage(err.message ?: "Gagal menyimpan spreadsheet") }
        }
    }

    fun exportSheetToCsv(sourcePath: String, sheet: SheetData) {
        viewModelScope.launch {
            val src = File(sourcePath)
            val destCsv = File(src.parentFile ?: repo.workspaceRoot, "${src.nameWithoutExtension}_${sheet.name}.csv")
            OfficeDocumentEngine.writeSpreadsheet(destCsv, listOf(sheet))
                .onSuccess { csv ->
                    vibrateIfEnabled()
                    showMessage("Diekspor ke CSV: ${csv.name}")
                    refreshBothPanes()
                }
                .onFailure { err -> showMessage(err.message ?: "Gagal mengekspor CSV") }
        }
    }

    fun exportSheetToPdf(sourcePath: String, sheet: SheetData) {
        viewModelScope.launch {
            val src = File(sourcePath)
            val safeSheet = sheet.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "Sheet" }
            val destPdf = File(src.parentFile ?: repo.workspaceRoot, "${src.nameWithoutExtension}_$safeSheet.pdf")
            _uiState.update { it.copy(isBusy = true, busyMessage = "Mengekspor spreadsheet ke PDF...") }
            val res = OfficeDocumentEngine.exportSheetToPdf(destPdf, sheet)
            _uiState.update { it.copy(isBusy = false, busyMessage = null) }
            res.onSuccess { pdf ->
                vibrateIfEnabled()
                showMessage("Spreadsheet diekspor ke PDF: ${pdf.name}")
                refreshBothPanes()
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal mengekspor spreadsheet ke PDF")
            }
        }
    }

    fun savePptx(filePath: String, slides: List<SlideData>) {
        viewModelScope.launch {
            OfficeDocumentEngine.writePptx(File(filePath), slides)
                .onSuccess {
                    vibrateIfEnabled()
                    showMessage(_uiState.value.strings.editorSaved)
                    refreshBothPanes()
                }
                .onFailure { err -> showMessage(err.message ?: "Gagal menyimpan PPTX") }
        }
    }

    fun exportPptxToPdf(pptxPath: String, slides: List<SlideData>) {
        viewModelScope.launch {
            val src = File(pptxPath)
            val destPdf = File(src.parentFile ?: repo.workspaceRoot, "${src.nameWithoutExtension}.pdf")
            _uiState.update { it.copy(isBusy = true, busyMessage = "Mengekspor presentasi ke PDF...") }
            val res = OfficeDocumentEngine.exportPptxToPdf(destPdf, src.nameWithoutExtension, slides)
            _uiState.update { it.copy(isBusy = false, busyMessage = null) }
            res.onSuccess { pdf ->
                vibrateIfEnabled()
                showMessage("Presentasi diekspor ke PDF: ${pdf.name}")
                refreshBothPanes()
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal mengekspor PPTX ke PDF")
            }
        }
    }


    fun openFileAsZip(filePath: String) =
        archiveCoordinator.openFileAsZip(filePath)

    fun openArchiveBrowser(file: File, password: String? = null) =
        archiveCoordinator.openArchiveBrowser(file, password)

    fun openArchiveEntry(archivePath: String, entry: ArchiveEntryInfo, password: String? = null) =
        archiveCoordinator.openArchiveEntry(archivePath, entry, password)

    fun createRar(sourcePaths: List<String>, destDirPath: String, archiveName: String) =
        archiveCoordinator.createRar(sourcePaths, destDirPath, archiveName)

    fun extractArchive(
        archivePath: String,
        selectedEntryNames: Set<String>? = null,
        toOppositePane: Boolean = false,
        password: String? = null
    ) = archiveCoordinator.extractArchive(archivePath, selectedEntryNames, toOppositePane, password)

    fun deleteArchiveEntries(
        archivePath: String,
        relPaths: Set<String>,
        password: String? = null
    ) = archiveCoordinator.deleteArchiveEntries(archivePath, relPaths, password)

    fun openArchiveDeleteConfirm(archivePath: String, relPaths: Set<String>) {
        val paths = relPaths.map { rel -> "archive://$archivePath::${rel.trim('/')}" }
        if (paths.isEmpty()) {
            showMessage("Pilih item di dalam ZIP yang akan dihapus")
            return
        }
        _uiState.update {
            it.copy(dialog = XplorDialog.DeleteConfirm(targetPaths = paths, useTrash = false))
        }
    }

    fun addLocalFilesToZip(
        archivePath: String,
        targetSubDir: String,
        sources: List<File>,
        password: String? = null
    ) = archiveCoordinator.addLocalFilesToZip(
        archivePath = archivePath,
        targetSubDir = targetSubDir,
        sources = sources,
        deleteSourceAfter = false,
        clearClip = false,
        password = password
    )

    fun importUrisIntoZip(
        archivePath: String,
        targetSubDir: String,
        uris: List<Uri>,
        password: String? = null
    ) = archiveCoordinator.importUrisIntoZip(archivePath, targetSubDir, uris, password)

    fun createFolderInZip(
        archivePath: String,
        parentSubDir: String,
        folderName: String,
        password: String? = null
    ) = archiveCoordinator.createFolderInZip(archivePath, parentSubDir, folderName, password)

    fun openExternal(filePath: String) {
        _uiState.update { it.copy(dialog = null) }
        val file = File(filePath)
        if (!file.exists() || !file.isFile) {
            showMessage("File tidak ditemukan")
            return
        }
        _externalLaunchEvents.tryEmit(ExternalFileLaunchRequest.LocalFile(filePath = filePath, isShare = false))
    }

    fun openSafExternal(node: TreeNode) {
        val treeUri = node.safTreeUri ?: return
        val docId = node.safDocumentId ?: return
        _uiState.update { it.copy(dialog = null) }
        _externalLaunchEvents.tryEmit(
            ExternalFileLaunchRequest.SafDocument(
                treeUri = treeUri,
                docId = docId,
                displayName = node.name,
                isShare = false
            )
        )
    }

    fun shareSafNode(node: TreeNode) {
        val treeUri = node.safTreeUri ?: return
        val docId = node.safDocumentId ?: return
        _uiState.update { it.copy(dialog = null) }
        _externalLaunchEvents.tryEmit(
            ExternalFileLaunchRequest.SafDocument(
                treeUri = treeUri,
                docId = docId,
                displayName = node.name,
                isShare = true
            )
        )
    }

    fun executeExternalLaunch(activityContext: Context, request: ExternalFileLaunchRequest) {
        viewModelScope.launch {
            val result = when (request) {
                is ExternalFileLaunchRequest.LocalFile -> {
                    val file = File(request.filePath)
                    if (request.isShare) {
                        repo.shareFileAsync(file, activityContext)
                    } else {
                        repo.openFileExternalAsync(file, activityContext)
                    }
                }
                is ExternalFileLaunchRequest.SafDocument -> {
                    _uiState.update { it.copy(isBusy = true, busyMessage = "Menyiapkan ${request.displayName}...") }
                    try {
                        if (request.isShare) {
                            repo.shareSafDocumentAsync(
                                treeUri = Uri.parse(request.treeUri),
                                docId = request.docId,
                                displayName = request.displayName,
                                launchContext = activityContext
                            )
                        } else {
                            repo.openSafDocumentExternalAsync(
                                treeUri = Uri.parse(request.treeUri),
                                docId = request.docId,
                                displayName = request.displayName,
                                launchContext = activityContext
                            )
                        }
                    } finally {
                        _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                    }
                }
            }
            result.onFailure { err ->
                val isShare = when (request) {
                    is ExternalFileLaunchRequest.LocalFile -> request.isShare
                    is ExternalFileLaunchRequest.SafDocument -> request.isShare
                }
                val fallbackMsg = if (isShare) {
                    "Tidak dapat membagikan file"
                } else {
                    "Tidak ada aplikasi eksternal yang dapat membuka file ini"
                }
                showMessage(err.message ?: fallbackMsg)
            }
        }
    }

    fun importLocalUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val dest = resolveTargetDirectory(_uiState.value.activePane) ?: repo.workspaceRoot
        val transferId = startTransferSession(
            operationLabel = "Mengimpor file",
            destDir = dest,
            initialFileName = "${uris.size} file",
            initialTotalFiles = uris.size
        ) ?: return
        transferJob = viewModelScope.launch {
            try {
                val res = repo.importUrisToDirectory(
                    uris = uris,
                    destDir = dest,
                    onProgress = { update -> publishTransferUpdate(transferId, update) }
                )
                res.onSuccess { count ->
                    finishTransferSession(transferId)
                    updatePane(_uiState.value.activePane) {
                        it.copy(expandedPaths = it.expandedPaths + dest.absolutePath)
                    }
                    vibrateIfEnabled()
                    showMessage("$count file diimpor ke ${dest.name}")
                    refreshBothPanes(clearDirCache = true)
                }.onFailure { err ->
                    dismissTransfer()
                    showMessage(err.message ?: "Gagal mengimpor file")
                }
            } catch (_: CancellationException) {
                dismissTransfer()
                showMessage("Impor file dibatalkan")
                refreshBothPanes(clearDirCache = true)
            }
        }
    }

    fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return

        val uris = extractShareUrisFromIntent(intent)
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
        val sharedSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }
        if (uris.isEmpty() && sharedText == null) {
            showMessage("Tidak ada file atau teks yang dapat disalin dari berbagi")
            return
        }

        val initialDir = resolveTargetDirectory(_uiState.value.activePane)
            ?: StorageCleanupManager.getPublicDownloadDirOrNull()
            ?: repo.workspaceRoot

        _uiState.update {
            it.copy(
                screen = XplorScreen.Explorer,
                dialog = XplorDialog.ShareCopyToFolder(
                    uris = uris,
                    filePreviews = emptyList(),
                    sharedText = sharedText,
                    sharedSubject = sharedSubject,
                    initialFolderPath = initialDir.absolutePath
                )
            )
        }

        if (uris.isNotEmpty()) {
            viewModelScope.launch {
                val previews = repo.inspectIncomingUris(uris).map { it.displayName to it.sizeBytes }
                _uiState.update { cur ->
                    val active = cur.dialog as? XplorDialog.ShareCopyToFolder
                    if (active != null && active.uris == uris) {
                        cur.copy(dialog = active.copy(filePreviews = previews))
                    } else {
                        cur
                    }
                }
            }
        }
    }

    private fun extractShareUrisFromIntent(intent: Intent): List<Uri> {
        val unique = LinkedHashSet<Uri>()
        if (intent.action == Intent.ACTION_SEND) {
            val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (streamUri != null) unique.add(streamUri)
        } else if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            list?.forEach { unique.add(it) }
        }
        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { unique.add(it) }
            }
        }
        return unique.toList()
    }

    fun listQuickFoldersForSharePicker(): List<Pair<String, File>> {
        val state = _uiState.value
        val activeDir = resolveTargetDirectory(state.activePane)
        val oppositeDir = resolveTargetDirectory(state.oppositePane)
        return repo.listQuickFoldersForPicker(activeDir = activeDir, oppositeDir = oppositeDir)
    }

    suspend fun listSubdirectoriesForSharePicker(dir: File): Result<List<File>> =
        repo.listSubdirectoriesForPicker(dir)

    suspend fun createFolderForSharePicker(parentDir: File, folderName: String): Result<File> {
        val res = repo.createFolder(parentDir, folderName)
        res.onSuccess { refreshBothPanes(clearDirCache = true) }
        return res
    }

    fun confirmCopySharedToFolder(dialog: XplorDialog.ShareCopyToFolder, destDir: File) {
        val uris = dialog.uris
        val sharedText = dialog.sharedText
        val sharedSubject = dialog.sharedSubject

        if (uris.isEmpty()) {
            if (sharedText.isNullOrBlank()) {
                _uiState.update { it.copy(dialog = null) }
                return
            }
            viewModelScope.launch {
                _uiState.update { it.copy(dialog = null, isBusy = true, busyMessage = "Menyimpan teks ke ${destDir.name}...") }
                val res = repo.saveSharedTextToDirectory(destDir, sharedSubject, sharedText)
                _uiState.update { it.copy(isBusy = false, busyMessage = null) }
                res.onSuccess { savedFile ->
                    vibrateIfEnabled()
                    revealLocalDestInPane(_uiState.value.activePane, destDir)
                    refreshBothPanes(clearDirCache = true)
                    showMessage("${savedFile.name} disalin ke ${destDir.name}")
                }.onFailure { err ->
                    showMessage(err.message ?: "Gagal menyimpan file ke ${destDir.name}")
                }
            }
            return
        }

        _uiState.update { it.copy(dialog = null) }
        val transferId = startTransferSession(
            operationLabel = "Menyalin ke ${destDir.name}",
            destDir = destDir,
            initialFileName = dialog.filePreviews.firstOrNull()?.first ?: "${uris.size} file",
            initialTotalFiles = uris.size
        ) ?: return

        transferJob = viewModelScope.launch {
            try {
                val res = repo.importUrisToDirectory(
                    uris = uris,
                    destDir = destDir,
                    onProgress = { update -> publishTransferUpdate(transferId, update) }
                )
                res.onSuccess { count ->
                    finishTransferSession(transferId)
                    revealLocalDestInPane(_uiState.value.activePane, destDir)
                    vibrateIfEnabled()
                    showMessage("$count file berhasil disalin ke ${destDir.name}")
                    refreshBothPanes(clearDirCache = true)
                }.onFailure { err ->
                    dismissTransfer()
                    showMessage(err.message ?: "Gagal menyalin file ke ${destDir.name}")
                }
            } catch (_: CancellationException) {
                dismissTransfer()
                showMessage("Penyalinan dibatalkan")
                refreshBothPanes(clearDirCache = true)
            }
        }
    }


    fun renameItem(targetPath: String, newName: String) {
        if (targetPath.startsWith("tailscale://")) {
            val parsed = TailscaleDriveRepository.parseVirtualPath(targetPath)
            val profile = parsed?.first?.let { TailscaleDriveRepository.getProfileById(it) }
            val node = findTailscaleNodeByPath(targetPath)
            if (parsed != null && profile != null) {
                viewModelScope.launch {
                    val res = TailscaleDriveEngine.renameItem(
                        profile = profile,
                        remotePath = parsed.second,
                        newName = newName,
                        isDirectory = node?.isDirectory == true
                    )
                    _uiState.update { it.copy(dialog = null) }
                    res.onSuccess {
                        vibrateIfEnabled()
                        showMessage("Diubah menjadi: $newName")
                        refreshTailscaleProfileInPanes(profile.id)
                    }.onFailure { err ->
                        showMessage(err.message ?: "Gagal mengganti nama di Tailscale")
                    }
                }
            } else {
                _uiState.update { it.copy(dialog = null) }
                showMessage("Item Tailscale tidak ditemukan")
            }
            return
        }
        viewModelScope.launch {
            val result = repo.renameItem(File(targetPath), newName)
            _uiState.update { it.copy(dialog = null) }
            result.onSuccess { renamed ->
                vibrateIfEnabled()
                showMessage("Diubah menjadi: ${renamed.name}")
                refreshBothPanes()
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal mengganti nama")
            }
        }
    }

    fun duplicateItem(file: File) {
        val parentDir = file.parentFile ?: repo.workspaceRoot
        val transferId = startTransferSession(
            operationLabel = "Menduplikasi",
            destDir = parentDir,
            initialFileName = file.name,
            initialTotalFiles = 1
        ) ?: return
        transferJob = viewModelScope.launch {
            try {
                val result = repo.duplicateItem(
                    file = file,
                    onProgress = { update -> publishTransferUpdate(transferId, update) }
                )
                result.onSuccess { dup ->
                    finishTransferSession(transferId)
                    vibrateIfEnabled()
                    showMessage("Duplikat dibuat: ${dup.name}")
                    refreshBothPanes(clearDirCache = true)
                }.onFailure { err ->
                    dismissTransfer()
                    showMessage(err.message ?: "Gagal membuat duplikat")
                }
            } catch (_: CancellationException) {
                dismissTransfer()
                showMessage("Duplikasi dibatalkan")
                refreshBothPanes(clearDirCache = true)
            }
        }
    }

    fun toggleHideItem(file: File) {
        viewModelScope.launch {
            _uiState.update { it.copy(dialog = null) }
            val result = repo.toggleHideItem(file)
            result.onSuccess { renamed ->
                vibrateIfEnabled()
                showMessage("Diperbarui: ${renamed.name}")
                refreshBothPanes()
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal mengubah visibilitas file")
            }
        }
    }

    fun confirmDelete(paths: List<String>, useTrash: Boolean) {
        val uniquePaths = paths.distinct()
        val archiveParsed = uniquePaths.mapNotNull { repo.parseArchiveVirtualPath(it) }
        if (archiveParsed.isNotEmpty()) {
            val archivePath = archiveParsed.first().first
            val rels = archiveParsed.filter { it.first == archivePath }.map { it.second }.toSet()
            archiveCoordinator.deleteArchiveEntries(archivePath, rels)
            return
        }
        val tailscalePaths = uniquePaths.filter { it.startsWith("tailscale://") }
        if (tailscalePaths.isNotEmpty()) {
            deleteTailscalePaths(tailscalePaths)
            return
        }
        val files = uniquePaths.map { File(it) }
        if (files.isEmpty()) {
            _uiState.update { it.copy(dialog = null) }
            return
        }
        val opLabel = if (useTrash) "Memindahkan ke Sampah" else "Menghapus Permanen"
        val destDir = if (useTrash) {
            File(".xplor_trash")
        } else {
            files.firstOrNull()?.parentFile ?: repo.workspaceRoot
        }
        val transferId = startTransferSession(
            operationLabel = opLabel,
            destDir = destDir,
            initialFileName = files.firstOrNull()?.name.orEmpty(),
            initialTotalFiles = files.size
        ) ?: return

        fun cleanupDeletedSelection() {
            val deletedSet = files.filter { !it.exists() }.map { it.absolutePath }.toSet()
            if (deletedSet.isEmpty()) return
            updatePane(PaneSide.LEFT) { p ->
                p.copy(
                    selectedPaths = p.selectedPaths - deletedSet,
                    focusedPath = if (p.focusedPath in deletedSet) "" else p.focusedPath
                )
            }
            updatePane(PaneSide.RIGHT) { p ->
                p.copy(
                    selectedPaths = p.selectedPaths - deletedSet,
                    focusedPath = if (p.focusedPath in deletedSet) "" else p.focusedPath
                )
            }
        }

        transferJob = viewModelScope.launch {
            try {
                val result = repo.deleteItems(
                    sources = files,
                    useTrash = useTrash,
                    onProgress = { update -> publishTransferUpdate(transferId, update) }
                )
                result.onSuccess { count ->
                    finishTransferSession(transferId)
                    cleanupDeletedSelection()
                    if (count >= files.size) {
                        clearSelection(PaneSide.LEFT)
                        clearSelection(PaneSide.RIGHT)
                    }
                    vibrateIfEnabled()
                    val failed = (files.size - count).coerceAtLeast(0)
                    val msg = when {
                        failed > 0 && count > 0 ->
                            if (useTrash) "$count item dipindah ke sampah ($failed gagal)"
                            else "$count item dihapus ($failed gagal)"
                        useTrash -> "$count item dipindah ke sampah"
                        else -> "$count item dihapus"
                    }
                    showMessage(msg)
                    refreshBothPanes(clearDirCache = true)
                }.onFailure { err ->
                    dismissTransfer()
                    cleanupDeletedSelection()
                    showMessage(err.message ?: "Gagal menghapus")
                    refreshBothPanes(clearDirCache = true)
                }
            } catch (_: CancellationException) {
                dismissTransfer()
                cleanupDeletedSelection()
                showMessage("Penghapusan dibatalkan")
                refreshBothPanes(clearDirCache = true)
            }
        }
    }

    fun restoreFromTrash(file: File) {
        val transferId = startTransferSession(
            operationLabel = "Memulihkan dari Sampah",
            destDir = repo.workspaceRoot,
            initialFileName = file.name,
            initialTotalFiles = 1
        ) ?: return
        transferJob = viewModelScope.launch {
            try {
                repo.restoreFromTrash(
                    trashItem = file,
                    onProgress = { update -> publishTransferUpdate(transferId, update) }
                ).onSuccess { restored ->
                    updateTransferDestinationName(
                        transferId,
                        restored.parentFile?.name?.ifBlank { "Ruang Kerja" } ?: "Ruang Kerja"
                    )
                    finishTransferSession(transferId)
                    vibrateIfEnabled()
                    showMessage("Dipulihkan: ${restored.name}")
                    refreshBothPanes(clearDirCache = true)
                }.onFailure { err ->
                    dismissTransfer()
                    showMessage(err.message ?: "Gagal memulihkan")
                }
            } catch (_: CancellationException) {
                dismissTransfer()
                showMessage("Pemulihan dibatalkan")
                refreshBothPanes(clearDirCache = true)
            }
        }
    }

    fun emptyTrash() {
        val transferId = startTransferSession(
            operationLabel = "Mengosongkan Sampah",
            destDir = repo.trashDir,
            initialFileName = "Keranjang sampah",
            initialTotalFiles = 1
        ) ?: return
        transferJob = viewModelScope.launch {
            try {
                repo.emptyTrash(
                    onProgress = { update -> publishTransferUpdate(transferId, update) }
                ).onSuccess { count ->
                    finishTransferSession(transferId)
                    vibrateIfEnabled()
                    showMessage("Keranjang sampah dikosongkan ($count item)")
                    refreshBothPanes(clearDirCache = true)
                }.onFailure { err ->
                    dismissTransfer()
                    showMessage(err.message ?: "Gagal mengosongkan sampah")
                }
            } catch (_: CancellationException) {
                dismissTransfer()
                showMessage("Pengosongan sampah dibatalkan")
                refreshBothPanes(clearDirCache = true)
            }
        }
    }

    fun createZip(sourcePaths: List<String>, destDirPath: String, archiveName: String) {
        val files = sourcePaths.distinct().map { File(it) }.filter { it.exists() }
        if (files.isEmpty()) {
            _uiState.update { it.copy(dialog = null) }
            showMessage("Tidak ada file atau folder yang dipilih untuk dibuat ZIP")
            return
        }
        val destDir = File(destDirPath)
        val displayArchive = archiveName.trim().ifBlank { "arsip.zip" }.let {
            if (it.lowercase(Locale.ROOT).endsWith(".zip")) it else "$it.zip"
        }
        val transferId = startTransferSession(
            operationLabel = "Membuat ZIP",
            destDir = destDir,
            initialFileName = displayArchive,
            initialTotalFiles = files.size
        ) ?: return

        transferJob = viewModelScope.launch {
            try {
                val result = repo.createZip(
                    sources = files,
                    destDir = destDir,
                    archiveName = displayArchive,
                    onProgress = { update -> publishTransferUpdate(transferId, update) }
                )
                result.onSuccess { zip ->
                    finishTransferSession(transferId)
                    clearSelection()
                    vibrateIfEnabled()
                    showMessage("ZIP dibuat: ${zip.name}")
                    refreshBothPanes(clearDirCache = true)
                }.onFailure { err ->
                    dismissTransfer()
                    showMessage(err.message ?: "Gagal membuat ZIP")
                }
            } catch (_: CancellationException) {
                dismissTransfer()
                showMessage("Pembuatan ZIP dibatalkan")
                refreshBothPanes(clearDirCache = true)
            }
        }
    }

    fun extractZipToOppositeOrCurrent(zipFile: File) {
        extractArchive(zipFile.absolutePath)
    }

    fun showProperties(file: File) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = "Menghitung ukuran & SHA-256 ${file.name}...",
                    dialog = null
                )
            }
            val props = repo.computeProperties(file)
            _uiState.update { it.copy(isBusy = false, busyMessage = null, dialog = XplorDialog.Properties(props)) }
        }
    }

    fun showInOppositePane(node: TreeNode, fromPane: PaneSide) {
        val other = if (fromPane == PaneSide.LEFT) PaneSide.RIGHT else PaneSide.LEFT
        val targetPath = if (node.isDirectory) node.path else (node.parentPath ?: repo.workspaceRoot.absolutePath)
        val ancestors = buildAncestorsSet(targetPath)
        updatePane(other) {
            it.copy(
                expandedPaths = it.expandedPaths + ancestors,
                focusedPath = targetPath
            )
        }
        _uiState.update { it.copy(dialog = null, activePane = other) }
        refreshBothPanes()
    }

    fun toggleFavorite(path: String) {
        val currentFavs = _uiState.value.settings.favorites
        val next = if (path in currentFavs) currentFavs - path else currentFavs + path
        updateSettings { it.copy(favorites = next) }
        _uiState.update { it.copy(dialog = null) }
        showMessage(if (path in next) "Ditambahkan ke favorit" else "Dihapus dari favorit")
    }

    fun shareFile(file: File) {
        _uiState.update { it.copy(dialog = null) }
        if (!file.exists() || !file.isFile) {
            showMessage("File tidak ditemukan")
            return
        }
        _externalLaunchEvents.tryEmit(ExternalFileLaunchRequest.LocalFile(filePath = file.absolutePath, isShare = true))
    }

    fun onSafFolderPicked(uri: Uri) {
        val ctx = getApplication<Application>().applicationContext
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ctx.contentResolver.takePersistableUriPermission(uri, flags)
        }
        val displayName = repo.openSafDocumentDisplayName(uri)
        val newMount = MountedSafFolder(treeUri = uri.toString(), displayName = displayName)
        val existing = _uiState.value.settings.mountedSafFolders
        if (existing.none { it.treeUri == newMount.treeUri }) {
            updateSettings { it.copy(mountedSafFolders = it.mountedSafFolders + newMount) }
            val mountId = "saf://${newMount.treeUri}"
            updatePane(_uiState.value.activePane) {
                it.copy(expandedPaths = it.expandedPaths + mountId, focusedPath = mountId)
            }
            showMessage("Folder ditambahkan: $displayName")
        }
    }

    fun removeSafMount(treeUri: String) {
        updateSettings { settings ->
            settings.copy(mountedSafFolders = settings.mountedSafFolders.filterNot { it.treeUri == treeUri })
        }
        _uiState.update { it.copy(dialog = null) }
        showMessage("Folder dilepas dari daftar")
    }

    fun openShowTogglesDialog() {
        _uiState.update { it.copy(dialog = XplorDialog.ShowToggles) }
    }

    fun openAboutDialog() {
        _uiState.update { it.copy(dialog = XplorDialog.About) }
    }

    fun openHelpDialog() {
        _uiState.update { it.copy(dialog = XplorDialog.Help) }
    }

    fun openKeyboardShortcutsDialog() {
        _uiState.update { it.copy(dialog = XplorDialog.KeyboardShortcuts) }
    }


    fun exportSettingsToUri(uri: Uri) {
        viewModelScope.launch {
            val ctx = getApplication<Application>().applicationContext
            val json = prefs.exportToJson(_uiState.value.settings)
            val result = runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("Tidak dapat menulis file pengaturan")
            }
            result.onSuccess {
                vibrateIfEnabled()
                showMessage("Pengaturan berhasil diekspor")
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal mengekspor pengaturan")
            }
        }
    }

    fun importSettingsFromUri(uri: Uri) {
        viewModelScope.launch {
            val ctx = getApplication<Application>().applicationContext
            val raw = runCatching {
                ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: error("Tidak dapat membaca file pengaturan")
            }
            raw.onSuccess { text ->
                val parsed = prefs.importFromJson(text, _uiState.value.settings)
                parsed.onSuccess { imported ->
                    prefs.saveSettings(imported)
                    _uiState.update { it.copy(settings = imported) }
                    vibrateIfEnabled()
                    showMessage("Pengaturan berhasil diimpor")
                    refreshBothPanes()
                }.onFailure {
                    showMessage("Format file pengaturan JSON tidak valid")
                }
            }.onFailure { err ->
                showMessage(err.message ?: "Gagal mengimpor pengaturan")
            }
        }
    }

    fun openRenameDialog(node: TreeNode) {
        _uiState.update { it.copy(dialog = XplorDialog.Rename(node.path, node.name)) }
    }

    fun openCreateFolderDialog(parentPath: String) {
        _uiState.update { it.copy(dialog = XplorDialog.CreateFolder(parentPath)) }
    }

    fun openCreateNewFileDialog(parentPath: String) {
        _uiState.update { it.copy(dialog = XplorDialog.CreateNewFile(parentPath)) }
    }

    fun openCreateZipDialog(file: File) = openCreateZipDialog(listOf(file))

    fun openCreateZipDialog(files: List<File>) {
        if (files.isEmpty()) return
        val first = files.first()
        val destDir = first.parentFile ?: repo.workspaceRoot
        val defaultName = if (files.size == 1) "${first.nameWithoutExtension}.zip" else "arsip.zip"
        _uiState.update {
            it.copy(
                dialog = XplorDialog.CreateZip(
                    sourcePaths = files.map { f -> f.absolutePath },
                    destDirPath = destDir.absolutePath,
                    defaultName = defaultName
                )
            )
        }
    }

    fun openCreateRarDialog(file: File) = openCreateRarDialog(listOf(file))

    fun openCreateRarDialog(files: List<File>) {
        if (files.isEmpty()) return
        val first = files.first()
        val destDir = first.parentFile ?: repo.workspaceRoot
        val defaultName = if (files.size == 1) "${first.nameWithoutExtension}.rar" else "arsip.rar"
        _uiState.update {
            it.copy(
                dialog = XplorDialog.CreateRar(
                    sourcePaths = files.map { f -> f.absolutePath },
                    destDirPath = destDir.absolutePath,
                    defaultName = defaultName
                )
            )
        }
    }

    fun openDeleteDialog(file: File) = openDeleteDialog(listOf(file))

    fun openDeleteDialog(files: List<File>) {
        val validPaths = files.map { it.absolutePath }.distinct()
        if (validPaths.isEmpty()) return
        _uiState.update {
            it.copy(
                dialog = XplorDialog.DeleteConfirm(
                    targetPaths = validPaths,
                    useTrash = _uiState.value.settings.useTrashBin
                )
            )
        }
    }

    fun openTailscaleDeleteDialog(tailscalePaths: List<String>) {
        val validPaths = tailscalePaths.filter { it.startsWith("tailscale://") }.distinct()
        if (validPaths.isEmpty()) return
        _uiState.update {
            it.copy(
                dialog = XplorDialog.DeleteConfirm(
                    targetPaths = validPaths,
                    useTrash = false
                )
            )
        }
    }

    fun dismissDialog() {
        _uiState.update { it.copy(dialog = null) }
    }

    fun navigateToScreen(screen: XplorScreen) {
        _uiState.update { it.copy(screen = screen, dialog = null) }
    }

    fun navigateBackToExplorer() {
        _uiState.update { it.copy(screen = XplorScreen.Explorer, dialog = null) }
        refreshBothPanes(clearDirCache = false)
    }


    fun openSearch(rootPath: String) {
        _uiState.update {
            it.copy(
                dialog = null,
                screen = XplorScreen.Search(rootPath),
                searchState = SearchUiState(rootPath = rootPath)
            )
        }
    }

    fun updateSearchQuery(query: String) {
        val rootPath = _uiState.value.searchState.rootPath
        _uiState.update { it.copy(searchState = it.searchState.copy(query = query, isSearching = query.isNotBlank())) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(searchState = it.searchState.copy(isSearching = false, results = emptyList())) }
            return
        }
        searchJob = viewModelScope.launch {
            val results = repo.searchRecursive(
                rootDir = File(rootPath),
                query = query,
                showHidden = _uiState.value.settings.showHiddenFiles
            )
            _uiState.update {
                it.copy(searchState = it.searchState.copy(isSearching = false, results = results))
            }
        }
    }

    fun jumpToPathInActivePane(path: String) {
        val target = File(path)
        if (!target.exists()) {
            showMessage("Jalur tidak lagi tersedia")
            return
        }
        val dirPath = if (target.isDirectory) target.absolutePath else (target.parent ?: repo.workspaceRoot.absolutePath)
        val ancestors = buildAncestorsSet(dirPath)
        updatePane(_uiState.value.activePane) {
            it.copy(
                expandedPaths = it.expandedPaths + ancestors,
                focusedPath = target.absolutePath,
                pendingScrollToPath = target.absolutePath
            )
        }
        _uiState.update { it.copy(screen = XplorScreen.Explorer) }
        scheduleNavPersist(visitedDirPath = dirPath)
        refreshBothPanes()
    }

    fun clearHistory() {
        updateSettings { it.copy(historyPaths = emptyList()) }
    }

    fun updateSettings(transform: (XplorSettings) -> XplorSettings) {
        val current = _uiState.value.settings
        val updated = transform(current)
        if (current == updated) return
        val needsTreeRebuild = treeAffectingSettingsChanged(current, updated)
        _uiState.update { it.copy(settings = updated) }
        viewModelScope.launch {
            prefs.updateSettings(transform, current)
        }
        if (needsTreeRebuild) {
            refreshBothPanes(clearDirCache = false)
        }
    }

    fun toggleToolbarAction(actionId: ToolbarActionId) {
        updateSettings { s ->
            val current = s.enabledToolbarActions.toMutableList()
            if (actionId in current) {
                if (current.size > 3) current.remove(actionId)
            } else {
                current.add(actionId)
            }
            val ordered = ToolbarActionId.entries.filter { it in current }
            s.copy(enabledToolbarActions = ordered)
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun showToastMessage(msg: String) {
        showMessage(msg)
    }

    private fun showMessage(msg: String) {
        _uiState.update { it.copy(snackbarMessage = msg) }
    }

    fun persistNavigationNow(
        leftScrollIndex: Int? = null,
        leftScrollOffset: Int? = null,
        rightScrollIndex: Int? = null,
        rightScrollOffset: Int? = null
    ) {
        if (leftScrollIndex != null && leftScrollOffset != null) {
            updatePane(PaneSide.LEFT) {
                it.copy(
                    scrollIndex = leftScrollIndex.coerceAtLeast(0),
                    scrollOffset = leftScrollOffset.coerceAtLeast(0)
                )
            }
        }
        if (rightScrollIndex != null && rightScrollOffset != null) {
            updatePane(PaneSide.RIGHT) {
                it.copy(
                    scrollIndex = rightScrollIndex.coerceAtLeast(0),
                    scrollOffset = rightScrollOffset.coerceAtLeast(0)
                )
            }
        }
        navPersistJob?.cancel()
        navPersistJob = viewModelScope.launch {
            persistNavigationSnapshot(visitedDirPath = null)
        }
    }

    private fun scheduleNavPersist(visitedDirPath: String? = null) {
        navPersistJob?.cancel()
        navPersistJob = viewModelScope.launch {
            delay(350L)
            persistNavigationSnapshot(visitedDirPath)
        }
    }

    private suspend fun persistNavigationSnapshot(visitedDirPath: String?) {
        val state = _uiState.value
        val currentSettings = state.settings
        val nextHistory = if (!visitedDirPath.isNullOrBlank()) {
            (listOf(visitedDirPath) + currentSettings.historyPaths.filterNot { it == visitedDirPath }).take(30)
        } else {
            currentSettings.historyPaths
        }
        val remember = currentSettings.rememberLastPath
        val nextLeft = if (remember) state.leftPane.focusedPath else currentSettings.lastLeftPath
        val nextRight = if (remember) state.rightPane.focusedPath else currentSettings.lastRightPath
        val nextActivePane = if (remember) state.activePane else currentSettings.lastActivePane
        val nextLeftExpanded = if (remember) state.leftPane.expandedPaths else currentSettings.lastLeftExpandedPaths
        val nextRightExpanded = if (remember) state.rightPane.expandedPaths else currentSettings.lastRightExpandedPaths
        val nextLeftIdx = if (remember) state.leftPane.scrollIndex else currentSettings.lastLeftScrollIndex
        val nextLeftOff = if (remember) state.leftPane.scrollOffset else currentSettings.lastLeftScrollOffset
        val nextRightIdx = if (remember) state.rightPane.scrollIndex else currentSettings.lastRightScrollIndex
        val nextRightOff = if (remember) state.rightPane.scrollOffset else currentSettings.lastRightScrollOffset

        if (nextHistory != currentSettings.historyPaths ||
            nextLeft != currentSettings.lastLeftPath ||
            nextRight != currentSettings.lastRightPath ||
            nextActivePane != currentSettings.lastActivePane ||
            nextLeftExpanded != currentSettings.lastLeftExpandedPaths ||
            nextRightExpanded != currentSettings.lastRightExpandedPaths ||
            nextLeftIdx != currentSettings.lastLeftScrollIndex ||
            nextLeftOff != currentSettings.lastLeftScrollOffset ||
            nextRightIdx != currentSettings.lastRightScrollIndex ||
            nextRightOff != currentSettings.lastRightScrollOffset
        ) {
            prefs.updateSettings(
                {
                    it.copy(
                        historyPaths = nextHistory,
                        lastLeftPath = nextLeft,
                        lastRightPath = nextRight,
                        lastActivePane = nextActivePane,
                        lastLeftExpandedPaths = nextLeftExpanded,
                        lastRightExpandedPaths = nextRightExpanded,
                        lastLeftScrollIndex = nextLeftIdx,
                        lastLeftScrollOffset = nextLeftOff,
                        lastRightScrollIndex = nextRightIdx,
                        lastRightScrollOffset = nextRightOff
                    )
                },
                currentSettings
            )
        }
    }

    private fun updatePane(side: PaneSide, transform: (PaneState) -> PaneState) {
        _uiState.update { cur ->
            when (side) {
                PaneSide.LEFT -> cur.copy(leftPane = transform(cur.leftPane))
                PaneSide.RIGHT -> cur.copy(rightPane = transform(cur.rightPane))
            }
        }
    }

    private fun vibrateIfEnabled() {
        if (!_uiState.value.settings.vibrateOnComplete) return
        val ctx = getApplication<Application>().applicationContext
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(25L, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val vibrator = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(
                        VibrationEffect.createOneShot(25L, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(25L)
                }
            }
        }
    }

    // ========================== TAILSCALE DRIVE DIRECT MANAGEMENT (DELEGATED) ==========================

    fun openTailscaleManager(editProfileId: String? = null) =
        tailscaleCoordinator.openTailscaleManager(editProfileId)

    fun openTailscaleWebApp(profileId: String, explicitUrl: String? = null) =
        tailscaleCoordinator.openTailscaleWebApp(profileId, explicitUrl)

    fun openTailscaleDriveInExplorer(profileId: String) =
        tailscaleCoordinator.openTailscaleDriveInExplorer(profileId)

    fun deleteTailscaleProfile(profileId: String) =
        tailscaleCoordinator.deleteTailscaleProfile(profileId)

    fun refreshTailscaleNode(profileId: String, remotePath: String = "/") =
        tailscaleCoordinator.refreshTailscaleNode(profileId, remotePath)

    private fun refreshTailscaleProfileInPanes(profileId: String) =
        tailscaleCoordinator.refreshTailscaleProfileInPanes(profileId)

    private fun findTailscaleNodeByPath(path: String): TreeNode? =
        tailscaleCoordinator.findTailscaleNodeByPath(path)

    private fun resolveTailscaleTargetDir(focusedPath: String, paneNodes: List<TreeNode>): String? =
        tailscaleCoordinator.resolveTailscaleTargetDir(focusedPath, paneNodes)

    private fun resolveSelectedTailscaleNodes(): List<TreeNode> =
        tailscaleCoordinator.resolveSelectedTailscaleNodes()

    fun openTailscaleFileNode(node: TreeNode) =
        tailscaleCoordinator.openTailscaleFileNode(node)

    fun copyTailscaleNodesToPane(
        nodes: List<TreeNode>,
        targetPane: PaneSide,
        deleteSourceAfter: Boolean = false
    ) = tailscaleCoordinator.copyTailscaleNodesToPane(nodes, targetPane, deleteSourceAfter)

    fun uploadLocalFilesToTailscale(
        sources: List<File>,
        tailscaleDestPath: String,
        targetPane: PaneSide,
        deleteSourceAfter: Boolean = false,
        clearClip: Boolean = false
    ) = tailscaleCoordinator.uploadLocalFilesToTailscale(
        sources = sources,
        tailscaleDestPath = tailscaleDestPath,
        targetPane = targetPane,
        deleteSourceAfter = deleteSourceAfter,
        clearClip = clearClip
    )

    private fun deleteTailscalePaths(tailscalePaths: List<String>) =
        tailscaleCoordinator.deleteTailscalePaths(tailscalePaths)
}
