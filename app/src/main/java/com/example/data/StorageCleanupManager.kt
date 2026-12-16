package com.example.data

import android.content.Context
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

private const val STORAGE_CLEAN_TAG = "StorageCleanupMgr"
private const val PRIVATE_TRASH_DIR_NAME = ".xplor_trash"
private const val PUBLIC_TRASH_DIR_NAME = ".xplor_trash"
private const val VAULT_DIR_NAME = ".xplor_vault"

private const val MAX_CACHE_BYTES = 80L * 1024L * 1024L
private const val MAX_CACHE_AGE_MS = 24L * 60L * 60L * 1000L

private const val MAX_PRIVATE_TRASH_BYTES = 150L * 1024L * 1024L
private const val MAX_PRIVATE_TRASH_AGE_MS = 3L * 24L * 60L * 60L * 1000L

private const val MAX_PUBLIC_TRASH_BYTES = 2L * 1024L * 1024L * 1024L
private const val MAX_PUBLIC_TRASH_AGE_MS = 14L * 24L * 60L * 60L * 1000L

data class AppStorageBreakdown(
    val privateTrashBytes: Long = 0L,
    val publicTrashBytes: Long = 0L,
    val cacheBytes: Long = 0L,
    val workspaceFilesBytes: Long = 0L,
    val vaultBytes: Long = 0L,
    val privateFilesDirBytes: Long = 0L,
    val canMigrateToPublicDownloads: Boolean = false
) {
    /** Total bytes Android Settings counts toward Xplor "Data pengguna" + "Cache". */
    val totalAppStorageBytes: Long
        get() = privateTrashBytes + cacheBytes + workspaceFilesBytes + vaultBytes + privateFilesDirBytes

    /** Bytes that can be instantly wiped by "Kosongkan Sampah & Cache". */
    val cleanableTrashAndCacheBytes: Long
        get() = privateTrashBytes + publicTrashBytes + cacheBytes
}

data class AutoCleanupReport(
    val freedBytes: Long,
    val deletedEntries: Int
)

object StorageCleanupManager {

    fun getWorkspaceRoot(context: Context): File {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getPublicDownloadDirOrNull(): File? {
        return runCatching {
            val pub = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?: Environment.getExternalStorageDirectory()?.let { File(it, "Download") }
            pub?.takeIf { canWriteDirectory(it) }
        }.getOrNull()
    }

    private fun ensureWritableTrashDir(dir: File): File? {
        return runCatching {
            if (!dir.exists() && !dir.mkdirs()) return@runCatching null
            if (!dir.isDirectory) return@runCatching null
            if (!canWriteDirectory(dir)) return@runCatching null
            val nomedia = File(dir, ".nomedia")
            if (!nomedia.exists()) runCatching { nomedia.createNewFile() }
            dir
        }.getOrNull()
    }

    fun getPublicTrashDirOrNull(): File? {
        val extRoot = Environment.getExternalStorageDirectory() ?: return null
        // 1. Prefer /storage/emulated/0/.xplor_trash (probing inside it rather than root)
        ensureWritableTrashDir(File(extRoot, PUBLIC_TRASH_DIR_NAME))?.let { return it }
        // 2. Fallback on strict Android 11+ Scoped Storage ROMs: /storage/emulated/0/Download/.xplor_trash
        val dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            ?: File(extRoot, "Download")
        return ensureWritableTrashDir(File(dlDir, PUBLIC_TRASH_DIR_NAME))
    }

    /**
     * Collects all existing public/removable-volume trash directories (internal storage,
     * Download fallback, and any mounted SD card / USB OTG volumes).
     */
    fun collectExistingPublicTrashDirs(context: Context): List<File> {
        val dirs = mutableListOf<File>()
        val seen = HashSet<String>()
        fun addIfExists(candidate: File?) {
            if (candidate == null || !candidate.exists() || !candidate.isDirectory) return
            val canon = runCatching { candidate.canonicalPath }.getOrDefault(candidate.absolutePath)
            if (seen.add(canon)) dirs.add(candidate)
        }

        val extRoot = Environment.getExternalStorageDirectory()
        if (extRoot != null) {
            addIfExists(File(extRoot, PUBLIC_TRASH_DIR_NAME))
            val dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?: File(extRoot, "Download")
            addIfExists(File(dlDir, PUBLIC_TRASH_DIR_NAME))
        }

        // Secondary SD card / OTG volumes
        context.getExternalFilesDirs(null).drop(1).filterNotNull().forEach { appDir ->
            val volRoot = appDir.parentFile?.parentFile?.parentFile?.parentFile
            if (volRoot != null) {
                addIfExists(File(volRoot, PUBLIC_TRASH_DIR_NAME))
            }
        }
        return dirs
    }

    /**
     * Returns an ordered list of candidate trash directories that share the SAME mounted
     * filesystem (`st_dev`) as [source] so `Os.rename()` completes in < 1 ms regardless of
     * file size (even 2.75 GB–50 GB files). Falls back to [privateTrashDir] last.
     */
    fun resolveTrashCandidatesFor(
        source: File,
        privateTrashDir: File,
        workspaceRoot: File
    ): List<File> {
        val srcCanonical = runCatching { source.canonicalPath }.getOrDefault(source.absolutePath)
        val workspaceCanonical = runCatching { workspaceRoot.canonicalPath }.getOrDefault(workspaceRoot.absolutePath)
        val candidates = ArrayList<File>(3)
        val seen = HashSet<String>()

        fun addCandidate(dir: File?) {
            if (dir == null) return
            val canon = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (seen.add(canon)) candidates.add(dir)
        }

        // Files already inside app workspace belong to privateTrashDir (same mount -> instant rename)
        if (srcCanonical.startsWith("$workspaceCanonical${File.separator}")) {
            addCandidate(privateTrashDir)
            return candidates
        }

        val extRoot = Environment.getExternalStorageDirectory()
        val extRootCanonical = extRoot?.let { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }

        if (extRoot != null && extRootCanonical != null &&
            srcCanonical.startsWith("$extRootCanonical${File.separator}")
        ) {
            // Same primary shared storage volume (/storage/emulated/0)
            ensureWritableTrashDir(File(extRoot, PUBLIC_TRASH_DIR_NAME))?.let { addCandidate(it) }
            val dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?: File(extRoot, "Download")
            ensureWritableTrashDir(File(dlDir, PUBLIC_TRASH_DIR_NAME))?.let { addCandidate(it) }
        } else {
            // Removable SD card (/storage/XXXX-XXXX/...) or USB OTG (/mnt/media_rw/XXXX/...)
            val volRoot = detectRemovableVolumeRoot(srcCanonical)
            if (volRoot != null) {
                ensureWritableTrashDir(File(volRoot, PUBLIC_TRASH_DIR_NAME))?.let { addCandidate(it) }
            }
            getPublicTrashDirOrNull()?.let { addCandidate(it) }
        }

        // Last resort: private workspace trash
        addCandidate(privateTrashDir)
        return candidates
    }

    private fun detectRemovableVolumeRoot(canonicalPath: String): File? {
        val prefixes = listOf("/storage/", "/mnt/media_rw/")
        for (prefix in prefixes) {
            if (canonicalPath.startsWith(prefix)) {
                val rest = canonicalPath.removePrefix(prefix)
                val volName = rest.substringBefore('/', "")
                if (volName.isNotBlank() && volName != "emulated" && volName != "self") {
                    val root = File(prefix + volName)
                    if (root.exists() && root.isDirectory) return root
                }
            }
        }
        return null
    }

    private fun canWriteDirectory(dir: File): Boolean {
        if (!dir.exists() && !dir.mkdirs()) return false
        if (!dir.isDirectory) return false
        val probe = File(dir, ".xplor_probe_${System.nanoTime()}")
        return try {
            if (probe.createNewFile()) {
                HardwareIoEngine.fastUnlink(probe)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun computeDirectorySize(root: File?): Long {
        if (root == null || !root.exists()) return 0L
        if (root.isFile) return root.length().coerceAtLeast(0L)
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    stack.addLast(child)
                } else {
                    total += child.length().coerceAtLeast(0L)
                }
            }
        }
        return total
    }

    private fun collectPrivateTrashDirs(context: Context, workspaceRoot: File): List<File> {
        val dirs = mutableListOf<File>()
        val seen = HashSet<String>()
        fun addIfValid(candidate: File?) {
            if (candidate == null) return
            val canon = runCatching { candidate.canonicalPath }.getOrDefault(candidate.absolutePath)
            if (seen.add(canon) && candidate.exists() && candidate.isDirectory) {
                dirs.add(candidate)
            }
        }
        addIfValid(File(workspaceRoot, PRIVATE_TRASH_DIR_NAME))
        addIfValid(File(context.filesDir, PRIVATE_TRASH_DIR_NAME))
        context.getExternalFilesDirs(null).filterNotNull().forEach { extDir ->
            addIfValid(File(extDir, PRIVATE_TRASH_DIR_NAME))
        }
        return dirs
    }

    private fun collectCacheRoots(context: Context): List<File> {
        val roots = mutableListOf<File>()
        val seen = HashSet<String>()
        fun addIfValid(dir: File?) {
            if (dir == null || !dir.exists()) return
            val canon = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (seen.add(canon)) roots.add(dir)
        }
        addIfValid(context.cacheDir)
        addIfValid(context.externalCacheDir)
        context.externalCacheDirs.filterNotNull().forEach(::addIfValid)
        return roots
    }

    suspend fun inspectStorage(context: Context): AppStorageBreakdown = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val workspaceRoot = getWorkspaceRoot(appCtx)

        val privateTrashBytes = collectPrivateTrashDirs(appCtx, workspaceRoot)
            .sumOf { computeDirectorySize(it) }
        val publicTrashBytes = collectExistingPublicTrashDirs(appCtx)
            .sumOf { computeDirectorySize(it) }
        val cacheBytes = collectCacheRoots(appCtx).sumOf { computeDirectorySize(it) }
        val vaultBytes = computeDirectorySize(File(workspaceRoot, VAULT_DIR_NAME))

        var workspaceFilesBytes = 0L
        workspaceRoot.listFiles()?.forEach { child ->
            if (child.name != PRIVATE_TRASH_DIR_NAME && child.name != VAULT_DIR_NAME) {
                workspaceFilesBytes += computeDirectorySize(child)
            }
        }

        // Also count large stray files in internal filesDir (excluding DataStore / system prefs / trash)
        var privateFilesDirBytes = 0L
        val workspaceCanon = runCatching { workspaceRoot.canonicalPath }.getOrDefault(workspaceRoot.absolutePath)
        val filesCanon = runCatching { appCtx.filesDir.canonicalPath }.getOrDefault(appCtx.filesDir.absolutePath)
        if (workspaceCanon != filesCanon) {
            appCtx.filesDir.listFiles()?.forEach { child ->
                if (child.name != "datastore" &&
                    child.name != PRIVATE_TRASH_DIR_NAME &&
                    child.name != VAULT_DIR_NAME &&
                    !child.name.startsWith("generatefid") &&
                    !child.name.startsWith("PersistedInstallation")
                ) {
                    privateFilesDirBytes += computeDirectorySize(child)
                }
            }
        }

        AppStorageBreakdown(
            privateTrashBytes = privateTrashBytes,
            publicTrashBytes = publicTrashBytes,
            cacheBytes = cacheBytes,
            workspaceFilesBytes = workspaceFilesBytes,
            vaultBytes = vaultBytes,
            privateFilesDirBytes = privateFilesDirBytes,
            canMigrateToPublicDownloads = getPublicDownloadDirOrNull() != null
        )
    }

    /**
     * Automatically trims a cache folder (like archive_preview / saf_open / external_open)
     * so opening multi-gigabyte archives or SAF files never bloats storage.
     */
    fun trimDirectoryToBudget(
        dir: File,
        maxBytes: Long = MAX_CACHE_BYTES,
        maxAgeMs: Long = MAX_CACHE_AGE_MS,
        preserveFile: File? = null
    ): AutoCleanupReport {
        if (!dir.exists() || !dir.isDirectory) return AutoCleanupReport(0L, 0)
        val preserveCanon = preserveFile?.let { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        val now = System.currentTimeMillis()
        var freed = 0L
        var removed = 0

        val children = dir.listFiles()?.sortedBy { it.lastModified() }.orEmpty()
        val remaining = mutableListOf<Pair<File, Long>>()

        for (child in children) {
            val canon = runCatching { child.canonicalPath }.getOrDefault(child.absolutePath)
            if (canon == preserveCanon || child.name == ".nomedia") {
                if (child.name != ".nomedia") remaining.add(child to computeDirectorySize(child))
                continue
            }
            val size = computeDirectorySize(child)
            val ageMs = now - child.lastModified()
            if (maxAgeMs > 0L && ageMs > maxAgeMs) {
                if (child.deleteRecursively()) {
                    freed += size
                    removed++
                    continue
                }
            }
            remaining.add(child to size)
        }

        var currentTotal = remaining.sumOf { it.second }
        for ((child, size) in remaining) {
            if (currentTotal <= maxBytes) break
            val canon = runCatching { child.canonicalPath }.getOrDefault(child.absolutePath)
            if (canon == preserveCanon) continue
            if (child.deleteRecursively()) {
                currentTotal -= size
                freed += size
                removed++
            }
        }
        return AutoCleanupReport(freedBytes = freed, deletedEntries = removed)
    }

    /**
     * Runs safely in background at startup to keep Xplor's app data lean:
     * 1. Trims preview/SAF/archive/image caches >24h or >80MB.
     * 2. Trims app-private .xplor_trash (>3 days or >150MB) so Android "Data pengguna"
     *    never swells to gigabytes from deleted files.
     * 3. Trims public .xplor_trash (>14 days or >2GB).
     */
    suspend fun runAutomaticMaintenance(context: Context): AutoCleanupReport = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val workspaceRoot = getWorkspaceRoot(appCtx)
        var totalFreed = 0L
        var totalRemoved = 0

        runCatching {
            // 1. Clean cache directories (keep under 80 MB total across known heavy cache dirs)
            for (cacheRoot in collectCacheRoots(appCtx)) {
                val report = trimDirectoryToBudget(
                    dir = cacheRoot,
                    maxBytes = MAX_CACHE_BYTES,
                    maxAgeMs = MAX_CACHE_AGE_MS
                )
                totalFreed += report.freedBytes
                totalRemoved += report.deletedEntries
            }

            // 2. Enforce strict 150 MB / 3-day cap on app-private .xplor_trash
            for (privateTrash in collectPrivateTrashDirs(appCtx, workspaceRoot)) {
                val report = trimDirectoryToBudget(
                    dir = privateTrash,
                    maxBytes = MAX_PRIVATE_TRASH_BYTES,
                    maxAgeMs = MAX_PRIVATE_TRASH_AGE_MS
                )
                totalFreed += report.freedBytes
                totalRemoved += report.deletedEntries
            }

            // 3. Enforce 2 GB / 14-day hygiene cap on public/removable shared-storage .xplor_trash
            for (publicTrash in collectExistingPublicTrashDirs(appCtx)) {
                val report = trimDirectoryToBudget(
                    dir = publicTrash,
                    maxBytes = MAX_PUBLIC_TRASH_BYTES,
                    maxAgeMs = MAX_PUBLIC_TRASH_AGE_MS
                )
                totalFreed += report.freedBytes
                totalRemoved += report.deletedEntries
            }
        }.onFailure { err ->
            Log.w(STORAGE_CLEAN_TAG, "Automatic maintenance warning: ${err.message}")
        }

        AutoCleanupReport(freedBytes = totalFreed, deletedEntries = totalRemoved)
    }

    /**
     * Clears 100% of Trash (private + public) and 100% of app caches immediately.
     */
    suspend fun clearAllTrashAndCache(context: Context): AutoCleanupReport = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val workspaceRoot = getWorkspaceRoot(appCtx)
        var freed = 0L
        var removed = 0

        for (trash in collectPrivateTrashDirs(appCtx, workspaceRoot)) {
            trash.listFiles()?.forEach { child ->
                if (child.name == ".nomedia") return@forEach
                val sz = computeDirectorySize(child)
                if (HardwareIoEngine.deleteTreeHardwareFast(child)) {
                    freed += sz
                    removed++
                }
            }
        }

        for (pubTrash in collectExistingPublicTrashDirs(appCtx)) {
            pubTrash.listFiles()?.forEach { child ->
                if (child.name == ".nomedia") return@forEach
                val sz = computeDirectorySize(child)
                if (HardwareIoEngine.deleteTreeHardwareFast(child)) {
                    freed += sz
                    removed++
                }
            }
        }

        for (cacheRoot in collectCacheRoots(appCtx)) {
            cacheRoot.listFiles()?.forEach { child ->
                val sz = computeDirectorySize(child)
                if (HardwareIoEngine.deleteTreeHardwareFast(child)) {
                    freed += sz
                    removed++
                }
            }
        }

        AutoCleanupReport(freedBytes = freed, deletedEntries = removed)
    }

    /**
     * Moves non-vault user files stored inside app-private Workspace (Android/data/.../files)
     * out to public /storage/emulated/0/Download/Xplor_Workspace so they stop inflating
     * Xplor's Android "Data pengguna" size while keeping all user files intact.
     */
    suspend fun moveWorkspaceFilesToPublicDownloads(context: Context): Result<AutoCleanupReport> =
        withContext(Dispatchers.IO) {
            runCatching {
                val appCtx = context.applicationContext
                val workspaceRoot = getWorkspaceRoot(appCtx)
                val downloadDir = getPublicDownloadDirOrNull()
                    ?: error("Aktifkan izin Akses Semua File agar file dapat dipindahkan ke folder Download.")
                val targetBase = File(downloadDir, "Xplor_Workspace").apply { if (!exists()) mkdirs() }

                var movedBytes = 0L
                var movedCount = 0

                val topEntries = workspaceRoot.listFiles()?.toList().orEmpty()
                for (entry in topEntries) {
                    if (entry.name == PRIVATE_TRASH_DIR_NAME || entry.name == VAULT_DIR_NAME) continue
                    if (entry.isDirectory && (entry.name == "Documents" || entry.name == "Downloads")) {
                        // Move children inside Documents / Downloads, keeping empty folder skeleton
                        entry.listFiles()?.forEach { sub ->
                            val sz = computeDirectorySize(sub)
                            val destParent = File(targetBase, entry.name).apply { mkdirs() }
                            val dest = uniqueDest(destParent, sub.name)
                            moveEntrySafe(sub, dest)
                            movedBytes += sz
                            movedCount++
                        }
                    } else {
                        val sz = computeDirectorySize(entry)
                        val dest = uniqueDest(targetBase, entry.name)
                        moveEntrySafe(entry, dest)
                        movedBytes += sz
                        movedCount++
                    }
                }
                AutoCleanupReport(freedBytes = movedBytes, deletedEntries = movedCount)
            }
        }

    private fun uniqueDest(parent: File, desiredName: String): File {
        var candidate = File(parent, desiredName)
        if (!candidate.exists()) return candidate
        val dotIdx = desiredName.lastIndexOf('.')
        val base = if (dotIdx > 0) desiredName.substring(0, dotIdx) else desiredName
        val ext = if (dotIdx > 0) desiredName.substring(dotIdx) else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(parent, "${base}_($i)$ext")
            i++
        }
        return candidate
    }

    private suspend fun moveEntrySafe(src: File, dest: File) {
        if (HardwareIoEngine.tryAtomicMove(src, dest)) return
        if (src.isDirectory) {
            HardwareIoEngine.copyTreeHardwareFast(
                source = src,
                destination = dest,
                onBytes = { _, _ -> },
                onFileCompleted = {}
            )
            HardwareIoEngine.deleteTreeHardwareFast(src)
        } else {
            HardwareIoEngine.copyFileHardwareFast(src, dest)
            HardwareIoEngine.fastUnlink(src)
        }
    }
}
