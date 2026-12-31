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
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference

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

/** Callback samples publish to their captured generation only. No lock spans an Android query. */
internal class UpdateNetworkEvidence(private val onInvalidated: () -> Unit) {
    internal class Generation {
        @Volatile var validated = false
    }

    private val current = AtomicReference(Generation())
    val generation: Generation get() = current.get()
    val validated: Boolean get() = generation.validated

    fun clear() { current.set(Generation()) }

    fun invalidate() {
        clear()
        onInvalidated()
    }

    fun refresh(sample: () -> Boolean) {
        val observed = generation
        observed.validated = sample()
    }

    /** A worker may observe loss without a following callback. Reuse the owner's existing events. */
    fun eligibleOnEvent(pending: Boolean, sample: () -> Boolean): Boolean {
        val observed = generation
        if (!observed.validated) {
            if (!pending) return false
            observed.validated = sample()
            return observed === generation && observed.validated
        }
        return sample() && observed === generation && observed.validated
    }

    /** A late negative from A must not clear B, cancel its work or reset its stable interval. */
    fun recheck(expected: Generation, sample: () -> Boolean): Boolean {
        if (generation !== expected) return false
        if (sample()) return generation === expected && expected.validated
        if (current.compareAndSet(expected, Generation())) onInvalidated()
        return false
    }
}

internal const val UPDATE_STABLE_MS = 60_000L

internal inline fun updateInternetEligible(hasCapability: (Int) -> Boolean): Boolean = try {
    hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
} catch (_: RuntimeException) { false }

internal fun currentUpdateInternet(context: Context): Boolean = try {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val network = manager?.activeNetwork
    val caps = network?.let { manager.getNetworkCapabilities(it) }
    caps != null && updateInternetEligible(caps::hasCapability) && manager.activeNetwork == network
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
