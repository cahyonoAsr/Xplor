package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AabBundleInfo
import com.example.data.FileFormatters
import com.example.data.SiblingInstallablePackage
import com.example.ui.theme.FileTypeColors
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AabInstallerSheetContent(
    fileName: String,
    aabInfo: AabBundleInfo,
    openAsZipLabel: String,
    onInstallDirect: () -> Unit,
    onInstallSibling: (SiblingInstallablePackage) -> Unit,
    onExtractAll: () -> Unit,
    onExtractDeviceAbi: () -> Unit,
    onOpenAsZip: () -> Unit,
    onCommandCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val copyToClipboard: (String, String) -> Unit = { label, text ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
        onCommandCopied(label)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
    ) {
        // Metadata badges
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            AabStatusChip(
                icon = if (aabInfo.isSigned) Icons.Filled.VerifiedUser else Icons.Filled.Warning,
                text = if (aabInfo.isSigned) "Tertandatangani" else "Belum signed",
                isPositive = aabInfo.isSigned
            )
            if (aabInfo.modules.isNotEmpty()) {
                AabStatusChip(
                    icon = Icons.Filled.FolderOpen,
                    text = "${aabInfo.modules.size} modul: ${aabInfo.modules.take(2).joinToString(", ")}",
                    isPositive = true
                )
            }
            if (aabInfo.abis.isNotEmpty()) {
                AabStatusChip(
                    icon = Icons.Filled.Memory,
                    text = if (aabInfo.isCompatibleWithDevice) {
                        "ABI cocok: ${aabInfo.compatibleAbis.joinToString(", ")}"
                    } else {
                        "ABI: ${aabInfo.abis.joinToString(", ")}"
                    },
                    isPositive = aabInfo.isCompatibleWithDevice
                )
            }
            if (aabInfo.dexCount > 0 || aabInfo.nativeLibCount > 0) {
                AabStatusChip(
                    icon = Icons.Filled.Info,
                    text = "${aabInfo.dexCount} DEX · ${aabInfo.nativeLibCount} .so",
                    isPositive = true
                )
            }
        }

        // Case 1: Actually contains installable APKs (or misnamed APK)
        if (aabInfo.canDirectInstall) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (aabInfo.embeddedApkCount > 0) {
                            "Ditemukan ${aabInfo.embeddedApkCount} paket APK di dalam file ini. Dapat langsung dipasang."
                        } else {
                            "File ini memiliki manifest APK biner langsung dan dapat dipasang."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onInstallDirect,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("aab_install_direct_btn")
                ) {
                    Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (aabInfo.embeddedApkCount > 1) "Pasang (${aabInfo.embeddedApkCount} APK)" else "Pasang",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FilledTonalButton(
                    onClick = onOpenAsZip,
                    modifier = Modifier.testTag("aab_open_as_zip_btn")
                ) {
                    Icon(Icons.Filled.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(openAsZipLabel, maxLines = 1)
                }
            }
        } else {
            // Case 2: Sibling .apks / .apk matched in same folder -> 1-tap install!
            if (aabInfo.siblingInstallables.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = "Paket Siap Pasang Ditemukan di Folder Sama",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        aabInfo.siblingInstallables.forEachIndexed { idx, pkg ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.InstallMobile,
                                    contentDescription = null,
                                    tint = FileTypeColors.Apk,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = pkg.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${if (pkg.isSplitBundle) "Split Bundle" else "APK"} · ${FileFormatters.formatBytes(pkg.sizeBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = { onInstallSibling(pkg) },
                                    modifier = Modifier.testTag("aab_install_sibling_btn_$idx")
                                ) {
                                    Text("Pasang", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // Honest Android OS explanation + bundletool conversion commands
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Text(
                        text = "Format Publikasi Play Store (.aab)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "Android OS tidak dapat memasang .aab mentah secara langsung karena manifest dan resource masih berbentuk protobuf. Konversikan ke .apks/.apk dengan bundletool (atau pasang file .apks/.apk hasil build di atas).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = aabInfo.universalBundletoolCommand,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilledTonalButton(
                            onClick = { copyToClipboard("Perintah Universal APK", aabInfo.universalBundletoolCommand) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("aab_copy_universal_cmd_btn")
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Salin Universal", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { copyToClipboard("Perintah Install ke HP", aabInfo.deviceBundletoolCommand) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("aab_copy_device_cmd_btn")
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Salin ADB", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            // Primary local actions: Extract & Open as ZIP
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = if (aabInfo.abis.size > 1 && aabInfo.compatibleAbis.isNotEmpty()) {
                        onExtractDeviceAbi
                    } else {
                        onExtractAll
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("aab_extract_primary_btn")
                ) {
                    Icon(Icons.Filled.Unarchive, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (aabInfo.abis.size > 1 && aabInfo.compatibleAbis.isNotEmpty()) {
                            "Ekstrak ABI HP"
                        } else {
                            "Ekstrak AAB"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FilledTonalButton(
                    onClick = onOpenAsZip,
                    modifier = Modifier.testTag("aab_open_as_zip_btn")
                ) {
                    Icon(Icons.Filled.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(openAsZipLabel, maxLines = 1)
                }
            }

            if (aabInfo.abis.size > 1 && aabInfo.compatibleAbis.isNotEmpty()) {
                OutlinedButton(
                    onClick = onExtractAll,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("aab_extract_all_btn")
                ) {
                    Icon(Icons.Filled.Unarchive, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Ekstrak Semua ABI ($fileName)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun AabStatusChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    isPositive: Boolean
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (isPositive) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isPositive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = if (isPositive) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onErrorContainer
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
