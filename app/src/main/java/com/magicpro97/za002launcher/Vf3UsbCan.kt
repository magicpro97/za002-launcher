package com.magicpro97.za002launcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.FtdiSerialDriver
import com.hoho.android.usbserial.driver.ProbeTable
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.USB_CAN_STALE_TIMEOUT_MS
import com.magicpro97.za002launcher.domain.adas.NearField
import com.magicpro97.za002launcher.domain.adas.NearFieldGate
import kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.io.IOException

internal fun vf3FrameFlow() =
    MutableSharedFlow<Vf3CanFrame>(extraBufferCapacity = 8, onBufferOverflow = DROP_OLDEST)

/**
 * Decoded frame from the VinFast VF3 internal USB-Serial CAN adapter (19200 8N1) used by the
 * vendor TMAS launcher (`TMAS_T500_VF3_ODO_v1_5.apk`).
 *
 * Flat primitive-only data class (automatically stable under Compose Strong Skipping Mode).
 */
data class Vf3CanFrame(
    val speedKmh: Int,
    val gear: String?,
    val parkingBrake: Boolean,
    val doorMask: Int,
    val trunkOpen: Boolean,
    val seatbeltWarn: Boolean,
    val climateFlow: Int?,
    val fanLevel: Int?,
    val acOn: Boolean,
    val ready: Boolean,
    val eco: Boolean,
    val batteryPercent: Int?,
    val rangeKm: Int?,
    val powerPercent: Int?,
    val turnLeft: Boolean,
    val turnRight: Boolean,
    val hazard: Boolean,
    val highBeam: Boolean,
    val lowBeam: Boolean,
    val fogLight: Boolean,
) {
    /** True when any side door bit (`b6 & 0x0F`) is open. */
    val doorOpen: Boolean get() = doorMask != 0

    /** Left side door(s) open (bit 0 = front-left, bit 2 = rear-left). */
    val leftDoorOpen: Boolean get() = (doorMask and 0x05) != 0

    /** Right side door(s) open (bit 1 = front-right, bit 3 = rear-right). */
    val rightDoorOpen: Boolean get() = (doorMask and 0x0A) != 0
}

/**
 * Live diagnostic status for the VF3 USB-Serial CAN link, surfaced in Launcher Settings and
 * periodic coalesced `AppLog` heartbeats.
 */
@Immutable
data class UsbCanStatus(
    val detectedDevices: String = "none",
    val targetVidPid: String? = null,
    val hasPermission: Boolean = false,
    val connected: Boolean = false,
    val framesReceived: Long = 0L,
    val lastFrameAtMs: Long = 0L,
    val lastError: String? = null,
)

/**
 * Lightweight process-wide holder for the live VF3 CAN speed so [com.magicpro97.za002launcher.detect.ScreenCaptureService]
 * can compute speed-dependent ADAS range bands directly from USB CAN without reading static `Settings.System` keys.
 */
internal object LiveCanBus {
    private val _laneDriving = MutableStateFlow<com.magicpro97.za002launcher.detect.LaneDrivingSnapshot?>(null)
    val laneDriving = _laneDriving.asStateFlow()

    fun updateLaneDriving(frame: Vf3CanFrame, now: Long) {
        _laneDriving.value = com.magicpro97.za002launcher.detect.LaneDrivingSnapshot(
            frame.gear, frame.speedKmh, frame.turnLeft, frame.turnRight, frame.hazard, now,
        )
    }

    @Volatile var parkedFrameAtMs: Long = 0L
        private set

    fun updateParkedFrame(gear: String?, speedKmh: Int, nowMs: Long) {
        parkedFrameAtMs = if (gear == "P" && speedKmh == 0) nowMs else 0L
    }

    private val _driving = MutableStateFlow<DrivingSample?>(null)
    val driving = _driving.asStateFlow()

    fun updateDriving(raw: Vf3CanFrame, confirmed: Vf3CanFrame?, now: Long) {
        _driving.value = DrivingSample(
            gear = raw.gear.takeIf { it == confirmed?.gear },
            speedKmh = maxOf(raw.speedKmh, confirmed?.speedKmh ?: 0),
            parkedConfirmed = raw.gear == "P" && confirmed?.gear == "P" &&
                raw.speedKmh == 0 && confirmed.speedKmh == 0,
            atMs = now,
        )
    }

    @Volatile var speedKmh: Int? = null
    private val reverseInputs = MutableStateFlow(ReverseInputs())
    val reversing: Boolean get() = reverseInputs.value.active
    val mcuReversing: Boolean get() = reverseInputs.value.mcuReverse
    val reverseChanges = reverseInputs.map { it.active }.distinctUntilChanged()
    var gear: String?
        get() = reverseInputs.value.usbGear
        set(value) {
            reverseInputs.update { if (it.usbGear == value) it else it.copy(usbGear = value) }
        }

    fun setMcuReverse(active: Boolean) {
        reverseInputs.update { it.copy(mcuReverse = active) }
    }

    fun setMirroredGear(gear: String?) {
        reverseInputs.update { it.copy(mirroredGear = gear) }
    }
    @Volatile var leftSignal: Boolean = false
    @Volatile var rightSignal: Boolean = false

    private val nearFieldGate = NearFieldGate()
    private val _nearField = MutableStateFlow(NearField.NONE)

    /** Debounced radar bytes b4 (front) / b5 (rear); layout unverified, see [NearField]. */
    val nearField = _nearField.asStateFlow()

    fun updateNearField(b4: Int, b5: Int, gear: String?, speedKmh: Int, nowMs: Long) {
        _nearField.value = nearFieldGate.update(b4, b5, gear, speedKmh, nowMs)
    }

    fun clear() {
        nearFieldGate.reset()
        _nearField.value = NearField.NONE
        _laneDriving.value = null
        _driving.value = null
        parkedFrameAtMs = 0L
        speedKmh = null
        gear = null
        leftSignal = false
        rightSignal = false
    }
}

/** USB gear supersedes the Settings mirror; a positive MCU reverse is independent of both. */
internal data class ReverseInputs(
    val usbGear: String? = null,
    val mirroredGear: String? = null,
    val mcuReverse: Boolean = false,
) {
    val active: Boolean get() = mcuReverse || (usbGear ?: mirroredGear) == "R"
}

internal const val VF3_USB_HEADER_BYTES = 3
internal const val VF3_USB_MIN_PAYLOAD = 17
internal const val VF3_USB_MIN_FRAME = VF3_USB_HEADER_BYTES + VF3_USB_MIN_PAYLOAD // 20 bytes
internal const val VF3_USB_BAUD = 19200
internal const val VID_FTDI = 1027       // 0x0403
internal const val VID_PROLIFIC = 1659   // 0x067B
internal const val VID_CH340_IGNORE = 6790 // 0x1A86 (ignored by TMAS launcher)
private const val CUSTOM_FTDI_VID = 4660 // 0x1234
private const val CUSTOM_FTDI_PID = 43981 // 0xABCD


/** Returns true when no USB CAN frame has arrived within [staleMs] of [nowMs]. */
internal fun isUsbCanFrameStale(
    lastFrameAtMs: Long,
    nowMs: Long,
    staleMs: Long = USB_CAN_STALE_TIMEOUT_MS,
): Boolean = lastFrameAtMs > 0L && nowMs - lastFrameAtMs >= staleMs

private val vf3Sync = byteArrayOf(0x2e, 0x03, 0x10)

private fun ByteArray.hasVf3Checksum(): Boolean =
    (VF3_USB_HEADER_BYTES until VF3_USB_MIN_FRAME).sumOf { this[it].toInt() and 0xff } and 0xff == 0xec

/** One bounded candidate. A bad checksum can contain the beginning of the next frame. */
internal class Vf3FrameAssembler {
    private val packet = ByteArray(VF3_USB_MIN_FRAME)
    private var size = 0
    private var lastByteAt = 0L
    var rxBytes = 0L
        private set
    var checksumRejects = 0L
        private set
    var syncRejects = 0L
        private set
    var resets = 0L
        private set
    val hasBufferedBytes get() = size != 0

    fun reset() {
        if (size != 0) resets++
        size = 0
    }

    fun expire(nowMs: Long) {
        if (nowMs - lastByteAt > 250L) reset()
    }

    fun onBytes(data: ByteArray, length: Int, nowMs: Long, onFrame: (ByteArray, Int) -> Unit) {
        expire(nowMs)
        if (length <= 0) return
        val count = minOf(data.size, length)
        rxBytes += count
        lastByteAt = nowMs
        for (i in 0 until count) {
            val byte = data[i]
            if (size < vf3Sync.size && byte != vf3Sync[size]) {
                syncRejects++
                size = 0
                if (byte != vf3Sync[0]) continue
            }
            packet[size++] = byte
            if (size != packet.size) continue
            if (packet.hasVf3Checksum()) {
                onFrame(packet, size)
                size = 0
            } else {
                checksumRejects++
                val start = (1 until size).firstOrNull { offset ->
                    (0 until minOf(size - offset, vf3Sync.size)).all { packet[offset + it] == vf3Sync[it] }
                }
                if (start == null) size = 0
                else {
                    packet.copyInto(packet, endIndex = size, startIndex = start)
                    size -= start
                }
            }
        }
    }
}

internal class Vf3Plausibility {
    private var previous: Vf3CanFrame? = null
    private var stable: Vf3CanFrame? = null
    private var lastAt = 0L
    var rejects = 0L
        private set

    fun reset() {
        previous = null
        stable = null
        lastAt = 0
    }

    fun accept(raw: Vf3CanFrame, now: Long): Vf3CanFrame? {
        val delta = now - lastAt
        val prior = previous?.takeIf { delta in 0..250 }
        val old = stable
        previous = raw
        lastAt = now
        if (old == null && prior == null) return null
        val base = old ?: checkNotNull(prior)
        fun <T> confirmed(value: T, before: T, candidate: T?): T =
            if (value == candidate) value else before
        val speed = raw.speedKmh.takeIf {
            kotlin.math.abs(it - base.speedKmh) <= maxOf(8.0, 0.025 * delta.coerceIn(0, 250)) ||
                (prior != null && kotlin.math.abs(it - prior.speedKmh) <= 3)
        } ?: base.speedKmh
        val accepted = raw.copy(
            speedKmh = speed,
            gear = confirmed(raw.gear, base.gear.takeUnless { old == null }, prior?.gear),
            parkingBrake = confirmed(raw.parkingBrake, base.parkingBrake, prior?.parkingBrake),
            doorMask = confirmed(raw.doorMask, base.doorMask, prior?.doorMask),
            trunkOpen = confirmed(raw.trunkOpen, base.trunkOpen, prior?.trunkOpen),
        )
        if (accepted != raw) rejects++
        stable = accepted
        return accepted
    }
}

/**
 * Pure, zero-allocation decoder for one VF3 USB-Serial CAN frame (`raw[0 until length]`).
 *
 * Matches `RendererActivity.receive()` + `MainFragment` byte offsets in `TMAS_T500_VF3_ODO_v1_5.apk`:
 * strips the 3-byte frame prefix (`raw[0..2]`) and requires `> 16` payload bytes (`length >= 20`).
 */
internal class ReverseCanLogBudget {
    private var previous: Int? = null
    private var remaining = 25

    fun transition(gear: String?, raw: ByteArray, length: Int): String? {
        if (gear != "R") {
            previous = null
            remaining = 25
            return null
        }
        if (length < 20 || raw.size < 20 || remaining == 0) return null
        val next = raw[VF3_USB_HEADER_BYTES + 3].toInt() and 0xff
        if (next == previous) return null
        val from = previous?.toString(16)?.padStart(2, '0') ?: "--"
        previous = next
        remaining--
        val hex = (0 until 20).joinToString(" ") { "%02X".format(raw[it].toInt() and 0xff) }
        return "usb can R b3=$from->${next.toString(16).padStart(2, '0')} raw=$hex"
    }
}

internal fun parseVf3CanFrame(raw: ByteArray, length: Int = raw.size): Vf3CanFrame? {
    if (length != VF3_USB_MIN_FRAME || raw.size < length ||
        vf3Sync.indices.any { raw[it] != vf3Sync[it] } || !raw.hasVf3Checksum()
    ) return null
    val off = VF3_USB_HEADER_BYTES
    val b0 = raw[off + 0].toInt() and 0xFF
    val b1 = raw[off + 1].toInt() and 0xFF
    val b2 = raw[off + 2].toInt() and 0xFF
    val b6 = raw[off + 6].toInt() and 0xFF
    val b8 = raw[off + 8].toInt() and 0xFF
    val b9 = raw[off + 9].toInt() and 0xFF
    val b10 = raw[off + 10].toInt() and 0xFF
    val b11 = raw[off + 11].toInt() and 0xFF
    val b12 = raw[off + 12].toInt() and 0xFF
    val b13 = raw[off + 13].toInt() and 0xFF
    val b14 = raw[off + 14].toInt() and 0xFF
    val b15 = raw[off + 15].toInt() and 0xFF

    val gear = when ((b0 ushr 4) and 0x0F) {
        0 -> "P"
        1 -> "R"
        2 -> "N"
        3 -> "D"
        else -> null
    }
    val rawFan = b8 and 0x0F
    val acOn = (b8 and 0x80) != 0
    val climateFlow = b9.takeIf { it in 1..7 }
    // VF3 CAN encodes fan speed as 1..4 (fresh air) or 8..5 (recirculation: 8=lv1 .. 5=lv4),
    // and 0 / 9 when off. Some VF3 BCM states also report rawFan=5 with ac=false and flow=0
    // when the climate panel is switched completely OFF; treat that as OFF as well.
    val fanLevel = when {
        rawFan == 0 || rawFan == 9 -> null
        rawFan in 1..4 -> rawFan
        rawFan == 5 && !acOn && climateFlow == null -> null
        rawFan in 5..8 -> 9 - rawFan
        else -> null
    }
    val rangeTenths = (b14 shl 8) or b13
    val rangeKm = (rangeTenths / 10).takeIf { it in 0..999 }
    val batteryPercent = b11.takeIf { it in 0..100 }
    val driverUnbuckled = (b10 and 1) != 0
    val passengerUnbuckled = (b10 and 2) != 0 && (b10 and 4) != 0

    // Verified from TMAS_T500_VF3_ODO_v1_5.apk MainFragment.updateCAR(speed, phanhtay, gear)
    // (classes10.dex 0x01638e..0x0163c8) and live VF3 driving capture:
    // byte 6 bit 7 (0x80) is ACTIVE-LOW — 0 = parking brake engaged (red P), 1 = released.
    return Vf3CanFrame(
        speedKmh = b2,
        gear = gear,
        parkingBrake = (b6 and 0x80) == 0,
        doorMask = b6 and 0x0F,
        trunkOpen = (b6 and 0x10) != 0,
        seatbeltWarn = driverUnbuckled || passengerUnbuckled,
        climateFlow = climateFlow,
        fanLevel = fanLevel,
        acOn = acOn,
        ready = (b8 and 0x20) != 0,
        eco = (b8 and 0x10) != 0,
        batteryPercent = batteryPercent,
        rangeKm = rangeKm,
        powerPercent = b15.takeIf { it in 0..100 },
        // Verified against TMAS_T500_VF3_ODO_v1_5.apk (classes10.dex):
        // RendererActivity.receive (0x01beac..0x01bf22) + MainFragment.updateLight (0x0165a2..0x01667c):
        // b1 & 0x01 = left turn signal (viewXnTrai, active-high), b1 & 0x02 = right turn signal
        // (viewXnPhai, active-high), b1 & 0x04 = hazard (blinks both), b12 & 0x04 || b1 & 0x08 = high beam.
        turnLeft = (b1 and 1) != 0,
        turnRight = (b1 and 2) != 0,
        hazard = (b1 and 4) != 0,
        highBeam = (b12 and 4) != 0 || (b1 and 8) != 0,
        lowBeam = (b12 and 1) != 0,
        fogLight = (b12 and 2) != 0,
    )
}

/** Picks the preferred VF3 CAN USB device from [devices]: FTDI (1027) first, then Prolific (1659). */
internal fun selectVf3UsbDevice(devices: Collection<UsbDevice>): UsbDevice? =
    devices.firstOrNull { it.vendorId == VID_FTDI }
        ?: devices.firstOrNull { it.vendorId == VID_PROLIFIC }
        ?: devices.firstOrNull { it.vendorId == CUSTOM_FTDI_VID && it.productId == CUSTOM_FTDI_PID }


/** CommonUsbSerialPort owns its connection from open(), including failed open and close. */
internal inline fun <Port> useVf3UsbPort(
    acquirePort: () -> Port,
    openPort: (Port) -> Unit,
    closePort: (Port) -> Unit,
    closeConnection: () -> Unit,
    usePort: (Port) -> Unit,
) {
    val port = try {
        acquirePort()
    } catch (failure: Throwable) {
        runCatching(closeConnection).exceptionOrNull()?.let(failure::addSuppressed)
        throw failure
    }
    try {
        openPort(port)
        usePort(port)
    } finally {
        try {
            closePort(port)
        } catch (_: Throwable) {
            try { closeConnection() } catch (_: Throwable) {}
        }
    }
}


/**
 * Lifecycle-managed USB-Serial CAN reader for the ZA002 head unit (8–10h/day continuous operation).
 *
 * - Runs on a single daemon I/O thread with a 250 ms blocking read timeout (zero busy-spin).
 * - Deduplicates identical consecutive frames so Compose only recomposes on actual vehicle changes.
 * - Reconnects automatically on USB attach/detach or transient I/O errors with exponential backoff
 *   (3 s → 30 s) and releases both the [UsbSerialPort] and [UsbDeviceConnection] cleanly on [stop].
 */
class Vf3UsbCan(
    context: Context,
    private val probe: (String) -> Unit = {},
) {
    private val appContext = context.applicationContext
    @Volatile private var running = false
    @Volatile private var generation = 0L

    private val _frames = vf3FrameFlow()
    internal val frames = _frames.asSharedFlow()

    private val _frame = MutableStateFlow<Vf3CanFrame?>(null)
    val frame: StateFlow<Vf3CanFrame?> = _frame.asStateFlow()

    private val _status = MutableStateFlow(UsbCanStatus())
    val status: StateFlow<UsbCanStatus> = _status.asStateFlow()

    @Volatile private var worker: Thread? = null
    private var portActive = false
    @Volatile private var permissionRequestedFor: Int? = null
    @Volatile private var lastPermPromptAtMs = 0L
    @Volatile private var firstFrameLogged = false
    @Volatile private var lastRawSignature = 0L
    @Volatile private var deltaLogsRemaining = MAX_DELTA_RAW_LOGS
    @Volatile private var totalFramesReceived = 0L
    @Volatile private var lastFrameAtMs = 0L
    @Volatile private var lastHeartbeatAtMs = 0L
    private var receiverRegistered = false
    private val wakeLockMonitor = Any()

    private val customProber: UsbSerialProber by lazy {
        val table = ProbeTable()
        table.addProduct(CUSTOM_FTDI_VID, CUSTOM_FTDI_PID, FtdiSerialDriver::class.java)
        UsbSerialProber(table)
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = synchronized(this@Vf3UsbCan) {
            if (!running) return@synchronized
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    probe("usb can permission granted=$granted")
                    if (granted) {
                        updateStatus { it.copy(hasPermission = true, lastError = null) }
                        wakeWorker()
                    } else {
                        permissionRequestedFor = null
                        updateStatus { it.copy(hasPermission = false, lastError = "Chưa cấp quyền USB") }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    permissionRequestedFor = null
                    lastPermPromptAtMs = 0L
                    probe("usb can device attached")
                    wakeWorker()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    permissionRequestedFor = null
                    lastPermPromptAtMs = 0L
                    probe("usb can device detached")
                    clearLiveTelemetry()
                    ++generation
                    portActive = false
                    updateStatus { it.copy(connected = false, lastError = "Đã ngắt USB CAN") }
                    wakeWorker()
                }
            }
            Unit
        }
    }

    @Synchronized
    fun start() {
        if (running) return
        running = true
        ++generation
        registerUsbReceiver()
        if (worker == null) {
            worker = Thread(::runWorker, "vf3-usb-can").apply {
                isDaemon = true
                start()
            }
        }
        wakeWorker()
    }

    private fun runWorker() {
        while (true) {
            val session = synchronized(this) { generation }
            try {
                if (running) ioLoop(session)
            } catch (failure: Exception) {
                Log.w(CAR_LOG, "VF3 USB CAN worker failed", failure)
            }
            synchronized(this) {
                if (!running || generation == session) {
                    worker = null
                    return
                }
            }
        }
    }

    /**
     * Wakes the USB worker immediately to re-scan devices / reconnect.
     * When [forcePermissionPrompt] is true (owner tapped the 1-tap button in Settings), clears
     * the permission guard so `UsbManager.requestPermission` fires immediately.
     */
    @Synchronized
    fun requestReconnect(forcePermissionPrompt: Boolean = false) {
        if (!running) {
            start()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (forcePermissionPrompt) {
            permissionRequestedFor = null
            lastPermPromptAtMs = 0L
            probe("usb can manual reconnect requested")
            ++generation
            portActive = false
            clearLiveTelemetry()
            updateStatus { it.copy(connected = false) }
            wakeWorker()
            return
        }
        // On ON_RESUME: if not currently connected, wake worker (and allow a fresh permission
        // prompt if a previous cold-start prompt was missed/shadowed by location dialogs).
        if (!portActive) {
            if (now - lastPermPromptAtMs >= AUTO_PERM_RETRY_COOLDOWN_MS) {
                permissionRequestedFor = null
            }
            wakeWorker()
        }
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        ++generation
        unregisterUsbReceiver()
        clearLiveTelemetry()
        portActive = false
        updateStatus { it.copy(connected = false) }
        wakeWorker()
        worker?.interrupt()
    }

    private fun isCurrent(session: Long): Boolean = running && generation == session

    private inline fun withCurrentSession(session: Long, action: () -> Unit) {
        synchronized(this) {
            if (isCurrent(session)) action()
        }
    }

    private inline fun updateStatus(transform: (UsbCanStatus) -> UsbCanStatus) {
        val prev = _status.value
        val next = transform(prev)
        if (next != prev) _status.value = next
    }

    private fun clearLiveTelemetry() {
        if (_frame.value != null) _frame.value = null
        LiveCanBus.clear()
    }

    private fun registerUsbReceiver() {
        if (receiverRegistered) return
        receiverRegistered = runCatching {
            val filter = IntentFilter().apply {
                addAction(ACTION_USB_PERMISSION)
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            ContextCompat.registerReceiver(appContext, usbReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            true
        }.getOrElse {
            probe("usb can receiver fail ${it.javaClass.simpleName}: ${it.message}")
            false
        }
    }

    private fun unregisterUsbReceiver() {
        if (!receiverRegistered) return
        try {
            appContext.unregisterReceiver(usbReceiver)
        } catch (_: Throwable) {
        }
        receiverRegistered = false
    }

    private fun wakeWorker() {
        synchronized(wakeLockMonitor) {
            @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
            (wakeLockMonitor as java.lang.Object).notifyAll()
        }
    }

    private fun sleepBackoff(session: Long, ms: Long) {
        synchronized(wakeLockMonitor) {
            if (!isCurrent(session)) return
            try {
                @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
                (wakeLockMonitor as java.lang.Object).wait(ms)
            } catch (_: InterruptedException) {
            }
        }
    }

    private fun ioLoop(session: Long) {
        fun reportStatus(transform: (UsbCanStatus) -> UsbCanStatus) =
            withCurrentSession(session) { updateStatus(transform) }

        var backoffMs = RETRY_MIN_MS
        var lastScanSummary: String? = null
        val readBuf = ByteArray(128)
        val assembler = Vf3FrameAssembler()

        while (isCurrent(session)) {
            val usbManager = appContext.getSystemService(UsbManager::class.java)
            if (usbManager == null) {
                probe("usb can no UsbManager")
                reportStatus { it.copy(connected = false, lastError = "Không có UsbManager") }
                return
            }
            val devices = runCatching { usbManager.deviceList.values }.getOrDefault(emptyList())
            val summary = devices.joinToString(",") { "${it.vendorId}:${it.productId}" }.ifEmpty { "none" }
            if (summary != lastScanSummary) {
                lastScanSummary = summary
                probe("usb can devices=$summary")
            }

            val target = selectVf3UsbDevice(devices)
            if (target == null) {
                withCurrentSession(session) { clearLiveTelemetry() }
                reportStatus {
                    it.copy(
                        detectedDevices = summary,
                        targetVidPid = null,
                        hasPermission = false,
                        connected = false,
                        lastError = if (summary == "none") "Chưa thấy USB CAN" else "Không khớp VID FTDI/Prolific",
                    )
                }
                sleepBackoff(session, backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(RETRY_MAX_MS)
                continue
            }

            val vidPid = "${target.vendorId}:${target.productId}"
            val hasPerm = runCatching { usbManager.hasPermission(target) }.getOrDefault(false)
            if (!hasPerm) {
                withCurrentSession(session) { clearLiveTelemetry() }
                reportStatus {
                    it.copy(
                        detectedDevices = summary,
                        targetVidPid = vidPid,
                        hasPermission = false,
                        connected = false,
                        lastError = "Chưa có quyền USB ($vidPid)",
                    )
                }
                withCurrentSession(session) {
                    if (permissionRequestedFor != target.deviceId) {
                        permissionRequestedFor = target.deviceId
                        lastPermPromptAtMs = SystemClock.elapsedRealtime()
                        requestPermission(usbManager, target)
                    }
                }
                sleepBackoff(session, backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(RETRY_MAX_MS)
                continue
            }

            val driver = probeDriver(target)
            if (driver == null) {
                probe("usb can no driver vid=${target.vendorId} pid=${target.productId}")
                reportStatus {
                    it.copy(
                        detectedDevices = summary,
                        targetVidPid = vidPid,
                        hasPermission = true,
                        connected = false,
                        lastError = "Không tìm thấy driver ($vidPid)",
                    )
                }
                sleepBackoff(session, RETRY_MAX_MS)
                continue
            }

            val conn = runCatching { usbManager.openDevice(target) }.getOrNull()
            if (conn == null) {
                probe("usb can openDevice null vid=${target.vendorId} pid=${target.productId}")
                reportStatus {
                    it.copy(
                        detectedDevices = summary,
                        targetVidPid = vidPid,
                        hasPermission = true,
                        connected = false,
                        lastError = "openDevice trả về null ($vidPid)",
                    )
                }
                sleepBackoff(session, backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(RETRY_MAX_MS)
                continue
            }

            try {
                useVf3UsbPort(
                    acquirePort = { driver.ports.first() },
                    openPort = { it.open(conn) },
                    closePort = { port ->
                        if (port.isOpen) {
                            try { port.dtr = false; port.rts = false } catch (_: Throwable) {}
                            port.close()
                        }
                    },
                    closeConnection = conn::close,
                ) { port ->
                    if (!isCurrent(session)) return@useVf3UsbPort
                    port.setParameters(
                        VF3_USB_BAUD,
                        UsbSerialPort.DATABITS_8,
                        UsbSerialPort.STOPBITS_1,
                        UsbSerialPort.PARITY_NONE,
                    )
                    try {
                        port.dtr = true
                        port.rts = true
                    } catch (_: UnsupportedOperationException) {
                    }
                    withCurrentSession(session) { portActive = true }
                    backoffMs = RETRY_MIN_MS
                    assembler.reset()
                    plausibility.reset()
                    lastRawGear = null
                    reportStatus {
                        it.copy(
                            detectedDevices = summary,
                            targetVidPid = vidPid,
                            hasPermission = true,
                            connected = true,
                            lastError = null,
                        )
                    }
                    probe("usb can opened vid=${target.vendorId} pid=${target.productId} baud=$VF3_USB_BAUD")

                    readStream(session, port, readBuf, assembler, vidPid)
                }
            } catch (e: IOException) {
                if (isCurrent(session)) {
                    Log.w(CAR_LOG, "VF3 USB CAN I/O error: ${e.message}")
                    probe("usb can io err ${e.javaClass.simpleName}: ${e.message}")
                    reportStatus { it.copy(connected = false, lastError = "I/O: ${e.message ?: e.javaClass.simpleName}") }
                }
            } catch (e: Throwable) {
                if (isCurrent(session)) {
                    Log.w(CAR_LOG, "VF3 USB CAN error: ${e.message}")
                    probe("usb can err ${e.javaClass.simpleName}: ${e.message}")
                    reportStatus { it.copy(connected = false, lastError = "${e.javaClass.simpleName}: ${e.message}") }
                }
            } finally {
                withCurrentSession(session) {
                    portActive = false
                    clearLiveTelemetry()
                    updateStatus { it.copy(connected = false) }
                }
            }

            if (isCurrent(session)) {
                sleepBackoff(session, backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(RETRY_MAX_MS)
            }
        }
    }

    private fun readStream(
        session: Long,
        port: UsbSerialPort,
        readBuf: ByteArray,
        assembler: Vf3FrameAssembler,
        vidPid: String,
    ) {
        while (isCurrent(session)) {
            val timeoutMs = if (assembler.hasBufferedBytes) FRAME_END_TIMEOUT_MS else READ_TIMEOUT_MS
            val n = port.read(readBuf, timeoutMs)
            withCurrentSession(session) {
                val now = SystemClock.elapsedRealtime()
                if (n <= 0) {
                    assembler.expire(now)
                } else {
                    assembler.onBytes(readBuf, n, now, ::emitDecoded)
                }
                if (LiveCanBus.driving.value != null && isUsbCanFrameStale(lastFrameAtMs, now)) {
                    probe("usb can stale timeout ageMs=${now - lastFrameAtMs} frames=$totalFramesReceived")
                    plausibility.reset()
                    lastRawGear = null
                    clearLiveTelemetry()
                }
                if (now - lastHeartbeatAtMs >= HEARTBEAT_LOG_MS) {
                    lastHeartbeatAtMs = now
                    val age = if (lastFrameAtMs > 0L) now - lastFrameAtMs else -1L
                    probe(
                        "usb can hb vid=$vidPid perm=true conn=true rxBytes=${assembler.rxBytes} " +
                            "frames=$totalFramesReceived ageMs=$age syncRejects=${assembler.syncRejects} " +
                            "checksumRejects=${assembler.checksumRejects} plausibilityRejects=${plausibility.rejects} " +
                            "resets=${assembler.resets}",
                    )
                    updateStatus {
                        it.copy(
                            framesReceived = totalFramesReceived,
                            lastFrameAtMs = lastFrameAtMs,
                        )
                    }
                }
            }
        }
    }

    private val reverseCanLogBudget = ReverseCanLogBudget()

    private val plausibility = Vf3Plausibility()
    private var lastRawGear: String? = null

    private fun emitDecoded(buf: ByteArray, len: Int) {
        val raw = parseVf3CanFrame(buf, len) ?: return
        _frames.tryEmit(raw)
        val now = SystemClock.elapsedRealtime()
        totalFramesReceived++
        lastFrameAtMs = now
        val filtered = plausibility.accept(raw, now)
        LiveCanBus.updateDriving(raw, filtered, now)
        val previousRawGear = lastRawGear
        lastRawGear = raw.gear
        if (raw.gear == "R") LiveCanBus.gear = "R"
        val parsed = filtered ?: return
        LiveCanBus.updateParkedFrame(parsed.gear.takeIf { raw.gear == it }, maxOf(raw.speedKmh, parsed.speedKmh), now)
        LiveCanBus.updateLaneDriving(parsed, now)
        LiveCanBus.speedKmh = parsed.speedKmh
        if (raw.gear != "R" && (LiveCanBus.gear != "R" || previousRawGear == raw.gear)) {
            LiveCanBus.gear = parsed.gear
        }
        reverseCanLogBudget.transition(if (LiveCanBus.reversing) "R" else parsed.gear, buf, len)?.let(probe)
        LiveCanBus.updateNearField(
            buf[VF3_USB_HEADER_BYTES + 4].toInt() and 0xFF,
            buf[VF3_USB_HEADER_BYTES + 5].toInt() and 0xFF,
            if (LiveCanBus.reversing) "R" else parsed.gear,
            maxOf(raw.speedKmh, parsed.speedKmh),
            now,
        )
        LiveCanBus.leftSignal = parsed.turnLeft && !parsed.hazard
        LiveCanBus.rightSignal = parsed.turnRight && !parsed.hazard
        val b6 = buf[VF3_USB_HEADER_BYTES + 6].toInt() and 0xFF
        val b8 = buf[VF3_USB_HEADER_BYTES + 8].toInt() and 0xFF
        val b9 = buf[VF3_USB_HEADER_BYTES + 9].toInt() and 0xFF
        val b15 = buf[VF3_USB_HEADER_BYTES + 15].toInt() and 0xFF
        val sig = (b6.toLong() shl 24) or (b8.toLong() shl 16) or (b9.toLong() shl 8) or b15.toLong()
        if (!firstFrameLogged) {
            firstFrameLogged = true
            lastRawSignature = sig
            lastHeartbeatAtMs = now
            updateStatus {
                it.copy(
                    framesReceived = totalFramesReceived,
                    lastFrameAtMs = now,
                    lastError = null,
                )
            }
            probe(
                "usb can first frame spd=${parsed.speedKmh} gear=${parsed.gear} bat=${parsed.batteryPercent} " +
                    "km=${parsed.rangeKm} fan=${parsed.fanLevel} ac=${parsed.acOn} ready=${parsed.ready} " +
                    "park=${parsed.parkingBrake} door=0x${parsed.doorMask.toString(16)} pwr=${parsed.powerPercent} " +
                    "len=$len raw=${hexBytes(buf, len)}",
            )
        } else if (sig != lastRawSignature && deltaLogsRemaining > 0) {
            lastRawSignature = sig
            deltaLogsRemaining--
            probe(
                "usb can delta b6=0x${b6.toString(16)} b8=0x${b8.toString(16)} b9=$b9 b15=$b15 " +
                    "park=${parsed.parkingBrake} door=0x${parsed.doorMask.toString(16)} fan=${parsed.fanLevel} ac=${parsed.acOn} " +
                    "len=$len raw=${hexBytes(buf, len)}",
            )
        }
        if (_frame.value != parsed) {
            _frame.value = parsed
        }
    }

    private fun hexBytes(buf: ByteArray, len: Int): String {
        val count = len.coerceAtMost(24)
        val sb = StringBuilder(count * 2)
        for (i in 0 until count) {
            val v = buf[i].toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4]).append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    private fun probeDriver(device: UsbDevice): UsbSerialDriver? =
        UsbSerialProber.getDefaultProber().probeDevice(device)
            ?: customProber.probeDevice(device)

    private fun requestPermission(usbManager: UsbManager, device: UsbDevice) {
        runCatching {
            val intent = Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName)
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pending = PendingIntent.getBroadcast(appContext, 0, intent, flags)
            usbManager.requestPermission(device, pending)
            probe("usb can requested permission vid=${device.vendorId} pid=${device.productId}")
        }.onFailure {
            probe("usb can permission request fail ${it.javaClass.simpleName}: ${it.message}")
            updateStatus { s -> s.copy(lastError = "Lỗi xin quyền USB: ${it.message}") }
        }
    }

    private companion object {
        const val ACTION_USB_PERMISSION = "com.magicpro97.za002launcher.USB_CAN_PERMISSION"
        const val READ_TIMEOUT_MS = 250
        const val FRAME_END_TIMEOUT_MS = 25
        const val HEARTBEAT_LOG_MS = 10_000L
        const val AUTO_PERM_RETRY_COOLDOWN_MS = 30_000L
        const val RETRY_MIN_MS = 3_000L
        const val RETRY_MAX_MS = 30_000L
        const val MAX_DELTA_RAW_LOGS = 40
        const val HEX_CHARS = "0123456789ABCDEF"
    }
}
