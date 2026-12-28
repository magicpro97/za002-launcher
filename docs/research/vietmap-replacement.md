# Thay VietMap cho dòng địa chỉ trên HOME

**28/12/2026 · Giữ khóa VietMap cũ theo quyết định của chủ máy. Ưu tiên thử Goong nếu cần thay thế.**
VietMap có đường hoặc địa danh cụ thể ở 7/8 điểm. Goong nhận ra Landmark 81, chợ Bến Thành, Nội Bài và Ngọ Môn nhưng chỉ đạt 6/8 và có lần mất 3.640 ms. Nominatim đạt 8/8 nhưng máy chủ công cộng không phù hợp để tra tự động theo GPS. Trong mẫu riêng, TomTom trả HTTP 200 ở cả 8 điểm nhưng chỉ 5/8 điểm có tên đường. Chưa nên chuyển toàn bộ lưu lượng.

## Nhu cầu tại `907928ab`

- [HomeViewModel.kt](../../app/src/main/java/com/magicpro97/za002launcher/ui/HomeViewModel.kt#L270) khởi động/dừng/đóng nguồn vị trí và đưa chuỗi vào HomeUiState. [CarStatusPane.kt:323](../../app/src/main/java/com/magicpro97/za002launcher/ui/CarStatusPane.kt#L323) hiện một dòng, cắt đuôi, null thành trống. Ưu tiên đường hoặc POI ngắn. Không cần số nhà. Không có tìm kiếm hay geocode xuôi trong `app/src/main`.
- [Address.kt:575–680](../../app/src/main/java/com/magicpro97/za002launcher/data/Address.kt#L575) tra RAM rồi đĩa theo nguồn và ô ~100 m. Khi trượt cache, sau lần đầu phải đang di chuyển, cách ≥20 s **và** ≥50 m. Một lượt đang chạy, không xếp hàng. Geocoder Android nếu có (`vi-VN`, một kết quả) → VietMap nếu có khóa → Nominatim. HTTP cách nhau ≥1 s, tối đa 5 s/lần trong ngân sách chung 6 s. Geocoder đồng bộ không bị cưỡng chế dừng theo hạn này.
- [VietMap](../../app/src/main/java/com/magicpro97/za002launcher/data/Address.kt#L327) dùng GET `maps.vietmap.vn/api/reverse/v3`, tham số `apikey`, `lat`, `lng`. Lấy `[0].display` khác rỗng, dùng `boundaries[].full_name` sửa dấu phẩy. Lỗi/chuỗi rỗng chuyển nguồn, toast có chặn lặp 60 s. Không có kết quả mới thì có thể giữ địa chỉ cũ, xóa khi trượt RAM và đi quá 250 m.
- [SpeedLimit.kt](../../app/src/main/java/com/magicpro97/za002launcher/data/SpeedLimit.kt#L32) chạy riêng. TomTom Snap to Roads (`TOMTOM_APIKEY`) → Valhalla → Goong Speed Limit (`GOONG_APIKEY`), bỏ qua nguồn thiếu khóa. 401 của Speed Limit do chưa bật theo chủ máy, không áp dụng cho reverse. SDK cảnh báo VietMap không công khai (mã nguồn ghi Maven 404, JitPack 401, khác ghi chú 404 của chủ máy).

## Đo từ máy phát triển, không phải ZA002

Với VietMap, Goong và Nominatim, mỗi điểm gọi GET HTTPS tuần tự một lần/nguồn, không Referer, timeout 5 s, đo từ mở đến đọc hết phản hồi bằng đồng hồ đơn điệu. N nghỉ thêm 1,2 s sau mỗi lần, một máy, một luồng, User-Agent của app, lưu kết quả. Không đo p95 hoặc chạy xe. Khóa đều ẩn (`api_key=REDACTED`).

| Điểm công cộng | lat,lng | Điểm công cộng | lat,lng |
|---|---|---|---|
| 1 Landmark 81 | 10.79496,106.72185 | 2 Chợ Bến Thành | 10.77255,106.69800 |
| 3 Bờ hồ Gươm | 21.02872,105.85239 | 4 Sân bay Nội Bài | 21.21868,105.80417 |
| 5 Cầu Rồng | 16.06108,108.22744 | 6 Ngọ Môn | 16.46732,107.57929 |
| 7 Khu Skylight Nha Trang | 12.24355,109.19608 | 9 Nhà hát Lớn Hà Nội | 21.02424,105.85742 |

Điểm 8 dự kiến bến Ninh Kiều nhưng kết quả ở bờ Hưng Phú, loại khỏi mẫu và ghi riêng cuối bảng. **Dùng** = 2xx có tên đường hoặc POI cụ thể, không chỉ mã cộng hoặc địa giới. Đây là độ đầy đủ của nhãn, chưa xác minh đúng đường, số nhà hay địa giới hiện hành. Ví dụ điểm 1 trả ba tên đường khác nhau.

V = VietMap `display`. G = `rsapi.goong.io/Geocode` với `latlng` và `api_key`, lấy `results[0].formatted_address`. N = [© OpenStreetMap contributors](https://www.openstreetmap.org/copyright), `nominatim.openstreetmap.org/reverse` với `lat,lon,format=jsonv2,zoom=18,addressdetails=1,accept-language=vi`. N ghép `address` theo số, đường, suburb/quarter, city_district, county, city/state, bỏ trường thiếu, không suy diễn cấp hành chính. App hiện bỏ số nhà và có thể dùng `display_name` khi thiếu đường.

| Điểm | Nguồn | HTTP | ms | Dùng | Trích dữ liệu trả về |
|---|---|---:|---:|---|---|
| 1 | V | 200 | 849 | Có | 720A Vạn Hoa 3 Phường 22,Quận Bình Thạnh,Thành Phố Hồ Chí Minh |
| 1 | G | 200 | 1852 | Có | Circle K, 03-SH01, Vincom Center Landmark 81, 208 Nguyễn Hữu Cảnh, Phường 22, Bình Thạnh, Hồ Chí Minh |
| 1 | N | 200 | 1025 | Có | 720A, Đường Điện Biên Phủ, Phường Thạnh Mỹ Tây, Thành phố Hồ Chí Minh |
| 2 | V | 200 | 56 | Có | 21-23 Phan Chu Trinh Phường Bến Thành,Quận 1,Thành Phố Hồ Chí Minh |
| 2 | G | 200 | 353 | Có | Chợ Bến Thành, Bến Thành, Quận 1, Hồ Chí Minh |
| 2 | N | 200 | 1178 | Có | Công trường Quách Thị Trang, Phường Bến Thành, Thành phố Hồ Chí Minh |
| 3 | V | 200 | 1070 | Có | 20 Lê Thái Tổ Phường Hàng Trống,Quận Hoàn Kiếm,Thành Phố Hà Nội |
| 3 | G | 200 | 197 | Không | Hà Nội, Hàng Trống, Hoàn Kiếm, Hà Nội |
| 3 | N | 200 | 798 | Có | 16, Phố Lê Thái Tổ, Phường Hoàn Kiếm, Hà Nội |
| 4 | V | 200 | 78 | Không | 7PH76R93+FM Xã Phú Cường,Huyện Sóc Sơn,Thành Phố Hà Nội |
| 4 | G | 200 | 3640 | Có | Hanoi Airport, Nội Bài, Hà Nội |
| 4 | N | 200 | 740 | Có | Đường Võ Nguyên Giáp, Xã Nội Bài, Hà Nội |
| 5 | V | 200 | 63 | Có | 505 Trần Hưng Đạo Phường An Hải Nam,Quận Sơn Trà,Thành Phố Đà Nẵng |
| 5 | G | 200 | 241 | Có | 27 Cầu Rồng, An Hải, Sơn Trà, Đà Nẵng |
| 5 | N | 200 | 737 | Có | Cầu Rồng, Phường An Hải, Phường Hải Châu, Thành phố Đà Nẵng |
| 6 | V | 200 | 55 | Có | 2 Trần Huy Liệu Phường Thuận Hòa,Quận Phú Xuân,Thành Phố Huế |
| 6 | G | 200 | 307 | Có | Ngọ Môn, Đường 23 Tháng 8, Phường Thuận Hòa, Thành Phố Huế, Tỉnh Thừa Thiên Huế |
| 6 | N | 200 | 713 | Có | Cầu Ngoại Kim Thuỷ, Đông Ba, Tổ dân phố Thành Nội, Phường Phú Xuân, Thành phố Huế |
| 7 | V | 200 | 59 | Có | 38 Trần Phú Phường Lộc Thọ,Thành Phố Nha Trang,Tỉnh Khánh Hòa |
| 7 | G | 200 | 320 | Không | Khánh Hòa, Nha Trang, Lộc Thọ, Nha Trang, Khánh Hòa |
| 7 | N | 200 | 746 | Có | 38, Trần Phú, Phước Hòa, Nha Trang, Khánh Hòa |
| 9 | V | 200 | 103 | Có | 3 Tràng Tiền Phường Tràng Tiền,Quận Hoàn Kiếm,Thành Phố Hà Nội |
| 9 | G | 200 | 338 | Có | Hanoi Opera House, 01 Tràng Tiền, Phan Chu Trinh, Hoàn Kiếm, Hà Nội |
| 9 | N | 200 | 786 | Có | 1A, Phố Tràng Tiền, Phường Cửa Nam, Hà Nội |
| 8 | V | 200 | 84 | Loại | 60 Khu Vực 5 Phường Hưng Phú,Quận Cái Răng,Thành Phố Cần Thơ |
| 8 | G | 200 | 347 | Loại | 5 Khu Vực 3, Hưng Phú, Cái Răng, Cần Thơ |
| 8 | N | 200 | 759 | Loại | Phường Hưng Phú, Thành phố Cần Thơ |

Điểm 8 ở 10.03225,105.79045. G còn trả `compound.commune/district/province`, ví dụ điểm 4 là Phú Cường / Sóc Sơn / Hà Nội và điểm 5 là An Hải Tây / Sơn Trà / Đà Nẵng. Không ghép mù với địa chỉ hiển thị. N có thể trả hai phường cùng lúc ở điểm 5.

### TomTom · mẫu riêng

Ngày 28/12/2026, đo từ máy phát triển bằng khóa có tên `za002-launcher` (gói miễn phí) tại `api.tomtom.com/search/2/reverseGeocode/{lat},{lon}.json` với `language=vi-VN` và `radius=50`. Tọa độ và danh sách điểm khác mẫu trên, không so từng hàng theo số thứ tự. Lần gọi đầu ở Landmark 81 mất 4.345 ms. Bảng ghi độ trễ khi đã làm nóng.

| Điểm công cộng | lat,lng | HTTP | ms | Mức chi tiết | `freeformAddress` |
|---|---|---:|---:|---|---|
| Landmark 81 | 10.7946,106.7217 | 200 | 803 | Phường | Phường 22, Thạnh Mỹ Tây, Hồ Chí Minh |
| Hồ Gươm | 21.0285,105.8542 | 200 | 601 | Có đường | Số 17, Phố Trần Nguyên Hãn, Hà Nội, 11024 |
| Cầu Rồng Đà Nẵng | 16.0544,108.2261 | 200 | 588 | Phường | Hòa Thuận Đông, Hòa Cường, Đà Nẵng |
| Nội Bài | 21.2212,105.8072 | 200 | 595 | Địa giới | Nội Bài, Hà Nội |
| Bến Thành | 10.7720,106.6980 | 200 | 603 | Đường gần nhất | Đường Hàm Nghi, Hồ Chí Minh, 71009 |
| Huế Đông Ba | 16.4654,107.5850 | 200 | 596 | Đường gần nhất | Đường Hà Nội, Phú Hòa, Huế, 49133 |
| Nha Trang Trần Phú | 12.2540,109.1950 | 200 | 602 | Đường gần nhất | Số 4, Đường Phan Chu Trinh, Xương Huân, Khánh Hòa, 57133 |
| Đà Lạt Xuân Hương | 11.9404,108.4300 | 200 | 578 | Đường gần nhất | Số 10, Đường Mạc Đĩnh Chi, Phường 4, Lâm Đồng, 66122 |

Cả 8/8 điểm trả HTTP 200. Có 3/8 điểm chỉ trả địa giới, thiếu tên đường. Theo ghi nhận khi thử, 4/8 điểm trả tên đường gần nhất khác với đường kỳ vọng, ví dụ Phan Chu Trinh thay vì Trần Phú ở Nha Trang. Chưa xác minh tại chỗ.

## Xếp hạng và giới hạn

| Ưu tiên thử reverse | Kết quả và giới hạn |
|---|---|
| Đối chứng VietMap | 7/8 có tên đường. Giữ khóa cũ theo quyết định của chủ máy. Theo chủ máy, CoolLauncher Trial hết 27/12/2026, chưa tạo được khóa mới. [Console](https://maps.vietmap.vn/console-v2/payments) ghi thử miễn phí 60.000 giao dịch một lần, có giới hạn phút. [FAQ VietMap](https://maps.vietmap.vn/web?referer=https%3A%2F%2Fmaps.vietmap.vn%2Fdocs%2F) ghi riêng Reverse tối đa 1.500 giao dịch/ngày trong gói thử. Khóa cũ còn 200 hôm nay nhưng có thể ngừng bất kỳ lúc nào. |
| 1. Goong | 6/8 có đường hoặc POI. [Help Free](https://help.goong.io/kb/tai-lieu-bo-sung/luu-y/goong-bao-gom-nhung-goi-dich-vu-nhu-the-nao/) ghi 30.000/tháng, tương đương 1.000/ngày, 5/s. [Bảng giá](https://goong.io/bang-gia/) lại ghi tín dụng 0 USD, Lite 240/phút, reverse bậc đầu 1,50 USD/1.000. Xác nhận gói trước khi dùng thường xuyên. Điểm 4 mất 3.640 ms, còn ít thời gian dự phòng. |
| 2. TomTom | 8/8 HTTP 200, 5/8 có tên đường, trong đó 4 tên khác kỳ vọng. [Reverse Geocoding](https://docs.tomtom.com/pricing) công bố miễn phí 20.000/tháng, [hết hạn mức thì chặn đến kỳ sau](https://docs.tomtom.com/platform/documentation/my-tomtom/plans-balance-and-top-ups). Chưa xác minh hạn mức thực tế, QPS, quyền trên đầu xe hay hạn chế IP của khóa này. |
| 3. Nominatim công cộng, chỉ tra thủ công hiếm | 8/8 có tên đường. Miễn phí, [chính sách OSMF](https://operations.osmfoundation.org/policies/nominatim/) giới hạn 1/s toàn ứng dụng, cần User-Agent nhận diện, ghi nguồn, ODbL, cache khi chạy lô và đổi được dịch vụ. Không khuyến khích định kỳ, ứng dụng theo dõi xe phải tự vận hành. Không dùng máy chủ công cộng tự động theo GPS. |

10 giờ di chuyển liên tục có thể đến khoảng 1.800 lượt/ngày, 54.000/30 ngày nếu luôn trượt cache và Geocoder. Đề xuất trần riêng 800 Goong và 500 TomTom/ngày, giảm thêm nếu dùng chung quota. Một IP thử thành công không chứng minh dùng được qua SIM đổi IP.

| Nhu cầu tương lai, chưa thử | Thứ tự khảo sát |
|---|---|
| Tìm POI | Goong trước vì có tên địa danh Việt Nam trong mẫu, TomTom sau. Đo riêng truy vấn không dấu. |
| Định tuyến | TomTom trước nếu được cấp phép trên xe, Goong sau. So đường cấm và khả năng tính lại khi mất sóng. |
| Bản đồ | Gói OSM ngoại tuyến có quyền phân phối trước để chịu mất sóng, Goong online sau. Không tải hàng loạt tile công cộng. |

## Bước tiếp theo cho Android 10 cài ngoài

1. **Cần chủ làm** — mở [Goong](https://account.goong.io/system/key), kiểm tra hạn mức và giới hạn ứng dụng của khóa hiện có. Đã đăng nhập [TomTom](https://developer.tomtom.com/user/me/apps) và thử thành công. Đối chiếu hạn mức Reverse Geocoding của `za002-launcher` trên bảng điều khiển. Khi so lại qua SIM, dùng cùng bộ tọa độ cho các nguồn. Hỏi cả hai về giấy phép dùng trên đầu xe cá nhân, ghi nguồn và thời hạn lưu trước khi bật. Chưa cần tạo khóa. Khóa trong APK có thể bị sao chép.
2. **Chi phí vừa** — trong `data/Address.kt` thêm parser, nhãn lỗi, thứ tự đọc cache và nguồn, bộ đếm quota, giữ một tác vụ và hạn chung. Giữ Geocoder nếu có. Sau khi xác nhận quyền, thử chuỗi HTTP sau, bỏ qua nguồn chưa đủ điều kiện. Giữ VietMap cũ để quay lui theo quyết định chủ máy.

   ```kotlin
   // Mã giả sau khi trượt cache theo ô và Geocoder không trả lời
   val line = if (online) goong(deadline) ?: tomTom(deadline)
       ?: nominatimIfAllowed(deadline) ?: nearbyCache() else nearbyCache()
   ```

   Nguồn không khóa tự động phải là máy chủ riêng được phép, nếu không thì bỏ qua. Hết hạn thì dừng mạng. Khóa nguồn khi 401/403, tôn trọng Retry-After khi 429. Chỉ lưu nếu được phép, dùng địa chỉ gần nhất còn hạn trong 250 m hoặc để trống. Geocoder không bảo đảm ngoại tuyến.
3. **Chi phí nhỏ** — `data/AddressTest.kt` thử JSON rỗng, chỉ địa giới, 401/403/429, hết giờ, mất mạng, đổi ô và ngưỡng 250 m. Kiểm tra TTL trong `work/HousekeepingWorker.kt`. Dùng lại BuildConfig, không đổi `SpeedLimit.kt`, `HomeViewModel.kt` hay `CarStatusPane.kt` nếu vẫn trả chuỗi và đã đủ ghi nguồn. Nếu cần thêm ghi nguồn trên UI, tách PR có duyệt mock.
