package com.example.ui.delegates

import android.content.Context
import com.example.data.LocalFileRepository
import com.example.data.PaneSide
import com.example.data.StorageCleanupManager
import com.example.data.TailscaleDriveEngine
import com.example.data.TailscaleDriveProfile
import com.example.data.TailscaleDriveRepository
import com.example.data.TransferDestination
import com.example.data.TransferProgressUpdate
import com.example.data.TreeNode
import com.example.ui.PaneState
import com.example.ui.XplorScreen
import com.example.ui.XplorUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * Single-responsibility coordinator for Home Tailscale Drive exploration, remote staging,
 * bidirectional file/folder transfers, cache invalidation, and remote deletions.
 */
class TailscaleExplorerCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<XplorUiState>,
    private val repo: LocalFileRepository,
    private val updatePane: (PaneSide, (PaneState) -> PaneState) -> Unit,
    private val refreshPane: (PaneSide) -> Unit,
    private val refreshBothPanes: (Boolean) -> Unit,
    private val resolveTargetDirectory: (PaneSide) -> File?,
    private val revealLocalDestInPane: (PaneSide, File) -> Unit,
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

    fun openTailscaleManager(editProfileId: String? = null) {
        uiState.update {
            it.copy(
                dialog = null,
                screen = XplorScreen.TailscaleManager(editProfileId = editProfileId)
            )
        }
    }

    fun openTailscaleWebApp(profileId: String, explicitUrl: String? = null) {
        val profile = TailscaleDriveRepository.getProfileById(profileId) ?: run {
            onShowMessage("Profil Tailscale tidak ditemukan")
            return
        }
        val targetUrl = explicitUrl?.takeIf { it.isNotBlank() } ?: profile.resolveWebAppLaunchUrl()
        if (targetUrl.isBlank()) {
            onShowMessage("Alamat URL aplikasi web Tailscale belum diisi")
            openTailscaleManager(profileId)
            return
        }
        uiState.update {
            it.copy(
                dialog = null,
                screen = XplorScreen.TailscaleWebApp(
                    profileId = profile.id,
                    initialUrl = targetUrl
                )
            )
        }
    }

    fun openTailscaleDriveInExplorer(profileId: String) {
        val rootVirtual = TailscaleDriveRepository.buildVirtualPath(profileId, "/")
        val targetPane = uiState.value.activePane
        TailscaleDriveRepository.invalidateProfileCache(profileId)
        uiState.update { cur ->
            val updatedPane = cur.paneState(targetPane).let { p ->
                p.copy(
                    expandedPaths = p.expandedPaths + rootVirtual,
                    focusedPath = rootVirtual,
                    pendingScrollToPath = rootVirtual
                )
            }
            if (targetPane == PaneSide.LEFT) {
                cur.copy(leftPane = updatedPane, screen = XplorScreen.Explorer, dialog = null)
            } else {
                cur.copy(rightPane = updatedPane, screen = XplorScreen.Explorer, dialog = null)
            }
        }
        scope.launch {
            val profile = TailscaleDriveRepository.getProfileById(profileId)
            if (profile != null) {
                TailscaleDriveEngine.listDirectory(profile, "/", forceRefresh = true)
            }
            refreshPane(targetPane)
        }
    }

    fun deleteTailscaleProfile(profileId: String) {
        TailscaleDriveRepository.deleteProfile(appContext, profileId)
        uiState.update { it.copy(dialog = null) }
        onShowMessage("Driver Tailscale dihapus dari memori")
    }

    fun refreshTailscaleNode(profileId: String, remotePath: String = "/") {
        uiState.update { it.copy(dialog = null) }
        TailscaleDriveRepository.invalidateDirCache(profileId, remotePath)
        val profile = TailscaleDriveRepository.getProfileById(profileId) ?: return
        val virtualId = TailscaleDriveRepository.buildVirtualPath(profileId, remotePath)
        scope.launch {
            val res = TailscaleDriveEngine.listDirectory(profile, remotePath, forceRefresh = true)
            res.onSuccess { info ->
                TailscaleDriveRepository.updateProfileRuntimeStatus(
                    context = appContext,
                    profileId = profile.id,
                    resolvedProtocol = info.detectedMode.name,
                    latencyMs = info.latencyMs,
                    errorMsg = null
                )
                onShowMessage("${profile.name}: ${info.entries.size} item dimuat")
            }.onFailure { err ->
                onShowMessage(err.message ?: "Gagal memuat ulang ${profile.name}")
            }
            updatePane(uiState.value.activePane) { it.copy(expandedPaths = it.expandedPaths + virtualId) }
            refreshBothPanes(false)
        }
    }

    fun refreshTailscaleProfileInPanes(profileId: String) {
        val profile = TailscaleDriveRepository.getProfileById(profileId) ?: return
        TailscaleDriveRepository.invalidateProfileCache(profileId)
        scope.launch {
            val leftTsDirs = uiState.value.leftPane.expandedPaths.filter { it.startsWith("tailscale://$profileId::") }
            val rightTsDirs = uiState.value.rightPane.expandedPaths.filter { it.startsWith("tailscale://$profileId::") }
            val uniqueDirs = (leftTsDirs + rightTsDirs).distinct()
            uniqueDirs.forEach { dirVirtual ->
                val remote = TailscaleDriveRepository.parseVirtualPath(dirVirtual)?.second ?: "/"
                TailscaleDriveEngine.listDirectory(profile, remote, forceRefresh = true)
            }
            refreshBothPanes(false)
        }
    }

    fun findTailscaleNodeByPath(path: String): TreeNode? {
        val state = uiState.value
        return state.currentPaneState.nodes.firstOrNull { it.path == path || it.id == path }
            ?: state.oppositePaneState.nodes.firstOrNull { it.path == path || it.id == path }
    }

    fun resolveTailscaleTargetDir(focusedPath: String, paneNodes: List<TreeNode>): String? {
        if (!focusedPath.startsWith("tailscale://")) return null
        val node = paneNodes.firstOrNull { it.path == focusedPath || it.id == focusedPath }
        if (node != null && node.isDirectory) return node.path
        if (node != null && !node.isDirectory && !node.parentPath.isNullOrBlank()) {
            return node.parentPath
        }
        val parsed = TailscaleDriveRepository.parseVirtualPath(focusedPath) ?: return null
        return TailscaleDriveRepository.buildVirtualPath(parsed.first, "/")
    }

    fun resolveSelectedTailscaleNodes(): List<TreeNode> {
        val state = uiState.value
        val activePane = state.currentPaneState
        val selected = activePane.selectedPaths
            .filter { it.startsWith("tailscale://") }
            .mapNotNull { p -> activePane.nodes.firstOrNull { it.path == p || it.id == p } }
            .filter { !it.isRootSection }
        if (selected.isNotEmpty()) return selected

        val oppPane = state.oppositePaneState
        val oppSelected = oppPane.selectedPaths
            .filter { it.startsWith("tailscale://") }
            .mapNotNull { p -> oppPane.nodes.firstOrNull { it.path == p || it.id == p } }
            .filter { !it.isRootSection }
        if (oppSelected.isNotEmpty()) return oppSelected

        val focused = activePane.focusedPath
        if (focused.startsWith("tailscale://")) {
            val node = activePane.nodes.firstOrNull { it.path == focused || it.id == focused }
            if (node != null && !node.isRootSection) return listOf(node)
        }
        return emptyList()
    }

    fun openTailscaleFileNode(node: TreeNode) {
        val profileId = node.tailscaleProfileId ?: return
        val remotePath = node.tailscaleRemotePath ?: return
        val profile = TailscaleDriveRepository.getProfileById(profileId) ?: return
        val transferId = startTransferSession(
            "Membuka dari Tailscale",
            File(appContext.cacheDir, "tailscale_cache"),
            node.name,
            1
        ) ?: return

        setTransferJob(
            scope.launch {
                try {
                    val res = TailscaleDriveEngine.stageFileForViewing(
                        context = appContext,
                        profile = profile,
                        remotePath = remotePath,
                        fileName = node.name
                    )
                    dismissTransfer()
                    res.onSuccess { localCached ->
                        openFile(localCached)
                    }.onFailure { err ->
                        onShowMessage(err.message ?: "Gagal mengunduh file dari Tailscale")
                    }
                } catch (_: CancellationException) {
                    dismissTransfer()
                    onShowMessage("Pembukaan file Tailscale dibatalkan")
                }
            }
        )
    }

    fun copyTailscaleNodesToPane(
        nodes: List<TreeNode>,
        targetPane: PaneSide,
        deleteSourceAfter: Boolean = false
    ) {
        if (nodes.isEmpty()) return
        val targetPaneState = uiState.value.paneState(targetPane)
        val initialDest = resolveTargetDirectory(targetPane) ?: repo.workspaceRoot
        val opLabel = if (deleteSourceAfter) "Memindahkan dari Tailscale" else "Menyalin dari Tailscale"
        val transferId = startTransferSession(
            opLabel,
            initialDest,
            nodes.first().name,
            nodes.size
        ) ?: return

        setTransferJob(
            scope.launch {
                try {
                    val resolvedDest = repo.resolveWritableDestination(
                        focusedPath = targetPaneState.focusedPath,
                        paneNodes = targetPaneState.nodes,
                        preferDownloadsFallback = false
                    )
                    val destDir = when (resolvedDest) {
                        is TransferDestination.LocalDir -> resolvedDest.dir
                        is TransferDestination.MediaStoreDownloads ->
                            StorageCleanupManager.getPublicDownloadDirOrNull() ?: repo.workspaceRoot
                        is TransferDestination.SafDir ->
                            File(appContext.cacheDir, "ts_stage_${System.currentTimeMillis()}").apply { mkdirs() }
                    }
                    updateTransferDestinationName(transferId, resolvedDest.displayName)

                    var count = 0
                    var lastFile = ""
                    for ((idx, node) in nodes.withIndex()) {
                        val profileId = node.tailscaleProfileId ?: continue
                        val remotePath = node.tailscaleRemotePath ?: continue
                        val profile = TailscaleDriveRepository.getProfileById(profileId) ?: continue
                        if (node.isDirectory) {
                            val subLocal = File(destDir, node.name).apply { mkdirs() }
                            val downloadedCount = downloadTailscaleFolderRecursive(profile, remotePath, subLocal)
                            count += downloadedCount.coerceAtLeast(1)
                            lastFile = node.name
                        } else {
                            val saved = TailscaleDriveEngine.downloadRemoteFileToDir(
                                profile = profile,
                                remotePath = remotePath,
                                fileName = node.name,
                                destDir = destDir
                            ).getOrThrow()
                            count++
                            lastFile = saved.name
                        }
                        if (deleteSourceAfter) {
                            TailscaleDriveEngine.deleteItem(profile, remotePath, node.isDirectory)
                        }
                        publishTransferUpdate(
                            transferId,
                            TransferProgressUpdate(
                                currentFileName = lastFile,
                                completedFiles = idx + 1,
                                totalFiles = nodes.size,
                                bytesTransferred = 0L,
                                totalBytes = 0L,
                                speedBytesPerSec = 0L,
                                elapsedMs = 0L,
                                etaMs = 0L
                            )
                        )
                    }

                    finishTransferSession(transferId)
                    clearSelection(uiState.value.activePane)
                    revealLocalDestInPane(targetPane, destDir)
                    onVibrate()
                    val verb = if (deleteSourceAfter) "dipindahkan" else "disalin"
                    onShowMessage("$count item $verb ke ${resolvedDest.displayName}")
                    if (deleteSourceAfter) {
                        nodes.mapNotNull { it.tailscaleProfileId }.distinct().forEach {
                            refreshTailscaleProfileInPanes(it)
                        }
                    } else {
                        refreshBothPanes(true)
                    }
                } catch (_: CancellationException) {
                    dismissTransfer()
                    onShowMessage("Transfer Tailscale dibatalkan")
                } catch (t: Throwable) {
                    dismissTransfer()
                    onShowMessage(t.message ?: "Gagal menyalin dari Tailscale")
                }
            }
        )
    }

    private suspend fun downloadTailscaleFolderRecursive(
        profile: TailscaleDriveProfile,
        remoteDirPath: String,
        localDestDir: File,
        depth: Int = 0
    ): Int {
        if (depth > 8) return 0
        val listing = TailscaleDriveEngine.listDirectory(profile, remoteDirPath, forceRefresh = true).getOrElse { return 0 }
        var total = 0
        for (entry in listing.entries) {
            if (entry.isDirectory) {
                val subDir = File(localDestDir, entry.name).apply { mkdirs() }
                total += downloadTailscaleFolderRecursive(profile, entry.fullPath, subDir, depth + 1)
            } else {
                TailscaleDriveEngine.downloadRemoteFileToDir(
                    profile = profile,
                    remotePath = entry.fullPath,
                    fileName = entry.name,
                    destDir = localDestDir
                )
                total++
            }
        }
        return total
    }

    fun uploadLocalFilesToTailscale(
        sources: List<File>,
        tailscaleDestPath: String,
        targetPane: PaneSide,
        deleteSourceAfter: Boolean = false,
        clearClip: Boolean = false
    ) {
        val parsed = TailscaleDriveRepository.parseVirtualPath(tailscaleDestPath) ?: return
        val profile = TailscaleDriveRepository.getProfileById(parsed.first) ?: return
        val remoteTargetDir = parsed.second
        val opLabel = if (deleteSourceAfter) "Memindahkan ke Tailscale" else "Mengunggah ke Tailscale"
        val transferId = startTransferSession(
            opLabel,
            File(profile.name),
            sources.firstOrNull()?.name.orEmpty(),
            sources.size
        ) ?: return

        setTransferJob(
            scope.launch {
                try {
                    updateTransferDestinationName(transferId, "${profile.name} ($remoteTargetDir)")
                    var uploadedCount = 0
                    for ((idx, src) in sources.withIndex()) {
                        if (src.isDirectory) {
                            uploadedCount += uploadLocalDirRecursiveToTailscale(profile, remoteTargetDir, src)
                        } else {
                            TailscaleDriveEngine.uploadLocalFile(profile, remoteTargetDir, src).getOrThrow()
                            uploadedCount++
                        }
                        if (deleteSourceAfter) {
                            repo.deleteItems(listOf(src), useTrash = false) {}
                        }
                        publishTransferUpdate(
                            transferId,
                            TransferProgressUpdate(
                                currentFileName = src.name,
                                completedFiles = idx + 1,
                                totalFiles = sources.size,
                                bytesTransferred = 0L,
                                totalBytes = 0L,
                                speedBytesPerSec = 0L,
                                elapsedMs = 0L,
                                etaMs = 0L
                            )
                        )
                    }
                    if (clearClip) {
                        uiState.update { it.copy(clipboard = null) }
                    }
                    finishTransferSession(transferId)
                    clearSelection(uiState.value.activePane)
                    onVibrate()
                    val verb = if (deleteSourceAfter) "dipindahkan" else "diunggah"
                    onShowMessage("$uploadedCount item $verb ke ${profile.name}")
                    refreshTailscaleProfileInPanes(profile.id)
                } catch (_: CancellationException) {
                    dismissTransfer()
                    onShowMessage("Unggah Tailscale dibatalkan")
                } catch (t: Throwable) {
                    dismissTransfer()
                    onShowMessage(t.message ?: "Gagal mengunggah ke Tailscale")
                }
            }
        )
    }

    private suspend fun uploadLocalDirRecursiveToTailscale(
        profile: TailscaleDriveProfile,
        parentRemotePath: String,
        localDir: File,
        depth: Int = 0
    ): Int {
        if (depth > 8) return 0
        val createdSubUrlOrPath = TailscaleDriveEngine.createFolder(profile, parentRemotePath, localDir.name).getOrThrow()
        var total = 1
        val children = localDir.listFiles().orEmpty()
        for (child in children) {
            if (child.isDirectory) {
                total += uploadLocalDirRecursiveToTailscale(profile, createdSubUrlOrPath, child, depth + 1)
            } else if (child.isFile) {
                TailscaleDriveEngine.uploadLocalFile(profile, createdSubUrlOrPath, child).getOrThrow()
                total++
            }
        }
        return total
    }

    fun deleteTailscalePaths(tailscalePaths: List<String>) {
        val nodes = tailscalePaths.mapNotNull { findTailscaleNodeByPath(it) }
        val transferId = startTransferSession(
            "Menghapus di Tailscale",
            File("Tailscale"),
            nodes.firstOrNull()?.name ?: "item",
            tailscalePaths.size
        ) ?: return

        setTransferJob(
            scope.launch {
                try {
                    var deletedCount = 0
                    val affectedProfiles = HashSet<String>()
                    for ((idx, path) in tailscalePaths.withIndex()) {
                        val parsed = TailscaleDriveRepository.parseVirtualPath(path) ?: continue
                        val profile = TailscaleDriveRepository.getProfileById(parsed.first) ?: continue
                        val node = nodes.firstOrNull { it.path == path || it.id == path }
                        TailscaleDriveEngine.deleteItem(
                            profile = profile,
                            remotePath = parsed.second,
                            isDirectory = node?.isDirectory == true
                        ).getOrThrow()
                        deletedCount++
                        affectedProfiles.add(profile.id)
                        publishTransferUpdate(
                            transferId,
                            TransferProgressUpdate(
                                currentFileName = node?.name ?: parsed.second.substringAfterLast('/'),
                                completedFiles = idx + 1,
                                totalFiles = tailscalePaths.size,
                                bytesTransferred = 0L,
                                totalBytes = 0L,
                                speedBytesPerSec = 0L,
                                elapsedMs = 0L,
                                etaMs = 0L
                            )
                        )
                    }
                    finishTransferSession(transferId)
                    clearSelection(PaneSide.LEFT)
                    clearSelection(PaneSide.RIGHT)
                    onVibrate()
                    onShowMessage("$deletedCount item dihapus dari Tailscale")
                    affectedProfiles.forEach { refreshTailscaleProfileInPanes(it) }
                } catch (t: Throwable) {
                    dismissTransfer()
                    onShowMessage(t.message ?: "Gagal menghapus item di Tailscale")
                }
            }
        )
    }
}
