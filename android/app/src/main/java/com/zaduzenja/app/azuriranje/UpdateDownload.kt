package com.zaduzenja.app.azuriranje

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

/** Instalirana verzija („1.1“) iz sistema, bez oslanjanja na BuildConfig. */
internal fun installedVersionName(context: Context): String = try {
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0)
    }
    info.versionName.orEmpty()
} catch (e: PackageManager.NameNotFoundException) {
    ""
}

/**
 * Otvara preuzimanje APK-a u pregledaču; instalaciju posle toga vodi sistem. Aplikacija namerno nema
 * dozvolu REQUEST_INSTALL_PACKAGES: zbog nje Play Protect ovakve aplikacije proglašava štetnim.
 */
internal fun openUpdateDownload(context: Context, update: AvailableUpdate): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.apkUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
}
