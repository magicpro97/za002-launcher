package com.magicpro97.za002launcher.update

import android.content.Context
import android.system.Os
import android.system.OsConstants
import com.magicpro97.za002launcher.domain.update.InstalledUpdateIdentity
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.file.Files
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.ext.SdkExtensions
import java.io.File
import java.security.MessageDigest

internal fun installedUpdateIdentity(context: Context): InstalledUpdateIdentity? = try {
    val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    val signer = info.signingInfo?.apkContentsSigners?.singleOrNull()
    val application = info.applicationInfo
    val base = application?.sourceDir
    if (signer == null || application == null || base.isNullOrBlank() || info.packageName != "com.magicpro97.za002launcher") null
    else InstalledUpdateIdentity(info.longVersionCode, MessageDigest.getInstance("SHA-256")
        .digest(signer.toByteArray()).joinToString("") { "%02x".format(it) },
        base, info.splitNames.isNullOrEmpty() && application.splitSourceDirs.isNullOrEmpty())
} catch (_: RuntimeException) { null }
catch (_: PackageManager.NameNotFoundException) { null }

/** Metadata corroborates, never substitutes for a full package verifier. */
internal fun archiveMatchesUpdateMetadata(context: Context, file: File, packageName: String,
    versionCode: Long, signerSha256: String, versionName: String): Boolean = try {
    val info = context.packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
    val signer = info?.signingInfo?.apkContentsSigners?.singleOrNull()
    info != null && info.packageName == packageName && info.longVersionCode == versionCode &&
        info.versionName == versionName && info.applicationInfo?.minSdkVersion == 29 &&
        info.applicationInfo?.targetSdkVersion == 31 && info.splitNames.isNullOrEmpty() &&
        signer != null && MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
            .joinToString("") { "%02x".format(it) } == signerSha256
} catch (_: RuntimeException) { false }

internal fun updateWifiEligible(caps: NetworkCapabilities): Boolean = try {
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE) &&
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN) &&
        !(Build.VERSION.SDK_INT >= 31 && caps.hasTransport(NetworkCapabilities.TRANSPORT_USB)) &&
        !(Build.VERSION.SDK_INT >= 34 && caps.hasTransport(NetworkCapabilities.TRANSPORT_THREAD)) &&
        !(Build.VERSION.SDK_INT >= 35 && caps.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE)) &&
        !(Build.VERSION.SDK_INT >= 34 && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 12 &&
            caps.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE))
} catch (_: RuntimeException) { false }
catch (_: LinkageError) { false }

internal fun currentUpdateWifi(context: Context): Boolean = try {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val network = manager?.activeNetwork
    val caps = network?.let { manager?.getNetworkCapabilities(it) }
    caps != null && updateWifiEligible(caps) && manager?.activeNetwork == network
} catch (_: RuntimeException) { false }

/** Public boot counter; unknown is conservative. */
internal fun updateBootCount(context: Context): Int? = try {
    android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT)
        .takeIf { it >= 0 }
} catch (_: Exception) { null }


/** Opens only the PackageManager-provided base file, no broad storage access. */
internal fun openInstalledBase(path: String, expectedBytes: Long): InputStream? {
    val file = File(path)
    if (!file.isFile || Files.isSymbolicLink(file.toPath()) || file.length() != expectedBytes) return null
    val input = FileInputStream(file)
    try {
        val before = Os.fstat(input.fd)
        fun same(now: android.system.StructStat): Boolean =
            before.st_dev == now.st_dev && before.st_ino == now.st_ino &&
                before.st_size == now.st_size && before.st_mtime == now.st_mtime && before.st_ctime == now.st_ctime
        if (!OsConstants.S_ISREG(before.st_mode) || before.st_size != expectedBytes ||
            !same(Os.stat(path))) { input.close(); return null }
        return object : FilterInputStream(input) {
            override fun close() {
                try {
                    check(same(Os.fstat(input.fd)) && same(Os.stat(path))) { "Installed base changed during verification" }
                } finally { super.close() }
            }
        }
    } catch (_: Exception) {
        input.close()
        return null
    }
}
