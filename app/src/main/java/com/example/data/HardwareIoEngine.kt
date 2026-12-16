package com.example.data

import android.os.Build
import android.os.Process
import android.system.ErrnoException
import android.system.Int64Ref
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

/**
 * Hardware-accelerated native I/O engine engineered to saturate Android storage hardware
 * (UFS 2.x/3.x/4.0, NVMe, eMMC, SDXC, USB 3.x OTG) up to physical bus limits:
 *
 * 1. Kernel Zero-Copy: Uses Linux `sendfile64()` (`Os.sendfile` API 29+) and NIO
 *    `FileChannel.transferTo()` in 4–16 MB chunks to move data purely inside kernel
 *    page cache / DMA / FUSE passthrough with zero JVM heap allocation.
 * 2. Contiguous Extent Pre-allocation: Calls `Os.posix_fallocate()` before writing large
 *    files to reserve contiguous UFS/f2fs/ext4 blocks in one syscall, preventing flash
 *    FTL write amplification and metadata journal stalls.
 * 3. Double-Buffered Off-Heap Async Pipeline: Whenever zero-copy isn't supported by a
 *    mount (non-passthrough FUSE, SAF, MediaStore, pipes), runs concurrent Reader and
 *    Writer threads over a recycled ring of 4 MB off-heap Direct ByteBuffers so reads
 *    and writes overlap simultaneously in hardware.
 * 4. Big-Core Thread Priority Scheduling: Uses dedicated high-priority (`THREAD_PRIORITY_FOREGROUND`)
 *    worker threads so Android's EAS scheduler keeps heavy I/O on performance cores instead
 *    of throttling it on background LITTLE cores.
 * 5. Instant O(1) Atomic Move & Parallel Native Unlink: Uses `Os.stat().st_dev` + `Os.rename()`
 *    for instant <1ms same-volume moves/trash, and multi-core parallel `Os.remove()` for
 *    fast recursive permanent deletion.
 */
object HardwareIoEngine {

    val cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)

    private val maxHeapBytes: Long = Runtime.getRuntime().maxMemory()

    /** Off-heap direct buffer size for pipelined fallback transfers (2–4 MB). */
    val directBufferSize: Int = if (maxHeapBytes >= 200L * 1024L * 1024L) {
        4 * 1024 * 1024 // 4 MB
    } else {
        2 * 1024 * 1024 // 2 MB
    }

    /** Stream pipeline buffer size for SAF / MediaStore / ZIP streams (1–2 MB). */
    val streamBufferSize: Int = if (maxHeapBytes >= 200L * 1024L * 1024L) {
        2 * 1024 * 1024 // 2 MB
    } else {
        1 * 1024 * 1024 // 1 MB
    }

    /** Threshold separating sequential large-file DMA from parallel small-file UFS queuing. */
    private const val LARGE_FILE_THRESHOLD_BYTES = 4L * 1024L * 1024L

    /** Pre-allocate contiguous extents for files >= 256 KB. */
    private const val PREALLOC_MIN_BYTES = 256L * 1024L

    /** Optimal concurrency for multi-file directory copies (saturates UFS MCQ without thrashing). */
    val copyParallelism: Int = (cpuCores / 2).coerceIn(2, 4)

    /** Optimal concurrency for recursive native `Os.remove()` unlinking. */
    val deleteParallelism: Int = cpuCores.coerceIn(2, 8)

    private val workerCounter = AtomicInteger(1)

    /**
     * Dedicated high-priority I/O thread pool so Android's Energy Aware Scheduler (EAS)
     * schedules heavy storage transfers on performance cores rather than background LITTLE cores.
     */
    private val ioExecutor = Executors.newCachedThreadPool(
        ThreadFactory { runnable ->
            Thread({
                runCatching {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_FOREGROUND)
                }
                runnable.run()
            }, "Xplor-HwIO-${workerCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
    )

    val dispatcher: CoroutineDispatcher = ioExecutor.asCoroutineDispatcher()

    /**
     * Returns the POSIX filesystem device ID (`st_dev`) for [file] (or its nearest existing parent),
     * or `null` if `stat()` fails.
     */
    fun getDeviceId(file: File?): Long? {
        var cursor = file
        while (cursor != null) {
            if (cursor.exists()) {
                return runCatching { Os.stat(cursor.absolutePath).st_dev }.getOrNull()
            }
            cursor = cursor.parentFile
        }
        return null
    }

    /**
     * Returns `true` when [source] and [destDir] reside on the exact same mounted filesystem,
     * meaning an atomic O(1) `Os.rename()` can move files/folders of any size in < 1 ms.
     */
    fun isSameFileSystem(source: File, destDir: File): Boolean {
        val srcDev = getDeviceId(source.parentFile ?: source) ?: return false
        val dstDev = getDeviceId(destDir) ?: return false
        return srcDev == dstDev
    }

    /**
     * Attempts an O(1) atomic rename/move via Linux POSIX `Os.rename()`, falling back to
     * `Files.move(ATOMIC_MOVE)` and `File.renameTo()`.
     * Returns `true` only if the move succeeded atomically and [source] no longer exists at its old path.
     */
    fun tryAtomicMove(source: File, destination: File): Boolean {
        if (!source.exists()) return false
        destination.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
        if (destination.exists()) return false

        // 1. Direct Linux kernel rename() syscall via android.system.Os
        try {
            Os.rename(source.absolutePath, destination.absolutePath)
            if (!source.exists() && destination.exists()) return true
        } catch (e: ErrnoException) {
            if (e.errno == OsConstants.EXDEV) {
                // Guaranteed cross-filesystem mount boundary; skip other atomic attempts
                return false
            }
        } catch (_: Throwable) {
            // Fall through to NIO / Java fallback
        }

        // 2. NIO Files.move with ATOMIC_MOVE (API 26+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Files.move(
                    source.toPath(),
                    destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE
                )
                if (!source.exists() && destination.exists()) return true
            } catch (_: Throwable) {
                // Fall through
            }
        }

        // 3. Java File.renameTo fallback
        return runCatching {
            source.renameTo(destination) && !source.exists()
        }.getOrDefault(false)
    }

    /**
     * Clamps a filename to <= 200 UTF-8 bytes while preserving its extension so stamped
     * names (such as Trash entries) never hit Linux's 255-byte `NAME_MAX` (`ENAMETOOLONG`).
     */
    fun clampFileNameLength(name: String, maxUtf8Bytes: Int = 200): String {
        if (name.toByteArray(Charsets.UTF_8).size <= maxUtf8Bytes) return name
        val dotIdx = name.lastIndexOf('.')
        val ext = if (dotIdx > 0 && dotIdx >= name.length - 16) name.substring(dotIdx) else ""
        val base = if (ext.isNotEmpty()) name.substring(0, dotIdx) else name
        val extBytes = ext.toByteArray(Charsets.UTF_8).size
        val budget = (maxUtf8Bytes - extBytes).coerceAtLeast(24)
        val sb = StringBuilder(base.length)
        var used = 0
        for (ch in base) {
            val chBytes = ch.toString().toByteArray(Charsets.UTF_8).size
            if (used + chBytes > budget) break
            sb.append(ch)
            used += chBytes
        }
        return sb.toString().trimEnd('.', ' ') + ext
    }

    /**
     * Pre-allocates contiguous storage blocks on f2fs/ext4/UFS in a single kernel call.
     */
    fun preallocateSpace(fd: FileDescriptor, sizeBytes: Long) {
        if (sizeBytes < PREALLOC_MIN_BYTES) return
        runCatching {
            Os.posix_fallocate(fd, 0L, sizeBytes)
        }
    }

    /**
     * Native single-syscall unlink/rmdir via `Os.remove()`, falling back to `File.delete()`.
     */
    fun fastUnlink(file: File): Boolean {
        try {
            Os.remove(file.absolutePath)
            return true
        } catch (e: ErrnoException) {
            if (e.errno == OsConstants.ENOENT) return true
        } catch (_: Throwable) {
            // Fallback below
        }
        return file.delete() || !file.exists()
    }

    /**
     * Copies a single regular file at maximum hardware speed using our 3-tier engine:
     * Tier 1: `Os.sendfile()` (API 29+ Linux kernel zero-copy)
     * Tier 2: `FileChannel.transferTo()` (NIO kernel zero-copy)
     * Tier 3: Double-Buffered Off-Heap Direct `ByteBuffer` Async Pipeline
     */
    suspend fun copyFileHardwareFast(
        source: File,
        destination: File,
        onBytes: (Long) -> Unit = {}
    ) = withContext(dispatcher) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        destination.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }

        val fileSize = source.length().coerceAtLeast(0L)
        if (fileSize == 0L) {
            try {
                FileOutputStream(destination).use { /* create 0-byte file */ }
                runCatching { destination.setLastModified(source.lastModified()) }
                return@withContext
            } catch (e: CancellationException) {
                fastUnlink(destination)
                throw e
            }
        }

        try {
            FileInputStream(source).use { fis ->
                FileOutputStream(destination).use { fos ->
                    copyChannelsHardwareFast(
                        inFd = fis.fd,
                        inChannel = fis.channel,
                        outFd = fos.fd,
                        outChannel = fos.channel,
                        knownSize = fileSize,
                        checkActive = { ctx.ensureActive() },
                        onBytes = onBytes
                    )
                }
            }
            runCatching { destination.setLastModified(source.lastModified()) }
        } catch (e: CancellationException) {
            fastUnlink(destination)
            throw e
        } catch (t: Throwable) {
            fastUnlink(destination)
            throw t
        }
    }

    /**
     * Hardware-accelerated copy from a local [source] file into an open target [FileDescriptor]
     * (used for SAF / MediaStore / USB OTG destinations so they get zero-copy or direct pipelining too).
     */
    suspend fun copyFileToFileDescriptor(
        source: File,
        outFd: FileDescriptor,
        onBytes: (Long) -> Unit = {}
    ) = withContext(dispatcher) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val fileSize = source.length().coerceAtLeast(0L)
        if (fileSize == 0L) return@withContext

        FileInputStream(source).use { fis ->
            FileOutputStream(outFd).use { fos ->
                copyChannelsHardwareFast(
                    inFd = fis.fd,
                    inChannel = fis.channel,
                    outFd = outFd,
                    outChannel = fos.channel,
                    knownSize = fileSize,
                    checkActive = { ctx.ensureActive() },
                    onBytes = onBytes
                )
            }
        }
    }

    /**
     * Hardware-accelerated copy from an open source [FileDescriptor] (e.g., ContentResolver URI import)
     * into a local [destination] file.
     */
    suspend fun copyFileDescriptorToFile(
        inFd: FileDescriptor,
        knownSize: Long,
        destination: File,
        onBytes: (Long) -> Unit = {}
    ) = withContext(dispatcher) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        destination.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
        val effectiveSize = if (knownSize > 0L) {
            knownSize
        } else {
            runCatching { Os.fstat(inFd).st_size }.getOrDefault(0L)
        }
        try {
            FileInputStream(inFd).use { fis ->
                FileOutputStream(destination).use { fos ->
                    if (effectiveSize > 0L) {
                        copyChannelsHardwareFast(
                            inFd = inFd,
                            inChannel = fis.channel,
                            outFd = fos.fd,
                            outChannel = fos.channel,
                            knownSize = effectiveSize,
                            checkActive = { ctx.ensureActive() },
                            onBytes = onBytes
                        )
                    } else {
                        copyStreamPipelinedInternal(
                            input = fis,
                            output = fos,
                            checkActive = { ctx.ensureActive() },
                            onBytes = onBytes
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            fastUnlink(destination)
            throw e
        } catch (t: Throwable) {
            fastUnlink(destination)
            throw t
        }
    }

    /**
     * Core 3-tier FD/Channel transfer engine.
     */
    private fun copyChannelsHardwareFast(
        inFd: FileDescriptor,
        inChannel: FileChannel,
        outFd: FileDescriptor,
        outChannel: FileChannel,
        knownSize: Long,
        checkActive: () -> Unit,
        onBytes: (Long) -> Unit
    ) {
        // Reserve contiguous flash blocks before writing
        preallocateSpace(outFd, knownSize)

        val chunkSize = when {
            knownSize >= 256L * 1024L * 1024L -> 16L * 1024L * 1024L // 16 MB kernel bursts
            knownSize >= 32L * 1024L * 1024L -> 8L * 1024L * 1024L   // 8 MB kernel bursts
            else -> 4L * 1024L * 1024L                                // 4 MB kernel bursts
        }

        var offset = 0L

        // TIER 1: Direct Linux kernel sendfile64() zero-copy (API 29+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val offsetRef = Int64Ref(0L)
            var sendfileStalled = false
            while (offset < knownSize && !sendfileStalled) {
                checkActive()
                val toSend = min(chunkSize, knownSize - offset)
                try {
                    offsetRef.value = offset
                    val sent = Os.sendfile(outFd, inFd, offsetRef, toSend)
                    if (sent <= 0L) {
                        sendfileStalled = true
                    } else {
                        offset = if (offsetRef.value > offset) offsetRef.value else offset + sent
                        onBytes(sent)
                    }
                } catch (_: ErrnoException) {
                    sendfileStalled = true
                } catch (_: Throwable) {
                    sendfileStalled = true
                }
            }
            if (offset >= knownSize) return
            // Synchronize channel positions before falling back
            runCatching {
                inChannel.position(offset)
                outChannel.position(offset)
            }
        }

        // TIER 2: NIO FileChannel.transferTo() zero-copy
        var transferStalled = false
        while (offset < knownSize && !transferStalled) {
            checkActive()
            val toSend = min(chunkSize, knownSize - offset)
            try {
                val transferred = inChannel.transferTo(offset, toSend, outChannel)
                if (transferred <= 0L) {
                    transferStalled = true
                } else {
                    offset += transferred
                    onBytes(transferred)
                }
            } catch (_: Throwable) {
                transferStalled = true
            }
        }
        if (offset >= knownSize) return

        // TIER 3: Double-Buffered Off-Heap Direct ByteBuffer Async Producer-Consumer Pipeline
        runCatching {
            inChannel.position(offset)
            outChannel.position(offset)
        }
        val remaining = knownSize - offset
        if (remaining <= directBufferSize * 2L) {
            // Small remainder: single-thread direct buffer avoids thread handoff overhead
            val buf = ByteBuffer.allocateDirect(min(remaining, directBufferSize.toLong()).toInt().coerceAtLeast(65_536))
            while (true) {
                checkActive()
                buf.clear()
                val read = inChannel.read(buf)
                if (read <= 0) break
                buf.flip()
                while (buf.hasRemaining()) {
                    outChannel.write(buf)
                }
                onBytes(read.toLong())
            }
        } else {
            copyChannelDirectPipelined(
                inChannel = inChannel,
                outChannel = outChannel,
                bufferSize = directBufferSize,
                checkActive = checkActive,
                onBytes = onBytes
            )
        }
    }

    private class DirectBufferSlot(
        val buffer: ByteBuffer,
        @Volatile var bytesRead: Int = 0,
        @Volatile var isEof: Boolean = false
    )

    /**
     * Concurrent Reader + Writer pipeline using a 4-slot ring of off-heap Direct ByteBuffers.
     * Overlaps flash reads and flash writes simultaneously with zero JVM heap copy.
     */
    private fun copyChannelDirectPipelined(
        inChannel: FileChannel,
        outChannel: FileChannel,
        bufferSize: Int,
        checkActive: () -> Unit,
        onBytes: (Long) -> Unit
    ) {
        val slotsCount = 4
        val emptyQueue = ArrayBlockingQueue<DirectBufferSlot>(slotsCount)
        val filledQueue = ArrayBlockingQueue<DirectBufferSlot>(slotsCount)
        repeat(slotsCount) {
            emptyQueue.put(DirectBufferSlot(ByteBuffer.allocateDirect(bufferSize)))
        }

        val cancelled = AtomicBoolean(false)
        val readerError = AtomicReference<Throwable?>(null)

        val readerFuture = ioExecutor.submit {
            try {
                while (!cancelled.get()) {
                    val slot = emptyQueue.take()
                    if (cancelled.get()) break
                    val buf = slot.buffer
                    buf.clear()
                    var totalRead = 0
                    while (buf.hasRemaining()) {
                        val r = inChannel.read(buf)
                        if (r <= 0) break
                        totalRead += r
                    }
                    if (totalRead <= 0) {
                        slot.bytesRead = 0
                        slot.isEof = true
                        filledQueue.put(slot)
                        break
                    }
                    buf.flip()
                    slot.bytesRead = totalRead
                    slot.isEof = false
                    filledQueue.put(slot)
                }
            } catch (t: Throwable) {
                if (!cancelled.get()) {
                    readerError.set(t)
                    // Unblock writer if waiting
                    filledQueue.offer(DirectBufferSlot(ByteBuffer.allocate(0), bytesRead = 0, isEof = true))
                }
            }
        }

        try {
            while (true) {
                checkActive()
                val slot = filledQueue.take()
                readerError.get()?.let { throw it }
                if (slot.isEof) break
                val buf = slot.buffer
                val count = slot.bytesRead
                while (buf.hasRemaining()) {
                    checkActive()
                    outChannel.write(buf)
                }
                onBytes(count.toLong())
                emptyQueue.put(slot)
            }
            readerError.get()?.let { throw it }
        } catch (t: Throwable) {
            cancelled.set(true)
            readerFuture.cancel(true)
            // Release any thread blocked on emptyQueue.take()
            emptyQueue.offer(DirectBufferSlot(ByteBuffer.allocate(0), bytesRead = 0, isEof = true))
            throw t
        } finally {
            cancelled.set(true)
            runCatching { readerFuture.get() }
        }
    }

    private class StreamChunkSlot(
        val data: ByteArray,
        @Volatile var length: Int = 0,
        @Volatile var isEof: Boolean = false
    )

    /**
     * Pipelined high-throughput stream copy for non-FD streams (SAF fallback, MediaStore, ZIP).
     */
    suspend fun copyStreamPipelined(
        input: InputStream,
        output: OutputStream,
        knownSize: Long = -1L,
        onBytes: (Long) -> Unit = {}
    ) = withContext(dispatcher) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        if (knownSize in 0L..(streamBufferSize * 2L)) {
            val bufSize = if (knownSize > 0L) {
                min(knownSize, 1024L * 1024L).toInt().coerceAtLeast(65_536)
            } else {
                512 * 1024
            }
            val buf = ByteArray(bufSize)
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                ctx.ensureActive()
                output.write(buf, 0, read)
                onBytes(read.toLong())
            }
            output.flush()
        } else {
            copyStreamPipelinedInternal(
                input = input,
                output = output,
                checkActive = { ctx.ensureActive() },
                onBytes = onBytes
            )
        }
    }

    private fun copyStreamPipelinedInternal(
        input: InputStream,
        output: OutputStream,
        checkActive: () -> Unit,
        onBytes: (Long) -> Unit
    ) {
        val slotsCount = 4
        val bufSize = streamBufferSize
        val emptyQueue = ArrayBlockingQueue<StreamChunkSlot>(slotsCount)
        val filledQueue = ArrayBlockingQueue<StreamChunkSlot>(slotsCount)
        repeat(slotsCount) {
            emptyQueue.put(StreamChunkSlot(ByteArray(bufSize)))
        }

        val cancelled = AtomicBoolean(false)
        val readerError = AtomicReference<Throwable?>(null)

        val readerFuture = ioExecutor.submit {
            try {
                while (!cancelled.get()) {
                    val slot = emptyQueue.take()
                    if (cancelled.get()) break
                    val arr = slot.data
                    var offset = 0
                    while (offset < arr.size) {
                        val r = input.read(arr, offset, arr.size - offset)
                        if (r <= 0) break
                        offset += r
                    }
                    if (offset <= 0) {
                        slot.length = 0
                        slot.isEof = true
                        filledQueue.put(slot)
                        break
                    }
                    slot.length = offset
                    slot.isEof = false
                    filledQueue.put(slot)
                }
            } catch (t: Throwable) {
                if (!cancelled.get()) {
                    readerError.set(t)
                    filledQueue.offer(StreamChunkSlot(ByteArray(0), length = 0, isEof = true))
                }
            }
        }

        try {
            while (true) {
                checkActive()
                val slot = filledQueue.take()
                readerError.get()?.let { throw it }
                if (slot.isEof) break
                output.write(slot.data, 0, slot.length)
                onBytes(slot.length.toLong())
                emptyQueue.put(slot)
            }
            output.flush()
            readerError.get()?.let { throw it }
        } catch (t: Throwable) {
            cancelled.set(true)
            readerFuture.cancel(true)
            emptyQueue.offer(StreamChunkSlot(ByteArray(0), length = 0, isEof = true))
            throw t
        } finally {
            cancelled.set(true)
            runCatching { readerFuture.get() }
        }
    }

    /**
     * Copies a file or entire directory tree at maximum hardware throughput:
     * - Large files (>= 4 MB): sequential kernel zero-copy (`Os.sendfile` / `transferTo`)
     * - Small/medium files (< 4 MB): parallel multi-core worker queue to saturate UFS MCQ IOPS
     */
    suspend fun copyTreeHardwareFast(
        source: File,
        destination: File,
        onBytes: (delta: Long, fileName: String) -> Unit,
        onFileCompleted: (fileName: String) -> Unit
    ) = withContext(dispatcher) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()

        if (!source.isDirectory) {
            copyFileHardwareFast(
                source = source,
                destination = destination,
                onBytes = { delta -> onBytes(delta, destination.name) }
            )
            onFileCompleted(destination.name)
            return@withContext
        }

        // Iterative tree walk: create directory structure first & partition files by size
        if (!destination.exists()) destination.mkdirs()
        val largeFiles = ArrayList<Pair<File, File>>()
        val smallFiles = ArrayList<Pair<File, File>>()
        val emptyDirs = ArrayList<File>()

        val stack = ArrayDeque<Pair<File, File>>()
        stack.addLast(source to destination)
        while (stack.isNotEmpty()) {
            ctx.ensureActive()
            val (srcDir, dstDir) = stack.removeLast()
            if (!dstDir.exists()) dstDir.mkdirs()
            val children = srcDir.listFiles()
            if (children.isNullOrEmpty()) {
                emptyDirs.add(dstDir)
            } else {
                for (child in children) {
                    val dstChild = File(dstDir, child.name)
                    if (child.isDirectory) {
                        stack.addLast(child to dstChild)
                    } else if (child.length() >= LARGE_FILE_THRESHOLD_BYTES) {
                        largeFiles.add(child to dstChild)
                    } else {
                        smallFiles.add(child to dstChild)
                    }
                }
            }
        }

        for (emptyDir in emptyDirs) {
            onFileCompleted(emptyDir.name)
        }

        // 1. Copy small/medium files in parallel across UFS command queue
        if (smallFiles.isNotEmpty()) {
            if (smallFiles.size == 1) {
                val (s, d) = smallFiles[0]
                copyFileHardwareFast(s, d) { delta -> onBytes(delta, d.name) }
                onFileCompleted(d.name)
            } else {
                val nextIndex = AtomicInteger(0)
                val workers = min(copyParallelism, smallFiles.size)
                coroutineScope {
                    (0 until workers).map {
                        async(dispatcher) {
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val i = nextIndex.getAndIncrement()
                                if (i >= smallFiles.size) break
                                val (s, d) = smallFiles[i]
                                copyFileHardwareFast(s, d) { delta -> onBytes(delta, d.name) }
                                onFileCompleted(d.name)
                            }
                        }
                    }.awaitAll()
                }
            }
        }

        // 2. Copy large files sequentially for maximum contiguous DMA throughput
        for ((s, d) in largeFiles) {
            ctx.ensureActive()
            copyFileHardwareFast(s, d) { delta -> onBytes(delta, d.name) }
            onFileCompleted(d.name)
        }
    }

    /**
     * Permanently deletes a file or directory tree using native `Os.remove()` syscalls
     * with multi-core parallel leaf unlinking for large directories.
     */
    suspend fun deleteTreeHardwareFast(
        target: File,
        onItemDeleted: (filesCount: Int, bytesCount: Long, name: String) -> Unit = { _, _, _ -> }
    ): Boolean = withContext(dispatcher) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        if (!target.exists()) return@withContext true

        if (!target.isDirectory) {
            val size = target.length().coerceAtLeast(0L)
            val ok = fastUnlink(target)
            onItemDeleted(1, size, target.name)
            return@withContext ok
        }

        // Iterative discovery of files and directories (deepest dirs removed last)
        val files = ArrayList<File>()
        val dirsPostOrder = ArrayList<File>()
        val walkStack = ArrayDeque<File>()
        walkStack.addLast(target)

        while (walkStack.isNotEmpty()) {
            ctx.ensureActive()
            val dir = walkStack.removeLast()
            dirsPostOrder.add(dir)
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    walkStack.addLast(child)
                } else {
                    files.add(child)
                }
            }
        }

        var allOk = true

        // Delete regular files in parallel when directory contains many files
        if (files.size >= 24) {
            val nextIdx = AtomicInteger(0)
            val anyFailed = AtomicBoolean(false)
            val workers = min(deleteParallelism, files.size)
            coroutineScope {
                (0 until workers).map {
                    async(dispatcher) {
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val idx = nextIdx.getAndIncrement()
                            if (idx >= files.size) break
                            val f = files[idx]
                            val sz = f.length().coerceAtLeast(0L)
                            if (!fastUnlink(f)) {
                                anyFailed.set(true)
                            }
                            onItemDeleted(1, sz, f.name)
                        }
                    }
                }.awaitAll()
            }
            if (anyFailed.get()) allOk = false
        } else {
            for (f in files) {
                ctx.ensureActive()
                val sz = f.length().coerceAtLeast(0L)
                if (!fastUnlink(f)) {
                    allOk = false
                }
                onItemDeleted(1, sz, f.name)
            }
        }

        // Remove directories bottom-up (reverse discovery order)
        for (i in dirsPostOrder.lastIndex downTo 0) {
            ctx.ensureActive()
            val dir = dirsPostOrder[i]
            val ok = fastUnlink(dir)
            if (!ok) allOk = false
            if (files.isEmpty() && i == 0) {
                onItemDeleted(1, 0L, dir.name)
            }
        }
        allOk || !target.exists()
    }
}
