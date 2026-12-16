package com.example.ui.screens

import androidx.compose.runtime.Composable
import com.example.ui.i18n.XplorStrings

/**
 * Lightweight plain-text editor powered directly by KeepNoteEditorScreen
 * (Code Studio syntax highlighter and WebView live preview removed for memory & stability).
 */
@Composable
fun TextEditorScreen(
    filePath: String,
    fileName: String,
    initialContent: String,
    encoding: String,
    strings: XplorStrings,
    onSave: (String) -> Unit,
    onOpenExternal: () -> Unit = {},
    onBack: () -> Unit
) {
    KeepNoteEditorScreen(
        filePath = filePath,
        fileName = fileName,
        initialContent = initialContent,
        encoding = encoding,
        strings = strings,
        onSave = onSave,
        onOpenExternal = onOpenExternal,
        onBack = onBack
    )
}
