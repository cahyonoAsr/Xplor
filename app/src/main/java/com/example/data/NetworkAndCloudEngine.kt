package com.example.data

import android.util.Base64
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

@Immutable
data class RemoteFileEntry(
    val name: String,
    val fullPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val downloadUrl: String = "",
    val mimeType: String = ""
)

/**
 * Lightweight HTTP/WebDAV/FTP transport engine used by Home Tailscale Drive.
 */
object NetworkAndCloudEngine {

    /**
     * Browses any LAN HTTP server (Xplor WiFi Share, Python http.server, Apache/Nginx directory index, NAS HTTP).
     */
    suspend fun listHttpDirectory(urlStr: String): Result<List<RemoteFileEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = urlStr.trim().let {
                if (it.startsWith("http://") || it.startsWith("https://")) it else "http://$it"
            }
            val baseUrl = URL(normalized)
            val conn = (baseUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Xplor-Android/1.0")
            }
            val code = conn.responseCode
            if (code !in 200..299) error("Server HTTP LAN merespons HTTP $code")
            val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val linkRegex = Regex("<a\\s+[^>]*href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val results = mutableListOf<RemoteFileEntry>()
            val seen = HashSet<String>()

            for (match in linkRegex.findAll(html)) {
                val rawHref = match.groupValues[1].trim()
                val rawLabel = match.groupValues[2].replace(Regex("<[^>]+>"), "").trim()
                if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:", true)) continue
                if (rawHref == "../" || rawHref == "./" || rawLabel == ".." || rawLabel.contains("Parent Directory", true)) continue

                val resolved = runCatching { URL(baseUrl, rawHref).toString() }.getOrNull() ?: continue
                val isXplorDownload = rawHref.startsWith("/download?f=") || rawHref.contains("/download?f=")
                val isXplorDir = rawHref.startsWith("/?dir=") || rawHref.contains("?dir=")
                val isDir = isXplorDir || (rawHref.endsWith("/") && !isXplorDownload)

                val decodedName = when {
                    isXplorDownload -> URLDecoder.decode(rawHref.substringAfter("f=").substringBefore("&"), "UTF-8").substringAfterLast('/')
                    isXplorDir -> URLDecoder.decode(rawHref.substringAfter("dir=").substringBefore("&"), "UTF-8").substringAfterLast('/')
                    rawLabel.isNotBlank() && rawLabel.length <= 120 -> rawLabel.removePrefix("📁").removePrefix("📄").trim().trimEnd('/')
                    else -> URLDecoder.decode(rawHref.trimEnd('/').substringAfterLast('/'), "UTF-8")
                }.ifBlank { continue }

                if (decodedName == "." || decodedName == ".." || !seen.add("$isDir|$resolved")) continue
                results.add(
                    RemoteFileEntry(
                        name = decodedName,
                        fullPath = resolved,
                        isDirectory = isDir,
                        sizeBytes = 0L,
                        downloadUrl = resolved
                    )
                )
            }
            results.sortedWith(compareByDescending<RemoteFileEntry> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
        }
    }

    // ========================== FTP CLIENT (RFC 959 + EPSV + MLSD) ==========================

    private data class FtpSession(
        val socket: Socket,
        val reader: BufferedReader,
        val writer: BufferedWriter,
        val controlHost: String
    ) : AutoCloseable {
        override fun close() {
            runCatching {
                writer.write("QUIT\r\n")
                writer.flush()
            }
            runCatching { socket.close() }
        }
    }

    private fun openFtpSession(
        host: String,
        port: Int,
        username: String,
        password: String,
        soTimeoutMs: Int = 10_000
    ): FtpSession {
        val cleanHost = host.trim()
            .removePrefix("ftp://")
            .substringBefore('/')
        require(cleanHost.isNotBlank()) { "Alamat host FTP belum diisi" }
        val sock = Socket()
        try {
            sock.connect(InetSocketAddress(cleanHost, port), 8000)
            sock.soTimeout = soTimeoutMs
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))

            val banner = readFtpReply(reader)
            if (!banner.startsWith("2")) error("Server FTP menolak koneksi: $banner")

            val user = username.trim().ifBlank { "anonymous" }
            val userReply = sendFtpCmd(writer, reader, "USER $user")
            val userCode = ftpCode(userReply)
            if (userCode == 331 || userCode == 332) {
                val pass = if (user.equals("anonymous", true) && password.isBlank()) "guest@" else password
                val passReply = sendFtpCmd(writer, reader, "PASS $pass")
                if (ftpCode(passReply) !in 200..299) {
                    error("Login FTP gagal: $passReply")
                }
            } else if (userCode !in 200..299) {
                error("USER FTP ditolak: $userReply")
            }

            runCatching { sendFtpCmd(writer, reader, "OPTS UTF8 ON") }
            sendFtpCmd(writer, reader, "TYPE I")
            return FtpSession(sock, reader, writer, cleanHost)
        } catch (t: Throwable) {
            runCatching { sock.close() }
            throw t
        }
    }

    private fun openFtpDataConnection(session: FtpSession, timeoutMs: Int = 10_000): Socket {
        // 1. Try RFC 2428 EPSV first (handles NAT/routers/Android WiFi FTP cleanly)
        val epsvReply = runCatching { sendFtpCmd(session.writer, session.reader, "EPSV") }.getOrNull()
        if (epsvReply != null && ftpCode(epsvReply) == 229) {
            val epsvPort = parseEpsvPort(epsvReply)
            if (epsvPort != null && epsvPort in 1..65535) {
                val ds = Socket()
                try {
                    ds.connect(InetSocketAddress(session.controlHost, epsvPort), 7000)
                    ds.soTimeout = timeoutMs
                    return ds
                } catch (_: Throwable) {
                    runCatching { ds.close() }
                }
            }
        }

        // 2. Fall back to RFC 959 PASV with automatic fallback to controlHost
        val pasvReply = sendFtpCmd(session.writer, session.reader, "PASV")
        if (ftpCode(pasvReply) != 227) {
            error("Server FTP menolak mode pasif: $pasvReply")
        }
        val (pasvIp, pasvPort) = parsePasvReply(pasvReply, session.controlHost)
        val hostsToTry = buildList {
            // If server advertises loopback/wildcard or private IP while we connected to a public IP, prefer controlHost
            val badPasvIp = pasvIp == "0.0.0.0" || pasvIp.startsWith("127.") ||
                (isPrivateIpv4(pasvIp) && !isPrivateIpv4(session.controlHost))
            if (badPasvIp) {
                add(session.controlHost)
                if (pasvIp != session.controlHost) add(pasvIp)
            } else {
                add(pasvIp)
                if (session.controlHost != pasvIp) add(session.controlHost)
            }
        }

        var lastError: Throwable? = null
        for (targetHost in hostsToTry) {
            val ds = Socket()
            try {
                ds.connect(InetSocketAddress(targetHost, pasvPort), 7000)
                ds.soTimeout = timeoutMs
                return ds
            } catch (t: Throwable) {
                lastError = t
                runCatching { ds.close() }
            }
        }
        throw lastError ?: IllegalStateException("Gagal membuka kanal data FTP ke $pasvIp:$pasvPort")
    }

    private fun isPrivateIpv4(ip: String): Boolean {
        val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        val (a, b) = parts[0] to parts[1]
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }

    suspend fun listFtpDirectory(
        host: String,
        port: Int,
        username: String,
        password: String,
        remoteDir: String
    ): Result<List<RemoteFileEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            openFtpSession(host, port, username, password).use { session ->
                val cleanDir = remoteDir.trim().ifBlank { "/" }
                if (cleanDir != "/") {
                    val cwdReply = sendFtpCmd(session.writer, session.reader, "CWD $cleanDir")
                    if (ftpCode(cwdReply) !in 200..299) {
                        error("Gagal membuka folder '$cleanDir': $cwdReply")
                    }
                }

                // Prefer MLSD (RFC 3659 structured format) when supported
                val mlsdEntries = tryFtpListing(session, command = "MLSD", parentDir = cleanDir, isMlsd = true)
                if (mlsdEntries != null) {
                    return@runCatching mlsdEntries.sortedWith(
                        compareByDescending<RemoteFileEntry> { it.isDirectory }
                            .thenBy { it.name.lowercase(Locale.ROOT) }
                    )
                }

                // Fallback to classic LIST
                val listEntries = tryFtpListing(session, command = "LIST", parentDir = cleanDir, isMlsd = false)
                    ?: error("Server FTP tidak mengembalikan daftar file")
                listEntries.sortedWith(
                    compareByDescending<RemoteFileEntry> { it.isDirectory }
                        .thenBy { it.name.lowercase(Locale.ROOT) }
                )
            }
        }
    }

    private fun tryFtpListing(
        session: FtpSession,
        command: String,
        parentDir: String,
        isMlsd: Boolean
    ): List<RemoteFileEntry>? {
        val dataSock = openFtpDataConnection(session, timeoutMs = 10_000)
        val lines = mutableListOf<String>()
        dataSock.use { sock ->
            session.writer.write("$command\r\n")
            session.writer.flush()
            val startReply = readFtpReply(session.reader)
            val code = ftpCode(startReply)
            if (code !in 100..199) {
                return null
            }
            BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)).use { dr ->
                var line = dr.readLine()
                while (line != null) {
                    if (line.isNotBlank()) lines.add(line)
                    line = dr.readLine()
                }
            }
        }
        runCatching { readFtpReply(session.reader) } // 226 Transfer complete
        return if (isMlsd) {
            lines.mapNotNull { parseFtpMlsdLine(it, parentDir) }
        } else {
            lines.mapNotNull { parseFtpListLine(it, parentDir) }
        }
    }

    suspend fun downloadFtpFile(
        host: String,
        port: Int,
        username: String,
        password: String,
        remotePath: String,
        destDir: File
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            openFtpSession(host, port, username, password, soTimeoutMs = 20_000).use { session ->
                val normalized = remotePath.trim()
                val parentDir = normalized.substringBeforeLast('/', "")
                val fileName = normalized.substringAfterLast('/').ifBlank { "ftp_download" }
                if (parentDir.isNotBlank()) {
                    sendFtpCmd(session.writer, session.reader, "CWD $parentDir")
                }

                if (!destDir.exists()) destDir.mkdirs()
                val outFile = File(destDir, fileName)

                openFtpDataConnection(session, timeoutMs = 25_000).use { dataSock ->
                    val retrTarget = if (parentDir.isNotBlank()) fileName else normalized
                    session.writer.write("RETR $retrTarget\r\n")
                    session.writer.flush()
                    val resp = readFtpReply(session.reader)
                    if (ftpCode(resp) !in 100..199) error("FTP RETR gagal: $resp")
                    BufferedInputStream(dataSock.getInputStream()).use { bis ->
                        BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                            bis.copyTo(bos, 32768)
                        }
                    }
                }
                runCatching { readFtpReply(session.reader) }
                outFile
            }
        }
    }

    suspend fun uploadFtpFile(
        host: String,
        port: Int,
        username: String,
        password: String,
        remoteDir: String,
        localFile: File
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(localFile.exists() && localFile.isFile) { "File lokal tidak ditemukan" }
            openFtpSession(host, port, username, password, soTimeoutMs = 20_000).use { session ->
                val cleanDir = remoteDir.trim().ifBlank { "/" }
                if (cleanDir != "/") {
                    val cwdReply = sendFtpCmd(session.writer, session.reader, "CWD $cleanDir")
                    if (ftpCode(cwdReply) !in 200..299) error("Folder tujuan FTP tidak valid: $cwdReply")
                }
                openFtpDataConnection(session, timeoutMs = 25_000).use { dataSock ->
                    session.writer.write("STOR ${localFile.name}\r\n")
                    session.writer.flush()
                    val resp = readFtpReply(session.reader)
                    if (ftpCode(resp) !in 100..199) error("FTP STOR ditolak: $resp")
                    BufferedInputStream(FileInputStream(localFile)).use { bis ->
                        BufferedOutputStream(dataSock.getOutputStream()).use { bos ->
                            bis.copyTo(bos, 32768)
                            bos.flush()
                        }
                    }
                }
                val doneReply = readFtpReply(session.reader)
                if (ftpCode(doneReply) !in 200..299) error("Unggah FTP gagal: $doneReply")
                localFile.name
            }
        }
    }

    suspend fun createFtpDirectory(
        host: String,
        port: Int,
        username: String,
        password: String,
        remoteDir: String,
        newFolderName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = newFolderName.trim().replace('/', '_')
            require(cleanName.isNotBlank()) { "Nama folder tidak boleh kosong" }
            openFtpSession(host, port, username, password).use { session ->
                val cleanDir = remoteDir.trim().ifBlank { "/" }
                if (cleanDir != "/") {
                    sendFtpCmd(session.writer, session.reader, "CWD $cleanDir")
                }
                val reply = sendFtpCmd(session.writer, session.reader, "MKD $cleanName")
                if (ftpCode(reply) !in 200..299) error("Gagal membuat folder FTP: $reply")
                cleanName
            }
        }
    }

    suspend fun deleteFtpItem(
        host: String,
        port: Int,
        username: String,
        password: String,
        remotePath: String,
        isDirectory: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            openFtpSession(host, port, username, password).use { session ->
                val cmd = if (isDirectory) "RMD $remotePath" else "DELE $remotePath"
                val reply = sendFtpCmd(session.writer, session.reader, cmd)
                if (ftpCode(reply) !in 200..299) error("Gagal menghapus di FTP: $reply")
            }
        }
    }

    private fun ftpCode(reply: String): Int = reply.take(3).toIntOrNull() ?: -1

    private fun sendFtpCmd(writer: BufferedWriter, reader: BufferedReader, cmd: String): String {
        writer.write("$cmd\r\n")
        writer.flush()
        return readFtpReply(reader)
    }

    private fun readFtpReply(reader: BufferedReader): String {
        val first = reader.readLine() ?: error("Koneksi FTP terputus")
        if (first.length >= 4 && first[3] == '-') {
            val codePrefix = first.substring(0, 3) + " "
            var line = reader.readLine()
            while (line != null && !line.startsWith(codePrefix)) {
                line = reader.readLine()
            }
            return line ?: first
        }
        return first
    }

    private fun parseEpsvPort(reply: String): Int? {
        val inside = reply.substringAfter('(', "").substringBefore(')', "")
        if (inside.length < 4) return null
        val delim = inside[0]
        val parts = inside.split(delim)
        return parts.getOrNull(3)?.toIntOrNull()
    }

    private fun parsePasvReply(reply: String, fallbackHost: String): Pair<String, Int> {
        val inside = reply.substringAfter('(', "").substringBefore(')', "")
        val nums = inside.split(",").mapNotNull { it.trim().toIntOrNull() }
        require(nums.size >= 6) { "Server FTP tidak mendukung PASV ($reply)" }
        val ip = "${nums[0]}.${nums[1]}.${nums[2]}.${nums[3]}".let {
            if (it == "0.0.0.0") fallbackHost else it
        }
        val port = (nums[4] * 256) + nums[5]
        return ip to port
    }

    private fun parseFtpMlsdLine(line: String, parentDir: String): RemoteFileEntry? {
        val spaceIdx = line.indexOf(' ')
        if (spaceIdx <= 0 || spaceIdx >= line.lastIndex) return null
        val factsRaw = line.substring(0, spaceIdx)
        val name = line.substring(spaceIdx + 1).trim()
        if (name.isBlank() || name == "." || name == "..") return null

        var isDir = false
        var size = 0L
        for (fact in factsRaw.split(';')) {
            val eq = fact.indexOf('=')
            if (eq <= 0) continue
            val k = fact.substring(0, eq).lowercase(Locale.ROOT)
            val v = fact.substring(eq + 1).lowercase(Locale.ROOT)
            when (k) {
                "type" -> {
                    if (v == "cdir" || v == "pdir") return null
                    if (v == "dir") isDir = true
                }
                "size" -> size = v.toLongOrNull() ?: 0L
            }
        }
        val fullPath = if (parentDir.endsWith("/")) "$parentDir$name" else "$parentDir/$name"
        return RemoteFileEntry(name = name, fullPath = fullPath, isDirectory = isDir, sizeBytes = size)
    }

    private val dosFtpRegex = Regex("^\\d{2}[-/]\\d{2}[-/]\\d{2,4}\\s+\\d{2}:\\d{2}(?:[AP]M)?\\s+(<DIR>|\\d+)\\s+(.+)$", RegexOption.IGNORE_CASE)

    private fun parseFtpListLine(line: String, parentDir: String): RemoteFileEntry? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("total ", ignoreCase = true)) return null

        // 1. Windows / IIS / DOS FTP listing
        dosFtpRegex.matchEntire(trimmed)?.let { m ->
            val typeOrSize = m.groupValues[1]
            val name = m.groupValues[2].trim()
            if (name == "." || name == "..") return null
            val isDir = typeOrSize.equals("<DIR>", ignoreCase = true)
            val size = if (isDir) 0L else (typeOrSize.toLongOrNull() ?: 0L)
            val fullPath = if (parentDir.endsWith("/")) "$parentDir$name" else "$parentDir/$name"
            return RemoteFileEntry(name = name, fullPath = fullPath, isDirectory = isDir, sizeBytes = size)
        }

        // 2. Standard Unix `ls -l` (handles 9+ tokens and symlinks `foo -> bar`)
        val tokens = trimmed.split(Regex("\\s+"), limit = 9)
        if (tokens.size >= 9 && (tokens[0].length >= 10 && tokens[0][0] in "dl-cbps")) {
            val isDir = tokens[0].startsWith("d")
            val isLink = tokens[0].startsWith("l")
            val size = tokens[4].toLongOrNull() ?: 0L
            val rawName = tokens[8].trim()
            val name = if (isLink && rawName.contains(" -> ")) rawName.substringBefore(" -> ").trim() else rawName
            if (name.isBlank() || name == "." || name == "..") return null
            val fullPath = if (parentDir.endsWith("/")) "$parentDir$name" else "$parentDir/$name"
            return RemoteFileEntry(name = name, fullPath = fullPath, isDirectory = isDir, sizeBytes = size)
        }

        // 3. Minimal 8-column Unix variant (some Android WiFi FTP servers omit group column)
        val tokens8 = trimmed.split(Regex("\\s+"), limit = 8)
        if (tokens8.size >= 8 && (tokens8[0].length >= 10 && tokens8[0][0] in "dl-")) {
            val isDir = tokens8[0].startsWith("d")
            val size = tokens8[3].toLongOrNull() ?: 0L
            val name = tokens8[7].trim()
            if (name.isBlank() || name == "." || name == "..") return null
            val fullPath = if (parentDir.endsWith("/")) "$parentDir$name" else "$parentDir/$name"
            return RemoteFileEntry(name = name, fullPath = fullPath, isDirectory = isDir, sizeBytes = size)
        }

        return null
    }

    // ========================== WEBDAV / HTTP TRANSPORT ==========================

    suspend fun listWebDavDirectory(
        urlStr: String,
        username: String,
        password: String
    ): Result<List<RemoteFileEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = urlStr.trim().let { if (it.startsWith("http")) it else "https://$it" }
            val conn = (URL(normalized).openConnection() as HttpURLConnection).apply {
                requestMethod = "PROPFIND"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Depth", "1")
                if (username.isNotBlank()) {
                    val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $token")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                error("Server WebDAV merespons HTTP $code")
            }
            val xml = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val hrefRegex = Regex("<(?:[a-zA-Z0-9]+:)?href>([^<]+)</(?:[a-zA-Z0-9]+:)?href>", RegexOption.IGNORE_CASE)
            val baseUrl = URL(normalized)
            val results = mutableListOf<RemoteFileEntry>()
            val seen = HashSet<String>()
            for (match in hrefRegex.findAll(xml)) {
                val href = URLDecoder.decode(match.groupValues[1].trim(), "UTF-8")
                if (href.isBlank() || href == baseUrl.path || href.trimEnd('/') == baseUrl.path.trimEnd('/')) continue
                val isDir = href.endsWith("/")
                val name = href.trimEnd('/').substringAfterLast('/')
                if (name.isBlank() || !seen.add(name)) continue
                val fullUrl = if (href.startsWith("http")) href else "${baseUrl.protocol}://${baseUrl.authority}$href"
                results.add(
                    RemoteFileEntry(
                        name = name,
                        fullPath = fullUrl,
                        isDirectory = isDir,
                        sizeBytes = 0L,
                        downloadUrl = fullUrl
                    )
                )
            }
            results.sortedWith(compareByDescending<RemoteFileEntry> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
        }
    }

    suspend fun listWebDavDirectoryDetailed(
        urlStr: String,
        username: String,
        password: String
    ): Result<List<RemoteFileEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = urlStr.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "http://$it" }
            val conn = (URL(normalized).openConnection() as HttpURLConnection).apply {
                requestMethod = "PROPFIND"
                doOutput = true
                connectTimeout = 8000
                readTimeout = 10_000
                setRequestProperty("Depth", "1")
                setRequestProperty("Content-Type", "application/xml; charset=utf-8")
                if (username.isNotBlank()) {
                    val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $token")
                }
            }
            val propBody = "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:propfind xmlns:d=\"DAV:\"><d:allprop/></d:propfind>"
            runCatching { conn.outputStream.use { it.write(propBody.toByteArray(Charsets.UTF_8)) } }
            val code = conn.responseCode
            if (code !in 200..299) {
                error("Server WebDAV merespons HTTP $code")
            }
            val xml = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val responseRegex = Regex("<(?:[a-zA-Z0-9]+:)?response[^>]*>(.*?)</(?:[a-zA-Z0-9]+:)?response>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val hrefRegex = Regex("<(?:[a-zA-Z0-9]+:)?href>([^<]+)</(?:[a-zA-Z0-9]+:)?href>", RegexOption.IGNORE_CASE)
            val sizeRegex = Regex("<(?:[a-zA-Z0-9]+:)?getcontentlength>(\\d+)</(?:[a-zA-Z0-9]+:)?getcontentlength>", RegexOption.IGNORE_CASE)
            val collectionRegex = Regex("<(?:[a-zA-Z0-9]+:)?collection\\s*/?>", RegexOption.IGNORE_CASE)
            val baseUrl = URL(normalized)
            val basePathNorm = baseUrl.path.trimEnd('/')
            val results = mutableListOf<RemoteFileEntry>()
            val seen = HashSet<String>()

            val blocks = responseRegex.findAll(xml).toList()
            if (blocks.isNotEmpty()) {
                for (block in blocks) {
                    val chunk = block.groupValues[1]
                    val rawHref = hrefRegex.find(chunk)?.groupValues?.get(1)?.trim() ?: continue
                    val decodedHref = runCatching { URLDecoder.decode(rawHref, "UTF-8") }.getOrDefault(rawHref)
                    val fullUrl = if (rawHref.startsWith("http")) rawHref else "${baseUrl.protocol}://${baseUrl.authority}$rawHref"
                    val entryPathNorm = runCatching { URL(fullUrl).path.trimEnd('/') }.getOrDefault(decodedHref.trimEnd('/'))
                    if (entryPathNorm == basePathNorm) continue
                    val isDir = collectionRegex.containsMatchIn(chunk) || decodedHref.endsWith("/")
                    val name = decodedHref.trimEnd('/').substringAfterLast('/')
                    if (name.isBlank() || name == "." || name == ".." || !seen.add("$isDir|$name")) continue
                    val size = if (isDir) 0L else (sizeRegex.find(chunk)?.groupValues?.get(1)?.toLongOrNull() ?: 0L)
                    results.add(
                        RemoteFileEntry(
                            name = name,
                            fullPath = fullUrl,
                            isDirectory = isDir,
                            sizeBytes = size,
                            downloadUrl = fullUrl
                        )
                    )
                }
            } else {
                for (match in hrefRegex.findAll(xml)) {
                    val href = runCatching { URLDecoder.decode(match.groupValues[1].trim(), "UTF-8") }.getOrDefault(match.groupValues[1].trim())
                    if (href.isBlank() || href == baseUrl.path || href.trimEnd('/') == basePathNorm) continue
                    val isDir = href.endsWith("/")
                    val name = href.trimEnd('/').substringAfterLast('/')
                    if (name.isBlank() || !seen.add("$isDir|$name")) continue
                    val fullUrl = if (href.startsWith("http")) href else "${baseUrl.protocol}://${baseUrl.authority}$href"
                    results.add(
                        RemoteFileEntry(
                            name = name,
                            fullPath = fullUrl,
                            isDirectory = isDir,
                            sizeBytes = 0L,
                            downloadUrl = fullUrl
                        )
                    )
                }
            }
            results.sortedWith(compareByDescending<RemoteFileEntry> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
        }
    }

    suspend fun uploadWebDavFile(
        targetDirUrl: String,
        localFile: File,
        username: String,
        password: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(localFile.exists() && localFile.isFile) { "File lokal tidak ditemukan" }
            val base = targetDirUrl.trimEnd('/')
            val encodedName = URLEncoder.encode(localFile.name, "UTF-8").replace("+", "%20")
            val putUrl = "$base/$encodedName"
            val conn = (URL(putUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                doOutput = true
                connectTimeout = 12_000
                readTimeout = 30_000
                setRequestProperty("Content-Type", FileFormatters.guessMimeType(localFile.name).let {
                    if (it == "*/*") "application/octet-stream" else it
                })
                if (username.isNotBlank()) {
                    val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $token")
                }
            }
            BufferedOutputStream(conn.outputStream).use { bos ->
                BufferedInputStream(FileInputStream(localFile)).use { bis ->
                    bis.copyTo(bos, 32768)
                }
                bos.flush()
            }
            val code = conn.responseCode
            if (code !in 200..299) error("Unggah WebDAV gagal (HTTP $code)")
            putUrl
        }
    }

    suspend fun createWebDavFolder(
        parentDirUrl: String,
        folderName: String,
        username: String,
        password: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = folderName.trim().replace('/', '_')
            require(clean.isNotBlank()) { "Nama folder tidak boleh kosong" }
            val encodedName = URLEncoder.encode(clean, "UTF-8").replace("+", "%20")
            val targetUrl = "${parentDirUrl.trimEnd('/')}/$encodedName/"
            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "MKCOL"
                connectTimeout = 10_000
                readTimeout = 10_000
                if (username.isNotBlank()) {
                    val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $token")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) error("Gagal membuat folder WebDAV (HTTP $code)")
            targetUrl
        }
    }

    suspend fun renameWebDavItem(
        sourceUrl: String,
        newName: String,
        isDirectory: Boolean,
        username: String,
        password: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = newName.trim().replace('/', '_')
            require(clean.isNotBlank()) { "Nama baru tidak boleh kosong" }
            val trimmedSrc = sourceUrl.trimEnd('/')
            val parent = trimmedSrc.substringBeforeLast('/')
            val encoded = URLEncoder.encode(clean, "UTF-8").replace("+", "%20")
            val destUrl = if (isDirectory) "$parent/$encoded/" else "$parent/$encoded"
            val conn = (URL(sourceUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "MOVE"
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("Destination", destUrl)
                setRequestProperty("Overwrite", "F")
                if (username.isNotBlank()) {
                    val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $token")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) error("Gagal mengganti nama WebDAV (HTTP $code)")
            destUrl
        }
    }

    suspend fun deleteWebDavItem(
        targetUrl: String,
        username: String,
        password: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = 10_000
                readTimeout = 15_000
                if (username.isNotBlank()) {
                    val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $token")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) error("Gagal menghapus WebDAV (HTTP $code)")
        }
    }

    suspend fun renameFtpItem(
        host: String,
        port: Int,
        username: String,
        password: String,
        remotePath: String,
        newName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = newName.trim().replace('/', '_')
            require(cleanName.isNotBlank()) { "Nama baru tidak boleh kosong" }
            val trimmed = remotePath.trimEnd('/')
            val parent = trimmed.substringBeforeLast('/', "")
            val newRemotePath = if (parent.isBlank()) "/$cleanName" else "$parent/$cleanName"
            openFtpSession(host, port, username, password).use { session ->
                val rnfr = sendFtpCmd(session.writer, session.reader, "RNFR $remotePath")
                if (ftpCode(rnfr) !in 300..399) error("FTP RNFR gagal: $rnfr")
                val rnto = sendFtpCmd(session.writer, session.reader, "RNTO $newRemotePath")
                if (ftpCode(rnto) !in 200..299) error("FTP RNTO gagal: $rnto")
                newRemotePath
            }
        }
    }

    suspend fun uploadHttpFileToDir(
        baseUrl: String,
        localFile: File,
        username: String = "",
        password: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(localFile.exists() && localFile.isFile) { "File lokal tidak ditemukan" }
            val root = URL(baseUrl)
            val origin = "${root.protocol}://${root.authority}"
            val encName = URLEncoder.encode(localFile.name, "UTF-8")
            val uploadEndpoint = "$origin/upload?name=$encName"
            val conn = (URL(uploadEndpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 12_000
                readTimeout = 30_000
                setRequestProperty("Content-Type", "application/octet-stream")
                setRequestProperty("User-Agent", "Xplor-Android/1.0")
                if (username.isNotBlank()) {
                    val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $token")
                }
            }
            BufferedOutputStream(conn.outputStream).use { bos ->
                BufferedInputStream(FileInputStream(localFile)).use { bis ->
                    bis.copyTo(bos, 32768)
                }
                bos.flush()
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                error("Server HTTP tidak mendukung unggah langsung (HTTP $code). Gunakan WebDAV/FTP atau Aplikasi Web.")
            }
            localFile.name
        }
    }

    suspend fun downloadHttpUrlToDir(
        urlStr: String,
        fileName: String,
        destDir: File,
        username: String = "",
        password: String = ""
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 25_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Xplor-Android/1.0")
                if (username.isNotBlank()) {
                    val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $token")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) error("Gagal mengunduh (HTTP $code)")
            if (!destDir.exists()) destDir.mkdirs()
            val target = File(destDir, fileName.replace('/', '_'))
            BufferedInputStream(conn.inputStream).use { bis ->
                BufferedOutputStream(FileOutputStream(target)).use { bos ->
                    bis.copyTo(bos, 32768)
                }
            }
            target
        }
    }

}
