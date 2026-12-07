package com.magicpro97.za002launcher

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import java.text.Collator
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Home-screen replacement for the TMAS ZA002 (1600x720 landscape).
 *
 * Two screens in one activity:
 *  - Home: clock/date top bar, fixed 6x2 tile grid from assets/home.json, right
 *    dock ("GHIM") of pinned shortcuts from assets/pinned.json.
 *  - Drawer: every ACTION_MAIN+CATEGORY_LAUNCHER app minus assets/hidden.json,
 *    sorted with a Vietnamese Collator. Opened by the last tile, BACK returns home.
 */
class MainActivity : AppCompatActivity() {

    private data class AppEntry(val component: ComponentName, val label: String, val icon: Drawable)
    private data class PinEntry(val component: ComponentName, val label: String, val icon: Drawable)
    private data class Tile(
        val component: ComponentName?,
        val label: String,
        val icon: Drawable?,
        val drawer: Boolean = false,
    )

    private lateinit var drawerView: View
    private lateinit var clockView: TextView
    private lateinit var dateView: TextView
    private var onDrawer = false

    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            updateClock()
            ticker.postDelayed(this, 30_000)
        }
    }

    private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
    private val dateFormat =
        DateTimeFormatter.ofPattern("EEEE, d 'tháng' M", Locale.forLanguageTag("vi-VN"))

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun color(hex: String) = Color.parseColor(hex)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The screen is the whole dashboard: no status/nav bars.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val hidden = readStringArray("hidden.json").toSet()

        drawerView = buildDrawer(hidden).apply { visibility = View.GONE }

        val root = FrameLayout(this).apply { setBackgroundColor(color("#0b0f14")) }
        root.addView(
            buildHome(hidden),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            drawerView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)

        ticker.post(tick)
    }

    override fun onResume() {
        super.onResume()
        updateClock()
    }

    override fun onDestroy() {
        ticker.removeCallbacks(tick)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (onDrawer) showHome() else super.onBackPressed()
    }

    // ---------------------------------------------------------------- home

    private fun buildHome(hidden: Set<String>): View {
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color("#121a24"))
            setPadding(dp(26), dp(22), dp(26), dp(16))
        }
        left.addView(buildTopbar())
        left.addView(
            buildGrid(hidden),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        )

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(color("#0b0f14"))
        }
        row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        row.addView(
            buildDock(),
            LinearLayout.LayoutParams(dp(176), ViewGroup.LayoutParams.MATCH_PARENT)
        )
        return row
    }

    private fun buildTopbar(): View {
        clockView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            setTextColor(color("#e6edf3"))
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        dateView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(color("#8b98a8"))
        }
        val timeColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(clockView)
            addView(dateView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) })
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(timeColumn)
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, dp(1), 1f))
            // ponytail: no weather source on the unit, so no temperature pill; add one when an API exists.
            addView(pill("Nhạc"))
            addView(pill("4G"))
        }
    }

    private fun pill(text: String) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(color("#8b98a8"))
        setBackgroundResource(R.drawable.pill_bg)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(10) }
    }

    /** Fixed 6x2 geometry: a missing package leaves its slot blank, never reflows the grid. */
    private fun buildGrid(hidden: Set<String>): View {
        val tiles = loadTiles(hidden)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (r in 0 until 2) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until 6) {
                val tile = tiles.getOrNull(r * 6 + c)
                val cell = if (tile == null || (!tile.drawer && tile.component == null)) {
                    View(this) // empty slot: invisible, keeps the 6x2 layout
                } else {
                    tileView(tile)
                }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(112), 1f).apply {
                    if (c < 5) marginEnd = dp(14)
                })
            }
            grid.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (r > 0) topMargin = dp(14) })
        }
        return grid
    }

    private fun tileView(tile: Tile): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.tile_bg)
        setPadding(dp(6), 0, dp(6), 0)
        addView(ImageView(this@MainActivity).apply {
            setImageDrawable(tile.icon)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        })
        addView(TextView(this@MainActivity).apply {
            text = tile.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(color("#b6c2cf"))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(9) }
        })
        isClickable = true
        isFocusable = true
        setOnClickListener {
            if (tile.drawer) showDrawer() else launch(tile.component!!)
        }
    }

    private fun loadTiles(hidden: Set<String>): List<Tile?> {
        val pm = packageManager
        val array = readJsonArray("home.json")
        val out = ArrayList<Tile?>(12)
        for (i in 0 until minOf(array.length(), 12)) {
            val obj = array.optJSONObject(i)
            if (obj == null) {
                out.add(null)
                continue
            }
            val label = obj.optString("label")
            if (obj.optBoolean("drawer")) {
                out.add(Tile(null, label, null, drawer = true))
                continue
            }
            val pkg = obj.optString("package")
            val component = if (pkg.isBlank() || pkg in hidden) null
            else resolveComponent(pkg, obj.optString("activity"))
            out.add(
                if (component == null) null
                else Tile(component, label.ifBlank { pkg }, pm.getActivityInfo(component, 0).loadIcon(pm))
            )
        }
        while (out.size < 12) out.add(null)
        return out
    }

    // ---------------------------------------------------------------- dock

    private fun buildDock(): View {
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundResource(R.drawable.dock_bg)
            setPadding(dp(12), dp(18), dp(12), dp(18))
        }
        dock.addView(TextView(this).apply {
            text = "GHIM"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            letterSpacing = 0.16f
            setTextColor(color("#61707f"))
        })
        loadPins().forEach { dock.addView(pinView(it)) }
        dock.addView(View(this).apply {
            setBackgroundColor(color("#1c2531"))
            layoutParams = LinearLayout.LayoutParams(dp(120), dp(1)).apply { topMargin = dp(10) }
        })
        dock.addView(TextView(this).apply {
            text = "＋ thêm ghim"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(color("#4d5b6a"))
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.pin_empty_bg)
            layoutParams = LinearLayout.LayoutParams(dp(150), dp(78)).apply { topMargin = dp(10) }
        })

        // ponytail: dock scrolls so a longer pinned list never clips; no drag/reorder.
        return ScrollView(this).apply {
            setBackgroundColor(color("#0f1620"))
            isFillViewport = true
            addView(dock)
        }
    }

    private fun pinView(pin: PinEntry): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.pin_bg)
        isClickable = true
        isFocusable = true
        setOnClickListener { launch(pin.component) }
        addView(ImageView(this@MainActivity).apply {
            setImageDrawable(pin.icon)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
        })
        addView(TextView(this@MainActivity).apply {
            text = pin.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(color("#b6c2cf"))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        })
        layoutParams = LinearLayout.LayoutParams(dp(150), dp(78)).apply { topMargin = dp(12) }
    }

    private fun loadPins(): List<PinEntry> {
        val pm = packageManager
        val out = ArrayList<PinEntry>()
        val array = readJsonArray("pinned.json")
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val component = resolveComponent(obj.optString("package"), obj.optString("activity"))
                ?: continue // not installed on this unit: skip silently
            val info = pm.getActivityInfo(component, 0)
            out.add(PinEntry(component, info.loadLabel(pm).toString(), info.loadIcon(pm)))
        }
        return out
    }

    // ---------------------------------------------------------------- drawer

    private fun buildDrawer(hidden: Set<String>): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color("#0b0f14"))
            setPadding(dp(26), dp(16), dp(26), dp(16))
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "‹  Quay lại"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(color("#8b98a8"))
                setPadding(dp(8), dp(8), dp(8), dp(8))
                isClickable = true
                setOnClickListener { showHome() }
            })
            addView(TextView(this@MainActivity).apply {
                text = "Tất cả ứng dụng"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTextColor(color("#e6edf3"))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(14) }
            })
        })
        root.addView(RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 6)
            adapter = AppAdapter(loadApps(hidden)) { launch(it) }
            setPadding(0, dp(18), 0, 0)
            clipToPadding = false
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun showDrawer() {
        onDrawer = true
        drawerView.visibility = View.VISIBLE
    }

    private fun showHome() {
        onDrawer = false
        drawerView.visibility = View.GONE
    }

    // ---------------------------------------------------------------- data

    private fun loadApps(hidden: Set<String>): List<AppEntry> {
        val pm = packageManager
        val collator = Collator.getInstance(Locale("vi", "VN")).apply { strength = Collator.PRIMARY }
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        // ponytail: no custom icon cache; packages are few and loadIcon is fast enough here.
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

    /** Resolve `activity` or, when blank, the package's first launcher activity. */
    private fun resolveComponent(pkg: String, activity: String): ComponentName? {
        if (pkg.isBlank()) return null
        val pm = packageManager
        if (activity.isNotBlank()) {
            val component = ComponentName(pkg, activity)
            return try {
                pm.getActivityInfo(component, 0)
                component
            } catch (e: PackageManager.NameNotFoundException) {
                null
            }
        }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val info = pm.queryIntentActivities(intent, 0).firstOrNull()?.activityInfo ?: return null
        return ComponentName(info.packageName, info.name)
    }

    private fun launch(component: ComponentName) {
        try {
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component)
            )
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Cannot open ${component.packageName}", Toast.LENGTH_SHORT).show()
        } catch (e: SecurityException) {
            Toast.makeText(this, "Not allowed: ${component.packageName}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateClock() {
        val now = LocalDateTime.now()
        if (::clockView.isInitialized) clockView.text = now.format(clockFormat)
        if (::dateView.isInitialized) dateView.text = now.format(dateFormat)
    }

    private fun readJsonArray(name: String): JSONArray = try {
        JSONArray(assets.open(name).bufferedReader().use { it.readText() })
    } catch (e: Exception) {
        JSONArray() // missing or malformed asset: behave as empty
    }

    private fun readStringArray(name: String): List<String> {
        val array = readJsonArray(name)
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
    }

    private class AppAdapter(
        private val items: List<AppEntry>,
        private val onClick: (ComponentName) -> Unit,
    ) : RecyclerView.Adapter<AppAdapter.Holder>() {

        class Holder(val cell: LinearLayout) : RecyclerView.ViewHolder(cell)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.tile_bg)
                setPadding(dp(6), 0, dp(6), 0)
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(112)
                ).apply { bottomMargin = dp(14) }
            }
            val icon = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            }
            val label = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(Color.parseColor("#b6c2cf"))
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(9) }
            }
            cell.addView(icon)
            cell.addView(label)
            return Holder(cell)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            val icon = holder.cell.getChildAt(0) as ImageView
            val label = holder.cell.getChildAt(1) as TextView
            icon.setImageDrawable(item.icon)
            label.text = item.label
            holder.cell.setOnClickListener { onClick(item.component) }
        }

        override fun getItemCount() = items.size
    }
}
