package com.example.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.ui.i18n.XplorStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class TransferProgressUpdate(
    val currentFileName: String,
    val completedFiles: Int,
    val totalFiles: Int,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val elapsedMs: Long,
    val etaMs: Long
)

sealed interface TransferDestination {
    val displayName: String

    data class LocalDir(val dir: File) : TransferDestination {
        override val displayName: String
            get() = dir.name.ifBlank { dir.absolutePath }
    }

    data class SafDir(
        val treeUri: Uri,
        val parentDocId: String,
        override val displayName: String
    ) : TransferDestination

    data class MediaStoreDownloads(
        val relativeSubPath: String,
        override val displayName: String
    ) : TransferDestination
}

data class CopyOutcome(
    val itemCount: Int,
    val lastFileName: String,
    val destinationLabel: String,
    val localDestDir: File?
)

class LocalFileRepository(private val context: Context) {

    companion object {
        const val VIRTUAL_RECENT_ID = "virtual://recent"
        const val VIRTUAL_FAVORITES_ID = "virtual://favorites"
        const val VIRTUAL_TRASH_ID = "virtual://trash"
        const val VIRTUAL_USB_OTG_ID = "virtual://usb_otg"
        const val VIRTUAL_APPS_ID = "virtual://apps"
        const val VIRTUAL_APPS_USER_ID = "virtual://apps/user"
        const val VIRTUAL_APPS_SYSTEM_ID = "virtual://apps/system"
        private const val TRASH_DIR_NAME = ".xplor_trash"
        private const val MAX_SEARCH_RESULTS = 250
        private const val MAX_TREE_DEPTH = 14
    }

    val workspaceRoot: File by lazy {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        if (!dir.exists()) dir.mkdirs()
        // Initialize standard empty local folders only if workspace is brand new & empty
        val existing = dir.listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
        if (existing.isEmpty()) {
            File(dir, "Documents").mkdirs()
            File(dir, "Downloads").mkdirs()
        }
        dir
    }

    val trashDir: File by lazy {
        File(workspaceRoot, TRASH_DIR_NAME).apply { if (!exists()) mkdirs() }
    }

    private data class DirChildMeta(
        val file: File,
        val path: String,
        val name: String,
        val lowerName: String,
        val extLower: String,
        val isDir: Boolean,
        val sizeBytes: Long,
        val lastModified: Long,
        val isHidden: Boolean
    )

    private data class CachedDirListing(
        val dirLastModified: Long,
        val fetchedAtMs: Long,
        val isReadOnly: Boolean,
        val entries: List<DirChildMeta>,
        val visibleDirCount: Int,
        val visibleFileCount: Int,
        val allDirCount: Int,
        val allFileCount: Int
    )

    private data class CachedSpace(
        val fetchedAtMs: Long,
        val freeBytes: Long?,
        val totalBytes: Long?
    )

    private val dirCache = ConcurrentHashMap<String, CachedDirListing>()
    private val spaceCache = ConcurrentHashMap<String, CachedSpace>()
    private val archivePasswords = ConcurrentHashMap<String, String>()
    @Volatile
    private var cachedPrimaryRoots: List<Pair<RootSectionType, File>>? = null
    @Volatile
    private var cachedPrimaryRootPaths: Set<String>? = null

    fun setArchivePassword(archivePath: String, password: String) {
        archivePasswords[archivePath] = password
    }

    fun getArchivePassword(archivePath: String): String? = archivePasswords[archivePath]

    fun parseArchiveVirtualPath(path: String): Pair<String, String>? {
        if (!path.startsWith("archive://")) return null
        val rest = path.removePrefix("archive://")
        val sep = rest.indexOf("::")
        if (sep <= 0) return null
        return rest.substring(0, sep) to rest.substring(sep + 2)
    }

    fun hasAllFilesAccess(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
    }

    private data class InstalledAppMeta(
        val label: String,
        val packageName: String,
        val versionName: String?,
        val apkPath: String,
        val splitApkPaths: List<String>,
        val sizeBytes: Long,
        val lastUpdatedMs: Long,
        val isSystemApp: Boolean
    )

    @Volatile
    private var cachedAppsFetchedAtMs: Long = 0L
    @Volatile
    private var cachedInstalledApps: List<InstalledAppMeta> = emptyList()

    fun invalidateCaches() {
        dirCache.clear()
        spaceCache.clear()
        cachedPrimaryRoots = null
        cachedPrimaryRootPaths = null
        cachedAppsFetchedAtMs = 0L
        cachedInstalledApps = emptyList()
        TailscaleDriveRepository.invalidateAllCaches()
    }

    fun invalidateDirCache(dirPath: String?) {
        if (dirPath.isNullOrBlank()) {
            dirCache.clear()
        } else {
            dirCache.remove(dirPath)
        }
    }

    fun getPrimaryRootPathsFast(): Set<String> {
        cachedPrimaryRootPaths?.let { return it }
        val paths = getPrimaryStorageRoots().map { it.second.absolutePath }.toSet() + "/"
        cachedPrimaryRootPaths = paths
        return paths
    }

    fun isVirtualPath(path: String): Boolean =
        path.startsWith("virtual://") ||
            path.startsWith("saf://") ||
            path.startsWith("archive://") ||
            path.startsWith("tailscale://") ||
            path.startsWith("tailscale_webapp://")

    fun getPrimaryStorageRoots(): List<Pair<RootSectionType, File>> {
        cachedPrimaryRoots?.let { return it }
        val roots = mutableListOf<Pair<RootSectionType, File>>()
        roots.add(RootSectionType.LOCAL_WORKSPACE to workspaceRoot)

        val internalExt = Environment.getExternalStorageDirectory()
        if (internalExt != null && internalExt.exists()) {
            roots.add(RootSectionType.INTERNAL_STORAGE to internalExt)
        }

        // Secondary external SD card volumes (if mounted on device)
        val externalAppDirs = context.getExternalFilesDirs(null)
        if (externalAppDirs.size > 1) {
            externalAppDirs.drop(1).filterNotNull().forEach { appDir ->
                // Walk up from /storage/XXXX-XXXX/Android/data/... to volume root if readable
                val sdRoot = appDir.parentFile?.parentFile?.parentFile?.parentFile
                val target = if (sdRoot != null && sdRoot.exists() && sdRoot.canRead()) sdRoot else appDir
                if (roots.none { it.second.absolutePath == target.absolutePath }) {
                    roots.add(RootSectionType.EXTERNAL_SD to target)
                }
            }
        }
        cachedPrimaryRoots = roots
        cachedPrimaryRootPaths = roots.map { it.second.absolutePath }.toSet() + "/"
        return roots
    }

    private fun readStorageSpace(dir: File): Pair<Long?, Long?> {
        val key = dir.absolutePath
        val now = System.currentTimeMillis()
        spaceCache[key]?.let { cached ->
            if (now - cached.fetchedAtMs < 15_000L) {
                return cached.freeBytes to cached.totalBytes
            }
        }
        val pair = try {
            val stat = StatFs(key)
            stat.availableBytes to stat.totalBytes
        } catch (_: Throwable) {
            null to null
        }
        spaceCache[key] = CachedSpace(now, pair.first, pair.second)
        return pair
    }

    private fun getCachedDirListing(dir: File): CachedDirListing? {
        val path = dir.absolutePath
        val now = System.currentTimeMillis()
        val lastMod = try {
            dir.lastModified()
        } catch (_: Throwable) {
            0L
        }
        dirCache[path]?.let { cached ->
            if (now - cached.fetchedAtMs < 12_000L && cached.dirLastModified == lastMod) {
                return cached
            }
        }
        val raw = try {
            dir.listFiles()
        } catch (_: SecurityException) {
            null
        } ?: return null

        val entries = ArrayList<DirChildMeta>(raw.size)
        var visDirs = 0
        var visFiles = 0
        var allDirs = 0
        var allFiles = 0
        for (child in raw) {
            val name = child.name
            if (name == TRASH_DIR_NAME) continue
            val isHidden = name.startsWith(".")
            val isDir = child.isDirectory
            val size = if (isDir) 0L else child.length()
            val mod = child.lastModified()
            val dotIdx = name.lastIndexOf('.')
            val ext = if (!isDir && dotIdx > 0 && dotIdx < name.length - 1) {
                name.substring(dotIdx + 1).lowercase(Locale.ROOT)
            } else ""
            entries.add(
                DirChildMeta(
                    file = child,
                    path = child.absolutePath,
                    name = name,
                    lowerName = name.lowercase(Locale.ROOT),
                    extLower = ext,
                    isDir = isDir,
                    sizeBytes = size,
                    lastModified = mod,
                    isHidden = isHidden
                )
            )
            if (isDir) {
                allDirs++
                if (!isHidden) visDirs++
            } else {
                allFiles++
                if (!isHidden) visFiles++
            }
        }
        val listing = CachedDirListing(
            dirLastModified = lastMod,
            fetchedAtMs = now,
            isReadOnly = !dir.canWrite(),
            entries = entries,
            visibleDirCount = visDirs,
            visibleFileCount = visFiles,
            allDirCount = allDirs,
            allFileCount = allFiles
        )
        dirCache[path] = listing
        return listing
    }

    private fun peekCachedChildCounts(dirPath: String, showHidden: Boolean): Pair<Int, Int> {
        val cached = dirCache[dirPath] ?: return 0 to 0
        return if (showHidden) {
            cached.allDirCount to cached.allFileCount
        } else {
            cached.visibleDirCount to cached.visibleFileCount
        }
    }

    private fun countImmediateChildren(dir: File, showHidden: Boolean): Pair<Int, Int> {
        val listing = getCachedDirListing(dir) ?: return 0 to 0
        return if (showHidden) {
            listing.allDirCount to listing.allFileCount
        } else {
            listing.visibleDirCount to listing.visibleFileCount
        }
    }

    suspend fun buildTreeNodes(
        expandedPaths: Set<String>,
        settings: XplorSettings,
        strings: XplorStrings,
        filterQuery: String = ""
    ): List<TreeNode> = withContext(Dispatchers.IO) {
        val result = mutableListOf<TreeNode>()

        // 1. Local Workspace (always visible and 100% writable)
        addFileRootSection(
            result = result,
            rootType = RootSectionType.LOCAL_WORKSPACE,
            label = strings.localWorkspace,
            dir = workspaceRoot,
            expandedPaths = expandedPaths,
            settings = settings,
            filterQuery = filterQuery
        )

        // 2. Internal Shared Storage (/storage/emulated/0)
        if (settings.showInternalStorage) {
            val internalExt = Environment.getExternalStorageDirectory()
            if (internalExt != null && internalExt.exists()) {
                addFileRootSection(
                    result = result,
                    rootType = RootSectionType.INTERNAL_STORAGE,
                    label = strings.internalStorage,
                    dir = internalExt,
                    expandedPaths = expandedPaths,
                    settings = settings,
                    filterQuery = filterQuery
                )
            }
        }

        // 3. External SD Card (if physically present)
        val seenRemovablePaths = HashSet<String>()
        val externalAppDirs = context.getExternalFilesDirs(null)
        if (externalAppDirs.size > 1) {
            externalAppDirs.drop(1).filterNotNull().forEachIndexed { idx, appDir ->
                val sdRoot = appDir.parentFile?.parentFile?.parentFile?.parentFile
                val target = if (sdRoot != null && sdRoot.exists() && sdRoot.canRead()) sdRoot else appDir
                seenRemovablePaths.add(target.absolutePath)
                val label = if (idx == 0) strings.externalSdCard else "${strings.externalSdCard} ${idx + 1}"
                addFileRootSection(
                    result = result,
                    rootType = RootSectionType.EXTERNAL_SD,
                    label = label,
                    dir = target,
                    expandedPaths = expandedPaths,
                    settings = settings,
                    filterQuery = filterQuery
                )
            }
        }

        // 3b. USB OTG Drives (directly readable volumes + OTG manager / SAF mount entry)
        if (settings.showUsbOtg) {
            val otgStatus = UsbOtgHelper.detectUsbOtg(context)
            var addedDirectOtg = 0
            otgStatus.volumes.forEach { vol ->
                val mPath = vol.mountPath
                if (vol.isReadable && mPath != null && mPath !in seenRemovablePaths) {
                    val dir = File(mPath)
                    if (dir.exists() && dir.canRead()) {
                        seenRemovablePaths.add(mPath)
                        addedDirectOtg++
                        addFileRootSection(
                            result = result,
                            rootType = RootSectionType.USB_OTG,
                            label = "USB OTG · ${vol.label}",
                            dir = dir,
                            expandedPaths = expandedPaths,
                            settings = settings,
                            filterQuery = filterQuery
                        )
                    }
                }
            }
            if (filterQuery.isBlank() || matchesFilter(strings.usbOtgSection, filterQuery)) {
                val otgLabel = when {
                    otgStatus.volumes.isNotEmpty() && addedDirectOtg == 0 ->
                        "${strings.usbOtgSection} (${otgStatus.volumes.first().label})"
                    otgStatus.usbMassStorageDevices.isNotEmpty() && addedDirectOtg == 0 ->
                        "${strings.usbOtgSection} (${otgStatus.usbMassStorageDevices.first()})"
                    else -> strings.usbOtgSection
                }
                result.add(
                    TreeNode(
                        id = VIRTUAL_USB_OTG_ID,
                        name = otgLabel,
                        path = VIRTUAL_USB_OTG_ID,
                        parentPath = null,
                        depth = 0,
                        isDirectory = true,
                        isRootSection = true,
                        rootType = RootSectionType.USB_OTG,
                        isExpanded = false,
                        childDirCount = otgStatus.volumes.size
                    )
                )
            }
        }

        // 4. Mounted SAF Folders (user-selected via Android OpenDocumentTree)
        settings.mountedSafFolders.forEach { mount ->
            val mountId = "saf://${mount.treeUri}"
            val isExpanded = mountId in expandedPaths
            result.add(
                TreeNode(
                    id = mountId,
                    name = mount.displayName,
                    path = mountId,
                    parentPath = null,
                    depth = 0,
                    isDirectory = true,
                    isRootSection = true,
                    rootType = RootSectionType.SAF_MOUNT,
                    isExpanded = isExpanded,
                    category = FileCategory.FOLDER,
                    safTreeUri = mount.treeUri,
                    safDocumentId = try {
                        DocumentsContract.getTreeDocumentId(Uri.parse(mount.treeUri))
                    } catch (_: Throwable) {
                        null
                    }
                )
            )
            if (isExpanded) {
                val rootDocId = try {
                    DocumentsContract.getTreeDocumentId(Uri.parse(mount.treeUri))
                } catch (_: Throwable) {
                    null
                }
                    if (rootDocId != null) {
                        appendSafChildren(
                            result = result,
                            treeUri = Uri.parse(mount.treeUri),
                            parentDocId = rootDocId,
                            parentNodeId = mountId,
                            depth = 1,
                            expandedPaths = expandedPaths,
                            settings = settings,
                            filterQuery = filterQuery
                        )
                    }
                }
            }

            // 4b. Tailscale Home Driver / Drive Volumes (displayed directly as app memory/storage!)
            if (settings.showTailscaleDrive) {
                TailscaleDriveRepository.ensureInitialized(context)
                val tsProfiles = TailscaleDriveRepository.getProfiles().filter { it.showAsMemoryRoot }
                if (tsProfiles.isEmpty()) {
                    if (filterQuery.isBlank() || matchesFilter(strings.tailscaleDriveSection, filterQuery)) {
                        result.add(
                            TreeNode(
                                id = TailscaleDriveRepository.VIRTUAL_TAILSCALE_SETUP_ID,
                                name = strings.tailscaleDriveSection,
                                path = TailscaleDriveRepository.VIRTUAL_TAILSCALE_SETUP_ID,
                                parentPath = null,
                                depth = 0,
                                isDirectory = true,
                                isRootSection = true,
                                rootType = RootSectionType.TAILSCALE_DRIVE,
                                isExpanded = false,
                                tailscaleSubtitle = "Ketuk untuk hubungkan Driver via Tailscale"
                            )
                        )
                    }
                } else {
                    tsProfiles.forEach { profile ->
                        val rootId = TailscaleDriveRepository.buildVirtualPath(profile.id, "/")
                        val isExpanded = rootId in expandedPaths
                        val cachedEntries = TailscaleDriveRepository.peekCachedListing(profile.id, "/")
                        val dirCount = cachedEntries?.count { it.isDirectory } ?: 0
                        val fileCount = cachedEntries?.count { !it.isDirectory } ?: 0
                        val hasMatchingRoot = filterQuery.isBlank() ||
                            matchesFilter(profile.name, filterQuery) ||
                            matchesFilter(profile.displayEndpoint(), filterQuery)
                        val startIdx = result.size
                        result.add(
                            TreeNode(
                                id = rootId,
                                name = profile.name,
                                path = rootId,
                                parentPath = null,
                                depth = 0,
                                isDirectory = true,
                                isRootSection = true,
                                rootType = RootSectionType.TAILSCALE_DRIVE,
                                isExpanded = isExpanded,
                                childDirCount = dirCount,
                                childFileCount = fileCount,
                                category = FileCategory.FOLDER,
                                tailscaleProfileId = profile.id,
                                tailscaleRemotePath = "/",
                                tailscaleSubtitle = buildTailscaleSubtitle(profile)
                            )
                        )
                        if (isExpanded) {
                            appendTailscaleChildrenCached(
                                result = result,
                                profile = profile,
                                remotePath = "/",
                                parentNodeId = rootId,
                                depth = 1,
                                expandedPaths = expandedPaths,
                                settings = settings,
                                filterQuery = filterQuery
                            )
                            if (filterQuery.isNotBlank() && !hasMatchingRoot && result.size == startIdx + 1) {
                                result.removeAt(startIdx)
                            }
                        } else if (!hasMatchingRoot) {
                            result.removeAt(startIdx)
                        }
                    }
                }
            }

            // 5. Root filesystem (/)
        if (settings.showRootFs) {
            val rootFile = File("/")
            addFileRootSection(
                result = result,
                rootType = RootSectionType.ROOT_FS,
                label = strings.rootStorage,
                dir = rootFile,
                expandedPaths = expandedPaths,
                settings = settings,
                filterQuery = filterQuery
            )
        }

        // 6. Recent Files virtual section
        if (settings.showRecentFiles) {
            val isExpanded = VIRTUAL_RECENT_ID in expandedPaths
            val recents = if (isExpanded) {
                scanRecentFiles(settings.showHiddenFiles, settings.recentFilesLimit)
            } else emptyList()
            result.add(
                TreeNode(
                    id = VIRTUAL_RECENT_ID,
                    name = strings.recentFiles,
                    path = VIRTUAL_RECENT_ID,
                    parentPath = null,
                    depth = 0,
                    isDirectory = true,
                    isRootSection = true,
                    rootType = RootSectionType.RECENT_FILES,
                    isExpanded = isExpanded,
                    childFileCount = recents.size
                )
            )
            if (isExpanded) {
                recents.filter { matchesFilter(it.name, filterQuery) }.forEach { file ->
                    result.add(
                        TreeNode(
                            id = "recent::${file.absolutePath}",
                            name = file.name,
                            path = file.absolutePath,
                            parentPath = file.parent,
                            depth = 1,
                            isDirectory = false,
                            sizeBytes = file.length(),
                            lastModified = file.lastModified(),
                            isHidden = file.name.startsWith("."),
                            category = FileFormatters.categorizeFile(file.name, false),
                            isReadOnly = !file.canWrite()
                        )
                    )
                }
            }
        }

        // 7. Favorites virtual section
        if (settings.showFavorites) {
            val isExpanded = VIRTUAL_FAVORITES_ID in expandedPaths
            result.add(
                TreeNode(
                    id = VIRTUAL_FAVORITES_ID,
                    name = strings.favorites,
                    path = VIRTUAL_FAVORITES_ID,
                    parentPath = null,
                    depth = 0,
                    isDirectory = true,
                    isRootSection = true,
                    rootType = RootSectionType.FAVORITES,
                    isExpanded = isExpanded,
                    childFileCount = settings.favorites.size
                )
            )
            if (isExpanded) {
                appendFavoritesChildren(result, settings, filterQuery)
            }
        }

        // 8. Trash Bin virtual section
        if (settings.showTrashSection) {
            val isExpanded = VIRTUAL_TRASH_ID in expandedPaths
            val trashCount = if (isExpanded) {
                0
            } else {
                val privCount = peekCachedChildCounts(trashDir.absolutePath, true).let { it.first + it.second }
                val pubCount = StorageCleanupManager.collectExistingPublicTrashDirs(context).sumOf { pub ->
                    if (pub.absolutePath == trashDir.absolutePath) 0
                    else peekCachedChildCounts(pub.absolutePath, true).let { c -> c.first + c.second }
                }
                privCount + pubCount
            }
            val trashChildren = if (isExpanded) {
                buildTrashChildren(filterQuery)
            } else emptyList()
            result.add(
                TreeNode(
                    id = VIRTUAL_TRASH_ID,
                    name = strings.trashBin,
                    path = trashDir.absolutePath,
                    parentPath = null,
                    depth = 0,
                    isDirectory = true,
                    isRootSection = true,
                    rootType = RootSectionType.TRASH_BIN,
                    isExpanded = isExpanded,
                    childFileCount = if (isExpanded) trashChildren.size else trashCount
                )
            )
            if (isExpanded) {
                result.addAll(trashChildren)
            }
        }

        // 9. App Manager virtual section
        if (settings.showAppManager) {
            val isAppsExpanded = VIRTUAL_APPS_ID in expandedPaths
            result.add(
                TreeNode(
                    id = VIRTUAL_APPS_ID,
                    name = strings.appManager,
                    path = VIRTUAL_APPS_ID,
                    parentPath = null,
                    depth = 0,
                    isDirectory = true,
                    isRootSection = true,
                    rootType = RootSectionType.APP_MANAGER,
                    isExpanded = isAppsExpanded,
                    isReadOnly = true,
                    childDirCount = 2
                )
            )
            if (isAppsExpanded) {
                appendAppManagerChildren(result, expandedPaths, settings, filterQuery)
            }
        }

        result
    }

    suspend fun buildChildrenForNode(
        node: TreeNode,
        expandedPaths: Set<String>,
        settings: XplorSettings,
        strings: XplorStrings,
        filterQuery: String = ""
    ): List<TreeNode> = withContext(Dispatchers.IO) {
        val result = mutableListOf<TreeNode>()
        when {
            node.id == VIRTUAL_RECENT_ID -> {
                val recents = scanRecentFiles(settings.showHiddenFiles, settings.recentFilesLimit)
                recents.filter { matchesFilter(it.name, filterQuery) }.forEach { file ->
                    result.add(
                        TreeNode(
                            id = "recent::${file.absolutePath}",
                            name = file.name,
                            path = file.absolutePath,
                            parentPath = file.parent,
                            depth = node.depth + 1,
                            isDirectory = false,
                            sizeBytes = file.length(),
                            lastModified = file.lastModified(),
                            isHidden = file.name.startsWith("."),
                            category = FileFormatters.categorizeFile(file.name, false),
                            isReadOnly = false
                        )
                    )
                }
            }
            node.id == VIRTUAL_FAVORITES_ID -> {
                appendFavoritesChildren(result, settings, filterQuery)
            }
            node.id == VIRTUAL_TRASH_ID -> {
                result.addAll(buildTrashChildren(filterQuery))
            }
            node.id == VIRTUAL_APPS_ID -> {
                appendAppManagerChildren(result, expandedPaths, settings, filterQuery)
            }
            node.id == VIRTUAL_APPS_USER_ID -> {
                appendInstalledAppGroup(result, isSystem = false, depth = node.depth + 1, settings = settings, filterQuery = filterQuery)
            }
            node.id == VIRTUAL_APPS_SYSTEM_ID -> {
                appendInstalledAppGroup(result, isSystem = true, depth = node.depth + 1, settings = settings, filterQuery = filterQuery)
            }
            node.isArchiveRoot -> {
                val archiveFile = File(node.path)
                val pwd = getArchivePassword(node.path)
                val listing = ArchiveEngine.peekCachedListing(archiveFile, pwd)
                    ?: ArchiveEngine.inspectArchive(archiveFile, pwd, context.cacheDir).getOrNull()
                if (listing != null) {
                    appendArchiveChildren(
                        result = result,
                        archiveFile = archiveFile,
                        listing = listing,
                        parentRelDir = "",
                        parentNodeId = node.id,
                        depth = node.depth + 1,
                        expandedPaths = expandedPaths,
                        settings = settings,
                        filterQuery = filterQuery
                    )
                }
            }
            node.archiveFilePath != null && node.isDirectory -> {
                val archiveFile = File(node.archiveFilePath)
                val pwd = getArchivePassword(node.archiveFilePath)
                val listing = ArchiveEngine.peekCachedListing(archiveFile, pwd)
                    ?: ArchiveEngine.inspectArchive(archiveFile, pwd, context.cacheDir).getOrNull()
                if (listing != null) {
                    appendArchiveChildren(
                        result = result,
                        archiveFile = archiveFile,
                        listing = listing,
                        parentRelDir = node.archiveEntryPath.orEmpty(),
                        parentNodeId = node.id,
                        depth = node.depth + 1,
                        expandedPaths = expandedPaths,
                        settings = settings,
                        filterQuery = filterQuery
                    )
                }
            }
            node.safTreeUri != null && node.safDocumentId != null -> {
                appendSafChildren(
                    result = result,
                    treeUri = Uri.parse(node.safTreeUri),
                    parentDocId = node.safDocumentId,
                    parentNodeId = node.id,
                    depth = node.depth + 1,
                    expandedPaths = expandedPaths,
                    settings = settings,
                    filterQuery = filterQuery
                )
            }
            node.tailscaleProfileId != null && node.tailscaleRemotePath != null && node.isDirectory -> {
                TailscaleDriveRepository.ensureInitialized(context)
                val profile = TailscaleDriveRepository.getProfileById(node.tailscaleProfileId)
                if (profile != null) {
                    appendTailscaleChildrenLive(
                        result = result,
                        profile = profile,
                        remotePath = node.tailscaleRemotePath,
                        parentNodeId = node.id,
                        depth = node.depth + 1,
                        expandedPaths = expandedPaths,
                        settings = settings,
                        filterQuery = filterQuery
                    )
                }
            }
            !isVirtualPath(node.path) -> {
                appendFileChildren(
                    result = result,
                    dir = File(node.path),
                    depth = node.depth + 1,
                    expandedPaths = expandedPaths,
                    settings = settings,
                    filterQuery = filterQuery
                )
            }
        }
        result
    }

    private fun buildTailscaleSubtitle(profile: TailscaleDriveProfile): String {
        val proto = profile.resolvedProtocol.ifBlank { profile.protocol.shortTag }
        val latency = profile.lastLatencyMs?.let { " · ${it}ms" }.orEmpty()
        return "Tailscale ($proto) · ${profile.displayEndpoint()}$latency"
    }

    private fun appendTailscaleChildrenCached(
        result: MutableList<TreeNode>,
        profile: TailscaleDriveProfile,
        remotePath: String,
        parentNodeId: String,
        depth: Int,
        expandedPaths: Set<String>,
        settings: XplorSettings,
        filterQuery: String
    ) {
        if (depth == 1 && profile.protocol != TailscaleProtocolMode.FTP) {
            val webActionId = TailscaleDriveRepository.buildWebAppActionPath(profile.id)
            if (filterQuery.isBlank() || matchesFilter("Buka Aplikasi Web Driver", filterQuery)) {
                result.add(
                    TreeNode(
                        id = webActionId,
                        name = "Buka Aplikasi Web Driver",
                        path = webActionId,
                        parentPath = parentNodeId,
                        depth = depth,
                        isDirectory = false,
                        category = FileCategory.HTML,
                        tailscaleProfileId = profile.id,
                        tailscaleRemotePath = profile.resolveWebAppLaunchUrl(),
                        tailscaleSubtitle = profile.resolveWebAppLaunchUrl()
                    )
                )
            }
        }

        val entries = TailscaleDriveRepository.peekCachedListing(profile.id, remotePath).orEmpty()
        appendTailscaleEntriesInternal(
            result = result,
            profile = profile,
            entries = entries,
            parentNodeId = parentNodeId,
            depth = depth,
            expandedPaths = expandedPaths,
            settings = settings,
            filterQuery = filterQuery,
            allowCacheRecurse = true
        )
    }

    private suspend fun appendTailscaleChildrenLive(
        result: MutableList<TreeNode>,
        profile: TailscaleDriveProfile,
        remotePath: String,
        parentNodeId: String,
        depth: Int,
        expandedPaths: Set<String>,
        settings: XplorSettings,
        filterQuery: String
    ) {
        if (depth == 1 && profile.protocol != TailscaleProtocolMode.FTP) {
            val webActionId = TailscaleDriveRepository.buildWebAppActionPath(profile.id)
            if (filterQuery.isBlank() || matchesFilter("Buka Aplikasi Web Driver", filterQuery)) {
                result.add(
                    TreeNode(
                        id = webActionId,
                        name = "Buka Aplikasi Web Driver",
                        path = webActionId,
                        parentPath = parentNodeId,
                        depth = depth,
                        isDirectory = false,
                        category = FileCategory.HTML,
                        tailscaleProfileId = profile.id,
                        tailscaleRemotePath = profile.resolveWebAppLaunchUrl(),
                        tailscaleSubtitle = profile.resolveWebAppLaunchUrl()
                    )
                )
            }
        }

        val res = TailscaleDriveEngine.listDirectory(profile, remotePath, forceRefresh = true)
        res.onSuccess { info ->
            TailscaleDriveRepository.updateProfileRuntimeStatus(
                context = context,
                profileId = profile.id,
                resolvedProtocol = info.detectedMode.name,
                latencyMs = info.latencyMs,
                errorMsg = null
            )
            appendTailscaleEntriesInternal(
                result = result,
                profile = profile,
                entries = info.entries,
                parentNodeId = parentNodeId,
                depth = depth,
                expandedPaths = expandedPaths,
                settings = settings,
                filterQuery = filterQuery,
                allowCacheRecurse = false
            )
        }.onFailure { err ->
            val msg = err.message ?: "Tidak dapat terhubung ke ${profile.displayEndpoint()}"
            TailscaleDriveRepository.updateProfileRuntimeStatus(
                context = context,
                profileId = profile.id,
                errorMsg = msg
            )
            val errNodeId = "tailscale_error::${profile.id}::$remotePath"
            result.add(
                TreeNode(
                    id = errNodeId,
                    name = "Gagal terhubung: $msg",
                    path = errNodeId,
                    parentPath = parentNodeId,
                    depth = depth,
                    isDirectory = false,
                    isRestrictedEmpty = true,
                    tailscaleProfileId = profile.id,
                    tailscaleRemotePath = remotePath
                )
            )
        }
    }

    private fun appendTailscaleEntriesInternal(
        result: MutableList<TreeNode>,
        profile: TailscaleDriveProfile,
        entries: List<RemoteFileEntry>,
        parentNodeId: String,
        depth: Int,
        expandedPaths: Set<String>,
        settings: XplorSettings,
        filterQuery: String,
        allowCacheRecurse: Boolean
    ) {
        val visible = entries.filter { entry ->
            (settings.showHiddenFiles || !entry.name.startsWith("."))
        }.let { list ->
            val dirs = list.filter { it.isDirectory }
            val files = list.filter { !it.isDirectory }
            val sortedDirs = if (settings.reverseSort) dirs.sortedByDescending { it.name.lowercase(Locale.ROOT) }
            else dirs.sortedBy { it.name.lowercase(Locale.ROOT) }
            val sortedFiles = when (settings.sortBy) {
                SortBy.NAME -> files.sortedBy { it.name.lowercase(Locale.ROOT) }
                SortBy.SIZE -> files.sortedBy { it.sizeBytes }
                SortBy.EXTENSION -> files.sortedWith(
                    compareBy<RemoteFileEntry> { it.name.substringAfterLast('.', "").lowercase(Locale.ROOT) }
                        .thenBy { it.name.lowercase(Locale.ROOT) }
                )
                SortBy.DATE -> files.sortedBy { it.name.lowercase(Locale.ROOT) }
            }.let { if (settings.reverseSort) it.reversed() else it }
            sortedDirs + sortedFiles
        }

        for (entry in visible) {
            val childId = TailscaleDriveRepository.buildVirtualPath(profile.id, entry.fullPath)
            val childExpanded = entry.isDirectory && (childId in expandedPaths)
            val selfMatches = matchesFilter(entry.name, filterQuery)
            val subEntries = if (entry.isDirectory) {
                TailscaleDriveRepository.peekCachedListing(profile.id, entry.fullPath)
            } else null

            val idx = result.size
            result.add(
                TreeNode(
                    id = childId,
                    name = entry.name,
                    path = childId,
                    parentPath = parentNodeId,
                    depth = depth,
                    isDirectory = entry.isDirectory,
                    isExpanded = childExpanded,
                    sizeBytes = entry.sizeBytes,
                    childDirCount = subEntries?.count { it.isDirectory } ?: 0,
                    childFileCount = subEntries?.count { !it.isDirectory } ?: 0,
                    isHidden = entry.name.startsWith("."),
                    category = if (entry.isDirectory) FileCategory.FOLDER else FileFormatters.categorizeFile(entry.name, false),
                    tailscaleProfileId = profile.id,
                    tailscaleRemotePath = entry.fullPath
                )
            )
            if (childExpanded && depth < MAX_TREE_DEPTH && allowCacheRecurse) {
                appendTailscaleChildrenCached(
                    result = result,
                    profile = profile,
                    remotePath = entry.fullPath,
                    parentNodeId = childId,
                    depth = depth + 1,
                    expandedPaths = expandedPaths,
                    settings = settings,
                    filterQuery = filterQuery
                )
                if (filterQuery.isNotBlank() && !selfMatches && result.size == idx + 1) {
                    result.removeAt(idx)
                }
            } else if (filterQuery.isNotBlank() && !selfMatches) {
                result.removeAt(idx)
            }
        }
    }


    fun isTrashPath(path: String): Boolean {
        if (path == VIRTUAL_TRASH_ID) return true
        val privPath = trashDir.absolutePath
        if (path == privPath || path.startsWith("$privPath${File.separator}")) return true
        for (pub in StorageCleanupManager.collectExistingPublicTrashDirs(context)) {
            val pubPath = pub.absolutePath
            if (path == pubPath || path.startsWith("$pubPath${File.separator}")) return true
        }
        return false
    }

    private fun getInstalledAppsCached(): List<InstalledAppMeta> {
        val now = System.currentTimeMillis()
        val cached = cachedInstalledApps
        if (cached.isNotEmpty() && now - cachedAppsFetchedAtMs < 20_000L) {
            return cached
        }
        val pm = context.packageManager
        val apps = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())

        val mapped = apps.mapNotNull { info ->
            val basePath = info.publicSourceDir ?: info.sourceDir ?: return@mapNotNull null
            val baseFile = File(basePath)
            if (!baseFile.exists()) return@mapNotNull null
            val splits = info.splitPublicSourceDirs?.filter { it.isNotBlank() && File(it).exists() }
                ?: info.splitSourceDirs?.filter { it.isNotBlank() && File(it).exists() }
                ?: emptyList()
            val label = runCatching { pm.getApplicationLabel(info)?.toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: info.packageName
            val pkgInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(info.packageName, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(info.packageName, 0)
                }
            }.getOrNull()
            val totalSize = baseFile.length() + splits.sumOf { runCatching { File(it).length() }.getOrDefault(0L) }
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            InstalledAppMeta(
                label = label,
                packageName = info.packageName,
                versionName = pkgInfo?.versionName,
                apkPath = basePath,
                splitApkPaths = splits,
                sizeBytes = totalSize,
                lastUpdatedMs = pkgInfo?.lastUpdateTime ?: baseFile.lastModified(),
                isSystemApp = isSystem
            )
        }
        cachedInstalledApps = mapped
        cachedAppsFetchedAtMs = now
        return mapped
    }

    private fun appendAppManagerChildren(
        result: MutableList<TreeNode>,
        expandedPaths: Set<String>,
        settings: XplorSettings,
        filterQuery: String
    ) {
        val apps = getInstalledAppsCached()
        val userCount = apps.count { !it.isSystemApp }
        val sysCount = apps.count { it.isSystemApp }

        val userExpanded = VIRTUAL_APPS_USER_ID in expandedPaths || filterQuery.isNotBlank()
        result.add(
            TreeNode(
                id = VIRTUAL_APPS_USER_ID,
                name = if (settings.language == AppLanguage.INDONESIAN) "Aplikasi Pengguna" else "User Apps",
                path = VIRTUAL_APPS_USER_ID,
                parentPath = VIRTUAL_APPS_ID,
                depth = 1,
                isDirectory = true,
                isExpanded = userExpanded,
                childFileCount = userCount,
                category = FileCategory.FOLDER,
                isReadOnly = true
            )
        )
        if (userExpanded) {
            appendInstalledAppGroup(result, isSystem = false, depth = 2, settings = settings, filterQuery = filterQuery)
        }

        val sysExpanded = VIRTUAL_APPS_SYSTEM_ID in expandedPaths
        result.add(
            TreeNode(
                id = VIRTUAL_APPS_SYSTEM_ID,
                name = if (settings.language == AppLanguage.INDONESIAN) "Aplikasi Sistem" else "System Apps",
                path = VIRTUAL_APPS_SYSTEM_ID,
                parentPath = VIRTUAL_APPS_ID,
                depth = 1,
                isDirectory = true,
                isExpanded = sysExpanded,
                childFileCount = sysCount,
                category = FileCategory.FOLDER,
                isReadOnly = true
            )
        )
        if (sysExpanded) {
            appendInstalledAppGroup(result, isSystem = true, depth = 2, settings = settings, filterQuery = filterQuery)
        }
    }

    private fun appendInstalledAppGroup(
        result: MutableList<TreeNode>,
        isSystem: Boolean,
        depth: Int,
        settings: XplorSettings,
        filterQuery: String
    ) {
        val parentId = if (isSystem) VIRTUAL_APPS_SYSTEM_ID else VIRTUAL_APPS_USER_ID
        val filtered = getInstalledAppsCached()
            .asSequence()
            .filter { it.isSystemApp == isSystem }
            .filter {
                filterQuery.isBlank() ||
                    matchesFilter(it.label, filterQuery) ||
                    matchesFilter(it.packageName, filterQuery)
            }
            .toList()
        val sorted = when (settings.sortBy) {
            SortBy.SIZE -> filtered.sortedByDescending { it.sizeBytes }
            SortBy.DATE -> filtered.sortedByDescending { it.lastUpdatedMs }
            else -> filtered.sortedBy { it.label.lowercase(Locale.ROOT) }
        }.let { if (settings.reverseSort) it.reversed() else it }

        for (app in sorted) {
            result.add(
                TreeNode(
                    id = "app::${app.packageName}",
                    name = app.label,
                    path = app.apkPath,
                    parentPath = parentId,
                    depth = depth,
                    isDirectory = false,
                    sizeBytes = app.sizeBytes,
                    lastModified = app.lastUpdatedMs,
                    category = FileCategory.APK,
                    isReadOnly = true,
                    appPackageName = app.packageName,
                    appVersionName = app.versionName
                )
            )
        }
    }

    suspend fun backupAppApk(
        packageName: String,
        destDir: File,
        bundleSplits: Boolean = true
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val meta = getInstalledAppsCached().firstOrNull { it.packageName == packageName }
                ?: error("Paket aplikasi $packageName tidak ditemukan")
            if (!destDir.exists()) destDir.mkdirs()
            val baseFile = File(meta.apkPath)
            if (!baseFile.exists()) error("File APK sumber tidak dapat dibaca")

            if (bundleSplits && meta.splitApkPaths.isNotEmpty()) {
                val outName = buildVersionedApkName(meta.label, meta.versionName, ".apks")
                val target = uniqueDestinationFile(destDir, outName)
                ZipOutputStream(BufferedOutputStream(FileOutputStream(target))).use { zos ->
                    val allParts = listOf(baseFile) + meta.splitApkPaths.map { File(it) }
                    allParts.forEachIndexed { idx, part ->
                        if (part.exists()) {
                            val entryName = if (idx == 0) "base.apk" else part.name
                            zos.putNextEntry(ZipEntry(entryName))
                            FileInputStream(part).use { it.copyTo(zos, bufferSize = 64 * 1024) }
                            zos.closeEntry()
                        }
                    }
                }
                invalidateDirCache(destDir.absolutePath)
                target
            } else {
                val outName = buildVersionedApkName(meta.label, meta.versionName, ".apk")
                val target = uniqueDestinationFile(destDir, outName)
                FileInputStream(baseFile).use { input ->
                    FileOutputStream(target).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                invalidateDirCache(destDir.absolutePath)
                target
            }
        }
    }

    suspend fun listSelectablePathsInDirectory(
        dir: File,
        settings: XplorSettings,
        filterQuery: String = "",
        filesOnly: Boolean = false
    ): Set<String> = withContext(Dispatchers.IO) {
        if (!dir.exists() || !dir.isDirectory) return@withContext emptySet()
        dirCache.remove(dir.absolutePath)
        val listing = getCachedDirListing(dir) ?: return@withContext emptySet()
        val hasQuery = filterQuery.isNotBlank()
        val result = LinkedHashSet<String>(listing.entries.size)
        for (meta in listing.entries) {
            if (!settings.showHiddenFiles && meta.isHidden) continue
            if (filesOnly && meta.isDir) continue
            if (hasQuery && !matchesFilter(meta.name, filterQuery)) continue
            result.add(meta.path)
        }
        result
    }

    suspend fun listSelectableTrashPaths(
        filterQuery: String = "",
        filesOnly: Boolean = false
    ): Set<String> = withContext(Dispatchers.IO) {
        val dirs = buildList {
            add(trashDir)
            StorageCleanupManager.collectExistingPublicTrashDirs(context).forEach { pub ->
                if (pub.absolutePath != trashDir.absolutePath) add(pub)
            }
        }
        val hasQuery = filterQuery.isNotBlank()
        val result = LinkedHashSet<String>()
        for (dir in dirs) {
            dirCache.remove(dir.absolutePath)
            val listing = getCachedDirListing(dir) ?: continue
            for (meta in listing.entries) {
                if (meta.name == ".nomedia") continue
                if (filesOnly && meta.isDir) continue
                if (hasQuery && !matchesFilter(decodeTrashDisplayName(meta.name), filterQuery)) continue
                result.add(meta.path)
            }
        }
        result
    }

    private fun appendFavoritesChildren(
        result: MutableList<TreeNode>,
        settings: XplorSettings,
        filterQuery: String
    ) {
        settings.favorites.forEach { path ->
            val file = File(path)
            if (!file.exists()) return@forEach
            if (!matchesFilter(file.name, filterQuery)) return@forEach
            val isDir = file.isDirectory
            val counts = if (isDir && settings.showFolderDetails) {
                peekCachedChildCounts(file.absolutePath, settings.showHiddenFiles)
            } else 0 to 0
            result.add(
                TreeNode(
                    id = "fav::${file.absolutePath}",
                    name = file.name,
                    path = file.absolutePath,
                    parentPath = file.parent,
                    depth = 1,
                    isDirectory = isDir,
                    sizeBytes = if (isDir) 0L else file.length(),
                    lastModified = file.lastModified(),
                    childDirCount = counts.first,
                    childFileCount = counts.second,
                    isHidden = file.name.startsWith("."),
                    category = FileFormatters.categorizeFile(file.name, isDir),
                    isReadOnly = false
                )
            )
        }
    }

    private fun buildTrashChildren(filterQuery: String): List<TreeNode> {
        val dirs = buildList {
            add(trashDir)
            StorageCleanupManager.collectExistingPublicTrashDirs(context).forEach { pub ->
                if (pub.absolutePath != trashDir.absolutePath) add(pub)
            }
        }
        val combined = mutableListOf<DirChildMeta>()
        for (dir in dirs) {
            val listing = getCachedDirListing(dir) ?: continue
            combined.addAll(listing.entries.filter { it.name != ".nomedia" })
        }
        return combined
            .sortedByDescending { it.lastModified }
            .filter { matchesFilter(it.name, filterQuery) }
            .map { meta ->
                TreeNode(
                    id = "trash::${meta.path}",
                    name = decodeTrashDisplayName(meta.name),
                    path = meta.path,
                    parentPath = meta.file.parentFile?.absolutePath ?: trashDir.absolutePath,
                    depth = 1,
                    isDirectory = meta.isDir,
                    sizeBytes = meta.sizeBytes,
                    lastModified = meta.lastModified,
                    category = FileFormatters.categorizeFile(meta.name, meta.isDir)
                )
            }
    }

    private fun addFileRootSection(
        result: MutableList<TreeNode>,
        rootType: RootSectionType,
        label: String,
        dir: File,
        expandedPaths: Set<String>,
        settings: XplorSettings,
        filterQuery: String
    ) {
        val path = dir.absolutePath
        val isExpanded = path in expandedPaths
        val (free, total) = readStorageSpace(dir)
        val listing = if (isExpanded || settings.showFolderDetails) {
            getCachedDirListing(dir)
        } else {
            dirCache[path]
        }
        val dirCount = if (settings.showFolderDetails && listing != null) {
            if (settings.showHiddenFiles) listing.allDirCount else listing.visibleDirCount
        } else 0
        val fileCount = if (settings.showFolderDetails && listing != null) {
            if (settings.showHiddenFiles) listing.allFileCount else listing.visibleFileCount
        } else 0
        val restricted = listing == null && (isExpanded || !dir.canRead())

        result.add(
            TreeNode(
                id = path,
                name = label,
                path = path,
                parentPath = null,
                depth = 0,
                isDirectory = true,
                isRootSection = true,
                rootType = rootType,
                isExpanded = isExpanded,
                childDirCount = dirCount,
                childFileCount = fileCount,
                freeSpaceBytes = free,
                totalSpaceBytes = total,
                isReadOnly = listing?.isReadOnly ?: !dir.canWrite(),
                isRestrictedEmpty = restricted
            )
        )

        if (isExpanded) {
            appendFileChildren(
                result = result,
                dir = dir,
                depth = 1,
                expandedPaths = expandedPaths,
                settings = settings,
                filterQuery = filterQuery
            )
        }
    }

    private fun appendFileChildren(
        result: MutableList<TreeNode>,
        dir: File,
        depth: Int,
        expandedPaths: Set<String>,
        settings: XplorSettings,
        filterQuery: String
    ) {
        if (depth > MAX_TREE_DEPTH) return
        val listing = getCachedDirListing(dir)

        if (listing == null) {
            result.add(
                TreeNode(
                    id = "restricted::${dir.absolutePath}",
                    name = "",
                    path = dir.absolutePath,
                    parentPath = dir.absolutePath,
                    depth = depth,
                    isDirectory = false,
                    isRestrictedEmpty = true
                )
            )
            return
        }

        val dirPath = dir.absolutePath
        val dirReadOnly = listing.isReadOnly
        val hasQuery = filterQuery.isNotBlank()
        val dirsList = ArrayList<DirChildMeta>()
        val filesList = ArrayList<DirChildMeta>()

        for (meta in listing.entries) {
            if (!settings.showHiddenFiles && meta.isHidden) continue
            if (hasQuery && !matchesFilter(meta.name, filterQuery) && !(meta.isDir && meta.path in expandedPaths)) {
                continue
            }
            if (meta.isDir) {
                dirsList.add(meta)
            } else {
                filesList.add(meta)
            }
        }

        val sortedDirs = sortDirMeta(dirsList, settings)
        val sortedFiles = sortFileMeta(filesList, settings)

        for (meta in sortedDirs) {
            val childExpanded = meta.path in expandedPaths
            val (dc, fc) = if (settings.showFolderDetails) {
                peekCachedChildCounts(meta.path, settings.showHiddenFiles)
            } else 0 to 0

            result.add(
                TreeNode(
                    id = meta.path,
                    name = meta.name,
                    path = meta.path,
                    parentPath = dirPath,
                    depth = depth,
                    isDirectory = true,
                    isExpanded = childExpanded,
                    lastModified = meta.lastModified,
                    childDirCount = dc,
                    childFileCount = fc,
                    isHidden = meta.isHidden,
                    category = FileCategory.FOLDER,
                    isReadOnly = dirReadOnly
                )
            )
            if (childExpanded) {
                appendFileChildren(result, meta.file, depth + 1, expandedPaths, settings, filterQuery)
            }
        }

        for (meta in sortedFiles) {
            val isArchiveRoot = ArchiveEngine.isBrowsableArchiveFile(meta.name, settings.openApkAsZip)
            val archiveExpanded = isArchiveRoot && meta.path in expandedPaths
            val cachedListing = if (isArchiveRoot) {
                ArchiveEngine.peekCachedListing(meta.file, getArchivePassword(meta.path))
            } else null
            val (arcDirCount, arcFileCount) = if (cachedListing != null && settings.showFolderDetails) {
                val (d, f) = ArchiveEngine.listImmediateChildren(cachedListing, "")
                d.size to f.size
            } else 0 to 0

            result.add(
                TreeNode(
                    id = meta.path,
                    name = meta.name,
                    path = meta.path,
                    parentPath = dirPath,
                    depth = depth,
                    isDirectory = false,
                    isExpanded = archiveExpanded,
                    sizeBytes = meta.sizeBytes,
                    lastModified = meta.lastModified,
                    childDirCount = arcDirCount,
                    childFileCount = arcFileCount,
                    isHidden = meta.isHidden,
                    category = FileFormatters.categorizeFile(meta.name, false),
                    isReadOnly = dirReadOnly,
                    isArchiveRoot = isArchiveRoot
                )
            )
            if (archiveExpanded && cachedListing != null) {
                appendArchiveChildren(
                    result = result,
                    archiveFile = meta.file,
                    listing = cachedListing,
                    parentRelDir = "",
                    parentNodeId = meta.path,
                    depth = depth + 1,
                    expandedPaths = expandedPaths,
                    settings = settings,
                    filterQuery = filterQuery
                )
            }
        }
    }

    private fun appendArchiveChildren(
        result: MutableList<TreeNode>,
        archiveFile: File,
        listing: ArchiveListing,
        parentRelDir: String,
        parentNodeId: String,
        depth: Int,
        expandedPaths: Set<String>,
        settings: XplorSettings,
        filterQuery: String
    ) {
        if (depth > MAX_TREE_DEPTH) return
        val archivePath = archiveFile.absolutePath
        val archiveLastMod = archiveFile.lastModified()
        val hasQuery = filterQuery.isNotBlank()
        val (rawDirs, rawFiles) = ArchiveEngine.listImmediateChildren(listing, parentRelDir)

        val filteredDirs = rawDirs.filter { dir ->
            val nodeId = "archive://${archivePath}::${dir.relPath}"
            (settings.showHiddenFiles || !dir.name.startsWith(".")) &&
                (!hasQuery || matchesFilter(dir.name, filterQuery) || nodeId in expandedPaths)
        }.let { list ->
            val cmp = Comparator<ArchiveEngine.ArchiveVirtualDir> { a, b ->
                a.name.lowercase(Locale.ROOT).compareTo(b.name.lowercase(Locale.ROOT))
            }
            if (settings.reverseSort) list.sortedWith(cmp.reversed()) else list.sortedWith(cmp)
        }

        val filteredFiles = rawFiles.filter { entry ->
            val fileName = entry.name.replace('\\', '/').trim('/').substringAfterLast('/')
            (settings.showHiddenFiles || !fileName.startsWith(".")) &&
                (!hasQuery || matchesFilter(fileName, filterQuery))
        }.let { list ->
            val cmp = Comparator<ArchiveEntryInfo> { a, b ->
                val aName = a.name.replace('\\', '/').trim('/').substringAfterLast('/')
                val bName = b.name.replace('\\', '/').trim('/').substringAfterLast('/')
                when (settings.sortBy) {
                    SortBy.NAME -> aName.lowercase(Locale.ROOT).compareTo(bName.lowercase(Locale.ROOT))
                    SortBy.EXTENSION -> {
                        val extCmp = aName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                            .compareTo(bName.substringAfterLast('.', "").lowercase(Locale.ROOT))
                        if (extCmp != 0) extCmp else aName.lowercase(Locale.ROOT).compareTo(bName.lowercase(Locale.ROOT))
                    }
                    SortBy.SIZE -> a.uncompressedSize.compareTo(b.uncompressedSize)
                    SortBy.DATE -> aName.lowercase(Locale.ROOT).compareTo(bName.lowercase(Locale.ROOT))
                }
            }
            if (settings.reverseSort) list.sortedWith(cmp.reversed()) else list.sortedWith(cmp)
        }

        for (dir in filteredDirs) {
            val nodeId = "archive://${archivePath}::${dir.relPath}"
            val dirExpanded = nodeId in expandedPaths
            result.add(
                TreeNode(
                    id = nodeId,
                    name = dir.name,
                    path = nodeId,
                    parentPath = parentNodeId,
                    depth = depth,
                    isDirectory = true,
                    isExpanded = dirExpanded,
                    lastModified = archiveLastMod,
                    childDirCount = if (settings.showFolderDetails) dir.childDirCount else 0,
                    childFileCount = if (settings.showFolderDetails) dir.childFileCount else 0,
                    isHidden = dir.name.startsWith("."),
                    category = FileCategory.FOLDER,
                    isReadOnly = true,
                    archiveFilePath = archivePath,
                    archiveEntryPath = dir.relPath
                )
            )
            if (dirExpanded) {
                appendArchiveChildren(
                    result = result,
                    archiveFile = archiveFile,
                    listing = listing,
                    parentRelDir = dir.relPath,
                    parentNodeId = nodeId,
                    depth = depth + 1,
                    expandedPaths = expandedPaths,
                    settings = settings,
                    filterQuery = filterQuery
                )
            }
        }

        for (entry in filteredFiles) {
            val normRel = entry.name.replace('\\', '/').trim('/')
            val fileName = normRel.substringAfterLast('/')
            val nodeId = "archive://${archivePath}::${normRel}"
            result.add(
                TreeNode(
                    id = nodeId,
                    name = fileName,
                    path = nodeId,
                    parentPath = parentNodeId,
                    depth = depth,
                    isDirectory = false,
                    sizeBytes = entry.uncompressedSize,
                    lastModified = archiveLastMod,
                    isHidden = fileName.startsWith("."),
                    category = FileFormatters.categorizeFile(fileName, false),
                    isReadOnly = true,
                    archiveFilePath = archivePath,
                    archiveEntryPath = normRel,
                    archiveEntryInfo = entry
                )
            )
        }
    }

    private fun appendSafChildren(
        result: MutableList<TreeNode>,
        treeUri: Uri,
        parentDocId: String,
        parentNodeId: String,
        depth: Int,
        expandedPaths: Set<String>,
        settings: XplorSettings,
        filterQuery: String
    ) {
        if (depth > MAX_TREE_DEPTH) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        val entries = mutableListOf<TreeNode>()
        try {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: docId else docId
                    if (!settings.showHiddenFiles && name.startsWith(".")) continue
                    if (!matchesFilter(name, filterQuery)) continue
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                    val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                    val nodeId = "saf://${treeUri}::${docId}"

                    entries.add(
                        TreeNode(
                            id = nodeId,
                            name = name,
                            path = nodeId,
                            parentPath = parentNodeId,
                            depth = depth,
                            isDirectory = isDir,
                            isExpanded = isDir && nodeId in expandedPaths,
                            sizeBytes = if (isDir) 0L else size,
                            lastModified = mod,
                            isHidden = name.startsWith("."),
                            category = FileFormatters.categorizeFile(name, isDir),
                            safTreeUri = treeUri.toString(),
                            safDocumentId = docId
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            return
        }

        val sorted = entries.sortedWith(
            compareByDescending<TreeNode> { it.isDirectory }
                .thenBy { it.name.lowercase(Locale.ROOT) }
        )

        for (node in sorted) {
            result.add(node)
            if (node.isDirectory && node.isExpanded && node.safDocumentId != null) {
                appendSafChildren(
                    result = result,
                    treeUri = treeUri,
                    parentDocId = node.safDocumentId,
                    parentNodeId = node.id,
                    depth = depth + 1,
                    expandedPaths = expandedPaths,
                    settings = settings,
                    filterQuery = filterQuery
                )
            }
        }
    }

    private fun sortDirMeta(dirs: List<DirChildMeta>, settings: XplorSettings): List<DirChildMeta> {
        val comparator = when (settings.folderSortBy) {
            FolderSortBy.NAME -> compareBy<DirChildMeta> { it.lowerName }
            FolderSortBy.DATE -> compareByDescending<DirChildMeta> { it.lastModified }
                .thenBy { it.lowerName }
            FolderSortBy.SIZE -> compareByDescending<DirChildMeta> {
                val c = dirCache[it.path]
                if (c != null) c.allDirCount + c.allFileCount else 0
            }.thenBy { it.lowerName }
        }
        val sorted = dirs.sortedWith(comparator)
        return if (settings.reverseSort) sorted.reversed() else sorted
    }

    private fun sortFileMeta(files: List<DirChildMeta>, settings: XplorSettings): List<DirChildMeta> {
        val comparator = when (settings.sortBy) {
            SortBy.NAME -> compareBy<DirChildMeta> { it.lowerName }
            SortBy.EXTENSION -> compareBy<DirChildMeta>({ it.extLower }, { it.lowerName })
            SortBy.SIZE -> compareByDescending<DirChildMeta> { it.sizeBytes }
                .thenBy { it.lowerName }
            SortBy.DATE -> compareByDescending<DirChildMeta> { it.lastModified }
                .thenBy { it.lowerName }
        }
        val sorted = files.sortedWith(comparator)
        return if (settings.reverseSort) sorted.reversed() else sorted
    }

    suspend fun stageSafFileToCache(
        treeUri: Uri,
        docId: String,
        displayName: String,
        sizeBytes: Long = 0L,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val cacheDir = File(context.cacheDir, "saf_open").apply { if (!exists()) mkdirs() }
        val safeName = sanitizeDisplayFilename(displayName).ifBlank { "file_${System.currentTimeMillis()}" }
        val outFile = File(cacheDir, safeName)
        try {
            val resolvedSize = if (sizeBytes > 0L) sizeBytes else resolveUriSize(docUri)
            val tracker = TransferTracker(
                totalFiles = 1,
                totalBytes = resolvedSize,
                onProgress = onProgress
            )
            tracker.emit(displayName, force = true)
            val buffer = ByteArray(65_536)
            context.contentResolver.openInputStream(docUri)?.use { input ->
                BufferedOutputStream(FileOutputStream(outFile), 65_536).use { output ->
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, read)
                        tracker.onBytes(read.toLong(), displayName)
                    }
                    output.flush()
                }
            } ?: error("File SAF tidak dapat dibaca")
            tracker.emitFinal(displayName)
            StorageCleanupManager.trimDirectoryToBudget(cacheDir, preserveFile = outFile)
            Result.success(outFile)
        } catch (e: CancellationException) {
            runCatching { outFile.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { outFile.delete() }
            Result.failure(t)
        }
    }

    suspend fun copySafFileToDestination(
        treeUri: Uri,
        docId: String,
        displayName: String,
        sizeBytes: Long,
        destination: TransferDestination,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<CopyOutcome> = withContext(Dispatchers.IO) {
        try {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val effectiveDest = ensureWritableTransferDestination(destination, preferDownloadsFallback = false)
            val tracker = TransferTracker(
                totalFiles = 1,
                totalBytes = sizeBytes.coerceAtLeast(0L),
                onProgress = onProgress
            )
            val safeName = sanitizeDisplayFilename(displayName).ifBlank { "file_${System.currentTimeMillis()}" }
            tracker.emit(safeName, force = true)

            suspend fun copyStream(output: OutputStream, name: String) {
                val buffer = ByteArray(32_768)
                context.contentResolver.openInputStream(docUri)?.use { input ->
                    BufferedOutputStream(output, 32_768).use { bos ->
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            currentCoroutineContext().ensureActive()
                            bos.write(buffer, 0, read)
                            tracker.onBytes(read.toLong(), name)
                        }
                        bos.flush()
                    }
                } ?: error("File SAF tidak dapat dibaca")
                tracker.onFileCompleted(name)
            }

            val savedName = when (effectiveDest) {
                is TransferDestination.LocalDir -> {
                    if (!effectiveDest.dir.exists()) effectiveDest.dir.mkdirs()
                    val destFile = uniqueDestinationFile(effectiveDest.dir, safeName)
                    try {
                        FileOutputStream(destFile).use { copyStream(it, destFile.name) }
                        destFile.name
                    } catch (e: CancellationException) {
                        destFile.delete()
                        throw e
                    }
                }
                is TransferDestination.SafDir -> {
                    val (uri, out) = openSafFileOutput(effectiveDest.treeUri, effectiveDest.parentDocId, safeName)
                    try {
                        out.use { copyStream(it, safeName) }
                        safeName
                    } catch (e: CancellationException) {
                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                        throw e
                    }
                }
                is TransferDestination.MediaStoreDownloads -> {
                    val opened = openMediaStoreDownloadOutput(safeName, effectiveDest.relativeSubPath)
                    if (opened != null) {
                        val (uri, out) = opened
                        try {
                            out.use { copyStream(it, safeName) }
                            finalizeMediaStoreDownload(uri, success = true)
                            safeName
                        } catch (e: CancellationException) {
                            finalizeMediaStoreDownload(uri, success = false)
                            throw e
                        }
                    } else {
                        val fallbackDir = File(workspaceRoot, "Downloads").apply { if (!exists()) mkdirs() }
                        val destFile = uniqueDestinationFile(fallbackDir, safeName)
                        FileOutputStream(destFile).use { copyStream(it, destFile.name) }
                        destFile.name
                    }
                }
            }
            tracker.emitFinal(savedName)
            Result.success(
                CopyOutcome(
                    itemCount = 1,
                    lastFileName = savedName,
                    destinationLabel = effectiveDest.displayName,
                    localDestDir = (effectiveDest as? TransferDestination.LocalDir)?.dir
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun matchesFilter(name: String, query: String): Boolean {
        if (query.isBlank()) return true
        return name.contains(query.trim(), ignoreCase = true)
    }


    suspend fun resolveWritableDestination(
        focusedPath: String,
        paneNodes: List<TreeNode>,
        preferDownloadsFallback: Boolean = false
    ): TransferDestination = withContext(Dispatchers.IO) {
        // 1. SAF mounted folder target
        if (focusedPath.startsWith("saf://")) {
            val focusedNode = paneNodes.firstOrNull { it.path == focusedPath || it.id == focusedPath }
            val treeUriStr = focusedNode?.safTreeUri
                ?: focusedPath.removePrefix("saf://").substringBefore("::")
            val treeUri = runCatching { Uri.parse(treeUriStr) }.getOrNull()
            if (treeUri != null) {
                val targetDocId = when {
                    focusedNode != null && focusedNode.isDirectory && !focusedNode.safDocumentId.isNullOrBlank() ->
                        focusedNode.safDocumentId
                    focusedNode != null && !focusedNode.isDirectory && !focusedNode.parentPath.isNullOrBlank() -> {
                        val parentNode = paneNodes.firstOrNull {
                            it.id == focusedNode.parentPath || it.path == focusedNode.parentPath
                        }
                        parentNode?.safDocumentId
                            ?: runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                    }
                    focusedPath.contains("::") -> focusedPath.substringAfter("::")
                    else -> runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                }
                if (!targetDocId.isNullOrBlank()) {
                    val label = when {
                        focusedNode != null && focusedNode.isDirectory -> focusedNode.name
                        focusedNode != null && !focusedNode.parentPath.isNullOrBlank() ->
                            paneNodes.firstOrNull { it.id == focusedNode.parentPath }?.name
                                ?: openSafDocumentDisplayName(treeUri)
                        else -> openSafDocumentDisplayName(treeUri)
                    }
                    return@withContext TransferDestination.SafDir(
                        treeUri = treeUri,
                        parentDocId = targetDocId,
                        displayName = label
                    )
                }
            }
        }

        // 2. Local filesystem target
        if (focusedPath.isNotBlank() && !isVirtualPath(focusedPath)) {
            val f = File(focusedPath)
            val candidate = when {
                f.exists() && f.isDirectory -> f
                f.exists() -> f.parentFile
                else -> null
            }
            if (candidate != null) {
                if (canActuallyWriteToDir(candidate)) {
                    return@withContext TransferDestination.LocalDir(candidate)
                }
                // Scoped Storage on Android 10+: redirect shared storage writes to MediaStore Downloads
                val extRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
                if (extRoot != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val extCanon = runCatching { extRoot.canonicalPath }.getOrDefault(extRoot.absolutePath)
                    val candCanon = runCatching { candidate.canonicalPath }.getOrDefault(candidate.absolutePath)
                    if (candCanon == extCanon || candCanon.startsWith("$extCanon${File.separator}")) {
                        val relFromExt = candCanon.removePrefix(extCanon).trimStart(File.separatorChar)
                        val lowerRel = relFromExt.lowercase(Locale.ROOT)
                        val subUnderDownloads = when {
                            relFromExt.isBlank() -> ""
                            lowerRel == "download" || lowerRel == "downloads" -> ""
                            lowerRel.startsWith("download/") -> relFromExt.substring("download/".length)
                            lowerRel.startsWith("downloads/") -> relFromExt.substring("downloads/".length)
                            else -> relFromExt
                        }
                        val label = if (subUnderDownloads.isBlank()) "Download" else "Download/$subUnderDownloads"
                        return@withContext TransferDestination.MediaStoreDownloads(
                            relativeSubPath = subUnderDownloads,
                            displayName = label
                        )
                    }
                }
            }
        }

        // 3. Guaranteed writable storage fallback: prefer public Downloads so app "Data pengguna" doesn't bloat
        val publicDl = StorageCleanupManager.getPublicDownloadDirOrNull()
        val fallbackDir = when {
            publicDl != null -> publicDl
            preferDownloadsFallback -> File(workspaceRoot, "Downloads").apply { if (!exists()) mkdirs() }
            else -> workspaceRoot.apply { if (!exists()) mkdirs() }
        }
        TransferDestination.LocalDir(fallbackDir)
    }

    private fun canActuallyWriteToDir(dir: File): Boolean {
        if (!dir.exists() && !dir.mkdirs()) return false
        if (!dir.isDirectory) return false
        val probe = File(dir, ".xplor_write_probe_${System.nanoTime()}")
        return try {
            if (probe.createNewFile()) {
                probe.delete()
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }


    private fun ensureWritableTransferDestination(
        destination: TransferDestination,
        preferDownloadsFallback: Boolean
    ): TransferDestination {
        return when (destination) {
            is TransferDestination.LocalDir -> {
                if (canActuallyWriteToDir(destination.dir)) {
                    destination
                } else {
                    val publicDl = StorageCleanupManager.getPublicDownloadDirOrNull()
                    val fallback = when {
                        publicDl != null -> publicDl
                        preferDownloadsFallback -> File(workspaceRoot, "Downloads").apply { if (!exists()) mkdirs() }
                        else -> workspaceRoot.apply { if (!exists()) mkdirs() }
                    }
                    TransferDestination.LocalDir(fallback)
                }
            }
            else -> destination
        }
    }

    private fun resolveApkCopyFileName(src: File): String {
        if (!src.isFile || !src.name.lowercase(Locale.ROOT).endsWith(".apk")) return src.name
        val matchedApp = cachedInstalledApps.firstOrNull { it.apkPath == src.absolutePath }
        if (matchedApp != null) {
            return buildVersionedApkName(matchedApp.label, matchedApp.versionName, ".apk")
        }
        return src.name
    }

    private fun buildVersionedApkName(baseName: String, versionName: String?, extension: String): String {
        val cleanBase = sanitizeDisplayFilename(baseName).ifBlank { "app" }
        val cleanVersion = versionName
            ?.trim()
            ?.removePrefix("v")
            ?.removePrefix("V")
            ?.let { sanitizeDisplayFilename(it) }
            .orEmpty()
        if (cleanVersion.isBlank()) return "$cleanBase$extension"

        val lowerBase = cleanBase.lowercase(Locale.ROOT)
        val lowerVer = cleanVersion.lowercase(Locale.ROOT)
        val alreadyHasVersion = lowerBase.endsWith(" v$lowerVer") ||
            lowerBase.endsWith("_v$lowerVer") ||
            lowerBase.endsWith("-v$lowerVer") ||
            lowerBase.endsWith(" $lowerVer") ||
            lowerBase.endsWith("_$lowerVer")
        return if (alreadyHasVersion) {
            "$cleanBase$extension"
        } else {
            "$cleanBase v$cleanVersion$extension"
        }
    }

    private fun sanitizeDisplayFilename(raw: String): String {
        return raw.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun scanRecentFiles(showHidden: Boolean, limit: Int): List<File> {
        val collected = mutableListOf<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > 4 || collected.size > 150) return
            val children = try {
                dir.listFiles()
            } catch (_: Throwable) {
                null
            } ?: return
            for (c in children) {
                if (c.name == TRASH_DIR_NAME) continue
                if (!showHidden && c.name.startsWith(".")) continue
                if (c.isDirectory) {
                    walk(c, depth + 1)
                } else {
                    collected.add(c)
                }
            }
        }
        walk(workspaceRoot, 0)
        return collected.sortedByDescending { it.lastModified() }.take(limit.coerceIn(5, 100))
    }

    suspend fun createFolder(parentDir: File, name: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = sanitizeName(name)
            val target = File(parentDir, cleanName)
            if (target.exists()) error("Folder sudah ada: $cleanName")
            if (!target.mkdirs()) error("Gagal membuat folder: $cleanName")
            target
        }
    }

    suspend fun createTextFile(
        parentDir: File,
        name: String,
        initialContent: String = "",
        encoding: String = "UTF-8"
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = sanitizeName(name)
            val target = File(parentDir, cleanName)
            if (target.exists()) error("File sudah ada: $cleanName")
            val charset = runCatching { Charset.forName(encoding) }.getOrDefault(Charsets.UTF_8)
            target.writeText(initialContent, charset)
            target
        }
    }

    suspend fun readTextFile(file: File, encoding: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (file.length() > 2 * 1024 * 1024) {
                error("File terlalu besar untuk editor teks (> 2 MB)")
            }
            val charset = runCatching { Charset.forName(encoding) }.getOrDefault(Charsets.UTF_8)
            file.readText(charset)
        }
    }

    suspend fun writeTextFile(file: File, content: String, encoding: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val charset = runCatching { Charset.forName(encoding) }.getOrDefault(Charsets.UTF_8)
                file.writeText(content, charset)
            }
        }

    suspend fun renameItem(file: File, newName: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = sanitizeName(newName)
            val parent = file.parentFile ?: error("Direktori induk tidak ditemukan")
            val dest = File(parent, cleanName)
            if (dest.exists()) error("Nama sudah digunakan: $cleanName")
            if (!file.renameTo(dest)) error("Gagal mengganti nama")
            dest
        }
    }

    suspend fun toggleHideItem(file: File): Result<File> = withContext(Dispatchers.IO) {
        val newName = if (file.name.startsWith(".")) {
            file.name.removePrefix(".")
        } else {
            ".${file.name}"
        }
        renameItem(file, newName)
    }

    suspend fun duplicateItem(
        file: File,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<File> = withContext(HardwareIoEngine.dispatcher) {
        var dest: File? = null
        try {
            if (!file.exists()) error("File tidak ditemukan")
            val parent = file.parentFile ?: error("Direktori induk tidak ditemukan")
            val target = uniqueDestinationFile(parent, file.name)
            dest = target
            val (totalFiles, totalBytes) = measureSourcesTotals(listOf(file))
            val tracker = TransferTracker(
                totalFiles = totalFiles.coerceAtLeast(1),
                totalBytes = totalBytes,
                onProgress = onProgress
            )
            tracker.emit(file.name, force = true)
            copyRecursivelyWithProgress(file, target, tracker)
            tracker.emitFinal(target.name)
            Result.success(target)
        } catch (e: CancellationException) {
            dest?.let { runCatching { HardwareIoEngine.deleteTreeHardwareFast(it) } }
            throw e
        } catch (t: Throwable) {
            dest?.let { runCatching { HardwareIoEngine.deleteTreeHardwareFast(it) } }
            Result.failure(t)
        }
    }

    suspend fun copyItems(
        sources: List<File>,
        destination: TransferDestination,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<CopyOutcome> = withContext(HardwareIoEngine.dispatcher) {
        try {
            val validSources = sources.filter { it.exists() }
            if (validSources.isEmpty()) error("Tidak ada file sumber yang valid")
            val (totalFiles, totalBytes) = measureSourcesTotals(validSources)
            val tracker = TransferTracker(
                totalFiles = totalFiles.coerceAtLeast(validSources.size.coerceAtLeast(1)),
                totalBytes = totalBytes,
                onProgress = onProgress
            )
            val effectiveDest = ensureWritableTransferDestination(destination, preferDownloadsFallback = false)
            val firstTargetName = validSources.firstOrNull()?.let { resolveApkCopyFileName(it) }.orEmpty()
            tracker.emit(firstTargetName, force = true)

            var count = 0
            var lastName = firstTargetName
            for (src in validSources) {
                currentCoroutineContext().ensureActive()
                val targetFileName = resolveApkCopyFileName(src)
                lastName = targetFileName
                when (effectiveDest) {
                    is TransferDestination.LocalDir -> {
                        if (!effectiveDest.dir.exists()) effectiveDest.dir.mkdirs()
                        if (src.isDirectory && effectiveDest.dir.canonicalPath.startsWith(src.canonicalPath + File.separator)) {
                            error("Tidak dapat menyalin folder ke dalam dirinya sendiri")
                        }
                        val dest = uniqueDestinationFile(effectiveDest.dir, targetFileName)
                        lastName = dest.name
                        copyRecursivelyWithProgress(src, dest, tracker)
                    }
                    is TransferDestination.SafDir -> {
                        copyRecursivelyToSaf(
                            source = src,
                            desiredName = targetFileName,
                            treeUri = effectiveDest.treeUri,
                            parentDocId = effectiveDest.parentDocId,
                            tracker = tracker
                        )
                    }
                    is TransferDestination.MediaStoreDownloads -> {
                        copyRecursivelyToMediaStore(
                            source = src,
                            desiredName = targetFileName,
                            relativeSubPath = effectiveDest.relativeSubPath,
                            tracker = tracker
                        )
                    }
                }
                count++
            }
            tracker.emitFinal(lastName)
            Result.success(
                CopyOutcome(
                    itemCount = count,
                    lastFileName = lastName,
                    destinationLabel = effectiveDest.displayName,
                    localDestDir = (effectiveDest as? TransferDestination.LocalDir)?.dir
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun moveItems(
        sources: List<File>,
        targetDir: File,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<Int> = withContext(HardwareIoEngine.dispatcher) {
        try {
            if (!targetDir.exists() || !targetDir.isDirectory) error("Folder tujuan tidak valid")
            val validSources = sources.filter {
                it.exists() && it.parentFile?.canonicalPath != targetDir.canonicalPath
            }
            if (validSources.isEmpty()) return@withContext Result.success(0)

            // Fast-path check: if all items share the same mounted filesystem (`st_dev`),
            // skip deep recursive directory size scanning so `Os.rename()` finishes in < 2 ms!
            val allSameFs = validSources.all { HardwareIoEngine.isSameFileSystem(it, targetDir) }
            val (totalFiles, totalBytes) = if (allSameFs) {
                validSources.size to validSources.sumOf { if (it.isDirectory) 0L else it.length().coerceAtLeast(0L) }
            } else {
                measureSourcesTotals(validSources)
            }

            val tracker = TransferTracker(
                totalFiles = totalFiles.coerceAtLeast(validSources.size.coerceAtLeast(1)),
                totalBytes = totalBytes,
                onProgress = onProgress
            )
            tracker.emit(validSources.firstOrNull()?.name.orEmpty(), force = true)
            var count = 0
            for (src in validSources) {
                currentCoroutineContext().ensureActive()
                if (src.isDirectory && targetDir.canonicalPath.startsWith(src.canonicalPath + File.separator)) {
                    error("Tidak dapat memindahkan folder ke dalam dirinya sendiri")
                }
                val dest = uniqueDestinationFile(targetDir, src.name)
                if (HardwareIoEngine.tryAtomicMove(src, dest)) {
                    val movedBytes = if (dest.isDirectory) 0L else dest.length().coerceAtLeast(0L)
                    tracker.onInstantTransfer(1, movedBytes, dest.name)
                } else {
                    copyRecursivelyWithProgress(src, dest, tracker)
                    HardwareIoEngine.deleteTreeHardwareFast(src)
                }
                count++
            }
            tracker.emitFinal(validSources.lastOrNull()?.name.orEmpty())
            Result.success(count)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun deleteItems(
        sources: List<File>,
        useTrash: Boolean,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<Int> =
        withContext(HardwareIoEngine.dispatcher) {
            try {
                // Deduplicate and drop children whose parent folder is already scheduled for deletion
                val uniqueFiles = sources
                    .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
                    .sortedBy { it.absolutePath.length }

                val normalizedTargets = mutableListOf<File>()
                val acceptedPrefixes = mutableListOf<String>()
                for (f in uniqueFiles) {
                    val path = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                    if (acceptedPrefixes.any { prefix -> path.startsWith("$prefix/") }) {
                        continue
                    }
                    normalizedTargets.add(f)
                    if (f.isDirectory) acceptedPrefixes.add(path)
                }

                val existingTargets = normalizedTargets.filter { it.exists() }
                if (existingTargets.isEmpty()) return@withContext Result.success(0)

                val knownTrashCanonicals = buildSet {
                    add(runCatching { trashDir.canonicalPath }.getOrDefault(trashDir.absolutePath))
                    StorageCleanupManager.collectExistingPublicTrashDirs(context).forEach { dir ->
                        add(runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath))
                    }
                }

                // For instant same-volume Move-to-Trash, avoid expensive deep recursive tree walks
                // up front; only walk deeply when permanently deleting folders.
                val needsDeepMeasure = !useTrash && existingTargets.any { it.isDirectory }
                val (totalFiles, totalBytes) = if (needsDeepMeasure) {
                    measureSourcesTotals(existingTargets)
                } else {
                    existingTargets.size to existingTargets.sumOf {
                        if (it.isDirectory) 0L else it.length().coerceAtLeast(0L)
                    }
                }

                val tracker = TransferTracker(
                    totalFiles = totalFiles.coerceAtLeast(existingTargets.size.coerceAtLeast(1)),
                    totalBytes = totalBytes,
                    onProgress = onProgress
                )
                tracker.emit(existingTargets.firstOrNull()?.name.orEmpty(), force = true)

                var count = 0
                var lastError: Throwable? = null

                existingTargets.forEachIndexed { idx, src ->
                    currentCoroutineContext().ensureActive()
                    try {
                        if (!src.exists()) return@forEachIndexed
                        val parentCanonical = src.parentFile?.let {
                            runCatching { it.canonicalPath }.getOrDefault(it.absolutePath)
                        }
                        val alreadyInTrash = parentCanonical != null && parentCanonical in knownTrashCanonicals

                        if (useTrash && !alreadyInTrash) {
                            val candidates = StorageCleanupManager.resolveTrashCandidatesFor(
                                source = src,
                                privateTrashDir = trashDir,
                                workspaceRoot = workspaceRoot
                            )
                            val rawStamped = "${System.currentTimeMillis()}_${idx}__${src.name}"
                            val safeStamped = HardwareIoEngine.clampFileNameLength(rawStamped)
                            val itemBytes = if (src.isDirectory) 0L else src.length().coerceAtLeast(0L)

                            // 1. Try O(1) instant atomic Os.rename() on every same-volume candidate trash dir first
                            var movedAtomically = false
                            for (candidateDir in candidates) {
                                if (!candidateDir.exists()) candidateDir.mkdirs()
                                val trashDest = uniqueDestinationFile(candidateDir, safeStamped)
                                if (HardwareIoEngine.tryAtomicMove(src, trashDest)) {
                                    tracker.onInstantTransfer(1, itemBytes, src.name)
                                    movedAtomically = true
                                    count++
                                    break
                                }
                            }

                            // 2. Fallback only if truly cross-device/restricted: hardware-accelerated zero-copy + fast unlink
                            if (!movedAtomically) {
                                val fallbackDir = candidates.firstOrNull() ?: trashDir
                                if (!fallbackDir.exists()) fallbackDir.mkdirs()
                                val trashDest = uniqueDestinationFile(fallbackDir, safeStamped)
                                try {
                                    copyRecursivelyWithProgress(src, trashDest, tracker)
                                } catch (ce: CancellationException) {
                                    runCatching { HardwareIoEngine.deleteTreeHardwareFast(trashDest) }
                                    throw ce
                                }
                                val deletedOriginal = HardwareIoEngine.deleteTreeHardwareFast(src) || !src.exists()
                                if (deletedOriginal) {
                                    count++
                                } else {
                                    runCatching { HardwareIoEngine.deleteTreeHardwareFast(trashDest) }
                                    lastError = IllegalStateException("Tidak dapat menghapus ${src.name} (izin ditolak)")
                                }
                            }
                        } else {
                            val deleted = HardwareIoEngine.deleteTreeHardwareFast(src) { filesDel, bytesDel, name ->
                                tracker.onInstantTransfer(filesDel, bytesDel, name)
                            } || !src.exists()
                            if (deleted) {
                                count++
                            } else {
                                lastError = IllegalStateException("Tidak dapat menghapus ${src.name} (izin ditolak)")
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        lastError = e
                    }
                }

                // Keep app-private trash strictly bounded so Android "Data pengguna" stays small
                StorageCleanupManager.trimDirectoryToBudget(
                    dir = trashDir,
                    maxBytes = 150L * 1024L * 1024L,
                    maxAgeMs = 3L * 24L * 60L * 60L * 1000L
                )

                if (count == 0 && existingTargets.isNotEmpty() && lastError != null) {
                    throw lastError!!
                }
                tracker.emitFinal(existingTargets.lastOrNull()?.name.orEmpty())
                Result.success(count)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    suspend fun restoreFromTrash(
        trashItem: File,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<File> = withContext(HardwareIoEngine.dispatcher) {
        var dest: File? = null
        try {
            if (!trashItem.exists()) error("Item sampah tidak ditemukan")
            val restoredName = decodeTrashDisplayName(trashItem.name)
            val parentDir = trashItem.parentFile
            val privTrashCanon = runCatching { trashDir.canonicalPath }.getOrDefault(trashDir.absolutePath)
            val parentCanon = parentDir?.let { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }

            // Restore onto the SAME storage volume so `Os.rename()` is instant (< 1 ms)
            val restoreParent = when {
                parentCanon == privTrashCanon -> workspaceRoot
                parentDir != null && parentDir.parentFile != null &&
                    !HardwareIoEngine.isSameFileSystem(trashItem, workspaceRoot) -> {
                    val volParent = parentDir.parentFile!!
                    val dlCandidate = File(volParent, "Download")
                    when {
                        dlCandidate.exists() && dlCandidate.isDirectory && dlCandidate.canWrite() -> dlCandidate
                        volParent.canWrite() -> volParent
                        else -> StorageCleanupManager.getPublicDownloadDirOrNull() ?: workspaceRoot
                    }
                }
                else -> StorageCleanupManager.getPublicDownloadDirOrNull() ?: workspaceRoot
            }
            if (!restoreParent.exists()) restoreParent.mkdirs()
            val target = uniqueDestinationFile(restoreParent, restoredName)
            dest = target

            val itemBytes = if (trashItem.isDirectory) 0L else trashItem.length().coerceAtLeast(0L)
            val sameFs = HardwareIoEngine.isSameFileSystem(trashItem, restoreParent)
            val (totalFiles, totalBytes) = if (sameFs) {
                1 to itemBytes
            } else {
                measureSourcesTotals(listOf(trashItem))
            }
            val tracker = TransferTracker(
                totalFiles = totalFiles.coerceAtLeast(1),
                totalBytes = totalBytes,
                onProgress = onProgress
            )
            tracker.emit(restoredName, force = true)
            if (HardwareIoEngine.tryAtomicMove(trashItem, target)) {
                tracker.onInstantTransfer(totalFiles.coerceAtLeast(1), totalBytes, restoredName)
            } else {
                copyRecursivelyWithProgress(trashItem, target, tracker)
                HardwareIoEngine.deleteTreeHardwareFast(trashItem)
            }
            tracker.emitFinal(restoredName)
            Result.success(target)
        } catch (e: CancellationException) {
            dest?.let { runCatching { HardwareIoEngine.deleteTreeHardwareFast(it) } }
            throw e
        } catch (t: Throwable) {
            dest?.let { runCatching { HardwareIoEngine.deleteTreeHardwareFast(it) } }
            Result.failure(t)
        }
    }

    suspend fun emptyTrash(
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<Int> = withContext(HardwareIoEngine.dispatcher) {
        try {
            val dirs = buildList {
                add(trashDir)
                StorageCleanupManager.collectExistingPublicTrashDirs(context).forEach { pub ->
                    if (pub.absolutePath != trashDir.absolutePath) add(pub)
                }
            }
            val itemsToDelete = buildList {
                for (dir in dirs) {
                    dir.listFiles()?.forEach { item ->
                        if (item.name != ".nomedia") add(item)
                    }
                }
            }
            val (totalFiles, totalBytes) = measureSourcesTotals(itemsToDelete)
            val tracker = TransferTracker(
                totalFiles = totalFiles.coerceAtLeast(itemsToDelete.size.coerceAtLeast(1)),
                totalBytes = totalBytes,
                onProgress = onProgress
            )
            tracker.emit(itemsToDelete.firstOrNull()?.name ?: "Keranjang sampah", force = true)
            var deleted = 0
            for (item in itemsToDelete) {
                currentCoroutineContext().ensureActive()
                val ok = HardwareIoEngine.deleteTreeHardwareFast(item) { filesDel, bytesDel, name ->
                    tracker.onInstantTransfer(filesDel, bytesDel, name)
                } || !item.exists()
                if (ok) deleted++
            }
            tracker.emitFinal(itemsToDelete.lastOrNull()?.name ?: "Keranjang sampah")
            Result.success(deleted)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun createZip(
        sources: List<File>,
        destDir: File,
        archiveName: String,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<File> =
        withContext(Dispatchers.IO) {
            var zipFile: File? = null
            try {
                val validSources = sources.filter { it.exists() }
                if (validSources.isEmpty()) error("Tidak ada file atau folder yang dipilih")
                if (!destDir.exists()) destDir.mkdirs()
                val safeName = sanitizeName(archiveName).let {
                    if (it.lowercase(Locale.ROOT).endsWith(".zip")) it else "$it.zip"
                }
                val targetZip = uniqueDestinationFile(destDir, safeName)
                zipFile = targetZip
                val zipCanonical = runCatching { targetZip.canonicalPath }.getOrDefault(targetZip.absolutePath)
                val (totalFiles, totalBytes) = measureSourcesTotals(validSources)
                val tracker = TransferTracker(
                    totalFiles = totalFiles.coerceAtLeast(validSources.size.coerceAtLeast(1)),
                    totalBytes = totalBytes,
                    onProgress = onProgress
                )
                tracker.emit(validSources.firstOrNull()?.name ?: targetZip.name, force = true)
                val buffer = ByteArray(262_144)
                ZipOutputStream(BufferedOutputStream(FileOutputStream(targetZip), 262_144)).use { zos ->
                    for (src in validSources) {
                        currentCoroutineContext().ensureActive()
                        if (src.exists()) {
                            addToZipWithProgress(src, src.name, zos, zipCanonical, tracker, buffer)
                        }
                    }
                    zos.finish()
                }
                tracker.emitFinal(targetZip.name)
                Result.success(targetZip)
            } catch (e: CancellationException) {
                runCatching { zipFile?.delete() }
                throw e
            } catch (t: Throwable) {
                runCatching { zipFile?.delete() }
                Result.failure(t)
            }
        }

    private suspend fun addToZipWithProgress(
        file: File,
        entryName: String,
        zos: ZipOutputStream,
        skipCanonicalPath: String,
        tracker: TransferTracker,
        buffer: ByteArray
    ) {
        currentCoroutineContext().ensureActive()
        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        if (canonical == skipCanonicalPath) return
        if (file.isDirectory) {
            val children = file.listFiles().orEmpty().sortedBy { it.name.lowercase(Locale.ROOT) }
            if (children.isEmpty()) {
                val dirEntry = ZipEntry("$entryName/").apply { time = file.lastModified() }
                zos.putNextEntry(dirEntry)
                zos.closeEntry()
                tracker.onFileCompleted(entryName)
            } else {
                for (child in children) {
                    addToZipWithProgress(child, "$entryName/${child.name}", zos, skipCanonicalPath, tracker, buffer)
                }
            }
        } else {
            BufferedInputStream(FileInputStream(file), 262_144).use { bis ->
                val fileEntry = ZipEntry(entryName).apply { time = file.lastModified() }
                zos.putNextEntry(fileEntry)
                var read: Int
                while (bis.read(buffer).also { read = it } != -1) {
                    currentCoroutineContext().ensureActive()
                    zos.write(buffer, 0, read)
                    tracker.onBytes(read.toLong(), entryName)
                }
                zos.closeEntry()
                tracker.onFileCompleted(entryName)
            }
        }
    }

    suspend fun extractZip(zipFile: File, targetParentDir: File): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val baseName = zipFile.nameWithoutExtension.ifBlank { "extracted" }
                val outputDir = uniqueDestinationFile(targetParentDir, baseName)
                outputDir.mkdirs()
                val canonicalRoot = outputDir.canonicalPath + File.separator

                ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                    var entry: ZipEntry? = zis.nextEntry
                    while (entry != null) {
                        val outFile = File(outputDir, entry.name)
                        // Zip Slip guard
                        if (!outFile.canonicalPath.startsWith(canonicalRoot) &&
                            outFile.canonicalPath != outputDir.canonicalPath
                        ) {
                            throw SecurityException("Blocked unsafe ZIP path: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            BufferedOutputStream(FileOutputStream(outFile), 262_144).use { bos ->
                                zis.copyTo(bos, 262_144)
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                outputDir
            }
        }

    suspend fun computeProperties(file: File): FileProperties = withContext(Dispatchers.IO) {
        var totalSize = 0L
        var dirs = 0
        var files = 0

        if (file.isDirectory) {
            fun accumulate(f: File, depth: Int) {
                if (depth > 16) return
                val list = try {
                    f.listFiles()
                } catch (_: Throwable) {
                    null
                } ?: return
                for (child in list) {
                    if (child.isDirectory) {
                        dirs++
                        accumulate(child, depth + 1)
                    } else {
                        files++
                        totalSize += child.length()
                    }
                }
            }
            accumulate(file, 0)
        } else {
            totalSize = file.length()
        }

        val hash = if (!file.isDirectory && file.canRead() && file.length() <= 20 * 1024 * 1024) {
            runCatching {
                val md = MessageDigest.getInstance("SHA-256")
                FileInputStream(file).use { fis ->
                    val buf = ByteArray(8192)
                    var read: Int
                    while (fis.read(buf).also { read = it } != -1) {
                        md.update(buf, 0, read)
                    }
                }
                md.digest().joinToString("") { "%02x".format(it) }
            }.getOrNull()
        } else null

        FileProperties(
            name = file.name,
            path = file.absolutePath,
            isDirectory = file.isDirectory,
            sizeBytes = totalSize,
            dirCount = dirs,
            fileCount = files,
            lastModified = file.lastModified(),
            canRead = file.canRead(),
            canWrite = file.canWrite(),
            canExecute = file.canExecute(),
            sha256 = hash
        )
    }


    suspend fun searchRecursive(
        rootDir: File,
        query: String,
        showHidden: Boolean
    ): List<SearchResultItem> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        val matches = mutableListOf<SearchResultItem>()

        fun walk(dir: File, depth: Int) {
            if (depth > 12 || matches.size >= MAX_SEARCH_RESULTS) return
            val children = try {
                dir.listFiles()
            } catch (_: Throwable) {
                null
            } ?: return

            for (child in children) {
                if (matches.size >= MAX_SEARCH_RESULTS) break
                if (child.name == TRASH_DIR_NAME) continue
                if (!showHidden && child.name.startsWith(".")) continue
                if (child.name.contains(trimmed, ignoreCase = true)) {
                    matches.add(
                        SearchResultItem(
                            name = child.name,
                            path = child.absolutePath,
                            parentPath = dir.absolutePath,
                            isDirectory = child.isDirectory,
                            sizeBytes = if (child.isDirectory) 0L else child.length(),
                            lastModified = child.lastModified(),
                            category = FileFormatters.categorizeFile(child.name, child.isDirectory)
                        )
                    )
                }
                if (child.isDirectory) {
                    walk(child, depth + 1)
                }
            }
        }

        walk(rootDir, 0)
        matches
    }

    private fun unwrapActivity(ctx: Context): android.app.Activity? {
        var current: Context? = ctx
        while (current is android.content.ContextWrapper) {
            if (current is android.app.Activity) return current
            current = current.baseContext
        }
        return null
    }

    private fun resolveShareableUri(file: File): Uri {
        require(file.exists() && file.isFile) { "File tidak ditemukan" }
        val authority = "${context.packageName}.fileprovider"
        runCatching { return FileProvider.getUriForFile(context, authority, file) }
        runCatching { return FileProvider.getUriForFile(context, authority, file.canonicalFile) }

        // Fallback for unusual mount paths (e.g. some USB OTG / SD mounts): stage a copy in cacheDir
        val stageDir = File(context.cacheDir, "external_open").apply { if (!exists()) mkdirs() }
        val stagedFile = File(stageDir, file.name)
        BufferedInputStream(FileInputStream(file), 65_536).use { input ->
            BufferedOutputStream(FileOutputStream(stagedFile), 65_536).use { output ->
                input.copyTo(output, 65_536)
                output.flush()
            }
        }
        StorageCleanupManager.trimDirectoryToBudget(stageDir, preserveFile = stagedFile)
        return FileProvider.getUriForFile(context, authority, stagedFile)
    }

    private fun probeViewMimeAndPackages(
        uri: Uri,
        displayName: String,
        pm: android.content.pm.PackageManager
    ): Pair<String, List<String>> {
        val candidates = FileFormatters.mimeCandidates(displayName)
        var chosenMime = candidates.first()
        var matchedPackages: List<String> = emptyList()

        for (mime in candidates) {
            val probe = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    probe,
                    android.content.pm.PackageManager.ResolveInfoFlags.of(
                        android.content.pm.PackageManager.MATCH_DEFAULT_ONLY.toLong()
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            }.filter { it.activityInfo?.packageName != context.packageName }

            if (resolved.isNotEmpty()) {
                chosenMime = mime
                matchedPackages = resolved.mapNotNull { it.activityInfo?.packageName }.distinct()
                break
            }
        }
        return chosenMime to matchedPackages
    }

    private fun launchShareUri(
        uri: Uri,
        displayName: String,
        launchContext: Context
    ) {
        val activity = unwrapActivity(launchContext)
        val effectiveContext: Context = activity ?: launchContext
        val mime = FileFormatters.guessMimeType(displayName)
        val clip = android.content.ClipData.newUri(effectiveContext.contentResolver, displayName, uri)

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, displayName)
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (activity == null) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        val selfCopyIntent = resolveSelfCopyToFolderIntent(effectiveContext, intent)
        val chooser = Intent.createChooser(intent, displayName).apply {
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (selfCopyIntent != null) {
                putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(selfCopyIntent))
            }
            if (activity == null) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        effectiveContext.startActivity(chooser)
    }

    private fun resolveSelfCopyToFolderIntent(ctx: Context, baseSendIntent: Intent): Intent? {
        val probe = Intent(Intent.ACTION_SEND).apply {
            type = baseSendIntent.type ?: "*/*"
            `package` = ctx.packageName
        }
        val matches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ctx.packageManager.queryIntentActivities(
                probe,
                android.content.pm.PackageManager.ResolveInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            ctx.packageManager.queryIntentActivities(probe, 0)
        }
        val info = matches.firstOrNull { it.activityInfo?.name?.endsWith("ShareCopyToFolderAlias") == true }
            ?: matches.firstOrNull()
            ?: return null
        val component = android.content.ComponentName(info.activityInfo.packageName, info.activityInfo.name)
        return Intent(baseSendIntent).apply {
            this.component = component
            `package` = null
        }
    }

    private fun launchViewUri(
        uri: Uri,
        displayName: String,
        chosenMime: String,
        matchedPackages: List<String>,
        allowWrite: Boolean,
        launchContext: Context
    ) {
        val activity = unwrapActivity(launchContext)
        val effectiveContext: Context = activity ?: launchContext
        val grantFlags = if (allowWrite) {
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        } else {
            Intent.FLAG_GRANT_READ_URI_PERMISSION
        }

        // Explicitly grant URI read permission to matched target apps (fixes strict OEM ROMs)
        matchedPackages.forEach { pkg ->
            runCatching {
                effectiveContext.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        val clip = android.content.ClipData.newUri(effectiveContext.contentResolver, displayName, uri)

        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, chosenMime)
            clipData = clip
            addFlags(grantFlags)
            if (activity == null) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        val chooser = Intent.createChooser(viewIntent, "Buka $displayName dengan").apply {
            clipData = clip
            addFlags(grantFlags)
            if (activity == null) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        try {
            effectiveContext.startActivity(chooser)
        } catch (_: android.content.ActivityNotFoundException) {
            val wildcardIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "*/*")
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (activity == null) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            effectiveContext.startActivity(wildcardIntent)
        }
    }

    fun shareFile(file: File, launchContext: Context = context): Result<Unit> = runCatching {
        val uri = resolveShareableUri(file)
        launchShareUri(uri, file.name, launchContext)
    }

    fun openFileExternal(file: File, launchContext: Context = context): Result<Unit> = runCatching {
        val uri = resolveShareableUri(file)
        val (chosenMime, matchedPackages) = probeViewMimeAndPackages(uri, file.name, launchContext.packageManager)
        launchViewUri(
            uri = uri,
            displayName = file.name,
            chosenMime = chosenMime,
            matchedPackages = matchedPackages,
            allowWrite = file.canWrite(),
            launchContext = launchContext
        )
    }

    suspend fun openFileExternalAsync(file: File, launchContext: Context = context): Result<Unit> {
        val prepared = withContext(Dispatchers.IO) {
            runCatching {
                val uri = resolveShareableUri(file)
                val (chosenMime, matchedPackages) = probeViewMimeAndPackages(uri, file.name, launchContext.packageManager)
                Triple(uri, chosenMime, matchedPackages)
            }
        }
        return prepared.mapCatching { (uri, chosenMime, matchedPackages) ->
            withContext(Dispatchers.Main) {
                launchViewUri(
                    uri = uri,
                    displayName = file.name,
                    chosenMime = chosenMime,
                    matchedPackages = matchedPackages,
                    allowWrite = file.canWrite(),
                    launchContext = launchContext
                )
            }
        }
    }

    suspend fun shareFileAsync(file: File, launchContext: Context = context): Result<Unit> {
        val uriResult = withContext(Dispatchers.IO) {
            runCatching { resolveShareableUri(file) }
        }
        return uriResult.mapCatching { uri ->
            withContext(Dispatchers.Main) {
                launchShareUri(uri, file.name, launchContext)
            }
        }
    }

    suspend fun openSafDocumentExternalAsync(
        treeUri: Uri,
        docId: String,
        displayName: String,
        launchContext: Context = context
    ): Result<Unit> {
        val directAttempt = runCatching {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val (chosenMime, matchedPackages) = withContext(Dispatchers.IO) {
                probeViewMimeAndPackages(docUri, displayName, launchContext.packageManager)
            }
            withContext(Dispatchers.Main) {
                launchViewUri(
                    uri = docUri,
                    displayName = displayName,
                    chosenMime = chosenMime,
                    matchedPackages = matchedPackages,
                    allowWrite = false,
                    launchContext = launchContext
                )
            }
        }
        if (directAttempt.isSuccess) return directAttempt
        val staged = stageSafFileToCache(treeUri, docId, displayName)
        return staged.fold(
            onSuccess = { cachedFile -> openFileExternalAsync(cachedFile, launchContext) },
            onFailure = { err -> Result.failure(err) }
        )
    }

    suspend fun shareSafDocumentAsync(
        treeUri: Uri,
        docId: String,
        displayName: String,
        launchContext: Context = context
    ): Result<Unit> {
        val staged = stageSafFileToCache(treeUri, docId, displayName)
        return staged.fold(
            onSuccess = { cachedFile -> shareFileAsync(cachedFile, launchContext) },
            onFailure = { err -> Result.failure(err) }
        )
    }

    suspend fun importUrisToDirectory(
        uris: List<Uri>,
        destDir: File,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<Int> =
        withContext(HardwareIoEngine.dispatcher) {
            try {
                if (!destDir.exists()) destDir.mkdirs()
                val resolvedItems = uris.map { uri ->
                    val rawName = resolveDisplayName(uri)
                        .replace('/', '_')
                        .replace('\\', '_')
                        .ifBlank { "file_${System.currentTimeMillis()}" }
                    val size = resolveUriSize(uri)
                    Triple(uri, rawName, size)
                }
                val totalBytes = resolvedItems.sumOf { it.third.coerceAtLeast(0L) }
                val tracker = TransferTracker(
                    totalFiles = resolvedItems.size.coerceAtLeast(1),
                    totalBytes = totalBytes,
                    onProgress = onProgress
                )
                tracker.emit(resolvedItems.firstOrNull()?.second.orEmpty(), force = true)
                var imported = 0
                for ((uri, rawName, knownSize) in resolvedItems) {
                    currentCoroutineContext().ensureActive()
                    val target = uniqueDestinationFile(destDir, rawName)
                    try {
                        val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
                        if (pfd != null) {
                            pfd.use { fdHolder ->
                                HardwareIoEngine.copyFileDescriptorToFile(
                                    inFd = fdHolder.fileDescriptor,
                                    knownSize = knownSize,
                                    destination = target,
                                    onBytes = { delta -> tracker.onBytes(delta, rawName) }
                                )
                            }
                            imported++
                            tracker.onFileCompleted(rawName)
                        } else {
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                FileOutputStream(target).use { output ->
                                    HardwareIoEngine.copyStreamPipelined(
                                        input = input,
                                        output = output,
                                        knownSize = knownSize,
                                        onBytes = { delta -> tracker.onBytes(delta, rawName) }
                                    )
                                }
                                imported++
                                tracker.onFileCompleted(rawName)
                            }
                        }
                    } catch (ce: CancellationException) {
                        HardwareIoEngine.fastUnlink(target)
                        throw ce
                    }
                }
                tracker.emitFinal(resolvedItems.lastOrNull()?.second.orEmpty())
                Result.success(imported)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    data class SharedUriPreview(
        val uri: Uri,
        val displayName: String,
        val sizeBytes: Long
    )

    suspend fun inspectIncomingUris(uris: List<Uri>): List<SharedUriPreview> =
        withContext(Dispatchers.IO) {
            uris.map { uri ->
                val rawName = resolveDisplayName(uri)
                    .replace('/', '_')
                    .replace('\\', '_')
                    .ifBlank { "file_${System.currentTimeMillis()}" }
                val size = resolveUriSize(uri)
                SharedUriPreview(uri = uri, displayName = rawName, sizeBytes = size)
            }
        }

    suspend fun saveSharedTextToDirectory(
        destDir: File,
        subject: String?,
        text: String
    ): Result<File> = withContext(HardwareIoEngine.dispatcher) {
        runCatching {
            if (!destDir.exists()) destDir.mkdirs()
            val cleanBase = subject.orEmpty()
                .replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_")
                .trim()
                .take(48)
                .ifBlank { "Teks_Dibagikan_${System.currentTimeMillis() / 1000}" }
            val fileName = if (cleanBase.endsWith(".txt", ignoreCase = true)) cleanBase else "$cleanBase.txt"
            val target = uniqueDestinationFile(destDir, fileName)
            target.writeText(text, Charsets.UTF_8)
            invalidateDirCache(destDir.absolutePath)
            target
        }
    }

    fun listQuickFoldersForPicker(activeDir: File?, oppositeDir: File?): List<Pair<String, File>> {
        val result = mutableListOf<Pair<String, File>>()
        val seen = HashSet<String>()
        fun addUnique(label: String, dir: File?) {
            if (dir == null || !dir.exists() || !dir.isDirectory) return
            val path = dir.absolutePath
            if (seen.add(path)) {
                result.add(label to dir)
            }
        }

        addUnique("Panel Aktif (${activeDir?.name.orEmpty()})", activeDir)
        addUnique("Panel Sebelah (${oppositeDir?.name.orEmpty()})", oppositeDir)

        StorageCleanupManager.getPublicDownloadDirOrNull()?.let { addUnique("Download", it) }
        val internalRoot = Environment.getExternalStorageDirectory()?.takeIf { it.exists() && it.isDirectory }
        if (internalRoot != null) {
            addUnique("Documents", File(internalRoot, Environment.DIRECTORY_DOCUMENTS))
            addUnique("Pictures", File(internalRoot, Environment.DIRECTORY_PICTURES))
            addUnique("Movies", File(internalRoot, Environment.DIRECTORY_MOVIES))
            addUnique("Music", File(internalRoot, Environment.DIRECTORY_MUSIC))
            addUnique("Internal", internalRoot)
        }
        getPrimaryStorageRoots().forEach { (type, root) ->
            when (type) {
                RootSectionType.EXTERNAL_SD -> addUnique("SD Card (${root.name})", root)
                RootSectionType.LOCAL_WORKSPACE -> addUnique("Ruang Kerja Xplor", root)
                else -> addUnique(root.name.ifBlank { "Penyimpanan" }, root)
            }
        }
        return result
    }

    suspend fun listSubdirectoriesForPicker(dir: File): Result<List<File>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!dir.exists() || !dir.isDirectory) {
                    error("Folder tidak ditemukan")
                }
                val children = dir.listFiles()
                    ?: error("Tidak ada izin membaca isi folder ini")
                children
                    .filter { it.isDirectory && !it.name.startsWith(".") }
                    .sortedBy { it.name.lowercase(Locale.ROOT) }
            }
        }

    private fun resolveUriSize(uri: Uri): Long {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        return cursor.getLong(idx).coerceAtLeast(0L)
                    }
                }
            }
        }
        return 0L
    }

    private fun resolveDisplayName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
            ?: "impor_${System.currentTimeMillis()}"
    }

    fun openSafDocumentDisplayName(treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (!docId.isNullOrBlank()) {
            val cleaned = docId.substringAfterLast(':').substringAfterLast('/')
            if (cleaned.isNotBlank()) return cleaned
        }
        return treeUri.lastPathSegment?.substringAfterLast(':') ?: "Folder Perangkat"
    }

    /**
     * Thread-safe, low-overhead transfer progress & hardware speed tracker designed
     * for concurrent multi-core copy/delete workers and high-bandwidth UFS bursts.
     */
    private class TransferTracker(
        private val totalFiles: Int,
        private val totalBytes: Long,
        private val onProgress: (TransferProgressUpdate) -> Unit
    ) {
        private val startNs: Long = System.nanoTime()
        private val lastEmitNs = AtomicLong(0L)
        private val bytesTransferred = AtomicLong(0L)
        private val windowBytes = AtomicLong(0L)
        private val completedFiles = AtomicInteger(0)
        private val emitLock = Any()

        @Volatile
        private var windowStartNs: Long = startNs
        @Volatile
        private var smoothedSpeed: Long = 0L

        fun onBytes(delta: Long, fileName: String) {
            if (delta <= 0L) return
            bytesTransferred.addAndGet(delta)
            windowBytes.addAndGet(delta)
            val nowNs = System.nanoTime()
            if (nowNs - lastEmitNs.get() >= 55_000_000L) {
                emitInternal(fileName, nowNs)
            }
        }

        fun onFileCompleted(fileName: String) {
            completedFiles.updateAndGet { cur -> (cur + 1).coerceAtMost(totalFiles) }
            val nowNs = System.nanoTime()
            if (nowNs - lastEmitNs.get() >= 40_000_000L) {
                emitInternal(fileName, nowNs)
            }
        }

        fun onInstantTransfer(filesCount: Int, bytesCount: Long, fileName: String) {
            if (filesCount > 0) {
                completedFiles.updateAndGet { cur -> (cur + filesCount).coerceAtMost(totalFiles) }
            }
            if (bytesCount > 0L) {
                bytesTransferred.addAndGet(bytesCount)
                windowBytes.addAndGet(bytesCount)
            }
            val nowNs = System.nanoTime()
            if (nowNs - lastEmitNs.get() >= 45_000_000L) {
                emitInternal(fileName, nowNs)
            }
        }

        fun emit(fileName: String, force: Boolean = false) {
            val nowNs = System.nanoTime()
            if (force || nowNs - lastEmitNs.get() >= 55_000_000L) {
                emitInternal(fileName, nowNs)
            }
        }

        fun emitFinal(fileName: String) {
            synchronized(emitLock) {
                completedFiles.set(totalFiles)
                val finalBytes = if (totalBytes > 0L) {
                    maxOf(bytesTransferred.get(), totalBytes)
                } else {
                    bytesTransferred.get()
                }
                bytesTransferred.set(finalBytes)
                val nowNs = System.nanoTime()
                lastEmitNs.set(nowNs)
                val elapsedNs = (nowNs - startNs).coerceAtLeast(1_000_000L)
                val elapsedMs = elapsedNs / 1_000_000L
                val avgSpeed = if (finalBytes > 0L) {
                    (finalBytes * 1_000_000_000L) / elapsedNs
                } else {
                    smoothedSpeed
                }
                onProgress(
                    TransferProgressUpdate(
                        currentFileName = fileName,
                        completedFiles = totalFiles,
                        totalFiles = totalFiles,
                        bytesTransferred = finalBytes,
                        totalBytes = maxOf(totalBytes, finalBytes),
                        speedBytesPerSec = avgSpeed.coerceAtLeast(0L),
                        elapsedMs = elapsedMs,
                        etaMs = 0L
                    )
                )
            }
        }

        private fun emitInternal(fileName: String, nowNs: Long) {
            synchronized(emitLock) {
                lastEmitNs.set(nowNs)
                val transferred = bytesTransferred.get()
                val doneFiles = completedFiles.get()
                val elapsedNs = (nowNs - startNs).coerceAtLeast(1L)
                val elapsedMs = elapsedNs / 1_000_000L
                val windowNs = nowNs - windowStartNs
                val overallSpeed = if (transferred > 0L) {
                    (transferred * 1_000_000_000L) / elapsedNs.coerceAtLeast(1_000_000L)
                } else 0L

                val currentSpeed = if (windowNs >= 220_000_000L) {
                    val wBytes = windowBytes.getAndSet(0L)
                    val recentSpeed = (wBytes * 1_000_000_000L) / windowNs
                    windowStartNs = nowNs
                    if (smoothedSpeed == 0L) recentSpeed else (smoothedSpeed * 3L + recentSpeed * 7L) / 10L
                } else if (smoothedSpeed > 0L) {
                    smoothedSpeed
                } else {
                    overallSpeed
                }
                smoothedSpeed = currentSpeed.coerceAtLeast(0L)

                val remainingBytes = (totalBytes - transferred).coerceAtLeast(0L)
                val etaMs = when {
                    totalBytes <= 0L -> -1L
                    remainingBytes == 0L -> 0L
                    smoothedSpeed > 0L -> (remainingBytes * 1000L) / smoothedSpeed
                    else -> -1L
                }

                onProgress(
                    TransferProgressUpdate(
                        currentFileName = fileName,
                        completedFiles = doneFiles,
                        totalFiles = totalFiles,
                        bytesTransferred = transferred,
                        totalBytes = totalBytes,
                        speedBytesPerSec = smoothedSpeed,
                        elapsedMs = elapsedMs,
                        etaMs = etaMs
                    )
                )
            }
        }
    }

    private fun measureSourcesTotals(sources: List<File>): Pair<Int, Long> {
        var filesCount = 0
        var bytesCount = 0L
        fun walk(f: File, depth: Int) {
            if (depth > 20 || !f.exists()) return
            if (f.isDirectory) {
                val children = f.listFiles()
                if (children.isNullOrEmpty()) {
                    filesCount++
                } else {
                    for (child in children) {
                        walk(child, depth + 1)
                    }
                }
            } else {
                filesCount++
                bytesCount += f.length().coerceAtLeast(0L)
            }
        }
        for (src in sources) {
            walk(src, 0)
        }
        return filesCount to bytesCount
    }

    private suspend fun copyRecursivelyWithProgress(
        source: File,
        destination: File,
        tracker: TransferTracker
    ) {
        currentCoroutineContext().ensureActive()
        tracker.emit(destination.name, force = true)
        HardwareIoEngine.copyTreeHardwareFast(
            source = source,
            destination = destination,
            onBytes = { delta, fileName -> tracker.onBytes(delta, fileName) },
            onFileCompleted = { fileName -> tracker.onFileCompleted(fileName) }
        )
    }

    private fun openSafFileOutput(
        treeUri: Uri,
        parentDocId: String,
        fileName: String
    ): Pair<Uri, OutputStream> {
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val mime = FileFormatters.guessMimeType(fileName).let {
            if (it == "*/*") "application/octet-stream" else it
        }
        val createdUri = DocumentsContract.createDocument(
            context.contentResolver,
            parentDocUri,
            mime,
            fileName
        ) ?: DocumentsContract.createDocument(
            context.contentResolver,
            parentDocUri,
            "application/octet-stream",
            fileName
        ) ?: error("Gagal membuat file di folder tujuan: $fileName")
        val out = context.contentResolver.openOutputStream(createdUri, "w")
            ?: run {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, createdUri) }
                error("Gagal menulis ke folder tujuan: $fileName")
            }
        return createdUri to out
    }

    private fun openMediaStoreDownloadOutput(
        fileName: String,
        relativeSubPath: String
    ): Pair<Uri, OutputStream>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val cleanSub = relativeSubPath.trim('/').trim()
        val relPath = if (cleanSub.isBlank()) {
            Environment.DIRECTORY_DOWNLOADS
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/$cleanSub"
        }
        val mime = FileFormatters.guessMimeType(fileName).let {
            if (it == "*/*") "application/octet-stream" else it
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = runCatching {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: runCatching {
            values.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: return null

        val out = runCatching { resolver.openOutputStream(uri, "w") }.getOrNull()
        if (out == null) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }
        return uri to out
    }

    private fun finalizeMediaStoreDownload(uri: Uri, success: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val resolver = context.contentResolver
        if (success) {
            val done = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            runCatching { resolver.update(uri, done, null, null) }
        } else {
            runCatching { resolver.delete(uri, null, null) }
        }
    }

    private suspend fun copyFileToContentUriWithProgress(
        source: File,
        targetUri: Uri,
        displayName: String,
        tracker: TransferTracker
    ) {
        tracker.emit(displayName, force = true)
        val pfd = runCatching { context.contentResolver.openFileDescriptor(targetUri, "w") }.getOrNull()
        if (pfd != null) {
            pfd.use { holder ->
                HardwareIoEngine.copyFileToFileDescriptor(
                    source = source,
                    outFd = holder.fileDescriptor,
                    onBytes = { delta -> tracker.onBytes(delta, displayName) }
                )
            }
            tracker.onFileCompleted(displayName)
            return
        }
        val out = context.contentResolver.openOutputStream(targetUri, "w")
            ?: error("Gagal menulis ke tujuan: $displayName")
        out.use { stream ->
            streamFileToOutputWithProgress(source, stream, displayName, tracker)
        }
    }

    private suspend fun streamFileToOutputWithProgress(
        source: File,
        output: OutputStream,
        displayName: String,
        tracker: TransferTracker
    ) {
        tracker.emit(displayName, force = true)
        FileInputStream(source).use { input ->
            HardwareIoEngine.copyStreamPipelined(
                input = input,
                output = output,
                knownSize = source.length(),
                onBytes = { delta -> tracker.onBytes(delta, displayName) }
            )
        }
        tracker.onFileCompleted(displayName)
    }

    private suspend fun copyRecursivelyToSaf(
        source: File,
        desiredName: String,
        treeUri: Uri,
        parentDocId: String,
        tracker: TransferTracker
    ) {
        currentCoroutineContext().ensureActive()
        if (source.isDirectory) {
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
            val createdDirUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                desiredName
            ) ?: error("Gagal membuat folder SAF: $desiredName")
            val newDirDocId = DocumentsContract.getDocumentId(createdDirUri)
            val children = source.listFiles()
            if (children.isNullOrEmpty()) {
                tracker.onFileCompleted(desiredName)
            } else {
                for (child in children) {
                    copyRecursivelyToSaf(
                        source = child,
                        desiredName = resolveApkCopyFileName(child),
                        treeUri = treeUri,
                        parentDocId = newDirDocId,
                        tracker = tracker
                    )
                }
            }
        } else {
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
            val mime = FileFormatters.guessMimeType(desiredName).let {
                if (it == "*/*") "application/octet-stream" else it
            }
            val createdUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                mime,
                desiredName
            ) ?: DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                "application/octet-stream",
                desiredName
            ) ?: error("Gagal membuat file di folder tujuan: $desiredName")
            try {
                copyFileToContentUriWithProgress(source, createdUri, desiredName, tracker)
            } catch (e: CancellationException) {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, createdUri) }
                throw e
            } catch (t: Throwable) {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, createdUri) }
                throw t
            }
        }
    }

    private suspend fun copyRecursivelyToMediaStore(
        source: File,
        desiredName: String,
        relativeSubPath: String,
        tracker: TransferTracker
    ) {
        currentCoroutineContext().ensureActive()
        if (source.isDirectory) {
            val nextSub = if (relativeSubPath.isBlank()) desiredName else "$relativeSubPath/$desiredName"
            val children = source.listFiles()
            if (children.isNullOrEmpty()) {
                tracker.onFileCompleted(desiredName)
            } else {
                for (child in children) {
                    copyRecursivelyToMediaStore(
                        source = child,
                        desiredName = resolveApkCopyFileName(child),
                        relativeSubPath = nextSub,
                        tracker = tracker
                    )
                }
            }
        } else {
            val createdUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cleanSub = relativeSubPath.trim('/').trim()
                val relPath = if (cleanSub.isBlank()) {
                    Environment.DIRECTORY_DOWNLOADS
                } else {
                    "${Environment.DIRECTORY_DOWNLOADS}/$cleanSub"
                }
                val mime = FileFormatters.guessMimeType(desiredName).let {
                    if (it == "*/*") "application/octet-stream" else it
                }
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, desiredName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, relPath)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                runCatching {
                    context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                }.getOrNull() ?: runCatching {
                    values.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                }.getOrNull()
            } else null

            if (createdUri != null) {
                try {
                    copyFileToContentUriWithProgress(source, createdUri, desiredName, tracker)
                    finalizeMediaStoreDownload(createdUri, success = true)
                } catch (e: CancellationException) {
                    finalizeMediaStoreDownload(createdUri, success = false)
                    throw e
                } catch (t: Throwable) {
                    finalizeMediaStoreDownload(createdUri, success = false)
                    throw t
                }
            } else {
                val fallbackDir = File(workspaceRoot, "Downloads").apply { if (!exists()) mkdirs() }
                val dest = uniqueDestinationFile(fallbackDir, desiredName)
                copyRecursivelyWithProgress(source, dest, tracker)
            }
        }
    }

    private fun copyRecursivelySafe(source: File, destination: File) {
        if (source.isDirectory) {
            if (!destination.exists()) destination.mkdirs()
            source.listFiles()?.forEach { child ->
                copyRecursivelySafe(child, File(destination, child.name))
            }
        } else {
            destination.parentFile?.mkdirs()
            FileInputStream(source).use { fis ->
                FileOutputStream(destination).use { fos ->
                    val inCh = fis.channel
                    val outCh = fos.channel
                    val size = source.length()
                    HardwareIoEngine.preallocateSpace(fos.fd, size)
                    var pos = 0L
                    while (pos < size) {
                        val moved = inCh.transferTo(pos, (size - pos).coerceAtMost(16L * 1024L * 1024L), outCh)
                        if (moved <= 0L) break
                        pos += moved
                    }
                    if (pos < size) {
                        inCh.position(pos)
                        outCh.position(pos)
                        val buf = java.nio.ByteBuffer.allocateDirect(1024 * 1024)
                        while (inCh.read(buf) > 0) {
                            buf.flip()
                            while (buf.hasRemaining()) outCh.write(buf)
                            buf.clear()
                        }
                    }
                }
            }
        }
    }

    private fun uniqueDestinationFile(parentDir: File, desiredName: String): File {
        var candidate = File(parentDir, desiredName)
        if (!candidate.exists()) return candidate
        val dotIdx = desiredName.lastIndexOf('.')
        val base = if (dotIdx > 0) desiredName.substring(0, dotIdx) else desiredName
        val ext = if (dotIdx > 0) desiredName.substring(dotIdx) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(parentDir, "$base ($counter)$ext")
            counter++
        }
        return candidate
    }

    private fun sanitizeName(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "Nama tidak boleh kosong" }
        require(!trimmed.contains('/') && !trimmed.contains('\\') && trimmed != "." && trimmed != "..") {
            "Nama mengandung karakter tidak valid"
        }
        return trimmed
    }

    private fun decodeTrashDisplayName(storedName: String): String {
        val idx = storedName.indexOf("__")
        return if (idx > 0 && idx + 2 < storedName.length) storedName.substring(idx + 2) else storedName
    }
}
