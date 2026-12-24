package com.example.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object FileFormatters {
    private val imageExt = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "hif",
        "heics", "heifs", "avif", "avci", "ico", "svg"
    )
    private val audioExt = setOf("mp3", "wav", "ogg", "flac", "m4a", "aac", "opus", "mid", "amr", "wma")
    private val videoExt = setOf(
        "mp4", "mkv", "avi", "mov", "webm", "3gp", "m4v", "flv", "ts", "wmv",
        "hevc", "h265", "265", "mts", "m2ts", "mpg", "mpeg", "ogv", "vob"
    )
    private val archiveExt = setOf(
        "zip", "rar", "7z", "iso", "img", "tar", "tgz", "tbz", "tbz2", "txz",
        "gz", "bz2", "xz", "lzma", "cpio", "ar", "deb", "jar", "war", "cbz", "cbr", "epub"
    )
    private val docxExt = setOf("docx")
    private val xlsxExt = setOf("xlsx", "csv", "tsv")
    private val pptxExt = setOf("pptx")
    private val apkPackageExt = setOf("apk", "apks", "apkm", "xapk", "aab")
    private val htmlExt = setOf("html", "htm", "xhtml", "shtml")
    private val dbExt = setOf("db", "sqlite", "sqlite3")
    private val textExt = setOf(
        "txt", "md", "log", "ini", "cfg", "conf", "properties", "env",
        "srt", "vtt", "ass", "m3u", "m3u8", "prop", "rc", "toml", "gitignore", "htaccess"
    )
    private val codeExt = setOf(
        "kt", "kts", "java", "xml", "json", "yaml", "yml", "smali",
        "css", "scss", "sass", "less", "js", "jsx", "mjs", "cjs", "ts", "tsx",
        "vue", "svelte", "py", "c", "cpp", "h", "hpp", "sh", "bash", "zsh",
        "gradle", "sql", "php", "phtml", "php5", "php7", "inc",
        "rb", "go", "rs", "swift", "dart", "lua", "bat"
    )

    fun categorizeFile(name: String, isDirectory: Boolean): FileCategory {
        if (isDirectory) return FileCategory.FOLDER
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when {
            ext in imageExt -> FileCategory.IMAGE
            ext in audioExt -> FileCategory.AUDIO
            ext in videoExt -> FileCategory.VIDEO
            ext in archiveExt -> FileCategory.ARCHIVE
            ext in docxExt -> FileCategory.DOCX
            ext in xlsxExt -> FileCategory.XLSX
            ext in pptxExt -> FileCategory.PPTX
            ext in htmlExt -> FileCategory.HTML
            ext in dbExt -> FileCategory.DATABASE
            ext == "pdf" -> FileCategory.PDF
            ext in apkPackageExt -> FileCategory.APK
            ext in codeExt -> FileCategory.CODE
            ext in textExt -> FileCategory.TEXT
            else -> FileCategory.OTHER
        }
    }

    fun isTextEditable(name: String): Boolean {
        val cat = categorizeFile(name, false)
        return cat == FileCategory.TEXT || cat == FileCategory.CODE
    }

    fun isImageFile(name: String): Boolean = categorizeFile(name, false) == FileCategory.IMAGE

    fun isAudioFile(name: String): Boolean = categorizeFile(name, false) == FileCategory.AUDIO

    fun isVideoFile(name: String): Boolean = categorizeFile(name, false) == FileCategory.VIDEO

    fun isPdfFile(name: String): Boolean = categorizeFile(name, false) == FileCategory.PDF

    fun isDocxFile(name: String): Boolean = name.lowercase(Locale.ROOT).endsWith(".docx")

    fun isPptxFile(name: String): Boolean = name.lowercase(Locale.ROOT).endsWith(".pptx")

    fun isApkPackageFile(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in apkPackageExt
    }

    fun isSplitApkBundle(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext == "apks" || ext == "apkm" || ext == "xapk"
    }

    fun isAabBundleFile(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext == "aab"
    }

    fun isSpreadsheetFile(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext == "xlsx" || ext == "csv" || ext == "tsv"
    }

    fun isHtmlFile(name: String): Boolean = categorizeFile(name, false) == FileCategory.HTML

    fun isDatabaseFile(name: String): Boolean = categorizeFile(name, false) == FileCategory.DATABASE

    fun isZipFile(name: String): Boolean = name.lowercase(Locale.ROOT).endsWith(".zip")

    fun isRarFile(name: String): Boolean = name.lowercase(Locale.ROOT).endsWith(".rar")

    fun isSupportedArchive(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in archiveExt
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceIn(1, units.size)
        val value = bytes / 1024.0.pow(exp.toDouble())
        return if (value >= 100.0) {
            String.format(Locale.US, "%.0f %s", value, units[exp - 1])
        } else if (value >= 10.0) {
            String.format(Locale.US, "%.1f %s", value, units[exp - 1])
        } else {
            String.format(Locale.US, "%.2f %s", value, units[exp - 1])
        }
    }

    fun formatDuration(millis: Long): String {
        val totalSec = (millis / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        return "${formatBytes(bytesPerSec.coerceAtLeast(0L))}/s"
    }

    fun formatTransferTime(millis: Long): String {
        if (millis < 0L) return "--:--"
        val totalSec = (millis / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    fun formatCompactStorage(freeBytes: Long, totalBytes: Long): String {
        return "${formatBytes(freeBytes)}/${formatBytes(totalBytes)}"
    }

    fun formatCompactStorageTight(freeBytes: Long, totalBytes: Long): String {
        return "${formatBytesTight(freeBytes)}/${formatBytesTight(totalBytes)}"
    }

    private fun formatBytesTight(bytes: Long): String {
        if (bytes < 0L) return "0B"
        if (bytes < 1024L) return "${bytes}B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceIn(1, units.size)
        val value = bytes / 1024.0.pow(exp.toDouble())
        return if (value >= 10.0) {
            String.format(Locale.US, "%.0f%s", value, units[exp - 1])
        } else {
            String.format(Locale.US, "%.1f%s", value, units[exp - 1])
        }
    }

    private val timestampFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
    }

    private val shortDateFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("dd/MM/yy", Locale.getDefault())
    }

    private val fullDateWithSecondsFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
    }

    fun formatTimestamp(epochMillis: Long): String {
        if (epochMillis <= 0L) return ""
        return timestampFormat.get()?.format(Date(epochMillis)).orEmpty()
    }

    fun formatShortDate(epochMillis: Long): String {
        if (epochMillis <= 0L) return ""
        return shortDateFormat.get()?.format(Date(epochMillis)).orEmpty()
    }

    fun formatFullDateWithSeconds(epochMillis: Long): String {
        if (epochMillis <= 0L) return ""
        return fullDateWithSecondsFormat.get()?.format(Date(epochMillis)).orEmpty()
    }

    fun guessMimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty()) return "*/*"
        val explicit = when (ext) {
            "txt", "md", "log", "ini", "cfg", "conf", "properties", "env",
            "kt", "kts", "java", "xml", "json", "yaml", "yml", "smali",
            "css", "js", "ts", "tsx", "py", "c", "cpp", "h", "hpp",
            "sh", "bash", "gradle", "sql", "php", "rb", "go", "rs",
            "swift", "dart", "lua", "bat", "prop", "rc", "toml", "srt", "vtt", "ass" -> "text/plain"
            "csv" -> "text/csv"
            "tsv" -> "text/tab-separated-values"
            "html", "htm", "xhtml" -> "text/html"
            "pdf" -> "application/pdf"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "odt" -> "application/vnd.oasis.opendocument.text"
            "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
            "odp" -> "application/vnd.oasis.opendocument.presentation"
            "epub" -> "application/epub+zip"
            "zip", "apks", "apkm", "xapk", "aab", "cbz" -> "application/zip"
            "jar" -> "application/java-archive"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "tar" -> "application/x-tar"
            "gz", "tgz" -> "application/gzip"
            "bz2", "tbz2" -> "application/x-bzip2"
            "xz", "txz" -> "application/x-xz"
            "iso" -> "application/x-iso9660-image"
            "img", "bin" -> "application/octet-stream"
            "apk" -> "application/vnd.android.package-archive"
            "db", "sqlite", "sqlite3" -> "application/vnd.sqlite3"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "heic", "heics" -> "image/heic"
            "heif", "heifs", "hif", "avci" -> "image/heif"
            "avif" -> "image/avif"
            "svg" -> "image/svg+xml"
            "ico" -> "image/x-icon"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "ogg", "opus" -> "audio/ogg"
            "flac" -> "audio/flac"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "amr" -> "audio/amr"
            "mid" -> "audio/midi"
            "wma" -> "audio/x-ms-wma"
            "m3u", "m3u8" -> "audio/x-mpegurl"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "flv" -> "video/x-flv"
            "ts", "mts", "m2ts" -> "video/mp2t"
            "hevc", "h265", "265" -> "video/hevc"
            "mpg", "mpeg", "vob" -> "video/mpeg"
            "ogv" -> "video/ogg"
            "wmv" -> "video/x-ms-wmv"
            else -> null
        }
        if (explicit != null) return explicit
        val fromSystem = runCatching {
            android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }.getOrNull()
        return fromSystem?.takeIf { it.isNotBlank() } ?: "*/*"
    }

    fun mimeCandidates(name: String): List<String> {
        val exact = guessMimeType(name)
        val candidates = LinkedHashSet<String>()
        if (exact != "*/*") candidates.add(exact)
        when (categorizeFile(name, false)) {
            FileCategory.IMAGE -> candidates.add("image/*")
            FileCategory.AUDIO -> candidates.add("audio/*")
            FileCategory.VIDEO -> candidates.add("video/*")
            FileCategory.TEXT, FileCategory.CODE, FileCategory.HTML -> candidates.add("text/plain")
            FileCategory.ARCHIVE -> {
                candidates.add("application/zip")
                candidates.add("application/octet-stream")
            }
            else -> Unit
        }
        candidates.add("*/*")
        return candidates.toList()
    }
}

