package com.logistics.vehiclereport

import android.graphics.Typeface
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * Allotment: gives each planned vehicle a vendor. Vendors share the vehicles in proportion to how many
 * vehicles each has in the vehicle list (fleet share). Loads are taken in plan order, and each goes to the
 * vendor furthest below its share so far.
 */
object Allotment {

    data class Row(val number: Int, val load: PlanLoad, val vendor: String)

    /** Each vendor's share (0..1) of the fleet, from the vehicle list. Vehicles with no vendor are left out. */
    fun fleetShare(vehicles: List<DedicatedVehicle>, m: Masters): Map<String, Double> {
        val counts = LinkedHashMap<String, Int>()
        for (v in vehicles) {
            val written = v.transporter.trim()
            if (written.isBlank()) continue
            val name = m.resolveVendor(written, "", "", written)?.name?.trim()?.ifBlank { null } ?: written
            counts[name] = (counts[name] ?: 0) + 1
        }
        val total = counts.values.sum().toDouble()
        if (total <= 0.0) return emptyMap()
        return counts.mapValues { it.value / total }
    }

    /** Gives every load a vendor in plan order. With no vendors known, the vendor is left blank. */
    fun assign(loads: List<PlanLoad>, share: Map<String, Double>): List<Row> {
        if (share.isEmpty()) return loads.mapIndexed { i, l -> Row(i + 1, l, "") }
        val given = HashMap<String, Int>()
        share.keys.forEach { given[it] = 0 }
        return loads.mapIndexed { i, l ->
            val n = i + 1
            // Deficit: the loads a vendor should have by now (its share x loads so far), less the loads it has.
            val pick = share.keys.maxWith(
                compareBy<String> { share.getValue(it) * n - (given[it] ?: 0) }.thenByDescending { it }
            )
            given[pick] = (given[pick] ?: 0) + 1
            Row(n, l, pick)
        }
    }

    /** Opens the allotment for the plan on screen: each vehicle with its vendor, and each vendor's count against its share. */
    fun show(a: MainActivity, loads: List<PlanLoad>) {
        if (loads.isEmpty()) {
            android.widget.Toast.makeText(a, R.string.allot_no_plan, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val snapshot = a.loadSnapshot()
        val share = fleetShare(snapshot.vehicles, MasterData.get(a))
        val rows = assign(loads, share)
        val d = a.resources.displayMetrics.density
        fun dp(x: Int) = (x * d).toInt()

        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        fun line(t: String, bold: Boolean = false, muted: Boolean = false) {
            col.addView(TextView(a).apply {
                text = t
                textSize = if (bold) 16f else 14f
                if (bold) setTypeface(null, Typeface.BOLD)
                if (muted) setTextColor(Ui.color(a, R.color.muted))
                setPadding(0, dp(3), 0, dp(3))
            })
        }

        line(a.getString(R.string.allot_title), bold = true)
        line(a.getString(R.string.allot_help), muted = true)
        if (share.isEmpty()) {
            line(a.getString(R.string.allot_no_vendors), muted = true)
        } else {
            for ((vendor, s) in share.entries.sortedByDescending { it.value }) {
                val got = rows.count { it.vendor == vendor }
                line(a.getString(R.string.allot_vendor_line, vendor, got, rows.size, (s * 100).roundToInt()))
            }
        }
        line("")
        for (r in rows) {
            val stores = r.load.parts.joinToString(", ") { "${it.first.code} ${it.first.name}".trim() }
            val size = r.load.type?.name.orEmpty()
            val vol = r.load.volume.roundToInt()
            line(a.getString(R.string.allot_vehicle_line, r.number, size, vol), bold = true)
            line(stores, muted = true)
            line(if (r.vendor.isBlank()) a.getString(R.string.allot_no_vendor) else r.vendor)
            col.addView(android.view.View(a).apply {
                setBackgroundColor(Ui.color(a, R.color.line))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
            })
        }

        val dialog = BottomSheetDialog(a)
        dialog.setContentView(ScrollView(a).apply { addView(col) })
        dialog.show()
    }
}
