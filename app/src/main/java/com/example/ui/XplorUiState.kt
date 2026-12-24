package com.example.ui

import androidx.compose.runtime.Immutable
import com.example.data.ApkPackageMetadata
import com.example.data.ArchiveListing
import com.example.data.ClipboardState
import com.example.data.DocParagraph
import com.example.data.FileProperties
import com.example.data.PaneSide
import com.example.data.SearchResultItem
import com.example.data.SheetData
import com.example.data.SlideData
import com.example.data.TreeNode
import com.example.data.UsbOtgStatus
import com.example.data.XplorSettings
import com.example.ui.i18n.XplorStrings
import com.example.ui.i18n.xplorStringsFor

@Immutable
data class PaneState(
    val expandedPaths: Set<String> = emptySet(),
    val focusedPath: String = "",
    val selectedPaths: Set<String> = emptySet(),
    val nodes: List<TreeNode> = emptyList(),
    val filterQuery: String = "",
    val isFilterVisible: Boolean = false,
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
    val scrollRestoreVersion: Int = 0,
    val pendingScrollToPath: String? = null
)

sealed interface XplorScreen {
    data object Explorer : XplorScreen
    data object Settings : XplorScreen
    data object Tweaks : XplorScreen
    data object CustomizeButtons : XplorScreen
    data object History : XplorScreen
    data class Search(val rootPath: String) : XplorScreen
    data class TextEditor(
        val filePath: String,
        val fileName: String,
        val initialContent: String
    ) : XplorScreen
    data class DocxEditor(
        val filePath: String,
        val fileName: String,
        val initialParagraphs: List<DocParagraph>
    ) : XplorScreen
    data class SpreadsheetEditor(
        val filePath: String,
        val fileName: String,
        val sheets: List<SheetData>
    ) : XplorScreen
    data class PptxEditor(
        val filePath: String,
        val fileName: String,
        val slides: List<SlideData>
    ) : XplorScreen
    data class PdfViewer(
        val filePath: String,
        val fileName: String
    ) : XplorScreen
    data class AudioPlayer(
        val playlist: List<String>,
        val initialIndex: Int
    ) : XplorScreen
    data class VideoPlayer(
        val playlist: List<String>,
        val initialIndex: Int
    ) : XplorScreen
    data class PhotoGallery(
        val galleryPaths: List<String>,
        val initialIndex: Int
    ) : XplorScreen
    data class ArchiveBrowser(
        val filePath: String,
        val fileName: String,
        val listing: ArchiveListing,
        val password: String? = null
    ) : XplorScreen
    data class TailscaleManager(
        val editProfileId: String? = null
    ) : XplorScreen
    data class TailscaleWebApp(
        val profileId: String,
        val initialUrl: String
    ) : XplorScreen
    data class AiVoiceRecorder(
        val parentDirPath: String,
        val initialBaseName: String = "",
        val existingAudioPath: String? = null
    ) : XplorScreen
}

sealed interface XplorDialog {
    data class ContextMenu(val node: TreeNode, val pane: PaneSide) : XplorDialog
    data object ShowToggles : XplorDialog
    data object SortPicker : XplorDialog
    data object About : XplorDialog
    data object Help : XplorDialog
    data object KeyboardShortcuts : XplorDialog
    data class CreateFolder(val parentDirPath: String) : XplorDialog
    data class CreateNewFile(val parentDirPath: String) : XplorDialog
    data class Rename(val targetPath: String, val currentName: String) : XplorDialog
    data class CreateZip(val sourcePaths: List<String>, val destDirPath: String, val defaultName: String) : XplorDialog
    data class CreateRar(val sourcePaths: List<String>, val destDirPath: String, val defaultName: String) : XplorDialog
    data class DeleteConfirm(val targetPaths: List<String>, val useTrash: Boolean) : XplorDialog
    data class Properties(val props: FileProperties) : XplorDialog
    data class OpenAsExtension(
        val filePath: String,
        val fileName: String,
        val extension: String
    ) : XplorDialog
    data class UsbOtgSheet(val status: UsbOtgStatus) : XplorDialog
    data class ArchivePasswordPrompt(
        val filePath: String,
        val fileName: String,
        val errorMessage: String? = null,
        val expandInlineInPane: PaneSide? = null
    ) : XplorDialog
    data class AppOptions(val node: TreeNode, val pane: PaneSide) : XplorDialog
    data class ApkFileActions(
        val filePath: String,
        val fileName: String,
        val metadata: ApkPackageMetadata? = null
    ) : XplorDialog
    data class ShareCopyToFolder(
        val uris: List<android.net.Uri>,
        val filePreviews: List<Pair<String, Long>> = emptyList(),
        val sharedText: String? = null,
        val sharedSubject: String? = null,
        val initialFolderPath: String
    ) : XplorDialog
}

@Immutable
data class SearchUiState(
    val rootPath: String = "",
    val query: String = "",
    val isSearching: Boolean = false,
    val results: List<SearchResultItem> = emptyList()
)

@Immutable
data class TransferProgressState(
    val transferId: Long,
    val operationLabel: String,
    val destinationName: String,
    val currentFileName: String,
    val completedFiles: Int,
    val totalFiles: Int,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val elapsedMs: Long,
    val etaMs: Long,
    val isMinimized: Boolean = false,
    val isCompleted: Boolean = false
) {
    val progressFraction: Float
        get() = when {
            isCompleted -> 1f
            totalBytes > 0L -> (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            totalFiles > 0 -> (completedFiles.toFloat() / totalFiles.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    val percent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
}

@Immutable
data class XplorUiState(
    val leftPane: PaneState = PaneState(),
    val rightPane: PaneState = PaneState(),
    val activePane: PaneSide = PaneSide.LEFT,
    val settings: XplorSettings = XplorSettings(),
    val clipboard: ClipboardState? = null,
    val screen: XplorScreen = XplorScreen.Explorer,
    val dialog: XplorDialog? = null,
    val isBusy: Boolean = false,
    val busyMessage: String? = null,
    val hasAllFilesAccess: Boolean = true,
    val transferProgress: TransferProgressState? = null,
    val searchState: SearchUiState = SearchUiState(),
    val snackbarMessage: String? = null
) {
    val strings: XplorStrings
        get() = xplorStringsFor(settings.language)

    fun paneState(side: PaneSide): PaneState = when (side) {
        PaneSide.LEFT -> leftPane
        PaneSide.RIGHT -> rightPane
    }

    val currentPaneState: PaneState
        get() = paneState(activePane)

    val oppositePane: PaneSide
        get() = if (activePane == PaneSide.LEFT) PaneSide.RIGHT else PaneSide.LEFT

    val oppositePaneState: PaneState
        get() = paneState(oppositePane)
}
