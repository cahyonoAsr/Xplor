package com.example.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * High-speed, zero-copy reader & selective single-file extractor for ISO (.iso) and Disk Image (.img) files.
 * Supports:
 *  - ISO 9660 + Joliet (Unicode) + Rock Ridge (POSIX long filenames), both 2048-byte & 2352-byte raw CD sectors
 *  - Android Sparse Image (0xED26FF3A) transparently mounted on the fly without full decompression
 *  - MBR & GPT partitioned disk images
 *  - FAT12 / FAT16 / FAT32 filesystems with LFN (Long File Name) support
 *  - EXT2 / EXT3 / EXT4 filesystems (Extent Trees + Direct/Indirect/Double-Indirect blocks)
 *  - Android boot.img / recovery.img (ANDROID! header v0..v4: kernel, ramdisk, dtb, recovery_dtbo)
 */
object DiskImageEngine {

    private const val IO_BUFFER_SIZE = 65_536
    private const val MAX_ENTRIES = 80_000
    private const val MAX_DEPTH = 32

    private interface RandomReader : Closeable {
        val length: Long
        fun readAt(offset: Long, dest: ByteArray, destOffset: Int = 0, count: Int = dest.size): Int
    }

    private class RawFileReader(private val raf: RandomAccessFile) : RandomReader {
        override val length: Long = raf.length()
        override fun readAt(offset: Long, dest: ByteArray, destOffset: Int, count: Int): Int {
            if (offset < 0L || offset >= length || count <= 0) return 0
            val toRead = minOf(count.toLong(), length - offset).toInt()
            raf.seek(offset)
            var total = 0
            while (total < toRead) {
                val r = raf.read(dest, destOffset + total, toRead - total)
                if (r <= 0) break
                total += r
            }
            return total
        }

        override fun close() = raf.close()
    }

    private data class SparseChunk(
        val logicalStart: Long,
        val logicalEnd: Long,
        val type: Int, // 0xCAC1 RAW, 0xCAC2 FILL, 0xCAC3 DONT_CARE
        val fileOffset: Long,
        val fillValue: Int
    )

    private class AndroidSparseReader(
        private val raf: RandomAccessFile,
        override val length: Long,
        private val chunks: List<SparseChunk>
    ) : RandomReader {

        override fun readAt(offset: Long, dest: ByteArray, destOffset: Int, count: Int): Int {
            if (offset < 0L || offset >= length || count <= 0) return 0
            val totalToRead = minOf(count.toLong(), length - offset).toInt()
            var pos = offset
            var written = 0
            while (written < totalToRead) {
                val idx = findChunkIndex(pos)
                if (idx < 0) {
                    dest.fill(0, destOffset + written, destOffset + totalToRead)
                    written = totalToRead
                    break
                }
                val chunk = chunks[idx]
                val inChunkOffset = pos - chunk.logicalStart
                val avail = minOf((totalToRead - written).toLong(), chunk.logicalEnd - pos).toInt()
                when (chunk.type) {
                    0xCAC1 -> { // RAW
                        raf.seek(chunk.fileOffset + inChunkOffset)
                        var rTotal = 0
                        while (rTotal < avail) {
                            val r = raf.read(dest, destOffset + written + rTotal, avail - rTotal)
                            if (r <= 0) {
                                dest.fill(0, destOffset + written + rTotal, destOffset + written + avail)
                                break
                            }
                            rTotal += r
                        }
                    }
                    0xCAC2 -> { // FILL (32-bit LE repeating pattern)
                        val b0 = (chunk.fillValue and 0xFF).toByte()
                        val b1 = ((chunk.fillValue ushr 8) and 0xFF).toByte()
                        val b2 = ((chunk.fillValue ushr 16) and 0xFF).toByte()
                        val b3 = ((chunk.fillValue ushr 24) and 0xFF).toByte()
                        val pat = byteArrayOf(b0, b1, b2, b3)
                        var phase = (inChunkOffset and 3L).toInt()
                        for (i in 0 until avail) {
                            dest[destOffset + written + i] = pat[phase]
                            phase = (phase + 1) and 3
                        }
                    }
                    else -> { // DONT_CARE or CRC32 -> zeros
                        dest.fill(0, destOffset + written, destOffset + written + avail)
                    }
                }
                pos += avail
                written += avail
            }
            return written
        }

        private fun findChunkIndex(pos: Long): Int {
            var lo = 0
            var hi = chunks.lastIndex
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val c = chunks[mid]
                when {
                    pos < c.logicalStart -> hi = mid - 1
                    pos >= c.logicalEnd -> lo = mid + 1
                    else -> return mid
                }
            }
            return -1
        }

        override fun close() = raf.close()
    }

    private data class FatBpb(
        val partOffset: Long,
        val bytesPerSector: Int,
        val sectorsPerCluster: Int,
        val reservedSectors: Int,
        val numFats: Int,
        val rootEntryCount: Int,
        val fatSizeSectors: Long,
        val totalSectors: Long,
        val rootCluster: Long,
        val fatType: Int, // 12, 16, 32
        val fatStartOffset: Long,
        val rootDirOffset: Long,
        val rootDirBytes: Long,
        val dataStartOffset: Long,
        val clusterSize: Long
    )

    private data class ExtSuperblock(
        val partOffset: Long,
        val blockSize: Long,
        val blocksPerGroup: Long,
        val inodesPerGroup: Long,
        val inodeSize: Int,
        val descSize: Int,
        val bgdtOffset: Long,
        val is64Bit: Boolean,
        val hasExtents: Boolean,
        val label: String
    )

    private sealed interface EntryLocator {
        data object DirectoryOnly : EntryLocator
        data class DirectRange(val offset: Long, val size: Long) : EntryLocator
        data class IsoExtents(
            val extents: List<Pair<Long, Long>>, // (lba, lengthBytes)
            val sectorSize: Int,
            val sectorDataOffset: Int
        ) : EntryLocator
        data class FatFile(
            val bpb: FatBpb,
            val firstCluster: Long,
            val size: Long
        ) : EntryLocator
        data class ExtFile(
            val sb: ExtSuperblock,
            val inodeNum: Long,
            val size: Long
        ) : EntryLocator
        data class VirtualBytes(val bytes: ByteArray) : EntryLocator
    }

    private data class ParsedDiskImage(
        val length: Long,
        val lastModified: Long,
        val listing: ArchiveListing,
        val locators: Map<String, EntryLocator>
    )

    private val parsedCache = ConcurrentHashMap<String, ParsedDiskImage>()

    fun isDiskImageName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext == "iso" || ext == "img"
    }

    suspend fun inspectDiskImage(file: File): Result<ArchiveListing> = withContext(Dispatchers.IO) {
        runCatching {
            loadOrParse(file).listing
        }
    }

    private fun loadOrParse(file: File): ParsedDiskImage {
        require(file.exists() && file.isFile) { "File image tidak ditemukan" }
        val len = file.length()
        val mod = file.lastModified()
        parsedCache[file.absolutePath]?.let { cached ->
            if (cached.length == len && cached.lastModified == mod) return cached
        }

        val (reader, sparseTag) = openReader(file)
        val parsed = reader.use { r ->
            val entries = ArrayList<ArchiveEntryInfo>(128)
            val locators = LinkedHashMap<String, EntryLocator>(128)
            var formatLabel: String? = null

            // 1. Check Android Boot Image (ANDROID! magic)
            if (isAndroidBootImage(r, 0L)) {
                parseAndroidBootImage(r, entries, locators)
                formatLabel = "IMG (Android Boot)"
            }

            // 2. Check ISO 9660 (standard 2048 or raw CD 2352)
            if (formatLabel == null) {
                val isoLabel = tryParseIso9660(r, 0L, "", entries, locators)
                if (isoLabel != null) {
                    formatLabel = isoLabel
                }
            }

            // 3. Check direct EXT2/3/4 at offset 0
            if (formatLabel == null) {
                val extLabel = tryParseExtFs(r, 0L, "", entries, locators)
                if (extLabel != null) {
                    formatLabel = extLabel
                }
            }

            // 4. Check direct FAT12/16/32 at offset 0
            if (formatLabel == null) {
                val fatLabel = tryParseFatFs(r, 0L, "", entries, locators)
                if (fatLabel != null) {
                    formatLabel = fatLabel
                }
            }

            // 5. Check GPT / MBR Partition Table
            if (formatLabel == null) {
                val partLabel = tryParsePartitionedDisk(r, entries, locators)
                if (partLabel != null) {
                    formatLabel = partLabel
                }
            }

            // 6. Fallback: expose raw image info if unknown proprietary filesystem
            if (formatLabel == null) {
                val extUpper = file.extension.uppercase(Locale.ROOT).ifBlank { "IMG" }
                formatLabel = "$extUpper (Raw)"
                val rawName = "${file.nameWithoutExtension.ifBlank { "disk" }}.raw"
                entries.add(
                    ArchiveEntryInfo(
                        name = rawName,
                        isDirectory = false,
                        compressedSize = r.length,
                        uncompressedSize = r.length,
                        method = "RAW",
                        canExtractNatively = true,
                        dataOffset = 0L
                    )
                )
                locators[rawName] = EntryLocator.DirectRange(0L, r.length)
            }

            val finalLabel = if (sparseTag != null) "$sparseTag · $formatLabel" else formatLabel
            ParsedDiskImage(
                length = len,
                lastModified = mod,
                listing = ArchiveListing(
                    formatLabel = finalLabel,
                    entries = entries,
                    canExtractAllNatively = true
                ),
                locators = locators
            )
        }

        if (parsedCache.size > 12) parsedCache.clear()
        parsedCache[file.absolutePath] = parsed
        return parsed
    }

    suspend fun extractDiskImage(
        imageFile: File,
        targetParentDir: File,
        selectedEntryNames: Set<String>? = null,
        extractIntoSubfolder: Boolean = true,
        onProgress: (TransferProgressUpdate) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val parsed = loadOrParse(imageFile)
            val outputDir = if (extractIntoSubfolder) {
                val baseName = imageFile.nameWithoutExtension.ifBlank { "extracted" }
                uniqueDir(targetParentDir, baseName).apply { mkdirs() }
            } else {
                targetParentDir.apply { if (!exists()) mkdirs() }
            }
            val canonicalRoot = outputDir.canonicalPath + File.separator

            val matchedEntries = if (selectedEntryNames.isNullOrEmpty()) {
                parsed.listing.entries
            } else {
                val normalized = selectedEntryNames.map { it.trimEnd('/') }
                parsed.listing.entries.filter { entry ->
                    val clean = entry.name.trimEnd('/')
                    normalized.any { sel -> clean == sel || clean.startsWith("$sel/") }
                }
            }
            require(matchedEntries.isNotEmpty()) { "Tidak ada item image yang dipilih untuk diekstrak" }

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
            val (reader, _) = openReader(imageFile)

            reader.use { r ->
                for (entry in matchedEntries) {
                    currentCoroutineContext().ensureActive()
                    val cleanName = entry.name.trimEnd('/')
                    if (cleanName.isEmpty()) continue
                    val outFile = safeResolve(outputDir, canonicalRoot, cleanName)
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                        continue
                    }
                    val locator = parsed.locators[cleanName] ?: parsed.locators[entry.name] ?: continue
                    outFile.parentFile?.mkdirs()
                    val shortName = cleanName.substringAfterLast('/')
                    BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                        streamEntryToOutput(r, locator, bos, buffer) { delta ->
                            transferredBytes += delta
                            emitProgress(shortName)
                        }
                        bos.flush()
                    }
                    completedFiles++
                    emitProgress(shortName, force = true)
                }
            }

            Result.success(outputDir)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun stageSingleEntryToCache(
        imageFile: File,
        entryInfo: ArchiveEntryInfo,
        cacheBaseDir: File
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(!entryInfo.isDirectory) { "Tidak dapat membuka direktori sebagai file" }
            val parsed = loadOrParse(imageFile)
            val clean = entryInfo.name.trimEnd('/')
            val locator = parsed.locators[clean] ?: parsed.locators[entryInfo.name]
                ?: error("Entri tidak ditemukan di dalam image")
            val stageDir = File(cacheBaseDir, "archive_preview").apply { if (!exists()) mkdirs() }
            val safeName = clean.substringAfterLast('/').ifBlank { "entry_${System.currentTimeMillis()}" }
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val outFile = File(stageDir, safeName)
            val buffer = ByteArray(IO_BUFFER_SIZE)
            val (reader, _) = openReader(imageFile)
            reader.use { r ->
                BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { bos ->
                    streamEntryToOutput(r, locator, bos, buffer) {}
                    bos.flush()
                }
            }
            StorageCleanupManager.trimDirectoryToBudget(stageDir, preserveFile = outFile)
            outFile
        }
    }

    private suspend fun streamEntryToOutput(
        reader: RandomReader,
        locator: EntryLocator,
        out: OutputStream,
        buf: ByteArray,
        onBytesWritten: (Long) -> Unit
    ) {
        when (locator) {
            is EntryLocator.DirectoryOnly -> Unit
            is EntryLocator.VirtualBytes -> {
                out.write(locator.bytes)
                onBytesWritten(locator.bytes.size.toLong())
            }
            is EntryLocator.DirectRange -> {
                var offset = locator.offset
                var remaining = locator.size
                while (remaining > 0L) {
                    currentCoroutineContext().ensureActive()
                    val chunk = minOf(buf.size.toLong(), remaining).toInt()
                    val read = reader.readAt(offset, buf, 0, chunk)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    offset += read
                    remaining -= read
                    onBytesWritten(read.toLong())
                }
            }
            is EntryLocator.IsoExtents -> {
                for ((lba, extentLen) in locator.extents) {
                    var remaining = extentLen
                    var currentLba = lba
                    if (locator.sectorSize == 2048 && locator.sectorDataOffset == 0) {
                        var offset = lba * 2048L
                        while (remaining > 0L) {
                            currentCoroutineContext().ensureActive()
                            val chunk = minOf(buf.size.toLong(), remaining).toInt()
                            val read = reader.readAt(offset, buf, 0, chunk)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            offset += read
                            remaining -= read
                            onBytesWritten(read.toLong())
                        }
                    } else {
                        while (remaining > 0L) {
                            currentCoroutineContext().ensureActive()
                            val toRead = minOf(2048L, remaining).toInt()
                            val offset = currentLba * locator.sectorSize.toLong() + locator.sectorDataOffset
                            val read = reader.readAt(offset, buf, 0, toRead)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            currentLba++
                            remaining -= read
                            onBytesWritten(read.toLong())
                        }
                    }
                }
            }
            is EntryLocator.FatFile -> {
                if (locator.size <= 0L || locator.firstCluster < 2L) return
                var remaining = locator.size
                var cluster = locator.firstCluster
                val visited = HashSet<Long>()
                val clusterSize = locator.bpb.clusterSize
                while (remaining > 0L && cluster >= 2L && visited.add(cluster)) {
                    currentCoroutineContext().ensureActive()
                    var clusterOffset = locator.bpb.dataStartOffset + (cluster - 2L) * clusterSize
                    var leftInCluster = minOf(remaining, clusterSize)
                    while (leftInCluster > 0L) {
                        val toRead = minOf(buf.size.toLong(), leftInCluster).toInt()
                        val read = reader.readAt(clusterOffset, buf, 0, toRead)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        clusterOffset += read
                        leftInCluster -= read
                        remaining -= read
                        onBytesWritten(read.toLong())
                    }
                    cluster = readNextFatCluster(reader, locator.bpb, cluster)
                }
            }
            is EntryLocator.ExtFile -> {
                if (locator.size <= 0L) return
                val inodeBuf = readExtInode(reader, locator.sb, locator.inodeNum) ?: return
                val iFlags = u32LE(inodeBuf, 0x20)
                val useExtents = locator.sb.hasExtents && ((iFlags and 0x80000L) != 0L)
                if (useExtents) {
                    val runs = ArrayList<Triple<Long, Long, Long>>() // (logicalBlock, physBlock, count)
                    collectExt4ExtentRuns(reader, locator.sb, inodeBuf, 0x28, runs, 0)
                    runs.sortBy { it.first }
                    val blockSize = locator.sb.blockSize
                    var logicalPos = 0L
                    val targetSize = locator.size
                    val zeroBuf = ByteArray(minOf(buf.size, blockSize.toInt()))
                    for ((lBlock, pBlock, blockCount) in runs) {
                        val runStartByte = lBlock * blockSize
                        if (runStartByte > logicalPos && logicalPos < targetSize) {
                            var hole = minOf(runStartByte - logicalPos, targetSize - logicalPos)
                            while (hole > 0L) {
                                currentCoroutineContext().ensureActive()
                                val z = minOf(zeroBuf.size.toLong(), hole).toInt()
                                out.write(zeroBuf, 0, z)
                                hole -= z
                                logicalPos += z
                                onBytesWritten(z.toLong())
                            }
                        }
                        if (logicalPos >= targetSize) break
                        var physOff = locator.sb.partOffset + pBlock * blockSize
                        var runBytes = minOf(blockCount * blockSize, targetSize - logicalPos)
                        while (runBytes > 0L) {
                            currentCoroutineContext().ensureActive()
                            val chunk = minOf(buf.size.toLong(), runBytes).toInt()
                            val read = reader.readAt(physOff, buf, 0, chunk)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            physOff += read
                            runBytes -= read
                            logicalPos += read
                            onBytesWritten(read.toLong())
                        }
                    }
                    if (logicalPos < targetSize) {
                        var rem = targetSize - logicalPos
                        while (rem > 0L) {
                            val z = minOf(zeroBuf.size.toLong(), rem).toInt()
                            out.write(zeroBuf, 0, z)
                            rem -= z
                            onBytesWritten(z.toLong())
                        }
                    }
                } else {
                    val blocks = collectExt23Blocks(reader, locator.sb, inodeBuf, locator.size)
                    val blockSize = locator.sb.blockSize
                    var remaining = locator.size
                    val zeroBuf = ByteArray(minOf(buf.size, blockSize.toInt()))
                    for (blk in blocks) {
                        if (remaining <= 0L) break
                        currentCoroutineContext().ensureActive()
                        var toCopy = minOf(remaining, blockSize)
                        if (blk == 0L) {
                            while (toCopy > 0L) {
                                val z = minOf(zeroBuf.size.toLong(), toCopy).toInt()
                                out.write(zeroBuf, 0, z)
                                toCopy -= z
                                remaining -= z
                                onBytesWritten(z.toLong())
                            }
                        } else {
                            var off = locator.sb.partOffset + blk * blockSize
                            while (toCopy > 0L) {
                                val chunk = minOf(buf.size.toLong(), toCopy).toInt()
                                val read = reader.readAt(off, buf, 0, chunk)
                                if (read <= 0) break
                                out.write(buf, 0, read)
                                off += read
                                toCopy -= read
                                remaining -= read
                                onBytesWritten(read.toLong())
                            }
                        }
                    }
                }
            }
        }
    }

    // ==================== ANDROID SPARSE READER ====================

    private fun openReader(file: File): Pair<RandomReader, String?> {
        val raf = RandomAccessFile(file, "r")
        if (raf.length() >= 28L) {
            val hdr = ByteArray(28)
            raf.seek(0L)
            raf.readFully(hdr)
            val magic = u32LE(hdr, 0)
            if (magic == 0xED26FF3AL) {
                val fileHdrSz = u16LE(hdr, 8)
                val chunkHdrSz = u16LE(hdr, 10)
                val blkSz = u32LE(hdr, 12)
                val totalBlks = u32LE(hdr, 16)
                val totalChunks = u32LE(hdr, 20).toInt().coerceAtMost(2_000_000)
                if (fileHdrSz >= 28 && chunkHdrSz >= 12 && blkSz > 0L && totalBlks > 0L) {
                    val chunks = ArrayList<SparseChunk>(totalChunks.coerceAtMost(65_536))
                    var filePos = fileHdrSz.toLong()
                    var logicalPos = 0L
                    val chBuf = ByteArray(12)
                    val fillBuf = ByteArray(4)
                    val fileLen = raf.length()
                    for (i in 0 until totalChunks) {
                        if (filePos + chunkHdrSz > fileLen) break
                        raf.seek(filePos)
                        raf.readFully(chBuf)
                        val chunkType = u16LE(chBuf, 0)
                        val chunkBlks = u32LE(chBuf, 4)
                        val totalSz = u32LE(chBuf, 8)
                        val dataStart = filePos + chunkHdrSz
                        val logicalBytes = chunkBlks * blkSz
                        val fillVal = if (chunkType == 0xCAC2 && dataStart + 4 <= fileLen) {
                            raf.seek(dataStart)
                            raf.readFully(fillBuf)
                            u32LE(fillBuf, 0).toInt()
                        } else 0
                        if (logicalBytes > 0L) {
                            chunks.add(
                                SparseChunk(
                                    logicalStart = logicalPos,
                                    logicalEnd = logicalPos + logicalBytes,
                                    type = chunkType,
                                    fileOffset = dataStart,
                                    fillValue = fillVal
                                )
                            )
                            logicalPos += logicalBytes
                        }
                        filePos += totalSz.coerceAtLeast(chunkHdrSz.toLong())
                    }
                    return AndroidSparseReader(raf, maxOf(logicalPos, totalBlks * blkSz), chunks) to "Sparse"
                }
            }
        }
        return RawFileReader(raf) to null
    }

    // ==================== ANDROID BOOT IMAGE ====================

    private fun isAndroidBootImage(reader: RandomReader, offset: Long): Boolean {
        if (reader.length < offset + 64L) return false
        val magic = ByteArray(8)
        if (reader.readAt(offset, magic) < 8) return false
        return String(magic, Charsets.US_ASCII) == "ANDROID!"
    }

    private fun parseAndroidBootImage(
        reader: RandomReader,
        entries: MutableList<ArchiveEntryInfo>,
        locators: MutableMap<String, EntryLocator>
    ) {
        val hdr = ByteArray(1660)
        val n = reader.readAt(0L, hdr, 0, minOf(hdr.size.toLong(), reader.length).toInt())
        if (n < 64) return

        val kernelSize = u32LE(hdr, 8)
        val ramdiskSize = u32LE(hdr, 16)
        val secondSize = u32LE(hdr, 24)
        val pageSizeRaw = u32LE(hdr, 36)
        val headerVersion = u32LE(hdr, 40)

        val isV3V4 = headerVersion == 3L || headerVersion == 4L
        val pageSize = if (isV3V4) 4096L else pageSizeRaw.coerceAtLeast(2048L)
        val kSize = if (isV3V4) u32LE(hdr, 8) else kernelSize
        val rSize = if (isV3V4) u32LE(hdr, 12) else ramdiskSize

        fun align(value: Long, step: Long): Long = ((value + step - 1L) / step) * step

        val infoText = buildString {
            appendLine("Android Boot Image Header")
            appendLine("Header Version : v$headerVersion")
            appendLine("Page Size      : $pageSize bytes")
            appendLine("Kernel Size    : $kSize bytes")
            appendLine("Ramdisk Size   : $rSize bytes")
            if (!isV3V4 && secondSize > 0L) appendLine("Second Size    : $secondSize bytes")
        }.toByteArray(Charsets.UTF_8)

        entries.add(
            ArchiveEntryInfo(
                name = "boot_header_info.txt",
                isDirectory = false,
                compressedSize = infoText.size.toLong(),
                uncompressedSize = infoText.size.toLong(),
                method = "BOOT",
                canExtractNatively = true
            )
        )
        locators["boot_header_info.txt"] = EntryLocator.VirtualBytes(infoText)

        var cursor = pageSize
        if (kSize > 0L && cursor + kSize <= reader.length) {
            entries.add(ArchiveEntryInfo("kernel", false, kSize, kSize, "BOOT", true, cursor))
            locators["kernel"] = EntryLocator.DirectRange(cursor, kSize)
            cursor += align(kSize, pageSize)
        }
        if (rSize > 0L && cursor + rSize <= reader.length) {
            val magic2 = ByteArray(2)
            reader.readAt(cursor, magic2)
            val isGzip = (magic2[0].toInt() and 0xFF) == 0x1F && (magic2[1].toInt() and 0xFF) == 0x8B
            val ramName = if (isGzip) "ramdisk.cpio.gz" else "ramdisk.img"
            entries.add(ArchiveEntryInfo(ramName, false, rSize, rSize, "BOOT", true, cursor))
            locators[ramName] = EntryLocator.DirectRange(cursor, rSize)
            cursor += align(rSize, pageSize)
        }
        if (!isV3V4) {
            if (secondSize > 0L && cursor + secondSize <= reader.length) {
                entries.add(ArchiveEntryInfo("second.img", false, secondSize, secondSize, "BOOT", true, cursor))
                locators["second.img"] = EntryLocator.DirectRange(cursor, secondSize)
                cursor += align(secondSize, pageSize)
            }
            if (headerVersion >= 1L && n >= 1648) {
                val dtboSize = u32LE(hdr, 1632)
                if (dtboSize > 0L && cursor + dtboSize <= reader.length) {
                    entries.add(ArchiveEntryInfo("recovery_dtbo.img", false, dtboSize, dtboSize, "BOOT", true, cursor))
                    locators["recovery_dtbo.img"] = EntryLocator.DirectRange(cursor, dtboSize)
                    cursor += align(dtboSize, pageSize)
                }
            }
            if (headerVersion >= 2L && n >= 1660) {
                val dtbSize = u32LE(hdr, 1648)
                if (dtbSize > 0L && cursor + dtbSize <= reader.length) {
                    entries.add(ArchiveEntryInfo("dtb.img", false, dtbSize, dtbSize, "BOOT", true, cursor))
                    locators["dtb.img"] = EntryLocator.DirectRange(cursor, dtbSize)
                }
            }
        }
    }

    // ==================== ISO 9660 + JOLIET + ROCK RIDGE ====================

    private fun tryParseIso9660(
        reader: RandomReader,
        baseOffset: Long,
        prefix: String,
        entries: MutableList<ArchiveEntryInfo>,
        locators: MutableMap<String, EntryLocator>
    ): String? {
        // Detect sector geometry: standard 2048/0, Mode1 2352/16, Mode2 2352/24
        val geometries = listOf(2048 to 0, 2352 to 16, 2352 to 24)
        var matchedSectorSize = -1
        var matchedDataOff = 0
        val probe = ByteArray(6)

        for ((secSize, dataOff) in geometries) {
            val vdOff = baseOffset + 16L * secSize + dataOff
            if (vdOff + 2048L > reader.length) continue
            if (reader.readAt(vdOff, probe) == 6 &&
                probe[1] == 'C'.code.toByte() &&
                probe[2] == 'D'.code.toByte() &&
                probe[3] == '0'.code.toByte() &&
                probe[4] == '0'.code.toByte() &&
                probe[5] == '1'.code.toByte()
            ) {
                matchedSectorSize = secSize
                matchedDataOff = dataOff
                break
            }
        }
        if (matchedSectorSize < 0) return null

        var pvdRootLba = -1L
        var pvdRootLen = 0L
        var jolietRootLba = -1L
        var jolietRootLen = 0L
        val vdBuf = ByteArray(2048)

        for (sector in 16L until 48L) {
            val off = baseOffset + sector * matchedSectorSize + matchedDataOff
            if (off + 2048L > reader.length) break
            if (reader.readAt(off, vdBuf) < 2048) break
            if (vdBuf[1] != 'C'.code.toByte() || vdBuf[2] != 'D'.code.toByte() ||
                vdBuf[3] != '0'.code.toByte() || vdBuf[4] != '0'.code.toByte() || vdBuf[5] != '1'.code.toByte()
            ) break

            val vdType = vdBuf[0].toInt() and 0xFF
            if (vdType == 255) break // Volume Descriptor Set Terminator
            if (vdType == 1 && pvdRootLba < 0L) {
                pvdRootLba = u32LE(vdBuf, 156 + 2)
                pvdRootLen = u32LE(vdBuf, 156 + 10)
            } else if (vdType == 2) {
                // Check Joliet UCS-2 Escape Sequences at offset 88
                val esc0 = vdBuf[88].toInt() and 0xFF
                val esc1 = vdBuf[89].toInt() and 0xFF
                val esc2 = vdBuf[90].toInt() and 0xFF
                if (esc0 == 0x25 && esc1 == 0x2F && (esc2 == 0x40 || esc2 == 0x43 || esc2 == 0x45)) {
                    jolietRootLba = u32LE(vdBuf, 156 + 2)
                    jolietRootLen = u32LE(vdBuf, 156 + 10)
                }
            }
        }

        val useJoliet = jolietRootLba >= 0L && jolietRootLen > 0L
        val rootLba = if (useJoliet) jolietRootLba else pvdRootLba
        val rootLen = if (useJoliet) jolietRootLen else pvdRootLen
        if (rootLba < 0L || rootLen <= 0L) return null

        val visitedDirs = HashSet<Long>()
        walkIsoDirectory(
            reader = reader,
            baseOffset = baseOffset,
            dirLba = rootLba,
            dirLen = rootLen,
            sectorSize = matchedSectorSize,
            sectorDataOffset = matchedDataOff,
            isJoliet = useJoliet,
            parentPath = prefix,
            depth = 0,
            visitedDirs = visitedDirs,
            entries = entries,
            locators = locators
        )

        return if (useJoliet) "ISO 9660 (Joliet)" else "ISO 9660"
    }

    private fun walkIsoDirectory(
        reader: RandomReader,
        baseOffset: Long,
        dirLba: Long,
        dirLen: Long,
        sectorSize: Int,
        sectorDataOffset: Int,
        isJoliet: Boolean,
        parentPath: String,
        depth: Int,
        visitedDirs: MutableSet<Long>,
        entries: MutableList<ArchiveEntryInfo>,
        locators: MutableMap<String, EntryLocator>
    ) {
        if (depth > MAX_DEPTH || entries.size >= MAX_ENTRIES || !visitedDirs.add(dirLba)) return
        val cappedLen = dirLen.coerceAtMost(8L * 1024L * 1024L).toInt()
        if (cappedLen <= 0) return

        val dirBytes = ByteArray(cappedLen)
        if (sectorSize == 2048 && sectorDataOffset == 0) {
            reader.readAt(baseOffset + dirLba * 2048L, dirBytes, 0, cappedLen)
        } else {
            var copied = 0
            var curLba = dirLba
            while (copied < cappedLen) {
                val chunk = minOf(2048, cappedLen - copied)
                val r = reader.readAt(baseOffset + curLba * sectorSize + sectorDataOffset, dirBytes, copied, chunk)
                if (r <= 0) break
                copied += r
                curLba++
            }
        }

        // Accumulate multi-extent files inside this directory
        val multiExtentMap = LinkedHashMap<String, MutableList<Pair<Long, Long>>>()

        var pos = 0
        while (pos < cappedLen && entries.size < MAX_ENTRIES) {
            val recLen = dirBytes[pos].toInt() and 0xFF
            if (recLen == 0) {
                // Skip to next 2048-byte sector boundary
                val nextSector = ((pos / 2048) + 1) * 2048
                if (nextSector <= pos) break
                pos = nextSector
                continue
            }
            if (pos + recLen > cappedLen || recLen < 34) break

            val extLba = u32LE(dirBytes, pos + 2)
            val dataLen = u32LE(dirBytes, pos + 10)
            val flags = dirBytes[pos + 25].toInt() and 0xFF
            val nameLen = dirBytes[pos + 32].toInt() and 0xFF

            val isSpecialDot = nameLen == 1 && (dirBytes[pos + 33] == 0.toByte() || dirBytes[pos + 33] == 1.toByte())
            if (!isSpecialDot && nameLen > 0 && pos + 33 + nameLen <= pos + recLen) {
                // Check Rock Ridge NM (Alternate Name) in System Use area
                val suStart = pos + 33 + nameLen + (if (nameLen % 2 == 0) 1 else 0)
                val rockRidgeName = if (!isJoliet && suStart + 4 <= pos + recLen) {
                    extractRockRidgeName(dirBytes, suStart, pos + recLen)
                } else null

                val rawName = rockRidgeName ?: if (isJoliet) {
                    String(dirBytes, pos + 33, nameLen, Charsets.UTF_16BE)
                } else {
                    String(dirBytes, pos + 33, nameLen, Charsets.ISO_8859_1)
                }
                val cleanName = rawName.substringBefore(';').trimEnd('.').trim()
                if (cleanName.isNotEmpty() && cleanName != "." && cleanName != "..") {
                    val fullPath = if (parentPath.isEmpty()) cleanName else "$parentPath/$cleanName"
                    val isDir = (flags and 0x02) != 0
                    val isMultiExtent = (flags and 0x80) != 0

                    if (isDir) {
                        entries.add(
                            ArchiveEntryInfo(
                                name = "$fullPath/",
                                isDirectory = true,
                                compressedSize = 0L,
                                uncompressedSize = 0L,
                                method = "ISO",
                                canExtractNatively = true
                            )
                        )
                        locators[fullPath] = EntryLocator.DirectoryOnly
                        walkIsoDirectory(
                            reader = reader,
                            baseOffset = baseOffset,
                            dirLba = extLba,
                            dirLen = dataLen,
                            sectorSize = sectorSize,
                            sectorDataOffset = sectorDataOffset,
                            isJoliet = isJoliet,
                            parentPath = fullPath,
                            depth = depth + 1,
                            visitedDirs = visitedDirs,
                            entries = entries,
                            locators = locators
                        )
                    } else if (isMultiExtent || multiExtentMap.containsKey(fullPath)) {
                        val list = multiExtentMap.getOrPut(fullPath) { ArrayList() }
                        list.add(extLba to dataLen)
                        if (!isMultiExtent) {
                            val totalLen = list.sumOf { it.second }
                            entries.add(
                                ArchiveEntryInfo(
                                    name = fullPath,
                                    isDirectory = false,
                                    compressedSize = totalLen,
                                    uncompressedSize = totalLen,
                                    method = "ISO",
                                    canExtractNatively = true,
                                    dataOffset = baseOffset + list.first().first * sectorSize + sectorDataOffset
                                )
                            )
                            locators[fullPath] = EntryLocator.IsoExtents(
                                extents = list.toList(),
                                sectorSize = sectorSize,
                                sectorDataOffset = sectorDataOffset
                            )
                            multiExtentMap.remove(fullPath)
                        }
                    } else {
                        entries.add(
                            ArchiveEntryInfo(
                                name = fullPath,
                                isDirectory = false,
                                compressedSize = dataLen,
                                uncompressedSize = dataLen,
                                method = "ISO",
                                canExtractNatively = true,
                                dataOffset = baseOffset + extLba * sectorSize + sectorDataOffset
                            )
                        )
                        locators[fullPath] = EntryLocator.IsoExtents(
                            extents = listOf(extLba to dataLen),
                            sectorSize = sectorSize,
                            sectorDataOffset = sectorDataOffset
                        )
                    }
                }
            }
            pos += recLen
        }
    }

    private fun extractRockRidgeName(buf: ByteArray, start: Int, end: Int): String? {
        var idx = start
        val sb = StringBuilder()
        while (idx + 4 <= end) {
            val s0 = buf[idx].toInt() and 0xFF
            val s1 = buf[idx + 1].toInt() and 0xFF
            val len = buf[idx + 2].toInt() and 0xFF
            if (len < 4 || idx + len > end) break
            if (s0 == 'N'.code && s1 == 'M'.code && len > 5) {
                val nmFlags = buf[idx + 4].toInt() and 0xFF
                if ((nmFlags and 0x06) == 0) { // Not CURRENT or PARENT
                    sb.append(String(buf, idx + 5, len - 5, Charsets.UTF_8))
                }
            }
            idx += len
        }
        return sb.toString().takeIf { it.isNotEmpty() }
    }

    // ==================== GPT / MBR PARTITIONED DISK ====================

    private fun tryParsePartitionedDisk(
        reader: RandomReader,
        entries: MutableList<ArchiveEntryInfo>,
        locators: MutableMap<String, EntryLocator>
    ): String? {
        if (reader.length < 1024L) return null
        val mbr = ByteArray(512)
        if (reader.readAt(0L, mbr) < 512) return null
        val sig0 = mbr[510].toInt() and 0xFF
        val sig1 = mbr[511].toInt() and 0xFF
        if (sig0 != 0x55 || sig1 != 0xAA) return null

        val partitions = ArrayList<Triple<String, Long, Long>>() // (name, offsetBytes, sizeBytes)

        // Check GPT header at LBA 1 (offset 512)
        val gptHdr = ByteArray(512)
        if (reader.readAt(512L, gptHdr) == 512 &&
            String(gptHdr, 0, 8, Charsets.US_ASCII) == "EFI PART"
        ) {
            val partEntriesLba = u64LE(gptHdr, 72)
            val numParts = u32LE(gptHdr, 80).toInt().coerceAtMost(128)
            val partEntrySize = u32LE(gptHdr, 84).toInt().coerceIn(128, 512)
            val tableOff = partEntriesLba * 512L
            val eBuf = ByteArray(partEntrySize)
            for (i in 0 until numParts) {
                if (reader.readAt(tableOff + i.toLong() * partEntrySize, eBuf) < 128) break
                var allZero = true
                for (k in 0 until 16) {
                    if (eBuf[k] != 0.toByte()) {
                        allZero = false
                        break
                    }
                }
                if (allZero) continue
                val firstLba = u64LE(eBuf, 32)
                val lastLba = u64LE(eBuf, 40)
                if (firstLba > 0L && lastLba >= firstLba) {
                    val pOff = firstLba * 512L
                    val pLen = (lastLba - firstLba + 1L) * 512L
                    if (pOff < reader.length) {
                        val rawName = String(eBuf, 56, 72, Charsets.UTF_16LE).trim('\u0000', ' ')
                        val pName = rawName.ifBlank { "Partition_${partitions.size + 1}" }
                            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                        partitions.add(Triple(pName, pOff, minOf(pLen, reader.length - pOff)))
                    }
                }
            }
        } else {
            // Standard MBR 4 primary partition entries at offset 446
            for (i in 0 until 4) {
                val base = 446 + i * 16
                val pType = mbr[base + 4].toInt() and 0xFF
                val lbaStart = u32LE(mbr, base + 8)
                val sectors = u32LE(mbr, base + 12)
                if (pType != 0 && lbaStart > 0L && sectors > 0L) {
                    val pOff = lbaStart * 512L
                    val pLen = sectors * 512L
                    if (pOff < reader.length) {
                        partitions.add(Triple("Partition_${i + 1}", pOff, minOf(pLen, reader.length - pOff)))
                    }
                }
            }
        }

        if (partitions.isEmpty()) return null

        val fsLabels = mutableListOf<String>()
        for ((pName, pOff, pLen) in partitions) {
            val prefix = if (partitions.size == 1) "" else pName
            if (prefix.isNotEmpty()) {
                entries.add(ArchiveEntryInfo("$prefix/", true, 0L, 0L, "PART", true))
                locators[prefix] = EntryLocator.DirectoryOnly
            }
            val parsedFs = tryParseExtFs(reader, pOff, prefix, entries, locators)
                ?: tryParseFatFs(reader, pOff, prefix, entries, locators)
                ?: tryParseIso9660(reader, pOff, prefix, entries, locators)
            if (parsedFs != null) {
                fsLabels.add(parsedFs)
            } else {
                // Expose raw partition image if unrecognized FS (e.g. swap/NTFS/F2FS)
                val rawPartName = if (prefix.isEmpty()) "$pName.img" else "$prefix/$pName.img"
                entries.add(ArchiveEntryInfo(rawPartName, false, pLen, pLen, "RAW", true, pOff))
                locators[rawPartName] = EntryLocator.DirectRange(pOff, pLen)
                fsLabels.add("RAW")
            }
        }

        return "IMG (${fsLabels.distinct().joinToString("+")})"
    }

    // ==================== FAT12 / FAT16 / FAT32 ====================

    private fun tryParseFatFs(
        reader: RandomReader,
        partOffset: Long,
        prefix: String,
        entries: MutableList<ArchiveEntryInfo>,
        locators: MutableMap<String, EntryLocator>
    ): String? {
        if (partOffset + 512L > reader.length) return null
        val bpbBuf = ByteArray(512)
        if (reader.readAt(partOffset, bpbBuf) < 512) return null

        val bytesPerSector = u16LE(bpbBuf, 11)
        val sectorsPerCluster = bpbBuf[13].toInt() and 0xFF
        val reservedSectors = u16LE(bpbBuf, 14)
        val numFats = bpbBuf[16].toInt() and 0xFF
        val rootEntryCount = u16LE(bpbBuf, 17)
        val totSec16 = u16LE(bpbBuf, 19).toLong()
        val fatSz16 = u16LE(bpbBuf, 22).toLong()
        val totSec32 = u32LE(bpbBuf, 32)
        val fatSz32 = u32LE(bpbBuf, 36)
        val rootCluster = u32LE(bpbBuf, 44)

        if (bytesPerSector !in setOf(512, 1024, 2048, 4096)) return null
        if (sectorsPerCluster == 0 || (sectorsPerCluster and (sectorsPerCluster - 1)) != 0) return null
        if (reservedSectors == 0 || numFats !in 1..4) return null

        val fatSize = if (fatSz16 != 0L) fatSz16 else fatSz32
        val totalSectors = if (totSec16 != 0L) totSec16 else totSec32
        if (fatSize == 0L || totalSectors == 0L) return null

        val rootDirSectors = ((rootEntryCount * 32L) + (bytesPerSector - 1L)) / bytesPerSector
        val firstDataSector = reservedSectors.toLong() + numFats.toLong() * fatSize + rootDirSectors
        if (firstDataSector >= totalSectors) return null
        val dataSectors = totalSectors - firstDataSector
        val countOfClusters = dataSectors / sectorsPerCluster.toLong()
        val fatType = when {
            countOfClusters < 4085L -> 12
            countOfClusters < 65525L -> 16
            else -> 32
        }

        // Extra sanity check for FAT signature or media byte
        val mediaByte = bpbBuf[21].toInt() and 0xFF
        if (mediaByte < 0xF0) return null

        val fatStartOffset = partOffset + reservedSectors.toLong() * bytesPerSector
        val rootDirOffset = partOffset + (reservedSectors.toLong() + numFats.toLong() * fatSize) * bytesPerSector
        val dataStartOffset = partOffset + firstDataSector * bytesPerSector
        val bpb = FatBpb(
            partOffset = partOffset,
            bytesPerSector = bytesPerSector,
            sectorsPerCluster = sectorsPerCluster,
            reservedSectors = reservedSectors,
            numFats = numFats,
            rootEntryCount = rootEntryCount,
            fatSizeSectors = fatSize,
            totalSectors = totalSectors,
            rootCluster = rootCluster,
            fatType = fatType,
            fatStartOffset = fatStartOffset,
            rootDirOffset = rootDirOffset,
            rootDirBytes = rootDirSectors * bytesPerSector,
            dataStartOffset = dataStartOffset,
            clusterSize = bytesPerSector.toLong() * sectorsPerCluster.toLong()
        )

        val visitedClusters = HashSet<Long>()
        if (fatType == 32) {
            walkFatClusterDir(reader, bpb, rootCluster, prefix, 0, visitedClusters, entries, locators)
        } else {
            val rootBuf = ByteArray(bpb.rootDirBytes.coerceAtMost(2L * 1024L * 1024L).toInt())
            reader.readAt(bpb.rootDirOffset, rootBuf)
            parseFatDirEntries(reader, bpb, rootBuf, prefix, 0, visitedClusters, entries, locators)
        }
        return "FAT$fatType"
    }

    private fun walkFatClusterDir(
        reader: RandomReader,
        bpb: FatBpb,
        startCluster: Long,
        parentPath: String,
        depth: Int,
        visitedDirs: MutableSet<Long>,
        entries: MutableList<ArchiveEntryInfo>,
        locators: MutableMap<String, EntryLocator>
    ) {
        if (depth > MAX_DEPTH || entries.size >= MAX_ENTRIES || startCluster < 2L || !visitedDirs.add(startCluster)) return
        val dirBytes = readFatClusterChainBytes(reader, bpb, startCluster, maxBytes = 4 * 1024 * 1024)
        if (dirBytes.isEmpty()) return
        parseFatDirEntries(reader, bpb, dirBytes, parentPath, depth, visitedDirs, entries, locators)
    }

    private fun parseFatDirEntries(
        reader: RandomReader,
        bpb: FatBpb,
        dirBuf: ByteArray,
        parentPath: String,
        depth: Int,
        visitedDirs: MutableSet<Long>,
        entries: MutableList<ArchiveEntryInfo>,
        locators: MutableMap<String, EntryLocator>
    ) {
        val lfnParts = ArrayList<String>()
        var pos = 0
        while (pos + 32 <= dirBuf.size && entries.size < MAX_ENTRIES) {
            val firstByte = dirBuf[pos].toInt() and 0xFF
            if (firstByte == 0x00) break // End of directory
            if (firstByte == 0xE5) { // Deleted entry
                lfnParts.clear()
                pos += 32
                continue
            }
            val attr = dirBuf[pos + 11].toInt() and 0xFF
            if (attr == 0x0F) { // LFN entry
                lfnParts.add(0, extractLfnPart(dirBuf, pos))
                pos += 32
                continue
            }
            if ((attr and 0x08) != 0) { // Volume label
                lfnParts.clear()
                pos += 32
                continue
            }

            val name = if (lfnParts.isNotEmpty()) {
                val joined = lfnParts.joinToString("")
                lfnParts.clear()
                joined.trim('\u0000', ' ')
            } else {
                formatFatShortName(dirBuf, pos)
            }

            if (name.isNotEmpty() && name != "." && name != "..") {
                val clusterHi = if (bpb.fatType == 32) u16LE(dirBuf, pos + 20).toLong() else 0L
                val clusterLo = u16LE(dirBuf, pos + 26).toLong()
                val firstCluster = (clusterHi shl 16) or clusterLo
                val fileSize = u32LE(dirBuf, pos + 28)
                val isDir = (attr and 0x10) != 0
                val fullPath = if (parentPath.isEmpty()) name else "$parentPath/$name"

                if (isDir) {
                    entries.add(ArchiveEntryInfo("$fullPath/", true, 0L, 0L, "FAT${bpb.fatType}", true))
                    locators[fullPath] = EntryLocator.DirectoryOnly
                    if (firstCluster >= 2L) {
                        walkFatClusterDir(reader, bpb, firstCluster, fullPath, depth + 1, visitedDirs, entries, locators)
                    }
                } else {
                    entries.add(
                        ArchiveEntryInfo(
                            name = fullPath,
                            isDirectory = false,
                            compressedSize = fileSize,
                            uncompressedSize = fileSize,
                            method = "FAT${bpb.fatType}",
                            canExtractNatively = true
                        )
                    )
                    locators[fullPath] = EntryLocator.FatFile(bpb, firstCluster, fileSize)
                }
            }
            pos += 32
        }
    }

    private fun extractLfnPart(buf: ByteArray, pos: Int): String {
        val sb = StringBuilder(13)
        val offsets = intArrayOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)
        for (o in offsets) {
            val ch = u16LE(buf, pos + o)
            if (ch == 0x0000 || ch == 0xFFFF) break
            sb.append(ch.toChar())
        }
        return sb.toString()
    }

    private fun formatFatShortName(buf: ByteArray, pos: Int): String {
        val base = String(buf, pos, 8, Charsets.ISO_8859_1).trimEnd(' ')
        val ext = String(buf, pos + 8, 3, Charsets.ISO_8859_1).trimEnd(' ')
        return if (ext.isEmpty()) base else "$base.$ext"
    }

    private fun readFatClusterChainBytes(
        reader: RandomReader,
        bpb: FatBpb,
        startCluster: Long,
        maxBytes: Int
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var cluster = startCluster
        val visited = HashSet<Long>()
        val cBuf = ByteArray(bpb.clusterSize.coerceAtMost(65_536L).toInt())
        while (cluster >= 2L && out.size() < maxBytes && visited.add(cluster)) {
            var off = bpb.dataStartOffset + (cluster - 2L) * bpb.clusterSize
            var rem = minOf(bpb.clusterSize, (maxBytes - out.size()).toLong())
            while (rem > 0L) {
                val r = reader.readAt(off, cBuf, 0, minOf(cBuf.size.toLong(), rem).toInt())
                if (r <= 0) break
                out.write(cBuf, 0, r)
                off += r
                rem -= r
            }
            cluster = readNextFatCluster(reader, bpb, cluster)
        }
        return out.toByteArray()
    }

    private fun readNextFatCluster(reader: RandomReader, bpb: FatBpb, cluster: Long): Long {
        return when (bpb.fatType) {
            12 -> {
                val off = bpb.fatStartOffset + (cluster * 3L) / 2L
                val tmp = ByteArray(2)
                if (reader.readAt(off, tmp) < 2) return -1L
                val raw = u16LE(tmp, 0)
                val next = if ((cluster and 1L) == 1L) (raw ushr 4) else (raw and 0x0FFF)
                if (next >= 0xFF8 || next < 2) -1L else next.toLong()
            }
            16 -> {
                val off = bpb.fatStartOffset + cluster * 2L
                val tmp = ByteArray(2)
                if (reader.readAt(off, tmp) < 2) return -1L
                val next = u16LE(tmp, 0)
                if (next >= 0xFFF8 || next < 2) -1L else next.toLong()
            }
            else -> { // FAT32
                val off = bpb.fatStartOffset + cluster * 4L
                val tmp = ByteArray(4)
                if (reader.readAt(off, tmp) < 4) return -1L
                val next = u32LE(tmp, 0) and 0x0FFFFFFFL
                if (next >= 0x0FFFFFF8L || next < 2L) -1L else next
            }
        }
    }

    // ==================== EXT2 / EXT3 / EXT4 ====================

    private fun tryParseExtFs(
        reader: RandomReader,
        partOffset: Long,
        prefix: String,
        entries: MutableList<ArchiveEntryInfo>,
        locators: MutableMap<String, EntryLocator>
    ): String? {
        if (partOffset + 2048L > reader.length) return null
        val sbBuf = ByteArray(1024)
        if (reader.readAt(partOffset + 1024L, sbBuf) < 1024) return null
        val magic = u16LE(sbBuf, 0x38)
        if (magic != 0xEF53) return null

        val logBlockSize = u32LE(sbBuf, 0x18).toInt().coerceIn(0, 6)
        val blockSize = 1024L shl logBlockSize
        val blocksPerGroup = u32LE(sbBuf, 0x20)
        val inodesPerGroup = u32LE(sbBuf, 0x28)
        val revLevel = u32LE(sbBuf, 0x4C)
        val inodeSize = if (revLevel >= 1L) u16LE(sbBuf, 0x58).coerceAtLeast(128) else 128
        val incompat = u32LE(sbBuf, 0x60)
        val hasExtents = (incompat and 0x0040L) != 0L
        val is64Bit = (incompat and 0x0080L) != 0L
        val descSize = if (is64Bit) u16LE(sbBuf, 0xFE).coerceAtLeast(64) else 32
        val bgdtOffset = partOffset + if (blockSize == 1024L) 2048L else blockSize
        val label = if (hasExtents) "EXT4" else "EXT2/3"

        if (inodesPerGroup == 0L || blocksPerGroup == 0L) return null

        val sb = ExtSuperblock(
            partOffset = partOffset,
            blockSize = blockSize,
            blocksPerGroup = blocksPerGroup,
            inodesPerGroup = inodesPerGroup,
            inodeSize = inodeSize,
            descSize = descSize,
            bgdtOffset = bgdtOffset,
            is64Bit = is64Bit,
            hasExtents = hasExtents,
            label = label
        )

        val visitedInodes = HashSet<Long>()
        walkExtDirectory(reader, sb, 2L, prefix, 0, visitedInodes, entries, locators)
        return label
    }

    private fun readExtInode(reader: RandomReader, sb: ExtSuperblock, inodeNum: Long): ByteArray? {
        if (inodeNum <= 0L) return null
        val group = (inodeNum - 1L) / sb.inodesPerGroup
        val index = (inodeNum - 1L) % sb.inodesPerGroup
        val descBuf = ByteArray(sb.descSize)
        if (reader.readAt(sb.bgdtOffset + group * sb.descSize, descBuf) < 32) return null
        var inodeTableBlock = u32LE(descBuf, 8)
        if (sb.is64Bit && sb.descSize >= 44) {
            inodeTableBlock = inodeTableBlock or (u32LE(descBuf, 40) shl 32)
        }
        val inodeOffset = sb.partOffset + inodeTableBlock * sb.blockSize + index * sb.inodeSize.toLong()
        val inodeBuf = ByteArray(sb.inodeSize.coerceAtLeast(128))
        if (reader.readAt(inodeOffset, inodeBuf) < 128) return null
        return inodeBuf
    }

    private fun readExtInodeData(reader: RandomReader, sb: ExtSuperblock, inodeBuf: ByteArray, maxBytes: Int): ByteArray {
        val sizeLo = u32LE(inodeBuf, 0x04)
        val sizeHi = u32LE(inodeBuf, 0x6C)
        val fileSize = (sizeLo or (sizeHi shl 32)).coerceAtMost(maxBytes.toLong())
        if (fileSize <= 0L) return ByteArray(0)
        val out = ByteArray(fileSize.toInt())
        val iFlags = u32LE(inodeBuf, 0x20)
        val useExtents = sb.hasExtents && ((iFlags and 0x80000L) != 0L)
        if (useExtents) {
            val runs = ArrayList<Triple<Long, Long, Long>>()
            collectExt4ExtentRuns(reader, sb, inodeBuf, 0x28, runs, 0)
            for ((lBlock, pBlock, blockCount) in runs) {
                val destPos = (lBlock * sb.blockSize).toInt()
                if (destPos >= out.size) continue
                val toRead = minOf(blockCount * sb.blockSize, (out.size - destPos).toLong()).toInt()
                reader.readAt(sb.partOffset + pBlock * sb.blockSize, out, destPos, toRead)
            }
        } else {
            val blocks = collectExt23Blocks(reader, sb, inodeBuf, fileSize)
            var destPos = 0
            for (blk in blocks) {
                if (destPos >= out.size) break
                val toRead = minOf(sb.blockSize, (out.size - destPos).toLong()).toInt()
                if (blk != 0L) {
                    reader.readAt(sb.partOffset + blk * sb.blockSize, out, destPos, toRead)
                }
                destPos += toRead
            }
        }
        return out
    }

    private fun collectExt4ExtentRuns(
        reader: RandomReader,
        sb: ExtSuperblock,
        buf: ByteArray,
        offset: Int,
        outRuns: MutableList<Triple<Long, Long, Long>>,
        depthGuard: Int
    ) {
        if (depthGuard > 8 || offset + 12 > buf.size) return
        val ehMagic = u16LE(buf, offset)
        if (ehMagic != 0xF30A) return
        val ehEntries = u16LE(buf, offset + 2)
        val ehDepth = u16LE(buf, offset + 6)

        if (ehDepth == 0) {
            for (i in 0 until ehEntries) {
                val eOff = offset + 12 + i * 12
                if (eOff + 12 > buf.size) break
                val eeBlock = u32LE(buf, eOff)
                val eeLenRaw = u16LE(buf, eOff + 4)
                val eeLen = if (eeLenRaw > 32768) (eeLenRaw - 32768) else eeLenRaw
                val eeStartHi = u16LE(buf, eOff + 6).toLong()
                val eeStartLo = u32LE(buf, eOff + 8)
                val physBlock = eeStartLo or (eeStartHi shl 32)
                if (eeLen > 0) {
                    outRuns.add(Triple(eeBlock, physBlock, eeLen.toLong()))
                }
            }
        } else {
            val childBuf = ByteArray(sb.blockSize.toInt())
            for (i in 0 until ehEntries) {
                val iOff = offset + 12 + i * 12
                if (iOff + 12 > buf.size) break
                val eiLeafLo = u32LE(buf, iOff + 4)
                val eiLeafHi = u16LE(buf, iOff + 8).toLong()
                val leafBlock = eiLeafLo or (eiLeafHi shl 32)
                if (reader.readAt(sb.partOffset + leafBlock * sb.blockSize, childBuf) >= 12) {
                    collectExt4ExtentRuns(reader, sb, childBuf, 0, outRuns, depthGuard + 1)
                }
            }
        }
    }

    private fun collectExt23Blocks(
        reader: RandomReader,
        sb: ExtSuperblock,
        inodeBuf: ByteArray,
        fileSize: Long
    ): List<Long> {
        val neededBlocks = ((fileSize + sb.blockSize - 1L) / sb.blockSize).toInt().coerceAtMost(2_000_000)
        val blocks = ArrayList<Long>(neededBlocks.coerceAtMost(4096))
        // 12 direct blocks at inode offset 0x28
        for (i in 0 until 12) {
            if (blocks.size >= neededBlocks) return blocks
            blocks.add(u32LE(inodeBuf, 0x28 + i * 4))
        }
        val ptrsPerBlock = (sb.blockSize / 4L).toInt()
        val indBlock = u32LE(inodeBuf, 0x28 + 12 * 4)
        if (blocks.size < neededBlocks && indBlock != 0L) {
            val indBuf = ByteArray(sb.blockSize.toInt())
            reader.readAt(sb.partOffset + indBlock * sb.blockSize, indBuf)
            for (i in 0 until ptrsPerBlock) {
                if (blocks.size >= neededBlocks) return blocks
                blocks.add(u32LE(indBuf, i * 4))
            }
        }
        val dindBlock = u32LE(inodeBuf, 0x28 + 13 * 4)
        if (blocks.size < neededBlocks && dindBlock != 0L) {
            val dindBuf = ByteArray(sb.blockSize.toInt())
            val subBuf = ByteArray(sb.blockSize.toInt())
            reader.readAt(sb.partOffset + dindBlock * sb.blockSize, dindBuf)
            for (i in 0 until ptrsPerBlock) {
                if (blocks.size >= neededBlocks) return blocks
                val sub = u32LE(dindBuf, i * 4)
                if (sub == 0L) {
                    repeat(minOf(ptrsPerBlock, neededBlocks - blocks.size)) { blocks.add(0L) }
                } else {
                    reader.readAt(sb.partOffset + sub * sb.blockSize, subBuf)
                    for (j in 0 until ptrsPerBlock) {
                        if (blocks.size >= neededBlocks) return blocks
                        blocks.add(u32LE(subBuf, j * 4))
                    }
                }
            }
        }
        return blocks
    }

    private fun walkExtDirectory(
        reader: RandomReader,
        sb: ExtSuperblock,
        inodeNum: Long,
        parentPath: String,
        depth: Int,
        visitedInodes: MutableSet<Long>,
        entries: MutableList<ArchiveEntryInfo>,
        locators: MutableMap<String, EntryLocator>
    ) {
        if (depth > MAX_DEPTH || entries.size >= MAX_ENTRIES || !visitedInodes.add(inodeNum)) return
        val inodeBuf = readExtInode(reader, sb, inodeNum) ?: return
        val dirData = readExtInodeData(reader, sb, inodeBuf, maxBytes = 8 * 1024 * 1024)
        if (dirData.isEmpty()) return

        var pos = 0
        while (pos + 8 <= dirData.size && entries.size < MAX_ENTRIES) {
            val childInode = u32LE(dirData, pos)
            val recLen = u16LE(dirData, pos + 4)
            val nameLen = dirData[pos + 6].toInt() and 0xFF
            val fileType = dirData[pos + 7].toInt() and 0xFF
            if (recLen < 8 || pos + recLen > dirData.size) break

            if (childInode != 0L && nameLen > 0 && pos + 8 + nameLen <= pos + recLen) {
                val name = String(dirData, pos + 8, nameLen, Charsets.UTF_8)
                if (name != "." && name != "..") {
                    val fullPath = if (parentPath.isEmpty()) name else "$parentPath/$name"
                    val childBuf = readExtInode(reader, sb, childInode)
                    val mode = if (childBuf != null) u16LE(childBuf, 0) else 0
                    val isDir = fileType == 2 || ((mode and 0xF000) == 0x4000)
                    val isRegFile = fileType == 1 || ((mode and 0xF000) == 0x8000)

                    if (isDir) {
                        entries.add(ArchiveEntryInfo("$fullPath/", true, 0L, 0L, sb.label, true))
                        locators[fullPath] = EntryLocator.DirectoryOnly
                        walkExtDirectory(reader, sb, childInode, fullPath, depth + 1, visitedInodes, entries, locators)
                    } else if (isRegFile && childBuf != null) {
                        val sizeLo = u32LE(childBuf, 0x04)
                        val sizeHi = u32LE(childBuf, 0x6C)
                        val size = sizeLo or (sizeHi shl 32)
                        entries.add(
                            ArchiveEntryInfo(
                                name = fullPath,
                                isDirectory = false,
                                compressedSize = size,
                                uncompressedSize = size,
                                method = sb.label,
                                canExtractNatively = true
                            )
                        )
                        locators[fullPath] = EntryLocator.ExtFile(sb, childInode, size)
                    }
                }
            }
            pos += recLen
        }
    }

    // ==================== HELPERS ====================

    private fun safeResolve(rootDir: File, canonicalRoot: String, entryName: String): File {
        val outFile = File(rootDir, entryName)
        if (!outFile.canonicalPath.startsWith(canonicalRoot) && outFile.canonicalPath != rootDir.canonicalPath) {
            throw SecurityException("Blocked unsafe disk image path: $entryName")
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

    private fun u16LE(buf: ByteArray, offset: Int): Int {
        return (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32LE(buf: ByteArray, offset: Int): Long {
        return (buf[offset].toLong() and 0xFFL) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 3].toLong() and 0xFFL) shl 24)
    }

    private fun u64LE(buf: ByteArray, offset: Int): Long {
        return u32LE(buf, offset) or (u32LE(buf, offset + 4) shl 32)
    }
}
