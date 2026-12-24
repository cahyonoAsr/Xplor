package com.example.data

import android.os.Build
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipFile

@Immutable
data class SiblingInstallablePackage(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val isSplitBundle: Boolean
)

@Immutable
data class AabBundleInfo(
    val isTrueAab: Boolean,
    val packageName: String?,
    val appLabel: String?,
    val versionName: String?,
    val versionCode: Long?,
    val minSdk: Int?,
    val targetSdk: Int?,
    val modules: List<String>,
    val abis: List<String>,
    val compatibleAbis: List<String>,
    val embeddedApkCount: Int,
    val hasDirectBinaryManifest: Boolean,
    val dexCount: Int,
    val nativeLibCount: Int,
    val resourceCount: Int,
    val assetCount: Int,
    val isSigned: Boolean,
    val siblingInstallables: List<SiblingInstallablePackage>,
    val universalBundletoolCommand: String,
    val deviceBundletoolCommand: String
) {
    val canDirectInstall: Boolean
        get() = embeddedApkCount > 0 || hasDirectBinaryManifest

    val isCompatibleWithDevice: Boolean
        get() = abis.isEmpty() || compatibleAbis.isNotEmpty()
}

private data class AabManifestMetadata(
    val packageName: String? = null,
    val appLabel: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val minSdk: Int? = null,
    val targetSdk: Int? = null
)

/**
 * Pure-Kotlin Android App Bundle (.aab) inspector, protobuf manifest decoder,
 * sibling package matcher, and Zip-Slip-safe extractor.
 */
object AabBundleEngine {

    private const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024 // 2 MB cap
    private const val IO_BUFFER_SIZE = 64 * 1024
    private const val ANDROID_NS_HINT = "schemas.android.com/apk/res/android"

    suspend fun inspect(file: File): AabBundleInfo = withContext(Dispatchers.IO) {
        val supportedAbis = Build.SUPPORTED_ABIS.orEmpty().toSet()
        var hasBundleConfig = false
        var hasBaseProtoManifest = false
        var hasDirectManifest = false
        var embeddedApkCount = 0
        var dexCount = 0
        var nativeLibCount = 0
        var resourceCount = 0
        var assetCount = 0
        var isSigned = false
        val modules = LinkedHashSet<String>()
        val abis = LinkedHashSet<String>()
        var manifestBytes: ByteArray? = null

        runCatching {
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name
                    if (entry.isDirectory || name.startsWith("__MACOSX/")) continue
                    val lower = name.lowercase(Locale.ROOT)

                    when {
                        name == "BundleConfig.pb" -> hasBundleConfig = true
                        name == "AndroidManifest.xml" -> hasDirectManifest = true
                        name == "base/manifest/AndroidManifest.xml" -> {
                            hasBaseProtoManifest = true
                            if (entry.size in 1..MAX_MANIFEST_BYTES.toLong()) {
                                manifestBytes = zip.getInputStream(entry).use { readAllCapped(it, MAX_MANIFEST_BYTES) }
                            }
                        }
                    }

                    if (lower.endsWith(".apk")) {
                        embeddedApkCount++
                    }

                    if (lower.startsWith("meta-inf/") &&
                        (lower.endsWith(".rsa") || lower.endsWith(".dsa") || lower.endsWith(".ec") || lower.endsWith(".sf"))
                    ) {
                        isSigned = true
                    }

                    val firstSlash = name.indexOf('/')
                    if (firstSlash > 0) {
                        val topDir = name.substring(0, firstSlash)
                        if (topDir != "META-INF" && topDir != "BUNDLE-METADATA") {
                            val rest = name.substring(firstSlash + 1)
                            when {
                                rest.startsWith("dex/") && lower.endsWith(".dex") -> {
                                    modules.add(topDir)
                                    dexCount++
                                }
                                rest.startsWith("lib/") && lower.endsWith(".so") -> {
                                    modules.add(topDir)
                                    nativeLibCount++
                                    val abi = rest.removePrefix("lib/").substringBefore('/', "")
                                    if (abi.isNotBlank()) abis.add(abi)
                                }
                                rest.startsWith("res/") -> {
                                    modules.add(topDir)
                                    resourceCount++
                                }
                                rest.startsWith("assets/") -> {
                                    modules.add(topDir)
                                    assetCount++
                                }
                                rest == "manifest/AndroidManifest.xml" || rest == "resources.pb" || rest == "assets.pb" -> {
                                    modules.add(topDir)
                                }
                            }
                        }
                    }
                }
            }
        }

        val manifestMeta = manifestBytes?.let { runCatching { parseProtoManifest(it) }.getOrNull() }
            ?: AabManifestMetadata()
        val abiList = abis.toList().sorted()
        val compatibleAbis = abiList.filter { it in supportedAbis }
        val siblings = findSiblingInstallables(file)

        AabBundleInfo(
            isTrueAab = hasBundleConfig || hasBaseProtoManifest,
            packageName = manifestMeta.packageName,
            appLabel = manifestMeta.appLabel,
            versionName = manifestMeta.versionName,
            versionCode = manifestMeta.versionCode,
            minSdk = manifestMeta.minSdk,
            targetSdk = manifestMeta.targetSdk,
            modules = modules.toList().sorted(),
            abis = abiList,
            compatibleAbis = compatibleAbis,
            embeddedApkCount = embeddedApkCount,
            hasDirectBinaryManifest = hasDirectManifest && !hasBaseProtoManifest,
            dexCount = dexCount,
            nativeLibCount = nativeLibCount,
            resourceCount = resourceCount,
            assetCount = assetCount,
            isSigned = isSigned,
            siblingInstallables = siblings,
            universalBundletoolCommand = buildBundletoolUniversalCommand(file.name),
            deviceBundletoolCommand = buildBundletoolDeviceCommand(file.name)
        )
    }

    suspend fun extractAabContents(
        aabFile: File,
        targetDir: File,
        deviceAbiOnly: Boolean
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            if (!aabFile.exists() || !aabFile.isFile) {
                error("File AAB tidak ditemukan")
            }
            if (!targetDir.exists() && !targetDir.mkdirs()) {
                error("Gagal membuat folder tujuan: ${targetDir.name}")
            }
            val canonicalRoot = targetDir.canonicalPath
            val supportedAbis = Build.SUPPORTED_ABIS.orEmpty().toSet()
            var extractedCount = 0

            ZipFile(aabFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name
                    if (entry.isDirectory || name.startsWith("__MACOSX/")) continue

                    if (deviceAbiOnly && supportedAbis.isNotEmpty() && name.contains("/lib/")) {
                        val afterLib = name.substringAfter("/lib/")
                        val abi = afterLib.substringBefore('/', "")
                        if (abi.isNotBlank() && abi !in supportedAbis) {
                            continue
                        }
                    }

                    val outFile = File(targetDir, name)
                    val outCanonical = outFile.canonicalPath
                    if (!outCanonical.startsWith("$canonicalRoot${File.separator}") && outCanonical != canonicalRoot) {
                        continue // Zip-Slip guard
                    }
                    outFile.parentFile?.let { parent ->
                        if (!parent.exists()) parent.mkdirs()
                    }
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(outFile).use { output ->
                            input.copyTo(output, bufferSize = IO_BUFFER_SIZE)
                        }
                    }
                    extractedCount++
                }
            }
            extractedCount
        }
    }

    fun buildBundletoolUniversalCommand(fileName: String): String {
        val baseName = fileName.substringBeforeLast('.').ifBlank { "app" }
        val escapedIn = shellQuote(fileName)
        val escapedApks = shellQuote("$baseName-universal.apks")
        return "bundletool build-apks --bundle=$escapedIn --output=$escapedApks --mode=universal"
    }

    fun buildBundletoolDeviceCommand(fileName: String): String {
        val baseName = fileName.substringBeforeLast('.').ifBlank { "app" }
        val escapedIn = shellQuote(fileName)
        val escapedApks = shellQuote("$baseName.apks")
        return "bundletool build-apks --bundle=$escapedIn --output=$escapedApks --connected-device && bundletool install-apks --apks=$escapedApks"
    }

    private fun shellQuote(value: String): String {
        return "'${value.replace("'", "'\"'\"'")}'"
    }

    private fun findSiblingInstallables(aabFile: File): List<SiblingInstallablePackage> {
        val parent = aabFile.parentFile ?: return emptyList()
        if (!parent.exists() || !parent.isDirectory) return emptyList()
        val aabStem = normalizeStem(aabFile.nameWithoutExtension)
        val aabTokens = aabStem.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.toSet()

        val candidates = parent.listFiles()
            ?.asSequence()
            ?.filter { candidate ->
                if (!candidate.isFile || candidate.absolutePath == aabFile.absolutePath) return@filter false
                val ext = candidate.extension.lowercase(Locale.ROOT)
                ext == "apks" || ext == "apkm" || ext == "xapk" || ext == "apk"
            }
            ?.map { candidate ->
                val ext = candidate.extension.lowercase(Locale.ROOT)
                val isSplit = ext == "apks" || ext == "apkm" || ext == "xapk"
                val candStem = normalizeStem(candidate.nameWithoutExtension)
                val exactPrefix = candStem == aabStem ||
                    candStem.startsWith("$aabStem-") ||
                    candStem.startsWith("${aabStem}_") ||
                    aabStem.startsWith(candStem)
                val candTokens = candStem.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.toSet()
                val overlap = if (aabTokens.isEmpty()) 0 else aabTokens.intersect(candTokens).size
                val score = (if (exactPrefix) 100 else 0) + (overlap * 10) + (if (isSplit) 5 else 0)
                score to SiblingInstallablePackage(
                    path = candidate.absolutePath,
                    name = candidate.name,
                    sizeBytes = candidate.length(),
                    isSplitBundle = isSplit
                )
            }
            ?.filter { (score, _) -> score > 0 }
            ?.sortedWith(compareByDescending<Pair<Int, SiblingInstallablePackage>> { it.first }.thenBy { it.second.name.lowercase(Locale.ROOT) })
            ?.take(4)
            ?.map { it.second }
            ?.toList()
            .orEmpty()

        return candidates
    }

    private fun normalizeStem(name: String): String {
        return name.lowercase(Locale.ROOT)
            .removeSuffix("-release")
            .removeSuffix("_release")
            .removeSuffix("-universal")
            .removeSuffix("_universal")
            .removeSuffix("-unsigned")
            .removeSuffix("-signed")
    }

    private fun readAllCapped(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            val allowed = (maxBytes - total).coerceAtMost(read)
            if (allowed > 0) {
                out.write(buf, 0, allowed)
                total += allowed
            }
            if (total >= maxBytes) break
        }
        return out.toByteArray()
    }

    /**
     * Decodes aapt.pb.XmlNode from an AAB's base/manifest/AndroidManifest.xml using
     * minimal protobuf wire parsing (no runtime protobuf library required).
     *
     * Schema subset (frameworks/base/tools/aapt2/Resources.proto):
     * - XmlNode { XmlElement element = 1; }
     * - XmlElement { string name = 3; repeated XmlAttribute attribute = 4; repeated XmlNode child = 5; }
     * - XmlAttribute { string namespace_uri = 1; string name = 2; string value = 3; Item compiled_item = 5; }
     * - Item { Primitive prim = 3; }
     * - Primitive { int32 int_decimal_value = 3; uint32 int_hexadecimal_value = 4; }
     */
    private fun parseProtoManifest(bytes: ByteArray): AabManifestMetadata {
        val rootReader = ProtoReader(bytes, 0, bytes.size)
        var elementSlice: Pair<Int, Int>? = null
        while (rootReader.hasNext()) {
            val (field, wire) = rootReader.readTag() ?: break
            if (field == 1 && wire == WIRE_LEN) {
                elementSlice = rootReader.readLengthDelimitedRange()
                break
            } else {
                rootReader.skipField(wire)
            }
        }
        val (start, end) = elementSlice ?: return AabManifestMetadata()
        var packageName: String? = null
        var appLabel: String? = null
        var versionName: String? = null
        var versionCode: Long? = null
        var minSdk: Int? = null
        var targetSdk: Int? = null

        fun visitElement(elStart: Int, elEnd: Int, isRoot: Boolean) {
            val reader = ProtoReader(bytes, elStart, elEnd)
            var tagName = ""
            val attrs = mutableListOf<ProtoAttr>()
            val children = mutableListOf<Pair<Int, Int>>()

            while (reader.hasNext()) {
                val (field, wire) = reader.readTag() ?: break
                when {
                    field == 3 && wire == WIRE_LEN -> tagName = reader.readString()
                    field == 4 && wire == WIRE_LEN -> {
                        val (aStart, aEnd) = reader.readLengthDelimitedRange() ?: continue
                        attrs.add(parseProtoAttr(bytes, aStart, aEnd))
                    }
                    field == 5 && wire == WIRE_LEN -> {
                        val (cStart, cEnd) = reader.readLengthDelimitedRange() ?: continue
                        children.add(cStart to cEnd)
                    }
                    else -> reader.skipField(wire)
                }
            }

            if (isRoot && tagName == "manifest") {
                for (attr in attrs) {
                    val isAndroidNs = attr.namespaceUri.isEmpty() || attr.namespaceUri.contains(ANDROID_NS_HINT)
                    when {
                        attr.name == "package" && attr.value.isNotBlank() -> packageName = attr.value
                        isAndroidNs && attr.name == "versionName" && attr.value.isNotBlank() -> versionName = attr.value
                        isAndroidNs && attr.name == "versionCode" -> {
                            versionCode = attr.compiledInt?.toLong() ?: attr.value.toLongOrNull()
                        }
                    }
                }
                for ((cNodeStart, cNodeEnd) in children) {
                    val cReader = ProtoReader(bytes, cNodeStart, cNodeEnd)
                    while (cReader.hasNext()) {
                        val (f, w) = cReader.readTag() ?: break
                        if (f == 1 && w == WIRE_LEN) {
                            val (ceStart, ceEnd) = cReader.readLengthDelimitedRange() ?: continue
                            visitElement(ceStart, ceEnd, isRoot = false)
                        } else {
                            cReader.skipField(w)
                        }
                    }
                }
            } else if (tagName == "uses-sdk") {
                for (attr in attrs) {
                    val isAndroidNs = attr.namespaceUri.isEmpty() || attr.namespaceUri.contains(ANDROID_NS_HINT)
                    if (!isAndroidNs) continue
                    when (attr.name) {
                        "minSdkVersion" -> minSdk = attr.compiledInt ?: attr.value.toIntOrNull()
                        "targetSdkVersion" -> targetSdk = attr.compiledInt ?: attr.value.toIntOrNull()
                    }
                }
            } else if (tagName == "application") {
                for (attr in attrs) {
                    val isAndroidNs = attr.namespaceUri.isEmpty() || attr.namespaceUri.contains(ANDROID_NS_HINT)
                    if (isAndroidNs && attr.name == "label" && attr.value.isNotBlank() && !attr.value.startsWith("@")) {
                        appLabel = attr.value
                    }
                }
            }
        }

        visitElement(start, end, isRoot = true)
        return AabManifestMetadata(
            packageName = packageName,
            appLabel = appLabel,
            versionName = versionName,
            versionCode = versionCode,
            minSdk = minSdk,
            targetSdk = targetSdk
        )
    }

    private data class ProtoAttr(
        val namespaceUri: String = "",
        val name: String = "",
        val value: String = "",
        val compiledInt: Int? = null
    )

    private fun parseProtoAttr(bytes: ByteArray, start: Int, end: Int): ProtoAttr {
        val reader = ProtoReader(bytes, start, end)
        var ns = ""
        var name = ""
        var value = ""
        var compiledInt: Int? = null

        while (reader.hasNext()) {
            val (field, wire) = reader.readTag() ?: break
            when {
                field == 1 && wire == WIRE_LEN -> ns = reader.readString()
                field == 2 && wire == WIRE_LEN -> name = reader.readString()
                field == 3 && wire == WIRE_LEN -> value = reader.readString()
                field == 5 && wire == WIRE_LEN -> {
                    val (iStart, iEnd) = reader.readLengthDelimitedRange() ?: continue
                    compiledInt = parseProtoItemInt(bytes, iStart, iEnd)
                }
                else -> reader.skipField(wire)
            }
        }
        return ProtoAttr(namespaceUri = ns, name = name, value = value, compiledInt = compiledInt)
    }

    private fun parseProtoItemInt(bytes: ByteArray, start: Int, end: Int): Int? {
        val reader = ProtoReader(bytes, start, end)
        while (reader.hasNext()) {
            val (field, wire) = reader.readTag() ?: break
            if (field == 3 && wire == WIRE_LEN) {
                val (pStart, pEnd) = reader.readLengthDelimitedRange() ?: continue
                val prim = ProtoReader(bytes, pStart, pEnd)
                while (prim.hasNext()) {
                    val (pf, pw) = prim.readTag() ?: break
                    when {
                        pf == 3 && pw == WIRE_VARINT -> return prim.readVarint()?.toInt()
                        pf == 4 && pw == WIRE_VARINT -> return prim.readVarint()?.toInt()
                        else -> prim.skipField(pw)
                    }
                }
            } else {
                reader.skipField(wire)
            }
        }
        return null
    }

    private const val WIRE_VARINT = 0
    private const val WIRE_64 = 1
    private const val WIRE_LEN = 2
    private const val WIRE_32 = 5

    private class ProtoReader(
        private val data: ByteArray,
        start: Int,
        private val end: Int
    ) {
        private var pos = start

        fun hasNext(): Boolean = pos < end

        fun readTag(): Pair<Int, Int>? {
            val raw = readVarint() ?: return null
            val field = (raw ushr 3).toInt()
            val wire = (raw and 0x07L).toInt()
            if (field <= 0) return null
            return field to wire
        }

        fun readVarint(): Long? {
            var result = 0L
            var shift = 0
            while (pos < end && shift < 64) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            return null
        }

        fun readLengthDelimitedRange(): Pair<Int, Int>? {
            val lenLong = readVarint() ?: return null
            if (lenLong < 0L || lenLong > (end - pos).toLong()) return null
            val len = lenLong.toInt()
            val start = pos
            pos += len
            return start to pos
        }

        fun readString(): String {
            val (s, e) = readLengthDelimitedRange() ?: return ""
            return String(data, s, e - s, Charsets.UTF_8)
        }

        fun skipField(wire: Int) {
            when (wire) {
                WIRE_VARINT -> readVarint()
                WIRE_64 -> pos = (pos + 8).coerceAtMost(end)
                WIRE_LEN -> {
                    val len = readVarint() ?: return
                    if (len >= 0L) pos = (pos + len.coerceAtMost((end - pos).toLong()).toInt()).coerceAtMost(end)
                }
                WIRE_32 -> pos = (pos + 4).coerceAtMost(end)
                else -> pos = end
            }
        }
    }
}
