package com.example.ui.delegates

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.ArchiveEngine
import com.example.data.ArchiveEntryInfo
import com.example.data.LocalFileRepository
import com.example.data.PaneSide
import com.example.data.TransferProgressUpdate
import com.example.data.TreeNode
import com.example.data.XplorSettings
import com.example.ui.PaneState
import com.example.ui.XplorDialog
import com.example.ui.XplorScreen
import com.example.ui.XplorUiState
import com.example.ui.i18n.XplorStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Single-responsibility coordinator for inline archive tree expansion, archive browsing,
 * password-protected archive prompts, entry staging, RAR creation, and archive extraction.
 */
class ArchiveExplorerCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<XplorUiState>,
    private val repo: LocalFileRepository,
    private val getTreeGen: (PaneSide) -> Long,
    private val updatePane: (PaneSide, (PaneState) -> PaneState) -> Unit,
    private val refreshPane: (PaneSide) -> Unit,
    private val refreshBothPanes: (Boolean) -> Unit,
    private val scheduleNavPersist: () -> Unit,
    private val resolveTargetDirectory: (PaneSide) -> File?,
    private val clearSelection: (PaneSide) -> Unit,
    private val openFile: (File) -> Unit,
    private val startTransferSession: (String, File, String, Int) -> Long?,
    private val setTransferJob: (Job?) -> Unit,
    private val publishTransferUpdate: (Long, TransferProgressUpdate) -> Unit,
    private val updateTransferDestinationName: (Long, String) -> Unit,
    private val finishTransferSession: (Long) -> Unit,
    private val dismissTransfer: () -> Unit,
    private val onVibrate: () -> Unit,
    private val onShowMessage: (String) -> Unit
) {

    fun toggleInlineArchiveNode(node: TreeNode, pane: PaneSide, explicitPassword: String? = null) {
        val expandKey = node.id
        val archiveFile = File(node.path)
        if (!archiveFile.exists() || !archiveFile.isFile) {
            onShowMessage("File arsip tidak ditemukan")
            return
        }
        val paneState = uiState.value.paneState(pane)
        val wasExpanded = expandKey in paneState.expandedPaths

        if (wasExpanded && explicitPassword == null) {
            val childPrefix = "archive://${node.path}::"
            updatePane(pane) { cur ->
                val nextExpanded = cur.expandedPaths.filterNot { it == expandKey || it.startsWith(childPrefix) }.toSet()
                val nextSelected = cur.selectedPaths.filterNot { it.startsWith(childPrefix) }.toSet()
                val idx = cur.nodes.indexOfFirst { it.id == expandKey }
                if (idx < 0) {
                    cur.copy(expandedPaths = nextExpanded, selectedPaths = nextSelected, focusedPath = node.path)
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
                        selectedPaths = nextSelected,
                        focusedPath = node.path
                    )
                }
            }
            scheduleNavPersist()
            return
        }

        val pwd = explicitPassword ?: repo.getArchivePassword(node.path)
        if (explicitPassword != null) {
            repo.setArchivePassword(node.path, explicitPassword)
        }
        val cacheDir = appContext.cacheDir
        val genSnapshot = getTreeGen(pane)
        val expandedSnapshot = paneState.expandedPaths + expandKey
        val filterSnapshot = paneState.filterQuery
        val settingsSnapshot = uiState.value.settings
        val stringsSnapshot = uiState.value.strings

        val cachedListing = ArchiveEngine.peekCachedListing(archiveFile, pwd)
        if (cachedListing != null) {
            spliceExpandedArchive(
                node = node,
                pane = pane,
                expandKey = expandKey,
                genSnapshot = genSnapshot,
                expandedSnapshot = expandedSnapshot,
                settingsSnapshot = settingsSnapshot,
                stringsSnapshot = stringsSnapshot,
                filterSnapshot = filterSnapshot
            )
            return
        }

        val useLiveProgress = !ArchiveEngine.isFastIndexReady(archiveFile, pwd, cacheDir) &&
            ArchiveEngine.isLargeSequentialArchive(archiveFile)

        if (useLiveProgress) {
            val transferId = startTransferSession(
                "Memindai arsip ${archiveFile.extension.uppercase(Locale.ROOT)}",
                archiveFile.parentFile ?: repo.workspaceRoot,
                archiveFile.name,
                1
            ) ?: return

            setTransferJob(
                scope.launch {
                    try {
                        uiState.update { it.copy(dialog = null) }
                        val res = ArchiveEngine.inspectArchive(
                            file = archiveFile,
                            password = pwd,
                            cacheBaseDir = cacheDir,
                            onScanProgress = { update -> publishTransferUpdate(transferId, update) }
                        )
                        dismissTransfer()
                        res.onSuccess {
                            spliceExpandedArchive(
                                node = node,
                                pane = pane,
                                expandKey = expandKey,
                                genSnapshot = genSnapshot,
                                expandedSnapshot = expandedSnapshot,
                                settingsSnapshot = settingsSnapshot,
                                stringsSnapshot = stringsSnapshot,
                                filterSnapshot = filterSnapshot
                            )
                        }.onFailure { err ->
                            handleArchiveOpenError(archiveFile, pwd, err, expandInlineInPane = pane)
                        }
                    } catch (_: CancellationException) {
                        dismissTransfer()
                        onShowMessage("Pemindaian arsip dibatalkan")
                    }
                }
            )
            return
        }

        scope.launch {
            uiState.update { it.copy(dialog = null) }
            val res = ArchiveEngine.inspectArchive(
                file = archiveFile,
                password = pwd,
                cacheBaseDir = cacheDir
            )
            res.onSuccess {
                spliceExpandedArchive(
                    node = node,
                    pane = pane,
                    expandKey = expandKey,
                    genSnapshot = genSnapshot,
                    expandedSnapshot = expandedSnapshot,
                    settingsSnapshot = settingsSnapshot,
                    stringsSnapshot = stringsSnapshot,
                    filterSnapshot = filterSnapshot
                )
            }.onFailure { err ->
                handleArchiveOpenError(archiveFile, pwd, err, expandInlineInPane = pane)
            }
        }
    }

    private fun spliceExpandedArchive(
        node: TreeNode,
        pane: PaneSide,
        expandKey: String,
        genSnapshot: Long,
        expandedSnapshot: Set<String>,
        settingsSnapshot: XplorSettings,
        stringsSnapshot: XplorStrings,
        filterSnapshot: String
    ) {
        updatePane(pane) { cur ->
            val idx = cur.nodes.indexOfFirst { it.id == expandKey }
            val updatedNodes = if (idx >= 0) {
                cur.nodes.toMutableList().apply {
                    this[idx] = this[idx].copy(isExpanded = true)
                }
            } else cur.nodes
            cur.copy(
                nodes = updatedNodes,
                expandedPaths = cur.expandedPaths + expandKey,
                focusedPath = node.path
            )
        }
        scheduleNavPersist()

        scope.launch {
            val children = repo.buildChildrenForNode(
                node = node,
                expandedPaths = expandedSnapshot,
                settings = settingsSnapshot,
                strings = stringsSnapshot,
                filterQuery = filterSnapshot
            )
            if (getTreeGen(pane) != genSnapshot) return@launch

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
                for (child in children) {
                    if (child.depth == directDepth) {
                        if (child.isDirectory) directDirs++ else directFiles++
                    }
                }
                val updatedParent = if (filterSnapshot.isBlank()) {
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

    fun submitArchivePassword(dialog: XplorDialog.ArchivePasswordPrompt, password: String) {
        repo.setArchivePassword(dialog.filePath, password)
        val inlinePane = dialog.expandInlineInPane
        if (inlinePane != null) {
            val paneNodes = uiState.value.paneState(inlinePane).nodes
            val archiveNode = paneNodes.firstOrNull { it.path == dialog.filePath && it.isArchiveRoot }
            if (archiveNode != null) {
                toggleInlineArchiveNode(archiveNode, inlinePane, explicitPassword = password)
                return
            }
        }
        openArchiveBrowser(File(dialog.filePath), password = password)
    }

    fun extractInlineArchiveNode(node: TreeNode, toOppositePane: Boolean) {
        val archivePath = node.archiveFilePath ?: return
        val relPath = node.archiveEntryPath ?: return
        uiState.update { it.copy(dialog = null) }
        extractInlineArchivePaths(
            archivePath = archivePath,
            relPaths = setOf(relPath),
            toOppositePane = toOppositePane
        )
    }

    fun extractInlineArchivePaths(
        archivePath: String,
        relPaths: Set<String>,
        toOppositePane: Boolean
    ) {
        val archiveFile = File(archivePath)
        val pwd = repo.getArchivePassword(archivePath)
        val listing = ArchiveEngine.peekCachedListing(archiveFile, pwd)
        val entryNames = if (listing != null) {
            ArchiveEngine.expandSelectionToEntryNames(listing, relPaths)
        } else {
            relPaths
        }
        if (entryNames.isEmpty()) {
            onShowMessage("Tidak ada isi arsip yang dapat diekstrak")
            return
        }
        extractArchive(
            archivePath = archivePath,
            selectedEntryNames = entryNames,
            toOppositePane = toOppositePane,
            password = pwd
        )
    }

    fun openFileAsZip(filePath: String) {
        openArchiveBrowser(File(filePath))
    }

    fun openArchiveBrowser(file: File, password: String? = null) {
        val cacheDir = appContext.cacheDir
        val useLiveProgress = !ArchiveEngine.isFastIndexReady(file, password, cacheDir) &&
            ArchiveEngine.isLargeSequentialArchive(file)

        if (useLiveProgress) {
            val transferId = startTransferSession(
                "Memindai arsip ${file.extension.uppercase(Locale.ROOT)}",
                file.parentFile ?: repo.workspaceRoot,
                file.name,
                1
            ) ?: return

            setTransferJob(
                scope.launch {
                    try {
                        uiState.update { it.copy(dialog = null) }
                        val res = ArchiveEngine.inspectArchive(
                            file = file,
                            password = password,
                            cacheBaseDir = cacheDir,
                            onScanProgress = { update -> publishTransferUpdate(transferId, update) }
                        )
                        dismissTransfer()
                        res.onSuccess { listing ->
                            uiState.update {
                                it.copy(screen = XplorScreen.ArchiveBrowser(file.absolutePath, file.name, listing, password))
                            }
                        }.onFailure { err ->
                            handleArchiveOpenError(file, password, err)
                        }
                    } catch (_: CancellationException) {
                        dismissTransfer()
                        onShowMessage("Pemindaian arsip dibatalkan")
                    }
                }
            )
            return
        }

        scope.launch {
            uiState.update { it.copy(isBusy = true, busyMessage = "Membuka arsip ${file.name}...", dialog = null) }
            val res = ArchiveEngine.inspectArchive(
                file = file,
                password = password,
                cacheBaseDir = cacheDir
            )
            uiState.update { it.copy(isBusy = false, busyMessage = null) }
            res.onSuccess { listing ->
                uiState.update {
                    it.copy(screen = XplorScreen.ArchiveBrowser(file.absolutePath, file.name, listing, password))
                }
            }.onFailure { err ->
                handleArchiveOpenError(file, password, err)
            }
        }
    }

    private fun handleArchiveOpenError(
        file: File,
        password: String?,
        err: Throwable,
        expandInlineInPane: PaneSide? = null
    ) {
        val msg = err.message.orEmpty()
        val needsPassword = err.javaClass.simpleName.contains("Password", ignoreCase = true) ||
            msg.contains("password", ignoreCase = true) ||
            msg.contains("sandi", ignoreCase = true) ||
            msg.contains("encrypted", ignoreCase = true) ||
            msg.contains("enkripsi", ignoreCase = true)
        if (needsPassword) {
            uiState.update {
                it.copy(
                    dialog = XplorDialog.ArchivePasswordPrompt(
                        filePath = file.absolutePath,
                        fileName = file.name,
                        errorMessage = if (!password.isNullOrEmpty()) "Kata sandi salah, coba lagi" else null,
                        expandInlineInPane = expandInlineInPane
                    )
                )
            }
        } else {
            onShowMessage(msg.ifBlank { "Gagal membaca arsip" })
        }
    }

    fun openArchiveEntry(archivePath: String, entry: ArchiveEntryInfo, password: String? = null) {
        val archiveFile = File(archivePath)
        val transferId = startTransferSession(
            "Membuka isi arsip",
            archiveFile.parentFile ?: repo.workspaceRoot,
            entry.name,
            1
        ) ?: return
        setTransferJob(
            scope.launch {
                try {
                    val cacheDir = appContext.cacheDir
                    val res = ArchiveEngine.stageSingleEntryToCache(
                        archiveFile = archiveFile,
                        entryInfo = entry,
                        cacheBaseDir = cacheDir,
                        password = password,
                        onProgress = { update -> publishTransferUpdate(transferId, update) }
                    )
                    dismissTransfer()
                    res.onSuccess { stagedFile ->
                        openFile(stagedFile)
                    }.onFailure { err ->
                        val msg = err.message.orEmpty()
                        val needsPwd = msg.contains("password", ignoreCase = true) ||
                            msg.contains("sandi", ignoreCase = true) ||
                            msg.contains("encrypted", ignoreCase = true) ||
                            msg.contains("enkripsi", ignoreCase = true)
                        if (needsPwd) {
                            uiState.update {
                                it.copy(
                                    dialog = XplorDialog.ArchivePasswordPrompt(
                                        filePath = archiveFile.absolutePath,
                                        fileName = archiveFile.name,
                                        errorMessage = if (!password.isNullOrEmpty()) "Kata sandi salah untuk membuka file ini" else "Arsip terenkripsi — masukkan kata sandi"
                                    )
                                )
                            }
                        } else {
                            onShowMessage(msg.ifBlank { "Gagal membuka isi arsip" })
                        }
                    }
                } catch (_: CancellationException) {
                    dismissTransfer()
                    onShowMessage("Pembukaan isi arsip dibatalkan")
                }
            }
        )
    }

    fun createRar(sourcePaths: List<String>, destDirPath: String, archiveName: String) {
        val files = sourcePaths.distinct().map { File(it) }.filter { it.exists() }
        if (files.isEmpty()) {
            uiState.update { it.copy(dialog = null) }
            onShowMessage("Tidak ada file atau folder yang dipilih untuk dibuat RAR")
            return
        }
        val destDir = File(destDirPath)
        val displayArchive = archiveName.trim().ifBlank { "arsip.rar" }.let {
            if (it.lowercase(Locale.ROOT).endsWith(".rar")) it else "$it.rar"
        }
        val transferId = startTransferSession(
            "Membuat RAR",
            destDir,
            displayArchive,
            files.size
        ) ?: return

        setTransferJob(
            scope.launch {
                try {
                    val res = ArchiveEngine.createRarArchive(
                        sources = files,
                        destDir = destDir,
                        archiveName = displayArchive,
                        onProgress = { update -> publishTransferUpdate(transferId, update) }
                    )
                    res.onSuccess { rar ->
                        finishTransferSession(transferId)
                        clearSelection(uiState.value.activePane)
                        onVibrate()
                        onShowMessage("RAR dibuat: ${rar.name}")
                        refreshBothPanes(true)
                    }.onFailure { err ->
                        dismissTransfer()
                        onShowMessage(err.message ?: "Gagal membuat RAR")
                    }
                } catch (_: CancellationException) {
                    dismissTransfer()
                    onShowMessage("Pembuatan RAR dibatalkan")
                    refreshBothPanes(true)
                }
            }
        )
    }

    fun extractArchive(
        archivePath: String,
        selectedEntryNames: Set<String>? = null,
        toOppositePane: Boolean = false,
        password: String? = null
    ) {
        val archiveFile = File(archivePath)
        val targetDir = if (toOppositePane) {
            resolveTargetDirectory(uiState.value.oppositePane) ?: archiveFile.parentFile ?: repo.workspaceRoot
        } else {
            archiveFile.parentFile ?: repo.workspaceRoot
        }
        val isSelective = !selectedEntryNames.isNullOrEmpty()
        val opLabel = if (isSelective) "Mengekstrak (${selectedEntryNames!!.size} dipilih)" else "Mengekstrak arsip"
        val transferId = startTransferSession(
            opLabel,
            targetDir,
            archiveFile.name,
            selectedEntryNames?.size ?: 1
        ) ?: return

        setTransferJob(
            scope.launch {
                try {
                    val cacheDir = appContext.cacheDir
                    val res = ArchiveEngine.extractArchive(
                        archiveFile = archiveFile,
                        targetParentDir = targetDir,
                        selectedEntryNames = selectedEntryNames,
                        extractIntoSubfolder = !isSelective,
                        password = password,
                        cacheBaseDir = cacheDir,
                        onProgress = { update -> publishTransferUpdate(transferId, update) }
                    )
                    res.onSuccess { outDir ->
                        updateTransferDestinationName(transferId, outDir.name.ifBlank { targetDir.name })
                        finishTransferSession(transferId)
                        onVibrate()
                        val msg = if (isSelective) {
                            "${selectedEntryNames!!.size} item diekstrak ke: ${outDir.name}"
                        } else {
                            "Diekstrak ke: ${outDir.name}"
                        }
                        onShowMessage(msg)
                        refreshBothPanes(false)
                    }.onFailure { err ->
                        dismissTransfer()
                        val msg = err.message.orEmpty()
                        val needsPwd = msg.contains("password", ignoreCase = true) ||
                            msg.contains("sandi", ignoreCase = true) ||
                            msg.contains("encrypted", ignoreCase = true) ||
                            msg.contains("enkripsi", ignoreCase = true)
                        if (needsPwd) {
                            uiState.update {
                                it.copy(
                                    dialog = XplorDialog.ArchivePasswordPrompt(
                                        filePath = archiveFile.absolutePath,
                                        fileName = archiveFile.name,
                                        errorMessage = if (!password.isNullOrEmpty()) "Kata sandi salah, coba lagi" else "Arsip dilindungi kata sandi"
                                    )
                                )
                            }
                        } else {
                            onShowMessage(msg.ifBlank { "Gagal mengekstrak arsip" })
                        }
                    }
                } catch (_: CancellationException) {
                    dismissTransfer()
                    onShowMessage("Proses ekstrak dibatalkan")
                    refreshBothPanes(false)
                }
            }
        )
    }

    private suspend fun refreshOpenArchiveBrowserIfMatching(archiveFile: File, password: String?) {
        val currentScreen = uiState.value.screen as? XplorScreen.ArchiveBrowser ?: return
        if (currentScreen.filePath != archiveFile.absolutePath) return
        val effectivePwd = password ?: currentScreen.password
        val fresh = ArchiveEngine.peekCachedListing(archiveFile, effectivePwd)
            ?: ArchiveEngine.inspectArchive(
                file = archiveFile,
                password = effectivePwd,
                cacheBaseDir = appContext.cacheDir
            ).getOrNull()
            ?: return
        uiState.update { cur ->
            val active = cur.screen as? XplorScreen.ArchiveBrowser
            if (active != null && active.filePath == archiveFile.absolutePath) {
                cur.copy(screen = active.copy(listing = fresh))
            } else {
                cur
            }
        }
    }

    private fun refreshArchiveModifiedState(
        archiveFile: File,
        extraDirsToInvalidate: Collection<String?> = emptyList()
    ) {
        repo.invalidateDirCache(archiveFile.parent)
        extraDirsToInvalidate.forEach { dir ->
            if (!dir.isNullOrBlank()) repo.invalidateDirCache(dir)
        }
        refreshBothPanes(false)
    }

    fun deleteArchiveEntries(
        archivePath: String,
        relPaths: Set<String>,
        password: String? = null
    ) {
        val archiveFile = File(archivePath)
        val pwd = password ?: repo.getArchivePassword(archivePath)
        val cleanRels = relPaths.map { it.trim('/') }.filter { it.isNotEmpty() }.toSet()
        if (cleanRels.isEmpty()) {
            uiState.update { it.copy(dialog = null) }
            onShowMessage("Pilih item di dalam ZIP yang akan dihapus")
            return
        }
        val transferId = startTransferSession(
            "Menghapus dari ZIP",
            archiveFile,
            cleanRels.first().substringAfterLast('/'),
            cleanRels.size
        ) ?: return

        setTransferJob(
            scope.launch {
                try {
                    val res = ArchiveEngine.deleteEntriesFromZip(
                        archiveFile = archiveFile,
                        targetRelPaths = cleanRels,
                        password = pwd,
                        onProgress = { update -> publishTransferUpdate(transferId, update) }
                    )
                    res.onSuccess { removedCount ->
                        finishTransferSession(transferId)
                        fun isRemovedVirtualPath(p: String): Boolean {
                            val parsed = repo.parseArchiveVirtualPath(p) ?: return false
                            if (parsed.first != archivePath) return false
                            val norm = parsed.second.trim('/')
                            return cleanRels.any { target -> norm == target || norm.startsWith("$target/") }
                        }
                        listOf(PaneSide.LEFT, PaneSide.RIGHT).forEach { side ->
                            updatePane(side) { cur ->
                                cur.copy(
                                    selectedPaths = cur.selectedPaths.filterNot(::isRemovedVirtualPath).toSet(),
                                    expandedPaths = cur.expandedPaths.filterNot(::isRemovedVirtualPath).toSet(),
                                    focusedPath = if (isRemovedVirtualPath(cur.focusedPath)) archivePath else cur.focusedPath
                                )
                            }
                        }
                        refreshOpenArchiveBrowserIfMatching(archiveFile, pwd)
                        onVibrate()
                        onShowMessage("$removedCount item dihapus dari ${archiveFile.name}")
                        refreshArchiveModifiedState(archiveFile)
                    }.onFailure { err ->
                        dismissTransfer()
                        onShowMessage(err.message ?: "Gagal menghapus isi ZIP")
                    }
                } catch (_: CancellationException) {
                    dismissTransfer()
                    onShowMessage("Penghapusan isi ZIP dibatalkan")
                    refreshArchiveModifiedState(archiveFile)
                }
            }
        )
    }

    fun addLocalFilesToZip(
        archivePath: String,
        targetSubDir: String,
        sources: List<File>,
        deleteSourceAfter: Boolean = false,
        clearClip: Boolean = false,
        password: String? = null
    ) {
        val archiveFile = File(archivePath)
        val pwd = password ?: repo.getArchivePassword(archivePath)
        val validSources = sources.filter { it.exists() }
        if (validSources.isEmpty()) {
            uiState.update { it.copy(dialog = null) }
            onShowMessage("Pilih file atau folder yang akan ditambahkan ke ZIP")
            return
        }
        val opLabel = if (deleteSourceAfter) "Memindahkan ke ZIP" else "Menambahkan ke ZIP"
        val transferId = startTransferSession(
            opLabel,
            archiveFile,
            validSources.first().name,
            validSources.size
        ) ?: return

        setTransferJob(
            scope.launch {
                try {
                    val res = ArchiveEngine.addFilesToZip(
                        archiveFile = archiveFile,
                        sources = validSources,
                        targetSubDir = targetSubDir,
                        password = pwd,
                        onProgress = { update -> publishTransferUpdate(transferId, update) }
                    )
                    if (clearClip) {
                        uiState.update { it.copy(clipboard = null) }
                    }
                    res.onSuccess { addedCount ->
                        val deletedParents = if (deleteSourceAfter) {
                            repo.deleteItems(validSources, useTrash = false)
                            validSources.mapNotNull { it.parent }.distinct()
                        } else emptyList()
                        finishTransferSession(transferId)
                        clearSelection(PaneSide.LEFT)
                        clearSelection(PaneSide.RIGHT)
                        refreshOpenArchiveBrowserIfMatching(archiveFile, pwd)
                        onVibrate()
                        val verb = if (deleteSourceAfter) "dipindahkan ke" else "ditambahkan ke"
                        onShowMessage("$addedCount item $verb ${archiveFile.name}")
                        refreshArchiveModifiedState(archiveFile, deletedParents)
                    }.onFailure { err ->
                        dismissTransfer()
                        onShowMessage(err.message ?: "Gagal menambahkan file ke ZIP")
                    }
                } catch (_: CancellationException) {
                    dismissTransfer()
                    onShowMessage("Penambahan ke ZIP dibatalkan")
                    refreshArchiveModifiedState(archiveFile)
                }
            }
        )
    }

    fun importUrisIntoZip(
        archivePath: String,
        targetSubDir: String,
        uris: List<Uri>,
        password: String? = null
    ) {
        if (uris.isEmpty()) return
        val archiveFile = File(archivePath)
        val pwd = password ?: repo.getArchivePassword(archivePath)
        val transferId = startTransferSession(
            "Menambahkan ke ZIP",
            archiveFile,
            archiveFile.name,
            uris.size
        ) ?: return

        setTransferJob(
            scope.launch {
                val stagingDir = File(appContext.cacheDir, "zip_add_${System.currentTimeMillis()}")
                try {
                    val stagedFiles = withContext(Dispatchers.IO) {
                        stagingDir.mkdirs()
                        val out = mutableListOf<File>()
                        uris.forEachIndexed { idx, uri ->
                            val displayName = resolveUriFileName(uri) ?: "file_${idx + 1}"
                            val safeName = displayName.replace(Regex("[/\\\\:*?\"<>|\\u0000]"), "_").ifBlank { "file_${idx + 1}" }
                            publishTransferUpdate(
                                transferId,
                                TransferProgressUpdate(
                                    currentFileName = "Menyiapkan $safeName...",
                                    completedFiles = idx,
                                    totalFiles = uris.size,
                                    bytesTransferred = 0L,
                                    totalBytes = 0L,
                                    speedBytesPerSec = 0L,
                                    elapsedMs = 0L,
                                    etaMs = -1L
                                )
                            )
                            var dest = File(stagingDir, safeName)
                            if (dest.exists()) {
                                val base = safeName.substringBeforeLast('.', safeName)
                                val ext = safeName.substringAfterLast('.', "")
                                var n = 1
                                while (dest.exists()) {
                                    val candidate = if (ext.isNotEmpty() && base != safeName) "$base ($n).$ext" else "$safeName ($n)"
                                    dest = File(stagingDir, candidate)
                                    n++
                                }
                            }
                            appContext.contentResolver.openInputStream(uri)?.use { input ->
                                FileOutputStream(dest).use { output ->
                                    input.copyTo(output, bufferSize = 64 * 1024)
                                }
                            }
                            if (dest.exists() && dest.isFile) out.add(dest)
                        }
                        out
                    }
                    if (stagedFiles.isEmpty()) {
                        dismissTransfer()
                        onShowMessage("Gagal membaca file yang dipilih")
                        return@launch
                    }
                    val res = ArchiveEngine.addFilesToZip(
                        archiveFile = archiveFile,
                        sources = stagedFiles,
                        targetSubDir = targetSubDir,
                        password = pwd,
                        onProgress = { update -> publishTransferUpdate(transferId, update) }
                    )
                    res.onSuccess { addedCount ->
                        finishTransferSession(transferId)
                        refreshOpenArchiveBrowserIfMatching(archiveFile, pwd)
                        onVibrate()
                        onShowMessage("$addedCount file ditambahkan ke ${archiveFile.name}")
                        refreshArchiveModifiedState(archiveFile)
                    }.onFailure { err ->
                        dismissTransfer()
                        onShowMessage(err.message ?: "Gagal menambahkan file ke ZIP")
                    }
                } catch (_: CancellationException) {
                    dismissTransfer()
                    onShowMessage("Penambahan ke ZIP dibatalkan")
                    refreshArchiveModifiedState(archiveFile)
                } finally {
                    withContext(Dispatchers.IO) {
                        runCatching { stagingDir.deleteRecursively() }
                    }
                }
            }
        )
    }

    fun createFolderInZip(
        archivePath: String,
        parentSubDir: String,
        folderName: String,
        password: String? = null
    ) {
        val archiveFile = File(archivePath)
        val pwd = password ?: repo.getArchivePassword(archivePath)
        scope.launch {
            uiState.update { it.copy(dialog = null, isBusy = true, busyMessage = "Membuat folder di ZIP...") }
            val res = ArchiveEngine.createFolderInZip(
                archiveFile = archiveFile,
                parentSubDir = parentSubDir,
                folderName = folderName,
                password = pwd
            )
            uiState.update { it.copy(isBusy = false, busyMessage = null) }
            res.onSuccess { createdRel ->
                val cleanParent = parentSubDir.trim('/')
                val activeSide = uiState.value.activePane
                updatePane(activeSide) { cur ->
                    val extraExpanded = buildSet {
                        if (archivePath in cur.expandedPaths || cur.focusedPath == archivePath || cur.focusedPath.startsWith("archive://$archivePath::")) {
                            add(archivePath)
                            if (cleanParent.isNotEmpty()) {
                                add("archive://$archivePath::$cleanParent")
                            }
                        }
                    }
                    cur.copy(expandedPaths = cur.expandedPaths + extraExpanded)
                }
                refreshOpenArchiveBrowserIfMatching(archiveFile, pwd)
                onVibrate()
                onShowMessage("Folder '$folderName' dibuat di ${archiveFile.name}")
                refreshArchiveModifiedState(archiveFile)
            }.onFailure { err ->
                onShowMessage(err.message ?: "Gagal membuat folder di ZIP")
            }
        }
    }

    private fun resolveUriFileName(uri: Uri): String? {
        runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)?.takeIf { it.isNotBlank() }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }
}
