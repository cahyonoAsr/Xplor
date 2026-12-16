package com.example.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class TailscaleProtocolMode(val label: String, val shortTag: String) {
    AUTO("Otomatis (Deteksi Pintar)", "Auto"),
    WEBDAV("WebDAV (Kelola File Penuh)", "WebDAV"),
    HTTP_DRIVE("HTTP Folder / Drive Index", "HTTP"),
    FTP("FTP over Tailscale", "FTP"),
    WEB_APP("Aplikasi Web Driver (Browser)", "Web App")
}

@Immutable
data class TailscaleTunnelStatus(
    val isVpnTransportActive: Boolean = false,
    val tailscaleIpv4: String? = null,
    val tailscaleIpv6: String? = null,
    val interfaceName: String? = null,
    val isTailscaleAppInstalled: Boolean = false,
    val checkedAtMs: Long = 0L
) {
    val isConnected: Boolean
        get() = tailscaleIpv4 != null || tailscaleIpv6 != null ||
            (isVpnTransportActive && interfaceName != null)
}

@Immutable
data class TailscaleDriveProfile(
    val id: String = UUID.randomUUID().toString().take(12),
    val name: String = "Driver Data Rumah",
    val hostOrUrl: String = "",
    val port: Int? = null,
    val protocol: TailscaleProtocolMode = TailscaleProtocolMode.AUTO,
    val basePath: String = "/",
    val username: String = "",
    val password: String = "",
    val webAppUrl: String = "",
    val showAsMemoryRoot: Boolean = true,
    val resolvedProtocol: String = "",
    val lastLatencyMs: Long? = null,
    val lastError: String? = null,
    val lastConnectedAtMs: Long = 0L
) {
    fun normalizedBaseHost(): String {
        val raw = hostOrUrl.trim()
        if (raw.isBlank()) return ""
        val noScheme = raw.removePrefix("http://")
            .removePrefix("https://")
            .removePrefix("ftp://")
            .removePrefix("smb://")
        return noScheme.substringBefore('/').substringBefore(':')
    }

    fun resolvedPortOrNull(): Int? {
        if (port != null && port in 1..65535) return port
        val raw = hostOrUrl.trim()
        val noScheme = raw.removePrefix("http://")
            .removePrefix("https://")
            .removePrefix("ftp://")
        val authority = noScheme.substringBefore('/')
        return authority.substringAfter(':', "").toIntOrNull()?.takeIf { it in 1..65535 }
    }

    fun displayEndpoint(): String {
        val host = normalizedBaseHost().ifBlank { hostOrUrl.trim() }
        val p = resolvedPortOrNull()
        return if (p != null && !host.contains(":")) "$host:$p" else host
    }

    fun resolveHttpRootUrl(): String {
        val raw = hostOrUrl.trim()
        if (raw.isBlank()) return ""
        val withScheme = when {
            raw.startsWith("http://", true) || raw.startsWith("https://", true) -> raw
            raw.startsWith("ftp://", true) -> "http://" + raw.removePrefix("ftp://")
            else -> {
                val p = resolvedPortOrNull()
                val scheme = if (p == 443 || p == 8443 || p == 5001 || p == 5006) "https" else "http"
                "$scheme://$raw"
            }
        }
        val parsed = runCatching { URL(withScheme) }.getOrNull() ?: return withScheme
        val targetPort = port?.takeIf { it in 1..65535 && parsed.port == -1 }
        val authority = if (targetPort != null) "${parsed.host}:$targetPort" else parsed.authority
        val cleanBase = basePath.trim().let {
            if (it.isBlank() || it == "/") parsed.path.ifBlank { "/" } else it
        }.let { if (it.startsWith("/")) it else "/$it" }
        return "${parsed.protocol}://$authority$cleanBase".trimEnd('/') + "/"
    }

    fun resolveWebAppLaunchUrl(): String {
        val explicit = webAppUrl.trim()
        if (explicit.isNotBlank()) {
            return if (explicit.startsWith("http://", true) || explicit.startsWith("https://", true)) {
                explicit
            } else {
                "http://$explicit"
            }
        }
        val raw = hostOrUrl.trim()
        if (raw.isBlank()) return ""
        val withScheme = when {
            raw.startsWith("http://", true) || raw.startsWith("https://", true) -> raw
            raw.startsWith("ftp://", true) -> "http://" + raw.removePrefix("ftp://")
            else -> {
                val p = resolvedPortOrNull()
                val scheme = if (p == 443 || p == 8443 || p == 5001) "https" else "http"
                val hostOnly = normalizedBaseHost()
                if (port != null && port in 1..65535 && !raw.contains(':')) {
                    "$scheme://$hostOnly:$port/"
                } else {
                    "$scheme://$raw"
                }
            }
        }
        return withScheme
    }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("hostOrUrl", hostOrUrl)
        if (port != null) put("port", port)
        put("protocol", protocol.name)
        put("basePath", basePath)
        put("username", username)
        put("password", AndroidKeystoreCrypto.encryptSecret(password))
        put("webAppUrl", webAppUrl)
        put("showAsMemoryRoot", showAsMemoryRoot)
        put("resolvedProtocol", resolvedProtocol)
        if (lastLatencyMs != null) put("lastLatencyMs", lastLatencyMs)
        if (lastError != null) put("lastError", lastError)
        put("lastConnectedAtMs", lastConnectedAtMs)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): TailscaleDriveProfile? {
            val id = obj.optString("id").ifBlank { return null }
            val hostOrUrl = obj.optString("hostOrUrl")
            val port = if (obj.has("port") && !obj.isNull("port")) obj.optInt("port").takeIf { it in 1..65535 } else null
            val proto = TailscaleProtocolMode.entries.firstOrNull { it.name == obj.optString("protocol") }
                ?: TailscaleProtocolMode.AUTO
            val rawPassword = obj.optString("password", "")
            val decryptedPassword = AndroidKeystoreCrypto.decryptSecret(rawPassword)
            return TailscaleDriveProfile(
                id = id,
                name = obj.optString("name", "Driver Data Rumah").ifBlank { "Driver Data Rumah" },
                hostOrUrl = hostOrUrl,
                port = port,
                protocol = proto,
                basePath = obj.optString("basePath", "/").ifBlank { "/" },
                username = obj.optString("username", ""),
                password = decryptedPassword,
                webAppUrl = obj.optString("webAppUrl", ""),
                showAsMemoryRoot = obj.optBoolean("showAsMemoryRoot", true),
                resolvedProtocol = obj.optString("resolvedProtocol", ""),
                lastLatencyMs = if (obj.has("lastLatencyMs") && !obj.isNull("lastLatencyMs")) obj.optLong("lastLatencyMs") else null,
                lastError = obj.optString("lastError", "").ifBlank { null },
                lastConnectedAtMs = obj.optLong("lastConnectedAtMs", 0L)
            )
        }
    }
}

@Immutable
data class TailscalePortService(
    val port: Int,
    val label: String,
    val suggestedMode: TailscaleProtocolMode,
    val suggestedUrl: String,
    val latencyMs: Long
)

@Immutable
data class TailscaleHostProbeResult(
    val host: String,
    val resolvedIp: String,
    val reachable: Boolean,
    val services: List<TailscalePortService>,
    val webPageTitle: String = "",
    val supportsWebDav: Boolean = false
)

@Immutable
data class TailscaleListingInfo(
    val entries: List<RemoteFileEntry>,
    val detectedMode: TailscaleProtocolMode,
    val isWebAppOnly: Boolean = false,
    val latencyMs: Long = 0L,
    val note: String = ""
)

object TailscaleDriveRepository {
    const val VIRTUAL_TAILSCALE_SETUP_ID = "virtual://tailscale_setup"
    const val TAILSCALE_PACKAGE_NAME = "com.tailscale.ipn"
    private const val STORAGE_FILE_NAME = "xplor_tailscale_drives_v1.json"

    private val lock = Any()
    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var initialized = false

    private val _profilesFlow = MutableStateFlow<List<TailscaleDriveProfile>>(emptyList())
    val profilesFlow: StateFlow<List<TailscaleDriveProfile>> = _profilesFlow.asStateFlow()

    private val _tunnelStatusFlow = MutableStateFlow(TailscaleTunnelStatus())
    val tunnelStatusFlow: StateFlow<TailscaleTunnelStatus> = _tunnelStatusFlow.asStateFlow()

    // Key: "profileId::remotePath" -> cached RemoteFileEntry list
    private val dirCache = ConcurrentHashMap<String, List<RemoteFileEntry>>()
    // Key: "profileId::remotePath" -> full entry metadata for parent lookup
    private val entryMetaCache = ConcurrentHashMap<String, RemoteFileEntry>()

    fun ensureInitialized(context: Context) {
        val appCtx = context.applicationContext
        appContext = appCtx
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            val file = File(appCtx.filesDir, STORAGE_FILE_NAME)
            var needsEncryptionMigration = false
            val loaded = if (file.exists()) {
                runCatching {
                    val arr = JSONArray(file.readText(Charsets.UTF_8))
                    buildList {
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val rawPwd = obj.optString("password", "")
                            if (rawPwd.isNotEmpty() && !AndroidKeystoreCrypto.isEncryptedValue(rawPwd)) {
                                needsEncryptionMigration = true
                            }
                            TailscaleDriveProfile.fromJsonObject(obj)?.let(::add)
                        }
                    }
                }.getOrDefault(emptyList())
            } else emptyList()
            _profilesFlow.value = loaded
            if (needsEncryptionMigration) {
                persistLocked(appCtx, loaded)
            }
            initialized = true
        }
        refreshTunnelStatus(appCtx)
    }

    fun refreshTunnelStatus(context: Context): TailscaleTunnelStatus {
        val status = TailscaleDriveEngine.detectTunnelStatus(context)
        _tunnelStatusFlow.value = status
        return status
    }

    fun getProfiles(): List<TailscaleDriveProfile> = _profilesFlow.value

    fun getProfileById(profileId: String): TailscaleDriveProfile? =
        _profilesFlow.value.firstOrNull { it.id == profileId }

    fun saveProfile(context: Context, profile: TailscaleDriveProfile): TailscaleDriveProfile {
        ensureInitialized(context)
        val clean = profile.copy(
            name = profile.name.trim().ifBlank { profile.displayEndpoint().ifBlank { "Driver Data Rumah" } },
            hostOrUrl = profile.hostOrUrl.trim(),
            basePath = profile.basePath.trim().ifBlank { "/" }.let { if (it.startsWith("/")) it else "/$it" },
            webAppUrl = profile.webAppUrl.trim()
        )
        synchronized(lock) {
            val current = _profilesFlow.value.toMutableList()
            val idx = current.indexOfFirst { it.id == clean.id }
            if (idx >= 0) current[idx] = clean else current.add(0, clean)
            _profilesFlow.value = current
            persistLocked(context.applicationContext, current)
        }
        invalidateProfileCache(clean.id)
        return clean
    }

    fun updateProfileRuntimeStatus(
        context: Context,
        profileId: String,
        resolvedProtocol: String? = null,
        latencyMs: Long? = null,
        errorMsg: String? = null
    ) {
        ensureInitialized(context)
        synchronized(lock) {
            val current = _profilesFlow.value.toMutableList()
            val idx = current.indexOfFirst { it.id == profileId }
            if (idx < 0) return
            val existing = current[idx]
            current[idx] = existing.copy(
                resolvedProtocol = resolvedProtocol ?: existing.resolvedProtocol,
                lastLatencyMs = latencyMs ?: existing.lastLatencyMs,
                lastError = errorMsg,
                lastConnectedAtMs = if (errorMsg == null) System.currentTimeMillis() else existing.lastConnectedAtMs
            )
            _profilesFlow.value = current
            persistLocked(context.applicationContext, current)
        }
    }

    fun deleteProfile(context: Context, profileId: String) {
        ensureInitialized(context)
        synchronized(lock) {
            val next = _profilesFlow.value.filterNot { it.id == profileId }
            _profilesFlow.value = next
            persistLocked(context.applicationContext, next)
        }
        invalidateProfileCache(profileId)
    }

    private fun persistLocked(context: Context, list: List<TailscaleDriveProfile>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJsonObject()) }
            val file = File(context.filesDir, STORAGE_FILE_NAME)
            val tmp = File(context.filesDir, "$STORAGE_FILE_NAME.tmp")
            tmp.writeText(arr.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun buildVirtualPath(profileId: String, remotePath: String): String {
        val cleanRemote = remotePath.trim().ifBlank { "/" }
        return "tailscale://$profileId::$cleanRemote"
    }

    fun buildWebAppActionPath(profileId: String): String = "tailscale_webapp://$profileId"

    fun parseVirtualPath(path: String): Pair<String, String>? {
        if (!path.startsWith("tailscale://")) return null
        val rest = path.removePrefix("tailscale://")
        val sep = rest.indexOf("::")
        if (sep <= 0) return rest to "/"
        val profileId = rest.substring(0, sep)
        val remote = rest.substring(sep + 2).ifBlank { "/" }
        return profileId to remote
    }

    fun cacheListing(profileId: String, remotePath: String, entries: List<RemoteFileEntry>) {
        val key = buildVirtualPath(profileId, remotePath)
        dirCache[key] = entries
        entries.forEach { entry ->
            entryMetaCache[buildVirtualPath(profileId, entry.fullPath)] = entry
        }
    }

    fun peekCachedListing(profileId: String, remotePath: String): List<RemoteFileEntry>? =
        dirCache[buildVirtualPath(profileId, remotePath)]

    fun peekEntryMeta(virtualPath: String): RemoteFileEntry? = entryMetaCache[virtualPath]

    fun invalidateProfileCache(profileId: String) {
        val prefix = "tailscale://$profileId::"
        dirCache.keys.filter { it.startsWith(prefix) }.forEach { dirCache.remove(it) }
        entryMetaCache.keys.filter { it.startsWith(prefix) }.forEach { entryMetaCache.remove(it) }
    }

    fun invalidateDirCache(profileId: String, remotePath: String) {
        dirCache.remove(buildVirtualPath(profileId, remotePath))
    }

    fun invalidateAllCaches() {
        dirCache.clear()
        entryMetaCache.clear()
    }
}

object TailscaleDriveEngine {

    private val commonTailscalePorts = listOf(
        80 to "HTTP / Web Driver",
        443 to "HTTPS / Tailscale Serve",
        8080 to "HTTP Drive / FileBrowser (:8080)",
        8088 to "Xplor WiFi / File Server (:8088)",
        8443 to "HTTPS Drive (:8443)",
        5000 to "Synology / Web App (:5000)",
        5001 to "Synology HTTPS (:5001)",
        5005 to "WebDAV (:5005)",
        5006 to "WebDAV HTTPS (:5006)",
        5244 to "AList / OpenList Drive (:5244)",
        3000 to "Web App / Node (:3000)",
        8000 to "HTTP Server / App (:8000)",
        8096 to "Media / Drive (:8096)",
        2283 to "Immich / Photo Drive (:2283)",
        9000 to "Dashboard / MinIO (:9000)",
        21 to "FTP Server (:21)",
        2121 to "FTP Alt (:2121)",
        22 to "SSH / SFTP (:22)",
        445 to "SMB / Windows Share (:445)"
    )

    fun isTailscaleIpv4(ip: String): Boolean {
        val parts = ip.split(".")
        if (parts.size != 4) return false
        val first = parts[0].toIntOrNull() ?: return false
        val second = parts[1].toIntOrNull() ?: return false
        // Tailscale uses CGNAT range 100.64.0.0/10 (100.64.0.0 - 100.127.255.255)
        return first == 100 && second in 64..127
    }

    fun detectTunnelStatus(context: Context): TailscaleTunnelStatus {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val isVpnActive = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && cm != null) {
                cm.allNetworks.any { network ->
                    cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                }
            } else {
                false
            }
        }.getOrDefault(false)

        var tsIpv4: String? = null
        var tsIpv6: String? = null
        var tsIface: String? = null

        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (nif in interfaces) {
                if (!runCatching { nif.isUp && !nif.isLoopback }.getOrDefault(false)) continue
                val nName = nif.name.orEmpty()
                val looksLikeVpn = nName.startsWith("tun", true) ||
                    nName.startsWith("tailscale", true) ||
                    nName.startsWith("wg", true)
                for (addr in nif.inetAddresses.toList()) {
                    when (addr) {
                        is Inet4Address -> {
                            val ip = addr.hostAddress ?: continue
                            if (isTailscaleIpv4(ip)) {
                                tsIpv4 = ip
                                tsIface = nName
                            } else if (looksLikeVpn && tsIface == null) {
                                tsIface = nName
                            }
                        }
                        is Inet6Address -> {
                            val ip6 = addr.hostAddress?.substringBefore('%') ?: continue
                            if (ip6.startsWith("fd7a:115c:a1e0", ignoreCase = true)) {
                                tsIpv6 = ip6
                                if (tsIface == null) tsIface = nName
                            }
                        }
                    }
                }
            }
        }

        val appInstalled = isTailscaleAppInstalled(context)
        return TailscaleTunnelStatus(
            isVpnTransportActive = isVpnActive,
            tailscaleIpv4 = tsIpv4,
            tailscaleIpv6 = tsIpv6,
            interfaceName = tsIface,
            isTailscaleAppInstalled = appInstalled,
            checkedAtMs = System.currentTimeMillis()
        )
    }

    fun isTailscaleAppInstalled(context: Context): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    TailscaleDriveRepository.TAILSCALE_PACKAGE_NAME,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(TailscaleDriveRepository.TAILSCALE_PACKAGE_NAME, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun launchTailscaleApp(context: Context): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(TailscaleDriveRepository.TAILSCALE_PACKAGE_NAME)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                context.startActivity(launchIntent)
                true
            }.getOrDefault(false)
        }
        val playIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=${TailscaleDriveRepository.TAILSCALE_PACKAGE_NAME}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(playIntent)
            true
        }.getOrDefault(false)
    }

    suspend fun probeHost(
        hostInput: String,
        explicitPort: Int? = null,
        username: String = "",
        password: String = ""
    ): Result<TailscaleHostProbeResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleaned = hostInput.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .removePrefix("ftp://")
                .substringBefore('/')
            require(cleaned.isNotBlank()) { "Masukkan IP Tailscale (100.x.y.z) atau hostname MagicDNS (.ts.net)" }
            val hostPart = cleaned.substringBefore(':')
            val inlinePort = cleaned.substringAfter(':', "").toIntOrNull()?.takeIf { it in 1..65535 }
            val customPort = explicitPort?.takeIf { it in 1..65535 } ?: inlinePort

            val resolvedIp = runCatching { InetAddress.getByName(hostPart).hostAddress }
                .getOrNull() ?: hostPart

            val portsToScan = buildList {
                if (customPort != null && commonTailscalePorts.none { it.first == customPort }) {
                    add(customPort to "Port Khusus (:$customPort)")
                }
                addAll(commonTailscalePorts)
            }

            val services = coroutineScope {
                portsToScan.map { (p, label) ->
                    async(Dispatchers.IO) {
                        val t0 = System.currentTimeMillis()
                        val open = runCatching {
                            Socket().use { s ->
                                s.connect(InetSocketAddress(resolvedIp, p), 950)
                                true
                            }
                        }.getOrDefault(false)
                        if (!open) return@async null
                        val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                        val scheme = if (p == 443 || p == 8443 || p == 5001 || p == 5006) "https" else "http"
                        val mode = when (p) {
                            21, 2121 -> TailscaleProtocolMode.FTP
                            5005, 5006 -> TailscaleProtocolMode.WEBDAV
                            8088 -> TailscaleProtocolMode.HTTP_DRIVE
                            else -> TailscaleProtocolMode.AUTO
                        }
                        val url = when (mode) {
                            TailscaleProtocolMode.FTP -> "ftp://$hostPart:$p"
                            else -> "$scheme://$hostPart:$p/"
                        }
                        TailscalePortService(
                            port = p,
                            label = label,
                            suggestedMode = mode,
                            suggestedUrl = url,
                            latencyMs = elapsed
                        )
                    }
                }.awaitAll().filterNotNull()
            }

            // Inspect primary HTTP/HTTPS port for WebDAV support & page title
            var webTitle = ""
            var supportsWebDav = false
            val webService = services.firstOrNull {
                it.port == (customPort ?: -1) && it.suggestedMode != TailscaleProtocolMode.FTP
            } ?: services.firstOrNull { it.suggestedMode != TailscaleProtocolMode.FTP }

            if (webService != null) {
                supportsWebDav = checkWebDavSupport(webService.suggestedUrl, username, password)
                webTitle = fetchHttpPageTitle(webService.suggestedUrl, username, password)
            }

            TailscaleHostProbeResult(
                host = hostPart,
                resolvedIp = resolvedIp,
                reachable = services.isNotEmpty(),
                services = services,
                webPageTitle = webTitle,
                supportsWebDav = supportsWebDav
            )
        }
    }

    private fun checkWebDavSupport(urlStr: String, username: String, password: String): Boolean {
        return runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "OPTIONS"
                connectTimeout = 2000
                readTimeout = 2500
                if (username.isNotBlank()) {
                    val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $token")
                }
            }
            val code = conn.responseCode
            val davHeader = conn.getHeaderField("DAV").orEmpty()
            val allowHeader = conn.getHeaderField("Allow").orEmpty()
            (code in 200..299 || code == 401) &&
                (davHeader.isNotBlank() || allowHeader.contains("PROPFIND", ignoreCase = true))
        }.getOrDefault(false)
    }

    private fun fetchHttpPageTitle(urlStr: String, username: String, password: String): String {
        return runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2500
                readTimeout = 3000
                instanceFollowRedirects = true
                if (username.isNotBlank()) {
                    val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $token")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) return@runCatching ""
            val snippet = conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buf = CharArray(8192)
                val n = reader.read(buf)
                if (n > 0) String(buf, 0, n) else ""
            }
            Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(snippet)
                ?.groupValues
                ?.get(1)
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.take(70)
                .orEmpty()
        }.getOrDefault("")
    }

    suspend fun listDirectory(
        profile: TailscaleDriveProfile,
        remotePath: String = "/",
        forceRefresh: Boolean = false
    ): Result<TailscaleListingInfo> = withContext(Dispatchers.IO) {
        val cleanRemote = remotePath.trim().ifBlank { "/" }
        if (!forceRefresh) {
            TailscaleDriveRepository.peekCachedListing(profile.id, cleanRemote)?.let { cached ->
                val cachedMode = TailscaleProtocolMode.entries.firstOrNull {
                    it.name == profile.resolvedProtocol
                } ?: profile.protocol
                return@withContext Result.success(
                    TailscaleListingInfo(
                        entries = cached,
                        detectedMode = cachedMode,
                        latencyMs = profile.lastLatencyMs ?: 0L
                    )
                )
            }
        }

        val startMs = System.currentTimeMillis()
        val result = runCatching {
            when (profile.protocol) {
                TailscaleProtocolMode.WEB_APP -> {
                    TailscaleListingInfo(
                        entries = emptyList(),
                        detectedMode = TailscaleProtocolMode.WEB_APP,
                        isWebAppOnly = true,
                        latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
                        note = "Mode Aplikasi Web Driver"
                    )
                }

                TailscaleProtocolMode.FTP -> {
                    val ftpHost = profile.normalizedBaseHost()
                    val ftpPort = profile.resolvedPortOrNull() ?: 21
                    val ftpPath = resolveFtpTargetPath(profile.basePath, cleanRemote)
                    val entries = NetworkAndCloudEngine.listFtpDirectory(
                        host = ftpHost,
                        port = ftpPort,
                        username = profile.username,
                        password = profile.password,
                        remoteDir = ftpPath
                    ).getOrThrow()
                    TailscaleListingInfo(
                        entries = entries,
                        detectedMode = TailscaleProtocolMode.FTP,
                        latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    )
                }

                TailscaleProtocolMode.WEBDAV -> {
                    val targetUrl = resolveHttpTargetUrl(profile, cleanRemote)
                    val entries = NetworkAndCloudEngine.listWebDavDirectoryDetailed(
                        urlStr = targetUrl,
                        username = profile.username,
                        password = profile.password
                    ).getOrThrow()
                    TailscaleListingInfo(
                        entries = entries,
                        detectedMode = TailscaleProtocolMode.WEBDAV,
                        latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    )
                }

                TailscaleProtocolMode.HTTP_DRIVE -> {
                    val targetUrl = resolveHttpTargetUrl(profile, cleanRemote)
                    val entries = listHttpWithBasicAuth(
                        urlStr = targetUrl,
                        username = profile.username,
                        password = profile.password
                    ).getOrThrow()
                    TailscaleListingInfo(
                        entries = entries,
                        detectedMode = TailscaleProtocolMode.HTTP_DRIVE,
                        latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    )
                }

                TailscaleProtocolMode.AUTO -> {
                    val rawLower = profile.hostOrUrl.trim().lowercase(Locale.ROOT)
                    val explicitPort = profile.resolvedPortOrNull()
                    val looksLikeFtp = rawLower.startsWith("ftp://") || explicitPort == 21 || explicitPort == 2121
                    if (looksLikeFtp) {
                        val ftpHost = profile.normalizedBaseHost()
                        val ftpPort = explicitPort ?: 21
                        val ftpPath = resolveFtpTargetPath(profile.basePath, cleanRemote)
                        val entries = NetworkAndCloudEngine.listFtpDirectory(
                            host = ftpHost,
                            port = ftpPort,
                            username = profile.username,
                            password = profile.password,
                            remoteDir = ftpPath
                        ).getOrThrow()
                        return@runCatching TailscaleListingInfo(
                            entries = entries,
                            detectedMode = TailscaleProtocolMode.FTP,
                            latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                        )
                    }

                    // 1. Try WebDAV PROPFIND first (full CRUD drive management)
                    val targetUrl = resolveHttpTargetUrl(profile, cleanRemote)
                    val webDavAttempt = NetworkAndCloudEngine.listWebDavDirectoryDetailed(
                        urlStr = targetUrl,
                        username = profile.username,
                        password = profile.password
                    )
                    if (webDavAttempt.isSuccess) {
                        return@runCatching TailscaleListingInfo(
                            entries = webDavAttempt.getOrDefault(emptyList()),
                            detectedMode = TailscaleProtocolMode.WEBDAV,
                            latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                        )
                    }

                    // 2. Try HTTP directory listing (Apache/Nginx/Python/Xplor WiFi Share)
                    val httpAttempt = listHttpWithBasicAuth(
                        urlStr = targetUrl,
                        username = profile.username,
                        password = profile.password
                    )
                    if (httpAttempt.isSuccess) {
                        val links = httpAttempt.getOrDefault(emptyList())
                        if (links.isNotEmpty()) {
                            return@runCatching TailscaleListingInfo(
                                entries = links,
                                detectedMode = TailscaleProtocolMode.HTTP_DRIVE,
                                latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            )
                        }
                        // HTTP 200 OK but SPA / custom web driver app without <a href> directory index
                        return@runCatching TailscaleListingInfo(
                            entries = emptyList(),
                            detectedMode = TailscaleProtocolMode.WEB_APP,
                            isWebAppOnly = true,
                            latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
                            note = "Terhubung sebagai Aplikasi Web Driver"
                        )
                    }

                    // 3. Fallback: test if host responds on FTP port 21
                    val ftpHost = profile.normalizedBaseHost()
                    val ftpFallback = NetworkAndCloudEngine.listFtpDirectory(
                        host = ftpHost,
                        port = explicitPort ?: 21,
                        username = profile.username,
                        password = profile.password,
                        remoteDir = resolveFtpTargetPath(profile.basePath, cleanRemote)
                    )
                    if (ftpFallback.isSuccess) {
                        return@runCatching TailscaleListingInfo(
                            entries = ftpFallback.getOrDefault(emptyList()),
                            detectedMode = TailscaleProtocolMode.FTP,
                            latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                        )
                    }

                    throw httpAttempt.exceptionOrNull()
                        ?: webDavAttempt.exceptionOrNull()
                        ?: IllegalStateException("Tidak dapat menjangkau server Tailscale di ${profile.displayEndpoint()}")
                }
            }
        }

        result.onSuccess { info ->
            TailscaleDriveRepository.cacheListing(profile.id, cleanRemote, info.entries)
        }
        result
    }

    private fun resolveFtpTargetPath(basePath: String, remotePath: String): String {
        val cleanRemote = remotePath.trim()
        if (cleanRemote.isBlank() || cleanRemote == "/") {
            return basePath.trim().ifBlank { "/" }
        }
        return if (cleanRemote.startsWith("/")) cleanRemote else "/$cleanRemote"
    }

    fun resolveHttpTargetUrl(profile: TailscaleDriveProfile, remotePath: String): String {
        val cleanRemote = remotePath.trim()
        if (cleanRemote.startsWith("http://", true) || cleanRemote.startsWith("https://", true)) {
            return cleanRemote
        }
        val root = profile.resolveHttpRootUrl()
        if (cleanRemote.isBlank() || cleanRemote == "/") return root
        val suffix = cleanRemote.trimStart('/')
        return if (root.endsWith("/")) "$root$suffix" else "$root/$suffix"
    }

    private suspend fun listHttpWithBasicAuth(
        urlStr: String,
        username: String,
        password: String
    ): Result<List<RemoteFileEntry>> = withContext(Dispatchers.IO) {
        if (username.isBlank()) {
            return@withContext NetworkAndCloudEngine.listHttpDirectory(urlStr)
        }
        runCatching {
            val normalized = urlStr.trim().let {
                if (it.startsWith("http://") || it.startsWith("https://")) it else "http://$it"
            }
            val baseUrl = URL(normalized)
            val conn = (baseUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 9000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Xplor-Android/1.0")
                val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                setRequestProperty("Authorization", "Basic $token")
            }
            val code = conn.responseCode
            if (code !in 200..299) error("Server HTTP merespons HTTP $code")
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
                    isXplorDownload -> java.net.URLDecoder.decode(rawHref.substringAfter("f=").substringBefore("&"), "UTF-8").substringAfterLast('/')
                    isXplorDir -> java.net.URLDecoder.decode(rawHref.substringAfter("dir=").substringBefore("&"), "UTF-8").substringAfterLast('/')
                    rawLabel.isNotBlank() && rawLabel.length <= 120 -> rawLabel.removePrefix("📁").removePrefix("📄").trim().trimEnd('/')
                    else -> java.net.URLDecoder.decode(rawHref.trimEnd('/').substringAfterLast('/'), "UTF-8")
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

    private fun effectiveProtocol(profile: TailscaleDriveProfile): TailscaleProtocolMode {
        if (profile.protocol != TailscaleProtocolMode.AUTO) return profile.protocol
        return TailscaleProtocolMode.entries.firstOrNull { it.name == profile.resolvedProtocol }
            ?: if (profile.hostOrUrl.trim().startsWith("ftp://", true) || profile.resolvedPortOrNull() in listOf(21, 2121)) {
                TailscaleProtocolMode.FTP
            } else {
                TailscaleProtocolMode.WEBDAV
            }
    }

    suspend fun downloadRemoteFileToDir(
        profile: TailscaleDriveProfile,
        remotePath: String,
        fileName: String,
        destDir: File
    ): Result<File> = withContext(Dispatchers.IO) {
        val proto = effectiveProtocol(profile)
        if (proto == TailscaleProtocolMode.FTP) {
            NetworkAndCloudEngine.downloadFtpFile(
                host = profile.normalizedBaseHost(),
                port = profile.resolvedPortOrNull() ?: 21,
                username = profile.username,
                password = profile.password,
                remotePath = remotePath,
                destDir = destDir
            )
        } else {
            val url = resolveHttpTargetUrl(profile, remotePath)
            NetworkAndCloudEngine.downloadHttpUrlToDir(
                urlStr = url,
                fileName = fileName,
                destDir = destDir,
                username = profile.username,
                password = profile.password
            )
        }
    }

    suspend fun stageFileForViewing(
        context: Context,
        profile: TailscaleDriveProfile,
        remotePath: String,
        fileName: String
    ): Result<File> {
        val cacheRoot = File(context.cacheDir, "tailscale_cache/${profile.id}")
        if (!cacheRoot.exists()) cacheRoot.mkdirs()
        return downloadRemoteFileToDir(
            profile = profile,
            remotePath = remotePath,
            fileName = fileName,
            destDir = cacheRoot
        )
    }

    suspend fun uploadLocalFile(
        profile: TailscaleDriveProfile,
        remoteDirPath: String,
        localFile: File
    ): Result<String> = withContext(Dispatchers.IO) {
        val res = when (effectiveProtocol(profile)) {
            TailscaleProtocolMode.FTP -> {
                NetworkAndCloudEngine.uploadFtpFile(
                    host = profile.normalizedBaseHost(),
                    port = profile.resolvedPortOrNull() ?: 21,
                    username = profile.username,
                    password = profile.password,
                    remoteDir = resolveFtpTargetPath(profile.basePath, remoteDirPath),
                    localFile = localFile
                )
            }
            TailscaleProtocolMode.WEBDAV -> {
                NetworkAndCloudEngine.uploadWebDavFile(
                    targetDirUrl = resolveHttpTargetUrl(profile, remoteDirPath),
                    localFile = localFile,
                    username = profile.username,
                    password = profile.password
                )
            }
            else -> {
                val targetUrl = resolveHttpTargetUrl(profile, remoteDirPath)
                val davTry = NetworkAndCloudEngine.uploadWebDavFile(
                    targetDirUrl = targetUrl,
                    localFile = localFile,
                    username = profile.username,
                    password = profile.password
                )
                if (davTry.isSuccess) davTry
                else NetworkAndCloudEngine.uploadHttpFileToDir(
                    baseUrl = targetUrl,
                    localFile = localFile,
                    username = profile.username,
                    password = profile.password
                )
            }
        }
        if (res.isSuccess) {
            TailscaleDriveRepository.invalidateDirCache(profile.id, remoteDirPath)
        }
        res
    }

    suspend fun createFolder(
        profile: TailscaleDriveProfile,
        parentRemotePath: String,
        folderName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val res = when (effectiveProtocol(profile)) {
            TailscaleProtocolMode.FTP -> {
                NetworkAndCloudEngine.createFtpDirectory(
                    host = profile.normalizedBaseHost(),
                    port = profile.resolvedPortOrNull() ?: 21,
                    username = profile.username,
                    password = profile.password,
                    remoteDir = resolveFtpTargetPath(profile.basePath, parentRemotePath),
                    newFolderName = folderName
                )
            }
            TailscaleProtocolMode.WEBDAV, TailscaleProtocolMode.AUTO -> {
                NetworkAndCloudEngine.createWebDavFolder(
                    parentDirUrl = resolveHttpTargetUrl(profile, parentRemotePath),
                    folderName = folderName,
                    username = profile.username,
                    password = profile.password
                )
            }
            else -> Result.failure(
                IllegalStateException("Membuat folder langsung membutuhkan protokol WebDAV atau FTP pada server Tailscale")
            )
        }
        if (res.isSuccess) {
            TailscaleDriveRepository.invalidateDirCache(profile.id, parentRemotePath)
        }
        res
    }

    suspend fun renameItem(
        profile: TailscaleDriveProfile,
        remotePath: String,
        newName: String,
        isDirectory: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val res = when (effectiveProtocol(profile)) {
            TailscaleProtocolMode.FTP -> {
                NetworkAndCloudEngine.renameFtpItem(
                    host = profile.normalizedBaseHost(),
                    port = profile.resolvedPortOrNull() ?: 21,
                    username = profile.username,
                    password = profile.password,
                    remotePath = remotePath,
                    newName = newName
                )
            }
            TailscaleProtocolMode.WEBDAV, TailscaleProtocolMode.AUTO -> {
                NetworkAndCloudEngine.renameWebDavItem(
                    sourceUrl = resolveHttpTargetUrl(profile, remotePath),
                    newName = newName,
                    isDirectory = isDirectory,
                    username = profile.username,
                    password = profile.password
                )
            }
            else -> Result.failure(
                IllegalStateException("Ganti nama langsung membutuhkan protokol WebDAV atau FTP")
            )
        }
        if (res.isSuccess) {
            TailscaleDriveRepository.invalidateProfileCache(profile.id)
        }
        res
    }

    suspend fun deleteItem(
        profile: TailscaleDriveProfile,
        remotePath: String,
        isDirectory: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val res = when (effectiveProtocol(profile)) {
            TailscaleProtocolMode.FTP -> {
                NetworkAndCloudEngine.deleteFtpItem(
                    host = profile.normalizedBaseHost(),
                    port = profile.resolvedPortOrNull() ?: 21,
                    username = profile.username,
                    password = profile.password,
                    remotePath = remotePath,
                    isDirectory = isDirectory
                )
            }
            TailscaleProtocolMode.WEBDAV, TailscaleProtocolMode.AUTO -> {
                NetworkAndCloudEngine.deleteWebDavItem(
                    targetUrl = resolveHttpTargetUrl(profile, remotePath),
                    username = profile.username,
                    password = profile.password
                )
            }
            else -> Result.failure(
                IllegalStateException("Hapus item langsung membutuhkan protokol WebDAV atau FTP")
            )
        }
        if (res.isSuccess) {
            TailscaleDriveRepository.invalidateProfileCache(profile.id)
        }
        res
    }
}
