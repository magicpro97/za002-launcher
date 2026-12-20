# Item 50 • ZA002 Resource & Stability Manager

Audit f3571ae, Android 10 / 4 GiB / 1600×720, ordinary app UID.

* Za002App already evicts expendable caches on trim including UI hidden. Keep eviction and distinguish hiding from real memory pressure. Sample own PSS and ActivityManager off main. Feed the stronger of RAM and AndroidThermalMonitor into existing ThermalAdasPolicy with 60 s staged recovery.
* ScreenCaptureService already gates Camera2 and projection inference, resets stale detections and paces overlay invalidation. Preserve reverse, calibrated turn preview, GL freshness watchdog, camera retries and persisted START_STICKY checks. Reduce optional camera processing and overlay work only.
* Add one outstanding main heartbeat, log stalls and reconcile visible activity, missing demanded service and detached projection overlay on responsive main. Keep Android HOME/crash dispatch, crash logger and BootHomeGuard ACC/camera protections. No launch over other apps, process kills, governor changes or automatic reboot. Permanent hangs require OS intervention.
* Reuse StorageQuota and HousekeepingWorker (logs 64 MiB, address cache 8 MiB, owned recordings 1 GiB, screenshots 256 MiB). DVR layout describes camera routing. Never modify external recorder data.
* Test policy boundaries, recovery and existing quotas/boot/thermal. Build both variants. Exercise API 29 emulator trim, short soak and reboot where available. MemoryLeakInstrumentationTest and LeakCanaryStrictModeTest cover teardown separately.

## Verification on 2026-12-20

Gradle :app:assembleDebug :app:testDebugUnitTest :app:assembleRelease --max-workers=4 --continue succeeded in 2m 58s. All 449 tests passed including 3 resource, 4 thermal policy, 9 BootHomeGuard controller and 5 storage quota cases. APK names include base revision f3571ae because verification preceded commit.

Android 10 read-only AVD za002_boot49, emulator-5584, 1600×720, MemTotal 2040260 KiB, default HOME. Debug APK, idle HOME only. Observed app log UTC times below.

* 09:36:30 PSS 68546 KiB NORMAL. adb shell am send-trim-memory com.magicpro97.za002launcher RUNNING_CRITICAL produced trim-15 visible=true at 09:36:36.
* 09:37:00 PSS 111686 KiB SUSPENDED, 09:37:30 PSS 110022 KiB SUSPENDED.
* Temporarily suspended the debug main thread via JDB. At 09:37:39 main stalled lagMs=6005. After debugger resume at 09:37:45 responsive lagMs=12206 and home repair stalled=true missingService=false detached=false.
* 09:38:00 PSS 105522 KiB REDUCED.

Limits include no physical 4 GiB ZA002, CAN, loaded detector or live overlay failure test. No extended driving soak or instrumentation leak suite. Soft PSS thresholds of 320/512 MiB require on-device validation. Permanent ANR and process crash recovery depend on Android, default HOME and eligible sticky restart. Projection consent is never replayed by the watchdog. No root required.

### Soak and reboot

09:38:30 and 09:39:00 remained REDUCED. At 09:39:30 the three-minute idle sample reached NORMAL, PSS 104561 KiB, HOME resumed. Host adb reboot on this isolated emulator changed boot ID d0774d11 to 68e6b039. sys.boot_completed=1, MainActivity resumed, 09:39:57 PSS 72139 KiB NORMAL, 09:40:00 focus-home, 09:40:05 BOOT_COMPLETED boot_count=5 guard armed windowMs=75000 fallbackMs=4000. This tests default HOME startup, not an OEM camera sweep.
