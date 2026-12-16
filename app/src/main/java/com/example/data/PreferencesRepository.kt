package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.xplorDataStore: DataStore<Preferences> by preferencesDataStore(name = "xplor_settings")

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val SHOW_HIDDEN = booleanPreferencesKey("show_hidden")
        val SHOW_FOLDER_DETAILS = booleanPreferencesKey("show_folder_details")
        val SORT_BY = stringPreferencesKey("sort_by")
        val FOLDER_SORT_BY = stringPreferencesKey("folder_sort_by")
        val REVERSE_SORT = booleanPreferencesKey("reverse_sort")
        val TEXT_ENCODING = stringPreferencesKey("text_encoding")
        val VIBRATE = booleanPreferencesKey("vibrate_on_complete")
        val ITEM_HEIGHT = intPreferencesKey("item_height_percent")
        val FONT_SCALE = intPreferencesKey("font_scale_percent")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val REMEMBER_LAST_PATH = booleanPreferencesKey("remember_last_path")
        val ASK_TO_EXIT = booleanPreferencesKey("ask_to_exit")
        val USE_TRASH = booleanPreferencesKey("use_trash_bin")
        val LANGUAGE = stringPreferencesKey("language")
        val SHOW_CLIPBOARD_BAR = booleanPreferencesKey("show_clipboard_bar")
        val SHOW_INTERNAL_STORAGE = booleanPreferencesKey("show_internal_storage")
        val SHOW_USB_OTG = booleanPreferencesKey("show_usb_otg")
        val SHOW_ROOT_FS = booleanPreferencesKey("show_root_fs_v2")
        val SHOW_RECENT_FILES = booleanPreferencesKey("show_recent_files")
        val SHOW_FAVORITES = booleanPreferencesKey("show_favorites")
        val SHOW_TRASH_SECTION = booleanPreferencesKey("show_trash_section")
        val SHOW_APP_MANAGER = booleanPreferencesKey("show_app_manager")
        val SHOW_TAILSCALE_DRIVE = booleanPreferencesKey("show_tailscale_drive")
        // Tweaks
        val SHOW_CONTEXT_BUTTON = booleanPreferencesKey("show_context_button")
        val ENABLE_LIST_ANIMATIONS = booleanPreferencesKey("enable_list_animations")
        val RECYCLE_BIN_UNCHECKED = booleanPreferencesKey("recycle_bin_unchecked")
        val SHOW_FULL_DATE = booleanPreferencesKey("show_full_date")
        val SHOW_DATE_ON_FOLDERS = booleanPreferencesKey("show_date_on_folders")
        val SHOW_PATH_ON_FAVORITES = booleanPreferencesKey("show_path_on_favorites")
        val HIDE_PATH_BAR = booleanPreferencesKey("hide_path_bar")
        val PORTRAIT_LAYOUT = stringPreferencesKey("portrait_layout")
        val LANDSCAPE_LAYOUT = stringPreferencesKey("landscape_layout")
        val BUTTON_COLUMNS = intPreferencesKey("button_columns")
        val SINGLE_PANE_MODE = booleanPreferencesKey("single_pane_mode")
        val DISABLE_PANE_GESTURE = booleanPreferencesKey("disable_pane_gesture")
        val SHOW_MEDIA_THUMBNAILS = booleanPreferencesKey("show_media_thumbnails")
        val OPEN_APK_AS_ZIP = booleanPreferencesKey("open_apk_as_zip")
        val SUPPORT_SPLIT_APK = booleanPreferencesKey("support_split_apk")
        val RECENT_FILES_LIMIT = intPreferencesKey("recent_files_limit")
        val ENABLED_TOOLBAR_ACTIONS = stringPreferencesKey("enabled_toolbar_actions")
        val FAVORITES = stringSetPreferencesKey("favorites_set")
        val HISTORY = stringPreferencesKey("history_paths")
        val SAF_MOUNTS = stringPreferencesKey("mounted_saf_folders")
        val EXTENSION_ASSOCIATIONS = stringPreferencesKey("extension_associations")
        val LAST_LEFT_PATH = stringPreferencesKey("last_left_path")
        val LAST_RIGHT_PATH = stringPreferencesKey("last_right_path")
        val LAST_ACTIVE_PANE = stringPreferencesKey("last_active_pane")
        val LAST_LEFT_EXPANDED = stringSetPreferencesKey("last_left_expanded_paths")
        val LAST_RIGHT_EXPANDED = stringSetPreferencesKey("last_right_expanded_paths")
        val LAST_LEFT_SCROLL_INDEX = intPreferencesKey("last_left_scroll_index")
        val LAST_LEFT_SCROLL_OFFSET = intPreferencesKey("last_left_scroll_offset")
        val LAST_RIGHT_SCROLL_INDEX = intPreferencesKey("last_right_scroll_index")
        val LAST_RIGHT_SCROLL_OFFSET = intPreferencesKey("last_right_scroll_offset")
    }

    val settingsFlow: Flow<XplorSettings> = context.xplorDataStore.data.map { prefs ->
        val toolbarRaw = prefs[Keys.ENABLED_TOOLBAR_ACTIONS]
        val enabledActions = if (toolbarRaw.isNullOrBlank()) {
            ToolbarActionId.entries
        } else {
            toolbarRaw.split(",").mapNotNull { token ->
                ToolbarActionId.entries.firstOrNull { it.name == token }
            }.ifEmpty { ToolbarActionId.entries }
        }

        val historyRaw = prefs[Keys.HISTORY].orEmpty()
        val historyList = if (historyRaw.isBlank()) {
            emptyList()
        } else {
            historyRaw.split("\n").filter { it.isNotBlank() }
        }

        val safRaw = prefs[Keys.SAF_MOUNTS].orEmpty()
        val safFolders = if (safRaw.isBlank()) {
            emptyList()
        } else {
            safRaw.split("\n").mapNotNull { line ->
                val idx = line.indexOf('|')
                if (idx > 0 && idx < line.lastIndex) {
                    MountedSafFolder(
                        treeUri = line.substring(0, idx),
                        displayName = line.substring(idx + 1)
                    )
                } else null
            }
        }

        val extAssocRaw = prefs[Keys.EXTENSION_ASSOCIATIONS].orEmpty()
        val extAssocMap = if (extAssocRaw.isBlank()) {
            emptyMap()
        } else {
            buildMap {
                extAssocRaw.split("\n").forEach { line ->
                    val idx = line.indexOf('=')
                    if (idx > 0 && idx < line.lastIndex) {
                        val ext = line.substring(0, idx).trim().lowercase()
                        val mode = line.substring(idx + 1).trim()
                        if (ext.isNotEmpty() && mode.isNotEmpty()) put(ext, mode)
                    }
                }
            }
        }

        XplorSettings(
            showHiddenFiles = prefs[Keys.SHOW_HIDDEN] ?: false,
            showFolderDetails = prefs[Keys.SHOW_FOLDER_DETAILS] ?: true,
            sortBy = prefs[Keys.SORT_BY]?.let { name ->
                SortBy.entries.firstOrNull { it.name == name }
            } ?: SortBy.EXTENSION,
            folderSortBy = prefs[Keys.FOLDER_SORT_BY]?.let { name ->
                FolderSortBy.entries.firstOrNull { it.name == name }
            } ?: FolderSortBy.NAME,
            reverseSort = prefs[Keys.REVERSE_SORT] ?: false,
            textEncoding = prefs[Keys.TEXT_ENCODING] ?: "UTF-8",
            vibrateOnComplete = prefs[Keys.VIBRATE] ?: true,
            itemHeightPercent = prefs[Keys.ITEM_HEIGHT] ?: 115,
            fontScalePercent = prefs[Keys.FONT_SCALE] ?: 100,
            themeMode = prefs[Keys.THEME_MODE]?.let { name ->
                ThemeMode.entries.firstOrNull { it.name == name }
            } ?: ThemeMode.SYSTEM,
            rememberLastPath = prefs[Keys.REMEMBER_LAST_PATH] ?: true,
            askToExit = prefs[Keys.ASK_TO_EXIT] ?: true,
            useTrashBin = prefs[Keys.USE_TRASH] ?: true,
            language = prefs[Keys.LANGUAGE]?.let { name ->
                AppLanguage.entries.firstOrNull { it.name == name }
            } ?: AppLanguage.INDONESIAN,
            showClipboardBar = prefs[Keys.SHOW_CLIPBOARD_BAR] ?: true,
            showInternalStorage = prefs[Keys.SHOW_INTERNAL_STORAGE] ?: true,
            showUsbOtg = prefs[Keys.SHOW_USB_OTG] ?: true,
            showRootFs = prefs[Keys.SHOW_ROOT_FS] ?: false,
            showRecentFiles = prefs[Keys.SHOW_RECENT_FILES] ?: true,
            showFavorites = prefs[Keys.SHOW_FAVORITES] ?: true,
            showTrashSection = prefs[Keys.SHOW_TRASH_SECTION] ?: true,
            showAppManager = prefs[Keys.SHOW_APP_MANAGER] ?: true,
            showTailscaleDrive = prefs[Keys.SHOW_TAILSCALE_DRIVE] ?: true,
            showContextButton = prefs[Keys.SHOW_CONTEXT_BUTTON] ?: false,
            enableListAnimations = prefs[Keys.ENABLE_LIST_ANIMATIONS] ?: true,
            recycleBinUncheckedByDefault = prefs[Keys.RECYCLE_BIN_UNCHECKED] ?: false,
            showFullDate = prefs[Keys.SHOW_FULL_DATE] ?: false,
            showDateOnFolders = prefs[Keys.SHOW_DATE_ON_FOLDERS] ?: false,
            showPathOnFavorites = prefs[Keys.SHOW_PATH_ON_FAVORITES] ?: true,
            hidePathBar = prefs[Keys.HIDE_PATH_BAR] ?: false,
            portraitLayout = prefs[Keys.PORTRAIT_LAYOUT]?.let { name ->
                PaneLayoutMode.entries.firstOrNull { it.name == name }
            } ?: PaneLayoutMode.AUTOMATIC,
            landscapeLayout = prefs[Keys.LANDSCAPE_LAYOUT]?.let { name ->
                PaneLayoutMode.entries.firstOrNull { it.name == name }
            } ?: PaneLayoutMode.AUTOMATIC,
            buttonColumns = (prefs[Keys.BUTTON_COLUMNS] ?: 1).coerceIn(1, 2),
            singlePaneMode = prefs[Keys.SINGLE_PANE_MODE] ?: false,
            disablePaneSwitchGesture = prefs[Keys.DISABLE_PANE_GESTURE] ?: false,
            showMediaThumbnails = prefs[Keys.SHOW_MEDIA_THUMBNAILS] ?: true,
            openApkAsZip = prefs[Keys.OPEN_APK_AS_ZIP] ?: false,
            supportSplitApk = prefs[Keys.SUPPORT_SPLIT_APK] ?: true,
            recentFilesLimit = (prefs[Keys.RECENT_FILES_LIMIT] ?: 20).coerceIn(5, 100),
            enabledToolbarActions = enabledActions,
            favorites = prefs[Keys.FAVORITES] ?: emptySet(),
            historyPaths = historyList,
            mountedSafFolders = safFolders,
            extensionAssociations = extAssocMap,
            lastLeftPath = prefs[Keys.LAST_LEFT_PATH],
            lastRightPath = prefs[Keys.LAST_RIGHT_PATH],
            lastActivePane = prefs[Keys.LAST_ACTIVE_PANE]?.let { name ->
                PaneSide.entries.firstOrNull { it.name == name }
            } ?: PaneSide.LEFT,
            lastLeftExpandedPaths = prefs[Keys.LAST_LEFT_EXPANDED] ?: emptySet(),
            lastRightExpandedPaths = prefs[Keys.LAST_RIGHT_EXPANDED] ?: emptySet(),
            lastLeftScrollIndex = (prefs[Keys.LAST_LEFT_SCROLL_INDEX] ?: 0).coerceAtLeast(0),
            lastLeftScrollOffset = (prefs[Keys.LAST_LEFT_SCROLL_OFFSET] ?: 0).coerceAtLeast(0),
            lastRightScrollIndex = (prefs[Keys.LAST_RIGHT_SCROLL_INDEX] ?: 0).coerceAtLeast(0),
            lastRightScrollOffset = (prefs[Keys.LAST_RIGHT_SCROLL_OFFSET] ?: 0).coerceAtLeast(0)
        )
    }

    suspend fun updateSettings(transform: (XplorSettings) -> XplorSettings, current: XplorSettings) {
        val updated = transform(current)
        saveSettings(updated)
    }

    suspend fun saveSettings(updated: XplorSettings) {
        context.xplorDataStore.edit { prefs ->
            prefs[Keys.SHOW_HIDDEN] = updated.showHiddenFiles
            prefs[Keys.SHOW_FOLDER_DETAILS] = updated.showFolderDetails
            prefs[Keys.SORT_BY] = updated.sortBy.name
            prefs[Keys.FOLDER_SORT_BY] = updated.folderSortBy.name
            prefs[Keys.REVERSE_SORT] = updated.reverseSort
            prefs[Keys.TEXT_ENCODING] = updated.textEncoding
            prefs[Keys.VIBRATE] = updated.vibrateOnComplete
            prefs[Keys.ITEM_HEIGHT] = updated.itemHeightPercent
            prefs[Keys.FONT_SCALE] = updated.fontScalePercent
            prefs[Keys.THEME_MODE] = updated.themeMode.name
            prefs[Keys.REMEMBER_LAST_PATH] = updated.rememberLastPath
            prefs[Keys.ASK_TO_EXIT] = updated.askToExit
            prefs[Keys.USE_TRASH] = updated.useTrashBin
            prefs[Keys.LANGUAGE] = updated.language.name
            prefs[Keys.SHOW_CLIPBOARD_BAR] = updated.showClipboardBar
            prefs[Keys.SHOW_INTERNAL_STORAGE] = updated.showInternalStorage
            prefs[Keys.SHOW_USB_OTG] = updated.showUsbOtg
            prefs[Keys.SHOW_ROOT_FS] = updated.showRootFs
            prefs[Keys.SHOW_RECENT_FILES] = updated.showRecentFiles
            prefs[Keys.SHOW_FAVORITES] = updated.showFavorites
            prefs[Keys.SHOW_TRASH_SECTION] = updated.showTrashSection
            prefs[Keys.SHOW_APP_MANAGER] = updated.showAppManager
            prefs[Keys.SHOW_TAILSCALE_DRIVE] = updated.showTailscaleDrive
            prefs[Keys.SHOW_CONTEXT_BUTTON] = updated.showContextButton
            prefs[Keys.ENABLE_LIST_ANIMATIONS] = updated.enableListAnimations
            prefs[Keys.RECYCLE_BIN_UNCHECKED] = updated.recycleBinUncheckedByDefault
            prefs[Keys.SHOW_FULL_DATE] = updated.showFullDate
            prefs[Keys.SHOW_DATE_ON_FOLDERS] = updated.showDateOnFolders
            prefs[Keys.SHOW_PATH_ON_FAVORITES] = updated.showPathOnFavorites
            prefs[Keys.HIDE_PATH_BAR] = updated.hidePathBar
            prefs[Keys.PORTRAIT_LAYOUT] = updated.portraitLayout.name
            prefs[Keys.LANDSCAPE_LAYOUT] = updated.landscapeLayout.name
            prefs[Keys.BUTTON_COLUMNS] = updated.buttonColumns
            prefs[Keys.SINGLE_PANE_MODE] = updated.singlePaneMode
            prefs[Keys.DISABLE_PANE_GESTURE] = updated.disablePaneSwitchGesture
            prefs[Keys.SHOW_MEDIA_THUMBNAILS] = updated.showMediaThumbnails
            prefs[Keys.OPEN_APK_AS_ZIP] = updated.openApkAsZip
            prefs[Keys.SUPPORT_SPLIT_APK] = updated.supportSplitApk
            prefs[Keys.RECENT_FILES_LIMIT] = updated.recentFilesLimit
            prefs[Keys.ENABLED_TOOLBAR_ACTIONS] = updated.enabledToolbarActions.joinToString(",") { it.name }
            prefs[Keys.FAVORITES] = updated.favorites
            prefs[Keys.HISTORY] = updated.historyPaths.take(40).joinToString("\n")
            prefs[Keys.SAF_MOUNTS] = updated.mountedSafFolders.joinToString("\n") {
                "${it.treeUri}|${it.displayName.replace("\n", " ")}"
            }
            prefs[Keys.EXTENSION_ASSOCIATIONS] = updated.extensionAssociations.entries.joinToString("\n") { (k, v) ->
                "${k.lowercase()}=$v"
            }
            updated.lastLeftPath?.let { prefs[Keys.LAST_LEFT_PATH] = it }
            updated.lastRightPath?.let { prefs[Keys.LAST_RIGHT_PATH] = it }
            prefs[Keys.LAST_ACTIVE_PANE] = updated.lastActivePane.name
            prefs[Keys.LAST_LEFT_EXPANDED] = updated.lastLeftExpandedPaths
            prefs[Keys.LAST_RIGHT_EXPANDED] = updated.lastRightExpandedPaths
            prefs[Keys.LAST_LEFT_SCROLL_INDEX] = updated.lastLeftScrollIndex.coerceAtLeast(0)
            prefs[Keys.LAST_LEFT_SCROLL_OFFSET] = updated.lastLeftScrollOffset.coerceAtLeast(0)
            prefs[Keys.LAST_RIGHT_SCROLL_INDEX] = updated.lastRightScrollIndex.coerceAtLeast(0)
            prefs[Keys.LAST_RIGHT_SCROLL_OFFSET] = updated.lastRightScrollOffset.coerceAtLeast(0)
        }
    }

    fun exportToJson(settings: XplorSettings): String {
        val json = JSONObject().apply {
            put("app", "Xplor")
            put("version", 1)
            put("showHiddenFiles", settings.showHiddenFiles)
            put("showFolderDetails", settings.showFolderDetails)
            put("sortBy", settings.sortBy.name)
            put("folderSortBy", settings.folderSortBy.name)
            put("reverseSort", settings.reverseSort)
            put("textEncoding", settings.textEncoding)
            put("vibrateOnComplete", settings.vibrateOnComplete)
            put("itemHeightPercent", settings.itemHeightPercent)
            put("fontScalePercent", settings.fontScalePercent)
            put("themeMode", settings.themeMode.name)
            put("rememberLastPath", settings.rememberLastPath)
            put("askToExit", settings.askToExit)
            put("useTrashBin", settings.useTrashBin)
            put("language", settings.language.name)
            put("showClipboardBar", settings.showClipboardBar)
            put("showInternalStorage", settings.showInternalStorage)
            put("showUsbOtg", settings.showUsbOtg)
            put("showRootFs", settings.showRootFs)
            put("showRecentFiles", settings.showRecentFiles)
            put("showFavorites", settings.showFavorites)
            put("showTrashSection", settings.showTrashSection)
            put("showAppManager", settings.showAppManager)
            put("showTailscaleDrive", settings.showTailscaleDrive)
            put("showContextButton", settings.showContextButton)
            put("enableListAnimations", settings.enableListAnimations)
            put("recycleBinUncheckedByDefault", settings.recycleBinUncheckedByDefault)
            put("showFullDate", settings.showFullDate)
            put("showDateOnFolders", settings.showDateOnFolders)
            put("showPathOnFavorites", settings.showPathOnFavorites)
            put("hidePathBar", settings.hidePathBar)
            put("portraitLayout", settings.portraitLayout.name)
            put("landscapeLayout", settings.landscapeLayout.name)
            put("buttonColumns", settings.buttonColumns)
            put("singlePaneMode", settings.singlePaneMode)
            put("disablePaneSwitchGesture", settings.disablePaneSwitchGesture)
            put("showMediaThumbnails", settings.showMediaThumbnails)
            put("openApkAsZip", settings.openApkAsZip)
            put("supportSplitApk", settings.supportSplitApk)
            put("recentFilesLimit", settings.recentFilesLimit)
            put("enabledToolbarActions", JSONArray(settings.enabledToolbarActions.map { it.name }))
            put("favorites", JSONArray(settings.favorites.toList()))
            val assocObj = JSONObject()
            settings.extensionAssociations.forEach { (k, v) -> assocObj.put(k, v) }
            put("extensionAssociations", assocObj)
        }
        return json.toString(2)
    }

    fun importFromJson(rawJson: String, fallback: XplorSettings): Result<XplorSettings> = runCatching {
        val obj = JSONObject(rawJson)
        val actionsJson = obj.optJSONArray("enabledToolbarActions")
        val actions = if (actionsJson != null) {
            (0 until actionsJson.length()).mapNotNull { i ->
                val token = actionsJson.optString(i)
                ToolbarActionId.entries.firstOrNull { it.name == token }
            }.ifEmpty { fallback.enabledToolbarActions }
        } else fallback.enabledToolbarActions

        val favJson = obj.optJSONArray("favorites")
        val favs = if (favJson != null) {
            (0 until favJson.length()).mapNotNull { i ->
                favJson.optString(i).takeIf { it.isNotBlank() }
            }.toSet()
        } else fallback.favorites

        val assocJson = obj.optJSONObject("extensionAssociations")
        val assocMap = if (assocJson != null) {
            buildMap {
                val keys = assocJson.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = assocJson.optString(k)
                    if (k.isNotBlank() && v.isNotBlank()) put(k.lowercase(), v)
                }
            }
        } else fallback.extensionAssociations

        fallback.copy(
            showHiddenFiles = obj.optBoolean("showHiddenFiles", fallback.showHiddenFiles),
            showFolderDetails = obj.optBoolean("showFolderDetails", fallback.showFolderDetails),
            sortBy = SortBy.entries.firstOrNull { it.name == obj.optString("sortBy") } ?: fallback.sortBy,
            folderSortBy = FolderSortBy.entries.firstOrNull { it.name == obj.optString("folderSortBy") }
                ?: fallback.folderSortBy,
            reverseSort = obj.optBoolean("reverseSort", fallback.reverseSort),
            textEncoding = obj.optString("textEncoding", fallback.textEncoding),
            vibrateOnComplete = obj.optBoolean("vibrateOnComplete", fallback.vibrateOnComplete),
            itemHeightPercent = obj.optInt("itemHeightPercent", fallback.itemHeightPercent).coerceIn(90, 130),
            fontScalePercent = obj.optInt("fontScalePercent", fallback.fontScalePercent).coerceIn(90, 120),
            themeMode = ThemeMode.entries.firstOrNull { it.name == obj.optString("themeMode") } ?: fallback.themeMode,
            rememberLastPath = obj.optBoolean("rememberLastPath", fallback.rememberLastPath),
            askToExit = obj.optBoolean("askToExit", fallback.askToExit),
            useTrashBin = obj.optBoolean("useTrashBin", fallback.useTrashBin),
            language = AppLanguage.entries.firstOrNull { it.name == obj.optString("language") } ?: fallback.language,
            showClipboardBar = obj.optBoolean("showClipboardBar", fallback.showClipboardBar),
            showInternalStorage = obj.optBoolean("showInternalStorage", fallback.showInternalStorage),
            showUsbOtg = obj.optBoolean("showUsbOtg", fallback.showUsbOtg),
            showRootFs = obj.optBoolean("showRootFs", fallback.showRootFs),
            showRecentFiles = obj.optBoolean("showRecentFiles", fallback.showRecentFiles),
            showFavorites = obj.optBoolean("showFavorites", fallback.showFavorites),
            showTrashSection = obj.optBoolean("showTrashSection", fallback.showTrashSection),
            showAppManager = obj.optBoolean("showAppManager", fallback.showAppManager),
            showTailscaleDrive = obj.optBoolean("showTailscaleDrive", fallback.showTailscaleDrive),
            showContextButton = obj.optBoolean("showContextButton", fallback.showContextButton),
            enableListAnimations = obj.optBoolean("enableListAnimations", fallback.enableListAnimations),
            recycleBinUncheckedByDefault = obj.optBoolean("recycleBinUncheckedByDefault", fallback.recycleBinUncheckedByDefault),
            showFullDate = obj.optBoolean("showFullDate", fallback.showFullDate),
            showDateOnFolders = obj.optBoolean("showDateOnFolders", fallback.showDateOnFolders),
            showPathOnFavorites = obj.optBoolean("showPathOnFavorites", fallback.showPathOnFavorites),
            hidePathBar = obj.optBoolean("hidePathBar", fallback.hidePathBar),
            portraitLayout = PaneLayoutMode.entries.firstOrNull { it.name == obj.optString("portraitLayout") }
                ?: fallback.portraitLayout,
            landscapeLayout = PaneLayoutMode.entries.firstOrNull { it.name == obj.optString("landscapeLayout") }
                ?: fallback.landscapeLayout,
            buttonColumns = obj.optInt("buttonColumns", fallback.buttonColumns).coerceIn(1, 2),
            singlePaneMode = obj.optBoolean("singlePaneMode", fallback.singlePaneMode),
            disablePaneSwitchGesture = obj.optBoolean("disablePaneSwitchGesture", fallback.disablePaneSwitchGesture),
            showMediaThumbnails = obj.optBoolean("showMediaThumbnails", fallback.showMediaThumbnails),
            openApkAsZip = obj.optBoolean("openApkAsZip", fallback.openApkAsZip),
            supportSplitApk = obj.optBoolean("supportSplitApk", fallback.supportSplitApk),
            recentFilesLimit = obj.optInt("recentFilesLimit", fallback.recentFilesLimit).coerceIn(5, 100),
            enabledToolbarActions = actions,
            favorites = favs,
            extensionAssociations = assocMap
        )
    }
}
