package com.logistics.vehiclereport

import android.graphics.Typeface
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

    /** Opens the allotment for the plan on screen: each vehicle with its vendor, and the vendors that get vehicles. */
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
            // Only the vendors that get vehicles this time.
            val vendors = rows.filter { it.vendor.isNotBlank() }.groupingBy { it.vendor }.eachCount()
            for ((vendor, got) in vendors.entries.sortedByDescending { it.value }) {
                line(a.getString(R.string.allot_vendor_line, vendor, got, rows.size, (share.getValue(vendor) * 100).roundToInt()))
            }
        }
        line("")
        for (r in rows) {
            val s = r.slot
            if (s.spare) line(a.getString(R.string.allot_spare_line, r.number, s.size, s.stores), bold = true)
            else line(a.getString(R.string.allot_vehicle_line, r.number, s.size, s.volume), bold = true)
            if (!s.spare) line(s.stores, muted = true)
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
