package com.example.data

import androidx.compose.runtime.Immutable

enum class PaneSide { LEFT, RIGHT }

enum class SortBy { NAME, EXTENSION, SIZE, DATE }

enum class FolderSortBy { NAME, DATE, SIZE }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class AppLanguage { INDONESIAN, ENGLISH }

enum class PaneLayoutMode { AUTOMATIC, ASYMMETRIC, EQUAL_SPLIT }

enum class FileCategory {
    FOLDER, IMAGE, AUDIO, VIDEO, ARCHIVE, DOCX, XLSX, PPTX, HTML, DATABASE, TEXT, CODE, PDF, APK, OTHER
}

enum class NewFileType(val extension: String, val defaultBaseName: String) {
    DOCX("docx", "dokumen"),
    VOICE_AI("m4a", "rekaman_suara"),
    XLSX("xlsx", "spreadsheet"),
    PPTX("pptx", "presentasi"),
    PDF("pdf", "laporan"),
    CSV("csv", "data"),
    JSON("json", "data"),
    RAR("rar", "arsip"),
    TXT("txt", "catatan")
}

enum class RootSectionType {
    LOCAL_WORKSPACE,
    INTERNAL_STORAGE,
    EXTERNAL_SD,
    USB_OTG,
    ROOT_FS,
    RECENT_FILES,
    FAVORITES,
    TRASH_BIN,
    APP_MANAGER,
    SAF_MOUNT,
    TAILSCALE_DRIVE
}

enum class ExtensionOpenMode {
    TEXT,
    ARCHIVE,
    IMAGE,
    AUDIO,
    VIDEO,
    PDF,
    DOCX,
    SPREADSHEET,
    PPTX,
    APK_INSTALL,
    EXTERNAL
}

enum class ToolbarActionId {
    COPY,
    MOVE,
    CLIPBOARD,
    MAKE_ZIP,
    DELETE,
    SELECT_ALL,
    NEW_FOLDER,
    NEW_TEXT_FILE,
    TOGGLE_HIDDEN,
    SORT,
    SEARCH,
    SETTINGS,
    CUSTOMIZE_BUTTONS,
    HISTORY
}

@Immutable
data class TreeNode(
    val id: String,
    val name: String,
    val path: String,
    val parentPath: String?,
    val depth: Int,
    val isDirectory: Boolean,
    val isRootSection: Boolean = false,
    val rootType: RootSectionType? = null,
    val isExpanded: Boolean = false,
    val sizeBytes: Long = 0L,
    val lastModified: Long = 0L,
    val childDirCount: Int = 0,
    val childFileCount: Int = 0,
    val freeSpaceBytes: Long? = null,
    val totalSpaceBytes: Long? = null,
    val isHidden: Boolean = false,
    val category: FileCategory = if (isDirectory) FileCategory.FOLDER else FileCategory.OTHER,
    val isReadOnly: Boolean = false,
    val isRestrictedEmpty: Boolean = false,
    val safTreeUri: String? = null,
    val safDocumentId: String? = null,
    val isArchiveRoot: Boolean = false,
    val archiveFilePath: String? = null,
    val archiveEntryPath: String? = null,
    val archiveEntryInfo: ArchiveEntryInfo? = null,
    val tailscaleProfileId: String? = null,
    val tailscaleRemotePath: String? = null,
    val tailscaleSubtitle: String? = null,
    val appPackageName: String? = null,
    val appVersionName: String? = null
)

@Immutable
data class MountedSafFolder(
    val treeUri: String,
    val displayName: String
)

@Immutable
data class XplorSettings(
    val showHiddenFiles: Boolean = false,
    val showFolderDetails: Boolean = true,
    val sortBy: SortBy = SortBy.EXTENSION,
    val folderSortBy: FolderSortBy = FolderSortBy.NAME,
    val reverseSort: Boolean = false,
    val textEncoding: String = "UTF-8",
    val vibrateOnComplete: Boolean = true,
    val itemHeightPercent: Int = 115,
    val fontScalePercent: Int = 100,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val rememberLastPath: Boolean = true,
    val askToExit: Boolean = true,
    val useTrashBin: Boolean = true,
    val language: AppLanguage = AppLanguage.INDONESIAN,
    val showClipboardBar: Boolean = true,
    // Root section visibility toggles ("Tampilkan" menu)
    val showInternalStorage: Boolean = true,
    val showUsbOtg: Boolean = true,
    val showRootFs: Boolean = false,
    val showRecentFiles: Boolean = true,
    val showFavorites: Boolean = true,
    val showTrashSection: Boolean = true,
    val showAppManager: Boolean = true,
    val showTailscaleDrive: Boolean = true,
    // Power-user Tweaks
    val showContextButton: Boolean = false,
    val enableListAnimations: Boolean = true,
    val recycleBinUncheckedByDefault: Boolean = false,
    val showFullDate: Boolean = false,
    val showDateOnFolders: Boolean = false,
    val showPathOnFavorites: Boolean = true,
    val hidePathBar: Boolean = false,
    val portraitLayout: PaneLayoutMode = PaneLayoutMode.AUTOMATIC,
    val landscapeLayout: PaneLayoutMode = PaneLayoutMode.AUTOMATIC,
    val buttonColumns: Int = 1,
    val singlePaneMode: Boolean = false,
    val disablePaneSwitchGesture: Boolean = false,
    val showMediaThumbnails: Boolean = true,
    val openApkAsZip: Boolean = false,
    val supportSplitApk: Boolean = true,
    val recentFilesLimit: Int = 20,
    val enabledToolbarActions: List<ToolbarActionId> = ToolbarActionId.entries,
    val favorites: Set<String> = emptySet(),
    val historyPaths: List<String> = emptyList(),
    val mountedSafFolders: List<MountedSafFolder> = emptyList(),
    val extensionAssociations: Map<String, String> = emptyMap(),
    val lastLeftPath: String? = null,
    val lastRightPath: String? = null,
    val lastActivePane: PaneSide = PaneSide.LEFT,
    val lastLeftExpandedPaths: Set<String> = emptySet(),
    val lastRightExpandedPaths: Set<String> = emptySet(),
    val lastLeftScrollIndex: Int = 0,
    val lastLeftScrollOffset: Int = 0,
    val lastRightScrollIndex: Int = 0,
    val lastRightScrollOffset: Int = 0
)

@Immutable
data class ClipboardState(
    val sourcePaths: List<String>,
    val isCut: Boolean
)

@Immutable
data class FileProperties(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val dirCount: Int,
    val fileCount: Int,
    val lastModified: Long,
    val canRead: Boolean,
    val canWrite: Boolean,
    val canExecute: Boolean,
    val sha256: String?
)

@Immutable
data class SearchResultItem(
    val name: String,
    val path: String,
    val parentPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val category: FileCategory
)
