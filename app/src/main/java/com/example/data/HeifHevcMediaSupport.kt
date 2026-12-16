package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import coil.ImageLoader
import coil.decode.DecodeResult
import coil.decode.Decoder
import coil.decode.ImageSource
import coil.disk.DiskCache
import coil.fetch.SourceResult
import coil.memory.MemoryCache
import coil.request.Options
import coil.size.pxOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * High-Efficiency media support for Xplor:
 * 1. HEIF / HEIC / HIF / AVIF native decoding via Android ImageDecoder (API 28+) with Coil integration.
 * 2. HEVC / H.265 codec inspection + raw Annex-B (.hevc/.h265/.265) -> MPEG-TS wrapper for ExoPlayer.
 */
object HeifHevcMediaSupport {

    private val heifBrands = setOf(
        "heic", "heix", "hevc", "hevx", "heim", "heis",
        "hevm", "hevs", "mif1", "msf1", "avif", "avis"
    )

    private val heifExtensions = setOf("heic", "heif", "hif", "heics", "heifs", "avif", "avci")
    private val rawHevcExtensions = setOf("hevc", "h265", "265")

    fun isHeifExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in heifExtensions
    }

    fun isHeifHeaderBytes(header: ByteArray, length: Int = header.size): Boolean {
        if (length < 12) return false
        // ISO BMFF box: bytes 4..7 == "ftyp", bytes 8..11 == major brand (and optional compatible brands at 16+)
        if (header[4] != 'f'.code.toByte() ||
            header[5] != 't'.code.toByte() ||
            header[6] != 'y'.code.toByte() ||
            header[7] != 'p'.code.toByte()
        ) {
            return false
        }
        val majorBrand = String(header, 8, 4, Charsets.US_ASCII).lowercase(Locale.ROOT)
        if (majorBrand in heifBrands) return true
        // Scan compatible brands inside ftyp box (starting at byte 16 in 4-byte steps)
        val boxSize = (((header[0].toInt() and 0xFF) shl 24) or
            ((header[1].toInt() and 0xFF) shl 16) or
            ((header[2].toInt() and 0xFF) shl 8) or
            (header[3].toInt() and 0xFF)).coerceAtMost(length)
        var offset = 16
        while (offset + 4 <= boxSize) {
            val brand = String(header, offset, 4, Charsets.US_ASCII).lowercase(Locale.ROOT)
            if (brand in heifBrands) return true
            offset += 4
        }
        return false
    }

    fun isHeifFile(file: File): Boolean {
        if (!file.exists() || !file.isFile) return false
        if (isHeifExtension(file.name)) return true
        val header = ByteArray(64)
        val read = runCatching { FileInputStream(file).use { it.read(header) } }.getOrDefault(0)
        return isHeifHeaderBytes(header, read)
    }

    /**
     * Decodes HEIF / HEIC / AVIF or standard images with safe downsampling and EXIF orientation.
     * Uses Android's native ImageDecoder on API 28+ (supports 8-bit & 10-bit HEIC/HEIF/AVIF),
     * falling back to BitmapFactory on older devices or unsupported containers.
     */
    fun decodeImageSampled(
        file: File,
        maxDimension: Int = 2048,
        preferRgb565: Boolean = false
    ): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val srcW = info.size.width.coerceAtLeast(1)
                    val srcH = info.size.height.coerceAtLeast(1)
                    val maxSide = max(srcW, srcH)
                    if (maxDimension > 0 && maxSide > maxDimension) {
                        val ratio = maxDimension.toFloat() / maxSide.toFloat()
                        val targetW = (srcW * ratio).roundToInt().coerceAtLeast(1)
                        val targetH = (srcH * ratio).roundToInt().coerceAtLeast(1)
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            if (maxDimension > 0) {
                while (bounds.outWidth / sample > maxDimension * 2 ||
                    bounds.outHeight / sample > maxDimension * 2
                ) {
                    sample *= 2
                }
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = if (preferRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@runCatching null
            val maxSide = max(raw.width, raw.height)
            if (maxDimension > 0 && maxSide > maxDimension) {
                val ratio = maxDimension.toFloat() / maxSide.toFloat()
                val scaled = Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * ratio).roundToInt().coerceAtLeast(1),
                    (raw.height * ratio).roundToInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== raw) raw.recycle()
                scaled
            } else {
                raw
            }
        }.getOrNull()
    }

    fun decodeImageBytesSampled(bytes: ByteArray, maxDimension: Int = 1280): Bitmap? {
        if (bytes.isEmpty()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isHeifHeaderBytes(bytes, bytes.size.coerceAtMost(64))) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val srcW = info.size.width.coerceAtLeast(1)
                    val srcH = info.size.height.coerceAtLeast(1)
                    val maxSide = max(srcW, srcH)
                    if (maxDimension > 0 && maxSide > maxDimension) {
                        val ratio = maxDimension.toFloat() / maxSide.toFloat()
                        decoder.setTargetSize(
                            (srcW * ratio).roundToInt().coerceAtLeast(1),
                            (srcH * ratio).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (bounds.outWidth / sample > maxDimension * 2 ||
                bounds.outHeight / sample > maxDimension * 2
            ) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }.getOrNull()
    }

    /**
     * Reads natural image dimensions without allocating pixel memory.
     */
    fun readImageDimensions(file: File): Pair<Int, Int>? {
        if (!file.exists() || !file.isFile) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isHeifFile(file)) {
            var dims: Pair<Int, Int>? = null
            runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    dims = info.size.width to info.size.height
                    decoder.setTargetSize(1, 1)
                }.recycle()
            }
            if (dims != null) return dims
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        return if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
    }

    fun isRawHevcFile(file: File): Boolean {
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext in rawHevcExtensions) return true
        return false
    }

    data class VideoCodecMeta(
        val codecLabel: String,
        val isHevc: Boolean,
        val width: Int,
        val height: Int,
        val frameRate: Int,
        val audioCodec: String?
    ) {
        val resolutionLabel: String
            get() {
                val longEdge = max(width, height)
                return when {
                    longEdge >= 7600 -> "8K"
                    longEdge >= 3800 -> "4K"
                    longEdge >= 2500 -> "1440p"
                    longEdge >= 1900 -> "1080p"
                    longEdge >= 1260 -> "720p"
                    width > 0 && height > 0 -> "${width}×${height}"
                    else -> ""
                }
            }

        val badgeText: String
            get() = buildList {
                if (codecLabel.isNotBlank()) add(codecLabel)
                if (resolutionLabel.isNotBlank()) add(resolutionLabel)
                if (frameRate > 0) add("${frameRate}fps")
            }.joinToString(" · ")
    }

    suspend fun inspectVideoCodec(file: File): VideoCodecMeta? = withContext(Dispatchers.IO) {
        if (!file.exists() || !file.isFile) return@withContext null
        if (isRawHevcFile(file)) {
            return@withContext VideoCodecMeta(
                codecLabel = "HEVC / H.265",
                isHevc = true,
                width = 0,
                height = 0,
                frameRate = 0,
                audioCodec = null
            )
        }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            var videoCodec = ""
            var isHevc = false
            var width = 0
            var height = 0
            var fps = 0
            var audioCodec: String? = null

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty().lowercase(Locale.ROOT)
                if (mime.startsWith("video/") && videoCodec.isEmpty()) {
                    isHevc = mime.contains("hevc") || mime.contains("h265")
                    videoCodec = when {
                        isHevc -> "HEVC / H.265"
                        mime.contains("avc") -> "H.264"
                        mime.contains("av01") -> "AV1"
                        mime.contains("vp9") -> "VP9"
                        mime.contains("vp8") -> "VP8"
                        mime.contains("mp4v") -> "MPEG-4"
                        else -> mime.removePrefix("video/").uppercase(Locale.ROOT)
                    }
                    width = runCatching { format.getInteger(MediaFormat.KEY_WIDTH) }.getOrDefault(0)
                    height = runCatching { format.getInteger(MediaFormat.KEY_HEIGHT) }.getOrDefault(0)
                    fps = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0)
                } else if (mime.startsWith("audio/") && audioCodec == null) {
                    audioCodec = mime.removePrefix("audio/").uppercase(Locale.ROOT)
                }
            }
            if (videoCodec.isEmpty()) null
            else VideoCodecMeta(videoCodec, isHevc, width, height, fps, audioCodec)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Wraps a raw Annex-B HEVC / H.265 elementary stream (.hevc / .h265 / .265) into an
     * ISO/IEC 13818-1 MPEG-TS container (stream_type = 0x24 HEVC) so Android Media3 ExoPlayer
     * can demux and decode it via hardware or software HEVC MediaCodec seamlessly.
     */
    suspend fun ensurePlayableHevcFile(rawFile: File, cacheBaseDir: File): File = withContext(Dispatchers.IO) {
        if (!isRawHevcFile(rawFile)) return@withContext rawFile
        val remuxDir = File(cacheBaseDir, "hevc_remux").apply { if (!exists()) mkdirs() }
        val key = "${rawFile.nameWithoutExtension}_${rawFile.length()}_${rawFile.lastModified()}.ts"
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val outFile = File(remuxDir, key)
        if (outFile.exists() && outFile.length() > 188L) {
            return@withContext outFile
        }

        val patPacket = buildPatPacket()
        val pmtPacket = buildPmtHevcPacket()
        var videoCc = 0
        var patPmtCc = 0
        var packetIndex = 0
        var pts90k = 90_000L // Start at 1.0s

        BufferedInputStream(FileInputStream(rawFile), 65_536).use { input ->
            BufferedOutputStream(FileOutputStream(outFile), 65_536).use { output ->
                val chunkBuf = ByteArray(32_768)
                var read: Int
                while (input.read(chunkBuf).also { read = it } != -1) {
                    if (packetIndex % 40 == 0) {
                        patPacket[3] = (0x10 or (patPmtCc and 0x0F)).toByte()
                        pmtPacket[3] = (0x10 or (patPmtCc and 0x0F)).toByte()
                        patPmtCc = (patPmtCc + 1) and 0x0F
                        output.write(patPacket)
                        output.write(pmtPacket)
                    }
                    // Build PES header with PTS for each chunk (stream_id = 0xE0 video)
                    val pesHeader = buildPesHeaderWithPts(pts90k)
                    pts90k += 3000L // 30fps tick increment
                    val pesTotalLen = pesHeader.size + read
                    var pos = 0
                    var first = true
                    while (pos < pesTotalLen) {
                        val ts = ByteArray(188) { 0xFF.toByte() }
                        ts[0] = 0x47
                        val pid = 0x0100
                        ts[1] = (((if (first) 0x40 else 0x00) or ((pid shr 8) and 0x1F))).toByte()
                        ts[2] = (pid and 0xFF).toByte()

                        val remaining = pesTotalLen - pos
                        val maxPayload = 184
                        if (remaining >= maxPayload) {
                            ts[3] = (0x10 or (videoCc and 0x0F)).toByte()
                            copyPesSlice(pesHeader, chunkBuf, pos, ts, 4, maxPayload)
                            pos += maxPayload
                        } else {
                            // Adaptation field stuffing for exact 188-byte packet
                            val stuffing = maxPayload - remaining
                            ts[3] = (0x30 or (videoCc and 0x0F)).toByte()
                            ts[4] = (stuffing - 1).toByte()
                            if (stuffing > 1) {
                                ts[5] = 0x00 // adaptation flags
                            }
                            copyPesSlice(pesHeader, chunkBuf, pos, ts, 4 + stuffing, remaining)
                            pos += remaining
                        }
                        videoCc = (videoCc + 1) and 0x0F
                        first = false
                        packetIndex++
                        output.write(ts)
                    }
                }
                output.flush()
            }
        }
        StorageCleanupManager.trimDirectoryToBudget(remuxDir, maxBytes = 80L * 1024L * 1024L, preserveFile = outFile)
        outFile
    }

    private fun copyPesSlice(
        pesHeader: ByteArray,
        payload: ByteArray,
        pesOffset: Int,
        dest: ByteArray,
        destOffset: Int,
        length: Int
    ) {
        var copied = 0
        var srcPos = pesOffset
        while (copied < length) {
            if (srcPos < pesHeader.size) {
                val n = min(pesHeader.size - srcPos, length - copied)
                System.arraycopy(pesHeader, srcPos, dest, destOffset + copied, n)
                srcPos += n
                copied += n
            } else {
                val payloadPos = srcPos - pesHeader.size
                val n = length - copied
                System.arraycopy(payload, payloadPos, dest, destOffset + copied, n)
                srcPos += n
                copied += n
            }
        }
    }

    private fun buildPesHeaderWithPts(pts: Long): ByteArray {
        val h = ByteArray(14)
        h[0] = 0x00
        h[1] = 0x00
        h[2] = 0x01
        h[3] = 0xE0.toByte() // video stream 0
        h[4] = 0x00          // unbounded video PES length
        h[5] = 0x00
        h[6] = 0x80.toByte() // MPEG-2 PES marker bits
        h[7] = 0x80.toByte() // PTS flag set
        h[8] = 0x05          // 5 bytes of PTS
        h[9] = (0x21 or (((pts shr 29) and 0x0E).toInt())).toByte()
        h[10] = ((pts shr 22) and 0xFF).toByte()
        h[11] = (0x01 or (((pts shr 14) and 0xFE).toInt())).toByte()
        h[12] = ((pts shr 7) and 0xFF).toByte()
        h[13] = (0x01 or (((pts shl 1) and 0xFE).toInt())).toByte()
        return h
    }

    private fun buildPatPacket(): ByteArray {
        val pkt = ByteArray(188) { 0xFF.toByte() }
        pkt[0] = 0x47
        pkt[1] = 0x40 // PUSI = 1, PID = 0x0000
        pkt[2] = 0x00
        pkt[3] = 0x10
        pkt[4] = 0x00 // pointer field
        val section = byteArrayOf(
            0x00,             // table_id PAT
            0xB0.toByte(), 0x0D, // section_length = 13
            0x00, 0x01,       // transport_stream_id
            0xC1.toByte(),    // version 0, current_next = 1
            0x00, 0x00,       // section_number, last_section_number
            0x00, 0x01,       // program_number = 1
            0xF0.toByte(), 0x00 // PMT PID = 0x1000
        )
        System.arraycopy(section, 0, pkt, 5, section.size)
        val crc = mpeg2Crc32(section)
        val crcPos = 5 + section.size
        pkt[crcPos] = ((crc ushr 24) and 0xFF).toByte()
        pkt[crcPos + 1] = ((crc ushr 16) and 0xFF).toByte()
        pkt[crcPos + 2] = ((crc ushr 8) and 0xFF).toByte()
        pkt[crcPos + 3] = (crc and 0xFF).toByte()
        return pkt
    }

    private fun buildPmtHevcPacket(): ByteArray {
        val pkt = ByteArray(188) { 0xFF.toByte() }
        pkt[0] = 0x47
        pkt[1] = 0x50 // PUSI = 1, PID = 0x1000
        pkt[2] = 0x00
        pkt[3] = 0x10
        pkt[4] = 0x00 // pointer field
        val section = byteArrayOf(
            0x02,             // table_id PMT
            0xB0.toByte(), 0x12, // section_length = 18
            0x00, 0x01,       // program_number = 1
            0xC1.toByte(),    // version 0, current_next = 1
            0x00, 0x00,       // section_number, last_section_number
            0xE1.toByte(), 0x00, // PCR_PID = 0x0100
            0xF0.toByte(), 0x00, // program_info_length = 0
            0x24,             // stream_type = 0x24 (ITU-T H.265 / HEVC)
            0xE1.toByte(), 0x00, // elementary_PID = 0x0100
            0xF0.toByte(), 0x00  // ES_info_length = 0
        )
        System.arraycopy(section, 0, pkt, 5, section.size)
        val crc = mpeg2Crc32(section)
        val crcPos = 5 + section.size
        pkt[crcPos] = ((crc ushr 24) and 0xFF).toByte()
        pkt[crcPos + 1] = ((crc ushr 16) and 0xFF).toByte()
        pkt[crcPos + 2] = ((crc ushr 8) and 0xFF).toByte()
        pkt[crcPos + 3] = (crc and 0xFF).toByte()
        return pkt
    }

    private fun mpeg2Crc32(data: ByteArray): Int {
        var crc = 0xFFFFFFFF.toInt()
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 24)
            repeat(8) {
                crc = if ((crc and 0x80000000.toInt()) != 0) {
                    (crc shl 1) xor 0x04C11DB7
                } else {
                    crc shl 1
                }
            }
        }
        return crc
    }
}

/**
 * Custom Coil Decoder using Android's native ImageDecoder (API 28+) so HEIF / HEIC / HIF / AVIF
 * images (including 10-bit HDR & grid-tiled iPhone/Samsung HEIC photos) decode reliably with
 * correct EXIF orientation and exact target downsampling.
 */
class HeifImageDecoder(
    private val source: ImageSource,
    private val options: Options
) : Decoder {

    override suspend fun decode(): DecodeResult = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            val file = source.file().toFile()
            val bmp = HeifHevcMediaSupport.decodeImageSampled(file, maxDimension = 2048)
                ?: error("Format HEIF/HEIC memerlukan Android 9 atau lebih baru")
            return@withContext DecodeResult(
                drawable = BitmapDrawable(options.context.resources, bmp),
                isSampled = true
            )
        }
        val file = source.file().toFile()
        var isSampled = false
        val imageSource = ImageDecoder.createSource(file)
        val bitmap = ImageDecoder.decodeBitmap(imageSource) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val srcW = info.size.width.coerceAtLeast(1)
            val srcH = info.size.height.coerceAtLeast(1)
            val dstW = options.size.width.pxOrElse { srcW }.coerceAtLeast(1)
            val dstH = options.size.height.pxOrElse { srcH }.coerceAtLeast(1)
            val maxAllowed = min(max(dstW, dstH), 4096)
            val srcMax = max(srcW, srcH)
            if (srcMax > maxAllowed) {
                val scale = maxAllowed.toFloat() / srcMax.toFloat()
                decoder.setTargetSize(
                    (srcW * scale).roundToInt().coerceAtLeast(1),
                    (srcH * scale).roundToInt().coerceAtLeast(1)
                )
                isSampled = true
            }
        }
        DecodeResult(
            drawable = BitmapDrawable(options.context.resources, bitmap),
            isSampled = isSampled
        )
    }

    class Factory : Decoder.Factory {
        override fun create(
            result: SourceResult,
            options: Options,
            imageLoader: ImageLoader
        ): Decoder? {
            val peek = result.source.source().peek()
            val header = ByteArray(64)
            val read = runCatching { peek.read(header, 0, header.size) }.getOrDefault(0)
            val mime = result.mimeType.orEmpty().lowercase(Locale.ROOT)
            val isHeif = mime.contains("heic") ||
                mime.contains("heif") ||
                mime.contains("avif") ||
                HeifHevcMediaSupport.isHeifHeaderBytes(header, read)
            return if (isHeif) HeifImageDecoder(result.source, options) else null
        }
    }
}

/**
 * Shared Coil ImageLoader with HEIF/HEIC/AVIF ImageDecoder registered first,
 * large in-memory cache for instant 3D filmstrip scrolling, and bounded disk cache.
 */
object XplorImageLoaderProvider {
    @Volatile
    private var cached: ImageLoader? = null

    fun get(context: Context): ImageLoader {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: ImageLoader.Builder(context.applicationContext)
                .components {
                    add(HeifImageDecoder.Factory())
                }
                .memoryCache {
                    MemoryCache.Builder(context.applicationContext)
                        .maxSizePercent(0.25)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(context.applicationContext.cacheDir, "image_cache"))
                        .maxSizeBytes(32L * 1024L * 1024L)
                        .build()
                }
                .respectCacheHeaders(false)
                .build()
                .also { cached = it }
        }
    }
}
