package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.activitycenter.SCREENSHOT_RELATIVE_DIR
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.BugSnapshot
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.speed.UsbSpeed
import com.magicpro97.za002launcher.domain.HERMES
import com.magicpro97.za002launcher.domain.SshDiagnostics
import com.magicpro97.za002launcher.domain.SshShared
import com.magicpro97.za002launcher.domain.sshEnabled
import com.magicpro97.za002launcher.domain.sshFingerprint
import javax.inject.Inject
import javax.inject.Singleton
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.util.Log
import com.magicpro97.za002launcher.detect.CameraPreviewBridge
import com.magicpro97.za002launcher.detect.LauncherWindow
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.file.nonefs.NoneFileSystemFactory
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.pubkey.UserAuthPublicKeyFactory
import org.apache.sshd.server.command.AbstractCommandSupport
import org.apache.sshd.server.forward.RejectAllForwardingFilter
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider

/**
 * Files this app published under [path]. Scoped storage on Android 10 hides /sdcard from
 * [java.io.File], while MediaStore opens an app's own rows without any storage permission.
 */
internal class MediaFolder(ctx: Context, private val collection: Uri, private val path: String) : SshShared {
    private val resolver = ctx.contentResolver
    private val owner = ctx.packageName

    override fun files() = rows().keys.toList()

    override fun open(path: String): FileInputStream = ParcelFileDescriptor.AutoCloseInputStream(
        checkNotNull(resolver.openFileDescriptor(rows().getValue(path), "r")),
    )

    private fun rows(): Map<String, Uri> = buildMap {
        checkNotNull(resolver.query(
            collection, arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.RELATIVE_PATH),
            "(${MediaColumns.RELATIVE_PATH} = ? OR ${MediaColumns.RELATIVE_PATH} LIKE ?) AND " +
                "owner_package_name = ? AND ${MediaColumns.IS_PENDING} = 0",
            arrayOf(path, "$path/%", owner), null,
        )).use { row ->
            while (row.moveToNext()) {
                val name = row.getString(1) ?: continue
                val folder = row.getString(2).removePrefix(path).trim('/')
                put(if (folder.isEmpty()) name else "$folder/$name", ContentUris.withAppendedId(collection, row.getLong(0)))
            }
        }
    }
}

internal class DiagnosticState @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val launcherWindow: LauncherWindow,
    private val cameraPreviewBridge: CameraPreviewBridge,
    private val gearSource: GearSource,
    private val usbSpeed: UsbSpeed,
    private val drivingLock: DrivingLock,
) {
    fun read(status: String): List<String> = buildList {
        fun field(key: String, read: () -> Any?) {
            val value = runCatching { read() }.getOrNull() ?: "unavailable"
            add("$key=$value")
        }
        field("versionCode") { BuildConfig.VERSION_CODE }
        field("elapsedMs") { SystemClock.elapsedRealtime() }
        field("canAgeMs") { drivingLock.driving.value?.let { SystemClock.elapsedRealtime() - it.atMs } }
        addAll(com.magicpro97.za002launcher.detect.RearRange.latest)
        field("gear") { gearSource.gear }
        field("speed") { usbSpeed.kmh.value }
        field("reversing") { gearSource.reversing }
        field("screenOn") { ctx.getSystemService(PowerManager::class.java)?.isInteractive }
        field("freeSdcardMb") { File("/sdcard").usableSpace / 1048576 }
        field("freeDataMb") { ctx.filesDir.usableSpace / 1048576 }
        // Registered in ScreenCaptureService.onCreate and cleared in onDestroy,
        // including preview-only sessions where analysis is intentionally off.
        field("dvrAlive") { cameraPreviewBridge.reconcileCamera != null }
        field("paneOpen") { launcherWindow.appPane != null }
        field("panePackage") { launcherWindow.panePackage }
        field("ssh") { if (status.startsWith("On ")) "On" else "Off" }
    }
}

@Singleton
internal class DiagnosticSsh @Inject constructor(
    private val appLog: AppLog,
    private val stateProvider: DiagnosticState,
    private val bugSnapshot: BugSnapshot,
) {
    private var pending: String? = null

    @Synchronized
    private fun requestScreenshot(ctx: Context) {
        val token = java.util.UUID.randomUUID().toString()
        pending = token
        ctx.startActivity(Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("sshScreenshot", token))
    }

    @Synchronized
    fun consume(ctx: Context, intent: Intent): Boolean {
        val token = pending ?: return false
        if (intent.getStringExtra("sshScreenshot") != token) return false
        pending = null
        return enabled(ctx)
    }

    private val _status = MutableStateFlow("Off")
    val status: StateFlow<String> = _status.asStateFlow()
    private val worker = Executors.newSingleThreadExecutor()
    private var active: SshServer? = null
    private var web: MediaWebServer? = null
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ssh", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = prefs(ctx).run {
        sshEnabled(getBoolean("enabled", false), getString("approved", null))
    }

    fun setEnabled(ctx: Context, value: Boolean) {
        prefs(ctx).edit().putBoolean("enabled", value).apply {
            if (value) putString("approved", HERMES)
        }.apply()
        restore(ctx)
    }

    fun state() = stateProvider.read(status.value)

    fun restore(context: Context) {
        val ctx = context.applicationContext
        if (ctx.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return
        worker.execute {
            val enabled = enabled(ctx)
            try {
                if (!enabled) {
                    web?.stop()
                    web = null
                } else if (web?.running != true) {
                    web = MediaWebServer(ctx, appLog).also { it.start() }
                }
            } catch (e: Throwable) {
                MediaWebServer.failure(appLog, e)
            }
            if (!enabled) {
                runCatching { active?.stop(true) }.onFailure { Log.e("DiagnosticSsh", "Close", it) }
                active = null
                _status.value = "Off"
            } else if (active == null) {
                var server: SshServer? = null
                try {
                    _status.value = "Starting"
                    val diagnostics = SshDiagnostics(mapOf(
                        "logs" to File(ctx.filesDir, "logs"),
                        // Snapshots that could not reach shared storage, including those from v249 and older.
                        "bugs" to File(ctx.filesDir, "bugs"),
                    ), mapOf(
                        "download" to MediaFolder(ctx, MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/za002-launcher"),
                        "quad" to com.magicpro97.za002launcher.domain.QuadStore(ctx.noBackupFilesDir),
                        "pictures" to MediaFolder(ctx, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, SCREENSHOT_RELATIVE_DIR),
                    ), state = ::state, snapshot = { bugSnapshot.write(ctx, it, "ssh") }) {
                        appLog.writeProbe("ssh screenshot requested")
                        Log.i("DiagnosticSsh", "ssh screenshot requested")
                        requestScreenshot(ctx)
                    }
                    org.apache.sshd.common.util.io.PathUtils.setUserHomeFolderResolver { ctx.filesDir.toPath() }
                    org.apache.sshd.common.util.OsUtils.setCurrentUser("launcher")
                    server = SshServer.setUpDefaultServer()
                    server.host = "0.0.0.0"
                    server.port = 8022
                    val keys = SimpleGeneratorHostKeyProvider(File(ctx.filesDir, "ssh-host").toPath()).apply {
                        algorithm = "RSA"
                        keySize = 3072
                    }
                    val fingerprint = KeyUtils.getFingerPrint(keys.loadKeys(null).first().public)
                    server.keyPairProvider = keys
                    server.userAuthFactories = listOf(UserAuthPublicKeyFactory.INSTANCE)
                    server.setPublickeyAuthenticator { user, key, _ ->
                        user == "hermes" && enabled(ctx) && KeyUtils.getFingerPrint(key) == sshFingerprint(HERMES)
                    }
                    server.forwardingFilter = RejectAllForwardingFilter.INSTANCE
                    server.fileSystemFactory = NoneFileSystemFactory.INSTANCE
                    server.setCommandFactory { _, cmd ->
                        object : AbstractCommandSupport("diagnostic", null) {
                            override fun run() {
                                try {
                                    check(enabled(ctx))
                                    diagnostics.execute(cmd, outputStream)
                                    outputStream.flush()
                                    onExit(0)
                                } catch (_: Exception) {
                                    try {
                                        errorStream.write("Denied or unavailable\n".toByteArray())
                                        errorStream.flush()
                                    } finally {
                                        onExit(1)
                                    }
                                }
                            }
                        }
                    }
                    server.start()
                    active = server
                    _status.value = "On $fingerprint"
                    Log.i("DiagnosticSsh", "SSH 8022 $fingerprint")
                    appLog.writeProbe("ssh 8022 $fingerprint")
                } catch (e: Throwable) {
                    runCatching { server?.stop(true) }.onFailure { Log.w("DiagnosticSsh", "Close", it) }
                    _status.value = "Error " + generateSequence(e) { it.cause }.last()
                    Log.e("DiagnosticSsh", "SSH 8022", e)
                    appLog.writeProbe("ssh 8022 ${_status.value}")
                }
            }
        }
    }
}
