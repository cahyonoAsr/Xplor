package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AiRuntimeConfig
import com.example.data.AppCheckManager
import com.example.data.AppLanguage
import com.example.data.AppStorageBreakdown
import com.example.data.FileFormatters
import com.example.data.FolderSortBy
import com.example.data.SortBy
import com.example.data.StorageCleanupManager
import com.example.data.ThemeMode
import com.example.data.XplorSettings
import com.example.ui.i18n.XplorStrings
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: XplorSettings,
    strings: XplorStrings,
    onUpdate: ((XplorSettings) -> XplorSettings) -> Unit,
    onOpenCustomizeButtons: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(strings.configuration, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                AppStorageCleanerCard()
            }

            item {
                AiAndAppCheckSettingsCard()
            }

            item {
                SettingSwitchCard(
                    icon = Icons.Filled.Visibility,
                    title = strings.showHidden,
                    subtitle = strings.settingsHiddenDesc,
                    checked = settings.showHiddenFiles,
                    testTag = "setting_show_hidden",
                    onCheckedChange = { checked -> onUpdate { it.copy(showHiddenFiles = checked) } }
                )
            }

            item {
                SettingSwitchCard(
                    icon = Icons.Filled.FolderCopy,
                    title = strings.settingsFolderDetails,
                    subtitle = strings.settingsFolderDetailsDesc,
                    checked = settings.showFolderDetails,
                    testTag = "setting_folder_details",
                    onCheckedChange = { checked -> onUpdate { it.copy(showFolderDetails = checked) } }
                )
            }

            item {
                val options = listOf(
                    SortBy.NAME to strings.sortName,
                    SortBy.EXTENSION to strings.sortExtension,
                    SortBy.SIZE to strings.sortSize,
                    SortBy.DATE to strings.sortDate
                )
                SettingDropdownCard(
                    icon = Icons.Filled.Sort,
                    title = strings.settingsSortFiles,
                    subtitle = strings.settingsSortFilesDesc,
                    selectedLabel = options.first { it.first == settings.sortBy }.second,
                    options = options.map { it.second },
                    testTag = "setting_sort_files",
                    onSelectIndex = { idx -> onUpdate { it.copy(sortBy = options[idx].first) } }
                )
            }

            item {
                val options = listOf(
                    FolderSortBy.NAME to strings.sortName,
                    FolderSortBy.DATE to strings.sortDate,
                    FolderSortBy.SIZE to strings.sortSize
                )
                SettingDropdownCard(
                    icon = Icons.Filled.Sort,
                    title = strings.settingsSortFolders,
                    subtitle = null,
                    selectedLabel = options.first { it.first == settings.folderSortBy }.second,
                    options = options.map { it.second },
                    testTag = "setting_sort_folders",
                    onSelectIndex = { idx -> onUpdate { it.copy(folderSortBy = options[idx].first) } }
                )
            }

            item {
                SettingSwitchCard(
                    icon = Icons.Filled.SwapVert,
                    title = strings.reverseOrder,
                    subtitle = strings.settingsReverseDesc,
                    checked = settings.reverseSort,
                    testTag = "setting_reverse_sort",
                    onCheckedChange = { checked -> onUpdate { it.copy(reverseSort = checked) } }
                )
            }

            item {
                val encodings = listOf("UTF-8", "ISO-8859-1", "UTF-16", "US-ASCII")
                SettingDropdownCard(
                    icon = Icons.Filled.TextFields,
                    title = strings.settingsTextEncoding,
                    subtitle = strings.settingsTextEncodingDesc,
                    selectedLabel = settings.textEncoding,
                    options = encodings,
                    testTag = "setting_encoding",
                    onSelectIndex = { idx -> onUpdate { it.copy(textEncoding = encodings[idx]) } }
                )
            }

            item {
                SettingSwitchCard(
                    icon = Icons.Filled.Vibration,
                    title = strings.settingsVibrate,
                    subtitle = strings.settingsVibrateDesc,
                    checked = settings.vibrateOnComplete,
                    testTag = "setting_vibrate",
                    onCheckedChange = { checked -> onUpdate { it.copy(vibrateOnComplete = checked) } }
                )
            }

            item {
                val heights = listOf(90, 100, 115, 130)
                SettingDropdownCard(
                    icon = Icons.Filled.Height,
                    title = strings.settingsItemHeight,
                    subtitle = strings.settingsItemHeightDesc,
                    selectedLabel = "${settings.itemHeightPercent}%",
                    options = heights.map { "$it%" },
                    testTag = "setting_item_height",
                    onSelectIndex = { idx -> onUpdate { it.copy(itemHeightPercent = heights[idx]) } }
                )
            }

            item {
                val scales = listOf(90, 100, 110, 120)
                SettingDropdownCard(
                    icon = Icons.Filled.FormatSize,
                    title = strings.settingsFontScale,
                    subtitle = strings.settingsFontScaleDesc,
                    selectedLabel = "${settings.fontScalePercent}%",
                    options = scales.map { "$it%" },
                    testTag = "setting_font_scale",
                    onSelectIndex = { idx -> onUpdate { it.copy(fontScalePercent = scales[idx]) } }
                )
            }

            item {
                val themes = listOf(
                    ThemeMode.SYSTEM to strings.themeAuto,
                    ThemeMode.LIGHT to strings.themeLight,
                    ThemeMode.DARK to strings.themeDark
                )
                SettingDropdownCard(
                    icon = Icons.Filled.DarkMode,
                    title = strings.settingsDarkTheme,
                    subtitle = strings.settingsDarkThemeDesc,
                    selectedLabel = themes.first { it.first == settings.themeMode }.second,
                    options = themes.map { it.second },
                    testTag = "setting_dark_theme",
                    onSelectIndex = { idx -> onUpdate { it.copy(themeMode = themes[idx].first) } }
                )
            }

            item {
                SettingSwitchCard(
                    icon = Icons.Filled.History,
                    title = strings.settingsRememberPath,
                    subtitle = strings.settingsRememberPathDesc,
                    checked = settings.rememberLastPath,
                    testTag = "setting_remember_path",
                    onCheckedChange = { checked -> onUpdate { it.copy(rememberLastPath = checked) } }
                )
            }

            item {
                SettingSwitchCard(
                    icon = Icons.Filled.ExitToApp,
                    title = strings.settingsAskExit,
                    subtitle = strings.settingsAskExitDesc,
                    checked = settings.askToExit,
                    testTag = "setting_ask_exit",
                    onCheckedChange = { checked -> onUpdate { it.copy(askToExit = checked) } }
                )
            }

            item {
                val trashOptions = listOf(true to strings.trashActive, false to strings.trashInactive)
                SettingDropdownCard(
                    icon = Icons.Filled.DeleteOutline,
                    title = strings.settingsUseTrash,
                    subtitle = strings.settingsUseTrashDesc,
                    selectedLabel = if (settings.useTrashBin) strings.trashActive else strings.trashInactive,
                    options = trashOptions.map { it.second },
                    testTag = "setting_use_trash",
                    onSelectIndex = { idx -> onUpdate { it.copy(useTrashBin = trashOptions[idx].first) } }
                )
            }

            item {
                val languages = listOf(
                    AppLanguage.INDONESIAN to "Bahasa Indonesia",
                    AppLanguage.ENGLISH to "English"
                )
                SettingDropdownCard(
                    icon = Icons.Filled.Language,
                    title = strings.settingsLanguage,
                    subtitle = strings.settingsLanguageDesc,
                    selectedLabel = languages.first { it.first == settings.language }.second,
                    options = languages.map { it.second },
                    testTag = "setting_language",
                    onSelectIndex = { idx -> onUpdate { it.copy(language = languages[idx].first) } }
                )
            }

            item {
                SettingSwitchCard(
                    icon = Icons.Filled.ContentPaste,
                    title = strings.settingsClipboardBar,
                    subtitle = strings.settingsClipboardBarDesc,
                    checked = settings.showClipboardBar,
                    testTag = "setting_clipboard_bar",
                    onCheckedChange = { checked -> onUpdate { it.copy(showClipboardBar = checked) } }
                )
            }

            item {
                SettingSwitchCard(
                    icon = Icons.Filled.Android,
                    title = strings.openApkAsZip,
                    subtitle = strings.openApkAsZipDesc,
                    checked = settings.openApkAsZip,
                    testTag = "setting_open_apk_as_zip",
                    onCheckedChange = { checked -> onUpdate { it.copy(openApkAsZip = checked) } }
                )
            }

            if (settings.extensionAssociations.isNotEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("setting_extension_associations")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.Extension,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = strings.extensionAssociationsTitle,
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            settings.extensionAssociations.entries.sortedBy { it.key }.forEach { (ext, mode) ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = ".$ext  →  $mode",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            onUpdate { it.copy(extensionAssociations = it.extensionAssociations - ext) }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Delete,
                                            contentDescription = "Hapus asosiasi .$ext",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenCustomizeButtons)
                        .testTag("setting_customize_buttons")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.customizeButtons,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = strings.settingsCustomizeButtonsDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onCheckedChange(!checked) }
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun SettingDropdownCard(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    selectedLabel: String,
    options: List<String>,
    testTag: String,
    onSelectIndex: (Int) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { expanded = true }
            .testTag(testTag)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
            Box {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = selectedLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    options.forEachIndexed { index, option ->
                        DropdownMenuItem(
                            text = { Text(option) },
                            onClick = {
                                expanded = false
                                onSelectIndex(index)
                            }
                        )
                    }
                }
            }
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AppStorageCleanerCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var breakdown by remember { mutableStateOf(AppStorageBreakdown()) }
    var isWorking by remember { mutableStateOf(true) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    suspend fun reloadStats() {
        isWorking = true
        breakdown = StorageCleanupManager.inspectStorage(context)
        isWorking = false
    }

    LaunchedEffect(Unit) {
        reloadStats()
    }

    val warnOrange = Color(0xFFEF6C00)
    val okGreen = Color(0xFF00A86B)
    val isLargeAppData = breakdown.totalAppStorageBytes > 500L * 1024L * 1024L

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_storage_cleaner_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Filled.Storage,
                    contentDescription = null,
                    tint = if (isLargeAppData) warnOrange else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Pembersih Data Pengguna & Cache",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Total di Data Aplikasi: ${FileFormatters.formatBytes(breakdown.totalAppStorageBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isLargeAppData) warnOrange else okGreen
                    )
                }
                IconButton(
                    onClick = { scope.launch { reloadStats() } },
                    enabled = !isWorking,
                    modifier = Modifier.testTag("settings_storage_refresh_btn")
                ) {
                    if (isWorking) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Muat ulang ukuran data"
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(10.dp)
                ) {
                    StorageMetricRow("Tempat Sampah (App Data)", FileFormatters.formatBytes(breakdown.privateTrashBytes))
                    if (breakdown.publicTrashBytes > 0L) {
                        StorageMetricRow("Tempat Sampah (Penyimpanan)", FileFormatters.formatBytes(breakdown.publicTrashBytes))
                    }
                    StorageMetricRow("Cache Pratinjau & Arsip", FileFormatters.formatBytes(breakdown.cacheBytes))
                    StorageMetricRow("File di Ruang Kerja Lokal", FileFormatters.formatBytes(breakdown.workspaceFilesBytes))
                    if (breakdown.vaultBytes > 0L) {
                        StorageMetricRow("Brankas Terenkripsi", FileFormatters.formatBytes(breakdown.vaultBytes))
                    }
                }
            }

            if (isWorking) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                    Text(
                        text = "Sedang memproses penyimpanan...",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = okGreen,
                    fontWeight = FontWeight.Medium
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = {
                        scope.launch {
                            isWorking = true
                            val report = StorageCleanupManager.clearAllTrashAndCache(context)
                            breakdown = StorageCleanupManager.inspectStorage(context)
                            isWorking = false
                            statusMessage = if (report.freedBytes > 0L) {
                                "Berhasil membebaskan ${FileFormatters.formatBytes(report.freedBytes)} sampah & cache."
                            } else {
                                "Sampah & cache sudah bersih."
                            }
                        }
                    },
                    enabled = !isWorking && breakdown.cleanableTrashAndCacheBytes > 0L,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_storage_clear_trash_cache_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteSweep,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Bersihkan Sampah & Cache", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (breakdown.workspaceFilesBytes > 1024L * 1024L && breakdown.canMigrateToPublicDownloads) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isWorking = true
                            val res = StorageCleanupManager.moveWorkspaceFilesToPublicDownloads(context)
                            breakdown = StorageCleanupManager.inspectStorage(context)
                            isWorking = false
                            res.onSuccess { report ->
                                statusMessage = if (report.freedBytes > 0L) {
                                    "${FileFormatters.formatBytes(report.freedBytes)} dipindahkan aman ke /Download/Xplor_Workspace."
                                } else {
                                    "Tidak ada file di Ruang Kerja untuk dipindahkan."
                                }
                            }.onFailure { err ->
                                statusMessage = err.message
                            }
                        }
                    },
                    enabled = !isWorking,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_storage_migrate_workspace_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.DriveFileMove,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Pindahkan File Ruang Kerja ke /Download",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageMetricRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun AiAndAppCheckSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appCheckStatus by AppCheckManager.status.collectAsStateWithLifecycle()
    val offlineFirst by AiRuntimeConfig.offlineFirst.collectAsStateWithLifecycle()

    var showManualTokenSection by remember { mutableStateOf(false) }
    var manualTokenInput by remember { mutableStateOf(AppCheckManager.getManualDebugToken(context)) }

    LaunchedEffect(Unit) {
        AppCheckManager.verifyToken(context, forceRefresh = false)
    }

    val validGreen = Color(0xFF00A86B)
    val warnAmber = Color(0xFFEF6C00)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_ai_appcheck_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AI Offline & Verifikasi App Check",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Berfungsi otomatis di semua HP & instalasi ulang",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Live App Check Token Status Card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (appCheckStatus.isValid) {
                    validGreen.copy(alpha = 0.12f)
                } else {
                    warnAmber.copy(alpha = 0.12f)
                },
                border = BorderStroke(
                    1.dp,
                    if (appCheckStatus.isValid) validGreen.copy(alpha = 0.4f)
                    else warnAmber.copy(alpha = 0.4f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_appcheck_status_banner")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (appCheckStatus.isChecking) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = if (appCheckStatus.isValid) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                contentDescription = null,
                                tint = if (appCheckStatus.isValid) validGreen else warnAmber,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = appCheckStatus.headline,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (appCheckStatus.isValid) validGreen else warnAmber,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    AppCheckManager.verifyToken(context, forceRefresh = true)
                                }
                            },
                            enabled = !appCheckStatus.isChecking,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("settings_appcheck_verify_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Cek", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    Text(
                        text = buildString {
                            append(appCheckStatus.detail)
                            appCheckStatus.expireTimeLabel?.let { exp ->
                                append(" · Aktif s/d $exp")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Offline-First AI Toggle
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { AppCheckManager.setAiOfflineFirst(context, !offlineFirst) }
                    .padding(vertical = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.CloudOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mode AI Offline-First (ML Kit & Analitik Lokal)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (offlineFirst) {
                            "Aktif: OCR PDF/Foto, Pembaca Suara, Spreadsheet, SQLite, Kode/Log, Smart Diff, Arsip, Study Pack, Redaksi & Terjemahan berjalan 100% offline di semua HP."
                        } else {
                            "Hybrid Cloud: Memakai Gemini Cloud lebih dulu dan otomatis cadangan ke AI Offline bila tanpa sinyal."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = offlineFirst,
                    onCheckedChange = { AppCheckManager.setAiOfflineFirst(context, it) },
                    modifier = Modifier.testTag("settings_ai_offline_first_switch")
                )
            }

            HorizontalDivider()

            // Optional Manual Debug Token Section
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showManualTokenSection = !showManualTokenSection }
                    .padding(vertical = 4.dp)
                    .testTag("settings_appcheck_manual_toggle")
            ) {
                Icon(
                    imageVector = Icons.Filled.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Pengaturan Lanjutan App Check (Debug Token Manual)",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (showManualTokenSection) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = showManualTokenSection) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Secara default aplikasi memakai reCAPTCHA Enterprise otomatis agar langsung valid saat dipindahkan ke HP lain. Isi Debug Token di bawah hanya jika Anda ingin override manual.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = manualTokenInput,
                        onValueChange = { manualTokenInput = it },
                        label = { Text("Debug Token Manual (Opsional)") },
                        placeholder = { Text("UUID token dari Firebase Console") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_appcheck_token_input")
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    AppCheckManager.saveManualDebugTokenAndVerify(context, manualTokenInput)
                                }
                            },
                            enabled = !appCheckStatus.isChecking && manualTokenInput.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_appcheck_save_token_btn")
                        ) {
                            Text("Simpan & Aktifkan", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                manualTokenInput = ""
                                scope.launch {
                                    AppCheckManager.resetToAutoRecaptchaAndVerify(context)
                                }
                            },
                            enabled = !appCheckStatus.isChecking,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_appcheck_reset_auto_btn")
                        ) {
                            Text("Auto Semua HP", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}
