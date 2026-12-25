package com.example.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.github.junrar.Archive as JunrarArchive
import net.lingala.zip4j.ZipFile as Zip4jFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import net.lingala.zip4j.progress.ProgressMonitor
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.cpio.CpioArchiveInputStream
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

@Immutable
data class ArchiveEntryInfo(
    val name: String,
    val isDirectory: Boolean,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val method: String,
    val canExtractNatively: Boolean,
    val dataOffset: Long = -1L,
    val isEncrypted: Boolean = false
)

@Immutable
data class ArchiveListing(
    val formatLabel: String,
    val entries: List<ArchiveEntryInfo>,
    val canExtractAllNatively: Boolean,
    val isEncrypted: Boolean = false
)

@Immutable
data class ArchiveTestReport(
    val formatLabel: String,
    val testedFiles: Int,
    val failedFiles: Int,
    val totalBytesVerified: Long,
    val elapsedMs: Long,
    val errors: List<String>
)

object ArchiveEngine {

    private val RAR4_MAGIC = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00)
    private val RAR5_MAGIC = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00)
    private val SEVEN_Z_MAGIC = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val ZIP_EMPTY_MAGIC = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
    private val GZIP_MAGIC = byteArrayOf(0x1F, 0x8B.toByte())
    private val BZ2_MAGIC = byteArrayOf(0x42, 0x5A, 0x68)
    private val XZ_MAGIC = byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00)
    private val AR_MAGIC = "!<arch>\n".toByteArray(Charsets.US_ASCII)

    private const val IO_BUFFER_SIZE = 65_536

    private enum class ArchiveKind {
        ZIP, SEVEN_Z, RAR4, RAR5, DISK_IMAGE,
        TAR_PLAIN, TAR_GZ, TAR_BZ2, TAR_XZ,
        SINGLE_GZ, SINGLE_BZ2, SINGLE_XZ, SINGLE_LZMA,
        CPIO, AR_DEB
    }

    private data class CachedListing(
        val length: Long,
        val lastModified: Long,
        val listing: ArchiveListing
    )

    private val listingCache = ConcurrentHashMap<String, CachedListing>()

    private fun detectArchiveKind(file: File): ArchiveKind {
        val lowerName = file.name.lowercase(Locale.ROOT)
        val ext = file.extension.lowercase(Locale.ROOT)

        // Check disk image extensions first (ISO/IMG can have varied headers)
        if (ext == "iso" || ext == "img") {
            return ArchiveKind.DISK_IMAGE
        }

        val magic = ByteArray(8)
        val readLen = runCatching { FileInputStream(file).use { it.read(magic) } }.getOrDefault(0)

        if (readLen >= 6 && magic.copyOf(6).contentEquals(SEVEN_Z_MAGIC)) return ArchiveKind.SEVEN_Z
        if (readLen >= 8 && magic.copyOf(8).contentEquals(RAR5_MAGIC)) return ArchiveKind.RAR5
        if (readLen >= 7 && magic.copyOf(7).contentEquals(RAR4_MAGIC)) return ArchiveKind.RAR4
        if (readLen >= 4 && (magic.copyOf(4).contentEquals(ZIP_MAGIC) || magic.copyOf(4).contentEquals(ZIP_EMPTY_MAGIC))) {
            return ArchiveKind.ZIP
        }
        if (readLen >= 6 && magic.copyOf(6).contentEquals(XZ_MAGIC)) {
            return if (lowerName.endsWith(".tar.xz") || lowerName.endsWith(".txz")) ArchiveKind.TAR_XZ else ArchiveKind.SINGLE_XZ
        }
        if (readLen >= 3 && magic.copyOf(3).contentEquals(BZ2_MAGIC)) {
            return if (lowerName.endsWith(".tar.bz2") || lowerName.endsWith(".tbz2") || lowerName.endsWith(".tbz")) {
                ArchiveKind.TAR_BZ2
            } else {
                ArchiveKind.SINGLE_BZ2
            }
        }
        if (readLen >= 2 && magic.copyOf(2).contentEquals(GZIP_MAGIC)) {
            return if (lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz") || FastTarGzipEngine.isGzipWrappingTar(file)) {
                ArchiveKind.TAR_GZ
            } else {
                ArchiveKind.SINGLE_GZ
            }
        }
        if (readLen >= 8 && magic.copyOf(8).contentEquals(AR_MAGIC)) return ArchiveKind.AR_DEB
        if (FastTarGzipEngine.isPlainTarFile(file)) return ArchiveKind.TAR_PLAIN
        if (ext == "7z") return ArchiveKind.SEVEN_Z
        if (ext == "cpio") return ArchiveKind.CPIO
        if (ext == "ar" || ext == "deb") return ArchiveKind.AR_DEB
        if (ext == "lzma") return ArchiveKind.SINGLE_LZMA
        if (ext == "tar") return ArchiveKind.TAR_PLAIN
        if (lowerName.endsWith(".tar.gz") || ext == "tgz") return ArchiveKind.TAR_GZ
        if (lowerName.endsWith(".tar.bz2") || ext == "tbz2" || ext == "tbz") return ArchiveKind.TAR_BZ2
        if (lowerName.endsWith(".tar.xz") || ext == "txz") return ArchiveKind.TAR_XZ
        if (ext == "gz") return ArchiveKind.SINGLE_GZ
        if (ext == "bz2") return ArchiveKind.SINGLE_BZ2
        if (ext == "xz") return ArchiveKind.SINGLE_XZ
        if (ext == "cbr") return ArchiveKind.RAR4
        return ArchiveKind.ZIP
    }

    fun isFastIndexReady(file: File, password: String? = null, cacheBaseDir: File? = null): Boolean {
        val len = file.length()
        val mod = file.lastModified()
        val cacheKey = "${file.absolutePath}|${password.orEmpty().hashCode()}"
        listingCache[cacheKey]?.let { cached ->
            if (cached.length == len && cached.lastModified == mod) return true
        }
        return FastTarGzipEngine.hasValidDiskIndexCache(cacheBaseDir, file)
    }

    fun isBrowsableArchiveFile(fileName: String, openApkAsZip: Boolean): Boolean {
        return FileFormatters.isSupportedArchive(fileName) ||
            (openApkAsZip && FileFormatters.isApkPackageFile(fileName))
    }

    fun invalidateListingCache(file: File) {
        val prefix = "${file.absolutePath}|"
        listingCache.keys.filter { it.startsWith(prefix) }.forEach { listingCache.remove(it) }
    }

    fun trimMemoryCaches() {
        listingCache.clear()
    }

    private val WRITABLE_ZIP_EXTENSIONS = setOf("zip", "cbz", "jar")

    private val PRECOMPRESSED_EXTENSIONS = setOf(
        "mp4", "m4v", "mkv", "mov", "avi", "webm", "3gp", "ts",
        "mp3", "aac", "m4a", "ogg", "opus", "flac", "wma",
        "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif",
        "zip", "cbz", "jar", "apk", "apks", "apkm", "xapk", "aab", "rar", "7z", "gz", "tgz", "bz2", "xz", "lzma",
        "pdf", "docx", "xlsx", "pptx", "odt", "ods", "odp"
    )

    /**
     * Zero-I/O check safe to call on the main UI thread / during Compose composition.
     */
    fun isWritableZipExtension(fileNameOrPath: String): Boolean {
        val ext = fileNameOrPath.substringAfterLast('/', fileNameOrPath)
            .substringAfterLast('.', "")
            .lowercase(Locale.ROOT)
        return ext in WRITABLE_ZIP_EXTENSIONS
    }

    fun isWritableZipArchive(file: File): Boolean {
        if (!file.exists() || !file.isFile || !file.canWrite()) return false
        return detectArchiveKind(file) == ArchiveKind.ZIP
    }

    private fun shouldStoreWithoutCompression(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in PRECOMPRESSED_EXTENSIONS
    }

    private fun refreshZipListingCacheNow(archiveFile: File, password: String?) {
        invalidateListingCache(archiveFile)
        if (!archiveFile.exists() || !archiveFile.isFile) return
        runCatching {
            val fresh = inspectZipFast(archiveFile, password)
            val cacheKey = "${archiveFile.absolutePath}|${password.orEmpty().hashCode()}"
            listingCache[cacheKey] = CachedListing(
                length = archiveFile.length(),
                lastModified = archiveFile.lastModified(),
                listing = fresh
            )
        }
    }

    private const val ZIP4J_IO_BUFFER_BYTES = 256 * 1024

    private fun openZip4j(archiveFile: File, password: String?): Zip4jFile {
        val z = if (!password.isNullOrEmpty()) {
            Zip4jFile(archiveFile, password.toCharArray())
        } else {
            Zip4jFile(archiveFile)
        }
        z.bufferSize = ZIP4J_IO_BUFFER_BYTES
        return z
    }

    private suspend fun awaitZip4jMonitor(
        zip4j: Zip4jFile,
        totalFiles: Int,
        expectedTotalBytes: Long,
        defaultLabel: String,
        startMs: Long,
        preferExpectedTotal: Boolean = false,
        onProgress: ((TransferProgressUpdate) -> Unit)?
    ) {
        val pm = zip4j.progressMonitor
        val safeExpected = expectedTotalBytes.coerceAtLeast(1L)
        try {
            while (pm.state == ProgressMonitor.State.BUSY) {
                currentCoroutineContext().ensureActive()
                val rawWorkDone = pm.workCompleted.coerceAtLeast(0L)
                val totalWork = if (preferExpectedTotal) {
                    maxOf(safeExpected, rawWorkDone)
                } else {
                    pm.totalWork.takeIf { it > 0L } ?: maxOf(safeExpected, rawWorkDone)
                }
                val workDone = rawWorkDone.coerceIn(0L, totalWork)
                val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                val speed = (workDone * 1000L) / elapsed
                val remaining = (totalWork - workDone).coerceAtLeast(0L)
                val eta = if (speed > 0L) (remaining * 1000L) / speed else -1L
                val frac = (workDone.toDouble() / totalWork.toDouble()).coerceIn(0.0, 1.0)
                val estCompletedFiles = (frac * totalFiles).toInt().coerceIn(0, totalFiles)
                val activeName = pm.fileName
                    ?.takeIf { it.isNotBlank() }
                    ?.substringAfterLast('/')
                    ?.substringAfterLast('\\')
                    ?: defaultLabel
                onProgress?.invoke(
                    TransferProgressUpdate(
                        currentFileName = activeName,
                        completedFiles = estCompletedFiles,
                        totalFiles = totalFiles.coerceAtLeast(1),
                        bytesTransferred = workDone,
                        totalBytes = totalWork,
                        speedBytesPerSec = speed,
                        elapsedMs = elapsed,
                        etaMs = eta
                    )
                )
                delay(100L)
            }
        } catch (ce: CancellationException) {
            pm.isCancelAllTasks = true
            var waitCount = 0
            while (pm.state == ProgressMonitor.State.BUSY && waitCount < 40) {
                try {
                    Thread.sleep(50L)
                } catch (_: InterruptedException) {
                    break
                }
                waitCount++
            }
            throw ce
        }

        when (pm.result) {
            ProgressMonitor.Result.ERROR -> {
                throw (pm.exception ?: IllegalStateException("Operasi arsip ZIP gagal"))
            }
            ProgressMonitor.Result.CANCELLED -> {
                throw CancellationException("Operasi arsip ZIP dibatalkan")
            }
            else -> Unit
        }
    }

    fun sanitizeZipRelativePath(raw: String): String {
        val normalized = raw.replace('\\', '/').trim('/')
        if (normalized.isEmpty()) return ""
        require('\u0000' !in normalized) { "Path arsip tidak valid" }
        val safeParts = mutableListOf<String>()
        for (segment in normalized.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> continue
                segment == ".." -> error("Path traversal tidak diizinkan pada arsip ZIP")
                else -> safeParts.add(segment)
            }
        }
        return safeParts.joinToString("/")
    }

    suspend fun deleteEntriesFromZip(
        archiveFile: File,
        targetRelPaths: Set<String>,
        password: String? = null,
        onProgress: ((TransferProgressUpdate) -> Unit)? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            currentCoroutineContext().ensureActive()
            if (!archiveFile.exists() || !archiveFile.isFile) {
                error("File ZIP tidak ditemukan")
            }
            if (detectArchiveKind(archiveFile) != ArchiveKind.ZIP) {
                error("Penghapusan isi hanya didukung untuk arsip format ZIP (bukan RAR/7Z/TAR/ISO)")
            }
            if (!archiveFile.canWrite()) {
                error("File ZIP hanya-baca (tidak memiliki izin tulis)")
            }
            val cleanTargets = targetRelPaths
                .map { sanitizeZipRelativePath(it) }
                .filter { it.isNotEmpty() }
                .toSet()
            if (cleanTargets.isEmpty()) {
                error("Tidak ada item ZIP yang dipilih untuk dihapus")
            }

            val startMs = System.currentTimeMillis()
            val matchedHeaders = LinkedHashSet<String>()
            var removedCompressedBytes = 0L

            openZip4j(archiveFile, password).use { zip4j ->
                val allHeaders = zip4j.fileHeaders.orEmpty()
                for (header in allHeaders) {
                    currentCoroutineContext().ensureActive()
                    val rawName = header.fileName ?: continue
                    val norm = rawName.replace('\\', '/').trim('/')
                    if (norm.isEmpty()) continue
                    val matches = cleanTargets.any { target ->
                        norm == target || norm.startsWith("$target/")
                    }
                    if (matches) {
                        matchedHeaders.add(rawName)
                        removedCompressedBytes += header.compressedSize.coerceAtLeast(0L)
                    }
                }

                if (matchedHeaders.isEmpty()) {
                    error("Item tidak ditemukan di dalam arsip ZIP")
                }

                // Zip4j copies only the KEPT bytes to the temp ZIP (not the deleted bytes),
                // so using remaining bytes makes 0% -> 100% progress accurate even on 2GB+ ROM ZIPs.
                val expectedCopyBytes = (archiveFile.length() - removedCompressedBytes)
                    .coerceAtLeast(1L)
                val firstLabel = matchedHeaders.first().trimEnd('/').substringAfterLast('/')
                onProgress?.invoke(
                    TransferProgressUpdate(
                        currentFileName = firstLabel,
                        completedFiles = 0,
                        totalFiles = matchedHeaders.size,
                        bytesTransferred = 0L,
                        totalBytes = expectedCopyBytes,
                        speedBytesPerSec = 0L,
                        elapsedMs = 0L,
                        etaMs = -1L
                    )
                )

                zip4j.isRunInThread = true
                zip4j.removeFiles(matchedHeaders.toList())
                awaitZip4jMonitor(
                    zip4j = zip4j,
                    totalFiles = matchedHeaders.size,
                    expectedTotalBytes = expectedCopyBytes,
                    defaultLabel = firstLabel,
                    startMs = startMs,
                    preferExpectedTotal = true,
                    onProgress = onProgress
                )
            }

            refreshZipListingCacheNow(archiveFile, password)

            val finalBytes = archiveFile.length().coerceAtLeast(1L)
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            onProgress?.invoke(
                TransferProgressUpdate(
                    currentFileName = archiveFile.name,
                    completedFiles = matchedHeaders.size,
                    totalFiles = matchedHeaders.size,
                    bytesTransferred = finalBytes,
                    totalBytes = finalBytes,
                    speedBytesPerSec = (finalBytes * 1000L) / elapsed,
                    elapsedMs = elapsed,
                    etaMs = 0L
                )
            )
            matchedHeaders.size
        }.also {
            if (it.exceptionOrNull() is CancellationException) throw it.exceptionOrNull()!!
        }
    }

    suspend fun addFilesToZip(
        archiveFile: File,
        sources: List<File>,
        targetSubDir: String = "",
        password: String? = null,
        onProgress: ((TransferProgressUpdate) -> Unit)? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            currentCoroutineContext().ensureActive()
            if (!archiveFile.exists() || !archiveFile.isFile) {
                error("File ZIP tidak ditemukan")
            }
            if (detectArchiveKind(archiveFile) != ArchiveKind.ZIP) {
                error("Penambahan isi hanya didukung untuk arsip format ZIP (bukan RAR/7Z/TAR/ISO)")
            }
            if (!archiveFile.canWrite()) {
                error("File ZIP hanya-baca (tidak memiliki izin tulis)")
            }
            val cleanSubDir = sanitizeZipRelativePath(targetSubDir)
            val archiveCanonical = runCatching { archiveFile.canonicalPath }.getOrDefault(archiveFile.absolutePath)
            val validSources = sources.filter { src ->
                src.exists() && runCatching { src.canonicalPath }.getOrDefault(src.absolutePath) != archiveCanonical
            }
            if (validSources.isEmpty()) {
                error("Tidak ada file atau folder valid untuk ditambahkan ke ZIP")
            }

            // Collect flat plan: real files grouped by (parentFolderInZip, useStore) + empty dirs
            val fileGroups = LinkedHashMap<Pair<String, Boolean>, MutableList<File>>()
            val emptyDirEntries = LinkedHashSet<String>()
            val allPlannedNormPaths = HashSet<String>()
            var totalBytes = 0L
            var totalItemCount = 0

            val activeContext = currentCoroutineContext()
            fun walkSource(file: File, baseRelPath: String) {
                activeContext.ensureActive()
                val safeRel = sanitizeZipRelativePath(baseRelPath)
                if (safeRel.isEmpty()) return
                if (file.isDirectory) {
                    val children = file.listFiles().orEmpty()
                    if (children.isEmpty()) {
                        emptyDirEntries.add("$safeRel/")
                        allPlannedNormPaths.add(safeRel)
                        totalItemCount++
                    } else {
                        for (child in children) {
                            walkSource(child, "$safeRel/${child.name}")
                        }
                    }
                } else if (file.isFile) {
                    val parentDirInZip = safeRel.substringBeforeLast('/', "")
                    val useStore = shouldStoreWithoutCompression(file.name)
                    fileGroups.getOrPut(parentDirInZip to useStore) { mutableListOf() }.add(file)
                    allPlannedNormPaths.add(safeRel)
                    totalBytes += file.length().coerceAtLeast(0L)
                    totalItemCount++
                }
            }

            for (src in validSources) {
                val rel = if (cleanSubDir.isEmpty()) src.name else "$cleanSubDir/${src.name}"
                walkSource(src, rel)
            }

            if (totalItemCount == 0) {
                error("Tidak ada isi file untuk ditambahkan ke ZIP")
            }

            val startMs = System.currentTimeMillis()
            val safeTotalBytes = totalBytes.coerceAtLeast(1L)

            // Step 1: If any destination paths already exist inside the ZIP, remove them all
            // in ONE single pass (instead of rewriting the entire ZIP once per colliding file!).
            val existingHeaders = runCatching {
                openZip4j(archiveFile, password).use { it.fileHeaders.orEmpty() }
            }.getOrDefault(emptyList())
            val existingNormSet = existingHeaders.mapNotNull { it.fileName?.replace('\\', '/')?.trim('/') }.toHashSet()
            val collidingHeaders = existingHeaders.mapNotNull { fh ->
                val raw = fh.fileName ?: return@mapNotNull null
                val norm = raw.replace('\\', '/').trim('/')
                if (norm in allPlannedNormPaths && !raw.endsWith("/")) raw else null
            }
            if (collidingHeaders.isNotEmpty()) {
                val collidingBytes = existingHeaders
                    .filter { it.fileName in collidingHeaders }
                    .sumOf { it.compressedSize.coerceAtLeast(0L) }
                val expectedKeepBytes = (archiveFile.length() - collidingBytes).coerceAtLeast(1L)
                openZip4j(archiveFile, password).use { removeZip ->
                    removeZip.isRunInThread = true
                    removeZip.removeFiles(collidingHeaders)
                    awaitZip4jMonitor(
                        zip4j = removeZip,
                        totalFiles = collidingHeaders.size,
                        expectedTotalBytes = expectedKeepBytes,
                        defaultLabel = "Menimpa ${collidingHeaders.size} item...",
                        startMs = startMs,
                        preferExpectedTotal = true,
                        onProgress = onProgress
                    )
                }
            }

            // Step 2: Append grouped files in minimal Zip4j batch calls (single open + append per group!)
            var completedBeforeGroup = 0
            var bytesBeforeGroup = 0L

            for ((groupKey, batchFiles) in fileGroups) {
                currentCoroutineContext().ensureActive()
                val (folderInZip, useStore) = groupKey
                val groupBytes = batchFiles.sumOf { it.length().coerceAtLeast(0L) }.coerceAtLeast(1L)
                val params = ZipParameters().apply {
                    isOverrideExistingFilesInZip = false
                    compressionMethod = if (useStore) CompressionMethod.STORE else CompressionMethod.DEFLATE
                    compressionLevel = CompressionLevel.FAST
                    if (folderInZip.isNotEmpty()) {
                        rootFolderNameInZip = folderInZip
                    }
                    if (!password.isNullOrEmpty()) {
                        isEncryptFiles = true
                        encryptionMethod = EncryptionMethod.AES
                        aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                    }
                }
                openZip4j(archiveFile, password).use { batchZip ->
                    batchZip.isRunInThread = true
                    batchZip.addFiles(batchFiles, params)
                    awaitZip4jMonitor(
                        zip4j = batchZip,
                        totalFiles = totalItemCount,
                        expectedTotalBytes = groupBytes,
                        defaultLabel = batchFiles.first().name,
                        startMs = startMs,
                        onProgress = { sub ->
                            val overallBytes = (bytesBeforeGroup + sub.bytesTransferred).coerceAtMost(safeTotalBytes)
                            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            val speed = (overallBytes * 1000L) / elapsed
                            val remaining = (safeTotalBytes - overallBytes).coerceAtLeast(0L)
                            val eta = if (speed > 0L) (remaining * 1000L) / speed else -1L
                            val subCompleted = ((sub.bytesTransferred * batchFiles.size) / sub.totalBytes.coerceAtLeast(1L)).toInt()
                                .coerceIn(0, batchFiles.size)
                            onProgress?.invoke(
                                TransferProgressUpdate(
                                    currentFileName = sub.currentFileName,
                                    completedFiles = (completedBeforeGroup + subCompleted).coerceAtMost(totalItemCount),
                                    totalFiles = totalItemCount,
                                    bytesTransferred = overallBytes,
                                    totalBytes = safeTotalBytes,
                                    speedBytesPerSec = speed,
                                    elapsedMs = elapsed,
                                    etaMs = eta
                                )
                            )
                        }
                    )
                }
                completedBeforeGroup += batchFiles.size
                bytesBeforeGroup += groupBytes
            }

            // Step 3: Add any empty directory entries cleanly (STORE, entrySize=0, skip if already exists)
            if (emptyDirEntries.isNotEmpty()) {
                openZip4j(archiveFile, password).use { dirZip ->
                    dirZip.isRunInThread = false
                    for (dirEntry in emptyDirEntries) {
                        currentCoroutineContext().ensureActive()
                        val normDir = dirEntry.trim('/')
                        if (normDir in existingNormSet) continue
                        val params = ZipParameters().apply {
                            compressionMethod = CompressionMethod.STORE
                            isOverrideExistingFilesInZip = false
                            fileNameInZip = dirEntry
                            entrySize = 0L
                        }
                        dirZip.addStream(ByteArrayInputStream(ByteArray(0)), params)
                        completedBeforeGroup++
                    }
                }
            }

            refreshZipListingCacheNow(archiveFile, password)
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            onProgress?.invoke(
                TransferProgressUpdate(
                    currentFileName = archiveFile.name,
                    completedFiles = totalItemCount,
                    totalFiles = totalItemCount,
                    bytesTransferred = safeTotalBytes,
                    totalBytes = safeTotalBytes,
                    speedBytesPerSec = (safeTotalBytes * 1000L) / elapsed,
                    elapsedMs = elapsed,
                    etaMs = 0L
                )
            )
            totalItemCount
        }.also {
            if (it.exceptionOrNull() is CancellationException) throw it.exceptionOrNull()!!
        }
    }

    suspend fun createFolderInZip(
        archiveFile: File,
        parentSubDir: String,
        folderName: String,
        password: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            currentCoroutineContext().ensureActive()
            if (!archiveFile.exists() || !archiveFile.isFile) {
                error("File ZIP tidak ditemukan")
            }
            if (detectArchiveKind(archiveFile) != ArchiveKind.ZIP) {
                error("Pembuatan folder hanya didukung untuk arsip format ZIP")
            }
            if (!archiveFile.canWrite()) {
                error("File ZIP hanya-baca (tidak memiliki izin tulis)")
            }
            val cleanName = folderName.trim()
            require(cleanName.isNotEmpty() && '/' !in cleanName && '\\' !in cleanName && cleanName != "." && cleanName != "..") {
                "Nama folder tidak valid"
            }
            val cleanParent = sanitizeZipRelativePath(parentSubDir)
            val entryRel = if (cleanParent.isEmpty()) cleanName else "$cleanParent/$cleanName"
            openZip4j(archiveFile, password).use { zip4j ->
                val alreadyExists = runCatching { zip4j.fileHeaders.orEmpty() }
                    .getOrDefault(emptyList())
                    .any { it.fileName?.replace('\\', '/')?.trim('/') == entryRel }
                if (!alreadyExists) {
                    val params = ZipParameters().apply {
                        compressionMethod = CompressionMethod.STORE
                        isOverrideExistingFilesInZip = false
                        fileNameInZip = "$entryRel/"
                        entrySize = 0L
                    }
                    zip4j.addStream(ByteArrayInputStream(ByteArray(0)), params)
                }
            }
            refreshZipListingCacheNow(archiveFile, password)
            entryRel
        }
    }

    fun peekCachedListing(file: File, password: String? = null): ArchiveListing? {
        if (!file.exists() || !file.isFile) return null
        val len = file.length()
        val mod = file.lastModified()
        val exactKey = "${file.absolutePath}|${password.orEmpty().hashCode()}"
        listingCache[exactKey]?.let { cached ->
            if (cached.length == len && cached.lastModified == mod) return cached.listing
        }
        if (password.isNullOrEmpty()) {
            val prefix = "${file.absolutePath}|"
            listingCache.entries.firstOrNull { (k, v) ->
                k.startsWith(prefix) && v.length == len && v.lastModified == mod
            }?.let { return it.value.listing }
        }
        return null
    }

    data class ArchiveVirtualDir(
        val name: String,
        val relPath: String,
        val childDirCount: Int,
        val childFileCount: Int
    )

    fun listImmediateChildren(
        listing: ArchiveListing,
        parentRelDir: String
    ): Pair<List<ArchiveVirtualDir>, List<ArchiveEntryInfo>> {
        val normalizedParent = parentRelDir.replace('\\', '/').trim('/')
        val prefix = if (normalizedParent.isEmpty()) "" else "$normalizedParent/"

        val directDirNames = LinkedHashSet<String>()
        val directFiles = ArrayList<ArchiveEntryInfo>()
        // Track immediate child dir & file names inside each direct subfolder so counts are accurate
        val subDirChildDirs = HashMap<String, HashSet<String>>()
        val subDirChildFiles = HashMap<String, HashSet<String>>()

        for (entry in listing.entries) {
            val norm = entry.name.replace('\\', '/').trim('/')
            if (norm.isEmpty()) continue
            if (prefix.isNotEmpty() && !norm.startsWith(prefix)) continue
            val remainder = if (prefix.isEmpty()) norm else norm.substring(prefix.length)
            if (remainder.isEmpty()) continue

            val slashIdx = remainder.indexOf('/')
            if (slashIdx < 0) {
                if (entry.isDirectory) {
                    directDirNames.add(remainder)
                } else {
                    directFiles.add(entry)
                }
            } else {
                val childDirName = remainder.substring(0, slashIdx)
                if (childDirName.isEmpty()) continue
                directDirNames.add(childDirName)
                val nestedRest = remainder.substring(slashIdx + 1)
                if (nestedRest.isNotEmpty()) {
                    val nestedSlash = nestedRest.indexOf('/')
                    if (nestedSlash < 0) {
                        if (entry.isDirectory) {
                            subDirChildDirs.getOrPut(childDirName) { HashSet() }.add(nestedRest)
                        } else {
                            subDirChildFiles.getOrPut(childDirName) { HashSet() }.add(nestedRest)
                        }
                    } else {
                        val grandChildDir = nestedRest.substring(0, nestedSlash)
                        if (grandChildDir.isNotEmpty()) {
                            subDirChildDirs.getOrPut(childDirName) { HashSet() }.add(grandChildDir)
                        }
                    }
                }
            }
        }

        val dirs = directDirNames.map { dirName ->
            val rel = if (normalizedParent.isEmpty()) dirName else "$normalizedParent/$dirName"
            ArchiveVirtualDir(
                name = dirName,
                relPath = rel,
                childDirCount = subDirChildDirs[dirName]?.size ?: 0,
                childFileCount = subDirChildFiles[dirName]?.size ?: 0
            )
        }
        return dirs to directFiles
    }

    fun expandSelectionToEntryNames(
        listing: ArchiveListing,
        selectedRelPaths: Set<String>
    ): Set<String> {
        val normalizedSelections = selectedRelPaths
            .map { it.replace('\\', '/').trim('/') }
            .filter { it.isNotEmpty() }
        if (normalizedSelections.isEmpty()) return emptySet()

        val matched = LinkedHashSet<String>()
        for (entry in listing.entries) {
            val norm = entry.name.replace('\\', '/').trim('/')
            if (norm.isEmpty()) continue
            for (sel in normalizedSelections) {
                if (norm == sel || norm.startsWith("$sel/")) {
                    matched.add(entry.name)
                    break
                }
            }
        }
        return matched
    }

    fun isLargeSequentialArchive(file: File): Boolean {
        if (file.length() < 1L * 1024L * 1024L) return false
        val lower = file.name.lowercase(Locale.ROOT)
        return lower.endsWith(".tgz") || lower.endsWith(".tar.gz") ||
            lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") || lower.endsWith(".tbz") ||
            lower.endsWith(".tar.xz") || lower.endsWith(".txz")
    }

    private fun tarStreamFactoryFor(kind: ArchiveKind, verifyCrc: Boolean = false): (InputStream) -> InputStream = when (kind) {
        ArchiveKind.TAR_GZ -> { raw -> FastTarGzipEngine.FastNativeGzipInputStream(raw, verifyCrc = verifyCrc) }
        ArchiveKind.TAR_BZ2 -> { raw -> BZip2CompressorInputStream(BufferedInputStream(raw, 262_144), true) }
        ArchiveKind.TAR_XZ -> { raw -> XZCompressorInputStream(BufferedInputStream(raw, 262_144), true) }
        else -> { raw -> raw }
    }

    suspend fun inspectArchive(
        file: File,
        password: String? = null,
        cacheBaseDir: File? = null,
        onScanProgress: ((TransferProgressUpdate) -> Unit)? = null
    ): Result<ArchiveListing> = withContext(Dispatchers.IO) {
        runCatching {
            require(file.exists() && file.isFile) { "File arsip tidak ditemukan" }
            val len = file.length()
            val mod = file.lastModified()
            val cacheKey = "${file.absolutePath}|${password.orEmpty().hashCode()}"
            listingCache[cacheKey]?.let { cached ->
                if (cached.length == len && cached.lastModified == mod) {
                    return@runCatching cached.listing
                }
            }

            val listing = when (detectArchiveKind(file)) {
                ArchiveKind.DISK_IMAGE -> DiskImageEngine.inspectDiskImage(file).getOrThrow()
                ArchiveKind.SEVEN_Z -> inspectSevenZipFast(file, password)
                ArchiveKind.RAR5 -> inspectRar5Fast(file)
                ArchiveKind.RAR4 -> inspectRar4WithJunrar(file, password)
                ArchiveKind.TAR_PLAIN -> FastTarGzipEngine.inspectPlainTarSeekFast(file)
                ArchiveKind.TAR_GZ -> FastTarGzipEngine.inspectCompressedTarFast(
                    file = file,
                    formatLabel = "TGZ / TAR.GZ",
                    streamFactory = tarStreamFactoryFor(ArchiveKind.TAR_GZ, verifyCrc = false),
                    cacheBaseDir = cacheBaseDir,
                    onProgress = onScanProgress
                )
                ArchiveKind.TAR_BZ2 -> FastTarGzipEngine.inspectCompressedTarFast(
                    file = file,
                    formatLabel = "TAR.BZ2",
                    streamFactory = tarStreamFactoryFor(ArchiveKind.TAR_BZ2, verifyCrc = false),
                    cacheBaseDir = cacheBaseDir,
                    onProgress = onScanProgress
                )
                ArchiveKind.TAR_XZ -> FastTarGzipEngine.inspectCompressedTarFast(
                    file = file,
                    formatLabel = "TAR.XZ",
                    streamFactory = tarStreamFactoryFor(ArchiveKind.TAR_XZ, verifyCrc = false),
                    cacheBaseDir = cacheBaseDir,
                    onProgress = onScanProgress
                )
                ArchiveKind.SINGLE_GZ -> inspectSingleCompressed(file, "GZIP")
                ArchiveKind.SINGLE_BZ2 -> inspectSingleCompressed(file, "BZIP2")
                ArchiveKind.SINGLE_XZ -> inspectSingleCompressed(file, "XZ")
                ArchiveKind.SINGLE_LZMA -> inspectSingleCompressed(file, "LZMA")
                ArchiveKind.CPIO -> inspectCpioArchive(file)
                ArchiveKind.AR_DEB -> inspectArArchive(file)
                ArchiveKind.ZIP -> inspectZipFast(file, password)
            }

            if (listingCache.size > 24) listingCache.clear()
            listingCache[cacheKey] = CachedListing(len, mod, listing)
            listing
        }
    }

    /**
     * Lightning-fast O(1) header-only listing for .7z archives using SevenZFile over FileChannel (API 24+ safe).
     */
    private fun inspectSevenZipFast(file: File, password: String?): ArchiveListing {
        val entries = ArrayList<ArchiveEntryInfo>(64)
        RandomAccessFile(file, "r").use { raf ->
            val sevenZ = if (password.isNullOrEmpty()) {
                SevenZFile(raf.channel, file.name)
            } else {
                SevenZFile(raf.channel, file.name, password.toCharArray())
            }
            sevenZ.use { sz ->
                for (entry in sz.entries) {
                    val normalizedName = entry.name.orEmpty().replace('\\', '/')
                    if (normalizedName.isEmpty()) continue
                    val methodNames = runCatching {
                        entry.contentMethods?.joinToString("+") { it.method.name }
                    }.getOrNull().orEmpty().ifBlank { "LZMA2" }
                    entries.add(
                        ArchiveEntryInfo(
                            name = normalizedName,
                            isDirectory = entry.isDirectory || normalizedName.endsWith("/"),
                            compressedSize = entry.size.coerceAtLeast(0L),
                            uncompressedSize = entry.size.coerceAtLeast(0L),
                            method = methodNames,
                            canExtractNatively = true
                        )
                    )
                }
            }
        }
        return ArchiveListing(
            formatLabel = "7-Zip",
            entries = entries,
            canExtractAllNatively = true
        )
    }

    private fun openTarStream(file: File, kind: ArchiveKind): TarArchiveInputStream {
        val raw = BufferedInputStream(FileInputStream(file), IO_BUFFER_SIZE)
        val decompressed: InputStream = when (kind) {
            ArchiveKind.TAR_GZ -> GzipCompressorInputStream(raw)
            ArchiveKind.TAR_BZ2 -> BZip2CompressorInputStream(raw)
            ArchiveKind.TAR_XZ -> XZCompressorInputStream(raw)
            else -> raw
        }
        return TarArchiveInputStream(decompressed)
    }

    private fun inspectTarArchive(file: File, kind: ArchiveKind): ArchiveListing {
        val entries = ArrayList<ArchiveEntryInfo>(64)
        val label = when (kind) {
            ArchiveKind.TAR_GZ -> "TAR.GZ"
            ArchiveKind.TAR_BZ2 -> "TAR.BZ2"
            ArchiveKind.TAR_XZ -> "TAR.XZ"
            else -> "TAR"
        }
        openTarStream(file, kind).use { tis ->
            var entry = tis.nextTarEntry
            while (entry != null) {
                val normalized = entry.name.orEmpty().replace('\\', '/').trimStart('/')
                if (normalized.isNotEmpty()) {
                    entries.add(
                        ArchiveEntryInfo(
                            name = normalized,
                            isDirectory = entry.isDirectory || normalized.endsWith("/"),
                            compressedSize = entry.size.coerceAtLeast(0L),
                            uncompressedSize = entry.size.coerceAtLeast(0L),
                            method = label,
                            canExtractNatively = true
                        )
                    )
                }
                entry = tis.nextTarEntry
            }
        }
        return ArchiveListing(
            formatLabel = label,
            entries = entries,
            canExtractAllNatively = true
        )
    }

    private fun inspectSingleCompressed(file: File, formatLabel: String): ArchiveListing {
        val innerName = file.nameWithoutExtension.ifBlank { "${file.name}.out" }
        return ArchiveListing(
            formatLabel = formatLabel,
            entries = listOf(
                ArchiveEntryInfo(
                    name = innerName,
                    isDirectory = false,
                    compressedSize = file.length(),
                    uncompressedSize = file.length(),
                    method = formatLabel,
                    canExtractNatively = true
                )
            ),
            canExtractAllNatively = true
        )
    }

    private fun inspectCpioArchive(file: File): ArchiveListing {
        val entries = ArrayList<ArchiveEntryInfo>(64)
        CpioArchiveInputStream(BufferedInputStream(FileInputStream(file), IO_BUFFER_SIZE)).use { cis ->
            var entry = cis.nextCPIOEntry
            while (entry != null) {
                val normalized = entry.name.orEmpty().replace('\\', '/').trimStart('/')
                if (normalized.isNotEmpty()) {
                    entries.add(
                        ArchiveEntryInfo(
                            name = normalized,
                            isDirectory = entry.isDirectory || normalized.endsWith("/"),
                            compressedSize = entry.size.coerceAtLeast(0L),
                            uncompressedSize = entry.size.coerceAtLeast(0L),
                            method = "CPIO",
                            canExtractNatively = true
                        )
                    )
                }
                entry = cis.nextCPIOEntry
            }
        }
        return ArchiveListing(formatLabel = "CPIO", entries = entries, canExtractAllNatively = true)
    }

    private fun inspectArArchive(file: File): ArchiveListing {
        val entries = ArrayList<ArchiveEntryInfo>(16)
        val label = if (file.extension.equals("deb", ignoreCase = true)) "DEB (AR)" else "AR"
        ArArchiveInputStream(BufferedInputStream(FileInputStream(file), IO_BUFFER_SIZE)).use { ais ->
            var entry = ais.nextArEntry
            while (entry != null) {
                val normalized = entry.name.orEmpty().trim().trimEnd('/')
                if (normalized.isNotEmpty()) {
                    entries.add(
                        ArchiveEntryInfo(
                            name = normalized,
                            isDirectory = entry.isDirectory,
                            compressedSize = entry.size.coerceAtLeast(0L),
                            uncompressedSize = entry.size.coerceAtLeast(0L),
                            method = label,
                            canExtractNatively = true
                        )
                    )
                }
                entry = ais.nextArEntry
            }
        }
        return ArchiveListing(formatLabel = label, entries = entries, canExtractAllNatively = true)
    }

    /**
     * Lightning-fast central-directory reader using Zip4j (supports AES-128/256 & ZipCrypto)
     * with automatic ZipFile / ZipInputStream fallback.
     */
    private fun inspectZipFast(file: File, password: String? = null): ArchiveListing {
        val entries = ArrayList<ArchiveEntryInfo>(64)
        var anyEncrypted = false
        val zip4jOk = runCatching {
            val z4 = if (password.isNullOrEmpty()) Zip4jFile(file) else Zip4jFile(file, password.toCharArray())
            val headers = z4.fileHeaders.orEmpty()
            for (fh in headers) {
                val normalizedName = fh.fileName.orEmpty().replace('\\', '/')
                if (normalizedName.isEmpty()) continue
                val enc = fh.isEncrypted
                if (enc) anyEncrypted = true
                val methodLabel = buildString {
                    append(fh.compressionMethod?.name ?: "DEFLATE")
                    if (enc) {
                        val encName = fh.encryptionMethod?.name ?: "ENC"
                        append(" ($encName)")
                    }
                }
                entries.add(
                    ArchiveEntryInfo(
                        name = normalizedName,
                        isDirectory = fh.isDirectory || normalizedName.endsWith("/"),
                        compressedSize = fh.compressedSize.coerceAtLeast(0L),
                        uncompressedSize = fh.uncompressedSize.coerceAtLeast(0L),
                        method = methodLabel,
                        canExtractNatively = true,
                        isEncrypted = enc
                    )
                )
            }
            true
        }.getOrDefault(false)

        if (!zip4jOk) {
            entries.clear()
            try {
                ZipFile(file).use { zf ->
                    val enumEntries = zf.entries()
                    while (enumEntries.hasMoreElements()) {
                        val entry = enumEntries.nextElement()
                        val normalizedName = entry.name.replace('\\', '/')
                        entries.add(
                            ArchiveEntryInfo(
                                name = normalizedName,
                                isDirectory = entry.isDirectory || normalizedName.endsWith("/"),
                                compressedSize = entry.compressedSize.coerceAtLeast(0L),
                                uncompressedSize = entry.size.coerceAtLeast(0L),
                                method = if (entry.method == ZipEntry.STORED) "STORE" else "DEFLATE",
                                canExtractNatively = true
                            )
                        )
                    }
                }
            } catch (_: Throwable) {
                entries.clear()
                ZipInputStream(BufferedInputStream(FileInputStream(file), IO_BUFFER_SIZE)).use { zis ->
                    var entry: ZipEntry? = zis.nextEntry
                    while (entry != null) {
                        val normalizedName = entry.name.replace('\\', '/')
                        entries.add(
                            ArchiveEntryInfo(
                                name = normalizedName,
                                isDirectory = entry.isDirectory || normalizedName.endsWith("/"),
                                compressedSize = entry.compressedSize.coerceAtLeast(0L),
                                uncompressedSize = entry.size.coerceAtLeast(0L),
                                method = if (entry.method == ZipEntry.STORED) "STORE" else "DEFLATE",
                                canExtractNatively = true
                            )
                        )
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        }
        val ext = file.extension.uppercase(Locale.ROOT)
        val formatLabel = when (ext) {
            "APK", "APKS", "APKM", "XAPK", "JAR", "WAR", "CBZ", "EPUB" -> "$ext (ZIP)"
            else -> if (anyEncrypted) "ZIP (Terenkripsi)" else "ZIP"
        }
        return ArchiveListing(
            formatLabel = formatLabel,
            entries = entries,
            canExtractAllNatively = true,
            isEncrypted = anyEncrypted
        )
    }

    /**
     * Full WinRAR-compatible RAR4 reader powered by junrar (supports Store + Compressed + Password RAR4),
     * falling back to fast raw header scan if junrar encounters an unusual archive.
     */
    private fun inspectRar4WithJunrar(file: File, password: String?): ArchiveListing {
        val junrarResult = runCatching {
            val entries = ArrayList<ArchiveEntryInfo>(64)
            var anyEncrypted = false
            val archive = if (password.isNullOrEmpty()) {
                JunrarArchive(file)
            } else {
                JunrarArchive(file, password)
            }
            archive.use { rar ->
                for (fh in rar.fileHeaders) {
                    val rawName = fh.fileName.orEmpty().replace('\\', '/').trimStart('/')
                    if (rawName.isEmpty()) continue
                    val enc = fh.isEncrypted
                    if (enc) anyEncrypted = true
                    val methodLabel = buildString {
                        append(
                            when {
                                fh.isDirectory -> "DIR"
                                fh.fullPackSize == fh.fullUnpackSize -> "STORE"
                                fh.isSolid -> "RAR4 Solid"
                                else -> "RAR4"
                            }
                        )
                        if (enc) append(" (Sandi)")
                    }
                    entries.add(
                        ArchiveEntryInfo(
                            name = rawName,
                            isDirectory = fh.isDirectory,
                            compressedSize = fh.fullPackSize.coerceAtLeast(0L),
                            uncompressedSize = fh.fullUnpackSize.coerceAtLeast(0L),
                            method = methodLabel,
                            canExtractNatively = true,
                            isEncrypted = enc
                        )
                    )
                }
            }
            ArchiveListing(
                formatLabel = if (anyEncrypted) "RAR (Terenkripsi)" else "RAR4 (WinRAR)",
                entries = entries,
                canExtractAllNatively = true,
                isEncrypted = anyEncrypted
            )
        }
        return junrarResult.getOrElse { inspectRar4Fast(file) }
    }

    /**
     * Fast buffered header-block scanner for RAR4 archives (fallback).
     */
    private fun inspectRar4Fast(file: File): ArchiveListing {
        val entries = ArrayList<ArchiveEntryInfo>(64)
        val headerBuf = ByteArray(512)
        RandomAccessFile(file, "r").use { raf ->
            val fileLen = raf.length()
            var pos = 7L // After RAR4 signature
            while (pos + 7 <= fileLen) {
                raf.seek(pos)
                val baseRead = raf.read(headerBuf, 0, minOf(headerBuf.size.toLong(), fileLen - pos).toInt())
                if (baseRead < 7) break

                val headType = headerBuf[2].toInt() and 0xFF
                val headFlags = u16LE(headerBuf, 3)
                val headSize = u16LE(headerBuf, 5)
                if (headSize < 7) break

                if (headType == 0x74) { // FILE_HEAD
                    val block = if (headSize <= baseRead) {
                        headerBuf
                    } else {
                        ByteArray(headSize).also { full ->
                            System.arraycopy(headerBuf, 0, full, 0, baseRead)
                            raf.readFully(full, baseRead, headSize - baseRead)
                        }
                    }
                    if (headSize >= 32) {
                        val packSizeLow = u32LE(block, 7)
                        val unpSizeLow = u32LE(block, 11)
                        val method = block[25].toInt() and 0xFF
                        val nameSize = u16LE(block, 26)
                        val attr = u32LE(block, 28)

                        var cursor = 32
                        var packSize = packSizeLow
                        var unpSize = unpSizeLow
                        if ((headFlags and 0x0100) != 0 && cursor + 8 <= headSize) {
                            val highPack = u32LE(block, cursor)
                            val highUnp = u32LE(block, cursor + 4)
                            packSize = packSizeLow or (highPack shl 32)
                            unpSize = unpSizeLow or (highUnp shl 32)
                            cursor += 8
                        }

                        val safeNameLen = nameSize.coerceAtMost((headSize - cursor).coerceAtLeast(0))
                        var cleanLen = safeNameLen
                        for (i in 0 until safeNameLen) {
                            if (block[cursor + i] == 0.toByte()) {
                                cleanLen = i
                                break
                            }
                        }
                        val entryName = String(block, cursor, cleanLen, Charsets.UTF_8).replace('\\', '/')
                        val isDir = ((headFlags and 0x00E0) == 0x00E0) || ((attr and 0x10L) != 0L)
                        val isStored = method == 0x30
                        val dataOffset = pos + headSize

                        entries.add(
                            ArchiveEntryInfo(
                                name = entryName,
                                isDirectory = isDir,
                                compressedSize = packSize,
                                uncompressedSize = unpSize,
                                method = if (isStored) "STORE" else "RAR4 (m${method - 0x30})",
                                canExtractNatively = isStored || isDir,
                                dataOffset = dataOffset
                            )
                        )
                        pos += headSize + packSize
                    } else {
                        pos += headSize
                    }
                } else {
                    val addSize = if ((headFlags and 0x8000) != 0 && headSize >= 11 && baseRead >= 11) {
                        u32LE(headerBuf, 7)
                    } else 0L
                    if (headType == 0x7B) break // ENDARC
                    pos += headSize + addSize
                }
            }
        }
        return ArchiveListing(
            formatLabel = "RAR4",
            entries = entries,
            canExtractAllNatively = entries.all { it.canExtractNatively }
        )
    }

    /**
     * Fast buffered header-block scanner for RAR5 archives (single read per header block).
     */
    private fun inspectRar5Fast(file: File): ArchiveListing {
        val entries = ArrayList<ArchiveEntryInfo>(64)
        val probeBuf = ByteArray(20)
        val smallHeaderBuf = ByteArray(512)
        RandomAccessFile(file, "r").use { raf ->
            val fileLen = raf.length()
            var pos = 8L // After RAR5 signature
            while (pos + 6 <= fileLen) {
                raf.seek(pos)
                val probeRead = raf.read(probeBuf, 0, minOf(probeBuf.size.toLong(), fileLen - pos).toInt())
                if (probeRead < 6) break

                val (headerSize, afterSizeIdx) = readVIntFromBuf(probeBuf, 4, probeRead)
                val headerStart = pos + afterSizeIdx
                if (headerSize <= 0L || headerStart + headerSize > fileLen) break
                val hSizeInt = headerSize.coerceAtMost(65_536L).toInt()

                val hBuf = if (hSizeInt <= smallHeaderBuf.size) smallHeaderBuf else ByteArray(hSizeInt)
                val alreadyHave = (probeRead - afterSizeIdx).coerceIn(0, hSizeInt)
                if (alreadyHave > 0) {
                    System.arraycopy(probeBuf, afterSizeIdx, hBuf, 0, alreadyHave)
                }
                if (alreadyHave < hSizeInt) {
                    raf.seek(headerStart + alreadyHave)
                    raf.readFully(hBuf, alreadyHave, hSizeInt - alreadyHave)
                }

                var idx = 0
                val (headerTypeLong, idx1) = readVIntFromBuf(hBuf, idx, hSizeInt)
                val headerType = headerTypeLong.toInt()
                idx = idx1
                val (headerFlags, idx2) = readVIntFromBuf(hBuf, idx, hSizeInt)
                idx = idx2
                if ((headerFlags and 0x01L) != 0L) {
                    val (_, idxExtra) = readVIntFromBuf(hBuf, idx, hSizeInt)
                    idx = idxExtra
                }
                val dataSize = if ((headerFlags and 0x02L) != 0L) {
                    val (ds, idxDs) = readVIntFromBuf(hBuf, idx, hSizeInt)
                    idx = idxDs
                    ds
                } else 0L

                if (headerType == 2 && idx < hSizeInt) { // File header
                    val (fileFlags, idxF) = readVIntFromBuf(hBuf, idx, hSizeInt); idx = idxF
                    val (unpSize, idxU) = readVIntFromBuf(hBuf, idx, hSizeInt); idx = idxU
                    val (_, idxA) = readVIntFromBuf(hBuf, idx, hSizeInt); idx = idxA
                    if ((fileFlags and 0x02L) != 0L) idx += 4
                    if ((fileFlags and 0x04L) != 0L) idx += 4
                    val (compInfo, idxC) = readVIntFromBuf(hBuf, idx, hSizeInt); idx = idxC
                    val compMethod = ((compInfo shr 7) and 0x07L).toInt()
                    val (_, idxOs) = readVIntFromBuf(hBuf, idx, hSizeInt); idx = idxOs
                    val (nameLenLong, idxNl) = readVIntFromBuf(hBuf, idx, hSizeInt); idx = idxNl
                    val nameLen = nameLenLong.toInt().coerceIn(0, (hSizeInt - idx).coerceAtLeast(0))
                    val entryName = String(hBuf, idx, nameLen, Charsets.UTF_8).replace('\\', '/')
                    val isDir = (fileFlags and 0x01L) != 0L
                    val isStored = compMethod == 0
                    val dataOffset = headerStart + headerSize

                    entries.add(
                        ArchiveEntryInfo(
                            name = entryName,
                            isDirectory = isDir,
                            compressedSize = dataSize,
                            uncompressedSize = unpSize,
                            method = if (isStored) "STORE" else "RAR5 (m$compMethod)",
                            canExtractNatively = isStored || isDir,
                            dataOffset = dataOffset
                        )
                    )
                }
                if (headerType == 5) break // End of archive
                pos = headerStart + headerSize + dataSize
            }
        }
        return ArchiveListing(
            formatLabel = "RAR5",
            entries = entries,
            canExtractAllNatively = entries.all { it.canExtractNatively }
        )
    }

    /**
     * Extracts ALL or ONLY SELECTED entries (files or folder prefixes) from ZIP, 7z, ISO, IMG,
     * TAR/TAR.GZ/TAR.BZ2/TAR.XZ, GZ/BZ2/XZ, APK, or RAR archives with live speed & ETA progress.
     */
    suspend fun extractArchive(
        archiveFile: File,
        targetParentDir: File,
        selectedEntryNames: Set<String>? = null,
        extractIntoSubfolder: Boolean = true,
        password: String? = null,
        cacheBaseDir: File? = null,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val kind = detectArchiveKind(archiveFile)
            if (kind == ArchiveKind.DISK_IMAGE) {
                return@withContext DiskImageEngine.extractDiskImage(
                    imageFile = archiveFile,
                    targetParentDir = targetParentDir,
                    selectedEntryNames = selectedEntryNames,
                    extractIntoSubfolder = extractIntoSubfolder,
                    onProgress = onProgress
                )
            }

            val outputDir = if (extractIntoSubfolder) {
                val baseName = archiveFile.name
                    .removeSuffix(".tar.gz").removeSuffix(".TAR.GZ")
                    .removeSuffix(".tar.bz2").removeSuffix(".TAR.BZ2")
                    .removeSuffix(".tar.xz").removeSuffix(".TAR.XZ")
                    .let { n -> if (n == archiveFile.name) archiveFile.nameWithoutExtension else n }
                    .ifBlank { "extracted" }
                uniqueDir(targetParentDir, baseName).apply { mkdirs() }
            } else {
                targetParentDir.apply { if (!exists()) mkdirs() }
            }
            val canonicalRoot = outputDir.canonicalPath + File.separator

            // Fast single-pass extraction for full TGZ / TAR.GZ / TAR.BZ2 / TAR.XZ (zero pre-scan!)
            if (selectedEntryNames.isNullOrEmpty() &&
                (kind == ArchiveKind.TAR_GZ || kind == ArchiveKind.TAR_BZ2 || kind == ArchiveKind.TAR_XZ)
            ) {
                val label = when (kind) {
                    ArchiveKind.TAR_GZ -> "TGZ / TAR.GZ"
                    ArchiveKind.TAR_BZ2 -> "TAR.BZ2"
                    else -> "TAR.XZ"
                }
                val listing = FastTarGzipEngine.extractAllCompressedTarOnePass(
                    archiveFile = archiveFile,
                    formatLabel = label,
                    streamFactory = tarStreamFactoryFor(kind, verifyCrc = false),
                    outputDir = outputDir,
                    canonicalRoot = canonicalRoot,
                    safeResolve = ::safeResolve,
                    cacheBaseDir = cacheBaseDir,
                    onProgress = onProgress
                )
                val cacheKey = "${archiveFile.absolutePath}|${password.orEmpty().hashCode()}"
                listingCache[cacheKey] = CachedListing(archiveFile.length(), archiveFile.lastModified(), listing)
                return@withContext Result.success(outputDir)
            }

            val listing = inspectArchive(archiveFile, password, cacheBaseDir = cacheBaseDir).getOrThrow()

            val normalizedSelections = selectedEntryNames?.map { it.trimEnd('/') }
            fun matchesSelection(rawName: String): Boolean {
                if (normalizedSelections.isNullOrEmpty()) return true
                val clean = rawName.replace('\\', '/').trimStart('/').trimEnd('/')
                return normalizedSelections.any { sel -> clean == sel || clean.startsWith("$sel/") }
            }

            val matchedEntries = listing.entries.filter { matchesSelection(it.name) }
            require(matchedEntries.isNotEmpty()) { "Tidak ada item arsip yang dipilih untuk diekstrak" }

            val totalFiles = matchedEntries.count { !it.isDirectory }.coerceAtLeast(1)
            val totalBytes = matchedEntries.sumOf { if (it.isDirectory) 0L else it.uncompressedSize.coerceAtLeast(0L) }
            val startMs = System.currentTimeMillis()
            var lastEmitMs = 0L
            var completedFiles = 0
            var transferredBytes = 0L

            fun emitProgress(currentName: String, force: Boolean = false) {
                val now = System.currentTimeMillis()
                if (!force && now - lastEmitMs < 85L) return
                lastEmitMs = now
                val elapsed = (now - startMs).coerceAtLeast(1L)
                val speed = (transferredBytes * 1000L) / elapsed
                val eta = if (speed > 0L && totalBytes > transferredBytes) {
                    ((totalBytes - transferredBytes) * 1000L) / speed
                } else -1L
                onProgress(
                    TransferProgressUpdate(
                        currentFileName = currentName,
                        completedFiles = completedFiles,
                        totalFiles = totalFiles,
                        bytesTransferred = transferredBytes,
                        totalBytes = maxOf(totalBytes, transferredBytes),
                        speedBytesPerSec = speed,
                        elapsedMs = elapsed,
                        etaMs = eta
                    )
                )
            }

            emitProgress(matchedEntries.first().name.substringAfterLast('/'), force = true)
            val buffer = ByteArray(IO_BUFFER_SIZE)

            when (kind) {
                ArchiveKind.ZIP -> {
                    val useZip4j = listing.isEncrypted || !password.isNullOrEmpty()
                    if (useZip4j) {
                        val z4 = if (password.isNullOrEmpty()) Zip4jFile(archiveFile) else Zip4jFile(archiveFile, password.toCharArray())
                        for (entryInfo in matchedEntries) {
                            currentCoroutineContext().ensureActive()
                            val outFile = safeResolve(outputDir, canonicalRoot, entryInfo.name)
                            if (entryInfo.isDirectory) {
                                outFile.mkdirs()
                                continue
                            }
                            val fh = z4.getFileHeader(entryInfo.name)
                                ?: z4.getFileHeader(entryInfo.name.replace('/', '\\'))
                                ?: continue
                            outFile.parentFile?.mkdirs()
                            val shortName = entryInfo.name.substringAfterLast('/')
                            BufferedInputStream(z4.getInputStream(fh), IO_BUFFER_SIZE).use { bis ->
                                BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                    var read: Int
                                    while (bis.read(buffer).also { read = it } != -1) {
                                        currentCoroutineContext().ensureActive()
                                        bos.write(buffer, 0, read)
                                        transferredBytes += read
                                        emitProgress(shortName)
                                    }
                                    bos.flush()
                                }
                            }
                            completedFiles++
                            emitProgress(shortName, force = true)
                        }
                    } else {
                        ZipFile(archiveFile).use { zf ->
                            for (entryInfo in matchedEntries) {
                                currentCoroutineContext().ensureActive()
                                val outFile = safeResolve(outputDir, canonicalRoot, entryInfo.name)
                                if (entryInfo.isDirectory) {
                                    outFile.mkdirs()
                                    continue
                                }
                                val zipEntry = zf.getEntry(entryInfo.name)
                                    ?: zf.getEntry(entryInfo.name.replace('/', '\\'))
                                    ?: continue
                                outFile.parentFile?.mkdirs()
                                val shortName = entryInfo.name.substringAfterLast('/')
                                BufferedInputStream(zf.getInputStream(zipEntry), IO_BUFFER_SIZE).use { bis ->
                                    BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                        var read: Int
                                        while (bis.read(buffer).also { read = it } != -1) {
                                            currentCoroutineContext().ensureActive()
                                            bos.write(buffer, 0, read)
                                            transferredBytes += read
                                            emitProgress(shortName)
                                        }
                                        bos.flush()
                                    }
                                }
                                completedFiles++
                                emitProgress(shortName, force = true)
                            }
                        }
                    }
                }
                ArchiveKind.SEVEN_Z -> {
                    RandomAccessFile(archiveFile, "r").use { raf ->
                        val sevenZ = if (password.isNullOrEmpty()) {
                            SevenZFile(raf.channel, archiveFile.name)
                        } else {
                            SevenZFile(raf.channel, archiveFile.name, password.toCharArray())
                        }
                        sevenZ.use { sz ->
                            val wantNames = matchedEntries.map { it.name.trimEnd('/') }.toHashSet()
                            var extractedCount = 0
                            val targetCount = matchedEntries.count { !it.isDirectory }
                            var entry = sz.nextEntry
                            while (entry != null) {
                                currentCoroutineContext().ensureActive()
                                val normalized = entry.name.orEmpty().replace('\\', '/').trimEnd('/')
                                if (normalized in wantNames) {
                                    val outFile = safeResolve(outputDir, canonicalRoot, normalized)
                                    if (entry.isDirectory) {
                                        outFile.mkdirs()
                                    } else {
                                        outFile.parentFile?.mkdirs()
                                        val shortName = normalized.substringAfterLast('/')
                                        BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                            var read: Int
                                            while (sz.read(buffer).also { read = it } > 0) {
                                                currentCoroutineContext().ensureActive()
                                                bos.write(buffer, 0, read)
                                                transferredBytes += read
                                                emitProgress(shortName)
                                            }
                                            bos.flush()
                                        }
                                        completedFiles++
                                        extractedCount++
                                        emitProgress(shortName, force = true)
                                        if (extractedCount >= targetCount) break
                                    }
                                }
                                entry = sz.nextEntry
                            }
                        }
                    }
                }
                ArchiveKind.TAR_PLAIN, ArchiveKind.TAR_GZ, ArchiveKind.TAR_BZ2, ArchiveKind.TAR_XZ -> {
                    FastTarGzipEngine.extractTarFast(
                        archiveFile = archiveFile,
                        isPlainTar = kind == ArchiveKind.TAR_PLAIN,
                        streamFactory = tarStreamFactoryFor(kind, verifyCrc = false),
                        matchedEntries = matchedEntries,
                        outputDir = outputDir,
                        canonicalRoot = canonicalRoot,
                        safeResolve = ::safeResolve,
                        onBytesDelta = { delta, shortName, force ->
                            transferredBytes += delta
                            emitProgress(shortName, force = force)
                        },
                        onFileCompleted = { shortName ->
                            completedFiles++
                            emitProgress(shortName, force = true)
                        }
                    )
                }
                ArchiveKind.CPIO -> {
                    CpioArchiveInputStream(BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE)).use { cis ->
                        val wantNames = matchedEntries.map { it.name.trimEnd('/') }.toHashSet()
                        var entry = cis.nextCPIOEntry
                        while (entry != null) {
                            currentCoroutineContext().ensureActive()
                            val normalized = entry.name.orEmpty().replace('\\', '/').trimStart('/').trimEnd('/')
                            if (normalized in wantNames) {
                                val outFile = safeResolve(outputDir, canonicalRoot, normalized)
                                if (entry.isDirectory) outFile.mkdirs() else {
                                    outFile.parentFile?.mkdirs()
                                    val shortName = normalized.substringAfterLast('/')
                                    BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                        var read: Int
                                        while (cis.read(buffer).also { read = it } > 0) {
                                            currentCoroutineContext().ensureActive()
                                            bos.write(buffer, 0, read)
                                            transferredBytes += read
                                            emitProgress(shortName)
                                        }
                                        bos.flush()
                                    }
                                    completedFiles++
                                    emitProgress(shortName, force = true)
                                }
                            }
                            entry = cis.nextCPIOEntry
                        }
                    }
                }
                ArchiveKind.AR_DEB -> {
                    ArArchiveInputStream(BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE)).use { ais ->
                        val wantNames = matchedEntries.map { it.name.trimEnd('/') }.toHashSet()
                        var entry = ais.nextArEntry
                        while (entry != null) {
                            currentCoroutineContext().ensureActive()
                            val normalized = entry.name.orEmpty().trim().trimEnd('/')
                            if (normalized in wantNames) {
                                val outFile = safeResolve(outputDir, canonicalRoot, normalized)
                                outFile.parentFile?.mkdirs()
                                BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                    var read: Int
                                    while (ais.read(buffer).also { read = it } > 0) {
                                        currentCoroutineContext().ensureActive()
                                        bos.write(buffer, 0, read)
                                        transferredBytes += read
                                        emitProgress(normalized)
                                    }
                                    bos.flush()
                                }
                                completedFiles++
                                emitProgress(normalized, force = true)
                            }
                            entry = ais.nextArEntry
                        }
                    }
                }
                ArchiveKind.SINGLE_GZ, ArchiveKind.SINGLE_BZ2, ArchiveKind.SINGLE_XZ, ArchiveKind.SINGLE_LZMA -> {
                    val outName = matchedEntries.first().name
                    val outFile = safeResolve(outputDir, canonicalRoot, outName)
                    outFile.parentFile?.mkdirs()
                    val raw = BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE * 4)
                    val stream: InputStream = when (kind) {
                        ArchiveKind.SINGLE_GZ -> FastTarGzipEngine.FastNativeGzipInputStream(raw, verifyCrc = false)
                        ArchiveKind.SINGLE_BZ2 -> BZip2CompressorInputStream(raw, true)
                        ArchiveKind.SINGLE_LZMA -> LZMACompressorInputStream(raw)
                        else -> XZCompressorInputStream(raw, true)
                    }
                    stream.use { input ->
                        BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                currentCoroutineContext().ensureActive()
                                bos.write(buffer, 0, read)
                                transferredBytes += read
                                emitProgress(outName)
                            }
                            bos.flush()
                        }
                    }
                    completedFiles++
                    emitProgress(outName, force = true)
                }
                ArchiveKind.RAR4 -> {
                    val wantNames = matchedEntries.map { it.name.trimEnd('/') }.toHashSet()
                    val rar = if (password.isNullOrEmpty()) JunrarArchive(archiveFile) else JunrarArchive(archiveFile, password)
                    rar.use { archive ->
                        for (fh in archive.fileHeaders) {
                            currentCoroutineContext().ensureActive()
                            val normalized = fh.fileName.orEmpty().replace('\\', '/').trimStart('/').trimEnd('/')
                            if (normalized !in wantNames) continue
                            val outFile = safeResolve(outputDir, canonicalRoot, normalized)
                            if (fh.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                val shortName = normalized.substringAfterLast('/')
                                BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                    val countingOut = object : OutputStream() {
                                        override fun write(b: Int) {
                                            bos.write(b)
                                            transferredBytes++
                                        }
                                        override fun write(b: ByteArray, off: Int, len: Int) {
                                            bos.write(b, off, len)
                                            transferredBytes += len
                                            emitProgress(shortName)
                                        }
                                        override fun flush() = bos.flush()
                                    }
                                    archive.extractFile(fh, countingOut)
                                    bos.flush()
                                }
                                completedFiles++
                                emitProgress(shortName, force = true)
                            }
                        }
                    }
                }
                ArchiveKind.RAR5 -> {
                    val extractable = matchedEntries.filter { it.canExtractNatively }
                    if (extractable.isEmpty()) {
                        error("RAR5 terkompresi memerlukan aplikasi WinRAR eksternal. Ketuk ikon 'Buka di aplikasi lain' di pojok kanan atas.")
                    }
                    RandomAccessFile(archiveFile, "r").use { raf ->
                        for (entry in extractable) {
                            currentCoroutineContext().ensureActive()
                            val outFile = safeResolve(outputDir, canonicalRoot, entry.name)
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else if (entry.dataOffset >= 0L) {
                                outFile.parentFile?.mkdirs()
                                val shortName = entry.name.substringAfterLast('/')
                                raf.seek(entry.dataOffset)
                                var remaining = entry.compressedSize
                                BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                    while (remaining > 0L) {
                                        currentCoroutineContext().ensureActive()
                                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                                        val r = raf.read(buffer, 0, toRead)
                                        if (r <= 0) break
                                        bos.write(buffer, 0, r)
                                        remaining -= r
                                        transferredBytes += r
                                        emitProgress(shortName)
                                    }
                                    bos.flush()
                                }
                                completedFiles++
                                emitProgress(shortName, force = true)
                            }
                        }
                    }
                }
                ArchiveKind.DISK_IMAGE -> Unit
            }

            Result.success(outputDir)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Extracts a single file from ANY supported archive/disk image (ZIP, 7z, ISO, IMG, TAR, RAR)
     * directly into cache so the user can open/preview/install it instantaneously inside Xplor.
     */
    suspend fun stageSingleEntryToCache(
        archiveFile: File,
        entryInfo: ArchiveEntryInfo,
        cacheBaseDir: File,
        password: String? = null,
        onProgress: ((TransferProgressUpdate) -> Unit)? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        var outFileRef: File? = null
        try {
            require(!entryInfo.isDirectory) { "Tidak dapat membuka direktori sebagai file" }
            val kind = detectArchiveKind(archiveFile)
            if (kind == ArchiveKind.DISK_IMAGE) {
                return@withContext DiskImageEngine.stageSingleEntryToCache(archiveFile, entryInfo, cacheBaseDir)
            }

            val stageDir = File(cacheBaseDir, "archive_preview").apply { if (!exists()) mkdirs() }
            val safeName = entryInfo.name.substringAfterLast('/').ifBlank { "entry_${System.currentTimeMillis()}" }
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val outFile = File(stageDir, safeName)
            outFileRef = outFile
            val buffer = ByteArray(IO_BUFFER_SIZE)

            val totalBytes = entryInfo.uncompressedSize.coerceAtLeast(0L)
            val startNs = System.nanoTime()
            var lastEmitNs = 0L
            var transferredBytes = 0L
            var smoothedSpeed = 0L
            var windowStartNs = startNs
            var windowBytes = 0L

            fun emitStageProgress(force: Boolean = false) {
                val cb = onProgress ?: return
                val nowNs = System.nanoTime()
                if (!force && nowNs - lastEmitNs < 60_000_000L) return
                lastEmitNs = nowNs
                val elapsedNs = (nowNs - startNs).coerceAtLeast(1_000_000L)
                val elapsedMs = elapsedNs / 1_000_000L
                val windowNs = nowNs - windowStartNs
                val overallSpeed = if (transferredBytes > 0L) (transferredBytes * 1_000_000_000L) / elapsedNs else 0L
                if (windowNs >= 250_000_000L) {
                    val recent = (windowBytes * 1_000_000_000L) / windowNs
                    windowStartNs = nowNs
                    windowBytes = 0L
                    smoothedSpeed = if (smoothedSpeed == 0L) recent else (smoothedSpeed * 4L + recent * 6L) / 10L
                } else if (smoothedSpeed == 0L) {
                    smoothedSpeed = overallSpeed
                }
                val rem = (totalBytes - transferredBytes).coerceAtLeast(0L)
                val etaMs = when {
                    totalBytes <= 0L -> -1L
                    rem == 0L -> 0L
                    smoothedSpeed > 0L -> (rem * 1000L) / smoothedSpeed
                    else -> -1L
                }
                cb(
                    TransferProgressUpdate(
                        currentFileName = safeName,
                        completedFiles = if (totalBytes > 0L && transferredBytes >= totalBytes) 1 else 0,
                        totalFiles = 1,
                        bytesTransferred = transferredBytes,
                        totalBytes = totalBytes,
                        speedBytesPerSec = smoothedSpeed.coerceAtLeast(0L),
                        elapsedMs = elapsedMs,
                        etaMs = etaMs
                    )
                )
            }

            fun wrapCountingOut(bos: BufferedOutputStream): OutputStream = object : OutputStream() {
                override fun write(b: Int) {
                    bos.write(b)
                    transferredBytes++
                    windowBytes++
                }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    bos.write(b, off, len)
                    transferredBytes += len
                    windowBytes += len
                    emitStageProgress()
                }
                override fun flush() = bos.flush()
            }

            emitStageProgress(force = true)

            when (kind) {
                ArchiveKind.ZIP -> {
                    if (entryInfo.isEncrypted || !password.isNullOrEmpty()) {
                        val z4 = if (password.isNullOrEmpty()) Zip4jFile(archiveFile) else Zip4jFile(archiveFile, password.toCharArray())
                        val fh = z4.getFileHeader(entryInfo.name)
                            ?: z4.getFileHeader(entryInfo.name.replace('/', '\\'))
                            ?: error("Entri tidak ditemukan di dalam ZIP")
                        BufferedInputStream(z4.getInputStream(fh), IO_BUFFER_SIZE).use { bis ->
                            BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                var read: Int
                                while (bis.read(buffer).also { read = it } != -1) {
                                    currentCoroutineContext().ensureActive()
                                    bos.write(buffer, 0, read)
                                    transferredBytes += read
                                    windowBytes += read
                                    emitStageProgress()
                                }
                                bos.flush()
                            }
                        }
                    } else {
                        ZipFile(archiveFile).use { zf ->
                            val ze = zf.getEntry(entryInfo.name)
                                ?: zf.getEntry(entryInfo.name.replace('/', '\\'))
                                ?: error("Entri tidak ditemukan di dalam arsip")
                            BufferedInputStream(zf.getInputStream(ze), IO_BUFFER_SIZE).use { bis ->
                                BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                    var read: Int
                                    while (bis.read(buffer).also { read = it } != -1) {
                                        currentCoroutineContext().ensureActive()
                                        bos.write(buffer, 0, read)
                                        transferredBytes += read
                                        windowBytes += read
                                        emitStageProgress()
                                    }
                                    bos.flush()
                                }
                            }
                        }
                    }
                }
                ArchiveKind.SEVEN_Z -> {
                    RandomAccessFile(archiveFile, "r").use { raf ->
                        val sevenZ = if (password.isNullOrEmpty()) {
                            SevenZFile(raf.channel, archiveFile.name)
                        } else {
                            SevenZFile(raf.channel, archiveFile.name, password.toCharArray())
                        }
                        sevenZ.use { sz ->
                            val targetClean = entryInfo.name.trimEnd('/')
                            var found = false
                            var entry = sz.nextEntry
                            while (entry != null) {
                                currentCoroutineContext().ensureActive()
                                val norm = entry.name.orEmpty().replace('\\', '/').trimEnd('/')
                                if (norm == targetClean) {
                                    BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                        var read: Int
                                        while (sz.read(buffer).also { read = it } > 0) {
                                            currentCoroutineContext().ensureActive()
                                            bos.write(buffer, 0, read)
                                            transferredBytes += read
                                            windowBytes += read
                                            emitStageProgress()
                                        }
                                        bos.flush()
                                    }
                                    found = true
                                    break
                                }
                                entry = sz.nextEntry
                            }
                            if (!found) error("Entri tidak ditemukan di dalam arsip 7-Zip")
                        }
                    }
                }
                ArchiveKind.TAR_PLAIN, ArchiveKind.TAR_GZ, ArchiveKind.TAR_BZ2, ArchiveKind.TAR_XZ -> {
                    val preStaged = FastTarGzipEngine.findPreStagedEntryFile(cacheBaseDir, archiveFile, entryInfo)
                    if (preStaged != null) {
                        FileInputStream(preStaged).use { fis ->
                            FileOutputStream(outFile).use { fos ->
                                var read: Int
                                while (fis.read(buffer).also { read = it } > 0) {
                                    currentCoroutineContext().ensureActive()
                                    fos.write(buffer, 0, read)
                                    transferredBytes += read
                                    windowBytes += read
                                }
                            }
                        }
                        emitStageProgress(force = true)
                    } else {
                        FastTarGzipEngine.stageSingleTarEntryFast(
                            archiveFile = archiveFile,
                            isPlainTar = kind == ArchiveKind.TAR_PLAIN,
                            streamFactory = tarStreamFactoryFor(kind, verifyCrc = false),
                            entryInfo = entryInfo,
                            outFile = outFile,
                            onProgress = onProgress
                        )
                    }
                }
                ArchiveKind.CPIO -> {
                    CpioArchiveInputStream(BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE)).use { cis ->
                        val targetClean = entryInfo.name.trimEnd('/')
                        var found = false
                        var entry = cis.nextCPIOEntry
                        while (entry != null) {
                            currentCoroutineContext().ensureActive()
                            val norm = entry.name.orEmpty().replace('\\', '/').trimStart('/').trimEnd('/')
                            if (norm == targetClean) {
                                BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                    var read: Int
                                    while (cis.read(buffer).also { read = it } > 0) {
                                        currentCoroutineContext().ensureActive()
                                        bos.write(buffer, 0, read)
                                        transferredBytes += read
                                        windowBytes += read
                                        emitStageProgress()
                                    }
                                    bos.flush()
                                }
                                found = true
                                break
                            }
                            entry = cis.nextCPIOEntry
                        }
                        if (!found) error("Entri tidak ditemukan di dalam CPIO")
                    }
                }
                ArchiveKind.AR_DEB -> {
                    ArArchiveInputStream(BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE)).use { ais ->
                        val targetClean = entryInfo.name.trimEnd('/')
                        var found = false
                        var entry = ais.nextArEntry
                        while (entry != null) {
                            currentCoroutineContext().ensureActive()
                            val norm = entry.name.orEmpty().trim().trimEnd('/')
                            if (norm == targetClean) {
                                BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                                    var read: Int
                                    while (ais.read(buffer).also { read = it } > 0) {
                                        currentCoroutineContext().ensureActive()
                                        bos.write(buffer, 0, read)
                                        transferredBytes += read
                                        windowBytes += read
                                        emitStageProgress()
                                    }
                                    bos.flush()
                                }
                                found = true
                                break
                            }
                            entry = ais.nextArEntry
                        }
                        if (!found) error("Entri tidak ditemukan di dalam AR/DEB")
                    }
                }
                ArchiveKind.SINGLE_GZ, ArchiveKind.SINGLE_BZ2, ArchiveKind.SINGLE_XZ, ArchiveKind.SINGLE_LZMA -> {
                    val raw = BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE * 4)
                    val stream: InputStream = when (kind) {
                        ArchiveKind.SINGLE_GZ -> FastTarGzipEngine.FastNativeGzipInputStream(raw, verifyCrc = false)
                        ArchiveKind.SINGLE_BZ2 -> BZip2CompressorInputStream(raw, true)
                        ArchiveKind.SINGLE_LZMA -> LZMACompressorInputStream(raw)
                        else -> XZCompressorInputStream(raw, true)
                    }
                    stream.use { input ->
                        BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                currentCoroutineContext().ensureActive()
                                bos.write(buffer, 0, read)
                                transferredBytes += read
                                windowBytes += read
                                emitStageProgress()
                            }
                            bos.flush()
                        }
                    }
                }
                ArchiveKind.RAR4 -> {
                    val rar = if (password.isNullOrEmpty()) JunrarArchive(archiveFile) else JunrarArchive(archiveFile, password)
                    rar.use { archive ->
                        val targetClean = entryInfo.name.trimEnd('/')
                        val fh = archive.fileHeaders.firstOrNull {
                            it.fileName.orEmpty().replace('\\', '/').trimStart('/').trimEnd('/') == targetClean
                        } ?: error("Entri tidak ditemukan di dalam arsip RAR")
                        BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                            archive.extractFile(fh, wrapCountingOut(bos))
                            bos.flush()
                        }
                    }
                }
                ArchiveKind.RAR5 -> {
                    require(entryInfo.canExtractNatively && entryInfo.dataOffset >= 0L) {
                        "Entri RAR5 terkompresi memerlukan aplikasi WinRAR eksternal"
                    }
                    RandomAccessFile(archiveFile, "r").use { raf ->
                        raf.seek(entryInfo.dataOffset)
                        var remaining = entryInfo.compressedSize
                        BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                            while (remaining > 0L) {
                                currentCoroutineContext().ensureActive()
                                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                                val r = raf.read(buffer, 0, toRead)
                                if (r <= 0) break
                                bos.write(buffer, 0, r)
                                transferredBytes += r
                                windowBytes += r
                                remaining -= r
                                emitStageProgress()
                            }
                            bos.flush()
                        }
                    }
                }
                ArchiveKind.DISK_IMAGE -> Unit
            }
            emitStageProgress(force = true)
            StorageCleanupManager.trimDirectoryToBudget(stageDir, preserveFile = outFile)
            Result.success(outFile)
        } catch (e: CancellationException) {
            runCatching { outFileRef?.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { outFileRef?.delete() }
            Result.failure(t)
        }
    }

    /**
     * WinRAR / 7-Zip style Archive Integrity Test (CRC + stream decompression check without writing to disk).
     */
    suspend fun testArchiveIntegrity(
        archiveFile: File,
        password: String? = null
    ): Result<ArchiveTestReport> = withContext(Dispatchers.IO) {
        runCatching {
            val start = System.currentTimeMillis()
            val kind = detectArchiveKind(archiveFile)
            val buffer = ByteArray(IO_BUFFER_SIZE)
            var tested = 0
            var failed = 0
            var bytesVerified = 0L
            val errors = mutableListOf<String>()

            val formatLabel = when (kind) {
                ArchiveKind.TAR_PLAIN -> "TAR"
                ArchiveKind.TAR_GZ -> "TGZ / TAR.GZ"
                ArchiveKind.TAR_BZ2 -> "TAR.BZ2"
                ArchiveKind.TAR_XZ -> "TAR.XZ"
                else -> inspectArchive(archiveFile, password).getOrThrow().formatLabel
            }

            val nullOut = object : OutputStream() {
                override fun write(b: Int) { bytesVerified++ }
                override fun write(b: ByteArray, off: Int, len: Int) { bytesVerified += len }
            }

            when (kind) {
                ArchiveKind.ZIP -> {
                    val z4 = if (password.isNullOrEmpty()) Zip4jFile(archiveFile) else Zip4jFile(archiveFile, password.toCharArray())
                    for (fh in z4.fileHeaders.orEmpty()) {
                        currentCoroutineContext().ensureActive()
                        if (fh.isDirectory) continue
                        tested++
                        runCatching {
                            z4.getInputStream(fh).use { input ->
                                var r: Int
                                while (input.read(buffer).also { r = it } != -1) bytesVerified += r
                            }
                        }.onFailure { err ->
                            failed++
                            if (errors.size < 10) errors.add("${fh.fileName}: ${err.message ?: "CRC/Sandi salah"}")
                        }
                    }
                }
                ArchiveKind.RAR4 -> {
                    val rar = if (password.isNullOrEmpty()) JunrarArchive(archiveFile) else JunrarArchive(archiveFile, password)
                    rar.use { archive ->
                        for (fh in archive.fileHeaders) {
                            currentCoroutineContext().ensureActive()
                            if (fh.isDirectory) continue
                            tested++
                            runCatching {
                                archive.extractFile(fh, nullOut)
                            }.onFailure { err ->
                                failed++
                                if (errors.size < 10) errors.add("${fh.fileName}: ${err.message ?: "Gagal uji RAR"}")
                            }
                        }
                    }
                }
                ArchiveKind.SEVEN_Z -> {
                    RandomAccessFile(archiveFile, "r").use { raf ->
                        val sz = if (password.isNullOrEmpty()) SevenZFile(raf.channel, archiveFile.name)
                        else SevenZFile(raf.channel, archiveFile.name, password.toCharArray())
                        sz.use { sevenZ ->
                            var entry = sevenZ.nextEntry
                            while (entry != null) {
                                currentCoroutineContext().ensureActive()
                                if (!entry.isDirectory) {
                                    tested++
                                    runCatching {
                                        var r: Int
                                        while (sevenZ.read(buffer).also { r = it } > 0) bytesVerified += r
                                    }.onFailure { err ->
                                        failed++
                                        if (errors.size < 10) errors.add("${entry.name}: ${err.message ?: "Rusak"}")
                                    }
                                }
                                entry = sevenZ.nextEntry
                            }
                        }
                    }
                }
                ArchiveKind.TAR_PLAIN, ArchiveKind.TAR_GZ, ArchiveKind.TAR_BZ2, ArchiveKind.TAR_XZ -> {
                    val (tCount, bCount) = FastTarGzipEngine.testTarIntegrityFast(
                        archiveFile = archiveFile,
                        streamFactory = tarStreamFactoryFor(kind, verifyCrc = true)
                    )
                    tested = tCount
                    bytesVerified = bCount
                }
                ArchiveKind.SINGLE_GZ, ArchiveKind.SINGLE_BZ2, ArchiveKind.SINGLE_XZ, ArchiveKind.SINGLE_LZMA -> {
                    tested = 1
                    val raw = FileInputStream(archiveFile)
                    val stream: InputStream = when (kind) {
                        ArchiveKind.SINGLE_GZ -> FastTarGzipEngine.FastNativeGzipInputStream(raw, verifyCrc = true)
                        ArchiveKind.SINGLE_BZ2 -> BZip2CompressorInputStream(BufferedInputStream(raw, 262_144), true)
                        ArchiveKind.SINGLE_LZMA -> LZMACompressorInputStream(BufferedInputStream(raw, 262_144))
                        else -> XZCompressorInputStream(BufferedInputStream(raw, 262_144), true)
                    }
                    stream.use { input ->
                        var r: Int
                        while (input.read(buffer).also { r = it } != -1) {
                            currentCoroutineContext().ensureActive()
                            bytesVerified += r
                        }
                    }
                }
                else -> {
                    val listing = inspectArchive(archiveFile, password).getOrThrow()
                    tested = listing.entries.count { !it.isDirectory }
                    bytesVerified = listing.entries.sumOf { if (it.isDirectory) 0L else it.uncompressedSize }
                }
            }

            ArchiveTestReport(
                formatLabel = formatLabel,
                testedFiles = tested,
                failedFiles = failed,
                totalBytesVerified = bytesVerified,
                elapsedMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                errors = errors
            )
        }
    }

    /**
     * WinZip / WinRAR style ZIP creator with optional AES-256 password encryption and compression level.
     */
    suspend fun createEncryptedZipArchive(
        sources: List<File>,
        destDir: File,
        archiveName: String,
        password: String? = null,
        level: CompressionLevel = CompressionLevel.NORMAL
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = archiveName.trim().let {
                if (it.lowercase(Locale.ROOT).endsWith(".zip")) it else "$it.zip"
            }
            val zipFile = uniqueFile(destDir, cleanName)
            val z4 = if (password.isNullOrBlank()) Zip4jFile(zipFile) else Zip4jFile(zipFile, password.toCharArray())
            val params = ZipParameters().apply {
                compressionLevel = level
                if (!password.isNullOrBlank()) {
                    isEncryptFiles = true
                    encryptionMethod = EncryptionMethod.AES
                    aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                }
            }
            for (src in sources.filter { it.exists() }) {
                if (src.isDirectory) {
                    z4.addFolder(src, params)
                } else {
                    z4.addFile(src, params)
                }
            }
            zipFile
        }
    }

    /**
     * 7-Zip archive creator (.7z) using Apache Commons Compress SevenZOutputFile.
     */
    suspend fun createSevenZipArchive(
        sources: List<File>,
        destDir: File,
        archiveName: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = archiveName.trim().let {
                if (it.lowercase(Locale.ROOT).endsWith(".7z")) it else "$it.7z"
            }
            val out7z = uniqueFile(destDir, cleanName)
            val buffer = ByteArray(IO_BUFFER_SIZE)
            SevenZOutputFile(out7z).use { szOut ->
                fun addRecursive(file: File, relPath: String) {
                    if (file.isDirectory) {
                        file.listFiles().orEmpty().forEach { child ->
                            addRecursive(child, "$relPath/${child.name}")
                        }
                    } else {
                        val entry = szOut.createArchiveEntry(file, relPath)
                        szOut.putArchiveEntry(entry)
                        BufferedInputStream(FileInputStream(file), IO_BUFFER_SIZE).use { bis ->
                            var read: Int
                            while (bis.read(buffer).also { read = it } != -1) {
                                szOut.write(buffer, 0, read)
                            }
                        }
                        szOut.closeArchiveEntry()
                    }
                }
                sources.filter { it.exists() }.forEach { addRecursive(it, it.name) }
            }
            out7z
        }
    }

    private data class RarSourceEntry(
        val relPath: String,
        val file: File,
        val isDir: Boolean,
        val sizeBytes: Long
    )

    /**
     * Creates a valid RAR4 STORE archive (.rar) using constant-memory streaming (zero OOM on large files),
     * proper Win32 directory & file headers, >2GB LHD_LARGE support, DOS timestamps, and live progress.
     */
    suspend fun createRarArchive(
        sources: List<File>,
        destDir: File,
        archiveName: String,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        var rarFileRef: File? = null
        try {
            val sanitizedBase = archiveName.trim()
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .ifBlank { "arsip" }
            val cleanName = if (sanitizedBase.lowercase(Locale.ROOT).endsWith(".rar")) {
                sanitizedBase
            } else {
                "$sanitizedBase.rar"
            }
            if (!destDir.exists()) destDir.mkdirs()
            require(destDir.exists() && destDir.isDirectory) {
                "Folder tujuan tidak valid atau tidak dapat ditulis"
            }

            val rarFile = uniqueFile(destDir, cleanName)
            rarFileRef = rarFile
            val rarCanonical = runCatching { rarFile.canonicalPath }.getOrDefault(rarFile.absolutePath)

            val allEntries = mutableListOf<RarSourceEntry>()
            val seenRelPaths = HashSet<String>()

            fun collect(file: File, relPath: String, depth: Int) {
                if (depth > 24 || !file.exists()) return
                val fCanon = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                if (fCanon == rarCanonical) return
                val normalizedRel = relPath.trim('/')
                if (normalizedRel.isEmpty()) return

                if (file.isDirectory) {
                    if (seenRelPaths.add("D:$normalizedRel")) {
                        allEntries.add(RarSourceEntry(normalizedRel, file, isDir = true, sizeBytes = 0L))
                    }
                    val children = file.listFiles().orEmpty().sortedBy { it.name.lowercase(Locale.ROOT) }
                    for (child in children) {
                        collect(child, "$normalizedRel/${child.name}", depth + 1)
                    }
                } else if (file.isFile) {
                    if (seenRelPaths.add("F:$normalizedRel")) {
                        allEntries.add(
                            RarSourceEntry(
                                relPath = normalizedRel,
                                file = file,
                                isDir = false,
                                sizeBytes = file.length().coerceAtLeast(0L)
                            )
                        )
                    }
                }
            }

            val validSources = sources.filter { it.exists() }
            for (src in validSources) {
                currentCoroutineContext().ensureActive()
                collect(src, src.name, 0)
            }
            require(allEntries.isNotEmpty()) {
                "Tidak ada file atau folder yang dapat dikemas ke RAR"
            }

            val regularFilesCount = allEntries.count { !it.isDir }
            val totalFiles = (if (regularFilesCount > 0) regularFilesCount else allEntries.size).coerceAtLeast(1)
            val totalBytes = allEntries.sumOf { it.sizeBytes }

            val startNs = System.nanoTime()
            var lastEmitNs = 0L
            var windowStartNs = startNs
            var windowBytes = 0L
            var transferredBytes = 0L
            var completedFiles = 0
            var smoothedSpeed = 0L

            fun emitProgress(label: String, force: Boolean = false) {
                val nowNs = System.nanoTime()
                if (!force && nowNs - lastEmitNs < 60_000_000L) return
                lastEmitNs = nowNs
                val elapsedNs = (nowNs - startNs).coerceAtLeast(1_000_000L)
                val elapsedMs = elapsedNs / 1_000_000L
                val windowNs = nowNs - windowStartNs
                val overallSpeed = if (transferredBytes > 0L) {
                    (transferredBytes * 1_000_000_000L) / elapsedNs
                } else 0L

                val currentSpeed = if (windowNs >= 250_000_000L) {
                    val recentSpeed = (windowBytes * 1_000_000_000L) / windowNs
                    windowStartNs = nowNs
                    windowBytes = 0L
                    if (smoothedSpeed == 0L) recentSpeed else (smoothedSpeed * 4L + recentSpeed * 6L) / 10L
                } else if (smoothedSpeed > 0L) {
                    smoothedSpeed
                } else {
                    overallSpeed
                }
                smoothedSpeed = currentSpeed.coerceAtLeast(0L)

                val remaining = (totalBytes - transferredBytes).coerceAtLeast(0L)
                val etaMs = when {
                    totalBytes <= 0L -> -1L
                    remaining == 0L -> 0L
                    smoothedSpeed > 0L -> (remaining * 1000L) / smoothedSpeed
                    else -> -1L
                }
                onProgress(
                    TransferProgressUpdate(
                        currentFileName = label,
                        completedFiles = completedFiles.coerceAtMost(totalFiles),
                        totalFiles = totalFiles,
                        bytesTransferred = transferredBytes,
                        totalBytes = totalBytes,
                        speedBytesPerSec = smoothedSpeed,
                        elapsedMs = elapsedMs,
                        etaMs = etaMs
                    )
                )
            }

            emitProgress(allEntries.first().file.name, force = true)
            val buffer = ByteArray(IO_BUFFER_SIZE)

            BufferedOutputStream(FileOutputStream(rarFile), IO_BUFFER_SIZE).use { out ->
                // MARK_HEAD (7 bytes)
                out.write(RAR4_MAGIC)

                // MAIN_HEAD (13 bytes)
                val mainBody = ByteArrayOutputStream().apply {
                    write(0x73)
                    writeShortLE(0x0000)
                    writeShortLE(13)
                    writeShortLE(0)
                    writeIntLE(0)
                }.toByteArray()
                out.writeShortLE(crc16(mainBody))
                out.write(mainBody)

                for (entry in allEntries) {
                    currentCoroutineContext().ensureActive()
                    val nameBytes = entry.relPath.replace('/', '\\').toByteArray(Charsets.UTF_8)
                    val dosTime = toDosDateTime(entry.file.lastModified())

                    if (entry.isDir) {
                        val headSize = 32 + nameBytes.size
                        val dirHeaderBody = ByteArrayOutputStream().apply {
                            write(0x74)
                            writeShortLE(0x80E0) // LHD_LONG_BLOCK | LHD_DIRECTORY
                            writeShortLE(headSize)
                            writeIntLE(0) // PACK_SIZE
                            writeIntLE(0) // UNP_SIZE
                            write(0x02) // HOST_OS = Win32
                            writeIntLE(0) // FILE_CRC
                            writeIntLE(dosTime) // FTIME
                            write(20) // UNP_VER = 2.0
                            write(0x30) // METHOD = STORE
                            writeShortLE(nameBytes.size)
                            writeIntLE(0x10) // ATTR = Directory
                            write(nameBytes)
                        }.toByteArray()
                        out.writeShortLE(crc16(dirHeaderBody))
                        out.write(dirHeaderBody)
                        if (regularFilesCount == 0) {
                            completedFiles++
                            emitProgress(entry.file.name, force = true)
                        }
                        continue
                    }

                    // Pass 1: streaming CRC32 + exact readable byte count (zero heap OOM)
                    val crc = CRC32()
                    var actualSize = 0L
                    BufferedInputStream(FileInputStream(entry.file), IO_BUFFER_SIZE).use { bis ->
                        var read: Int
                        while (bis.read(buffer).also { read = it } != -1) {
                            currentCoroutineContext().ensureActive()
                            crc.update(buffer, 0, read)
                            actualSize += read
                            emitProgress("Memeriksa: ${entry.file.name}")
                        }
                    }

                    val isLarge = actualSize > 0x7FFFFFFFL
                    val headFlags = if (isLarge) 0x8100 else 0x8000
                    val headSize = (if (isLarge) 40 else 32) + nameBytes.size
                    val low32 = (actualSize and 0xFFFFFFFFL).toInt()
                    val high32 = ((actualSize ushr 32) and 0xFFFFFFFFL).toInt()

                    val fileHeaderBody = ByteArrayOutputStream().apply {
                        write(0x74)
                        writeShortLE(headFlags)
                        writeShortLE(headSize)
                        writeIntLE(low32) // PACK_SIZE low
                        writeIntLE(low32) // UNP_SIZE low
                        write(0x02) // HOST_OS = Win32
                        writeIntLE(crc.value.toInt()) // FILE_CRC
                        writeIntLE(dosTime) // FTIME
                        write(if (isLarge) 29 else 20) // UNP_VER
                        write(0x30) // METHOD = STORE
                        writeShortLE(nameBytes.size)
                        writeIntLE(0x20) // ATTR = Archive
                        if (isLarge) {
                            writeIntLE(high32) // HIGH_PACK_SIZE
                            writeIntLE(high32) // HIGH_UNP_SIZE
                        }
                        write(nameBytes)
                    }.toByteArray()

                    out.writeShortLE(crc16(fileHeaderBody))
                    out.write(fileHeaderBody)

                    // Pass 2: stream payload bytes with live progress
                    var remaining = actualSize
                    BufferedInputStream(FileInputStream(entry.file), IO_BUFFER_SIZE).use { bis ->
                        while (remaining > 0L) {
                            currentCoroutineContext().ensureActive()
                            val maxRead = minOf(buffer.size.toLong(), remaining).toInt()
                            val read = bis.read(buffer, 0, maxRead)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            remaining -= read
                            transferredBytes += read
                            windowBytes += read
                            emitProgress(entry.file.name)
                        }
                    }
                    // Pad if source file shrank during write so archive structure stays 100% valid
                    while (remaining > 0L) {
                        val padLen = minOf(buffer.size.toLong(), remaining).toInt()
                        java.util.Arrays.fill(buffer, 0, padLen, 0.toByte())
                        out.write(buffer, 0, padLen)
                        remaining -= padLen
                    }

                    completedFiles++
                    emitProgress(entry.file.name, force = true)
                }

                // ENDARC_HEAD (7 bytes)
                val endBody = ByteArrayOutputStream().apply {
                    write(0x7B)
                    writeShortLE(0x4000)
                    writeShortLE(7)
                }.toByteArray()
                out.writeShortLE(crc16(endBody))
                out.write(endBody)
                out.flush()
            }

            val finalElapsedNs = (System.nanoTime() - startNs).coerceAtLeast(1_000_000L)
            val finalAvgSpeed = if (transferredBytes > 0L) {
                (transferredBytes * 1_000_000_000L) / finalElapsedNs
            } else smoothedSpeed
            onProgress(
                TransferProgressUpdate(
                    currentFileName = rarFile.name,
                    completedFiles = totalFiles,
                    totalFiles = totalFiles,
                    bytesTransferred = maxOf(transferredBytes, totalBytes),
                    totalBytes = maxOf(transferredBytes, totalBytes),
                    speedBytesPerSec = finalAvgSpeed.coerceAtLeast(0L),
                    elapsedMs = finalElapsedNs / 1_000_000L,
                    etaMs = 0L
                )
            )
            Result.success(rarFile)
        } catch (e: CancellationException) {
            runCatching { rarFileRef?.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { rarFileRef?.delete() }
            Result.failure(t)
        }
    }

    private fun toDosDateTime(lastModifiedMs: Long): Int {
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = if (lastModifiedMs > 0L) lastModifiedMs else System.currentTimeMillis()
        }
        val year = (cal.get(java.util.Calendar.YEAR) - 1980).coerceIn(0, 127)
        val month = (cal.get(java.util.Calendar.MONTH) + 1).coerceIn(1, 12)
        val day = cal.get(java.util.Calendar.DAY_OF_MONTH).coerceIn(1, 31)
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY).coerceIn(0, 23)
        val minute = cal.get(java.util.Calendar.MINUTE).coerceIn(0, 59)
        val second = (cal.get(java.util.Calendar.SECOND) / 2).coerceIn(0, 29)
        return (year shl 25) or (month shl 21) or (day shl 16) or (hour shl 11) or (minute shl 5) or second
    }

    private fun safeResolve(rootDir: File, canonicalRoot: String, entryName: String): File {
        val outFile = File(rootDir, entryName)
        if (!outFile.canonicalPath.startsWith(canonicalRoot) && outFile.canonicalPath != rootDir.canonicalPath) {
            throw SecurityException("Blocked unsafe archive path: $entryName")
        }
        return outFile
    }

    private fun uniqueDir(parent: File, base: String): File {
        var f = File(parent, base)
        var i = 1
        while (f.exists()) {
            f = File(parent, "$base ($i)")
            i++
        }
        return f
    }

    private fun uniqueFile(parent: File, name: String): File {
        var f = File(parent, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (f.exists()) {
            f = File(parent, "$base ($i)$ext")
            i++
        }
        return f
    }

    private fun crc16(bytes: ByteArray): Int {
        val crc = CRC32().apply { update(bytes) }.value
        return (crc and 0xFFFFL).toInt()
    }

    private fun u16LE(buf: ByteArray, offset: Int): Int {
        return (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32LE(buf: ByteArray, offset: Int): Long {
        return (buf[offset].toLong() and 0xFFL) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 3].toLong() and 0xFFL) shl 24)
    }

    private fun readVIntFromBuf(buf: ByteArray, startIdx: Int, limit: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var idx = startIdx
        while (shift < 64 && idx < limit) {
            val b = buf[idx++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return result to idx
    }

    private fun ByteArrayOutputStream.writeShortLE(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeIntLE(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 24) and 0xFF)
    }

    private fun BufferedOutputStream.writeShortLE(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
    }
}
