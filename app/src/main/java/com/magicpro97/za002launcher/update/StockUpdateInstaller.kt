package com.magicpro97.za002launcher.update

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Dedicated non-exported provider; only exact ready APK URI granted. */
class UpdateFileProvider : FileProvider()

/** Read-only capability evidence and explicit stock confirmation intent; never installs itself. */
internal class StockUpdateInstaller(private val context: Context) {
    private val authority = "${context.packageName}.updater-files"

    fun permissionAvailable(): Boolean = try {
        context.packageManager.canRequestPackageInstalls()
    } catch (_: RuntimeException) { false }

    private fun systemInstaller(uri: Uri): ComponentName? = try {
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri)
        val info = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
        if (info == null || !info.exported || !info.enabled ||
            info.applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0)
            null
        else ComponentName(info.packageName, info.name)
    } catch (_: RuntimeException) { null }

    private fun installerFor(uri: Uri): ComponentName? =
        if (permissionAvailable()) systemInstaller(uri) else null

    fun componentAvailable(): Boolean =
        systemInstaller(Uri.parse("content://$authority/verified_update/ready.apk")) != null

    // Normal permission must already be granted by owner through ordinary Android settings.
    fun available(): Boolean = installerFor(Uri.parse("content://$authority/verified_update/ready.apk")) != null

    fun confirmation(file: File): Intent? = try {
        val expected = File(context.filesDir, "app-updater/staging/ready.apk").canonicalFile
        if (!file.isFile || file.canonicalFile != expected) null
        else {
            val uri = FileProvider.getUriForFile(context, authority, file)
            val component = installerFor(uri)
            if (component == null) null else Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri)
                .setComponent(component).putExtra(Intent.EXTRA_RETURN_RESULT, true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } catch (_: RuntimeException) { null }
}
