package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.ArchiveEngine
import com.example.data.ArchiveEntryInfo
import com.example.data.ArchiveListing
import com.example.data.ArchiveTestReport
import com.example.data.FileFormatters
import com.example.ui.components.iconForCategory
import com.example.ui.i18n.XplorStrings
import com.example.ui.theme.FileTypeColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

private data class ArchiveDisplayRow(
    val displayName: String,
    val entryKey: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val compressedBytes: Long,
    val methodLabel: String,
    val canExtract: Boolean,
    val isEncrypted: Boolean,
    val rawEntry: ArchiveEntryInfo?,
    val childCount: Int = 0
)

private enum class ArchiveSortMode(val label: String) {
    NAME("Nama"),
    SIZE("Ukuran"),
    COMPRESSED("Terkompresi"),
    TYPE("Tipe")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveBrowserScreen(
    filePath: String,
    fileName: String,
    listing: ArchiveListing,
    password: String?,
    strings: XplorStrings,
    onExtractAll: (toOppositePane: Boolean) -> Unit,
    onExtractSelected: (selectedEntryNames: Set<String>, toOppositePane: Boolean) -> Unit,
    onOpenEntry: (ArchiveEntryInfo) -> Unit,
    onUnlockWithPassword: (String) -> Unit,
    onOpenExternal: () -> Unit,
    onInstallFromArchive: () -> Unit = {},
    onDeleteSelected: (Set<String>) -> Unit = {},
    onAddFiles: (targetSubDir: String) -> Unit = {},
    onCreateFolder: (parentSubDir: String, folderName: String) -> Unit = { _, _ -> },
    onBack: () -> Unit
) {
    var currentDir by remember(filePath) { mutableStateOf("") }
    var flatMode by remember(filePath) { mutableStateOf(false) }
    var searchQuery by remember(filePath) { mutableStateOf("") }
    var selectedKeys by remember(listing) { mutableStateOf<Set<String>>(emptySet()) }
    var sortModeIdx by remember(filePath) { mutableIntStateOf(0) }

    val isWritableZip = remember(filePath, listing.formatLabel) {
        ArchiveEngine.isWritableZipExtension(filePath) && listing.formatLabel.contains("ZIP", ignoreCase = true)
    }

    var showInfoDialog by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderNameInput by remember { mutableStateOf("") }
    var pendingDeleteKeys by remember { mutableStateOf<Set<String>?>(null) }
    var passwordInput by remember(password) { mutableStateOf(password.orEmpty()) }
    var isTestingArchive by remember { mutableStateOf(false) }
    var testJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var testReport by remember { mutableStateOf<ArchiveTestReport?>(null) }
    var testError by remember { mutableStateOf<String?>(null) }
    var showAiArchiveSheet by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val sortMode = ArchiveSortMode.entries[sortModeIdx % ArchiveSortMode.entries.size]

    BackHandler {
        if (!flatMode && currentDir.isNotEmpty()) {
            currentDir = currentDir.substringBeforeLast('/', "")
        } else if (selectedKeys.isNotEmpty()) {
            selectedKeys = emptySet()
        } else {
            onBack()
        }
    }

    val (headerColor, badgeLabel) = remember(listing.formatLabel) {
        val fmt = listing.formatLabel.uppercase(Locale.ROOT)
        when {
            fmt.contains("RAR") -> Color(0xFF5E239D) to "RAR"
            fmt.contains("7-ZIP") || fmt.contains("7Z") -> Color(0xFF263238) to "7Z"
            fmt.contains("ISO") || fmt.contains("FAT") || fmt.contains("EXT") || fmt.contains("BOOT") || fmt.contains("IMG") ->
                Color(0xFF0D47A1) to "ISO"
            fmt.contains("TAR") || fmt.contains("GZ") || fmt.contains("BZ2") || fmt.contains("XZ") || fmt.contains("CPIO") || fmt.contains("DEB") ->
                Color(0xFF1565C0) to "TAR"
            else -> Color(0xFF00695C) to "ZIP"
        }
    }

    val archiveStats = remember(listing, filePath) {
        val fileCount = listing.entries.count { !it.isDirectory }
        val dirCount = listing.entries.count { it.isDirectory }
        val totalUncomp = listing.entries.sumOf { if (it.isDirectory) 0L else it.uncompressedSize.coerceAtLeast(0L) }
        val diskSize = runCatching { File(filePath).length() }.getOrDefault(0L)
        val ratio = if (totalUncomp > 0L && diskSize > 0L) {
            ((1.0 - (diskSize.toDouble() / totalUncomp.toDouble())) * 100.0).toInt().coerceIn(0, 99)
        } else 0
        val methods = listing.entries.asSequence().map { it.method }.filter { it.isNotBlank() }.distinct().take(4).joinToString(", ")
        listOf(fileCount, dirCount, totalUncomp, diskSize, ratio, methods)
    }
    val totalFileCount = archiveStats[0] as Int
    val totalDirCount = archiveStats[1] as Int
    val totalUncompressed = archiveStats[2] as Long
    val archiveDiskBytes = archiveStats[3] as Long
    val savedRatioPct = archiveStats[4] as Int
    val methodsSummary = archiveStats[5] as String

    val canExtractSome = remember(listing) { listing.entries.any { it.canExtractNatively } }
    val isAabBundle = remember(listing, filePath) {
        FileFormatters.isAabBundleFile(filePath) ||
            listing.entries.any {
                it.name.equals("BundleConfig.pb", ignoreCase = true) ||
                    it.name.equals("base/manifest/AndroidManifest.xml", ignoreCase = true)
            }
    }
    val apkInstallCount = remember(listing) {
        if (!listing.formatLabel.contains("ZIP", ignoreCase = true)) {
            0
        } else {
            val apkEntries = listing.entries.count {
                !it.isDirectory && !it.name.startsWith("__MACOSX/") && it.name.lowercase(Locale.ROOT).endsWith(".apk")
            }
            if (apkEntries > 0) apkEntries
            else if (listing.entries.any { it.name.equals("AndroidManifest.xml", ignoreCase = true) }) 1
            else 0
        }
    }

    val visibleRows = remember(listing, currentDir, flatMode, searchQuery, sortMode) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        val comparator = when (sortMode) {
            ArchiveSortMode.NAME -> compareByDescending<ArchiveDisplayRow> { it.isDirectory }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
            ArchiveSortMode.SIZE -> compareByDescending<ArchiveDisplayRow> { it.isDirectory }
                .thenByDescending { it.sizeBytes }
            ArchiveSortMode.COMPRESSED -> compareByDescending<ArchiveDisplayRow> { it.isDirectory }
                .thenByDescending { it.compressedBytes }
            ArchiveSortMode.TYPE -> compareByDescending<ArchiveDisplayRow> { it.isDirectory }
                .thenBy { it.displayName.substringAfterLast('.', "").lowercase(Locale.ROOT) }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
        }

        if (flatMode || q.isNotEmpty()) {
            listing.entries
                .asSequence()
                .filter { e ->
                    val clean = e.name.trimEnd('/')
                    clean.isNotEmpty() && (q.isEmpty() || clean.lowercase(Locale.ROOT).contains(q))
                }
                .map { e ->
                    val clean = e.name.trimEnd('/')
                    ArchiveDisplayRow(
                        displayName = clean,
                        entryKey = clean,
                        isDirectory = e.isDirectory,
                        sizeBytes = e.uncompressedSize,
                        compressedBytes = e.compressedSize,
                        methodLabel = e.method,
                        canExtract = e.canExtractNatively,
                        isEncrypted = e.isEncrypted,
                        rawEntry = e
                    )
                }
                .sortedWith(comparator)
                .toList()
        } else {
            val prefix = if (currentDir.isEmpty()) "" else "$currentDir/"
            val folderAgg = LinkedHashMap<String, Triple<Int, Long, Boolean>>()
            val directFiles = ArrayList<ArchiveDisplayRow>()

            for (entry in listing.entries) {
                val clean = entry.name.trimEnd('/')
                if (clean.isEmpty()) continue
                if (prefix.isNotEmpty() && !clean.startsWith(prefix)) continue
                val remainder = clean.removePrefix(prefix)
                if (remainder.isEmpty()) continue
                val slashIdx = remainder.indexOf('/')
                if (slashIdx >= 0) {
                    val folderName = remainder.substring(0, slashIdx)
                    val folderKey = if (prefix.isEmpty()) folderName else "$prefix$folderName"
                    val prev = folderAgg[folderKey]
                    val addFileCount = if (entry.isDirectory) 0 else 1
                    val addBytes = if (entry.isDirectory) 0L else entry.uncompressedSize
                    folderAgg[folderKey] = Triple(
                        (prev?.first ?: 0) + addFileCount,
                        (prev?.second ?: 0L) + addBytes,
                        (prev?.third ?: false) || entry.canExtractNatively
                    )
                } else if (entry.isDirectory) {
                    folderAgg.putIfAbsent(clean, Triple(0, 0L, entry.canExtractNatively))
                } else {
                    directFiles.add(
                        ArchiveDisplayRow(
                            displayName = remainder,
                            entryKey = clean,
                            isDirectory = false,
                            sizeBytes = entry.uncompressedSize,
                            compressedBytes = entry.compressedSize,
                            methodLabel = entry.method,
                            canExtract = entry.canExtractNatively,
                            isEncrypted = entry.isEncrypted,
                            rawEntry = entry
                        )
                    )
                }
            }

            val folderRows = folderAgg.map { (folderKey, stats) ->
                ArchiveDisplayRow(
                    displayName = folderKey.substringAfterLast('/'),
                    entryKey = folderKey,
                    isDirectory = true,
                    sizeBytes = stats.second,
                    compressedBytes = stats.second,
                    methodLabel = "${stats.first} file",
                    canExtract = stats.third || canExtractSome,
                    isEncrypted = false,
                    rawEntry = null,
                    childCount = stats.first
                )
            }
            (folderRows + directFiles).sortedWith(comparator)
        }
    }

    val allVisibleSelected = visibleRows.isNotEmpty() && visibleRows.all { it.entryKey in selectedKeys }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = Color.White.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(5.dp)
                            ) {
                                Text(
                                    text = badgeLabel,
                                    color = Color.White,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = fileName,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "${listing.formatLabel} · $totalFileCount file" +
                                if (selectedKeys.isNotEmpty()) " · ${selectedKeys.size} dipilih" else "",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("archive_back_btn")) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = Color.White
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showAiArchiveSheet = true },
                        modifier = Modifier.testTag("archive_ai_analyze_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "AI Analis Arsip Tanpa Ekstrak",
                            tint = Color(0xFFFFF176)
                        )
                    }
                    IconButton(
                        onClick = { flatMode = !flatMode },
                        modifier = Modifier.testTag("archive_toggle_flat_btn")
                    ) {
                        Icon(
                            imageVector = if (flatMode) Icons.Filled.Folder else Icons.Filled.FormatListBulleted,
                            contentDescription = "Tampilan folder/daftar",
                            tint = Color.White
                        )
                    }
                    if (canExtractSome && visibleRows.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                selectedKeys = if (allVisibleSelected) {
                                    selectedKeys - visibleRows.map { it.entryKey }.toSet()
                                } else {
                                    selectedKeys + visibleRows.filter { it.canExtract }.map { it.entryKey }
                                }
                            },
                            modifier = Modifier.testTag("archive_select_all_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SelectAll,
                                contentDescription = strings.selectAll,
                                tint = if (allVisibleSelected) Color(0xFFFFF176) else Color.White
                            )
                        }
                    }
                    IconButton(onClick = onOpenExternal) {
                        Icon(Icons.Filled.OpenInNew, contentDescription = strings.openExternal, tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = headerColor)
            )
        },
        bottomBar = {
            if (selectedKeys.isNotEmpty() && (canExtractSome || isWritableZip)) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    tonalElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        if (canExtractSome) {
                            Button(
                                onClick = {
                                    val snapshot = selectedKeys
                                    selectedKeys = emptySet()
                                    onExtractSelected(snapshot, false)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = headerColor),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1.15f)
                                    .testTag("archive_extract_selected_btn")
                            ) {
                                Icon(Icons.Filled.Unarchive, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Ekstrak (${selectedKeys.size})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            FilledTonalButton(
                                onClick = {
                                    val snapshot = selectedKeys
                                    selectedKeys = emptySet()
                                    onExtractSelected(snapshot, true)
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(0.9f)
                                    .testTag("archive_extract_opposite_btn")
                            ) {
                                Text("Panel Lawan", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (isWritableZip) {
                            FilledTonalButton(
                                onClick = { pendingDeleteKeys = selectedKeys },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(0.85f)
                                    .testTag("archive_delete_selected_btn")
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(strings.delete, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        IconButton(onClick = { selectedKeys = emptySet() }) {
                            Icon(Icons.Filled.Clear, contentDescription = strings.clearSelection)
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // WinRAR / 7-Zip / UltraISO Quick Action Ribbon
            Surface(
                color = headerColor.copy(alpha = 0.08f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        if (apkInstallCount > 0 || isAabBundle) {
                            ArchiveToolChip(
                                icon = Icons.Filled.Android,
                                label = when {
                                    apkInstallCount > 1 -> "${strings.installFromZip} ($apkInstallCount)"
                                    isAabBundle && apkInstallCount == 0 -> "Instal / Info AAB"
                                    else -> strings.installApk
                                },
                                accent = FileTypeColors.Apk,
                                emphasized = true,
                                modifier = Modifier.testTag("archive_install_apk_btn"),
                                onClick = onInstallFromArchive
                            )
                        }
                        if (isWritableZip) {
                            ArchiveToolChip(
                                icon = Icons.Filled.UploadFile,
                                label = "Tambah File",
                                accent = headerColor,
                                emphasized = true,
                                modifier = Modifier.testTag("archive_add_files_btn"),
                                onClick = { onAddFiles(currentDir) }
                            )
                            ArchiveToolChip(
                                icon = Icons.Filled.CreateNewFolder,
                                label = "Folder Baru",
                                accent = headerColor,
                                modifier = Modifier.testTag("archive_new_folder_btn"),
                                onClick = {
                                    newFolderNameInput = ""
                                    showCreateFolderDialog = true
                                }
                            )
                        }
                        if (canExtractSome) {
                            ArchiveToolChip(
                                icon = Icons.Filled.Unarchive,
                                label = "Ekstrak Semua",
                                accent = headerColor,
                                emphasized = !isWritableZip,
                                modifier = Modifier.testTag("archive_extract_btn"),
                                onClick = { onExtractAll(false) }
                            )
                            ArchiveToolChip(
                                icon = Icons.Filled.Unarchive,
                                label = "Ke Panel Lawan",
                                accent = headerColor,
                                onClick = { onExtractAll(true) }
                            )
                        }
                        ArchiveToolChip(
                            icon = Icons.Filled.VerifiedUser,
                            label = if (isTestingArchive) "Menguji..." else "Uji Arsip",
                            accent = headerColor,
                            onClick = {
                                if (!isTestingArchive) {
                                    isTestingArchive = true
                                    testError = null
                                    testJob = scope.launch {
                                        try {
                                            ArchiveEngine.testArchiveIntegrity(File(filePath), password)
                                                .onSuccess { testReport = it }
                                                .onFailure { testError = it.message ?: "Gagal menguji arsip" }
                                        } catch (_: kotlinx.coroutines.CancellationException) {
                                            // Cancelled by user
                                        } finally {
                                            isTestingArchive = false
                                            testJob = null
                                        }
                                    }
                                }
                            }
                        )
                        ArchiveToolChip(
                            icon = Icons.Filled.Info,
                            label = "Info",
                            accent = headerColor,
                            onClick = { showInfoDialog = true }
                        )
                        ArchiveToolChip(
                            icon = Icons.Filled.Key,
                            label = if (listing.isEncrypted || !password.isNullOrEmpty()) "Sandi 🔒" else "Sandi",
                            accent = headerColor,
                            onClick = { showPasswordDialog = true }
                        )
                        ArchiveToolChip(
                            icon = Icons.Filled.Sort,
                            label = "Urut: ${sortMode.label}",
                            accent = headerColor,
                            onClick = { sortModeIdx = (sortModeIdx + 1) % ArchiveSortMode.entries.size }
                        )
                    }

                    // Compression Stats Strip
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 7.dp)
                    ) {
                        if (listing.isEncrypted) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = "Terenkripsi",
                                tint = headerColor,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = buildString {
                                append("Arsip: ${FileFormatters.formatBytes(archiveDiskBytes)}")
                                if (totalUncompressed > 0L) {
                                    append(" → Asli: ${FileFormatters.formatBytes(totalUncompressed)}")
                                    if (savedRatioPct > 0) append(" (Hemat $savedRatioPct%)")
                                }
                            },
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Search Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Cari file di dalam arsip...", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Filled.Clear, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("archive_search_input")
                )
            }

            // Interactive Clickable Breadcrumb Bar
            if (!flatMode && searchQuery.isBlank() && currentDir.isNotEmpty()) {
                val segments = currentDir.split('/')
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = headerColor.copy(alpha = 0.14f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { currentDir = currentDir.substringBeforeLast('/', "") }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = "Naik", tint = headerColor, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("..", fontFamily = JetBrainsMonoFontFamily, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = headerColor)
                        }
                    }
                    Text(
                        text = "/",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = headerColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { currentDir = "" }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    segments.forEachIndexed { idx, seg ->
                        val targetPath = segments.take(idx + 1).joinToString("/")
                        Text(
                            text = seg,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = if (idx == segments.lastIndex) FontWeight.Bold else FontWeight.Medium,
                            color = if (idx == segments.lastIndex) MaterialTheme.colorScheme.onSurface else headerColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { currentDir = targetPath }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                        if (idx < segments.lastIndex) {
                            Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (visibleRows.isEmpty()) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Text(strings.emptyFolder, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(visibleRows, key = { "${it.isDirectory}_${it.entryKey}" }) { row ->
                        val isChecked = row.entryKey in selectedKeys
                        val (icon, tint) = if (row.isDirectory) {
                            Icons.Filled.Folder to FileTypeColors.Folder
                        } else {
                            iconForCategory(FileFormatters.categorizeFile(row.displayName, false))
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isChecked) headerColor.copy(alpha = 0.14f)
                            else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    if (row.isDirectory) {
                                        if (flatMode) flatMode = false
                                        searchQuery = ""
                                        currentDir = row.entryKey
                                    } else if (row.rawEntry != null) {
                                        onOpenEntry(row.rawEntry)
                                    }
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                            ) {
                                if (canExtractSome || isWritableZip) {
                                    Checkbox(
                                        checked = isChecked,
                                        enabled = row.canExtract || isWritableZip,
                                        onCheckedChange = { checked ->
                                            selectedKeys = if (checked) selectedKeys + row.entryKey
                                            else selectedKeys - row.entryKey
                                        },
                                        modifier = Modifier.testTag("archive_chk_${row.entryKey}")
                                    )
                                } else {
                                    Spacer(Modifier.width(6.dp))
                                }
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = tint,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = row.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (row.isEncrypted) {
                                            Spacer(Modifier.width(4.dp))
                                            Icon(
                                                imageVector = Icons.Filled.Lock,
                                                contentDescription = "Terenkripsi",
                                                tint = headerColor,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                    val subLine = if (row.isDirectory) {
                                        "${row.methodLabel} · ${FileFormatters.formatBytes(row.sizeBytes)}"
                                    } else {
                                        val compStr = if (row.compressedBytes in 1 until row.sizeBytes) {
                                            " (${FileFormatters.formatBytes(row.compressedBytes)})"
                                        } else ""
                                        "${row.methodLabel} · ${FileFormatters.formatBytes(row.sizeBytes)}$compStr"
                                    }
                                    Text(
                                        text = subLine,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (row.canExtract) {
                                    IconButton(
                                        onClick = { onExtractSelected(setOf(row.entryKey), false) },
                                        modifier = Modifier.testTag("archive_extract_one_${row.entryKey}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Unarchive,
                                            contentDescription = "Ekstrak item ini",
                                            tint = headerColor,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showInfoDialog) {
        AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            icon = { Icon(Icons.Filled.Info, contentDescription = null, tint = headerColor) },
            title = { Text("Properti Arsip") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ArchiveInfoLine("Nama", fileName)
                    ArchiveInfoLine("Format", listing.formatLabel)
                    ArchiveInfoLine("Jumlah File", "$totalFileCount file · $totalDirCount folder")
                    ArchiveInfoLine("Ukuran Arsip", FileFormatters.formatBytes(archiveDiskBytes))
                    ArchiveInfoLine("Ukuran Asli", FileFormatters.formatBytes(totalUncompressed))
                    ArchiveInfoLine("Rasio Kompresi", if (savedRatioPct > 0) "Hemat $savedRatioPct%" else "Store / 0%")
                    ArchiveInfoLine("Enkripsi", if (listing.isEncrypted) "Dilindungi kata sandi" else "Tidak terenkripsi")
                    if (methodsSummary.isNotBlank()) ArchiveInfoLine("Metode", methodsSummary)
                }
            },
            confirmButton = {
                TextButton(onClick = { showInfoDialog = false }) { Text("Tutup") }
            }
        )
    }

    if (showPasswordDialog) {
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            icon = { Icon(Icons.Filled.Key, contentDescription = null, tint = headerColor) },
            title = { Text("Kata Sandi Arsip") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Masukkan kata sandi untuk membuka atau mengekstrak file ZIP, RAR, atau 7-Zip terenkripsi.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("Kata sandi") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPasswordDialog = false
                        onUnlockWithPassword(passwordInput)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = headerColor)
                ) { Text("Terapkan") }
            },
            dismissButton = {
                TextButton(onClick = { showPasswordDialog = false }) { Text("Batal") }
            }
        )
    }

    if (isTestingArchive) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Menguji Integritas Arsip...") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(color = headerColor, modifier = Modifier.size(28.dp))
                    Text("Memeriksa CRC dan dekompresi setiap file...")
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = {
                        testJob?.cancel()
                        testJob = null
                        isTestingArchive = false
                    }
                ) { Text(strings.cancel) }
            }
        )
    }

    testReport?.let { report ->
        val ok = report.failedFiles == 0
        AlertDialog(
            onDismissRequest = { testReport = null },
            icon = {
                Icon(
                    imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    tint = if (ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error
                )
            },
            title = { Text(if (ok) "Arsip Valid & Sehat" else "Ditemukan Kesalahan") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    ArchiveInfoLine("Format", report.formatLabel)
                    ArchiveInfoLine("File Diuji", "${report.testedFiles}")
                    ArchiveInfoLine("Gagal / Rusak", "${report.failedFiles}")
                    ArchiveInfoLine("Data Terverifikasi", FileFormatters.formatBytes(report.totalBytesVerified))
                    ArchiveInfoLine("Waktu Uji", "${report.elapsedMs} ms")
                    if (report.errors.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        report.errors.take(4).forEach { err ->
                            Text("• $err", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { testReport = null }) { Text("OK") }
            }
        )
    }

    testError?.let { err ->
        AlertDialog(
            onDismissRequest = { testError = null },
            icon = { Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Uji Arsip Gagal") },
            text = { Text(err) },
            confirmButton = {
                TextButton(onClick = { testError = null }) { Text("Tutup") }
            }
        )
    }

    if (showCreateFolderDialog) {
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            icon = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null, tint = headerColor) },
            title = { Text("Folder Baru di ZIP") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (currentDir.isEmpty()) "Lokasi: / (root arsip)" else "Lokasi: /$currentDir",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = newFolderNameInput,
                        onValueChange = { newFolderNameInput = it },
                        label = { Text(strings.folderNameHint) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("archive_new_folder_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = newFolderNameInput.trim()
                        if (trimmed.isNotEmpty()) {
                            showCreateFolderDialog = false
                            onCreateFolder(currentDir, trimmed)
                        }
                    },
                    enabled = newFolderNameInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = headerColor),
                    modifier = Modifier.testTag("archive_new_folder_confirm")
                ) { Text(strings.create) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false }) { Text(strings.cancel) }
            }
        )
    }

    pendingDeleteKeys?.let { targets ->
        val previewNames = targets.take(3).map { it.trim('/').substringAfterLast('/').ifBlank { it } }
        val moreCount = (targets.size - previewNames.size).coerceAtLeast(0)
        AlertDialog(
            onDismissRequest = { pendingDeleteKeys = null },
            icon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Hapus dari ZIP (${targets.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Hapus ${targets.size} item secara permanen dari dalam arsip $fileName?")
                    Text(
                        text = buildString {
                            append(previewNames.joinToString("\n") { "• $it" })
                            if (moreCount > 0) append("\n• ...dan $moreCount item lainnya")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteKeys = null
                        selectedKeys = emptySet()
                        onDeleteSelected(targets)
                    },
                    modifier = Modifier.testTag("archive_confirm_delete_btn")
                ) {
                    Text(strings.delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteKeys = null }) { Text(strings.cancel) }
            }
        )
    }

    if (showAiArchiveSheet) {
        com.example.ui.components.AiArchiveAnalyzerBottomSheet(
            fileName = fileName,
            listing = listing,
            onDismiss = { showAiArchiveSheet = false }
        )
    }
}

@Composable
private fun ArchiveToolChip(
    icon: ImageVector,
    label: String,
    accent: Color,
    emphasized: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (emphasized) accent else MaterialTheme.colorScheme.surface,
        tonalElevation = if (emphasized) 0.dp else 1.dp,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (emphasized) Color.White else accent,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (emphasized) Color.White else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ArchiveInfoLine(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
