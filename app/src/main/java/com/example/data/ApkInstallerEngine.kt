package com.example.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.zip.ZipFile

data class ApkInstallEvent(
    val success: Boolean,
    val message: String,
    val packageName: String? = null
)

object ApkInstallEventBus {
    private val _events = MutableSharedFlow<ApkInstallEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    fun emit(event: ApkInstallEvent) {
        _events.tryEmit(event)
    }
}

class ApkInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_RESULT) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val pkgName = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)
        val rawMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirmIntent) }.onFailure { err ->
                        ApkInstallEventBus.emit(
                            ApkInstallEvent(
                                success = false,
                                message = "Gagal membuka dialog instalasi sistem: ${err.message.orEmpty()}",
                                packageName = pkgName
                            )
                        )
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                val label = pkgName?.let { " ($it)" }.orEmpty()
                ApkInstallEventBus.emit(
                    ApkInstallEvent(
                        success = true,
                        message = "Aplikasi berhasil dipasang$label",
                        packageName = pkgName
                    )
                )
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                ApkInstallEventBus.emit(
                    ApkInstallEvent(
                        success = false,
                        message = "Pemasangan dibatalkan oleh pengguna",
                        packageName = pkgName
                    )
                )
            }
            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                ApkInstallEventBus.emit(
                    ApkInstallEvent(
                        success = false,
                        message = "Konflik paket: tanda tangan atau versi berbeda dengan aplikasi yang terpasang",
                        packageName = pkgName
                    )
                )
            }
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                ApkInstallEventBus.emit(
                    ApkInstallEvent(
                        success = false,
                        message = "Paket tidak kompatibel dengan perangkat atau versi Android ini",
                        packageName = pkgName
                    )
                )
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                ApkInstallEventBus.emit(
                    ApkInstallEvent(
                        success = false,
                        message = "Penyimpanan tidak cukup untuk memasang aplikasi",
                        packageName = pkgName
                    )
                )
            }
            PackageInstaller.STATUS_FAILURE_BLOCKED -> {
                ApkInstallEventBus.emit(
                    ApkInstallEvent(
                        success = false,
                        message = "Pemasangan diblokir oleh kebijakan perangkat / Play Protect",
                        packageName = pkgName
                    )
                )
            }
            else -> {
                val detail = rawMsg.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
                ApkInstallEventBus.emit(
                    ApkInstallEvent(
                        success = false,
                        message = "Pemasangan gagal$detail",
                        packageName = pkgName
                    )
                )
            }
        }
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "com.example.xplor.ACTION_APK_INSTALL_RESULT"
    }
}

data class ApkPackageMetadata(
    val fileName: String,
    val appLabel: String?,
    val packageName: String?,
    val versionName: String?,
    val versionCode: Long?,
    val minSdk: Int? = null,
    val targetSdk: Int? = null,
    val fileSizeBytes: Long,
    val isSplitBundle: Boolean,
    val splitApkCount: Int,
    val aabInfo: AabBundleInfo? = null
)

data class InstalledAppDetailedInfo(
    val appLabel: String,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val minSdk: Int?,
    val targetSdk: Int,
    val isSystemApp: Boolean,
    val isUpdatedSystemApp: Boolean,
    val apkPath: String,
    val splitCount: Int,
    val totalSizeBytes: Long,
    val firstInstallTime: Long,
    val lastUpdateTime: Long
)

object AppIconCache {
    private const val ICON_SIZE_PX = 72
    private val cache = LruCache<String, ImageBitmap>(120)

    fun peekInstalledAppIcon(packageName: String): ImageBitmap? = cache.get("pkg::$packageName")

    fun peekApkFileIcon(apkPath: String): ImageBitmap? = cache.get("apk::$apkPath")

    fun trimMemory(evictAll: Boolean = false) {
        if (evictAll) {
            cache.evictAll()
        } else {
            cache.trimToSize((cache.maxSize() / 3).coerceAtLeast(16))
        }
    }

    suspend fun loadInstalledAppIcon(context: Context, packageName: String): ImageBitmap? {
        val key = "pkg::$packageName"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                drawableToImageBitmap(drawable, ICON_SIZE_PX).also { bmp ->
                    cache.put(key, bmp)
                }
            }.getOrNull()
        }
    }

    suspend fun loadApkFileIcon(context: Context, apkPath: String): ImageBitmap? {
        val key = "apk::$apkPath"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val pm = context.packageManager
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(apkPath, 0)
                } ?: return@runCatching null
                val appInfo = pkgInfo.applicationInfo ?: return@runCatching null
                appInfo.sourceDir = apkPath
                appInfo.publicSourceDir = apkPath
                val drawable = appInfo.loadIcon(pm) ?: return@runCatching null
                drawableToImageBitmap(drawable, ICON_SIZE_PX).also { bmp ->
                    cache.put(key, bmp)
                }
            }.getOrNull()
        }
    }

    private fun drawableToImageBitmap(drawable: Drawable, sizePx: Int): ImageBitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val src = drawable.bitmap
            if (src.width <= sizePx && src.height <= sizePx) {
                return src.asImageBitmap()
            }
            val scaled = Bitmap.createScaledBitmap(src, sizePx, sizePx, true)
            return scaled.asImageBitmap()
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bitmap.asImageBitmap()
    }
}

sealed interface ApkInstallLaunchOutcome {
    data object PermissionRequired : ApkInstallLaunchOutcome
    data class Launched(val message: String) : ApkInstallLaunchOutcome
    data class Failed(val error: String) : ApkInstallLaunchOutcome
    data class AabRequiresConversion(val filePath: String, val message: String) : ApkInstallLaunchOutcome
}

object ApkInstallerEngine {

    fun canInstallPackages(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
    }

    fun buildUnknownSourcesSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    suspend fun inspectPackageFile(context: Context, file: File): ApkPackageMetadata =
        withContext(Dispatchers.IO) {
            val lower = file.name.lowercase(Locale.ROOT)
            if (lower.endsWith(".aab")) {
                val aab = AabBundleEngine.inspect(file)
                return@withContext ApkPackageMetadata(
                    fileName = file.name,
                    appLabel = aab.appLabel?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension,
                    packageName = aab.packageName,
                    versionName = aab.versionName,
                    versionCode = aab.versionCode,
                    minSdk = aab.minSdk,
                    targetSdk = aab.targetSdk,
                    fileSizeBytes = file.length(),
                    isSplitBundle = aab.embeddedApkCount > 0,
                    splitApkCount = aab.embeddedApkCount,
                    aabInfo = aab
                )
            }
            val isSingleApk = lower.endsWith(".apk")
            if (isSingleApk) {
                val pm = context.packageManager
                val pkgInfo = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageArchiveInfo(
                            file.absolutePath,
                            PackageManager.PackageInfoFlags.of(0L)
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageArchiveInfo(file.absolutePath, 0)
                    }
                }.getOrNull()
                val appInfo = pkgInfo?.applicationInfo?.apply {
                    sourceDir = file.absolutePath
                    publicSourceDir = file.absolutePath
                }
                val label = appInfo?.let { runCatching { pm.getApplicationLabel(it)?.toString() }.getOrNull() }
                val versionCode = pkgInfo?.let {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode
                    else @Suppress("DEPRECATION") it.versionCode.toLong()
                }
                ApkPackageMetadata(
                    fileName = file.name,
                    appLabel = label,
                    packageName = pkgInfo?.packageName,
                    versionName = pkgInfo?.versionName,
                    versionCode = versionCode,
                    minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) appInfo?.minSdkVersion else null,
                    targetSdk = appInfo?.targetSdkVersion,
                    fileSizeBytes = file.length(),
                    isSplitBundle = false,
                    splitApkCount = 1
                )
            } else {
                val apkCount = runCatching {
                    ZipFile(file).use { zip ->
                        val entries = zip.entries()
                        var count = 0
                        while (entries.hasMoreElements()) {
                            val e = entries.nextElement()
                            if (!e.isDirectory &&
                                !e.name.startsWith("__MACOSX/") &&
                                e.name.lowercase(Locale.ROOT).endsWith(".apk")
                            ) {
                                count++
                            }
                        }
                        count
                    }
                }.getOrDefault(0)
                ApkPackageMetadata(
                    fileName = file.name,
                    appLabel = file.nameWithoutExtension,
                    packageName = null,
                    versionName = null,
                    versionCode = null,
                    fileSizeBytes = file.length(),
                    isSplitBundle = apkCount > 0,
                    splitApkCount = apkCount
                )
            }
        }

    suspend fun installPackageFile(
        context: Context,
        file: File,
        allowSplitBundles: Boolean = true
    ): ApkInstallLaunchOutcome = withContext(Dispatchers.IO) {
        if (!file.exists() || !file.isFile) {
            return@withContext ApkInstallLaunchOutcome.Failed("File APK tidak ditemukan")
        }
        if (!canInstallPackages(context)) {
            return@withContext ApkInstallLaunchOutcome.PermissionRequired
        }

        val lower = file.name.lowercase(Locale.ROOT)
        if (lower.endsWith(".apk")) {
            val sessionRes = installSingleApkViaSession(context, file)
            if (sessionRes.isSuccess) {
                return@withContext ApkInstallLaunchOutcome.Launched(
                    "Menyiapkan pemasangan ${file.name}..."
                )
            }
            val intentRes = installSingleApkViaIntent(context, file)
            return@withContext intentRes.fold(
                onSuccess = { ApkInstallLaunchOutcome.Launched("Membuka pemasang sistem untuk ${file.name}") },
                onFailure = { err ->
                    ApkInstallLaunchOutcome.Failed(
                        err.message ?: sessionRes.exceptionOrNull()?.message ?: "Gagal memasang APK"
                    )
                }
            )
        }

        if (lower.endsWith(".aab")) {
            val aab = AabBundleEngine.inspect(file)
            if (aab.canDirectInstall) {
                val directRes = installSplitBundleViaSession(context, file)
                return@withContext directRes.fold(
                    onSuccess = { count ->
                        ApkInstallLaunchOutcome.Launched(
                            "Menyiapkan pemasangan ($count APK) dari ${file.name}..."
                        )
                    },
                    onFailure = { err ->
                        ApkInstallLaunchOutcome.Failed(err.message ?: "Gagal memasang paket AAB")
                    }
                )
            }
            return@withContext ApkInstallLaunchOutcome.AabRequiresConversion(
                filePath = file.absolutePath,
                message = "File AAB perlu dikonversi ke .apks/.apk via bundletool sebelum dapat dipasang di Android."
            )
        }

        if (!allowSplitBundles) {
            return@withContext ApkInstallLaunchOutcome.Failed(
                "Dukungan paket split (APKS/APKM/XAPK) dinonaktifkan di Tweaks"
            )
        }

        val bundleRes = installSplitBundleViaSession(context, file)
        bundleRes.fold(
            onSuccess = { count ->
                ApkInstallLaunchOutcome.Launched(
                    "Menyiapkan pemasangan paket split ($count APK) dari ${file.name}..."
                )
            },
            onFailure = { err ->
                ApkInstallLaunchOutcome.Failed(err.message ?: "Gagal memasang paket split")
            }
        )
    }

    private fun installSingleApkViaSession(context: Context, apkFile: File): Result<Unit> = runCatching {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            if (apkFile.length() > 0L) setSize(apkFile.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        var session: PackageInstaller.Session? = null
        try {
            session = installer.openSession(sessionId)
            session.openWrite("base.apk", 0L, apkFile.length().coerceAtLeast(0L)).use { out ->
                FileInputStream(apkFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
                session.fsync(out)
            }
            val callbackIntent = Intent(context, ApkInstallReceiver::class.java).apply {
                action = ApkInstallReceiver.ACTION_INSTALL_RESULT
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                sessionId,
                callbackIntent,
                pendingFlags
            )
            session.commit(pendingIntent.intentSender)
        } catch (t: Throwable) {
            runCatching { session?.abandon() }
            runCatching { installer.abandonSession(sessionId) }
            throw t
        } finally {
            runCatching { session?.close() }
        }
    }

    private fun installSingleApkViaIntent(context: Context, apkFile: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun installSplitBundleViaSession(context: Context, bundleFile: File): Result<Int> = runCatching {
        ZipFile(bundleFile).use { zip ->
            val apkEntries = mutableListOf<java.util.zip.ZipEntry>()
            val entries = zip.entries()
            var hasDirectManifest = false
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory || e.name.startsWith("__MACOSX/")) continue
                if (e.name.equals("AndroidManifest.xml", ignoreCase = true)) {
                    hasDirectManifest = true
                }
                if (e.name.lowercase(Locale.ROOT).endsWith(".apk")) {
                    apkEntries.add(e)
                }
            }

            if (apkEntries.isEmpty()) {
                if (hasDirectManifest) {
                    installSingleApkViaSession(context, bundleFile).getOrThrow()
                    return@use 1
                }
                error("Tidak ditemukan file .apk di dalam ${bundleFile.name}")
            }

            val totalBytes = apkEntries.sumOf { it.size.coerceAtLeast(0L) }
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                if (totalBytes > 0L) setSize(totalBytes)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }
            val sessionId = installer.createSession(params)
            var session: PackageInstaller.Session? = null
            try {
                session = installer.openSession(sessionId)
                apkEntries.forEachIndexed { idx, entry ->
                    val safeName = entry.name
                        .substringAfterLast('/')
                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                        .ifBlank { "split_$idx.apk" }
                    val sizeBytes = if (entry.size > 0L) entry.size else -1L
                    session.openWrite("${idx}_$safeName", 0L, sizeBytes).use { out ->
                        zip.getInputStream(entry).use { input ->
                            input.copyTo(out, bufferSize = 64 * 1024)
                        }
                        session.fsync(out)
                    }
                }
                val callbackIntent = Intent(context, ApkInstallReceiver::class.java).apply {
                    action = ApkInstallReceiver.ACTION_INSTALL_RESULT
                }
                val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callbackIntent,
                    pendingFlags
                )
                session.commit(pendingIntent.intentSender)
                apkEntries.size
            } catch (t: Throwable) {
                runCatching { session?.abandon() }
                runCatching { installer.abandonSession(sessionId) }
                throw t
            } finally {
                runCatching { session?.close() }
            }
        }
    }

    suspend fun inspectInstalledApp(
        context: Context,
        packageName: String
    ): InstalledAppDetailedInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val pm = context.packageManager
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            val appInfo = pkgInfo.applicationInfo ?: return@runCatching null
            val basePath = appInfo.publicSourceDir ?: appInfo.sourceDir ?: return@runCatching null
            val baseFile = File(basePath)
            val splits = appInfo.splitPublicSourceDirs?.filter { it.isNotBlank() && File(it).exists() }
                ?: appInfo.splitSourceDirs?.filter { it.isNotBlank() && File(it).exists() }
                ?: emptyList()
            val label = runCatching { pm.getApplicationLabel(appInfo)?.toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: packageName
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            val isSys = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSys = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val totalSize = baseFile.length() + splits.sumOf { runCatching { File(it).length() }.getOrDefault(0L) }
            InstalledAppDetailedInfo(
                appLabel = label,
                packageName = packageName,
                versionName = pkgInfo.versionName,
                versionCode = versionCode,
                minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) appInfo.minSdkVersion else null,
                targetSdk = appInfo.targetSdkVersion,
                isSystemApp = isSys && !isUpdatedSys,
                isUpdatedSystemApp = isUpdatedSys,
                apkPath = basePath,
                splitCount = splits.size,
                totalSizeBytes = totalSize,
                firstInstallTime = pkgInfo.firstInstallTime,
                lastUpdateTime = pkgInfo.lastUpdateTime
            )
        }.getOrNull()
    }

    fun launchInstalledApp(context: Context, packageName: String): Result<Unit> = runCatching {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: error("Aplikasi ini tidak memiliki layar peluncur (launcher)")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openAppInfoSettings(context: Context, packageName: String): Result<Unit> = runCatching {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun uninstallApp(context: Context, packageName: String): Result<Unit> = runCatching {
        val intent = Intent(Intent.ACTION_DELETE).apply {
            data = Uri.parse("package:$packageName")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
