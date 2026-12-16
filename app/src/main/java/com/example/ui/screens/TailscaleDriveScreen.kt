package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.MimeTypeMap
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.TailscaleDriveEngine
import com.example.data.TailscaleDriveProfile
import com.example.data.TailscaleDriveRepository
import com.example.data.TailscaleHostProbeResult
import com.example.data.TailscaleProtocolMode
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TailscaleManagerScreen(
    editProfileId: String? = null,
    activeLocalDir: File,
    onOpenInExplorer: (String) -> Unit,
    onOpenWebApp: (String, String?) -> Unit,
    onShowMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Driver Tailscale Rumah", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Terpasang di memori Explorer • Folder aktif: ${activeLocalDir.name}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("tailscale_mgr_back_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val st = TailscaleDriveRepository.refreshTunnelStatus(context)
                            onShowMessage(
                                if (st.isConnected) "Jalur Tailscale aktif (${st.tailscaleIpv4 ?: st.interfaceName ?: "VPN"})"
                                else "VPN Tailscale belum aktif"
                            )
                        },
                        modifier = Modifier.testTag("tailscale_mgr_refresh_tunnel")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Periksa jalur Tailscale")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            TailscaleDriveTabContent(
                initialEditProfileId = editProfileId,
                onOpenInExplorer = onOpenInExplorer,
                onOpenWebApp = onOpenWebApp,
                onShowMessage = onShowMessage
            )
        }
    }
}

@Composable
fun TailscaleDriveTabContent(
    initialEditProfileId: String? = null,
    onOpenInExplorer: (String) -> Unit,
    onOpenWebApp: (String, String?) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profiles by TailscaleDriveRepository.profilesFlow.collectAsStateWithLifecycle()
    val tunnelStatus by TailscaleDriveRepository.tunnelStatusFlow.collectAsStateWithLifecycle()

    var editingId by remember { mutableStateOf<String?>(initialEditProfileId) }
    var name by remember { mutableStateOf("Driver Data Rumah") }
    var hostOrUrl by remember { mutableStateOf("") }
    var portInput by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(TailscaleProtocolMode.AUTO) }
    var basePath by remember { mutableStateOf("/") }
    var webAppUrl by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showAsMemoryRoot by remember { mutableStateOf(true) }

    var probing by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<TailscaleHostProbeResult?>(null) }

    fun loadProfileIntoForm(profile: TailscaleDriveProfile) {
        editingId = profile.id
        name = profile.name
        hostOrUrl = profile.hostOrUrl
        portInput = profile.port?.toString().orEmpty()
        protocol = profile.protocol
        basePath = profile.basePath
        webAppUrl = profile.webAppUrl
        username = profile.username
        password = profile.password
        showAsMemoryRoot = profile.showAsMemoryRoot
        probeResult = null
    }

    fun clearForm() {
        editingId = null
        name = "Driver Data Rumah"
        hostOrUrl = ""
        portInput = ""
        protocol = TailscaleProtocolMode.AUTO
        basePath = "/"
        webAppUrl = ""
        username = ""
        password = ""
        showAsMemoryRoot = true
        probeResult = null
    }

    fun saveCurrentProfile(): TailscaleDriveProfile? {
        val rawHost = hostOrUrl.trim()
        if (rawHost.isBlank()) {
            onShowMessage("Isi IP Tailscale (100.x.y.z), domain MagicDNS (.ts.net), atau URL aplikasi rumah")
            return null
        }
        val parsedPort = portInput.trim().toIntOrNull()?.takeIf { it in 1..65535 }
        val existing = editingId?.let { id -> profiles.firstOrNull { it.id == id } }
        val toSave = TailscaleDriveProfile(
            id = existing?.id ?: UUID.randomUUID().toString().take(12),
            name = name.trim().ifBlank { "Driver Data Rumah" },
            hostOrUrl = rawHost,
            port = parsedPort,
            protocol = protocol,
            basePath = basePath.trim().ifBlank { "/" },
            username = username.trim(),
            password = password,
            webAppUrl = webAppUrl.trim(),
            showAsMemoryRoot = showAsMemoryRoot,
            resolvedProtocol = existing?.resolvedProtocol.orEmpty(),
            lastLatencyMs = existing?.lastLatencyMs
        )
        val saved = TailscaleDriveRepository.saveProfile(context, toSave)
        editingId = saved.id
        return saved
    }

    LaunchedEffect(Unit) {
        TailscaleDriveRepository.ensureInitialized(context)
        TailscaleDriveRepository.refreshTunnelStatus(context)
    }

    LaunchedEffect(initialEditProfileId, profiles) {
        if (!initialEditProfileId.isNullOrBlank()) {
            profiles.firstOrNull { it.id == initialEditProfileId }?.let { loadProfileIntoForm(it) }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            val connected = tunnelStatus.isConnected
            val cardColor = if (connected) Color(0xFF00796B).copy(alpha = 0.10f)
            else MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
            Card(
                colors = CardDefaults.cardColors(containerColor = cardColor),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(
                            imageVector = if (connected) Icons.Filled.CheckCircle else Icons.Filled.VpnLock,
                            contentDescription = null,
                            tint = if (connected) Color(0xFF00796B) else MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (connected) "Jalur VPN Tailscale Aktif" else "Jalur VPN Tailscale Belum Terdeteksi",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            val detail = buildString {
                                tunnelStatus.tailscaleIpv4?.let { append("IP Tailscale: $it") }
                                if (tunnelStatus.tailscaleIpv4 == null && tunnelStatus.tailscaleIpv6 != null) {
                                    append("IPv6: ${tunnelStatus.tailscaleIpv6}")
                                }
                                tunnelStatus.interfaceName?.let { iface ->
                                    if (isNotEmpty()) append(" • ")
                                    append("iface $iface")
                                }
                                if (isEmpty()) {
                                    append(
                                        if (tunnelStatus.isTailscaleAppInstalled) "Aplikasi Tailscale terpasang — aktifkan VPN sebelum membuka server rumah"
                                        else "Pastikan Tailscale aktif di HP dan perangkat rumah Anda"
                                    )
                                }
                            }
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = {
                                val opened = TailscaleDriveEngine.launchTailscaleApp(context)
                                if (!opened) {
                                    onShowMessage("Tidak dapat membuka aplikasi Tailscale")
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.VpnLock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (tunnelStatus.isTailscaleAppInstalled) "Buka Tailscale" else "Pasang Tailscale", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                val refreshed = TailscaleDriveRepository.refreshTunnelStatus(context)
                                onShowMessage(
                                    if (refreshed.isConnected) "Terhubung ke Tailscale (${refreshed.tailscaleIpv4 ?: "VPN"})"
                                    else "VPN Tailscale masih tidak aktif"
                                )
                            }
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Cek")
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (editingId != null) "Edit Koneksi Driver Tailscale" else "Tambah Driver Data Rumah (Tailscale)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (editingId != null) {
                            TextButton(onClick = ::clearForm) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Baru")
                            }
                        }
                    }

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Nama Memori / Driver Rumah") },
                        placeholder = { Text("Driver Data Rumah") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("ts_name_input")
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = hostOrUrl,
                            onValueChange = { hostOrUrl = it },
                            label = { Text("IP Tailscale / MagicDNS / URL") },
                            placeholder = { Text("100.x.y.z:8080 / pc.ts.net") },
                            singleLine = true,
                            modifier = Modifier.weight(1.7f).testTag("ts_host_input")
                        )
                        OutlinedTextField(
                            value = portInput,
                            onValueChange = { portInput = it.filter { ch -> ch.isDigit() }.take(5) },
                            label = { Text("Port") },
                            placeholder = { Text("Auto") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(0.75f).testTag("ts_port_input")
                        )
                    }

                    Text(
                        text = "Mode Protokol & Pengelolaan",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        TailscaleProtocolMode.entries.forEach { mode ->
                            FilterChip(
                                selected = protocol == mode,
                                onClick = { protocol = mode },
                                label = { Text(mode.shortTag) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = webAppUrl,
                        onValueChange = { webAppUrl = it },
                        label = { Text("URL Aplikasi Web Driver (Opsional)") },
                        placeholder = { Text("http://100.x.y.z:3000 atau biarkan kosong untuk sama dengan Host") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("ts_webapp_url_input")
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = basePath,
                            onValueChange = { basePath = it },
                            label = { Text("Path Folder") },
                            placeholder = { Text("/") },
                            singleLine = true,
                            modifier = Modifier.weight(0.9f)
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("Username") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password (Opsional)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAsMemoryRoot = !showAsMemoryRoot }
                            .padding(vertical = 2.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Tampilkan sebagai bagian Memori Explorer",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Muncul bersama Penyimpanan Internal & USB untuk kelola/salin file langsung",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = showAsMemoryRoot,
                            onCheckedChange = { showAsMemoryRoot = it }
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            enabled = !probing,
                            onClick = {
                                if (hostOrUrl.isBlank()) {
                                    onShowMessage("Masukkan IP/host Tailscale terlebih dahulu")
                                    return@OutlinedButton
                                }
                                probing = true
                                probeResult = null
                                scope.launch {
                                    val res = TailscaleDriveEngine.probeHost(
                                        hostInput = hostOrUrl,
                                        explicitPort = portInput.toIntOrNull(),
                                        username = username,
                                        password = password
                                    )
                                    probing = false
                                    res.onSuccess { probed ->
                                        probeResult = probed
                                        if (probed.reachable) {
                                            val titleHint = probed.webPageTitle.takeIf { it.isNotBlank() }
                                            if (titleHint != null && (name.isBlank() || name == "Driver Data Rumah")) {
                                                name = titleHint.take(36)
                                            }
                                            onShowMessage("Host terjangkau (${probed.services.size} port aktif)")
                                        } else {
                                            onShowMessage("Host tidak merespons — pastikan Tailscale VPN aktif & firewall rumah mengizinkan")
                                        }
                                    }.onFailure { err ->
                                        onShowMessage(err.message ?: "Gagal memindai host Tailscale")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("ts_probe_btn")
                        ) {
                            if (probing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.Radar, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (probing) "Memindai..." else "Uji & Pindai Port")
                        }

                        Button(
                            onClick = {
                                saveCurrentProfile()?.let { saved ->
                                    onShowMessage("${saved.name} disimpan ke memori Explorer")
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("ts_save_btn")
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Simpan Memori")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = {
                                saveCurrentProfile()?.let { saved ->
                                    onOpenInExplorer(saved.id)
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("ts_save_explore_btn")
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Kelola di Memori")
                        }
                        FilledTonalButton(
                            onClick = {
                                saveCurrentProfile()?.let { saved ->
                                    onOpenWebApp(saved.id, saved.resolveWebAppLaunchUrl())
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("ts_save_webapp_btn")
                        ) {
                            Icon(Icons.Filled.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Buka App Web")
                        }
                    }

                    probeResult?.let { probe ->
                        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = buildString {
                                    append("Hasil Pindai: ${probe.resolvedIp}")
                                    if (probe.webPageTitle.isNotBlank()) append(" • \"${probe.webPageTitle}\"")
                                    if (probe.supportsWebDav) append(" • WebDAV Aktif")
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = if (probe.reachable) Color(0xFF00796B) else MaterialTheme.colorScheme.error
                            )
                            if (probe.services.isNotEmpty()) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                ) {
                                    probe.services.forEach { svc ->
                                        FilterChip(
                                            selected = portInput == svc.port.toString(),
                                            onClick = {
                                                hostOrUrl = probe.host
                                                portInput = svc.port.toString()
                                                protocol = if (probe.supportsWebDav && svc.suggestedMode != TailscaleProtocolMode.FTP) {
                                                    TailscaleProtocolMode.WEBDAV
                                                } else {
                                                    svc.suggestedMode
                                                }
                                                if (svc.suggestedMode != TailscaleProtocolMode.FTP && webAppUrl.isBlank()) {
                                                    webAppUrl = svc.suggestedUrl
                                                }
                                            },
                                            label = {
                                                Text(":${svc.port} (${svc.latencyMs} ms)")
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (profiles.isNotEmpty()) {
            item {
                Text(
                    text = "Driver Tailscale Tersimpan (${profiles.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp, start = 2.dp)
                )
            }
        }

        items(profiles, key = { it.id }) { profile ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(
                            imageVector = Icons.Filled.Computer,
                            contentDescription = null,
                            tint = Color(0xFF00796B),
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = profile.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${profile.displayEndpoint()} • ${profile.resolvedProtocol.ifBlank { profile.protocol.shortTag }}" +
                                    (profile.lastLatencyMs?.let { " • ${it}ms" } ?: ""),
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (profile.showAsMemoryRoot) Color(0xFF00796B).copy(alpha = 0.14f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = if (profile.showAsMemoryRoot) "Memori Aktif" else "Tersembunyi",
                                fontSize = 10.sp,
                                color = if (profile.showAsMemoryRoot) Color(0xFF00796B) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }

                    if (!profile.lastError.isNullOrBlank()) {
                        Text(
                            text = profile.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = { onOpenInExplorer(profile.id) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Memori", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { onOpenWebApp(profile.id, profile.resolveWebAppLaunchUrl()) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Web App", maxLines = 1)
                        }
                        IconButton(onClick = { loadProfileIntoForm(profile) }) {
                            Icon(Icons.Filled.Edit, contentDescription = "Edit koneksi Tailscale")
                        }
                        IconButton(
                            onClick = {
                                TailscaleDriveRepository.deleteProfile(context, profile.id)
                                if (editingId == profile.id) clearForm()
                                onShowMessage("${profile.name} dihapus")
                            }
                        ) {
                            Icon(
                                Icons.Filled.DeleteOutline,
                                contentDescription = "Hapus koneksi Tailscale",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TailscaleWebAppScreen(
    profileId: String,
    initialUrl: String,
    activeLocalDir: File,
    onFileDownloaded: () -> Unit,
    onShowMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile = remember(profileId) { TailscaleDriveRepository.getProfileById(profileId) }
    val tunnelStatus by TailscaleDriveRepository.tunnelStatusFlow.collectAsStateWithLifecycle()

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(initialUrl) }
    var pageTitle by remember { mutableStateOf(profile?.name ?: "Aplikasi Web Tailscale") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var desktopMode by remember { mutableStateOf(false) }
    var sslErrorUrl by remember { mutableStateOf<String?>(null) }
    var loadErrorMessage by remember { mutableStateOf<String?>(null) }

    var pendingHttpAuth by remember { mutableStateOf<Pair<HttpAuthHandler, String>?>(null) }
    var authUsername by remember(profile) { mutableStateOf(profile?.username.orEmpty()) }
    var authPassword by remember(profile) { mutableStateOf(profile?.password.orEmpty()) }
    var autoAuthAttempted by remember(profileId) { mutableStateOf(false) }

    var pendingFileChooserCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val uploadPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        pendingFileChooserCallback?.onReceiveValue(
            if (uris.isEmpty()) emptyArray() else uris.toTypedArray()
        )
        pendingFileChooserCallback = null
    }

    LaunchedEffect(Unit) {
        TailscaleDriveRepository.refreshTunnelStatus(context)
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingFileChooserCallback?.onReceiveValue(null)
            pendingFileChooserCallback = null
            webViewRef?.stopLoading()
            webViewRef?.destroy()
        }
    }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onBack()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = pageTitle,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (tunnelStatus.isConnected) Color(0xFF00796B).copy(alpha = 0.16f)
                                    else MaterialTheme.colorScheme.errorContainer
                                ) {
                                    Text(
                                        text = if (tunnelStatus.isConnected) "Tailscale VPN" else "VPN Off",
                                        fontSize = 10.sp,
                                        color = if (tunnelStatus.isConnected) Color(0xFF00796B)
                                        else MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = currentUrl,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                val wv = webViewRef
                                if (wv != null && wv.canGoBack()) wv.goBack() else onBack()
                            },
                            modifier = Modifier.testTag("ts_web_back_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                val nextDesktop = !desktopMode
                                desktopMode = nextDesktop
                                webViewRef?.let { wv ->
                                    wv.settings.userAgentString = if (nextDesktop) {
                                        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                                    } else {
                                        WebSettings.getDefaultUserAgent(context)
                                    }
                                    wv.settings.useWideViewPort = true
                                    wv.settings.loadWithOverviewMode = true
                                    wv.reload()
                                }
                                onShowMessage(if (nextDesktop) "Mode Desktop aktif" else "Mode Mobile aktif")
                            }
                        ) {
                            Icon(
                                imageVector = if (desktopMode) Icons.Filled.PhoneAndroid else Icons.Filled.DesktopWindows,
                                contentDescription = "Ganti tampilan desktop/mobile"
                            )
                        }
                        IconButton(onClick = {
                            loadErrorMessage = null
                            sslErrorUrl = null
                            webViewRef?.reload()
                        }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Muat ulang halaman")
                        }
                        IconButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }.onFailure {
                                    onShowMessage("Tidak ada browser eksternal yang tersedia")
                                }
                            }
                        ) {
                            Icon(Icons.Filled.OpenInBrowser, contentDescription = "Buka di browser eksternal")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                )
                if (loadProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { loadProgress / 100f },
                        modifier = Modifier.fillMaxWidth().height(2.dp)
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (!tunnelStatus.isConnected) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "VPN Tailscale belum aktif. Aktifkan agar alamat rumah dapat diakses.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { TailscaleDriveEngine.launchTailscaleApp(context) }) {
                            Text("Buka Tailscale")
                        }
                    }
                }
            }

            sslErrorUrl?.let { blockedHttpsUrl ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Sertifikat HTTPS lokal tidak tepercaya oleh sistem. Karena jalur Tailscale sudah terenkripsi WireGuard, Anda dapat membuka versi HTTP atau gunakan browser eksternal.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (blockedHttpsUrl.startsWith("https://", true)) {
                                FilledTonalButton(
                                    onClick = {
                                        val httpUrl = "http://" + blockedHttpsUrl.removePrefix("https://")
                                        sslErrorUrl = null
                                        loadErrorMessage = null
                                        currentUrl = httpUrl
                                        webViewRef?.loadUrl(httpUrl)
                                    }
                                ) {
                                    Text("Coba HTTP")
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(blockedHttpsUrl))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                }
                            ) {
                                Text("Browser Eksternal")
                            }
                        }
                    }
                }
            }

            loadErrorMessage?.let { errMsg ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Gagal memuat: $errMsg",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            loadErrorMessage = null
                            webViewRef?.reload()
                        }) {
                            Text("Coba Lagi")
                        }
                    }
                }
            }

            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            allowFileAccess = false
                            allowContentAccess = true
                            builtInZoomControls = true
                            displayZoomControls = false
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                if (!title.isNullOrBlank()) {
                                    pageTitle = title
                                }
                            }

                            override fun onShowFileChooser(
                                webView: WebView?,
                                filePathCallback: ValueCallback<Array<Uri>>?,
                                fileChooserParams: FileChooserParams?
                            ): Boolean {
                                pendingFileChooserCallback?.onReceiveValue(null)
                                pendingFileChooserCallback = filePathCallback
                                val acceptTypes = fileChooserParams?.acceptTypes
                                    ?.filter { it.isNotBlank() }
                                    ?.toTypedArray()
                                    ?.takeIf { it.isNotEmpty() }
                                    ?: arrayOf("*/*")
                                runCatching {
                                    uploadPickerLauncher.launch(acceptTypes)
                                }.onFailure {
                                    pendingFileChooserCallback?.onReceiveValue(null)
                                    pendingFileChooserCallback = null
                                }
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) currentUrl = url
                                loadErrorMessage = null
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (!url.isNullOrBlank()) currentUrl = url
                                loadProgress = 100
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    loadErrorMessage = error?.description?.toString() ?: "Server rumah tidak merespons"
                                }
                            }

                            override fun onReceivedSslError(
                                view: WebView?,
                                handler: SslErrorHandler?,
                                error: SslError?
                            ) {
                                handler?.cancel()
                                sslErrorUrl = error?.url ?: currentUrl
                            }

                            override fun onReceivedHttpAuthRequest(
                                view: WebView?,
                                handler: HttpAuthHandler?,
                                host: String?,
                                realm: String?
                            ) {
                                if (handler == null) return
                                val savedUser = profile?.username.orEmpty()
                                val savedPass = profile?.password.orEmpty()
                                if (savedUser.isNotBlank() && !autoAuthAttempted) {
                                    autoAuthAttempted = true
                                    handler.proceed(savedUser, savedPass)
                                } else {
                                    pendingHttpAuth = handler to (host ?: currentUrl)
                                }
                            }
                        }
                        setDownloadListener { downloadUrl, userAgent, contentDisposition, mimeType, _ ->
                            val guessedName = URLUtil.guessFileName(downloadUrl, contentDisposition, mimeType)
                                .ifBlank {
                                    val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "bin"
                                    "tailscale_download.$ext"
                                }
                            onShowMessage("Mengunduh $guessedName ke ${activeLocalDir.name}...")
                            scope.launch {
                                val dlResult = withContext(Dispatchers.IO) {
                                    runCatching {
                                        if (!activeLocalDir.exists()) activeLocalDir.mkdirs()
                                        val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                                            requestMethod = "GET"
                                            connectTimeout = 12000
                                            readTimeout = 30000
                                            instanceFollowRedirects = true
                                            CookieManager.getInstance().getCookie(downloadUrl)?.let { cookie ->
                                                setRequestProperty("Cookie", cookie)
                                            }
                                            if (!userAgent.isNullOrBlank()) {
                                                setRequestProperty("User-Agent", userAgent)
                                            }
                                            val pUser = profile?.username.orEmpty()
                                            if (pUser.isNotBlank()) {
                                                val token = Base64.encodeToString(
                                                    "$pUser:${profile?.password.orEmpty()}".toByteArray(Charsets.UTF_8),
                                                    Base64.NO_WRAP
                                                )
                                                setRequestProperty("Authorization", "Basic $token")
                                            }
                                        }
                                        val code = conn.responseCode
                                        if (code !in 200..299) error("Unduhan gagal: HTTP $code")
                                        var outFile = File(activeLocalDir, guessedName)
                                        var idx = 1
                                        val base = outFile.nameWithoutExtension
                                        val ext = outFile.extension
                                        while (outFile.exists()) {
                                            val candidate = if (ext.isNotBlank()) "${base}_$idx.$ext" else "${base}_$idx"
                                            outFile = File(activeLocalDir, candidate)
                                            idx++
                                        }
                                        conn.inputStream.use { input ->
                                            outFile.outputStream().use { output ->
                                                input.copyTo(output, 16384)
                                            }
                                        }
                                        outFile
                                    }
                                }
                                dlResult.onSuccess { saved ->
                                    onFileDownloaded()
                                    onShowMessage("Tersimpan di ${activeLocalDir.name}/${saved.name}")
                                }.onFailure { err ->
                                    onShowMessage(err.message ?: "Gagal mengunduh file dari Web Driver")
                                }
                            }
                        }
                        webViewRef = this
                        loadUrl(initialUrl)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    pendingHttpAuth?.let { (handler, hostLabel) ->
        AlertDialog(
            onDismissRequest = {
                handler.cancel()
                pendingHttpAuth = null
            },
            title = { Text("Login Aplikasi Tailscale") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Server $hostLabel meminta autentikasi.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = authUsername,
                        onValueChange = { authUsername = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = authPassword,
                        onValueChange = { authPassword = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        handler.proceed(authUsername, authPassword)
                        pendingHttpAuth = null
                    }
                ) {
                    Text("Masuk")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        handler.cancel()
                        pendingHttpAuth = null
                    }
                ) {
                    Text("Batal")
                }
            }
        )
    }
}
