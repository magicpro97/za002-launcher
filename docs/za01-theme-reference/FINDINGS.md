# ZA01 real Home — decoded from AutoTheme_ZA01.apk (source of truth)

Owner: stop guessing from TMAS web ad photos. Everything below is extracted from
`/system/app/AutoTheme_ZA01/AutoTheme_ZA01.apk` (30,669,893 B, sha256 e3b1b6dfc880c85a…),
the theme the real launcher3 (`com.android.launcher3`) loads at runtime.

Tooling: `aapt2` from `C:\Users\Linh Ngo\AppData\Local\Android\Sdk\build-tools\35.0.1\`.

## Real Home structure (res/layout/layout_main.xml + layout_main_style2.xml)

Root = `androidx.constraintlayout.widget.ConstraintLayout` id `layout_main`,
`paddingTop = @dimen/za01_card_overlay_dock_status_bar_height` (60dp / 65dp @1280x720).

Five cards (all `wrap_content`), i.e. **2 columns, not 3**:

| card | class | constraint | layout |
|---|---|---|---|
| app grid | `com.hcn.auto.theme.za01.card.AppCard` | top+start=0 (top-left) | `za01_card_app` |
| media | `com.hcn.auto.theme.za01.card.MediaCard` | start=0, top = below AppCard | `za01_card_media` |
| radio | `com.hcn.auto.launcher.base.BaseRadioCard` | end=0, top = media top | `za01_card_radio` |
| dock rail | `com.hcn.auto.theme.za01.card.DockCard` | start=0, top = below MediaCard (bottom-left) | `za01_card_overlay_dock` |
| car status | `com.hcn.auto.launcher.base.BaseCarStatusCard` | bottom = dock bottom, end = radio end | `za01_card_carstatus` |

So: left column top→bottom = app grid, media card, dock rail.
Right column top→bottom = FM radio, car status (speed/gear). Nothing else. No map tile, no YouTube tile.

## Card contents

`za01_card_app` — `apps_bg` ImageView (drawable/apps_bg) + `com.hcn.widgets.dynamicrecyclerview.view.DynamicAppRecyclerView`
id `darv_apps`, size `@dimen/za01_card_app_darv_apps_layout_width/height` = 516x117dp (646x137dp @1280x720),
`paddingHorizontal` 18dp / 23dp. Cell `za01_item_app`: icon 88dp (110dp @1280x720), app name TextView
(hidden by default, 20sp).

`za01_card_media` — ConstraintLayout id `layout_media_card`: `iv_cover_bg` (drawable za01_media_bg_selector)
282x353dp / 352x440dp, music cover 151x152dp (za01_music_cover) at marginTop 68dp/80dp,
`sb_music_progress` SeekBar 202x10dp (252dp @1280x720) max=100 progress=100,
title 20sp + artist 18sp text, prev/play/next ImageButtons (za01_btn_previous/play/next_selector).

`za01_card_radio` — ImageButton (za01_radio_bg_selector) + `tv_radio` frequency 36sp (48sp @1280x720)
+ `tv_unit` 24sp/"MHz" 30sp + prev/next ImageButtons, divider ImageView.

`za01_card_overlay_dock` — two `BaseDockCard` (collapsed `za01_card_dock`, expanded `za01_card_open_dock`) + `btn_more` (za01_btn_more_selector).
Collapsed dock (`za01_card_dock`): vertical LinearLayout bg `drawable/left_bg`, height `za01_card_dock_status_bar_height` (395dp / 460dp @1280x720),
3 buttons — `za01_btn_settings_selector`, `za01_btn_navigation_selector`, `za01_btn_all_app_selector` — plus `left_more_bg` ImageView.
Expanded dock (`za01_card_open_dock`): bg `drawable/leftopen_bg`, buttons top→bottom:
`za01_btn_open_navi_selector`, `za01_btn_driving_selector`, `za01_btn_open_video_selector`,
`za01_btn_open_speed_selector`, `za01_btn_open_youtube_selector` (size dimen `za01_btn_open_youtube_size` 80dp/110dp),
`za01_btn_open_more_selector`.

`za01_card_carstatus` — `merge`: navi_bg ImageView (drawable/`navi_bg_n`) height
`za01_card_carstatus_navi_bg_layout_height` 351dp/438dp; speed TextView `tv_speed` texture size **100sp**,
marginLeft 6/8dp marginTop 5/7dp; unit TextView 24sp; car 3D ImageView height
`za01_card_carstatus_iv_carStatus_layout_height` 343dp/428dp; extra icon ImageView.

## Dimens

Full table: `extracted/dimens.txt` (every config, all 640 lines).
Primary config for this panel is the `1280x720` bucket — `res/drawable-mdpi-1280x720-v4/` exists
(101 PNGs), matching the machine's 1600x720 landscape.

## Real assets (use these, not redrawn placeholders)

`extracted/res/drawable-mdpi-1280x720-v4/` — 101 PNGs: `apps_bg.png`, `left_bg.png`, `leftopen_bg.png`,
`apps_icon_*`, `btn_play/pause/next/pre_*`, `btmusic_bg_*`, plus the real dock/app icon set
(`car_home_icon_radio_n`, `_music_n`, `_btmusic_n`, `_google_maps_n`, `_gaode_n`, `_avm_n`,
`_setting_n`, `_autosetting_n`, `_autocan_n`, `_autoupdate_n`, `_playstore_n`, `_chrome_n`,
`_browser_n`, `_calendar_n`, `_gallery_n`, `_folder_n`, `_connect_n`, `_eq_n`, `_fcamera_n`,
`_aux_n`, `_kaolafm_n`, `_kuwo_n`, `_kuwo_tingshu_n`, `_aiquting_n`, `_user_n`, `_background`).
Also `extracted/res/drawable-1280x720/` (38 XML selectors).

## Code

Card classes live in the theme dex: `com.hcn.auto.theme.za01.card.{AppCard,MediaCard,DockCard}`
(classes3.dex/classes5.dex); base contracts `com.hcn.auto.launcher.base.{BaseMainLayout,BaseDockCard,
BaseCarStatusCard,BaseMediaCard,BaseRadioCard}`; widget `com.hcn.widgets.dynamicrecyclerview.view.DynamicAppRecyclerView`.
Base classes ship in the launcher3 APK, not here — decompile `com.android.launcher3` APK if the card
API contract is needed.

## Readable outputs

- `extracted/layouts_readable/*.xml` — 10 layouts, ids/dimens resolved to names (aapt2 xmltree decoded by `decode_layouts.py`).
- `res_dump.txt` — full `aapt2 dump resources`.
- `dimen.txt` — raw dimen blocks.
