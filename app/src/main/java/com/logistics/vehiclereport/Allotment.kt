package com.logistics.vehiclereport

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * Allotment: gives each vehicle of the plan a vendor. Every store also gets one spare vehicle (same size as its
 * load). Vendors share the vehicles in proportion to the vehicles each one actually gave in the last 7 days
 * (WhatsApp posts). Vehicles are taken in plan order, and each goes to the vendor furthest below its share so far.
 */
object Allotment {

    /** One vehicle to allot: a planned load, or a spare for a store. */
    data class Slot(val size: String, val volume: Int, val stores: String, val spare: Boolean)

    data class Row(val number: Int, val slot: Slot, val vendor: String)

    private fun vendorName(written: String, m: Masters): String =
        m.resolveVendor(written, "", "", written)?.name?.trim()?.ifBlank { null } ?: written

    /** Spelling does not count: "Saikiran" and "SAI KIRAN" are one vendor. */
    private fun vendorKey(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Each vendor's share (0..1) of the vehicles it gave in the last 7 days, counting each vehicle once.
     * With no posts in that time, the vendors written in the vehicle list are used instead.
     */
    fun vendorShare(records: List<VehicleRecord>, vehicles: List<DedicatedVehicle>, m: Masters, now: Long): Map<String, Double> {
        val since = now - 7 * ReportBuilder.DAY_MS
        val given = LinkedHashMap<String, MutableSet<String>>()
        val names = HashMap<String, String>()
        fun add(written: String, vehicle: String) {
            val name = vendorName(written, m)
            val key = vendorKey(name)
            names.putIfAbsent(key, name)
            given.getOrPut(key) { LinkedHashSet() }.add(vehicle)
        }
        for (r in records) {
            val written = r.vendor.trim()
            if (r.time < since || written.isBlank()) continue
            add(written, r.vehicle)
        }
        if (given.isEmpty()) {
            for (v in vehicles) {
                val written = v.transporter.trim()
                if (written.isBlank()) continue
                add(written, v.number)
            }
        }
        val total = given.values.sumOf { it.size }.toDouble()
        if (total <= 0.0) return emptyMap()
        return given.entries.associate { (key, set) -> names.getValue(key) to set.size / total }
    }

    /** Every planned load, then one spare per store (the store's size is that of its first load). */
    fun slots(loads: List<PlanLoad>): List<Slot> {
        val out = ArrayList<Slot>()
        for (l in loads) {
            out += Slot(l.type?.name.orEmpty(), l.volume.roundToInt(),
                l.parts.joinToString(", ") { "${it.first.code} ${it.first.name}".trim() }, spare = false)
        }
        val seen = HashSet<String>()
        for (l in loads) for ((st, _) in l.parts) {
            if (!seen.add(st.code)) continue
            out += Slot(l.type?.name.orEmpty(), 0, "${st.code} ${st.name}".trim(), spare = true)
        }
        return out
    }

    /** Gives every vehicle a vendor in order. With no vendors known, the vendor is left blank. */
    fun assign(slots: List<Slot>, share: Map<String, Double>): List<Row> {
        if (share.isEmpty()) return slots.mapIndexed { i, s -> Row(i + 1, s, "") }
        val given = HashMap<String, Int>()
        share.keys.forEach { given[it] = 0 }
        return slots.mapIndexed { i, s ->
            val n = i + 1
            // Deficit: the vehicles a vendor should have by now (its share x vehicles so far), less the ones it has.
            val pick = share.keys.maxWith(
                compareBy<String> { share.getValue(it) * n - (given[it] ?: 0) }.thenByDescending { it }
            )
            given[pick] = (given[pick] ?: 0) + 1
            Row(n, s, pick)
        }
    }

    // Colours follow the Plan screen: white cards, cream for the day store, teal for numbers and bars.
    private val PAGE = Color.parseColor("#F4F8F7")
    private val WHITE = Color.WHITE
    private val CREAM = Color.parseColor("#FDF6E3")
    private val INK = Color.parseColor("#1B2A2A")
    private val MUTED = Color.parseColor("#6B7C7A")
    private val TEAL = Color.parseColor("#2F6B63")
    private val MINT = Color.parseColor("#EAF4F2")
    private val CHIP = Color.parseColor("#EEF5F4")
    private val TRACK = Color.parseColor("#E3ECEA")
    private val LINE = Color.parseColor("#DCE6E4")
    private val AMBER = Color.parseColor("#FFE27A")
    private val AMBER_TEXT = Color.parseColor("#8A6A00")
    private val GREEN_TINT = Color.parseColor("#DFF5E6")
    private val GREEN_TEXT = Color.parseColor("#1E7A45")
    private val RED_TINT = Color.parseColor("#FDE3E0")
    private val RED_TEXT = Color.parseColor("#B3261E")

    /** Opens the allotment for the plan on screen: vendor summary, then one card per vehicle. */
    fun show(a: MainActivity, loads: List<PlanLoad>) {
        if (loads.isEmpty()) {
            android.widget.Toast.makeText(a, R.string.allot_no_plan, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val snapshot = a.loadSnapshot()
        val share = vendorShare(snapshot.records, snapshot.vehicles, MasterData.get(a), System.currentTimeMillis())
        val rows = assign(slots(loads), share)
        val d = a.resources.displayMetrics.density
        fun dp(x: Int) = (x * d).toInt()
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

        fun box(fill: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            if (stroke != 0) setStroke(dp(1), stroke)
        }
        fun label(t: String, sp: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
            this.text = t
            textSize = sp
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }
        fun pill(t: String, fill: Int, fg: Int) = label(t, 12f, fg, bold = true).apply {
            background = box(fill, 20)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        fun vbox() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun hbox() = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun spaced(v: View, below: Int): View {
            v.layoutParams = LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(below) }
            return v
        }
        fun bar(fraction: Float, color: Int) = hbox().apply {
            background = box(TRACK, 4)
            val f = fraction.coerceIn(0f, 1f)
            addView(View(a).apply { background = box(color, 4) },
                LinearLayout.LayoutParams(0, dp(6), maxOf(f, 0.001f)))
            addView(View(a), LinearLayout.LayoutParams(0, dp(6), 1f - f))
        }

        val col = vbox().apply { setPadding(dp(16), dp(16), dp(16), dp(24)) }
        col.addView(label(a.getString(R.string.allot_title), 20f, INK, bold = true))
        col.addView(spaced(label(a.getString(R.string.allot_help), 13f, MUTED), 14))

        // Vendor summary: only the vendors that get vehicles this time.
        if (share.isEmpty()) {
            col.addView(spaced(label(a.getString(R.string.allot_no_vendors), 13f, MUTED), 10))
        } else {
            val got = rows.filter { it.vendor.isNotBlank() }.groupingBy { it.vendor }.eachCount()
            val card = vbox().apply {
                background = box(MINT, 16)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            for ((vendor, n) in got.entries.sortedByDescending { it.value }) {
                val pct = (share.getValue(vendor) * 100).roundToInt()
                card.addView(hbox().apply {
                    addView(vbox().apply {
                        addView(label(vendor, 15f, INK, bold = true))
                        addView(label("$n of ${rows.size} vehicles today · $pct% of last 7 days", 12f, MUTED))
                    }, LinearLayout.LayoutParams(0, wrap, 1f))
                    addView(label("$n", 22f, TEAL, bold = true))
                })
                card.addView(spaced(bar(n.toFloat() / rows.size, TEAL), 10))
            }
            col.addView(spaced(card, 14))
        }

        // One card per vehicle: number, store(s), size and load chips, and the vendor on the right.
        for (r in rows) {
            val s = r.slot
            val card = hbox().apply {
                background = box(if (s.spare) CREAM else WHITE, 16, LINE)
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            card.addView(label("${r.number}", 15f, TEAL, bold = true).apply {
                gravity = Gravity.CENTER
                background = box(MINT, 22)
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })

            val body = vbox()
            body.addView(label(s.stores, 15f, INK, bold = true))
            body.addView(hbox().apply {
                if (s.size.isNotBlank()) {
                    addView(pill(s.size, CHIP, TEAL), LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(6) })
                }
                if (s.spare) {
                    addView(pill("Spare", AMBER, AMBER_TEXT), LinearLayout.LayoutParams(wrap, wrap))
                } else {
                    addView(pill("Load ${s.volume}", CHIP, TEAL), LinearLayout.LayoutParams(wrap, wrap))
                }
            }.also { it.layoutParams = LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) } })
            card.addView(body, LinearLayout.LayoutParams(0, wrap, 1f))

            val vendorPill = if (r.vendor.isBlank()) pill(a.getString(R.string.allot_no_vendor), RED_TINT, RED_TEXT)
            else pill(r.vendor, GREEN_TINT, GREEN_TEXT)
            vendorPill.maxWidth = dp(130)
            card.addView(vendorPill, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(8) })

            col.addView(spaced(card, 10))
        }

        val dialog = BottomSheetDialog(a)
        dialog.setContentView(ScrollView(a).apply {
            setBackgroundColor(PAGE)
            addView(col)
        })
        dialog.show()
    }
}
