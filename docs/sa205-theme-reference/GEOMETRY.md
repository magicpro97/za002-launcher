# sa205 Home — measured ground truth (real cluster skin)

Source of truth is **AutoTheme_SA205.apk**, not ZA01. The real cluster runs
`persist.sys.skin=sa205`, `persist.sys.launcher.theme.pkg=com.hcn.auto.theme.sa205`
(reported by the device host, verified via `pm path`:
`package:/data/config/app/AutoTheme_SA205/AutoTheme_SA205.apk`, 21,957,930 B,
sha256 729edd9bdad8710acfd4b32c875aadf2fd2937f6bb14f93f04f3e2376cb93021).

`com.hcn.auto.theme.sa205.MainLayout.getLayoutResId()` returns `R.layout.layout_main`
(decompiled, jadx). So `res/layout/layout_main.xml` in that APK is the Home.

## Files

- `AutoTheme_SA205.apk` — the skin APK.
- `bundle/xmltree/*.xmltree` — full `aapt2 dump xmltree` of every layout below.
- `bundle/res_dump.txt` — full `aapt2 dump resources` (every dimen with all configs).
- `bundle/dimens_sa205.txt` — every `sa205_*` dimen already resolved to its
  **mdpi-1600x720** value (fallback 1280x720, then default).
- `art1600/res/drawable-mdpi-1600x720-v4/*.png` — art for our panel (1600x720).
- `art1280/res/drawable-mdpi-1280x720-v4/*.png` — app icons, 60x60 media icons, switch.
- `jadxout/sources/com/hcn/auto/theme/sa205/` — MainLayout, card/AppCard,
  card/MediaCard, card/SwitchCard, util/*, FloatWindowManager.

## Structure of layout_main (root ConstraintLayout, 1600x720, paddingTop = status_bar_height 60dp)

Left column x=27 (marginStart `sa205_layout_time_card_layout_marginStart`):

| card | view class | art | size | position |
|---|---|---|---|---|
| time | `BaseTimeCard` (id `layout_time_card`) | `sa205_time_bg_n` 754x100 | 754x100 | y = 60 + 30 (`sa205_layout_time_card_layout_marginTop`) = 90 |
| media | `MediaCard` (id `layout_media_card`) | `sa205_media_bg_n` 754x128 | 754x128 | top = time bottom + 24 (`sa205_layout_media_card_layout_marginTop`) = 214 |
| logo | `CommonCard` (id `layout_logo_card`) | `sa205_logo_bg_n` 754x128 | 754x128 | bottom = navi bottom = 494, so 366..494 |
| app container | `CommonCard` (id `layout_dock_card_override`) | `sa205_apps_bg` 1278x170 | 1278x170 | top = logo bottom + 24 = 518, x = 27 |

Right side:

| card | view class | art | size | position |
|---|---|---|---|---|
| navi | `BaseNavigationCard` (id `layout_navigation_card`) | `sa205_navi_bg_n` 700x404 (`_p` 801x404) | 700x404 | end = parent end - 27, top = time top = 90 -> 873..1573 |
| all-apps | `BaseDockCard` (id `layout_card_apps`) | layout `sa205_card_apps` | button 90x90 + label | end = app container end - 40 = 1265, top = 518 |
| switch | `CommonCard` (id `layout_switch_card`), wrapped by `SwitchCard` | `sa205_switch_off/on` 100x60 | 100x60 | end = navi end = 1573, top = 518 |

Everything else (status bar 60dp, wallpaper `car_home_wallpaper.png` 1600x720,
page indicator 18x18) comes from the same bucket.

## Inside the cards (from the xmltree + dimens, mdpi-1600x720)

- **time** (`sa205_card_time`): background ImageButton `@0x7f0700c1` (time_bg
  selector) full card; `hh:mm` TextView 90sp bold white, marginStart 40,
  marginTop 15, height 100; `yyyy/MM/dd` 26sp, marginStart 280, top aligned to
  the time text; third TextView (weekday) same 26sp row.
- **media** (`sa205_card_media`): bg ImageButton `@0x7f0700af`; cover ImageView
  110x110 `sa205_icon_media_cover_n`, marginStart 40 (`sa205_iv_cover_layout_marginStart`);
  title TextView 20sp bold single line, maxWidth 500 (`sa205_title_max_width`),
  marginStart 44 (`sa205_tv_title_layout_marginStart`); artist 20sp; progress
  bar 500x6 (`sa205_progress_n`) marginTop 4; pre/play/next 60x60
  (`sa205_icon_pre/play/next_n`), pre marginStart 34 (`sa205_btn_previous_layout_marginStart`),
  next marginEnd 64 (`sa205_btn_next_layout_marginEnd`); scan 60x60.
- **navi** (`sa205_card_navi`): bg ImageButton tag `za24_window_navi_bg`
  (`sa205_navi_bg_n`); `freeform` ImageView 586x323
  (`sa205_card_window_freeform_layout_width/height`) centered.
- **app container** (`sa205_card_dock_override`): LinearLayout
  `ll_app_container`, width 1278 (`sa205_card_app_ll_app_container_layout_width`),
  paddingStart 10, paddingTop 20, background `sa205_apps_bg`.
- **app cell** (`sa205_item_app`): LinearLayout 157 wide
  (`sa205_item_app_ll_layout_layout_width`), vertical, gravity center; icon
  Button 90x90 (`sa205_item_app_btn_app_icon_width/height`); name TextView
  150 wide, 24sp, 1 line, marginTop 15.
- **all-apps** (`sa205_card_apps`): Button 90x90 marginTop 20, bg
  `sa205_icon_apps_selector`, label below, text `@0x7f0d0025`, 24sp, width 103.
- **switch** (`sa205_card_switch`): ImageButton 90x90 `sa205_icon_switch_selector`
  + label "Window" 24sp below.
- **window dialog** (`sa205_card_dialog`): FrameLayout 506x207
  (`sa205_card_dialog_layout_width/height`), bg `sa205_pop_box_bg` (1280 bucket),
  navi/dvr/video icon buttons 126x126, float window button 76 wide.

## Behaviour (decompiled, not guessed)

- `AppCard` = exactly **7 fixed app slots**, no paging, no all-apps grid.
  Defaults: `com.hcn.autoradio/RadioMain`,
  `com.hcn.AutoMediaPlayer/MusicPlayerUiActivity`,
  `com.autochips.bluetooth/MainBluetoothActivity`,
  `com.google.android.apps.maps/MapsActivity`,
  `com.autochips.bluetooth/BtMusicActivity`,
  `com.hcn.AutoMediaPlayer/VideoPlayerUiActivity`,
  `com.android.settings/Settings`.
  Long-press a slot -> single-choice `AlertDialog` listing installed apps
  (current ones filtered out) -> assign -> persisted in `SPUtils("app_list")`.
  Empty slot shows `icon_background_o`. `PACKAGE_REMOVED` clears the slot.
- `MediaCard.setMediaType(3)`, `setPlayBtnShowAlways(true)`,
  `showUnKnowWhenId3Empty(true)`; clicking the card background opens the app of
  the last media mode (radio / BT music / local music); `onSourceChanged`
  clears the freeform record when the local video no longer matches.
- `SwitchCard.setFreeFormRect(freeform, Rect(left,top,right,bottom))` from
  `R.integer.freeform_window_*`, applied on first global layout.
- `MainLayout.snapToRightImmediately()/snapToLeftImmediately()` both true;
  `FloatWindowManager.createFloatWin()` when `float_window.isFloat` is set.

## What is NOT in these APKs

`com.hcn.auto.launcher.base.*` (BaseTimeCard, BaseMediaCard, BaseNavigationCard,
BaseDockCard, CommonCard, BaseMainLayout) is not in HLauncher.apk nor in
AutoTheme_SA205.apk — those classes come from another system APK on the device.
The XML + dimens above fully define geometry; base-class behaviour is only
needed for exact tick/format details.
