package com.magicpro97.za002launcher

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.location.Geocoder
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.Collator
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Vehicle state as published on the CAN bus. Every field is nullable and null means
 * "this unit does not expose it"; the UI renders null as "--" so a missing signal can
 * never be mistaken for a live reading.
 */
data class VehicleState(
    val speedKph: Int? = null,
    val gear: Char? = null,
    val ready: Boolean? = null,
    val odoKm: Int? = null,
    val speedLimitKph: Int? = null,
)

/** One seam for vehicle data: swap the implementation, the dashboard stays the same. */
interface VehicleDataSource {
    fun read(): VehicleState
}

/**
 * ponytail: the ZA002 vendor stack owns the CAN bus (its launcher runs as uid.system), so a
 * normal app cannot read speed/gear/odometer. Every field stays null until this class is
 * replaced by a real reader (vendor SDK, ICU binder, or CarPropertyManager after
 * android.car access) - that replacement is the only code change wiring real data needs.
 */
class AndroidVehicleDataSource(private val context: Context) : VehicleDataSource {
    override fun read(): VehicleState = VehicleState()
}

/**
 * Home screen for the TMAS ZA002 cluster (1600x720, 240dpi).
 *
 * Geometry, card order and artwork come from the vendor theme APK com.hcn.auto.theme.za01
 * (res/layout-port/layout_main.xml, copied to docs/za01-theme-reference/). Two columns, not
 * three: left = app row / media card / dock rail, right = FM radio / car status. Reference
 * values are the theme's 1280x720 dimensions, scaled to this panel at runtime.
 */
class MainActivity : AppCompatActivity() {

    private data class AppEntry(val component: ComponentName, val label: String, val icon: Drawable)
    private data class DockItem(val icon: Int, val label: String, val action: () -> Unit)

    private val bg = Color.parseColor("#02060C")
    private val railBg = Color.parseColor("#061019")
    private val ink = Color.parseColor("#F2FAFF")
    private val dim = Color.parseColor("#8AA5B8")
    private val accent = Color.parseColor("#37E8FD")

    private val vehicle: VehicleDataSource = AndroidVehicleDataSource(this)
    private var allApps: List<AppEntry> = emptyList()

    private lateinit var overlay: View
    private lateinit var searchField: EditText
    private lateinit var appAdapter: AppAdapter
    private lateinit var countView: TextView

    private lateinit var clockView: TextView
    private lateinit var cityView: TextView
    private lateinit var tempView: TextView
    private lateinit var speedView: TextView
    private lateinit var odoView: TextView
    private lateinit var readyView: TextView
    private lateinit var gearChips: List<TextView>
    private lateinit var dock: FrameLayout
    private var dockExpanded = false
    private var weatherRequested = false

    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            updateClock()
            renderVehicle()
            ticker.postDelayed(this, 1000)
        }
    }
    private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /**
     * Theme reference pixel -> this panel. The ZA01 design is a 1280x720 mdpi layout, so its
     * numbers are dp; scaling by height keeps the card aspect the theme intends and leaves the
     * extra width of a 20:9 panel to the app strip (the theme's DynamicAppRecyclerView scrolls).
     *
     * ponytail: real metrics, not resources.displayMetrics - the latter reports the window
     * minus insets (680 of 720 here), which shrinks every card by 5% and leaves a dead band.
     */
    private fun ref(ref: Int) = (ref * panelHeight / 720f).toInt()

    private val panelSize: Pair<Int, Int> by lazy {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(dm)
        dm.widthPixels to dm.heightPixels
    }
    private val panelWidth: Int get() = panelSize.first
    private val panelHeight: Int get() = panelSize.second

    private fun frame(w: Int, h: Int, gravity: Int, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        FrameLayout.LayoutParams(w, h, gravity).apply {
            leftMargin = l; topMargin = t; rightMargin = r; bottomMargin = b
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        allApps = loadApps(readStringArray("hidden.json").toSet())
        overlay = buildAppOverlay().apply { visibility = View.GONE }

        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        root.addView(
            buildHome(),
            frame(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP)
        )
        root.addView(
            overlay,
            frame(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP)
        )
        setContentView(root)

        updateClock()
        renderVehicle()
        ticker.post(tick)
        askForLocationOnce()
    }

    override fun onResume() {
        super.onResume()
        updateClock()
        renderVehicle()
    }

    override fun onDestroy() {
        ticker.removeCallbacks(tick)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (overlay.visibility == View.VISIBLE) hideOverlay() else super.onBackPressed()
    }

    // ---------------------------------------------------------------- layout_main

    /**
     * res/layout/layout_main.xml (landscape): DockCard fills the left edge below the status
     * strip; then car status on top, radio under it, media card right of the car status and
     * app row right of the radio, bottom-aligned with it. Reference size is 1280x720.
     */
    private fun buildHome(): View {
        val width = panelWidth
        val dockW = ref(110)
        val carLeft = dockW + ref(16)
        val carTop = ref(75)
        val carW = ref(744)
        val carH = ref(438)
        val radioTop = carTop + carH
        val radioW = ref(504)
        // layout_main pins the radio to the parent bottom as well as under the car card, so it
        // absorbs the leftover band instead of leaving a strip of wallpaper under it.
        val radioBottom = ref(720)
        val appsH = ref(137)
        val appsLeft = carLeft + radioW
        val appsTop = radioBottom - appsH
        val mediaLeft = carLeft + carW + ref(16)
        val mediaW = ref(352)
        val mediaH = ref(440)

        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        root.addView(
            buildStatusBar(),
            frame(ViewGroup.LayoutParams.MATCH_PARENT, ref(60), Gravity.TOP)
        )
        dock = buildDock().also { it.contentDescription = "card:dock" }
        root.addView(dock, frame(dockW, ref(720) - ref(60), Gravity.TOP or Gravity.START, 0, ref(60)))
        val car = buildCarStatusCard().also { it.contentDescription = "card:car" }
        root.addView(car, frame(carW, carH, Gravity.TOP or Gravity.START, carLeft, carTop))
        val media = buildMediaCard().also { it.contentDescription = "card:media" }
        root.addView(media, frame(mediaW, mediaH, Gravity.TOP or Gravity.START, mediaLeft, carTop))
        val radio = buildRadioCard().also { it.contentDescription = "card:radio" }
        root.addView(radio, frame(radioW, radioBottom - radioTop, Gravity.TOP or Gravity.START, carLeft, radioTop))
        // The app strip owns the rest of the width and scrolls, like the theme's recycler.
        val apps = buildAppCard().also { it.contentDescription = "card:apps" }
        root.addView(apps, frame(width - appsLeft, appsH, Gravity.TOP or Gravity.START, appsLeft, appsTop))
        return root
    }

    /** Top strip: weather + city, clock, A/C placeholder, app search. */
    private fun buildStatusBar(): View {
        tempView = TextView(this).apply {
            text = "--°C"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
        }
        cityView = TextView(this).apply {
            text = "—"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(dim)
            maxLines = 1
            maxWidth = dp(170)
            ellipsize = TextUtils.TruncateAt.END
        }
        clockView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
        }

        val left = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(glyph(R.drawable.icon_weather_n, 26))
            addView(cityView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) })
            addView(tempView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) })
            addView(clockView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(18) })
        }
        val acChip = TextView(this).apply {
            // ponytail: HVAC state sits behind the vendor CAN service; slot shown, value is not.
            text = "A/C  --°   ❄ --"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(dim)
            setBackgroundResource(R.drawable.chip_bg)
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        val search = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.chip_bg)
            setPadding(dp(10), dp(8), dp(12), dp(8))
            isClickable = true
            setOnClickListener { showOverlay(true) }
            addView(glyph(R.drawable.btn_search_n, 16))
            addView(TextView(this@MainActivity).apply {
                text = "Tìm kiếm"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(dim)
                setPadding(dp(8), 0, 0, 0)
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(railBg)
            setPadding(dp(14), 0, dp(14), 0)
            addView(left)
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(acChip)
            addView(search, LinearLayout.LayoutParams(dp(190), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(12)
            })
        }
    }

    // ---------------------------------------------------------------- card: apps

    /** za01_card_app: apps_bg strip + horizontal row of launcher icons (names hidden). */
    private fun buildAppCard(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        allApps.take(8).forEach { entry ->
            row.addView(appCell(entry), LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                marginEnd = dp(8)
            })
        }
        row.addView(appCell(null), LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.MATCH_PARENT))

        return FrameLayout(this).apply {
            setBackgroundResource(R.drawable.apps_bg)
            addView(HorizontalScrollView(this@MainActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            }, frame(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP
            ))
        }
    }

    /** Icon-only cell like za01_item_app (the theme hides the name TextView). */
    private fun appCell(entry: AppEntry?): View = FrameLayout(this).apply {
        isClickable = true
        contentDescription = entry?.label ?: "Tất cả ứng dụng"
        setOnClickListener { if (entry == null) showOverlay(false) else launch(entry.component) }
        addView(
            if (entry == null) glyph(R.drawable.left_icon_apps_n, 40)
            else ImageView(this@MainActivity).apply {
                setImageDrawable(entry.icon)
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            },
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            )
        )
    }

    // ---------------------------------------------------------------- card: media

    /** za01_card_media: cover art, title/artist, 202x10dp progress, prev/play/next. */
    private fun buildMediaCard(): View {
        val cover = ImageView(this).apply {
            setImageResource(R.drawable.music_cover)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(14), dp(12), dp(12))
            addView(cover, LinearLayout.LayoutParams(dp(96), dp(96)))
            addView(TextView(this@MainActivity).apply {
                text = "Nhạc & video"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTextColor(ink)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) })
            addView(TextView(this@MainActivity).apply {
                text = "Chạm nút phát để điều khiển ứng dụng đang chạy"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(dim)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) })
            addView(ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = 0
                progressDrawable = ContextCompat.getDrawable(this@MainActivity, R.drawable.seek_drawable)
                minimumHeight = dp(10)
            }, LinearLayout.LayoutParams(dp(202), dp(10)).apply { topMargin = dp(12) })
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 0, 1f))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(transport(R.drawable.btn_pre_n, "Bài trước", 38) {
                    mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                })
                addView(transport(R.drawable.btn_play_n, "Phát / tạm dừng", 56) {
                    mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                }, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginStart = dp(22); marginEnd = dp(22) })
                addView(transport(R.drawable.btn_next_n, "Bài sau", 38) {
                    mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                })
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        return FrameLayout(this).apply {
            setBackgroundResource(R.drawable.music_bg_n)
            addView(column, frame(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP))
        }
    }

    private fun transport(iconRes: Int, label: String, sizeDp: Int, onClick: () -> Unit) =
        FrameLayout(this).apply {
            isClickable = true
            contentDescription = label
            setOnClickListener { onClick() }
            addView(glyph(iconRes, sizeDp), FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            ))
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

    // ---------------------------------------------------------------- card: radio

    /** za01_card_radio: FM frequency 44sp + MHz + prev/next. */
    private fun buildRadioCard(): View {
        val freq = TextView(this).apply {
            text = "--.-"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
            setTextColor(ink)
            includeFontPadding = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), 0, dp(18), 0)
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = "FM"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    letterSpacing = 0.16f
                    setTextColor(dim)
                })
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.BOTTOM
                    addView(freq)
                    addView(TextView(this@MainActivity).apply {
                        text = "MHz"
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                        setTextColor(dim)
                        setPadding(dp(8), 0, 0, dp(6))
                    })
                })
            })
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(transport(R.drawable.btn_pre_n, "Kênh trước", 32) { radioStep(false) })
            addView(transport(R.drawable.btn_next_n, "Kênh sau", 32) { radioStep(true) },
                LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(14) })
        }
        return FrameLayout(this).apply {
            setBackgroundResource(R.drawable.radio_bg_n)
            isClickable = true
            setOnClickListener { openPackage("com.hcn.autoradio", "Radio FM") }
            addView(content, frame(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP))
        }
    }

    private fun radioStep(next: Boolean) {
        // ponytail: no radio tuner API is exposed to apps; fall back to the transport keys the
        // vendor radio service listens for, and say so instead of pretending a station changed.
        mediaKey(if (next) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        toast("Radio do dịch vụ nhà máy điều khiển")
    }

    // ---------------------------------------------------------------- card: car status

    /** za01_card_carstatus: navi_bg_n + big speed + car image, gear/READY/ODO placeholders. */
    private fun buildCarStatusCard(): View {
        speedView = TextView(this).apply {
            text = "--"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 76f)
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
            setTextColor(ink)
            includeFontPadding = false
            // The car graphic fills the card, so the number needs its own plate to stay legible.
            setBackgroundResource(R.drawable.chip_bg)
            setPadding(dp(10), dp(2), dp(10), dp(6))
        }
        gearChips = listOf('P', 'R', 'N', 'D').map { g ->
            TextView(this).apply {
                text = g.toString()
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(dim)
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.chip_bg)
            }
        }
        readyView = TextView(this).apply {
            text = "READY"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(dim)
            setBackgroundResource(R.drawable.chip_bg)
            setPadding(dp(9), dp(4), dp(9), dp(4))
        }
        odoView = TextView(this).apply {
            text = "ODO -- km"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(dim)
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            addView(speedView)
            addView(TextView(this@MainActivity).apply {
                text = "km/h"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTextColor(dim)
                setPadding(dp(6), 0, 0, dp(10))
            })
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = "Số"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(dim)
                })
                gearChips.forEach { chip ->
                    addView(chip, LinearLayout.LayoutParams(dp(26), dp(22)).apply { marginStart = dp(5) })
                }
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) })
        }

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(readyView)
            addView(odoView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) })
            addView(TextView(this@MainActivity).apply {
                text = "CAN: --"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                setTextColor(Color.parseColor("#5E7A8C"))
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) })
        }

        return FrameLayout(this).apply {
            setBackgroundResource(R.drawable.navi_bg_n)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.navi_car)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, frame(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.BOTTOM))
            addView(topRow, frame(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START, dp(14), dp(6), dp(14), 0
            ))
            addView(bottomRow, frame(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START, dp(14), 0, dp(14), dp(8)
            ))
        }
    }

    // ---------------------------------------------------------------- card: dock rail

    /** za01_card_overlay_dock: collapsed left_bg rail, expands to leftopen_bg with more actions. */
    private fun buildDock(): FrameLayout = FrameLayout(this).also { fillDock(it) }

    private fun fillDock(rail: FrameLayout) {
        rail.removeAllViews()
        rail.setBackgroundResource(if (dockExpanded) R.drawable.leftopen_bg else R.drawable.left_bg)
        val items = if (dockExpanded) listOf(
            DockItem(R.drawable.leftopen_icon_navi_n, "Bản đồ") { openMaps() },
            DockItem(R.drawable.leftopen_icon_dvr_n, "Camera hành trình") {
                openPackage("com.hcn.dvr", "Camera hành trình")
            },
            DockItem(R.drawable.leftopen_icon_video_n, "Video") {
                openPackage("com.google.android.youtube", "YouTube")
            },
            DockItem(R.drawable.leftopen_icon_speed_n, "Tốc độ") { openMaps() },
            DockItem(R.drawable.leftopen_icon_youtube_n, "YouTube") {
                openPackage("com.google.android.youtube", "YouTube")
            },
            DockItem(R.drawable.leftopen_icon_more_n, "Thu gọn") { toggleDock() },
        ) else listOf(
            DockItem(R.drawable.left_icon_setting_n, "Cài đặt") {
                openPackage("com.android.settings", "Cài đặt")
            },
            DockItem(R.drawable.left_icon_navi_n, "Bản đồ") { openMaps() },
            DockItem(R.drawable.left_icon_apps_n, "Ứng dụng") { showOverlay(false) },
            DockItem(R.drawable.left_icon_more_n, "Mở rộng") { toggleDock() },
        )
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
        }
        items.forEach { item ->
            column.addView(FrameLayout(this).apply {
                isClickable = true
                contentDescription = item.label
                setOnClickListener { item.action() }
                addView(glyph(item.icon, 38), FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
                ))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        rail.addView(column, frame(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP
        ))
    }

    private fun toggleDock() {
        dockExpanded = !dockExpanded
        fillDock(dock)
    }

    // ---------------------------------------------------------------- app overlay

    private fun buildAppOverlay(): View {
        searchField = EditText(this).apply {
            hint = "Tìm ứng dụng"
            setTextColor(ink)
            setHintTextColor(dim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setBackgroundResource(R.drawable.chip_bg)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            inputType = InputType.TYPE_CLASS_TEXT
            maxLines = 1
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) =
                    filterApps(s?.toString().orEmpty())

                override fun afterTextChanged(s: Editable?) {}
            })
        }
        countView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(dim)
        }
        appAdapter = AppAdapter(allApps) { launch(it); hideOverlay() }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F202060C"))
            setPadding(dp(18), dp(10), dp(18), dp(10))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = "‹ Quay lại"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(dim)
                    setPadding(dp(4), dp(8), dp(12), dp(8))
                    isClickable = true
                    setOnClickListener { hideOverlay() }
                })
                addView(searchField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(countView, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(12) })
            })
            addView(RecyclerView(this@MainActivity).apply {
                layoutManager = GridLayoutManager(this@MainActivity, 6)
                adapter = appAdapter
                setPadding(0, dp(12), 0, 0)
                clipToPadding = false
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    private fun showOverlay(focusSearch: Boolean) {
        overlay.visibility = View.VISIBLE
        searchField.setText("")
        filterApps("")
        if (focusSearch) searchField.requestFocus() else searchField.clearFocus()
    }

    private fun hideOverlay() {
        overlay.visibility = View.GONE
    }

    private fun filterApps(q: String) {
        val query = q.trim().lowercase(Locale("vi", "VN"))
        val list = if (query.isEmpty()) allApps
        else allApps.filter { it.label.lowercase(Locale("vi", "VN")).contains(query) }
        appAdapter.submit(list)
        countView.text = "${list.size} ứng dụng"
    }

    // ---------------------------------------------------------------- rendering

    private fun updateClock() {
        if (::clockView.isInitialized) clockView.text = LocalDateTime.now().format(clockFormat)
    }

    private fun renderVehicle() {
        val s = vehicle.read()
        if (!::speedView.isInitialized) return
        speedView.text = s.speedKph?.toString() ?: "--"
        odoView.text = if (s.odoKm != null) "ODO ${s.odoKm} km" else "ODO -- km"
        readyView.text = if (s.ready == false) "OFF" else "READY"
        readyView.setTextColor(if (s.ready == true) accent else dim)
        gearChips.forEach { chip ->
            val on = s.gear != null && chip.text[0] == s.gear
            chip.setTextColor(if (on) accent else dim)
        }
    }

    // ---------------------------------------------------------------- weather + location

    private fun askForLocationOnce() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
            == PackageManager.PERMISSION_GRANTED
        ) {
            refreshWeather()
        } else {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 1)
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) refreshWeather()
    }

    /** Real fix -> city name + current temperature from open-meteo (free, no API key). */
    private fun refreshWeather() {
        if (weatherRequested) return
        weatherRequested = true
        Thread {
            val loc = try {
                val lm = getSystemService(LocationManager::class.java)
                lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            } catch (e: SecurityException) {
                null
            } ?: return@Thread

            val city = try {
                @Suppress("DEPRECATION")
                Geocoder(this, Locale("vi", "VN"))
                    .getFromLocation(loc.latitude, loc.longitude, 1)
                    ?.firstOrNull()
                    ?.locality
            } catch (e: Exception) {
                null
            }
            val temp = try {
                fetchTemperature(loc.latitude, loc.longitude)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                cityView.text = city ?: "—"
                tempView.text = temp?.let { "${it.roundToInt()}°C" } ?: "--°C"
            }
        }.start()
    }

    private fun fetchTemperature(lat: Double, lon: Double): Double? {
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true"
        )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 4000
        }
        return try {
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(body).getJSONObject("current_weather").getDouble("temperature")
        } finally {
            conn.disconnect()
        }
    }

    // ---------------------------------------------------------------- actions

    private fun mediaKey(code: Int) {
        val am = getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun openMaps() {
        open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")), "Google Maps")
    }

    private fun open(intent: Intent, what: String) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toast("Không mở được $what")
        } catch (e: SecurityException) {
            toast("Không có quyền mở $what")
        }
    }

    private fun openPackage(pkg: String, label: String) {
        val component = resolveComponent(pkg) ?: run {
            toast("Chưa cài $label")
            return
        }
        try {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)
            )
        } catch (e: ActivityNotFoundException) {
            toast("Không mở được $label")
        } catch (e: SecurityException) {
            toast("Không có quyền mở $label")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun glyph(res: Int, sizeDp: Int) = ImageView(this).apply {
        setImageResource(res)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    private fun launch(component: ComponentName) {
        try {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)
            )
        } catch (e: ActivityNotFoundException) {
            toast("Không mở được ${component.packageName}")
        } catch (e: SecurityException) {
            toast("Không có quyền mở ${component.packageName}")
        }
    }

    // ---------------------------------------------------------------- data

    private fun loadApps(hidden: Set<String>): List<AppEntry> {
        val pm = packageManager
        val collator = Collator.getInstance(Locale("vi", "VN")).apply { strength = Collator.PRIMARY }
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        // ponytail: no icon cache; the unit ships a few dozen packages and loadIcon is fast enough.
        return pm.queryIntentActivities(query, 0)
            .asSequence()
            .filter { it.activityInfo.packageName != packageName && it.activityInfo.packageName !in hidden }
            .map {
                val info = it.activityInfo
                AppEntry(
                    ComponentName(info.packageName, info.name),
                    it.loadLabel(pm).toString().ifBlank { info.packageName },
                    it.loadIcon(pm)
                )
            }
            .sortedWith(compareBy(collator) { it.label })
            .toList()
    }

    private fun resolveComponent(pkg: String): ComponentName? {
        if (pkg.isBlank()) return null
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val info = packageManager.queryIntentActivities(intent, 0).firstOrNull()?.activityInfo
            ?: return null
        return ComponentName(info.packageName, info.name)
    }

    private fun readStringArray(name: String): List<String> {
        val array = try {
            JSONArray(assets.open(name).bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            JSONArray()
        }
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
    }

    private class AppAdapter(
        private var items: List<AppEntry>,
        private val onClick: (ComponentName) -> Unit,
    ) : RecyclerView.Adapter<AppAdapter.Holder>() {

        class Holder(val cell: LinearLayout) : RecyclerView.ViewHolder(cell)

        fun submit(list: List<AppEntry>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.tile_bg)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(104)
                ).apply { bottomMargin = dp(12) }
            }
            val icon = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            }
            val label = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(Color.parseColor("#B6C2CF"))
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            cell.addView(icon)
            cell.addView(label)
            return Holder(cell)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            (holder.cell.getChildAt(0) as ImageView).setImageDrawable(item.icon)
            (holder.cell.getChildAt(1) as TextView).text = item.label
            holder.cell.setOnClickListener { onClick(item.component) }
        }

        override fun getItemCount() = items.size
    }
}
