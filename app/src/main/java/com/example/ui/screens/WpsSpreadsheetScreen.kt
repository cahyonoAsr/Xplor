package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.OfficeDocumentEngine
import com.example.data.SheetData
import com.example.data.SpreadsheetFormulaEngine
import com.example.ui.i18n.XplorStrings
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale

private val WpsGreen = Color(0xFF1B7F4C)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpreadsheetEditorScreen(
    filePath: String,
    fileName: String,
    initialSheets: List<SheetData>,
    strings: XplorStrings,
    onSave: (List<SheetData>) -> Unit,
    onExportCsv: (SheetData) -> Unit,
    onExportPdf: (SheetData) -> Unit,
    onOpenExternal: () -> Unit,
    onOpenGeneratedFile: (java.io.File) -> Unit = {},
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    var sheets by remember(filePath, initialSheets) {
        mutableStateOf(
            initialSheets.ifEmpty {
                listOf(SheetData("Sheet1", OfficeDocumentEngine.normalizeGrid(emptyList())))
            }
        )
    }
    var undoStack by remember(filePath) { mutableStateOf<List<List<SheetData>>>(emptyList()) }
    var activeSheetIdx by remember(filePath) { mutableIntStateOf(0) }
    var selectedRow by remember { mutableIntStateOf(0) }
    var selectedCol by remember { mutableIntStateOf(0) }
    var isDirty by remember(filePath) { mutableStateOf(false) }

    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showFormulaMenu by remember { mutableStateOf(false) }
    var sortAsc by remember { mutableStateOf(true) }
    var showRenameSheetDialog by remember { mutableStateOf(false) }
    var renameSheetInput by remember { mutableStateOf("") }
    var showAiStudio by remember { mutableStateOf(false) }

    val safeSheetIdx = activeSheetIdx.coerceIn(0, sheets.lastIndex)
    val currentSheet = sheets[safeSheetIdx]
    val colCount = currentSheet.rows.firstOrNull()?.size ?: 0
    val rawCellValue = currentSheet.rows.getOrNull(selectedRow)?.getOrNull(selectedCol).orEmpty()
    val evaluatedPreview = remember(rawCellValue, currentSheet.rows) {
        if (rawCellValue.trim().startsWith("=")) {
            SpreadsheetFormulaEngine.evaluateDisplay(rawCellValue, currentSheet.rows)
        } else null
    }

    val columnStats = remember(currentSheet, selectedCol) {
        val nums = currentSheet.rows.mapNotNull { row ->
            val raw = row.getOrNull(selectedCol).orEmpty()
            if (raw.isBlank()) null else SpreadsheetFormulaEngine.evaluateNumeric(raw, currentSheet.rows)
        }
        if (nums.isEmpty()) null else Triple(nums.size, nums.sum(), nums.average())
    }

    fun pushUndo() {
        undoStack = (undoStack + listOf(sheets)).takeLast(20)
    }

    fun updateCurrentSheet(recordUndo: Boolean = true, transform: (SheetData) -> SheetData) {
        if (recordUndo) pushUndo()
        sheets = sheets.mapIndexed { si, s -> if (si == safeSheetIdx) transform(s) else s }
        isDirty = true
    }

    fun updateCell(r: Int, c: Int, newValue: String) {
        updateCurrentSheet(recordUndo = false) { s ->
            val updatedRows = s.rows.mapIndexed { ri, row ->
                if (ri == r) row.mapIndexed { ci, v -> if (ci == c) newValue else v } else row
            }
            s.copy(rows = updatedRows)
        }
    }

    fun addRow() {
        val cols = currentSheet.rows.firstOrNull()?.size ?: 5
        updateCurrentSheet { s -> s.copy(rows = s.rows + listOf(List(cols) { "" })) }
    }

    fun deleteSelectedRow() {
        if (currentSheet.rows.size <= 1) return
        updateCurrentSheet { s ->
            val next = s.rows.filterIndexed { idx, _ -> idx != selectedRow }
            selectedRow = selectedRow.coerceAtMost(next.lastIndex)
            s.copy(rows = next)
        }
    }

    fun addColumn() {
        updateCurrentSheet { s -> s.copy(rows = s.rows.map { it + "" }) }
    }

    fun sortBySelectedColumn() {
        if (currentSheet.rows.size <= 2) return
        val header = currentSheet.rows.first()
        val dataRows = currentSheet.rows.drop(1)
        val nonEmpty = dataRows.filter { r -> r.any { it.isNotBlank() } }
        val empty = dataRows.filter { r -> r.all { it.isBlank() } }
        val sorted = nonEmpty.sortedWith { a, b ->
            val va = SpreadsheetFormulaEngine.evaluateDisplay(a.getOrNull(selectedCol).orEmpty(), currentSheet.rows)
            val vb = SpreadsheetFormulaEngine.evaluateDisplay(b.getOrNull(selectedCol).orEmpty(), currentSheet.rows)
            val na = va.toDoubleOrNull()
            val nb = vb.toDoubleOrNull()
            val cmp = if (na != null && nb != null) na.compareTo(nb) else va.compareTo(vb, ignoreCase = true)
            if (sortAsc) cmp else -cmp
        }
        sortAsc = !sortAsc
        updateCurrentSheet { s -> s.copy(rows = listOf(header) + sorted + empty) }
    }

    fun addSheet() {
        pushUndo()
        val nextNum = sheets.size + 1
        sheets = sheets + SheetData("Sheet$nextNum", OfficeDocumentEngine.normalizeGrid(emptyList()))
        activeSheetIdx = sheets.lastIndex
        selectedRow = 0
        selectedCol = 0
        isDirty = true
    }

    fun deleteCurrentSheet() {
        if (sheets.size <= 1) return
        pushUndo()
        sheets = sheets.filterIndexed { idx, _ -> idx != safeSheetIdx }
        activeSheetIdx = safeSheetIdx.coerceAtMost(sheets.lastIndex)
        selectedRow = 0
        selectedCol = 0
        isDirty = true
    }

    val horizontalScroll = rememberScrollState()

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
                                    text = "S",
                                    color = Color.White,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 11.sp,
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
                            text = "${currentSheet.name} · ${currentSheet.rows.size}×$colCount" +
                                if (isDirty) " · Belum disimpan" else "",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("sheet_back_btn")) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = Color.White
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showAiStudio = true },
                        modifier = Modifier.testTag("sheet_ai_studio_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "AI Data Studio",
                            tint = Color(0xFFFFF176)
                        )
                    }
                    IconButton(onClick = { showSearch = !showSearch }) {
                        Icon(Icons.Filled.Search, contentDescription = "Cari sel", tint = Color.White)
                    }
                    IconButton(
                        onClick = {
                            val prev = undoStack.lastOrNull() ?: return@IconButton
                            undoStack = undoStack.dropLast(1)
                            sheets = prev
                            activeSheetIdx = activeSheetIdx.coerceIn(0, prev.lastIndex)
                            isDirty = true
                        },
                        enabled = undoStack.isNotEmpty()
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Undo,
                            contentDescription = "Urungkan",
                            tint = if (undoStack.isNotEmpty()) Color.White else Color.White.copy(alpha = 0.35f)
                        )
                    }
                    IconButton(onClick = { onExportPdf(currentSheet) }) {
                        Icon(Icons.Filled.PictureAsPdf, contentDescription = strings.exportPdf, tint = Color.White)
                    }
                    if (fileName.lowercase(Locale.ROOT).endsWith(".xlsx")) {
                        IconButton(onClick = { onExportCsv(currentSheet) }) {
                            Icon(Icons.Filled.TableChart, contentDescription = strings.exportCsv, tint = Color.White)
                        }
                    }
                    IconButton(
                        onClick = {
                            onSave(sheets)
                            isDirty = false
                        },
                        modifier = Modifier.testTag("sheet_save_btn")
                    ) {
                        Icon(
                            Icons.Filled.Save,
                            contentDescription = stringResource(R.string.cd_save),
                            tint = if (isDirty) Color(0xFFFFF176) else Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = WpsGreen)
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider()
                    // WPS Sheet Tabs Bar
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        sheets.forEachIndexed { idx, s ->
                            val selected = idx == safeSheetIdx
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) WpsGreen else MaterialTheme.colorScheme.surface,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        if (selected) {
                                            renameSheetInput = s.name
                                            showRenameSheetDialog = true
                                        } else {
                                            activeSheetIdx = idx
                                            selectedRow = 0
                                            selectedCol = 0
                                        }
                                    }
                            ) {
                                Text(
                                    text = s.name,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = WpsGreen.copy(alpha = 0.14f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = ::addSheet)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = "Tambah sheet", tint = WpsGreen, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(2.dp))
                                Text("Sheet", color = WpsGreen, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        IconButton(onClick = onOpenExternal, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.OpenInNew, contentDescription = strings.openExternal, modifier = Modifier.size(18.dp))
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
                .imePadding()
        ) {
            AnimatedVisibility(visible = showSearch) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Sorot sel berisi teks...", fontSize = 12.5.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Hapus")
                        }
                    }
                }
            }

            // WPS Formula Bar (fx)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = WpsGreen.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = "${OfficeDocumentEngine.colIndexToLetters(selectedCol)}${selectedRow + 1}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = WpsGreen,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Box {
                            IconButton(
                                onClick = { showFormulaMenu = true },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Filled.Functions, contentDescription = "Sisipkan rumus", tint = WpsGreen)
                            }
                            DropdownMenu(
                                expanded = showFormulaMenu,
                                onDismissRequest = { showFormulaMenu = false }
                            ) {
                                val colLetter = OfficeDocumentEngine.colIndexToLetters(selectedCol)
                                val endRow = selectedRow.coerceAtLeast(1)
                                listOf(
                                    "=SUM(${colLetter}1:${colLetter}$endRow)" to "SUM (Jumlah)",
                                    "=AVERAGE(${colLetter}1:${colLetter}$endRow)" to "AVERAGE (Rata-rata)",
                                    "=MIN(${colLetter}1:${colLetter}$endRow)" to "MIN (Nilai Terkecil)",
                                    "=MAX(${colLetter}1:${colLetter}$endRow)" to "MAX (Nilai Terbesar)",
                                    "=COUNT(${colLetter}1:${colLetter}$endRow)" to "COUNT (Hitung Angka)",
                                    "=IF(A1>0, \"Ya\", \"Tidak\")" to "IF (Kondisi)"
                                ).forEach { (formula, label) ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                                Text(formula, fontFamily = JetBrainsMonoFontFamily, fontSize = 11.sp, color = WpsGreen)
                                            }
                                        },
                                        onClick = {
                                            showFormulaMenu = false
                                            pushUndo()
                                            updateCell(selectedRow, selectedCol, formula)
                                        }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        OutlinedTextField(
                            value = rawCellValue,
                            onValueChange = { updateCell(selectedRow, selectedCol, it) },
                            placeholder = { Text("Nilai atau =SUM(A1:A5)", fontSize = 12.sp) },
                            singleLine = true,
                            textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily, fontSize = 13.sp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("spreadsheet_cell_input")
                        )
                    }

                    if (evaluatedPreview != null) {
                        Text(
                            text = "Hasil rumus: $evaluatedPreview",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = WpsGreen,
                            modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                        )
                    }

                    Spacer(Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        TextButton(onClick = ::addRow) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(2.dp))
                            Text(strings.addRow, fontSize = 11.5.sp)
                        }
                        TextButton(onClick = ::addColumn) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(2.dp))
                            Text(strings.addCol, fontSize = 11.5.sp)
                        }
                        TextButton(onClick = ::sortBySelectedColumn) {
                            Icon(Icons.Filled.SortByAlpha, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("Urutkan", fontSize = 11.5.sp)
                        }
                        TextButton(onClick = ::deleteSelectedRow, enabled = currentSheet.rows.size > 1) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("Hapus Baris", fontSize = 11.5.sp)
                        }
                        if (columnStats != null) {
                            Spacer(Modifier.width(8.dp))
                            val (cnt, sum, avg) = columnStats
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = WpsGreen.copy(alpha = 0.12f)
                            ) {
                                Text(
                                    text = "N:$cnt · Σ:${String.format(Locale.US, "%.1f", sum)} · μ:${String.format(Locale.US, "%.1f", avg)}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WpsGreen,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            // Column Headers (A, B, C...)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .horizontalScroll(horizontalScroll)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(42.dp)
                        .height(32.dp)
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text("#", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                for (c in 0 until colCount) {
                    val isSelCol = c == selectedCol
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .width(108.dp)
                            .height(32.dp)
                            .background(if (isSelCol) WpsGreen.copy(alpha = 0.2f) else Color.Transparent)
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                            .clickable { selectedCol = c }
                    ) {
                        Text(
                            text = OfficeDocumentEngine.colIndexToLetters(c),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelCol) WpsGreen else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Data Grid with live formula rendering
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                itemsIndexed(currentSheet.rows) { rIdx, row ->
                    val isHeaderRow = rIdx == 0
                    Row(modifier = Modifier.horizontalScroll(horizontalScroll)) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .width(42.dp)
                                .height(38.dp)
                                .background(
                                    if (rIdx == selectedRow) WpsGreen.copy(alpha = 0.2f)
                                    else MaterialTheme.colorScheme.surfaceContainerLow
                                )
                                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                                .clickable { selectedRow = rIdx }
                        ) {
                            Text(
                                text = "${rIdx + 1}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.5.sp,
                                fontWeight = if (rIdx == selectedRow) FontWeight.Bold else FontWeight.Normal,
                                color = if (rIdx == selectedRow) WpsGreen else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        row.forEachIndexed { cIdx, rawVal ->
                            val isSelected = rIdx == selectedRow && cIdx == selectedCol
                            val displayVal = if (rawVal.trim().startsWith("=")) {
                                SpreadsheetFormulaEngine.evaluateDisplay(rawVal, currentSheet.rows)
                            } else rawVal
                            val isNumeric = displayVal.toDoubleOrNull() != null
                            val isSearchMatch = searchQuery.isNotBlank() &&
                                (displayVal.contains(searchQuery, ignoreCase = true) || rawVal.contains(searchQuery, ignoreCase = true))

                            val bg = when {
                                isSelected -> WpsGreen.copy(alpha = 0.14f)
                                isSearchMatch -> Color(0xFFFFF59D).copy(alpha = 0.7f)
                                isHeaderRow -> WpsGreen.copy(alpha = 0.07f)
                                rIdx % 2 == 1 -> MaterialTheme.colorScheme.surfaceContainerLowest
                                else -> MaterialTheme.colorScheme.surface
                            }

                            Box(
                                contentAlignment = if (isNumeric && !isHeaderRow) Alignment.CenterEnd else Alignment.CenterStart,
                                modifier = Modifier
                                    .width(108.dp)
                                    .height(38.dp)
                                    .background(bg)
                                    .border(
                                        width = if (isSelected) 1.8.dp else 0.5.dp,
                                        color = if (isSelected) WpsGreen else MaterialTheme.colorScheme.outlineVariant
                                    )
                                    .clickable {
                                        selectedRow = rIdx
                                        selectedCol = cIdx
                                    }
                                    .padding(horizontal = 7.dp)
                            ) {
                                Text(
                                    text = displayVal,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = if (isHeaderRow || rawVal.trim().startsWith("=")) FontWeight.SemiBold else FontWeight.Normal,
                                    textAlign = if (isNumeric && !isHeaderRow) TextAlign.End else TextAlign.Start,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (displayVal.startsWith("#")) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRenameSheetDialog) {
        AlertDialog(
            onDismissRequest = { showRenameSheetDialog = false },
            title = { Text("Kelola Sheet") },
            text = {
                OutlinedTextField(
                    value = renameSheetInput,
                    onValueChange = { renameSheetInput = it },
                    label = { Text("Nama Sheet") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = renameSheetInput.trim()
                        if (trimmed.isNotEmpty()) {
                            updateCurrentSheet { it.copy(name = trimmed) }
                        }
                        showRenameSheetDialog = false
                    }
                ) { Text("Simpan") }
            },
            dismissButton = {
                Row {
                    if (sheets.size > 1) {
                        TextButton(
                            onClick = {
                                deleteCurrentSheet()
                                showRenameSheetDialog = false
                            }
                        ) { Text("Hapus Sheet", color = MaterialTheme.colorScheme.error) }
                    }
                    TextButton(onClick = { showRenameSheetDialog = false }) { Text("Batal") }
                }
            }
        )
    }

    if (showAiStudio) {
        val colName = buildString {
            var n = selectedCol + 1
            while (n > 0) {
                val rem = (n - 1) % 26
                append(('A'.code + rem).toChar())
                n = (n - 1) / 26
            }
        }.reversed()
        val selectedCellRef = "$colName${selectedRow + 1}"
        com.example.ui.components.AiSpreadsheetStudioSheet(
            filePath = filePath,
            fileName = fileName,
            currentSheet = currentSheet,
            selectedCellRef = selectedCellRef,
            onApplyFormulaToCell = { formula ->
                pushUndo()
                updateCell(selectedRow, selectedCol, formula)
            },
            onAddGeneratedSheet = { newSheet ->
                pushUndo()
                sheets = sheets + newSheet
                activeSheetIdx = sheets.lastIndex
                selectedRow = 0
                selectedCol = 0
                isDirty = true
            },
            onReplaceCurrentSheet = { updatedSheet ->
                updateCurrentSheet { updatedSheet }
            },
            onOpenGeneratedFile = { file ->
                showAiStudio = false
                onOpenGeneratedFile(file)
            },
            onDismiss = { showAiStudio = false }
        )
    }
}
