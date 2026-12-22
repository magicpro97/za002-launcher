# Vòng 1 · item 18 · v198

Mốc 1509416. Đường dẫn tính từ `app/src/main/java/com/magicpro97/za002launcher/`, test từ package tương ứng trong `src/test`. Dòng theo v198 trừ khi ghi rõ. P1 có đường chặn main cụ thể, P2 cần đo hoặc kiểm thêm, P3 theo dõi. Chưa đo thời gian khung hình trên xe.

## Đã sửa

**P1 · Main chờ đĩa qua khóa RAM.** Ở cha, Address.kt:205–207 có `@Synchronized` trên `fun put(key: String, address: String)`. Khóa kéo dài qua `file.readText()` (213), dọn quota và `Files.move` (222). GPS gọi trên `Looper.getMainLooper()` (503), tới `val memHit = cache.getMemory(cacheKey(ANDROID_GEOCODER, cell))` (646), cần cùng khóa (187). Dù ghi trên IO, GPS có thể đứng chờ. Nay Address.kt:209 chỉ khóa `synchronized(this) { memory[key] = Cached(address, System.currentTimeMillis()) }` bên trong khóa quota để giữ thứ tự ghi. AddressTest.kt:17 kiểm tra khóa ngay ở mkdirs và đọc lại từ RAM, đĩa. Không đổi UI, DI hay luồng camera.

## Luồng dữ liệu và vòng đời

| Mức | Bằng chứng | Ảnh hưởng |
|---|---|---|
| P3 | Vf3UsbCan.kt:815 `assembler.onBytes(readBuf, n, now, ::emitDecoded)`, :104 `val driving = _driving.asStateFlow()`, CarSignals.kt:159 `val gear: StateFlow<String?> = _gear.asStateFlow()` | Callback giải mã nhiều khung liên tiếp. Giữ Flow cho trạng thái, suspend một lần sẽ bỏ các cập nhật sau. |
| P3 | Address.kt:496 `val l = LocationListenerCompat { location -> onFix(location) }`, CarSignals.kt:638 `internal fun Context.gpsSpeed(): Flow<Int> = callbackFlow {`, :664 `awaitClose { manager.removeUpdates(listener) }` | Địa chỉ phải tự quản lý listener, dễ quên tháo khi đổi vòng đời. GPS tốc độ đã có cleanup. |
| P3 | detect/ScreenCaptureService.kt:840 `object : CameraDevice.StateCallback() {`, MediaSession.kt:261 `controller.registerCallback(callback, workerHandler)`, :253 `controller.unregisterCallback(callback)` | Camera và media phát nhiều sự kiện. Đổi sang suspend đơn lẻ dễ mất sự kiện đóng hoặc đổi bài. Giữ callback SDK. |
| P2 | MainActivity.kt:917–918 `if (Settings.Global.getString(contentResolver, POLICY_CONTROL) != policy) {` / `Settings.Global.putString(contentResolver, POLICY_CONTROL, policy)` | IPC đồng bộ khi áp dụng lại thanh hệ thống có thể trễ lúc lấy focus. Đo trên xe trước khi đổi thứ tự. |
| P3 | Http.kt:138 `): HttpReply = runBlocking { call(url, body = body, headers = headers, timeoutMs = timeoutMs) }` | Không thấy caller callBlocking trong main. Tránh gọi từ UI. Không thấy Thread.sleep, GlobalScope hoặc I/O file trực tiếp khác đã xác nhận trên main trong composable, activity, receiver. |
| P2 | ResourceManager.kt:57 `CoroutineScope(Dispatchers.IO).launch {`, :62 `while (true) {` | Vòng giám sát sống theo process, không giữ Job. Gọi start lần hai có thể nhân đôi công việc. Chưa xác nhận IO trên Dispatchers.Main. |
| P3 | AirScan.kt:87 `internal object AirScan {`, :90 `private var appContext: Context? = null`, :92 `private val hits = ConcurrentHashMap<String, Int>()` | State dùng chung giữa phiên, khó cô lập test. Đã dùng applicationContext và xóa ở dòng 202. Không kết luận rò Activity. |
| P3 | di/AppModule.kt:62 `fun provideAppLog(@ApplicationContext context: Context): AppLog = AppLog.shared(context)`, AppLog.kt:178 `fun shared(context: Context): AppLog = shared ?: synchronized(this) {` | Hilt + KSP đã có. Hai đường lấy singleton gây khó thay thế khi test. Đếm 31 khai báo companion object và 3 getInstance (Collator, WorkManager, MessageDigest), cả ba là API thư viện. Không thêm interface hay phụ thuộc. |

**P3 · Bộ nhớ.** activitycenter/NotificationCenter.kt:330 `private val cache = LruCache<String, ImageBitmap>(ICON_CACHE_MAX_ENTRIES)` nằm trong class NotificationIconCache (325), giới hạn 32 mục (40). Vẫn tốn RAM theo kích thước ảnh, chưa có bằng chứng cần chuyển thành extension hay thay DI.

## Compose và e361

| Mức | Bằng chứng | Đánh giá |
|---|---|---|
| P2 | ui/HomeScreen.kt:823–824 `val bitmap = entry.iconBitmap ?: remember(entry) {` / `entry.icon?.let { runCatching { it.toBitmap().asImageBitmap() }.getOrNull() }` | Nhánh dự phòng tạo bitmap lúc compose lần đầu. Đo tỷ lệ rơi vào nhánh này. |
| P3 | ui/HomeScreen.kt:568 `val pages = remember(tiles) { tiles.chunked(PER_PAGE) }`, :630 `val current = pager.currentPage` | Chia trang đã nhớ theo tiles. Không thấy derivedStateOf, chưa thấy lợi ích khi đọc trực tiếp chỉ số trang rời rạc. |
| P3 | ui/ActivityCenterSheet.kt:977 `items(tpms.diagnosticDevices, key = { "${it.mac}/${it.sid}" }) { device ->`, :1225 `key = { it.id },`, :1234 `onClick = { onClickNotification(item) },` | Cả hai LazyColumn có key. Lambda bắt item, chưa có số liệu chứng minh cấp phát lại mỗi lần compose. |
| P3 | MainActivity.kt:898 `hide(WindowInsetsCompat.Type.statusBars())`, :900 `hide(WindowInsetsCompat.Type.systemBars())` | Đã ẩn ở cả hai nhánh. Thanh có thể hiện tạm khi vuốt. |
| P2 | MainActivity.kt:894 `isAppearanceLightStatusBars = !isNight` | Thiếu false cố định theo e361, ban ngày là true. Giữ nguyên vì đổi sẽ tác động màu biểu tượng. |
| P3 | Contrast.kt:45 `internal fun inkOn(card: Color): Color =`, ContrastTest.kt:20–21 `private val text = 4.5` / `private val large = 3.0` | Có token và ngưỡng AA cho chữ thường/lớn. Màu ngoài bảng cần kiểm riêng. |
| P2 | ContrastTest.kt:27 `for (night in listOf(false, true)) {`, :30 `val pairs = listOf(`, :42 `for (pair in pairs) {` | Test duyệt các cặp khai báo ở hai theme. Chưa có kiểm tra bảo đảm mọi cặp thực tế trên UI đều vào bảng. |

## Chi phí build

Chạy `gradlew testDebugUnitTest lintDebug :app:assembleRelease --profile` trên Windows. Đếm trực tiếp XML, 75 suite app ở cả hai lượt (khác dự kiến 74). Thêm 1 suite autocan-sim có 1 test. Không lỗi, không bỏ qua.

| Chỉ số | v197 | v198 |
|---|---:|---:|
| Test app / toàn bộ | 499 / 500 | 500 / 501 |
| Lỗi lintDebug toàn bộ | 0 | 0 |
| APK arm64 release (byte) | 10 956 692 | 10 956 688 |
| Tổng giây / tác vụ chạy | 150,76 / 19 | 232,68 / 51 |

Lượt đầu dùng lại test và APK, lượt sau chạy lại cả R8. Không suy ra chi phí riêng của thay đổi từ hai lượt này. Diff gồm 3 tệp, riêng mã và test +26/−2.
