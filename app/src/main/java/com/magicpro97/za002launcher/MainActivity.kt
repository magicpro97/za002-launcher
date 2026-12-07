package com.magicpro97.za002launcher

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import java.text.Collator
import java.util.Locale

/**
 * Home-screen replacement for the TMAS ZA002 (Android 10, 1600x720).
 *
 * Grid of launchable apps + fixed right dock of pinned shortcuts loaded from
 * assets/pinned.json. Hidden packages come from assets/hidden.json.
 */
class MainActivity : AppCompatActivity() {

    private data class AppEntry(val component: ComponentName, val label: String, val icon: Drawable)
    private data class PinnedItem(val component: ComponentName, val label: String, val icon: Drawable)

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val hidden = readStringArray("hidden.json").toSet()

        val grid = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, columns())
            adapter = AppAdapter(loadApps(hidden)) { launch(it) }
            setBackgroundColor(Color.BLACK)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            clipToPadding = false
        }

        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#15191E"))
            setPadding(dp(8), dp(12), dp(8), dp(12))
        }
        loadPinned().forEach { dock.addView(dockItem(it)) }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.BLACK)
            addView(grid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(
                ScrollView(this@MainActivity).apply { addView(dock) },
                LinearLayout.LayoutParams(dp(160), ViewGroup.LayoutParams.MATCH_PARENT)
            )
        }
        setContentView(root)
    }

    /** ~140dp cells in the space left of the 160dp dock, min 3 columns. */
    private fun columns(): Int {
        val dm = resources.displayMetrics
        val usable = dm.widthPixels - dp(168)
        return maxOf(3, usable / dp(140))
    }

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

    private fun loadPinned(): List<PinnedItem> {
        val pm = packageManager
        val out = ArrayList<PinnedItem>()
        val array = readJsonArray("pinned.json")
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val pkg = obj.optString("package")
            val activity = obj.optString("activity")
            if (pkg.isBlank() || activity.isBlank()) continue
            val component = ComponentName(pkg, activity)
            val info = try {
                pm.getActivityInfo(component, 0)
            } catch (e: PackageManager.NameNotFoundException) {
                continue // not installed on this unit: skip silently
            }
            out.add(PinnedItem(component, info.loadLabel(pm).toString(), info.loadIcon(pm)))
        }
        return out
    }

    private fun dockItem(item: PinnedItem): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(8), 0, dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { launch(item.component) }
        }
        column.addView(ImageView(this).apply {
            setImageDrawable(item.icon)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
        })
        column.addView(TextView(this).apply {
            text = item.label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        })
        return column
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
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(6), dp(12), dp(6), dp(12))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val icon = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(96))
            }
            val label = TextView(ctx).apply {
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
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
