package com.example.data

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.compose.runtime.Immutable
import java.io.File
import java.util.Locale

@Immutable
data class UsbOtgVolumeInfo(
    val uuid: String?,
    val label: String,
    val mountPath: String?,
    val isReadable: Boolean,
    val isWritable: Boolean,
    val freeBytes: Long?,
    val totalBytes: Long?,
    val isLikelyUsbOtg: Boolean
)

@Immutable
data class UsbOtgStatus(
    val volumes: List<UsbOtgVolumeInfo>,
    val usbMassStorageDevices: List<String>
) {
    val hasConnectedDevice: Boolean
        get() = volumes.isNotEmpty() || usbMassStorageDevices.isNotEmpty()
}

object UsbOtgHelper {

    fun detectUsbOtg(context: Context): UsbOtgStatus {
        val usbDevices = mutableListOf<String>()
        runCatching {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            usbManager?.deviceList?.values?.forEach { dev ->
                var isMassStorage = dev.deviceClass == UsbConstants.USB_CLASS_MASS_STORAGE
                if (!isMassStorage) {
                    for (i in 0 until dev.interfaceCount) {
                        if (dev.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE) {
                            isMassStorage = true
                            break
                        }
                    }
                }
                if (isMassStorage) {
                    val title = listOfNotNull(
                        dev.manufacturerName?.trim()?.takeIf { it.isNotEmpty() },
                        dev.productName?.trim()?.takeIf { it.isNotEmpty() }
                    ).joinToString(" ").ifBlank { "USB Storage (${dev.deviceName})" }
                    usbDevices.add(title)
                }
            }
        }

        val volumes = mutableListOf<UsbOtgVolumeInfo>()
        val seenPaths = HashSet<String>()

        runCatching {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
            sm?.storageVolumes?.forEach { vol ->
                if (!vol.isPrimary && vol.isRemovable && vol.state == Environment.MEDIA_MOUNTED) {
                    val desc = runCatching { vol.getDescription(context) }.getOrNull().orEmpty()
                    val uuid = vol.uuid
                    val dir: File? = resolveVolumeDirectory(vol)
                    val path = dir?.absolutePath
                    if (path != null) seenPaths.add(path)

                    val lowerDesc = desc.lowercase(Locale.ROOT)
                    val lowerPath = path.orEmpty().lowercase(Locale.ROOT)
                    val likelyOtg = lowerDesc.contains("usb") ||
                        lowerDesc.contains("otg") ||
                        lowerDesc.contains("flash") ||
                        lowerDesc.contains("mass") ||
                        lowerPath.contains("usb") ||
                        lowerPath.contains("otg") ||
                        usbDevices.isNotEmpty()

                    val readable = dir != null && dir.exists() && dir.canRead()
                    val writable = dir != null && dir.exists() && dir.canWrite()
                    val (free, total) = if (readable && dir != null) querySpace(dir) else (null to null)

                    volumes.add(
                        UsbOtgVolumeInfo(
                            uuid = uuid,
                            label = desc.ifBlank { uuid?.let { "USB ($it)" } ?: "USB OTG" },
                            mountPath = path,
                            isReadable = readable,
                            isWritable = writable,
                            freeBytes = free,
                            totalBytes = total,
                            isLikelyUsbOtg = likelyOtg
                        )
                    )
                }
            }
        }

        // Also probe common Android OTG mount directories not yet listed
        val probeCandidates = listOf(
            File("/storage/usbotg"),
            File("/storage/UsbDriveA"),
            File("/storage/UsbDriveB"),
            File("/mnt/usb_storage"),
            File("/mnt/media_rw")
        )
        for (cand in probeCandidates) {
            if (!cand.exists()) continue
            if (cand.absolutePath == "/mnt/media_rw") {
                cand.listFiles()?.filter { it.isDirectory && it.canRead() }?.forEach { sub ->
                    if (seenPaths.add(sub.absolutePath)) {
                        val (free, total) = querySpace(sub)
                        volumes.add(
                            UsbOtgVolumeInfo(
                                uuid = sub.name,
                                label = "USB OTG (${sub.name})",
                                mountPath = sub.absolutePath,
                                isReadable = true,
                                isWritable = sub.canWrite(),
                                freeBytes = free,
                                totalBytes = total,
                                isLikelyUsbOtg = true
                            )
                        )
                    }
                }
            } else if (cand.isDirectory && cand.canRead() && seenPaths.add(cand.absolutePath)) {
                val (free, total) = querySpace(cand)
                volumes.add(
                    UsbOtgVolumeInfo(
                        uuid = cand.name,
                        label = "USB OTG (${cand.name})",
                        mountPath = cand.absolutePath,
                        isReadable = true,
                        isWritable = cand.canWrite(),
                        freeBytes = free,
                        totalBytes = total,
                        isLikelyUsbOtg = true
                    )
                )
            }
        }

        return UsbOtgStatus(
            volumes = volumes,
            usbMassStorageDevices = usbDevices
        )
    }

    /**
     * Builds an Intent that opens Android's Storage Access Framework directly inside the target USB OTG volume
     * (API 29+ via StorageVolume.createOpenDocumentTreeIntent), or falls back to standard OpenDocumentTree.
     */
    fun buildOtgMountIntent(context: Context, targetUuid: String? = null): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
                val removable = sm?.storageVolumes?.filter {
                    !it.isPrimary && it.isRemovable && it.state == Environment.MEDIA_MOUNTED
                }.orEmpty()
                val chosen = if (!targetUuid.isNullOrBlank()) {
                    removable.firstOrNull { it.uuid == targetUuid }
                } else {
                    removable.firstOrNull {
                        val d = runCatching { it.getDescription(context) }.getOrNull().orEmpty().lowercase(Locale.ROOT)
                        d.contains("usb") || d.contains("otg")
                    } ?: removable.firstOrNull()
                }
                if (chosen != null) {
                    return chosen.createOpenDocumentTreeIntent()
                }
            }
        }
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
    }

    private fun resolveVolumeDirectory(volume: StorageVolume): File? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            volume.directory?.let { return it }
        }
        val uuid = volume.uuid
        if (!uuid.isNullOrBlank()) {
            val candidate = File("/storage/$uuid")
            if (candidate.exists()) return candidate
        }
        return null
    }

    private fun querySpace(dir: File): Pair<Long?, Long?> {
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes to stat.totalBytes
        }.getOrElse { null to null }
    }
}
