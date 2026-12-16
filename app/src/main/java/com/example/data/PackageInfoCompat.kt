package com.example.data

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build

/**
 * Compatibility helpers for Android 13 (API 33+) PackageManager flag APIs,
 * replacing deprecated int-flag overloads cleanly across minSdk 24..targetSdk 36.
 */
object PackageInfoCompat {

    fun getPackageInfoOrNull(pm: PackageManager, packageName: String, flags: Long = 0L): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, flags.toInt())
            }
        }.getOrNull()
    }

    fun getApplicationInfo(pm: PackageManager, packageName: String, flags: Long = 0L): ApplicationInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(flags))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(packageName, flags.toInt())
        }
    }

    fun getPackageArchiveInfoOrNull(pm: PackageManager, archiveFilePath: String, flags: Long = 0L): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(archiveFilePath, PackageManager.PackageInfoFlags.of(flags))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(archiveFilePath, flags.toInt())
            }
        }.getOrNull()
    }

    fun queryIntentActivitiesCompat(pm: PackageManager, intent: Intent, flags: Long = 0L): List<ResolveInfo> {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, flags.toInt())
            }
        }.getOrDefault(emptyList())
    }
}
