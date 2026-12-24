package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.FileFormatters
import com.example.ui.XplorDialog
import com.example.ui.theme.FileTypeColors
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun ShareCopyToFolderDialog(
    dialog: XplorDialog.ShareCopyToFolder,
    quickFolders: List<Pair<String, File>>,
    hasAllFilesAccess: Boolean,
    onListSubfolders: suspend (File) -> Result<List<File>>,
    onCreateSubfolder: suspend (File, String) -> Result<File>,
    onRequestAllFilesAccess: () -> Unit,
    onConfirmCopy: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var currentDir by remember(dialog.initialFolderPath) {
        val candidate = File(dialog.initialFolderPath)
        mutableStateOf(
            if (candidate.exists() && candidate.isDirectory) candidate
            else quickFolders.firstOrNull()?.second ?: candidate
        )
    }
    var subfolders by remember { mutableStateOf<List<File>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var showCreateFolderRow by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var createFolderError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(currentDir.absolutePath, reloadNonce) {
        isLoading = true
        loadError = null
        val res = onListSubfolders(currentDir)
        res.onSuccess { dirs ->
            subfolders = dirs
        }.onFailure { err ->
            subfolders = emptyList()
            loadError = err.message ?: "Folder tidak dapat dibaca"
        }
        isLoading = false
    }

    val totalBytes = remember(dialog.filePreviews) {
        dialog.filePreviews.sumOf { it.second.coerceAtLeast(0L) }
    }
    val summaryTitle = when {
        dialog.uris.isNotEmpty() -> {
            val count = dialog.uris.size
            val firstName = dialog.filePreviews.firstOrNull()?.first
            when {
                count == 1 && !firstName.isNullOrBlank() -> firstName
                count > 1 && !firstName.isNullOrBlank() -> "$firstName + ${count - 1} lainnya"
                else -> "$count file dibagikan"
            }
        }
        !dialog.sharedSubject.isNullOrBlank() -> "${dialog.sharedSubject}.txt"
        else -> "Teks dibagikan (.txt)"
    }
    val summaryMeta = when {
        dialog.uris.isNotEmpty() && totalBytes > 0L ->
            "${dialog.uris.size} file • ${FileFormatters.formatBytes(totalBytes)}"
        dialog.uris.isNotEmpty() -> "${dialog.uris.size} file siap disalin"
        else -> "${dialog.sharedText.orEmpty().length} karakter"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 560.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(42.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(9.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Salin ke Folder",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Pilih folder tujuan penyimpanan",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Incoming shared payload summary
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.InsertDriveFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = summaryTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = summaryMeta,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (quickFolders.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        quickFolders.forEachIndexed { idx, (label, dir) ->
                            val selected = currentDir.absolutePath == dir.absolutePath
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    currentDir = dir
                                    showCreateFolderRow = false
                                    createFolderError = null
                                },
                                label = {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag("share_quick_folder_$idx")
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Current directory navigation bar
                val parentDir = currentDir.parentFile
                val canGoUp = parentDir != null && parentDir.exists() && parentDir.canRead()
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        IconButton(
                            onClick = {
                                if (canGoUp && parentDir != null) {
                                    currentDir = parentDir
                                    showCreateFolderRow = false
                                }
                            },
                            enabled = canGoUp,
                            modifier = Modifier.testTag("share_picker_up_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ArrowUpward,
                                contentDescription = "Naik satu folder"
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentDir.name.ifBlank { currentDir.absolutePath },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = currentDir.absolutePath,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                showCreateFolderRow = !showCreateFolderRow
                                createFolderError = null
                            },
                            modifier = Modifier.testTag("share_picker_new_folder_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CreateNewFolder,
                                contentDescription = "Buat folder baru"
                            )
                        }
                    }
                }

                if (showCreateFolderRow) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = newFolderName,
                            onValueChange = {
                                newFolderName = it
                                createFolderError = null
                            },
                            singleLine = true,
                            label = { Text("Nama folder baru") },
                            isError = createFolderError != null,
                            supportingText = createFolderError?.let { err -> { Text(err) } },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("share_picker_new_folder_input")
                        )
                        Button(
                            onClick = {
                                val trimmed = newFolderName.trim()
                                if (trimmed.isEmpty()) {
                                    createFolderError = "Masukkan nama folder"
                                    return@Button
                                }
                                scope.launch {
                                    onCreateSubfolder(currentDir, trimmed).onSuccess { created ->
                                        newFolderName = ""
                                        showCreateFolderRow = false
                                        createFolderError = null
                                        currentDir = created
                                        reloadNonce++
                                    }.onFailure { err ->
                                        createFolderError = err.message ?: "Gagal membuat folder"
                                    }
                                }
                            },
                            modifier = Modifier.testTag("share_picker_create_folder_confirm_btn")
                        ) {
                            Text("Buat")
                        }
                    }
                }

                if (!hasAllFilesAccess && loadError != null) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Text(
                                text = "Izin akses semua file belum aktif. Aktifkan untuk menelusuri seluruh penyimpanan, atau pilih chip Ruang Kerja / Download.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            TextButton(
                                onClick = onRequestAllFilesAccess,
                                modifier = Modifier.testTag("share_picker_grant_storage_btn")
                            ) {
                                Text("Buka Izin File")
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider()

                // Subdirectory browser
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 280.dp)
                ) {
                    when {
                        isLoading -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 36.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("Membuka folder...", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        loadError != null -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 28.dp, horizontal = 12.dp)
                            ) {
                                Text(
                                    text = loadError.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        subfolders.isEmpty() -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp, horizontal = 12.dp)
                            ) {
                                Text(
                                    text = "Tidak ada subfolder di dalam \"${currentDir.name}\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        else -> {
                            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                                itemsIndexed(subfolders, key = { _, f -> f.absolutePath }) { idx, folder ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                currentDir = folder
                                                showCreateFolderRow = false
                                                createFolderError = null
                                            }
                                            .padding(horizontal = 8.dp, vertical = 8.dp)
                                            .testTag("share_picker_folder_row_$idx")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Folder,
                                            contentDescription = null,
                                            tint = FileTypeColors.Folder,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            text = folder.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                Spacer(Modifier.height(12.dp))

                // Footer actions
                val canWriteHere = currentDir.exists() && currentDir.isDirectory && currentDir.canWrite()
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("share_copy_cancel_btn")
                    ) {
                        Text("Batal")
                    }
                    Button(
                        onClick = { onConfirmCopy(currentDir) },
                        enabled = canWriteHere || !hasAllFilesAccess,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("share_copy_confirm_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Salin ke \"${currentDir.name.ifBlank { "Folder Ini" }}\"",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
