package com.magicpro97.za002launcher.activitycenter

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanSettings
import com.magicpro97.za002launcher.data.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
class TpmsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun preflightAvailabilityCoversApi29AndApi31States() {
        assertEquals(
            TpmsAvailability.UNSUPPORTED,
            evaluateTpmsAvailability(
                hasBleFeature = false, hasAdapter = true, hasScanPermission = true,
                sdkInt = 29, isLocationEnabled = true, isBluetoothEnabled = true,
                isBluetoothEnabling = false, hasLeScanner = true,
            ),
        )
        assertEquals(
            TpmsAvailability.NO_PERMISSION,
            evaluateTpmsAvailability(
                hasBleFeature = true, hasAdapter = true, hasScanPermission = false,
                sdkInt = 29, isLocationEnabled = false, isBluetoothEnabled = false,
                isBluetoothEnabling = false, hasLeScanner = false,
            ),
        )
        // Android 10 (API 29): Location OFF blocks BLE scan
        assertEquals(
            TpmsAvailability.LOCATION_OFF,
            evaluateTpmsAvailability(
                hasBleFeature = true, hasAdapter = true, hasScanPermission = true,
                sdkInt = 29, isLocationEnabled = false, isBluetoothEnabled = true,
                isBluetoothEnabling = false, hasLeScanner = true,
            ),
        )
        // Android 12+ (API 31): BLUETOOTH_SCAN(neverForLocation) does not require Location Service
        assertEquals(
            TpmsAvailability.READY,
            evaluateTpmsAvailability(
                hasBleFeature = true, hasAdapter = true, hasScanPermission = true,
                sdkInt = 31, isLocationEnabled = false, isBluetoothEnabled = true,
                isBluetoothEnabling = false, hasLeScanner = true,
            ),
        )
        assertEquals(
            TpmsAvailability.BLUETOOTH_OFF,
            evaluateTpmsAvailability(
                hasBleFeature = true, hasAdapter = true, hasScanPermission = true,
                sdkInt = 29, isLocationEnabled = true, isBluetoothEnabled = false,
                isBluetoothEnabling = false, hasLeScanner = false,
            ),
        )
        assertEquals(
            TpmsAvailability.BLUETOOTH_ENABLING,
            evaluateTpmsAvailability(
                hasBleFeature = true, hasAdapter = true, hasScanPermission = true,
                sdkInt = 29, isLocationEnabled = true, isBluetoothEnabled = false,
                isBluetoothEnabling = true, hasLeScanner = false,
            ),
        )
        assertEquals(
            TpmsAvailability.SCANNER_UNAVAILABLE,
            evaluateTpmsAvailability(
                hasBleFeature = true, hasAdapter = true, hasScanPermission = true,
                sdkInt = 29, isLocationEnabled = true, isBluetoothEnabled = true,
                isBluetoothEnabling = false, hasLeScanner = false,
            ),
        )
        assertEquals(
            TpmsAvailability.READY,
            evaluateTpmsAvailability(
                hasBleFeature = true, hasAdapter = true, hasScanPermission = true,
                sdkInt = 29, isLocationEnabled = true, isBluetoothEnabled = true,
                isBluetoothEnabling = false, hasLeScanner = true,
            ),
        )
    }

    @Test
    fun filterPlanUsesUnfilteredForDiscoveryAndMacOrUuidsForBackground() {
        // Discovery always uses Unfiltered (filters = null), even if MACs are bound
        assertEquals(
            TpmsFilterPlan.Unfiltered,
            resolveTpmsFilterPlan(
                isDiscovery = true,
                boundCount = 2,
                boundMacAddresses = listOf("80:EA:CA:11:22:33", "80:EA:CA:44:55:66"),
            ),
        )
        // Background with all bound MACs known -> BoundMacs
        assertEquals(
            TpmsFilterPlan.BoundMacs(listOf("80:EA:CA:11:22:33", "80:EA:CA:44:55:66")),
            resolveTpmsFilterPlan(
                isDiscovery = false,
                boundCount = 2,
                boundMacAddresses = listOf("80:ea:ca:11:22:33", "80:EA:CA:44:55:66"),
            ),
        )
        // Background with only partial MACs known -> FBB0/FBC0 ServiceUuids only (no empty MSD)
        assertEquals(
            TpmsFilterPlan.ServiceUuids(listOf(TPMS_SERVICE_UUID_FBB0, TPMS_SERVICE_UUID_FBC0)),
            resolveTpmsFilterPlan(
                isDiscovery = false,
                boundCount = 2,
                boundMacAddresses = listOf("80:EA:CA:11:22:33"),
            ),
        )
        // Background with invalid MAC -> ServiceUuids fallback
        assertEquals(
            TpmsFilterPlan.ServiceUuids(listOf(TPMS_SERVICE_UUID_FBB0, TPMS_SERVICE_UUID_FBC0)),
            resolveTpmsFilterPlan(
                isDiscovery = false,
                boundCount = 1,
                boundMacAddresses = listOf("NOT_A_MAC"),
            ),
        )
    }

    @Test
    fun formatsReadOnlyUsbDevicesMetadataForLog() {
        assertEquals("none", formatUsbDevicesForLog(emptyList()))
        val formatted = formatUsbDevicesForLog(
            listOf(
                UsbDeviceMeta(0x0403, 0x6001, 0, "FT232R USB UART", "FTDI"),
                UsbDeviceMeta(0x1A86, 0x7523, 255, null, null),
            ),
        )
        assertEquals("0403:6001 FT232R_USB_UART, 1A86:7523 cls=255", formatted)
    }

    @Test
    fun enableBluetoothOnApi29TransitionsToEnablingThenAutoStartsDiscoveryScan() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val logDir = tempFolder.newFolder("logs-bt-on")
        val hw = FakeTpmsHardwareBridge(
            sdkInt = 29,
            bluetoothEnabled = false,
            leScannerAvailable = false,
            usbDevices = listOf(UsbDeviceMeta(0x0403, 0x6001, 0, "FT232R", "FTDI")),
        )
        var fakeElapsed = 1_000L
        val repo = DefaultTpmsRepository(
            hardware = hw,
            persistence = InMemoryTpmsPersistence(),
            appLog = AppLog(logDir),
            ioDispatcher = dispatcher,
            clockMs = { 10_000L },
            elapsedMs = { fakeElapsed },
            gearProvider = { "P" },
        )
        try {
            runCurrent()
            assertEquals(TpmsAvailability.BLUETOOTH_OFF, repo.state.value.availability)

            assertTrue(repo.enableBluetoothAndScan())
            runCurrent()
            assertEquals(TpmsAvailability.BLUETOOTH_ENABLING, repo.state.value.availability)
            assertEquals(1, hw.activeOneShotReceivers)

            // Simulate Android 10 turning Bluetooth ON
            hw.bluetoothEnabled = true
            hw.leScannerAvailable = true
            hw.emitOneShotBluetoothState(BluetoothAdapter.STATE_ON)
            runCurrent()

            assertEquals(0, hw.activeOneShotReceivers)
            assertEquals(TpmsAvailability.READY, repo.state.value.availability)
            assertTrue(repo.state.value.scanning)
            assertEquals(TPMS_DISCOVERY_SCAN_SECONDS, repo.state.value.scanRemainingSec)
            assertEquals(1, hw.scanStarts.size)
            assertEquals(ScanSettings.SCAN_MODE_LOW_LATENCY, hw.scanStarts.last().scanMode)
            assertEquals(TpmsFilterPlan.Unfiltered, hw.scanStarts.last().filterPlan)

            val logText = readAllLogs(logDir)
            assertTrue(logText.contains("tpms bt auto-enable requested=true"))
            assertTrue(logText.contains("tpms usb devices=[0403:6001 FT232R]"))
            assertTrue(logText.contains("tpms scan start mode=discovery filters=none scanMode=LOW_LATENCY"))
        } finally {
            repo.close()
        }
    }

    @Test
    fun enableBluetoothTimeoutAndApi31FallbackEmitSystemDialogAction() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val logDir = tempFolder.newFolder("logs-bt-timeout")
        val hw = FakeTpmsHardwareBridge(sdkInt = 29, bluetoothEnabled = false, leScannerAvailable = false)
        val repo = DefaultTpmsRepository(
            hardware = hw,
            persistence = InMemoryTpmsPersistence(),
            appLog = AppLog(logDir),
            ioDispatcher = dispatcher,
            elapsedMs = { 0L },
        )
        try {
            val actions = mutableListOf<TpmsSystemAction>()
            val collector = launch(dispatcher) { repo.systemActions.collect { actions.add(it) } }
            runCurrent()

            assertTrue(repo.enableBluetoothAndScan())
            runCurrent()
            assertEquals(TpmsAvailability.BLUETOOTH_ENABLING, repo.state.value.availability)
            assertEquals(1, hw.activeOneShotReceivers)

            // Timeout after 6 seconds without STATE_ON
            advanceTimeBy(TPMS_BT_ENABLE_TIMEOUT_MS + 100L)
            runCurrent()
            assertEquals(0, hw.activeOneShotReceivers)
            assertEquals(TpmsAvailability.BLUETOOTH_OFF, repo.state.value.availability)
            assertEquals(listOf(TpmsSystemAction.REQUEST_ENABLE_BLUETOOTH), actions)

            // API 31+ skips background adapter.enable() and emits fallback immediately
            hw.sdkInt = 31
            assertFalse(repo.enableBluetoothAndScan())
            runCurrent()
            assertEquals(2, actions.size)
            collector.cancel()
        } finally {
            repo.close()
        }
    }

    @Test
    fun romForcingBluetoothOffDuringScanLogsAndExitsCleanly() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val logDir = tempFolder.newFolder("logs-bt-kill")
        val hw = FakeTpmsHardwareBridge(sdkInt = 29, bluetoothEnabled = true, leScannerAvailable = true)
        val repo = DefaultTpmsRepository(
            hardware = hw,
            persistence = InMemoryTpmsPersistence(),
            appLog = AppLog(logDir),
            ioDispatcher = dispatcher,
            elapsedMs = { 5_000L },
        )
        try {
            runCurrent()
            assertTrue(repo.startBoundedScan())
            runCurrent()
            assertTrue(repo.state.value.scanning)

            // Simulate com.hcn.bluetoothservice turning BT off mid-scan
            hw.bluetoothEnabled = false
            hw.leScannerAvailable = false
            hw.emitSystemBluetoothState(BluetoothAdapter.STATE_OFF)
            runCurrent()

            assertFalse(repo.state.value.scanning)
            assertEquals(TpmsAvailability.BLUETOOTH_OFF, repo.state.value.availability)
            assertNotNull(repo.state.value.lastScanError)
            val logText = readAllLogs(logDir)
            assertTrue(logText.contains("tpms bt state=OFF during_scan=true"))
        } finally {
            repo.close()
        }
    }

    @Test
    fun onScanFailedRecordsErrorNameAndStopsScanning() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val logDir = tempFolder.newFolder("logs-scan-fail")
        val hw = FakeTpmsHardwareBridge(sdkInt = 29, bluetoothEnabled = true, leScannerAvailable = true)
        val repo = DefaultTpmsRepository(
            hardware = hw,
            persistence = InMemoryTpmsPersistence(),
            appLog = AppLog(logDir),
            ioDispatcher = dispatcher,
            elapsedMs = { 1_000L },
        )
        try {
            runCurrent()
            assertTrue(repo.startBoundedScan())
            runCurrent()
            assertTrue(repo.state.value.scanning)

            hw.lastListener!!.onScanFailed(5) // SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES
            runCurrent()

            assertFalse(repo.state.value.scanning)
            assertEquals("SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES (5)", repo.state.value.lastScanError)
            val logText = readAllLogs(logDir)
            assertTrue(logText.contains("tpms scan failed errorCode=5 name=SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES"))
        } finally {
            repo.close()
        }
    }

    @Test
    fun discoveryCountsRawDevicesAndCompletesOneContinuousThirtySecondScan() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val logDir = tempFolder.newFolder("logs-discovery")
        val hw = FakeTpmsHardwareBridge(sdkInt = 29, bluetoothEnabled = true, leScannerAvailable = true)
        var nowElapsed = 10_000L
        val repo = DefaultTpmsRepository(
            hardware = hw,
            persistence = InMemoryTpmsPersistence(),
            appLog = AppLog(logDir),
            ioDispatcher = dispatcher,
            clockMs = { 20_000L },
            elapsedMs = { nowElapsed },
        )
        try {
            runCurrent()
            assertTrue(repo.startBoundedScan())
            runCurrent()
            assertEquals(1, hw.scanStarts.size)

            // Emit 35 distinct non-TPMS MACs (with duplicates on MAC 0) -> rawBleDeviceCount == 35, raw log capped at 30
            for (i in 0 until 35) {
                val mac = String.format(Locale.US, "AA:BB:CC:00:00:%02X", i)
                hw.lastListener!!.onAdvertisement(
                    RawBleAdvertisement(
                        macAddress = mac,
                        rssi = -70,
                        deviceName = "Phone $i",
                        serviceUuids = emptyList(),
                        manufacturerData = listOf(0x004C to byteArrayOf(0x02, 0x15, 0x01, 0x02)),
                        serviceData = emptyList(),
                        rawBytes = null,
                    ),
                )
            }
            // Duplicate packet for MAC 0 should not inflate rawBleDeviceCount
            hw.lastListener!!.onAdvertisement(
                RawBleAdvertisement(
                    macAddress = "AA:BB:CC:00:00:00",
                    rssi = -65,
                    deviceName = "Phone 0",
                    serviceUuids = emptyList(),
                    manufacturerData = listOf(0x004C to byteArrayOf(0x02, 0x15)),
                    serviceData = emptyList(),
                    rawBytes = null,
                ),
            )
            runCurrent()
            assertEquals(35, repo.state.value.rawBleDeviceCount)
            assertTrue(repo.state.value.discovered.isEmpty())

            nowElapsed = 39_999L
            advanceTimeBy(29_999L)
            runCurrent()
            assertTrue(repo.state.value.scanning)
            nowElapsed = 40_000L
            advanceTimeBy(1_001L)
            runCurrent()

            assertFalse(repo.state.value.scanning)
            assertEquals(1, hw.scanStarts.size)
            assertTrue(repo.state.value.lastScanCompletedEmpty)
            assertEquals(35, repo.state.value.rawBleDeviceCount)
            assertNull(repo.state.value.lastScanError)

            val lines = readAllLogs(logDir).lines()
            val rawLines = lines.filter { it.contains("tpms raw mac=") }
            assertTrue(rawLines.isEmpty())
            assertTrue(lines.any { it.contains("tpms scan summary durSec=30 rawDevices=35 rawPackets=36 tpmsSensors=0") })
        } finally {
            repo.close()
        }
    }

    @Test
    fun discoveryDecodesTpmsSensorAndBackgroundDutyCycleUsesBoundMacFilter() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val logDir = tempFolder.newFolder("logs-duty")
        val hw = FakeTpmsHardwareBridge(sdkInt = 29, bluetoothEnabled = true, leScannerAvailable = true)
        val repo = DefaultTpmsRepository(
            hardware = hw,
            persistence = InMemoryTpmsPersistence(),
            appLog = AppLog(logDir),
            ioDispatcher = dispatcher,
            clockMs = { 50_000L },
            elapsedMs = { 10_000L },
            gearProvider = { "D" },
        )
        try {
            runCurrent()
            assertTrue(repo.startBoundedScan())
            runCurrent()

            // Feed valid TPMSII 0x0100 packet
            val pa = 235_000
            val temp = 3100
            val payload = byteArrayOf(
                0x80.toByte(), 0xEA.toByte(), 0xCA.toByte(),
                0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte(),
                (pa and 0xFF).toByte(), ((pa ushr 8) and 0xFF).toByte(),
                ((pa ushr 16) and 0xFF).toByte(), ((pa ushr 24) and 0xFF).toByte(),
                (temp and 0xFF).toByte(), ((temp ushr 8) and 0xFF).toByte(),
                0x00, 0x00, 90, 0,
            )
            hw.lastListener!!.onAdvertisement(
                RawBleAdvertisement(
                    macAddress = "80:EA:CA:A1:B2:C3",
                    rssi = -52,
                    deviceName = "TPMS_FL",
                    serviceUuids = listOf(TPMS_SERVICE_UUID_FBB0),
                    manufacturerData = listOf(TPMS_COMPANY_TPMSII to payload),
                    serviceData = emptyList(),
                    rawBytes = null,
                ),
            )
            runCurrent()
            assertEquals(1, repo.state.value.discovered.size)
            assertEquals("A1B2C3", repo.state.value.discovered.first().sensorId)

            repo.stopScan()
            assertTrue(repo.bindSensor(WheelPosition.FL, "A1B2C3"))
            repo.setMonitoringEnabled(true)
            runCurrent()

            // Background duty-cycle should start LOW_POWER with BoundMacs("80:EA:CA:A1:B2:C3")
            val bgStart = hw.scanStarts.last()
            assertEquals(ScanSettings.SCAN_MODE_LOW_POWER, bgStart.scanMode)
            val background = bgStart.filterPlan as TpmsFilterPlan.VerifiedProtocols
            assertEquals("80EACAA1B2C3", background.bindings.single().nativeFullId)

            assertEquals("80EACAA1B2C3", repo.state.value.discovered.single().nativeFullId)
        } finally {
            repo.close()
        }
    }

    @Test
    fun closeFencesLatePersistenceAndPreservesConfirmedWrites() = runTest {
        val hardware = FakeTpmsHardwareBridge()
        val saved = InMemoryTpmsPersistence()
        val allowLoad = CompletableDeferred<Unit>()
        val persistence = object : TpmsPersistence by saved {
            override suspend fun load(): PersistedTpmsData = withContext(NonCancellable) {
                allowLoad.await()
                PersistedTpmsData(monitoringEnabled = true, bindings = mapOf(WheelPosition.FL to "ABC123"))
            }
        }
        val repository = DefaultTpmsRepository(
            hardware, persistence, AppLog(tempFolder.newFolder()), StandardTestDispatcher(testScheduler),
        )
        runCurrent()
        repository.setUnit(TpmsPressureUnit.PSI)
        repository.close()
        repository.close()
        allowLoad.complete(Unit)
        runCurrent()
        assertFalse(repository.startBoundedScan())
        assertTrue(hardware.scanStarts.isEmpty())
        assertEquals(0, hardware.systemRegistrations)
        assertEquals(TpmsPressureUnit.PSI, saved.data.unit)
    }

    @Test
    fun closeWaitsForInFlightScanAndDiscardsOldCallbacks() = runTest {
        val hardware = FakeTpmsHardwareBridge()
        val starting = CountDownLatch(1)
        val resume = CountDownLatch(1)
        hardware.beforeScan = {
            starting.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
        }
        val repository = DefaultTpmsRepository(
            hardware, InMemoryTpmsPersistence(), AppLog(tempFolder.newFolder()), StandardTestDispatcher(testScheduler),
        )
        runCurrent()
        val starter = thread { repository.startBoundedScan() }
        var closer: Thread? = null
        try {
            assertTrue(starting.await(5, TimeUnit.SECONDS))
            closer = thread { repository.close() }
        } finally {
            resume.countDown()
            starter.join(5_000)
            closer?.join(5_000)
            repository.close()
        }
        assertFalse(starter.isAlive)
        assertFalse(closer?.isAlive ?: true)
        assertEquals(1, hardware.scanStops)
        assertEquals(0, hardware.systemRegistrations)
        val stopped = repository.state.value
        hardware.lastListener!!.onScanFailed(2)
        assertEquals(stopped, repository.state.value)
    }

    @Test
    fun closeUnregistersPendingOneShotExactlyOnce() = runTest {
        val hardware = FakeTpmsHardwareBridge(bluetoothEnabled = false)
        val repository = DefaultTpmsRepository(
            hardware, InMemoryTpmsPersistence(), AppLog(tempFolder.newFolder()), StandardTestDispatcher(testScheduler),
        )
        repository.enableBluetoothAndScan()
        runCurrent()
        assertEquals(1, hardware.activeOneShotReceivers)
        repository.close()
        runCurrent()
        assertEquals(0, hardware.activeOneShotReceivers)
        assertEquals(1, hardware.oneShotUnregistrations)
        assertTrue(hardware.scanStarts.isEmpty())
    }

    private fun readAllLogs(dir: File): String =
        dir.listFiles()?.joinToString("\n") { it.readText() }.orEmpty()

    private data class RecordedScanStart(
        val scanMode: Int,
        val filterPlan: TpmsFilterPlan,
    )

    @Test
    fun bluetoothInterruptionReportsElapsedAndRejectsLateCallbacks() = runTest {
        for (seconds in listOf(0L, 20L, 30L)) {
            for (state in listOf(BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF)) {
                var elapsed = 1_000L
                val hardware = FakeTpmsHardwareBridge(sdkInt = 29)
                val repo = DefaultTpmsRepository(
                    hardware, InMemoryTpmsPersistence(), AppLog(tempFolder.newFolder()),
                    StandardTestDispatcher(testScheduler), elapsedMs = { elapsed },
                )
                try {
                    runCurrent()
                    repo.setMonitoringEnabled(true)
                    assertTrue(repo.startBoundedScan())
                    val stoppedListener = checkNotNull(hardware.lastListener)
                    elapsed += seconds * 1_000L
                    hardware.bluetoothEnabled = false
                    hardware.emitSystemBluetoothState(state)
                    stoppedListener.onAdvertisement(RawBleAdvertisement(
                        "00:00:00:00:00:01", -40, null, emptyList(), emptyList(), emptyList(), null,
                    ))
                    assertFalse(repo.state.value.scanning)
                    assertTrue(repo.state.value.monitoringEnabled)
                    assertEquals(0, repo.state.value.rawBleDeviceCount)
                    assertEquals("Quét bị ngắt (BT đã tắt sau $seconds giây)", repo.state.value.lastScanError)
                    assertFalse(repo.state.value.lastScanCompletedEmpty)
                    assertFalse(repo.state.value.scanCompleted)
                    assertEquals(1, hardware.scanStops)
                } finally {
                    repo.close()
                }
            }
        }
    }

    @Test
    fun debugOverrideReplacesStateOnlyWhileSetOnTheInjectedInstance() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val debugOverride = TpmsDebugOverride()
        val repo = DefaultTpmsRepository(
            hardware = FakeTpmsHardwareBridge(bluetoothEnabled = false),
            persistence = InMemoryTpmsPersistence(),
            appLog = AppLog(tempFolder.newFolder("logs-debug-override")),
            ioDispatcher = dispatcher,
            debugOverride = debugOverride,
        )
        try {
            runCurrent()
            assertEquals(TpmsAvailability.BLUETOOTH_OFF, repo.state.value.availability)
            val seeded = TpmsUiState(availability = TpmsAvailability.READY, rawBleDeviceCount = 6)
            debugOverride.state = seeded
            assertNull("state is per instance", TpmsDebugOverride().state)
            repo.setUnit(TpmsPressureUnit.PSI)
            assertEquals(seeded, repo.state.value)
            debugOverride.state = null
            repo.setUnit(TpmsPressureUnit.BAR)
            assertEquals(TpmsAvailability.BLUETOOTH_OFF, repo.state.value.availability)
            assertEquals(TpmsPressureUnit.BAR, repo.state.value.unit)
        } finally {
            repo.close()
        }
    }

    private class FakeTpmsHardwareBridge(
        override var sdkInt: Int = 29,
        var bleFeature: Boolean = true,
        var adapterPresent: Boolean = true,
        var scanPermission: Boolean = true,
        var fineLocationPermission: Boolean = true,
        var locationEnabled: Boolean = true,
        var bluetoothEnabled: Boolean = true,
        var leScannerAvailable: Boolean = true,
        var backgroundEnableReturnValue: Boolean = true,
        var startScanResult: TpmsScanStartResult = TpmsScanStartResult.Started,
        var usbDevices: List<UsbDeviceMeta> = emptyList(),
    ) : TpmsHardwareBridge {

        val scanStarts = mutableListOf<RecordedScanStart>()
        var lastListener: TpmsScanListener? = null
        var activeOneShotReceivers = 0
        var oneShotUnregistrations = 0
        var systemRegistrations = 0
        var beforeScan: () -> Unit = {}
        var scanStops = 0
        private var scanActive = false
        private var oneShotCallback: ((Int) -> Unit)? = null
        private var systemBtCallback: ((Int) -> Unit)? = null

        override fun hasBleFeature(): Boolean = bleFeature
        override fun hasAdapter(): Boolean = adapterPresent
        override fun hasScanPermission(): Boolean = scanPermission
        override fun hasFineLocationPermission(): Boolean = fineLocationPermission
        override fun isLocationEnabled(): Boolean = locationEnabled
        override fun isBluetoothEnabled(): Boolean = bluetoothEnabled
        override fun hasLeScanner(): Boolean = leScannerAvailable
        override fun requestBackgroundBluetoothEnable(): Boolean = backgroundEnableReturnValue

        override fun registerOneShotBluetoothStateListener(onStateChanged: (Int) -> Unit): () -> Unit {
            activeOneShotReceivers++
            oneShotCallback = onStateChanged
            var unregistered = false
            return {
                oneShotUnregistrations++
                if (!unregistered) {
                    unregistered = true
                    activeOneShotReceivers--
                    if (oneShotCallback === onStateChanged) oneShotCallback = null
                }
            }
        }

        fun emitOneShotBluetoothState(state: Int) {
            oneShotCallback?.invoke(state)
        }

        fun emitSystemBluetoothState(state: Int) {
            systemBtCallback?.invoke(state)
        }

        override fun registerSystemStateListeners(
            onBluetoothStateChanged: (Int) -> Unit,
            onLocationProvidersChanged: () -> Unit,
            onScreenOff: () -> Unit,
            onScreenOn: () -> Unit,
        ): Boolean {
            systemRegistrations++
            systemBtCallback = onBluetoothStateChanged
            return true
        }

        override fun unregisterSystemStateListeners() {
            systemRegistrations--
            systemBtCallback = null
        }

        override fun startBleScan(
            scanMode: Int,
            filterPlan: TpmsFilterPlan,
            listener: TpmsScanListener,
        ): TpmsScanStartResult {
            beforeScan()
            scanActive = startScanResult == TpmsScanStartResult.Started
            scanStarts.add(RecordedScanStart(scanMode, filterPlan))
            lastListener = listener
            return startScanResult
        }

        override fun stopBleScan() {
            if (scanActive) scanStops++
            scanActive = false
        }

        override fun readUsbDevicesMetadata(): List<UsbDeviceMeta> = usbDevices
    }

    private class InMemoryTpmsPersistence : TpmsPersistence {
        var data = PersistedTpmsData()
        override suspend fun load(): PersistedTpmsData = data
        override suspend fun saveMonitoringEnabled(enabled: Boolean) {
            data = data.copy(monitoringEnabled = enabled)
        }
        override suspend fun saveUnit(unit: TpmsPressureUnit) {
            data = data.copy(unit = unit)
        }
        override suspend fun saveCache(encodedJson: String) {
            data = data.copy(cachedReadings = encodedJson.decodeTpmsCache())
        }
        override suspend fun saveBindingsAndCache(bindings: Map<WheelPosition, String?>, encodedJson: String) {
            data = data.copy(bindings = bindings, cachedReadings = encodedJson.decodeTpmsCache())
        }
    }
}
