package com.example.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material.icons.filled.Workspaces
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.data.FileCategory
import com.example.data.RootSectionType
import com.example.data.ToolbarActionId
import com.example.data.TreeNode
import com.example.ui.i18n.XplorStrings
import com.example.ui.theme.FileTypeColors

fun iconForNode(node: TreeNode): Pair<ImageVector, Color> {
    if (node.isRootSection) {
        return when (node.rootType) {
            RootSectionType.LOCAL_WORKSPACE -> Icons.Filled.Workspaces to FileTypeColors.Storage
            RootSectionType.INTERNAL_STORAGE -> Icons.Filled.Smartphone to FileTypeColors.Storage
            RootSectionType.EXTERNAL_SD -> Icons.Filled.SdStorage to FileTypeColors.SdCard
            RootSectionType.USB_OTG -> Icons.Filled.Usb to Color(0xFF00838F)
            RootSectionType.ROOT_FS -> Icons.Filled.Storage to FileTypeColors.Code
            RootSectionType.RECENT_FILES -> Icons.Filled.Schedule to FileTypeColors.Recent
            RootSectionType.FAVORITES -> Icons.Filled.Favorite to FileTypeColors.Favorite
            RootSectionType.TRASH_BIN -> Icons.Filled.Delete to FileTypeColors.Trash
            RootSectionType.APP_MANAGER -> Icons.Filled.Android to FileTypeColors.Apk
            RootSectionType.SAF_MOUNT -> Icons.Filled.FolderOpen to FileTypeColors.Folder
            RootSectionType.TAILSCALE_DRIVE -> Icons.Filled.VpnLock to Color(0xFF00796B)
            null -> Icons.Filled.Folder to FileTypeColors.Folder
        }
    }
    return iconForCategory(node.category, node.isExpanded)
}

fun iconForCategory(category: FileCategory, isExpanded: Boolean = false): Pair<ImageVector, Color> {
    return when (category) {
        FileCategory.FOLDER -> (if (isExpanded) Icons.Filled.FolderOpen else Icons.Filled.Folder) to FileTypeColors.Folder
        FileCategory.IMAGE -> Icons.Filled.Image to FileTypeColors.Image
        FileCategory.AUDIO -> Icons.Filled.AudioFile to FileTypeColors.Audio
        FileCategory.VIDEO -> Icons.Filled.VideoFile to FileTypeColors.Video
        FileCategory.ARCHIVE -> Icons.Filled.FolderZip to FileTypeColors.Archive
        FileCategory.DOCX -> Icons.Filled.Description to Color(0xFF1A56DB)
        FileCategory.XLSX -> Icons.Filled.Storage to Color(0xFF1E7E34)
        FileCategory.PPTX -> Icons.Filled.Slideshow to Color(0xFFD24726)
        FileCategory.HTML -> Icons.Filled.Code to Color(0xFFE65100)
        FileCategory.DATABASE -> Icons.Filled.Storage to Color(0xFF6A1B9A)
        FileCategory.TEXT -> Icons.Filled.Description to FileTypeColors.Text
        FileCategory.CODE -> Icons.Filled.Code to FileTypeColors.Code
        FileCategory.PDF -> Icons.Filled.PictureAsPdf to FileTypeColors.Pdf
        FileCategory.APK -> Icons.Filled.Android to FileTypeColors.Apk
        FileCategory.OTHER -> Icons.AutoMirrored.Filled.InsertDriveFile to FileTypeColors.Other
    }
}

fun toolbarActionMeta(
    id: ToolbarActionId,
    strings: XplorStrings,
    showHiddenActive: Boolean
): Triple<ImageVector, String, Color> {
    return when (id) {
        ToolbarActionId.COPY -> Triple(Icons.Filled.ContentCopy, strings.copy, FileTypeColors.Storage)
        ToolbarActionId.MOVE -> Triple(Icons.Filled.DriveFileMove, strings.move, FileTypeColors.Folder)
        ToolbarActionId.CLIPBOARD -> Triple(Icons.Filled.ContentPaste, strings.clipboard, FileTypeColors.Text)
        ToolbarActionId.MAKE_ZIP -> Triple(Icons.Filled.FolderZip, strings.makeZip, FileTypeColors.Archive)
        ToolbarActionId.DELETE -> Triple(Icons.Filled.Delete, strings.delete, FileTypeColors.Trash)
        ToolbarActionId.SELECT_ALL -> Triple(Icons.Filled.SelectAll, strings.selectAll, FileTypeColors.Storage)
        ToolbarActionId.NEW_FOLDER -> Triple(Icons.Filled.CreateNewFolder, strings.newFolder, FileTypeColors.Folder)
        ToolbarActionId.NEW_TEXT_FILE -> Triple(Icons.Filled.NoteAdd, strings.newTextFile, FileTypeColors.Text)
        ToolbarActionId.TOGGLE_HIDDEN -> Triple(
            if (showHiddenActive) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
            strings.showHidden,
            FileTypeColors.Code
        )
        ToolbarActionId.SORT -> Triple(Icons.Filled.Sort, strings.sortBy, FileTypeColors.Recent)
        ToolbarActionId.SEARCH -> Triple(Icons.Filled.Search, strings.find, FileTypeColors.Storage)
        ToolbarActionId.SETTINGS -> Triple(Icons.Filled.Settings, strings.configuration, FileTypeColors.SdCard)
        ToolbarActionId.CUSTOMIZE_BUTTONS -> Triple(Icons.Filled.Tune, strings.customizeButtons, FileTypeColors.Apk)
        ToolbarActionId.HISTORY -> Triple(Icons.Filled.History, strings.history, FileTypeColors.Text)
    }
}
