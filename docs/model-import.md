# Imported car models

The centre pane can draw an image the owner imports from the unit's storage instead of the built-in
VF3 render. There is no new screen: the **Nhập model** chip (where the VF3/VF5 names used to sit)
opens a small sheet that lists imports, selects one, deletes one, and starts a new import.

## Accepted files

- Any image Android's `BitmapFactory` can decode — **PNG, JPEG, WebP** are the common ones. The picker
  is `ActivityResultContracts.OpenDocument()` filtered to `image/*`, so it opens the system picker and
  needs **no new permission** (`READ_EXTERNAL_STORAGE` is not requested; the returned content URI is
  read through the app's own resolver grant).
- **Size limit: 8 MB** (`MODEL_MAX_BYTES`). A larger file is refused while it is being copied — the
  partial file is deleted, the current model stays, and one toast error is shown. A file that does not
  decode as an image is refused the same way. Neither path crashes the launcher.
- No aspect-ratio or dimension requirement. Very large images are fine; they are downsampled (below).

## What happens on import

1. The picked URI is copied into the app's private storage:
   `filesDir/models/<uuid>.img` (one file per import).
2. The image bounds are read and `BitmapFactory.Options.inSampleSize` is chosen so the decoded long
   side lands near 512 px (`inSampleSizeFor`, `ModelImport.kt`) — the pane slot is ~240 px, so this
   keeps a multi-megapixel camera photo from OOM-killing the 4 GB unit.
3. The image is drawn **fit-centre** in the existing model slot (half the 480×380 car box), the same
   way the built-in photo is drawn: `ContentScale.Fit`, no crop, no stretch.
4. The selection and the import list are written to `SharedPreferences` (`car` file, key
   `imported_models`, one `<id>\t<base64 name>` line each; selection stays in `model_id`), so the
   chosen model reopens after a reboot and the imports are listed again.

Delete removes the file and its list entry; if the deleted model was selected, the pane falls back to
the built-in VF3.

## Speed

Both speed tiles (96sp at the top of the car-status pane and 34sp inside the car box) read one value
from `SpeedHold`:

- CAN (`car_speed_value`, via AutoCan's Settings mirror) wins.
- GPS (`Location.getSpeed() * 3.6f`, only when `hasSpeed()`) is the fallback, and its listener is
  registered **only while CAN has no value**.
- With both sources gone the last reading is held for at most 10 s, then both tiles show `—`
  (never a fabricated `0`). A genuine CAN `0` (standstill) is still shown.

## Evidence

- Unit tests: `./gradlew :app:testDebugUnitTest` → 52 tests / 10 suites, 0 failures
  (`ModelImportTest` covers the import-list codec, the 8 MB rule, `inSampleSizeFor`, id resolution and
  the 10 s speed hold).
- Emulator (emulator-5554, 1600×720 @ density 160): `model-import-before.png` (built-in VF3),
  `model-import-after.png` (after importing a 2400×2000 PNG — the striped render with the red box in
  the middle), `model-import-restart.png` (after `am force-stop` + relaunch — still the imported image;
  `car.xml` held `imported_models` and `model_id` for it).
- Release APK (`:app:assembleRelease`, arm64-v8a): `app-release.apk` = 9,292,569 B (8.9 MB),
  sha256 `31d501ff290746c0781f38a710a7980a5b769130cf62727b0d494173b4ae7da1`.
