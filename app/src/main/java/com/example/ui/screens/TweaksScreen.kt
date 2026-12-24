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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.PaneLayoutMode
import com.example.data.XplorSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TweaksScreen(
    settings: XplorSettings,
    onUpdate: ((XplorSettings) -> XplorSettings) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("Tweaks", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("tweaks_back_btn")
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
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Power-user tweaks for customizing file tree behavior, dual-pane layout, and gestures.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            item {
                TweakSwitchCard(
                    title = "Context button",
                    subtitle = "Show a compact action button on file rows to open the context menu.",
                    checked = settings.showContextButton,
                    testTag = "tweak_context_button",
                    onCheckedChange = { v -> onUpdate { it.copy(showContextButton = v) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "List animations",
                    subtitle = "Enable smooth item placement animations in file tree lists.",
                    checked = settings.enableListAnimations,
                    testTag = "tweak_list_animations",
                    onCheckedChange = { v -> onUpdate { it.copy(enableListAnimations = v) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "Recycle bin unchecked",
                    subtitle = "By default uncheck 'Use Recycle bin' option when deleting files.",
                    checked = settings.recycleBinUncheckedByDefault,
                    testTag = "tweak_recycle_unchecked",
                    onCheckedChange = { v -> onUpdate { it.copy(recycleBinUncheckedByDefault = v) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "Show full date",
                    subtitle = "Show full date and time on files, including year and seconds.",
                    checked = settings.showFullDate,
                    testTag = "tweak_full_date",
                    onCheckedChange = { v -> onUpdate { it.copy(showFullDate = v) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "Show date on folders",
                    subtitle = "Display modification date/time on folder rows as well.",
                    checked = settings.showDateOnFolders,
                    testTag = "tweak_date_folders",
                    onCheckedChange = { v -> onUpdate { it.copy(showDateOnFolders = v) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "Show path on favorites",
                    subtitle = "Display the full directory path on items inside Favorites.",
                    checked = settings.showPathOnFavorites,
                    testTag = "tweak_path_favorites",
                    onCheckedChange = { v -> onUpdate { it.copy(showPathOnFavorites = v) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "Hide path bar",
                    subtitle = "Hide the top breadcrumb path header inside each pane for extra list space.",
                    checked = settings.hidePathBar,
                    testTag = "tweak_hide_path_bar",
                    onCheckedChange = { v -> onUpdate { it.copy(hidePathBar = v) } }
                )
            }

            item {
                val layoutOptions = listOf(
                    PaneLayoutMode.AUTOMATIC to "Automatic",
                    PaneLayoutMode.ASYMMETRIC to "Asymmetric (68/32)",
                    PaneLayoutMode.EQUAL_SPLIT to "Balanced (50/50)"
                )
                TweakDropdownCard(
                    title = "Portrait layout",
                    subtitle = "Pane split proportion when holding device vertically.",
                    selectedLabel = layoutOptions.first { it.first == settings.portraitLayout }.second,
                    options = layoutOptions.map { it.second },
                    testTag = "tweak_portrait_layout",
                    onSelectIndex = { idx -> onUpdate { it.copy(portraitLayout = layoutOptions[idx].first) } }
                )
            }

            item {
                val layoutOptions = listOf(
                    PaneLayoutMode.AUTOMATIC to "Automatic",
                    PaneLayoutMode.EQUAL_SPLIT to "Balanced (50/50)",
                    PaneLayoutMode.ASYMMETRIC to "Asymmetric (65/35)"
                )
                TweakDropdownCard(
                    title = "Landscape layout",
                    subtitle = "Pane split proportion on wide screens or landscape orientation.",
                    selectedLabel = layoutOptions.first { it.first == settings.landscapeLayout }.second,
                    options = layoutOptions.map { it.second },
                    testTag = "tweak_landscape_layout",
                    onSelectIndex = { idx -> onUpdate { it.copy(landscapeLayout = layoutOptions[idx].first) } }
                )
            }

            item {
                val colOptions = listOf(1 to "Default (1 column)", 2 to "2 columns")
                TweakDropdownCard(
                    title = "Button columns",
                    subtitle = "Number of buttons in one row in the center action bar.",
                    selectedLabel = colOptions.first { it.first == settings.buttonColumns }.second,
                    options = colOptions.map { it.second },
                    testTag = "tweak_button_columns",
                    onSelectIndex = { idx -> onUpdate { it.copy(buttonColumns = colOptions[idx].first) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "Single pane",
                    subtitle = "Show only the active pane alongside the action toolbar.",
                    checked = settings.singlePaneMode,
                    testTag = "tweak_single_pane",
                    onCheckedChange = { v -> onUpdate { it.copy(singlePaneMode = v) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "Disable gesture for pane switch",
                    subtitle = "Disable horizontal swipe gesture for switching between left and right panes.",
                    checked = settings.disablePaneSwitchGesture,
                    testTag = "tweak_disable_gesture",
                    onCheckedChange = { v -> onUpdate { it.copy(disablePaneSwitchGesture = v) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "Media thumbnails",
                    subtitle = "Display live preview thumbnails for local image files in the tree.",
                    checked = settings.showMediaThumbnails,
                    testTag = "tweak_media_thumbnails",
                    onCheckedChange = { v -> onUpdate { it.copy(showMediaThumbnails = v) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "Buka APK sebagai ZIP",
                    subtitle = "Buka file .apk/.apks/.apkm/.aab sebagai arsip ZIP saat diketuk (nonaktif = pasang / info paket).",
                    checked = settings.openApkAsZip,
                    testTag = "tweak_open_apk_as_zip",
                    onCheckedChange = { v -> onUpdate { it.copy(openApkAsZip = v) } }
                )
            }

            item {
                TweakSwitchCard(
                    title = "Dukungan Split APK (APKS / APKM / XAPK)",
                    subtitle = "Pasang paket multi-APK terpisah sekaligus dan cadangkan aplikasi split menjadi .apks.",
                    checked = settings.supportSplitApk,
                    testTag = "tweak_support_split_apk",
                    onCheckedChange = { v -> onUpdate { it.copy(supportSplitApk = v) } }
                )
            }

            item {
                val limits = listOf(10, 20, 30, 50)
                TweakDropdownCard(
                    title = "Recent files",
                    subtitle = "Number of recent files to show in the list.",
                    selectedLabel = settings.recentFilesLimit.toString(),
                    options = limits.map { it.toString() },
                    testTag = "tweak_recent_limit",
                    onSelectIndex = { idx -> onUpdate { it.copy(recentFilesLimit = limits[idx]) } }
                )
            }
        }
    }
}

@Composable
private fun TweakSwitchCard(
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
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

@Composable
private fun TweakDropdownCard(
    title: String,
    subtitle: String,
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
                    options.forEachIndexed { idx, label ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                expanded = false
                                onSelectIndex(idx)
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
