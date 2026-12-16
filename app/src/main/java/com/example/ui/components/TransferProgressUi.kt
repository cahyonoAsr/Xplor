package com.example.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.FileFormatters
import com.example.ui.TransferProgressState
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun TransferProgressDialog(
    progress: TransferProgressState,
    onMinimize: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val animatedFraction by animateFloatAsState(
        targetValue = progress.progressFraction,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "transfer_dialog_progress"
    )

    val opLower = progress.operationLabel.lowercase()
    val isDeleteOp = opLower.contains("hapus") || opLower.contains("mengosongkan") ||
        (opLower.contains("sampah") && !opLower.contains("pulih"))
    val isRestoreOp = opLower.contains("pulih")
    val isArchiveCreateOp = opLower.contains("zip") || opLower.contains("rar") ||
        opLower.contains("mengompres") || opLower.contains("membuat arsip")
    val isExtractOp = opLower.contains("ekstrak") || opLower.contains("memindai") || opLower.contains("isi arsip")
    val isInstallOp = opLower.contains("pasang") || opLower.contains("instal")
    val isImportOp = opLower.contains("impor") || opLower.contains("menyiapkan")
    val isMoveOp = opLower.contains("pindah") && !isDeleteOp

    val headerIcon: ImageVector = when {
        progress.isCompleted -> Icons.Filled.CheckCircle
        isDeleteOp -> Icons.Filled.Delete
        isRestoreOp -> Icons.Filled.RestoreFromTrash
        isArchiveCreateOp -> Icons.Filled.FolderZip
        isExtractOp -> Icons.Filled.Unarchive
        isInstallOp -> Icons.Filled.InstallMobile
        isImportOp -> Icons.Filled.Download
        isMoveOp -> Icons.AutoMirrored.Filled.DriveFileMove
        else -> Icons.Filled.ContentCopy
    }
    val accentColor = when {
        progress.isCompleted -> MaterialTheme.colorScheme.primary
        isDeleteOp -> MaterialTheme.colorScheme.error
        isArchiveCreateOp || isMoveOp -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val accentContainer = when {
        progress.isCompleted -> MaterialTheme.colorScheme.primaryContainer
        isDeleteOp -> MaterialTheme.colorScheme.errorContainer
        isArchiveCreateOp || isMoveOp -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val destinationPrefix = when {
        isDeleteOp && !opLower.contains("sampah") -> "Lokasi: "
        opLower.contains("mengosongkan") -> "Target: "
        isInstallOp || opLower.contains("memindai") || opLower.contains("isi arsip") -> "Sumber: "
        else -> "Ke: "
    }
    val isIndeterminate = !progress.isCompleted &&
        progress.totalBytes <= 0L &&
        progress.completedFiles == 0 &&
        progress.totalFiles <= 1

    Dialog(
        onDismissRequest = {
            if (progress.isCompleted) onDismiss() else onMinimize()
        },
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .widthIn(max = 460.dp)
                .testTag("transfer_progress_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                accentContainer.copy(alpha = 0.28f),
                                Color.Transparent
                            ),
                            endY = 220f
                        )
                    )
                    .padding(20.dp)
            ) {
                // Header Row
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(accentContainer)
                    ) {
                        Icon(
                            imageVector = headerIcon,
                            contentDescription = progress.operationLabel,
                            tint = accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Spacer(Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (progress.isCompleted) {
                                "${progress.operationLabel} selesai"
                            } else {
                                "${progress.operationLabel}..."
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "$destinationPrefix${progress.destinationName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (!progress.isCompleted) {
                        IconButton(
                            onClick = onMinimize,
                            modifier = Modifier.testTag("transfer_minimize_icon_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = "Minimalis jendela proses",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Current file pill
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.InsertDriveFile,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = progress.currentFileName.ifBlank { "Menyiapkan file..." },
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${progress.completedFiles}/${progress.totalFiles}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Percentage + Progress Bar
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isIndeterminate) "Memproses..." else "${progress.percent}%",
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = accentColor
                    )
                    Text(
                        text = if (progress.totalBytes > 0L || progress.bytesTransferred > 0L) {
                            "${FileFormatters.formatBytes(progress.bytesTransferred)} / ${
                                FileFormatters.formatBytes(maxOf(progress.totalBytes, progress.bytesTransferred))
                            }"
                        } else {
                            "${progress.completedFiles} / ${progress.totalFiles} item"
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(8.dp))

                if (isIndeterminate) {
                    LinearProgressIndicator(
                        color = accentColor,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { animatedFraction },
                        color = accentColor,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }

                Spacer(Modifier.height(16.dp))

                // 2x2 Live Telemetry Grid (Speed, Size, Elapsed Time, Remaining ETA)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TransferMetricTile(
                        icon = Icons.Filled.Speed,
                        label = "Kecepatan",
                        value = FileFormatters.formatSpeed(progress.speedBytesPerSec),
                        valueColor = accentColor,
                        modifier = Modifier.weight(1f)
                    )
                    TransferMetricTile(
                        icon = Icons.Filled.DataUsage,
                        label = "Item",
                        value = "${progress.completedFiles} / ${progress.totalFiles} file",
                        valueColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TransferMetricTile(
                        icon = Icons.Filled.Schedule,
                        label = "Waktu berjalan",
                        value = FileFormatters.formatTransferTime(progress.elapsedMs),
                        valueColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    TransferMetricTile(
                        icon = Icons.Filled.HourglassBottom,
                        label = "Sisa waktu",
                        value = if (progress.isCompleted) "00:00" else FileFormatters.formatTransferTime(progress.etaMs),
                        valueColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(20.dp))

                // Action Row
                if (progress.isCompleted) {
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("transfer_done_btn")
                    ) {
                        Text("Tutup", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = onCancel,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("transfer_cancel_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Batal",
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        FilledTonalButton(
                            onClick = onMinimize,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("transfer_minimize_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CloseFullscreen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Minimalis",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferMetricTile(
    icon: ImageVector,
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun MinimizedTransferBar(
    progress: TransferProgressState,
    onExpand: () -> Unit,
    onCancelOrDismiss: () -> Unit,
    applyNavigationBarsPadding: Boolean = true,
    modifier: Modifier = Modifier
) {
    val animatedFraction by animateFloatAsState(
        targetValue = progress.progressFraction,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "minimized_transfer_progress"
    )
    val opLower = progress.operationLabel.lowercase()
    val isDeleteOp = opLower.contains("hapus") || opLower.contains("mengosongkan") ||
        (opLower.contains("sampah") && !opLower.contains("pulih"))
    val isRestoreOp = opLower.contains("pulih")
    val isArchiveCreateOp = opLower.contains("zip") || opLower.contains("rar") ||
        opLower.contains("mengompres") || opLower.contains("membuat arsip")
    val isExtractOp = opLower.contains("ekstrak") || opLower.contains("memindai") || opLower.contains("isi arsip")
    val isInstallOp = opLower.contains("pasang") || opLower.contains("instal")
    val isImportOp = opLower.contains("impor") || opLower.contains("menyiapkan")
    val isMoveOp = opLower.contains("pindah") && !isDeleteOp

    val accentColor = when {
        progress.isCompleted -> MaterialTheme.colorScheme.primary
        isDeleteOp -> MaterialTheme.colorScheme.error
        isArchiveCreateOp || isMoveOp -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }

    val navModifier = if (applyNavigationBarsPadding) Modifier.navigationBarsPadding() else Modifier

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .then(navModifier)
            .clickable(onClick = onExpand)
            .testTag("minimized_transfer_bar")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            LinearProgressIndicator(
                progress = { animatedFraction },
                color = accentColor,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.14f))
                ) {
                    Icon(
                        imageVector = when {
                            progress.isCompleted -> Icons.Filled.CheckCircle
                            isDeleteOp -> Icons.Filled.Delete
                            isRestoreOp -> Icons.Filled.RestoreFromTrash
                            isArchiveCreateOp -> Icons.Filled.FolderZip
                            isExtractOp -> Icons.Filled.Unarchive
                            isInstallOp -> Icons.Filled.InstallMobile
                            isImportOp -> Icons.Filled.Download
                            isMoveOp -> Icons.AutoMirrored.Filled.DriveFileMove
                            else -> Icons.Filled.ContentCopy
                        },
                        contentDescription = progress.operationLabel,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (progress.isCompleted) {
                                "${progress.operationLabel} selesai"
                            } else {
                                progress.operationLabel
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        if (progress.currentFileName.isNotBlank()) {
                            Text(
                                text = " · ${progress.currentFileName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(Modifier.height(2.dp))

                    val etaPart = if (!progress.isCompleted && progress.etaMs >= 0L) {
                        " · Sisa ${FileFormatters.formatTransferTime(progress.etaMs)}"
                    } else {
                        ""
                    }
                    Text(
                        text = "${progress.percent}% · ${FileFormatters.formatSpeed(progress.speedBytesPerSec)} · ${
                            FileFormatters.formatTransferTime(progress.elapsedMs)
                        }$etaPart",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onExpand,
                    modifier = Modifier.testTag("minimized_transfer_expand_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.OpenInFull,
                        contentDescription = "Perbesar detail transfer",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = onCancelOrDismiss,
                    modifier = Modifier.testTag("minimized_transfer_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = if (progress.isCompleted) "Tutup" else "Batalkan transfer",
                        tint = if (progress.isCompleted) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun BusyOperationDialog(
    message: String
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier
                .padding(horizontal = 28.dp)
                .fillMaxWidth()
                .widthIn(max = 360.dp)
                .testTag("busy_operation_dialog")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                CircularProgressIndicator(
                    strokeWidth = 3.dp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp)
                )
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Mohon tunggu sebentar...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

