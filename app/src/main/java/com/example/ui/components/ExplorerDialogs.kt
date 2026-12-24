package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SettingsApplications
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material.icons.filled.UploadFile
import com.example.data.ApkInstallerEngine
import com.example.data.ApkPackageMetadata
import com.example.data.AppIconCache
import com.example.data.ArchiveEngine
import com.example.data.InstalledAppDetailedInfo
import com.example.data.ExtensionOpenMode
import com.example.data.FileFormatters
import com.example.data.FileProperties
import com.example.data.NewFileType
import com.example.data.PaneSide
import com.example.data.RootSectionType
import com.example.data.SortBy
import com.example.data.TailscaleDriveRepository
import com.example.data.TreeNode
import com.example.data.UsbOtgStatus
import com.example.data.XplorSettings
import com.example.ui.XplorDialog
import com.example.ui.XplorScreen
import com.example.ui.XplorUiState
import com.example.ui.XplorViewModel
import com.example.ui.i18n.XplorStrings
import com.example.ui.theme.FileTypeColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.io.File

@Composable
fun ExplorerDialogHost(
    state: XplorUiState,
    viewModel: XplorViewModel,
    onMountUsbOtg: (String?) -> Unit = {},
    onRequestInstallPackagesPermission: () -> Unit = {},
    onRequestAllFilesAccess: () -> Unit = {},
    onImportFilesIntoZip: (archivePath: String, targetSubDir: String) -> Unit = { _, _ -> }
) {
    val strings = state.strings
    when (val dialog = state.dialog) {
        null -> Unit
        is XplorDialog.ContextMenu -> {
            ContextMenuBottomSheet(
                node = dialog.node,
                pane = dialog.pane,
                state = state,
                viewModel = viewModel,
                onImportFilesIntoZip = onImportFilesIntoZip
            )
        }
        is XplorDialog.ShowToggles -> {
            ShowSectionsDialog(
                settings = state.settings,
                strings = strings,
                onDismiss = viewModel::dismissDialog,
                onUpdate = viewModel::updateSettings
            )
        }
        is XplorDialog.SortPicker -> {
            SortPickerDialog(
                settings = state.settings,
                strings = strings,
                onDismiss = viewModel::dismissDialog,
                onUpdate = viewModel::updateSettings
            )
        }
        is XplorDialog.CreateFolder -> {
            TextInputDialog(
                title = strings.newFolder,
                label = strings.folderNameHint,
                initialValue = "",
                confirmLabel = strings.create,
                cancelLabel = strings.cancel,
                testTag = "create_folder_dialog",
                onDismiss = viewModel::dismissDialog,
                onConfirm = { name -> viewModel.createFolder(dialog.parentDirPath, name) }
            )
        }
        is XplorDialog.CreateNewFile -> {
            CreateNewFileDialog(
                strings = strings,
                onDismiss = viewModel::dismissDialog,
                onCreate = { type, name, pdfTitle, pdfBody ->
                    viewModel.createTypedFile(dialog.parentDirPath, type, name, pdfTitle, pdfBody)
                }
            )
        }
        is XplorDialog.Rename -> {
            TextInputDialog(
                title = strings.rename,
                label = strings.newNameHint,
                initialValue = dialog.currentName,
                confirmLabel = strings.ok,
                cancelLabel = strings.cancel,
                testTag = "rename_dialog",
                onDismiss = viewModel::dismissDialog,
                onConfirm = { newName -> viewModel.renameItem(dialog.targetPath, newName) }
            )
        }
        is XplorDialog.CreateZip -> {
            TextInputDialog(
                title = strings.makeZip,
                label = strings.zipNameHint,
                initialValue = dialog.defaultName,
                confirmLabel = strings.create,
                cancelLabel = strings.cancel,
                testTag = "create_zip_dialog",
                onDismiss = viewModel::dismissDialog,
                onConfirm = { name ->
                    viewModel.createZip(dialog.sourcePaths, dialog.destDirPath, name)
                }
            )
        }
        is XplorDialog.CreateRar -> {
            TextInputDialog(
                title = strings.makeRar,
                label = "Nama arsip RAR",
                initialValue = dialog.defaultName,
                confirmLabel = strings.create,
                cancelLabel = strings.cancel,
                testTag = "create_rar_dialog",
                onDismiss = viewModel::dismissDialog,
                onConfirm = { name ->
                    viewModel.createRar(dialog.sourcePaths, dialog.destDirPath, name)
                }
            )
        }
        is XplorDialog.About -> {
            AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                title = { Text(strings.aboutMenu) },
                text = { Text(strings.aboutDescription) },
                confirmButton = {
                    TextButton(onClick = viewModel::dismissDialog) { Text(strings.ok) }
                }
            )
        }
        is XplorDialog.Help -> {
            AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                title = { Text(strings.helpMenu) },
                text = { Text(strings.helpBody) },
                confirmButton = {
                    TextButton(onClick = viewModel::dismissDialog) { Text(strings.ok) }
                }
            )
        }
        is XplorDialog.KeyboardShortcuts -> {
            KeyboardShortcutsDialog(
                strings = strings,
                onDismiss = viewModel::dismissDialog
            )
        }
        is XplorDialog.DeleteConfirm -> {
            val isArchiveDelete = dialog.targetPaths.any { it.startsWith("archive://") }
            var moveToTrash by remember(dialog) {
                mutableStateOf(!isArchiveDelete && dialog.useTrash && !state.settings.recycleBinUncheckedByDefault)
            }
            AlertDialog(
                onDismissRequest = viewModel::dismissDialog,
                title = { Text("${strings.deleteTitle} (${dialog.targetPaths.size})") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            when {
                                isArchiveDelete -> "Hapus ${dialog.targetPaths.size} item secara permanen dari dalam arsip ZIP?"
                                moveToTrash -> strings.deleteToTrashMsg
                                else -> strings.deletePermanentMsg
                            }
                        )
                        if (dialog.targetPaths.isNotEmpty()) {
                            val names = dialog.targetPaths.take(3).map { raw ->
                                if (raw.startsWith("archive://")) {
                                    val rel = raw.substringAfter("::", "").trim('/')
                                    rel.substringAfterLast('/').ifBlank { rel.ifBlank { raw } }
                                } else {
                                    File(raw).name
                                }
                            }
                            val more = (dialog.targetPaths.size - names.size).coerceAtLeast(0)
                            val previewText = buildString {
                                append(names.joinToString("\n") { "• $it" })
                                if (more > 0) append("\n• ...dan $more item lainnya")
                            }
                            Text(
                                text = previewText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (dialog.useTrash && !isArchiveDelete) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { moveToTrash = !moveToTrash }
                            ) {
                                Checkbox(
                                    checked = moveToTrash,
                                    onCheckedChange = { moveToTrash = it }
                                )
                                Text(
                                    text = strings.settingsUseTrash,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { viewModel.confirmDelete(dialog.targetPaths, moveToTrash) },
                        modifier = Modifier.testTag("confirm_delete_btn")
                    ) {
                        Text(strings.delete, color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissDialog) {
                        Text(strings.cancel)
                    }
                }
            )
        }
        is XplorDialog.Properties -> {
            PropertiesDialog(
                props = dialog.props,
                strings = strings,
                onDismiss = viewModel::dismissDialog
            )
        }
        is XplorDialog.OpenAsExtension -> {
            OpenAsExtensionBottomSheet(
                fileName = dialog.fileName,
                extension = dialog.extension,
                strings = strings,
                onDismiss = viewModel::dismissDialog,
                onSelectMode = { mode, rememberDefault ->
                    viewModel.openFileAsMode(
                        filePath = dialog.filePath,
                        mode = mode,
                        saveAsDefaultForExt = if (rememberDefault) dialog.extension else null
                    )
                }
            )
        }
        is XplorDialog.UsbOtgSheet -> {
            UsbOtgBottomSheet(
                status = dialog.status,
                strings = strings,
                onDismiss = viewModel::dismissDialog,
                onRefresh = viewModel::openUsbOtgSheet,
                onOpenDirect = viewModel::openOtgDirectPath,
                onMountOtgSaf = { uuid ->
                    viewModel.dismissDialog()
                    onMountUsbOtg(uuid)
                }
            )
        }
        is XplorDialog.ArchivePasswordPrompt -> {
            ArchivePasswordDialog(
                fileName = dialog.fileName,
                errorMessage = dialog.errorMessage,
                strings = strings,
                onDismiss = viewModel::dismissDialog,
                onSubmit = { pwd ->
                    viewModel.submitArchivePassword(dialog, pwd)
                }
            )
        }
        is XplorDialog.AppOptions -> {
            AppOptionsBottomSheet(
                node = dialog.node,
                pane = dialog.pane,
                strings = strings,
                onDismiss = viewModel::dismissDialog,
                onLaunchApp = { pkg -> viewModel.launchInstalledApp(pkg) },
                onBackupApk = { pkg -> viewModel.backupInstalledAppToOppositePane(pkg, dialog.pane) },
                onOpenAppInfo = { pkg -> viewModel.openInstalledAppInfo(pkg) },
                onUninstallApp = { pkg -> viewModel.uninstallInstalledApp(pkg) },
                onShareApk = { path -> viewModel.shareFile(File(path)) }
            )
        }
        is XplorDialog.ApkFileActions -> {
            ApkFileActionsBottomSheet(
                filePath = dialog.filePath,
                fileName = dialog.fileName,
                metadata = dialog.metadata,
                strings = strings,
                onDismiss = viewModel::dismissDialog,
                onInstall = {
                    viewModel.installApkFile(dialog.filePath, onPermissionRequired = onRequestInstallPackagesPermission)
                },
                onInstallPath = { path ->
                    viewModel.installApkFile(path, onPermissionRequired = onRequestInstallPackagesPermission)
                },
                onExtractAab = { deviceAbiOnly ->
                    viewModel.extractAabPackage(dialog.filePath, deviceAbiOnly = deviceAbiOnly)
                },
                onOpenAsZip = {
                    viewModel.dismissDialog()
                    viewModel.openArchiveBrowser(File(dialog.filePath))
                },
                onShare = {
                    viewModel.dismissDialog()
                    viewModel.shareFile(File(dialog.filePath))
                },
                onShowProperties = {
                    viewModel.showProperties(File(dialog.filePath))
                },
                onCommandCopied = { label ->
                    viewModel.showToastMessage("$label disalin ke papan klip")
                },
                onGrantInstallPermission = onRequestInstallPackagesPermission
            )
        }
        is XplorDialog.ShareCopyToFolder -> {
            val quickFolders = remember(dialog.initialFolderPath, state.activePane) {
                viewModel.listQuickFoldersForSharePicker()
            }
            ShareCopyToFolderDialog(
                dialog = dialog,
                quickFolders = quickFolders,
                hasAllFilesAccess = state.hasAllFilesAccess,
                onListSubfolders = { dir -> viewModel.listSubdirectoriesForSharePicker(dir) },
                onCreateSubfolder = { parent, name -> viewModel.createFolderForSharePicker(parent, name) },
                onRequestAllFilesAccess = onRequestAllFilesAccess,
                onConfirmCopy = { destDir -> viewModel.confirmCopySharedToFolder(dialog, destDir) },
                onDismiss = viewModel::dismissDialog
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContextMenuBottomSheet(
    node: TreeNode,
    pane: PaneSide,
    state: XplorUiState,
    viewModel: XplorViewModel,
    onImportFilesIntoZip: (archivePath: String, targetSubDir: String) -> Unit
) {
    val strings = state.strings
    val isSaf = node.path.startsWith("saf://")
    val isArchiveChild = node.path.startsWith("archive://") && node.archiveFilePath != null
    val isTailscaleSetup = node.path == TailscaleDriveRepository.VIRTUAL_TAILSCALE_SETUP_ID ||
        node.id == TailscaleDriveRepository.VIRTUAL_TAILSCALE_SETUP_ID
    val isTailscaleWebApp = node.path.startsWith("tailscale_webapp://")
    val isTailscaleNode = node.path.startsWith("tailscale://") || node.rootType == RootSectionType.TAILSCALE_DRIVE
    val isVirtual = node.path.startsWith("virtual://") || isTailscaleNode || isTailscaleWebApp
    val isTrashRoot = node.rootType == RootSectionType.TRASH_BIN
    val isTrashChild = node.id.startsWith("trash::")
    val realFile = if (!isSaf && !isVirtual && !isArchiveChild) File(node.path) else null
    val isFavorite = node.path in state.settings.favorites
    val isSelected = node.path in state.paneState(pane).selectedPaths

    ModalBottomSheet(
        onDismissRequest = viewModel::dismissDialog,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp)
        ) {
            val (icon, tint) = iconForNode(node)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isArchiveChild && node.archiveFilePath != null) {
                        Text(
                            text = "${File(node.archiveFilePath).name}/${node.archiveEntryPath.orEmpty()}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else if (isTailscaleNode && node.tailscaleSubtitle != null) {
                        Text(
                            text = node.tailscaleSubtitle,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else if (!isVirtual && !isSaf) {
                        Text(
                            text = node.path,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

            if (isTailscaleSetup) {
                ContextActionRow(
                    icon = Icons.Filled.VpnLock,
                    tint = Color(0xFF00796B),
                    label = "Hubungkan Driver Tailscale",
                    onClick = { viewModel.openTailscaleManager() }
                )
                return@Column
            }

            if (isTailscaleWebApp) {
                val pId = node.tailscaleProfileId ?: node.path.removePrefix("tailscale_webapp://")
                ContextActionRow(
                    icon = Icons.Filled.Public,
                    tint = Color(0xFF00796B),
                    label = "Buka Aplikasi Web Driver",
                    onClick = { viewModel.openTailscaleWebApp(pId) }
                )
                ContextActionRow(
                    icon = Icons.Filled.Tune,
                    tint = MaterialTheme.colorScheme.primary,
                    label = "Edit koneksi Tailscale",
                    onClick = { viewModel.openTailscaleManager(pId) }
                )
                return@Column
            }

            if (node.path.startsWith("tailscale://")) {
                val pId = node.tailscaleProfileId
                    ?: TailscaleDriveRepository.parseVirtualPath(node.path)?.first
                val remotePath = node.tailscaleRemotePath
                    ?: TailscaleDriveRepository.parseVirtualPath(node.path)?.second
                    ?: "/"
                val oppositePane = if (pane == PaneSide.LEFT) PaneSide.RIGHT else PaneSide.LEFT

                if (node.isRootSection && pId != null) {
                    ContextActionRow(
                        icon = Icons.Filled.Public,
                        tint = Color(0xFF00796B),
                        label = "Buka Aplikasi Web Driver",
                        onClick = { viewModel.openTailscaleWebApp(pId) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.Refresh,
                        tint = FileTypeColors.Storage,
                        label = "Muat ulang isi",
                        onClick = { viewModel.refreshTailscaleNode(pId, "/") }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.CreateNewFolder,
                        tint = FileTypeColors.Folder,
                        label = strings.newFolder,
                        onClick = { viewModel.openCreateFolderDialog(node.path) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.SelectAll,
                        tint = MaterialTheme.colorScheme.primary,
                        label = strings.markAllFolderContents,
                        onClick = { viewModel.selectAllInsideFolder(node, pane, filesOnly = false) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.Tune,
                        tint = MaterialTheme.colorScheme.primary,
                        label = "Edit koneksi Tailscale",
                        onClick = { viewModel.openTailscaleManager(pId) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.LinkOff,
                        tint = MaterialTheme.colorScheme.error,
                        label = "Hapus dari daftar memori",
                        onClick = {
                            viewModel.dismissDialog()
                            viewModel.deleteTailscaleProfile(pId)
                        }
                    )
                    return@Column
                }

                val paneSelectedTsNodes = state.paneState(pane).selectedPaths
                    .filter { it.startsWith("tailscale://") }
                    .mapNotNull { selPath ->
                        state.paneState(pane).nodes.firstOrNull { (it.path == selPath || it.id == selPath) && !it.isRootSection }
                    }
                val batchNodes = if (paneSelectedTsNodes.isNotEmpty() && (node.path in state.paneState(pane).selectedPaths || paneSelectedTsNodes.size > 1)) {
                    paneSelectedTsNodes
                } else {
                    listOf(node)
                }
                val batchSuffix = if (batchNodes.size > 1) " (${batchNodes.size})" else ""

                if (!node.isDirectory) {
                    ContextActionRow(
                        icon = Icons.Filled.OpenInNew,
                        tint = FileTypeColors.Text,
                        label = "Buka",
                        onClick = {
                            viewModel.dismissDialog()
                            viewModel.openTailscaleFileNode(node)
                        }
                    )
                } else if (pId != null) {
                    ContextActionRow(
                        icon = Icons.Filled.Refresh,
                        tint = FileTypeColors.Storage,
                        label = "Muat ulang isi",
                        onClick = { viewModel.refreshTailscaleNode(pId, remotePath) }
                    )
                }

                ContextActionRow(
                    icon = Icons.Filled.ContentCopy,
                    tint = FileTypeColors.Storage,
                    label = "${strings.copy} ke panel seberang$batchSuffix",
                    onClick = {
                        viewModel.dismissDialog()
                        viewModel.copyTailscaleNodesToPane(batchNodes, oppositePane, deleteSourceAfter = false)
                    }
                )
                ContextActionRow(
                    icon = Icons.Filled.DriveFileMove,
                    tint = FileTypeColors.Folder,
                    label = "${strings.move} ke panel seberang$batchSuffix",
                    onClick = {
                        viewModel.dismissDialog()
                        viewModel.copyTailscaleNodesToPane(batchNodes, oppositePane, deleteSourceAfter = true)
                    }
                )

                if (node.isDirectory) {
                    ContextActionRow(
                        icon = Icons.Filled.CreateNewFolder,
                        tint = FileTypeColors.Folder,
                        label = strings.newFolder,
                        onClick = { viewModel.openCreateFolderDialog(node.path) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.SelectAll,
                        tint = MaterialTheme.colorScheme.primary,
                        label = strings.markAllFolderContents,
                        onClick = { viewModel.selectAllInsideFolder(node, pane, filesOnly = false) }
                    )
                }

                ContextActionRow(
                    icon = Icons.Filled.DriveFileRenameOutline,
                    tint = FileTypeColors.Text,
                    label = strings.rename,
                    onClick = { viewModel.openRenameDialog(node) }
                )
                ContextActionRow(
                    icon = Icons.Filled.Delete,
                    tint = MaterialTheme.colorScheme.error,
                    label = "${strings.delete}$batchSuffix",
                    onClick = { viewModel.openTailscaleDeleteDialog(batchNodes.map { it.path }) }
                )
                ContextActionRow(
                    icon = Icons.Filled.CheckBox,
                    tint = MaterialTheme.colorScheme.primary,
                    label = if (isSelected) strings.unmarkSelect else strings.markSelect,
                    onClick = {
                        viewModel.toggleSelection(node, pane)
                        viewModel.dismissDialog()
                    }
                )
                return@Column
            }

            if (isArchiveChild) {
                val archivePath = node.archiveFilePath.orEmpty()
                val entryRel = node.archiveEntryPath.orEmpty().trim('/')
                val isWritableZip = remember(archivePath) {
                    archivePath.isNotEmpty() && ArchiveEngine.isWritableZipExtension(archivePath)
                }
                val paneSelectedArchiveRels = state.paneState(pane).selectedPaths
                    .filter { it.startsWith("archive://$archivePath::") }
                    .mapNotNull { it.substringAfter("::", "").trim('/').takeIf(String::isNotEmpty) }
                    .toSet()
                val batchRels = if (paneSelectedArchiveRels.isNotEmpty() &&
                    (node.path in state.paneState(pane).selectedPaths || paneSelectedArchiveRels.size > 1)
                ) {
                    paneSelectedArchiveRels
                } else {
                    setOf(entryRel).filter { it.isNotEmpty() }.toSet()
                }
                val batchSuffix = if (batchRels.size > 1) " (${batchRels.size})" else ""
                val targetSubDir = if (node.isDirectory) entryRel else entryRel.substringBeforeLast('/', "")

                if (!node.isDirectory) {
                    ContextActionRow(
                        icon = Icons.Filled.OpenInNew,
                        tint = FileTypeColors.Text,
                        label = "Buka",
                        onClick = { viewModel.openFileNode(node) }
                    )
                }
                ContextActionRow(
                    icon = Icons.Filled.ContentCopy,
                    tint = FileTypeColors.Storage,
                    label = "${strings.copy} / Ekstrak ke panel seberang",
                    onClick = { viewModel.extractInlineArchiveNode(node, toOppositePane = true) }
                )
                ContextActionRow(
                    icon = Icons.Filled.Unarchive,
                    tint = FileTypeColors.Archive,
                    label = "Ekstrak di folder arsip",
                    onClick = { viewModel.extractInlineArchiveNode(node, toOppositePane = false) }
                )
                if (isWritableZip) {
                    ContextActionRow(
                        icon = Icons.Filled.UploadFile,
                        tint = MaterialTheme.colorScheme.primary,
                        label = "Tambah file ke ZIP...",
                        onClick = {
                            viewModel.dismissDialog()
                            onImportFilesIntoZip(archivePath, targetSubDir)
                        }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.CreateNewFolder,
                        tint = FileTypeColors.Folder,
                        label = "Folder baru di ZIP",
                        onClick = {
                            viewModel.openCreateFolderDialog("archive://$archivePath::$targetSubDir")
                        }
                    )
                    if (batchRels.isNotEmpty()) {
                        ContextActionRow(
                            icon = Icons.Filled.Delete,
                            tint = MaterialTheme.colorScheme.error,
                            label = "Hapus dari ZIP$batchSuffix",
                            onClick = { viewModel.openArchiveDeleteConfirm(archivePath, batchRels) }
                        )
                    }
                }
                ContextActionRow(
                    icon = Icons.Filled.CheckBox,
                    tint = MaterialTheme.colorScheme.primary,
                    label = if (isSelected) strings.unmarkSelect else strings.markSelect,
                    onClick = {
                        viewModel.toggleSelection(node, pane)
                        viewModel.dismissDialog()
                    }
                )
                return@Column
            }

            if (node.rootType == RootSectionType.SAF_MOUNT && node.safTreeUri != null) {
                ContextActionRow(
                    icon = Icons.Filled.LinkOff,
                    tint = MaterialTheme.colorScheme.error,
                    label = strings.removeMount,
                    onClick = { viewModel.removeSafMount(node.safTreeUri) }
                )
            }

            if (isSaf && !node.isDirectory && node.safTreeUri != null && node.safDocumentId != null) {
                ContextActionRow(
                    icon = Icons.Filled.OpenInNew,
                    tint = FileTypeColors.Text,
                    label = "Buka",
                    onClick = { viewModel.openFileNode(node) }
                )
                ContextActionRow(
                    icon = Icons.Filled.OpenInNew,
                    tint = MaterialTheme.colorScheme.primary,
                    label = strings.openExternal,
                    onClick = { viewModel.openSafExternal(node) }
                )
                ContextActionRow(
                    icon = Icons.Filled.Share,
                    tint = FileTypeColors.Storage,
                    label = strings.share,
                    onClick = { viewModel.shareSafNode(node) }
                )
                ContextActionRow(
                    icon = Icons.Filled.ContentCopy,
                    tint = FileTypeColors.Storage,
                    label = strings.copy,
                    onClick = { viewModel.copySafNodeToOppositePane(node, pane) }
                )
            }

            if (isTrashRoot) {
                ContextActionRow(
                    icon = Icons.Filled.SelectAll,
                    tint = MaterialTheme.colorScheme.primary,
                    label = strings.markAllTrashContents,
                    onClick = { viewModel.selectAllInsideFolder(node, pane) }
                )
                ContextActionRow(
                    icon = Icons.Filled.DeleteForever,
                    tint = MaterialTheme.colorScheme.error,
                    label = strings.emptyTrash,
                    onClick = viewModel::emptyTrash
                )
            }

            if (isTrashChild && realFile != null) {
                val trashSelectedPaths = state.paneState(pane).selectedPaths
                val trashBatch = if (trashSelectedPaths.isNotEmpty() && node.path in trashSelectedPaths) {
                    trashSelectedPaths.filter { !it.startsWith("virtual://") && File(it).exists() }
                        .ifEmpty { listOf(realFile.absolutePath) }
                } else {
                    listOf(realFile.absolutePath)
                }
                val trashSuffix = if (trashBatch.size > 1) " (${trashBatch.size})" else ""
                ContextActionRow(
                    icon = Icons.Filled.SelectAll,
                    tint = MaterialTheme.colorScheme.primary,
                    label = strings.markAllTrashContents,
                    onClick = { viewModel.selectAllInParentOf(node, pane) }
                )
                ContextActionRow(
                    icon = Icons.Filled.RestoreFromTrash,
                    tint = MaterialTheme.colorScheme.primary,
                    label = strings.restoreItem,
                    onClick = { viewModel.restoreFromTrash(realFile) }
                )
                ContextActionRow(
                    icon = Icons.Filled.DeleteForever,
                    tint = MaterialTheme.colorScheme.error,
                    label = "${strings.delete}$trashSuffix",
                    onClick = { viewModel.confirmDelete(trashBatch, useTrash = false) }
                )
                return@Column
            }

            if (realFile != null) {
                ContextActionRow(
                    icon = Icons.Filled.Info,
                    tint = FileTypeColors.Text,
                    label = strings.showDetails,
                    onClick = { viewModel.showProperties(realFile) }
                )

                if (node.isDirectory) {
                    ContextActionRow(
                        icon = Icons.Filled.SelectAll,
                        tint = MaterialTheme.colorScheme.primary,
                        label = strings.markAllFolderContents,
                        onClick = { viewModel.selectAllInsideFolder(node, pane, filesOnly = false) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.CheckBox,
                        tint = FileTypeColors.Storage,
                        label = strings.markFilesOnlyInFolder,
                        onClick = { viewModel.selectAllInsideFolder(node, pane, filesOnly = true) }
                    )
                }

                ContextActionRow(
                    icon = Icons.AutoMirrored.Filled.CompareArrows,
                    tint = FileTypeColors.Storage,
                    label = if (pane == PaneSide.LEFT) strings.showInRightPane else strings.showInLeftPane,
                    onClick = { viewModel.showInOppositePane(node, pane) }
                )

                if (!node.isRootSection) {
                    val oppositePane = if (pane == PaneSide.LEFT) PaneSide.RIGHT else PaneSide.LEFT
                    val oppositeDir = viewModel.resolveTargetDirectory(oppositePane)
                    val paneSelectedPaths = state.paneState(pane).selectedPaths
                    val batchFiles = if (paneSelectedPaths.isNotEmpty() && (node.path in paneSelectedPaths || paneSelectedPaths.size > 1)) {
                        paneSelectedPaths
                            .filter { !it.startsWith("virtual://") }
                            .map { File(it) }
                            .filter { it.exists() }
                            .ifEmpty { listOf(realFile) }
                    } else {
                        listOf(realFile)
                    }
                    val batchSuffix = if (batchFiles.size > 1) " (${batchFiles.size})" else ""

                    ContextActionRow(
                        icon = Icons.Filled.DriveFileRenameOutline,
                        tint = FileTypeColors.Text,
                        label = strings.rename,
                        onClick = { viewModel.openRenameDialog(node) }
                    )

                    ContextActionRow(
                        icon = Icons.Filled.ContentCopy,
                        tint = FileTypeColors.Storage,
                        label = "${strings.copy}$batchSuffix",
                        onClick = { viewModel.performCopyToPane(batchFiles, oppositePane) }
                    )

                    if (oppositeDir != null) {
                        ContextActionRow(
                            icon = Icons.Filled.DriveFileMove,
                            tint = FileTypeColors.Folder,
                            label = "${strings.move}$batchSuffix",
                            onClick = { viewModel.performMove(batchFiles, oppositeDir) }
                        )
                    }

                    ContextActionRow(
                        icon = Icons.Filled.ContentPaste,
                        tint = FileTypeColors.Code,
                        label = "${strings.copyToClipboard}$batchSuffix",
                        onClick = { viewModel.copyToClipboard(batchFiles, isCut = false) }
                    )

                    if (!node.isDirectory && FileFormatters.isApkPackageFile(realFile.name)) {
                        val isAabFile = FileFormatters.isAabBundleFile(realFile.name)
                        ContextActionRow(
                            icon = Icons.Filled.InstallMobile,
                            tint = FileTypeColors.Apk,
                            label = if (isAabFile) "Instal / Info AAB" else strings.installApk,
                            onClick = { viewModel.openApkActionsSheet(realFile) }
                        )
                        ContextActionRow(
                            icon = Icons.Filled.FolderZip,
                            tint = FileTypeColors.Archive,
                            label = strings.openAsZip,
                            onClick = { viewModel.openArchiveBrowser(realFile) }
                        )
                    } else if (!node.isDirectory && FileFormatters.isSupportedArchive(realFile.name)) {
                        val isWritableZipFile = remember(realFile.name) {
                            ArchiveEngine.isWritableZipExtension(realFile.name)
                        }
                        ContextActionRow(
                            icon = Icons.Filled.FolderZip,
                            tint = FileTypeColors.Archive,
                            label = strings.browseArchive,
                            onClick = { viewModel.openArchiveBrowser(realFile) }
                        )
                        ContextActionRow(
                            icon = Icons.Filled.Unarchive,
                            tint = FileTypeColors.Archive,
                            label = strings.extractArchive,
                            onClick = { viewModel.extractArchive(realFile.absolutePath) }
                        )
                        if (isWritableZipFile) {
                            ContextActionRow(
                                icon = Icons.Filled.UploadFile,
                                tint = MaterialTheme.colorScheme.primary,
                                label = "Tambah file ke ZIP...",
                                onClick = {
                                    viewModel.dismissDialog()
                                    onImportFilesIntoZip(realFile.absolutePath, "")
                                }
                            )
                            ContextActionRow(
                                icon = Icons.Filled.CreateNewFolder,
                                tint = FileTypeColors.Folder,
                                label = "Folder baru di ZIP",
                                onClick = {
                                    viewModel.openCreateFolderDialog("archive://${realFile.absolutePath}::")
                                }
                            )
                        }
                    }

                    ContextActionRow(
                        icon = Icons.Filled.FolderZip,
                        tint = FileTypeColors.Archive,
                        label = "${strings.makeZip}$batchSuffix",
                        onClick = { viewModel.openCreateZipDialog(batchFiles) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.FolderZip,
                        tint = FileTypeColors.Code,
                        label = "${strings.makeRar}$batchSuffix",
                        onClick = { viewModel.openCreateRarDialog(batchFiles) }
                    )

                    ContextActionRow(
                        icon = Icons.Filled.FileCopy,
                        tint = FileTypeColors.Storage,
                        label = strings.duplicate,
                        onClick = { viewModel.duplicateItem(realFile) }
                    )

                    ContextActionRow(
                        icon = Icons.Filled.Delete,
                        tint = MaterialTheme.colorScheme.error,
                        label = "${strings.delete}$batchSuffix",
                        onClick = { viewModel.openDeleteDialog(batchFiles) }
                    )
                }

                if (node.isDirectory) {
                    ContextActionRow(
                        icon = Icons.Filled.CreateNewFolder,
                        tint = FileTypeColors.Folder,
                        label = strings.newFolder,
                        onClick = { viewModel.openCreateFolderDialog(realFile.absolutePath) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.NoteAdd,
                        tint = FileTypeColors.Text,
                        label = strings.newFileTitle,
                        onClick = { viewModel.openCreateNewFileDialog(realFile.absolutePath) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.Search,
                        tint = FileTypeColors.Storage,
                        label = strings.find,
                        onClick = { viewModel.openSearch(realFile.absolutePath) }
                    )
                } else {
                    ContextActionRow(
                        icon = Icons.Filled.Extension,
                        tint = MaterialTheme.colorScheme.primary,
                        label = strings.openAsExtension,
                        onClick = { viewModel.openAsExtensionDialog(realFile) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.Description,
                        tint = FileTypeColors.Code,
                        label = strings.openAsText,
                        onClick = { viewModel.openInTextEditor(realFile) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.OpenInNew,
                        tint = FileTypeColors.Text,
                        label = strings.openExternal,
                        onClick = { viewModel.openExternal(realFile.absolutePath) }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.Share,
                        tint = FileTypeColors.Storage,
                        label = strings.share,
                        onClick = { viewModel.shareFile(realFile) }
                    )
                }

                if (!node.isRootSection) {
                    ContextActionRow(
                        icon = Icons.Filled.CheckBox,
                        tint = MaterialTheme.colorScheme.primary,
                        label = if (isSelected) strings.unmarkSelect else strings.markSelect,
                        onClick = {
                            viewModel.toggleSelection(node, pane)
                            viewModel.dismissDialog()
                        }
                    )
                    ContextActionRow(
                        icon = Icons.Filled.SelectAll,
                        tint = MaterialTheme.colorScheme.tertiary,
                        label = strings.markAllInThisFolder,
                        onClick = { viewModel.selectAllInParentOf(node, pane) }
                    )
                    ContextActionRow(
                        icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        tint = FileTypeColors.Favorite,
                        label = if (isFavorite) strings.removeFromFavorites else strings.addToFavorites,
                        onClick = { viewModel.toggleFavorite(realFile.absolutePath) }
                    )
                    ContextActionRow(
                        icon = if (node.isHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                        tint = FileTypeColors.SdCard,
                        label = if (node.isHidden) strings.unhideItem else strings.hideItem,
                        onClick = { viewModel.toggleHideItem(realFile) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ContextActionRow(
    icon: ImageVector,
    tint: Color,
    label: String,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("ctx_${label.lowercase().replace(' ', '_')}")
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun ShowSectionsDialog(
    settings: XplorSettings,
    strings: XplorStrings,
    onDismiss: () -> Unit,
    onUpdate: ((XplorSettings) -> XplorSettings) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.showSections) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                ShowToggleRow(strings.showHidden, settings.showHiddenFiles) { checked ->
                    onUpdate { it.copy(showHiddenFiles = checked) }
                }
                ShowToggleRow(strings.internalStorage, settings.showInternalStorage) { checked ->
                    onUpdate { it.copy(showInternalStorage = checked) }
                }
                ShowToggleRow(strings.usbOtgSection, settings.showUsbOtg) { checked ->
                    onUpdate { it.copy(showUsbOtg = checked) }
                }
                ShowToggleRow(strings.rootStorage, settings.showRootFs) { checked ->
                    onUpdate { it.copy(showRootFs = checked) }
                }
                ShowToggleRow(strings.recentFiles, settings.showRecentFiles) { checked ->
                    onUpdate { it.copy(showRecentFiles = checked) }
                }
                ShowToggleRow(strings.favorites, settings.showFavorites) { checked ->
                    onUpdate { it.copy(showFavorites = checked) }
                }
                ShowToggleRow(strings.trashBin, settings.showTrashSection) { checked ->
                    onUpdate { it.copy(showTrashSection = checked) }
                }
                ShowToggleRow(strings.appManager, settings.showAppManager) { checked ->
                    onUpdate { it.copy(showAppManager = checked) }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                ShowToggleRow(strings.tailscaleDriveSection, settings.showTailscaleDrive) { checked ->
                    onUpdate { it.copy(showTailscaleDrive = checked) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.ok)
            }
        }
    )
}

@Composable
private fun CreateNewFileDialog(
    strings: XplorStrings,
    onDismiss: () -> Unit,
    onCreate: (NewFileType, String, String, String) -> Unit
) {
    var selectedType by remember { mutableStateOf(NewFileType.DOCX) }
    var fileName by remember { mutableStateOf("${NewFileType.DOCX.defaultBaseName}.${NewFileType.DOCX.extension}") }
    var pdfTitle by remember { mutableStateOf("") }
    var pdfBody by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.newFileTitle) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    NewFileType.entries.forEach { type ->
                        val chipLabel = if (type == NewFileType.VOICE_AI) "Rekaman AI" else type.name
                        FilterChip(
                            selected = selectedType == type,
                            onClick = {
                                val currentBase = fileName.substringBeforeLast('.').ifBlank { type.defaultBaseName }
                                val isDefault = NewFileType.entries.any { it.defaultBaseName == currentBase }
                                selectedType = type
                                fileName = "${if (isDefault) type.defaultBaseName else currentBase}.${type.extension}"
                            },
                            leadingIcon = if (type == NewFileType.VOICE_AI) {
                                {
                                    Icon(
                                        imageVector = Icons.Filled.Mic,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            label = { Text(chipLabel) }
                        )
                    }
                }

                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text(strings.fileNameHint) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_new_file_name_input")
                )

                if (selectedType == NewFileType.VOICE_AI) {
                    Text(
                        text = "Rekam suara baru langsung di Xplor, otomatis diterjemahkan ke Bahasa Indonesia atau bahasa lainnya, dan buat file teks (.TXT / .DOCX).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (selectedType == NewFileType.PDF) {
                    OutlinedTextField(
                        value = pdfTitle,
                        onValueChange = { pdfTitle = it },
                        label = { Text(strings.pdfTitleHint) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pdfBody,
                        onValueChange = { pdfBody = it },
                        label = { Text(strings.pdfBodyHint) },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (fileName.isNotBlank()) {
                        onCreate(selectedType, fileName.trim(), pdfTitle.trim(), pdfBody)
                    }
                },
                enabled = fileName.isNotBlank(),
                modifier = Modifier.testTag("create_new_file_confirm")
            ) {
                Text(strings.create)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}

@Composable
private fun ShowToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp, horizontal = 4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SortPickerDialog(
    settings: XplorSettings,
    strings: XplorStrings,
    onDismiss: () -> Unit,
    onUpdate: ((XplorSettings) -> XplorSettings) -> Unit
) {
    val options = listOf(
        SortBy.NAME to strings.sortName,
        SortBy.EXTENSION to strings.sortExtension,
        SortBy.SIZE to strings.sortSize,
        SortBy.DATE to strings.sortDate
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.settingsSortFiles) },
        text = {
            Column {
                options.forEach { (sortBy, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onUpdate { it.copy(sortBy = sortBy) } }
                            .padding(vertical = 4.dp)
                    ) {
                        RadioButton(
                            selected = settings.sortBy == sortBy,
                            onClick = { onUpdate { it.copy(sortBy = sortBy) } }
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = strings.reverseOrder,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = settings.reverseSort,
                        onCheckedChange = { rev -> onUpdate { it.copy(reverseSort = rev) } }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(strings.ok) }
        }
    )
}

@Composable
private fun TextInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmLabel: String,
    cancelLabel: String,
    testTag: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testTag}_input")
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                enabled = text.isNotBlank(),
                modifier = Modifier.testTag("${testTag}_confirm")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(cancelLabel)
            }
        }
    )
}

@Composable
private fun PropertiesDialog(
    props: FileProperties,
    strings: XplorStrings,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = props.name,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                PropRow(strings.propType, if (props.isDirectory) strings.typeFolder else strings.typeFile)
                PropRow(strings.propPath, props.path, mono = true)
                PropRow(strings.propSize, FileFormatters.formatBytes(props.sizeBytes), mono = true)
                if (props.isDirectory) {
                    PropRow(strings.propContents, "${props.dirCount} folder, ${props.fileCount} file")
                }
                PropRow(strings.propModified, FileFormatters.formatTimestamp(props.lastModified))
                val rwx = buildString {
                    append(if (props.canRead) "r" else "-")
                    append(if (props.canWrite) "w" else "-")
                    append(if (props.canExecute) "x" else "-")
                }
                PropRow(strings.propPermissions, rwx, mono = true)
                if (!props.sha256.isNullOrBlank()) {
                    PropRow(strings.propSha256, props.sha256, mono = true)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(strings.ok) }
        }
    )
}

@Composable
private fun PropRow(label: String, value: String, mono: Boolean = false) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(1.dp))
        Text(
            text = value,
            fontFamily = if (mono) JetBrainsMonoFontFamily else null,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun KeyboardShortcutsDialog(
    strings: XplorStrings,
    onDismiss: () -> Unit
) {
    val shortcuts = listOf(
        "Tab" to strings.swapPanes,
        "Ctrl + C" to strings.copy,
        "Ctrl + X" to strings.cut,
        "Ctrl + V" to strings.pasteHere,
        "Ctrl + F" to strings.find,
        "Ctrl + N" to strings.newFolder,
        "Ctrl + H" to strings.showHidden,
        "Delete" to strings.delete
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Keyboard, contentDescription = null) },
        title = { Text(strings.keyboardShortcuts) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shortcuts.forEach { (key, desc) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = key,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.width(90.dp)
                        )
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(strings.ok) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenAsExtensionBottomSheet(
    fileName: String,
    extension: String,
    strings: XplorStrings,
    onDismiss: () -> Unit,
    onSelectMode: (ExtensionOpenMode, Boolean) -> Unit
) {
    var rememberDefault by remember(extension) { mutableStateOf(false) }

    val modes = listOf(
        Triple(ExtensionOpenMode.TEXT, "Editor Teks", Icons.Filled.Description to FileTypeColors.Text),
        Triple(ExtensionOpenMode.ARCHIVE, "Arsip / Image (ZIP, 7z, RAR, ISO, IMG)", Icons.Filled.FolderZip to FileTypeColors.Archive),
        Triple(ExtensionOpenMode.IMAGE, "Penampil Gambar", Icons.Filled.Image to FileTypeColors.Image),
        Triple(ExtensionOpenMode.AUDIO, "Pemutar Audio", Icons.Filled.AudioFile to FileTypeColors.Audio),
        Triple(ExtensionOpenMode.VIDEO, "Pemutar Video", Icons.Filled.VideoFile to FileTypeColors.Video),
        Triple(ExtensionOpenMode.PDF, "Penampil PDF", Icons.Filled.PictureAsPdf to FileTypeColors.Pdf),
        Triple(ExtensionOpenMode.DOCX, "Editor Dokumen DOCX", Icons.Filled.Description to Color(0xFF1A56DB)),
        Triple(ExtensionOpenMode.SPREADSHEET, "Spreadsheet (XLSX / CSV)", Icons.Filled.Storage to Color(0xFF1E7E34)),
        Triple(ExtensionOpenMode.PPTX, "Presentasi PPTX", Icons.Filled.Slideshow to Color(0xFFD24726)),
        Triple(ExtensionOpenMode.APK_INSTALL, strings.installApk, Icons.Filled.InstallMobile to FileTypeColors.Apk),
        Triple(ExtensionOpenMode.EXTERNAL, strings.openExternal, Icons.Filled.OpenInNew to FileTypeColors.Storage)
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Extension,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.openAsExtension,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (extension.isNotEmpty()) "$fileName (.$extension)" else fileName,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (extension.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { rememberDefault = !rememberDefault }
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Checkbox(
                        checked = rememberDefault,
                        onCheckedChange = { rememberDefault = it },
                        modifier = Modifier.testTag("ext_remember_default_chk")
                    )
                    Text(
                        text = "Simpan sebagai default untuk ekstensi .$extension",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            modes.forEach { (mode, label, iconPair) ->
                ContextActionRow(
                    icon = iconPair.first,
                    tint = iconPair.second,
                    label = label,
                    onClick = { onSelectMode(mode, rememberDefault) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UsbOtgBottomSheet(
    status: UsbOtgStatus,
    strings: XplorStrings,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onOpenDirect: (String) -> Unit,
    onMountOtgSaf: (String?) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Filled.Usb,
                    contentDescription = null,
                    tint = Color(0xFF00838F),
                    modifier = Modifier.size(30.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.usbOtgSection,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (status.hasConnectedDevice) {
                            "${status.volumes.size} volume terpasang · ${status.usbMassStorageDevices.size} perangkat USB"
                        } else {
                            "Hubungkan flashdisk / pembaca kartu USB OTG"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onRefresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Pindai")
                }
            }

            HorizontalDivider()

            if (status.volumes.isEmpty() && status.usbMassStorageDevices.isEmpty()) {
                Text(
                    text = "Belum ada penyimpanan USB OTG yang terdeteksi. Pastikan kabel/adaptor OTG terpasang dan fitur OTG aktif di pengaturan perangkat, lalu ketuk Pindai atau tautkan manual via pemilih sistem Android.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                status.volumes.forEach { vol ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Text(
                                text = vol.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            val spaceMeta = if (vol.freeBytes != null && vol.totalBytes != null) {
                                "Bebas ${FileFormatters.formatBytes(vol.freeBytes)} / ${FileFormatters.formatBytes(vol.totalBytes)}"
                            } else {
                                vol.mountPath ?: "Volume dilepas / butuh izin SAF"
                            }
                            Text(
                                text = spaceMeta,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (vol.isReadable && vol.mountPath != null) {
                                    Button(
                                        onClick = { onOpenDirect(vol.mountPath) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Buka Langsung")
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { onMountOtgSaf(vol.uuid) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (vol.isWritable) "Tautkan SAF" else "Berikan Izin Tulis")
                                }
                            }
                        }
                    }
                }
                if (status.volumes.isEmpty() && status.usbMassStorageDevices.isNotEmpty()) {
                    status.usbMassStorageDevices.forEach { devName ->
                        Text(
                            text = "Perangkat USB terdeteksi: $devName (tunggu sistem Android memasang volume atau ketuk tombol di bawah)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Button(
                onClick = { onMountOtgSaf(status.volumes.firstOrNull()?.uuid) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("usb_otg_mount_saf_btn")
            ) {
                Icon(Icons.Filled.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Tautkan Drive USB OTG via Android")
            }
        }
    }
}

@Composable
fun ArchivePasswordDialog(
    fileName: String,
    errorMessage: String?,
    strings: XplorStrings,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var pwd by remember(fileName) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Arsip Terenkripsi") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Masukkan kata sandi untuk membuka $fileName:",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = pwd,
                    onValueChange = { pwd = it },
                    label = { Text("Kata sandi") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("archive_password_input")
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(pwd) },
                enabled = pwd.isNotEmpty(),
                modifier = Modifier.testTag("archive_password_confirm")
            ) {
                Text(strings.ok)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(strings.cancel) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppOptionsBottomSheet(
    node: TreeNode,
    pane: PaneSide,
    strings: XplorStrings,
    onDismiss: () -> Unit,
    onLaunchApp: (String) -> Unit,
    onBackupApk: (String) -> Unit,
    onOpenAppInfo: (String) -> Unit,
    onUninstallApp: (String) -> Unit,
    onShareApk: (String) -> Unit
) {
    val pkg = node.appPackageName ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    val appIcon by produceState<ImageBitmap?>(initialValue = AppIconCache.peekInstalledAppIcon(pkg), pkg) {
        if (value == null) value = AppIconCache.loadInstalledAppIcon(context, pkg)
    }
    val details by produceState<InstalledAppDetailedInfo?>(initialValue = null, pkg) {
        value = ApkInstallerEngine.inspectInstalledApp(context, pkg)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                if (appIcon != null) {
                    Image(
                        bitmap = appIcon!!,
                        contentDescription = node.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Android,
                        contentDescription = null,
                        tint = FileTypeColors.Apk,
                        modifier = Modifier.size(38.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = details?.appLabel ?: node.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = pkg,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val verLine = buildString {
                        val vName = details?.versionName ?: node.appVersionName
                        if (!vName.isNullOrBlank()) append("v$vName")
                        details?.versionCode?.let { code ->
                            if (isNotEmpty()) append(" ($code)") else append("Build $code")
                        }
                        if (isNotEmpty()) append(" · ")
                        append(FileFormatters.formatBytes(details?.totalSizeBytes ?: node.sizeBytes))
                        if ((details?.splitCount ?: 0) > 0) {
                            append(" · Split (${(details?.splitCount ?: 0) + 1} APK)")
                        }
                    }
                    Text(
                        text = verLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (details != null) {
                val d = details!!
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        val typeLabel = when {
                            d.isUpdatedSystemApp -> "Aplikasi Sistem (Diperbarui)"
                            d.isSystemApp -> "Aplikasi Sistem"
                            else -> "Aplikasi Pengguna"
                        }
                        val sdkLabel = buildString {
                            append("Target SDK ${d.targetSdk}")
                            d.minSdk?.let { append(" · Min SDK $it") }
                        }
                        Text(
                            text = "$typeLabel · $sdkLabel",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Terpasang: ${FileFormatters.formatShortDate(d.firstInstallTime)} · Diperbarui: ${FileFormatters.formatShortDate(d.lastUpdateTime)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = d.apkPath,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            ContextActionRow(
                icon = Icons.Filled.Launch,
                tint = FileTypeColors.Apk,
                label = strings.launchApp,
                onClick = { onLaunchApp(pkg) }
            )
            ContextActionRow(
                icon = Icons.Filled.ContentCopy,
                tint = FileTypeColors.Storage,
                label = strings.backupApkToOpposite,
                onClick = { onBackupApk(pkg) }
            )
            ContextActionRow(
                icon = Icons.Filled.Share,
                tint = FileTypeColors.Text,
                label = strings.share,
                onClick = {
                    onDismiss()
                    onShareApk(node.path)
                }
            )
            ContextActionRow(
                icon = Icons.Filled.SettingsApplications,
                tint = MaterialTheme.colorScheme.primary,
                label = strings.appInfoSettings,
                onClick = { onOpenAppInfo(pkg) }
            )
            ContextActionRow(
                icon = Icons.Filled.Delete,
                tint = MaterialTheme.colorScheme.error,
                label = if (strings.delete == "Hapus") "Copot pemasangan" else "Uninstall",
                onClick = { onUninstallApp(pkg) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApkFileActionsBottomSheet(
    filePath: String,
    fileName: String,
    metadata: ApkPackageMetadata?,
    strings: XplorStrings,
    onDismiss: () -> Unit,
    onInstall: () -> Unit,
    onInstallPath: (String) -> Unit,
    onExtractAab: (deviceAbiOnly: Boolean) -> Unit,
    onOpenAsZip: () -> Unit,
    onShare: () -> Unit,
    onShowProperties: () -> Unit,
    onCommandCopied: (String) -> Unit,
    onGrantInstallPermission: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val isAab = remember(fileName) { FileFormatters.isAabBundleFile(fileName) }
    val canInstall = remember(filePath) { ApkInstallerEngine.canInstallPackages(context) }
    val apkIcon by produceState<ImageBitmap?>(initialValue = AppIconCache.peekApkFileIcon(filePath), filePath) {
        if (value == null && fileName.endsWith(".apk", ignoreCase = true)) {
            value = AppIconCache.loadApkFileIcon(context, filePath)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                if (apkIcon != null) {
                    Image(
                        bitmap = apkIcon!!,
                        contentDescription = fileName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.InstallMobile,
                        contentDescription = null,
                        tint = FileTypeColors.Apk,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = metadata?.appLabel?.takeIf { it.isNotBlank() } ?: fileName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            metadata?.versionName?.takeIf { it.isNotBlank() }?.let { append("v$it") }
                            metadata?.versionCode?.let { code ->
                                if (isNotEmpty()) append(" ($code)")
                            }
                            if (isNotEmpty()) append(" · ")
                            if (isAab) {
                                append("Android App Bundle (.aab) · ")
                            } else if (metadata?.isSplitBundle == true) {
                                append("Split Bundle (${metadata.splitApkCount} APK) · ")
                            }
                            append(FileFormatters.formatBytes(metadata?.fileSizeBytes ?: File(filePath).length()))
                            metadata?.minSdk?.let { append(" · min $it") }
                            metadata?.targetSdk?.let { append(" · SDK $it") }
                            metadata?.packageName?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!canInstall && (!isAab || metadata?.aabInfo?.canDirectInstall == true || metadata?.aabInfo?.siblingInstallables?.isNotEmpty() == true)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = "Izin 'Pasang aplikasi tidak dikenal' belum aktif untuk Xplor. Aktifkan izin terlebih dahulu agar APK dapat dipasang.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        FilledTonalButton(
                            onClick = onGrantInstallPermission,
                            modifier = Modifier.testTag("apk_grant_install_perm_btn")
                        ) {
                            Text("Buka Izin Pemasangan")
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            val aabInfo = metadata?.aabInfo
            if (isAab && aabInfo != null) {
                AabInstallerSheetContent(
                    fileName = fileName,
                    aabInfo = aabInfo,
                    openAsZipLabel = strings.openAsZip,
                    onInstallDirect = onInstall,
                    onInstallSibling = { pkg -> onInstallPath(pkg.path) },
                    onExtractAll = { onExtractAab(false) },
                    onExtractDeviceAbi = { onExtractAab(true) },
                    onOpenAsZip = onOpenAsZip,
                    onCommandCopied = onCommandCopied
                )
            } else if (isAab) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Memeriksa struktur Android App Bundle...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                ) {
                    Button(
                        onClick = onInstall,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("apk_install_primary_btn")
                    ) {
                        Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.installApk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(
                        onClick = onOpenAsZip,
                        modifier = Modifier.testTag("apk_open_as_zip_btn")
                    ) {
                        Icon(Icons.Filled.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.openAsZip, maxLines = 1)
                    }
                }
            }

            ContextActionRow(
                icon = Icons.Filled.Share,
                tint = FileTypeColors.Storage,
                label = strings.share,
                onClick = onShare
            )
            ContextActionRow(
                icon = Icons.Filled.Info,
                tint = FileTypeColors.Text,
                label = strings.showDetails,
                onClick = onShowProperties
            )
        }
    }
}


