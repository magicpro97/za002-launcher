# Bộ biển P.127 trong `app/src/main/res/drawable-nodpi/`

Biển "tốc độ tối đa cho phép" (P.127) của Việt Nam, 330×330 PNG, lấy từ Wikimedia Commons.
Giấy phép từng tệp: **Public domain** (PD-VietnamGov — văn bản/biển báo nhà nước không thuộc
phạm vi bảo hộ quyền tác giả theo Luật SHTT Việt Nam).

Đặt ở `drawable-nodpi` để Android **không** tự scale theo density: biển được vẽ đúng
132 dp ở `SpeedSign` (`MainActivity.kt`), cạnh số tốc độ.

| Tệp | Tốc độ | Nguồn (Wikimedia Commons) |
|---|---|---|
| `p127_5.png` | 5 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-5.svg |
| `p127_20.png` | 20 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-20.svg |
| `p127_30.png` | 30 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-30.svg |
| `p127_40.png` | 40 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-40.svg |
| `p127_45.png` | 45 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-45.svg |
| `p127_50.png` | 50 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-50.svg |
| `p127_60.png` | 60 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-60.svg |
| `p127_70.png` | 70 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-70.svg |
| `p127_80.png` | 80 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-80.svg |
| `p127_90.png` | 90 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-90.svg |
| `p127_100.png` | 100 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-100.svg |
| `p127_110.png` | 110 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-110.svg |
| `p127_120.png` | 120 km/h | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P127-120.svg |

Biển khác đã có sẵn trong cùng thư mục (chưa có nguồn dữ liệu, dùng cho ảnh chụp "biển tượng trưng"):

| Tệp | Biển | Nguồn |
|---|---|---|
| `p130.png` | P.130 cấm dừng, đỗ | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P130.svg |
| `p131a.png` | P.131a cấm đỗ | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_P131a.svg |
| `i407a.png` | I.407a đường một chiều | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_I407a.svg |
| `i407b.png` | I.407b hết đường một chiều | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_I407b.svg |
| `w203b.png` | W.203b đường giao nhau | https://commons.wikimedia.org/wiki/File:Vietnam_road_sign_W203b.svg |

License từng tệp (kiểm trên trang Commons): `Public domain`.

## Tải lại

`Special:FilePath` trả PNG đã render khi có `?width=`; Commons giới hạn tần suất (429) nên
**cách nhau ≥ 1 giây**:

```sh
mkdir -p app/src/main/res/drawable-nodpi
for n in 5 20 30 40 45 50 60 70 80 90 100 110 120; do
  curl -fL --retry 3 -o "app/src/main/res/drawable-nodpi/p127_$n.png" \
    "https://commons.wikimedia.org/wiki/Special:FilePath/Vietnam%20road%20sign%20P127-$n.svg?width=330"
  sleep 1
done
file app/src/main/res/drawable-nodpi/p127_*.png   # phải là "PNG image data, 330 x 330"
```

Tốc độ không có trong bộ ảnh (35, 55 …) vẫn hiện: `SignRow` vẽ cùng loại biển bằng Compose
(vòng đỏ + số đen cỡ lớn). Không có số thì không vẽ gì.

## Cách hiện trên màn hình

`SignRow` trong `MainActivity.kt` là một `Row` cuộn ngang (`horizontalScroll`) nằm ngay trên đầu xe,
dưới cụm số tốc độ: biển giới hạn 52 dp đứng đầu, các biển khác 38 dp, cách nhau 4 dp (nửa kích thước
cũ 104 / 76 / 8 theo yêu cầu của chủ). Nhiều hơn
3 biển thì tràn sang phải, không xuống dòng và không co nhỏ. Hàng chỉ chứa biển có dữ liệu thật —
không có biển nào thì hàng biến mất, xe giữ nguyên chỗ nên layout không nhảy.
