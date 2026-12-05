package com.logistics.vehiclereport

import android.content.res.ColorStateList
import android.net.Uri
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Plan tab: the day's vehicle request sheet (photos or the Excel file) turned into vehicles by volume.
 * Each store gets the smallest vehicle that carries it (full loads of the biggest first), small stores share a
 * vehicle only with stores nearby or on that vehicle's way from the DC (store places from the phone's map search),
 * and vehicles can be clubbed or split by hand.
 */
class PlanTab(private val a: MainActivity, root: View) {
    private val heroLabel: TextView = root.findViewById(R.id.planHeroLabel)
    private val vehiclesText: TextView = root.findViewById(R.id.planVehicles)
    private val sheetText: TextView = root.findViewById(R.id.planSheet)
    private val tilesBox: LinearLayout = root.findViewById(R.id.planTiles)
    private val heroText: TextView = root.findViewById(R.id.planHeroText)
    private val typeChips: ChipGroup = root.findViewById(R.id.planTypes)
    private val clubSwitch: MaterialSwitch = root.findViewById(R.id.planClubSwitch)
    private val clubText: TextView = root.findViewById(R.id.planClubText)
    private val geoText: TextView = root.findViewById(R.id.planGeo)
    private val source: TextView = root.findViewById(R.id.planSource)
    private val selectBar: View = root.findViewById(R.id.planSelectBar)
    private val selectText: TextView = root.findViewById(R.id.planSelectText)
    private val empty: TextView = root.findViewById(R.id.planEmpty)
    private val list: LinearLayout = root.findViewById(R.id.planList)
    private val mapCard: View = root.findViewById(R.id.planMapCard)
    private val mapText: TextView = root.findViewById(R.id.planMapText)
    private val mapBox: android.widget.FrameLayout = root.findViewById(R.id.planMapBox)
    /** Made the first time there is something to pin (the map library loads only then). */
    private var map: org.osmdroid.views.MapView? = null
    /** Vehicles picked (long-press) to club by hand: positions in the plan. */
    private val selected = LinkedHashSet<Int>()
    /** "Club by hand" is on: a tap picks a vehicle (2 at a time). */
    private var selectMode = false
    private val selectModeBtn: MaterialButton = root.findViewById(R.id.planSelectMode)
    private val clubToBtn: MaterialButton = root.findViewById(R.id.planSelectClubTo)
    private val clubBtn: MaterialButton = root.findViewById(R.id.planSelectClub)
    private var result: PlanResult? = null
    private var dcPlace: LatLon? = null
    private var places: Map<String, LatLon> = emptyMap()
    private val zoneBar: View = root.findViewById(R.id.planZoneBar)
    private val zoneChips: ChipGroup = root.findViewById(R.id.planZoneChips)
    private val zoneText: TextView = root.findViewById(R.id.planZoneText)
    private val zoneChip = mapOf<Zone?, com.google.android.material.chip.Chip>(
        null to root.findViewById<com.google.android.material.chip.Chip>(R.id.zoneAll), Zone.LOCAL to root.findViewById<com.google.android.material.chip.Chip>(R.id.zoneLocal),
        Zone.NON_LOCAL to root.findViewById<com.google.android.material.chip.Chip>(R.id.zoneNonLocal), Zone.UPCOUNTRY to root.findViewById<com.google.android.material.chip.Chip>(R.id.zoneUpcountry),
        Zone.UNKNOWN to root.findViewById<com.google.android.material.chip.Chip>(R.id.zoneUnknown)
    )
    /** Local / Non-local / Upcountry of each store (by code), and the filter chosen (null = all). */
    private var zones: Map<String, Zone> = emptyMap()
    private var zoneFilter: Zone? = null
    /** Shown so far: the vehicles in the chosen zone, with their numbers on the whole plan. */
    private var shown: List<IndexedValue<PlanLoad>> = emptyList()

    /** Quick store search above the vehicle list: store code, name or city. */
    private var storeQuery = ""
    private val searchBox: View by lazy {
        val d = a.resources.displayMetrics.density
        val l = TextInputLayout(a, null, com.google.android.material.R.attr.textInputOutlinedStyle).apply {
            hint = a.getString(R.string.plan_search_hint)
            endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
            setStartIconDrawable(R.drawable.ic_search)
        }
        val e = TextInputEditText(l.context).apply { setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT }
        l.addView(e)
        val search = Runnable { refresh() }
        e.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                storeQuery = s?.toString()?.trim()?.lowercase().orEmpty()
                list.removeCallbacks(search); list.postDelayed(search, 250)
            }
        })
        (list.parent as android.view.ViewGroup).let { p ->
            p.addView(l, p.indexOfChild(list), android.view.ViewGroup.MarginLayoutParams(-1, -2).apply {
                marginStart = (16 * d).toInt(); marginEnd = (16 * d).toInt(); topMargin = (10 * d).toInt()
            })
        }
        l
    }

    private fun matches(l: PlanLoad): Boolean = storeQuery.isEmpty() || l.parts.any { (s, _) ->
        listOf(s.code, s.shownName, s.name, s.city, s.region).any { it.lowercase().contains(storeQuery) }
    }

    init {
        root.findViewById<View>(R.id.planPhoto).setOnClickListener { a.addPlanPhotos() }
        root.findViewById<View>(R.id.planExcel).setOnClickListener { a.pickPlanExcel() }
        root.findViewById<View>(R.id.planSizes).setOnClickListener { editSizes() }
        root.findViewById<View>(R.id.planExport).setOnClickListener { export() }
        root.findViewById<View>(R.id.planAllotment).setOnClickListener { Allotment.show(a, result?.loads.orEmpty()) }
        root.findViewById<View>(R.id.planClubExport).setOnClickListener { exportClubbing() }
        root.findViewById<View>(R.id.planClear).setOnClickListener {
            MaterialAlertDialogBuilder(a)
                .setTitle(R.string.plan_new_title)
                .setMessage(R.string.plan_new_message)
                .setPositiveButton(R.string.plan_new) { _, _ -> PlanData.clear(a); selected.clear(); refresh() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        clubSwitch.isChecked = PlanData.autoClub(a)
        clubSwitch.setOnCheckedChangeListener { _, on -> PlanData.setAutoClub(a, on); selected.clear(); refresh() }
        root.findViewById<View>(R.id.planReshuffle).setOnClickListener { reshuffle() }
        root.findViewById<View>(R.id.planReclub).setOnClickListener { reclub() }
        root.findViewById<View>(R.id.planSelectCancel).setOnClickListener { selected.clear(); setSelectMode(false) }
        selectModeBtn.setOnClickListener { setSelectMode(!selectMode) }
        clubToBtn.setOnClickListener { clubTo() }
        root.findViewById<View>(R.id.planSelectClub).setOnClickListener { clubSelected() }
        val d = a.resources.displayMetrics.density
        androidx.core.content.ContextCompat.getDrawable(a, R.drawable.ic_route)?.mutate()?.let {
            it.setTint(Ui.color(a, R.color.emerald)); it.setBounds(0, 0, (16 * d).toInt(), (16 * d).toInt())
            geoText.setCompoundDrawablesRelative(it, null, null, null)
        }
        geoText.setOnClickListener { editMap() }
        root.findViewById<View>(R.id.planMapExpand).setOnClickListener {
            PlanMap.openFull(a, shownResult(), places, dcPlace, mapLabels(), shown.map { it.index + 1 })
        }
        zoneFilter = PlanData.zoneFilter(a)
        (zoneChip[zoneFilter] ?: zoneChip.getValue(null)).isChecked = true
        zoneChips.setOnCheckedStateChangeListener { _, ids ->
            val z = zoneChip.entries.firstOrNull { it.value.id == ids.firstOrNull() }?.key
            if (z != zoneFilter) { zoneFilter = z; PlanData.setZoneFilter(a, z); selected.clear(); refresh() }
        }
        zoneText.setOnClickListener { editZones() }
        refresh()
    }

    /** 1070 -> "1070", 878.185 -> "878.2", 23.58 -> "23.58" */
    private fun vol(v: Double): String = when {
        abs(v - Math.round(v)) < 0.005 -> Math.round(v).toString()
        v >= 100 -> "%.1f".format(Locale.US, v)
        else -> "%.2f".format(Locale.US, v).trimEnd('0').trimEnd('.')
    }
    private fun pct(f: Double) = "${Math.round(f * 100)}%"
    private fun km(v: Double) = Math.round(v).toString()

    /** The store's town for the city totals: the store list's city, else the store's name. */
    private fun cityOf(s: PlanStop) = s.city.trim().ifBlank { s.shownName.trim() }.replaceFirstChar { it.uppercase() }

    /** The day's plan with clubbing mix [shuffle] (0 = best), and the options it was worked out with. */
    private fun planWith(shuffle: Int): Triple<PlanResult, VehiclePlanner.Options, List<PlanStop>> {
        val plan = PlanData.load(a)
        val stops = PlanData.withPlaces(a, plan.stops)
        val opts = PlanData.options(a, plan)
        zones = PlanData.zones(a, stops, opts.places, opts.dc)
        // Small Upcountry / Local stores (below the zone's minimum volume) get no vehicle of their own: they ride on
        // another vehicle going their way when one fits, else they are held back today.
        val minClub = PlanData.clubBelow(a)
        val forcedCodes = PlanData.forced(a)
        // Only stores below the "Club stores above" volume are held (the club volume decides; the zone minimums and the
        // sheet's 0 do not hold a store at or above it).
        fun belowClub(code: String) = minClub <= 0 || stops.any { it.code == code && it.volume < minClub - 1e-6 }
        val small = DispatchZone.held(stops, zones, { PlanData.zoneMin(a, it) }, forcedCodes).filter { belowClub(it) }.toSet()
        val upcountry = zones.filterValues { it == Zone.UPCOUNTRY }.keys
        // Stores below the "Club stores above" volume are held today: no vehicle of their own, and no clubbing.
        // Stores you forced to a vehicle are not held.
        // Held back: below the club volume (not forced), or whose vehicle was cancelled today (not forced either).
        val cancelled = PlanData.cancelled(a) - forcedCodes
        val heldByClub = stops.filter { s -> s.code in cancelled || (minClub > 0 && s.volume < minClub - 1e-6 && s.code !in forcedCodes) }
        val heldCodes = heldByClub.map { it.code }.toSet()
        // At or above the club volume a sheet 0 is not a reason to ride along or be held: the store gets its own vehicle.
        val planStops = stops.filter { it.code !in heldCodes }
            .map { if (minClub > 0 && it.volume >= minClub - 1e-6 && it.sheetVehicles == 0) it.copy(sheetVehicles = null) else it }
        // When the sheet's own Vehicle column was read for every store, the plan follows it (own vehicles, 0 = rides along); a big store's small leftover is held.
        val r = VehiclePlanner.plan(planStops, VehiclePlanner.followSheet(planStops,
            opts.copy(upcountry = upcountry, upcountryType = PlanData.upcountryType(a), upcountryExtra = PlanData.upcountryExtra(a),
                bufferFor = zones.mapNotNull { (code, z) -> PlanData.zoneBuffer(a, z).takeIf { it > 0 && (z == Zone.UPCOUNTRY || z == Zone.LOCAL) }?.let { code to it } }.toMap(),
                upcountryMaxStops = PlanData.upcountryMaxStops(a),
                nightStores = stops.map { it.code }.filter { StoreShift.isNight(a, it) }.toSet(),
                sameCityOnly = PlanData.sameCityOnly(a),
                restBelow = stops.mapNotNull { s ->
                    if (s.code in PlanData.forced(a) || !belowClub(s.code)) null
                    else zones[s.code]?.let { z -> PlanData.zoneMin(a, z).takeIf { it > 0 }?.let { s.code to it } }
                }.toMap(),
                rideOnly = small, shuffle = shuffle)))
        // Order of the cards: regions with the most volume first; in each, clubbed vehicles first, then the higher volume on top.
        val regionVol = r.loads.groupBy { it.cluster }.mapValues { e -> e.value.sumOf { it.volume } }
        val ordered = r.loads.sortedWith(compareByDescending<PlanLoad> { regionVol[it.cluster] ?: 0.0 }.thenBy { it.cluster }
            .thenByDescending { it.clubbed }.thenByDescending { it.volume })
        return Triple(r.copy(loads = ordered, held = r.held + heldByClub), opts, stops)
    }

    /** Which stores share each vehicle (to tell one clubbing mix from another). */
    private fun mixOf(r: PlanResult) = r.loads.filter { it.clubbed }.map { it.codes.sorted().joinToString(",") }.sorted()

    /**
     * Reshuffle: the next clubbing mix that is different from the one shown and needs no more vehicles than the best
     * one (same rules: nearby / on the way, fits one vehicle, most stores per vehicle). Back to the best when none is left.
     */
    private fun reshuffle() {
        val now = PlanData.shuffle(a)
        val shown = planWith(now).first
        val best = if (now == 0) shown else planWith(0).first
        val seen = mixOf(shown)
        var pick = 0
        for (k in now + 1..now + 25) {
            val r = planWith(k).first
            if (r.vehicles <= best.vehicles && mixOf(r) != seen) { pick = k; break }
        }
        PlanData.setShuffle(a, pick)
        selected.clear(); refresh()
        val r = result
        if (pick == 0) Toast.makeText(a, R.string.plan_reshuffle_none, Toast.LENGTH_LONG).show()
        else if (r != null) Toast.makeText(a, a.getString(R.string.plan_reshuffle_done, pick, r.vehicles, r.loads.count { it.clubbed }), Toast.LENGTH_SHORT).show()
    }

    /** Refresh: hand-made clubs and splits cleared, the best auto clubbing worked out again (asks first when there are any). */
    private fun reclub() {
        fun go() {
            val plan = PlanData.load(a)
            PlanData.save(a, plan.copy(clubs = emptyList(), noClub = emptySet()))
            PlanData.setShuffle(a, 0)
            if (!PlanData.autoClub(a)) { PlanData.setAutoClub(a, true); clubSwitch.isChecked = true }
            selected.clear(); refresh()
            result?.let { Toast.makeText(a, a.getString(R.string.plan_reclub_done, it.vehicles, it.loads.count { l -> l.clubbed }), Toast.LENGTH_SHORT).show() }
        }
        val plan = PlanData.load(a)
        if (plan.clubs.isEmpty() && plan.noClub.isEmpty()) { go(); return }
        MaterialAlertDialogBuilder(a)
            .setTitle(R.string.plan_reclub_title)
            .setMessage(R.string.plan_reclub_message)
            .setPositiveButton(R.string.plan_reclub) { _, _ -> go() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private var refreshGen = 0
    /** Load cards drawn at once (all of them at once hung the screen); "Show more" adds 12. */
    private var planLimit = 12
    private val loadingShow = Runnable {
        list.removeAllViews()
        val d = a.resources.displayMetrics.density
        list.addView(TextView(a).apply {
            text = "Loading…"
            setTextColor(Ui.color(a, R.color.muted)); textSize = 14f
            gravity = android.view.Gravity.CENTER
            setPadding((20 * d).toInt(), (40 * d).toInt(), (20 * d).toInt(), (40 * d).toInt())
        })
    }

    /** The plan is worked out off the main thread; "Loading…" shows if it takes a moment, so the screen never freezes. */
    fun refresh() {
        val gen = ++refreshGen
        a.busy(true)
        list.removeCallbacks(loadingShow)
        list.postDelayed(loadingShow, 150)
        Thread {
            val res = try {
                val plan = PlanData.load(a)
                Pair(plan, planWith(PlanData.shuffle(a)))
            } catch (t: Throwable) { null }
            a.runOnUiThread {
                a.busy(false)
                if (gen != refreshGen) return@runOnUiThread
                list.removeCallbacks(loadingShow)
                if (res != null) applyPlan(res.first, res.second.first, res.second.second, res.second.third)
            }
        }.start()
    }

    private fun applyPlan(plan: PlanData.Plan, r: PlanResult, opts: VehiclePlanner.Options, stops: List<PlanStop>) {
        val held = r.held
        result = r
        dcPlace = opts.dc
        places = opts.places
        selected.removeAll { it >= r.loads.size }

        heroLabel.text = a.getString(R.string.plan_hero_label, PlanData.dayLabel(plan.created))
        vehiclesText.text = r.vehicles.toString()
        // The sheet's own vehicle count: its total when it was read for every store; else how many stores it was read for
        // (the plan follows the sheet only for those).
        val onSheet = plan.stops.map { it.sheetVehicles }
        val read = onSheet.count { it != null }
        sheetText.text = when {
            onSheet.isEmpty() -> a.getString(R.string.plan_vehicles_word)
            read == onSheet.size -> a.getString(R.string.plan_vs_sheet, onSheet.sumOf { it ?: 0 })
            read == 0 -> a.getString(R.string.plan_sheet_none)
            else -> a.getString(R.string.plan_sheet_part, read, onSheet.size)
        }
        // Total volume on the sheet(s) against the volume the plan has put on vehicles.
        val sheetVol = if (plan.sources.isNotEmpty() && plan.sources.all { it.sheetTotal != null }) plan.sources.sumOf { it.sheetTotal ?: 0.0 } else plan.stops.sumOf { it.volume }
        val heldVol = (sheetVol - r.totalVolume).coerceAtLeast(0.0)
        val tiles = tilesBox
        tiles.removeAllViews()
        val dpx = a.resources.displayMetrics.density
        fun tile(label: Int, value: String, warn: Boolean) {
            val t = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 14 * dpx; setColor(if (warn) 0x33FFC24B else 0x24FFFFFF) }
                setPadding((12 * dpx).toInt(), (8 * dpx).toInt(), (12 * dpx).toInt(), (8 * dpx).toInt())
            }
            t.addView(TextView(a).apply {
                text = value; setTextColor(0xFFFFFFFF.toInt()); textSize = 17f
                typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.bricolage_extrabold)
            })
            t.addView(TextView(a).apply { setText(label); setTextColor(0xB3FFFFFF.toInt()); textSize = 11f })
            tiles.addView(t, LinearLayout.LayoutParams(0, -2, 1f).apply { if (tiles.childCount > 0) marginStart = (8 * dpx).toInt() })
        }
        tiles.visibility = if (r.vehicles == 0) View.GONE else View.VISIBLE
        tile(R.string.tile_sheet, vol(sheetVol), false)
        tile(R.string.tile_planned, vol(r.totalVolume), false)
        tile(R.string.tile_held, vol(heldVol), heldVol > 0.5)
        val inUse = PlanData.types(a).filter { it.on && it.capacity > 0 }.maxByOrNull { it.capacity }
        heroText.text = if (r.vehicles == 0) a.getString(R.string.plan_hero_empty)
            else a.getString(R.string.plan_hero_text, vol(r.totalVolume), pct(r.fill), plan.stops.size) +
                (inUse?.let { "\n" + a.getString(R.string.plan_hero_max, it.name) } ?: "")
        typeChips.removeAllViews()
        val d = a.resources.displayMetrics.density
        for ((t, n) in r.byType) {
            typeChips.addView(TextView(a).apply {
                text = a.getString(R.string.plan_type_count, t.name, n)
                setBackgroundResource(R.drawable.pill_bg)
                backgroundTintList = ColorStateList.valueOf(0x2EFFFFFF)
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 12.5f
                typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.jakarta_semibold)
                setPadding((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
            })
        }
        typeChips.visibility = if (r.byType.isEmpty()) View.GONE else View.VISIBLE
        clubText.text = (PlanData.clubBelow(a).takeIf { it > 0 }?.let { a.getString(R.string.plan_club_text, vol(it), PlanData.maxStops(a)) }
            ?: a.getString(R.string.plan_club_text_any, PlanData.maxStops(a))) +
            PlanData.maxClubKm(a).takeIf { it > 0 }?.let { " " + a.getString(R.string.plan_club_km_text, km(it)) }.orEmpty() +
            (if (PlanData.sameCityOnly(a)) " " + a.getString(R.string.plan_club_city_text, km(PlanData.nearKm(a))) else "")
        showZones(r)
        showGeo(stops)
        showMap(r, stops)

        // Where the stores came from, and whether each sheet's total matches what was read.
        val sourceText = if (plan.sources.isEmpty()) "" else buildString {
            append(a.getString(R.string.plan_source, plan.stops.size, plan.sources.size))
            for (s in plan.sources) {
                val t = s.sheetTotal
                append("\n").append(s.label).append(": ").append(a.getString(R.string.plan_source_rows, s.rows))
                if (t != null) {
                    if (kotlin.math.abs(t - s.readTotal) < 0.6) append(" · ").append(a.getString(R.string.plan_total_ok, vol(t)))
                    else append(" · ").append(a.getString(R.string.plan_total_bad, vol(t), vol(s.readTotal)))
                }
            }
        }
        // Box design: the headline in bold ink, the sheets under it in muted text.
        source.text = android.text.SpannableString(sourceText).apply {
            val nl = sourceText.indexOf('\n').let { if (it < 0) sourceText.length else it }
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, nl, 0)
            setSpan(android.text.style.ForegroundColorSpan(Ui.color(a, R.color.ink)), 0, nl, 0)
        }
        source.visibility = if (plan.sources.isEmpty()) View.GONE else View.VISIBLE
        empty.visibility = if (r.loads.isEmpty()) View.VISIBLE else View.GONE

        // Vehicles of the chosen zone, region by region
        list.removeAllViews()
        val inflater = LayoutInflater.from(a)
        if (zoneFilter != null && r.loads.isNotEmpty()) {
            list.addView(TextView(a).apply {
                text = a.getString(R.string.zone_showing, zoneName(zoneFilter!!), shown.size, vol(shown.sumOf { it.value.volume }))
                setTextColor(Ui.color(a, R.color.emerald)); textSize = 13f
                typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.jakarta_semibold)
                val d = a.resources.displayMetrics.density
                setPadding((20 * d).toInt(), (12 * d).toInt(), (20 * d).toInt(), 0)
            })
        }
        var drawn = 0
        var moreLoads = 0
        shown.groupBy { it.value.cluster }.forEach { (cluster, loads) ->
            val cap = loads.sumOf { it.value.type?.capacity ?: 0.0 }
            val v = loads.sumOf { it.value.volume }
            list.addView(TextView(a).apply {
                text = a.getString(R.string.plan_cluster_line, cluster, loads.size, vol(v), if (cap > 0) pct(v / cap) else "–")
                setTextColor(Ui.color(a, R.color.ink))
                textSize = 14.5f
                typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.jakarta_bold)
                val d = a.resources.displayMetrics.density
                setPadding((20 * d).toInt(), (18 * d).toInt(), (20 * d).toInt(), (8 * d).toInt())
            })
            for ((i, l) in loads) {
                if (drawn >= planLimit) { moreLoads++; continue }
                list.addView(card(inflater, i, l)); drawn++
            }
        }
        if (moreLoads > 0) list.addView(MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = a.getString(R.string.show_more, moreLoads)
            setOnClickListener { planLimit += 12; result?.let { rr -> applyPlan(plan, rr, opts, stops) } }
        }, LinearLayout.LayoutParams(-1, -2).apply { setMargins((16 * a.resources.displayMetrics.density).toInt(), 8, (16 * a.resources.displayMetrics.density).toInt(), 8) })
        showHeld(held.filter { (zoneFilter == null || zones[it.code] == zoneFilter) &&
            (storeQuery.isEmpty() || listOf(it.code, it.shownName, it.name, it.city, it.region).any { f -> f.lowercase().contains(storeQuery) }) })
        // Searched for a store that is not on today's plan at all (not read from the sheet).
        if (storeQuery.isNotEmpty() && shown.isEmpty() && held.none { listOf(it.code, it.shownName, it.name, it.city).any { f -> f.lowercase().contains(storeQuery) } }) {
            val d = a.resources.displayMetrics.density
            list.addView(TextView(a).apply {
                text = a.getString(R.string.plan_search_none, storeQuery)
                setTextColor(Ui.color(a, R.color.muted)); textSize = 13.5f
                setPadding((20 * d).toInt(), (18 * d).toInt(), (20 * d).toInt(), (18 * d).toInt())
            })
        }
        updateSelectBar()
    }

    /** Route through a vehicle's stores in order (no DC), by pin or by name; warns when the stores are far apart. */
    private fun openClubRoute(a: android.content.Context, l: PlanLoad) {
        val stops = l.codes.mapNotNull { code -> l.parts.firstOrNull { it.first.code == code }?.first }
        if (stops.size < 2) return
        val widest = PlanMap.widestKm(stops.mapNotNull { places[it.code] })
        if (widest > PlanMap.CLUB_SPREAD_KM) Toast.makeText(a, a.getString(R.string.plan_club_spread, km(widest)), Toast.LENGTH_LONG).show()
        PlanMap.openRouteInMaps(a, stops.map { PlanMap.routePoint(a, it, places[it.code]) })
    }

    private fun card(inflater: LayoutInflater, index: Int, l: PlanLoad): View {
        val v = inflater.inflate(R.layout.item_plan_vehicle, list, false) as MaterialCardView
        v.findViewById<TextView>(R.id.pvNo).text = (index + 1).toString()
        // Title = the main store (biggest volume on the vehicle); the vehicle size moves to the first pill.
        val main = l.parts.groupBy { it.first.code }.maxByOrNull { (_, ps) -> ps.sumOf { it.second } }?.value?.first()?.first
        v.findViewById<TextView>(R.id.pvType).text = main?.let { "${it.code} · ${it.shownName}" } ?: (l.type?.name ?: a.getString(R.string.plan_no_type))
        // The main store's whole volume today (all its vehicles), big and bold above the fill %.
        v.findViewById<TextView>(R.id.pvStoreVol).text = main?.let { vol(it.volume) }.orEmpty()
        // Day / Night tag above the volume: the main store's shift, or "Day + Night" when clubbed stores differ.
        v.findViewById<TextView>(R.id.pvShift).apply {
            if (main == null) { visibility = View.GONE } else {
                val nights = l.codes.map { StoreShift.isNight(a, it) }
                val mainNight = StoreShift.isNight(a, main.code)
                val mixed = nights.distinct().size > 1
                text = a.getString(when { mixed -> R.string.plan_shift_mixed; mainNight -> R.string.plan_shift_night; else -> R.string.plan_shift_day })
                val night = mainNight || mixed
                setTextColor(if (night) 0xFFFFFFFF.toInt() else 0xFF7A4B00.toInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 40f
                    setColor(if (night) 0xFF2B2F6B.toInt() else 0xFFFFE9B0.toInt())
                }
                visibility = View.VISIBLE
            }
        }
        v.findViewById<View>(R.id.pvStoreVolLabel).visibility = if (main != null) View.VISIBLE else View.GONE
        v.findViewById<TextView>(R.id.pvClubTotal).apply {
            visibility = if (l.codes.size > 1) View.VISIBLE else View.GONE
            text = a.getString(R.string.pv_club_total, vol(l.volume))
        }
        val dp = a.resources.displayMetrics.density
        fun pill(text: String, fg: Int, bg: Int, bold: Boolean = true) = TextView(a).apply {
            this.text = text; textSize = 11.5f
            setTextColor(Ui.color(a, fg))
            setBackgroundResource(R.drawable.pill_bg)
            backgroundTintList = ColorStateList.valueOf(Ui.color(a, bg))
            setPadding((9 * dp).toInt(), (4 * dp).toInt(), (9 * dp).toInt(), (4 * dp).toInt())
            typeface = androidx.core.content.res.ResourcesCompat.getFont(a, if (bold) R.font.jakarta_bold else R.font.jakarta_semibold)
        }
        // Capacity, load, stops and trip km as pills.
        v.findViewById<ChipGroup>(R.id.pvInfo).apply {
            removeAllViews()
            addView(pill("🚚 " + (l.type?.name ?: a.getString(R.string.plan_no_type)), R.color.ink, R.color.brand_light))
            addView(pill(a.getString(R.string.pv_cap, l.type?.let { vol(it.capacity) } ?: "–"), R.color.ink, R.color.soft, false))
            val overLoad = (l.type?.capacity ?: PlanData.types(a).filter { it.on && it.capacity > 0 }.maxOfOrNull { it.capacity })
                ?.let { l.volume > it + 1e-6 } == true
            addView(pill(a.getString(R.string.pv_load, vol(l.volume)), if (overLoad) R.color.surface else R.color.ink,
                if (overLoad) R.color.no else R.color.soft, overLoad).apply { if (overLoad) textSize = 14f })
            addView(pill(a.resources.getQuantityString(R.plurals.pv_stops, l.codes.size, l.codes.size), R.color.ink, R.color.soft, false))
            l.routeKm?.let { addView(pill(a.getString(R.string.pv_trip, km(it)), R.color.ink, R.color.soft, false)) }
            // Which store it is clubbed with, and for a store split over vehicles, where its other part goes.
            val all = result?.loads.orEmpty()
            val name = { code: String -> l.parts.firstOrNull { it.first.code == code }?.first?.shownName.orEmpty() }
            if (l.codes.size > 1) {
                // Each store with the volume it has on this vehicle: "Chirala 400 + Ongole 300".
                val volOf = { code: String -> l.parts.filter { it.first.code == code }.sumOf { it.second } }
                addView(pill(a.getString(R.string.pv_club_with,
                    l.codes.sortedByDescending { volOf(it) }.joinToString(" + ") { "${name(it).ifBlank { it }} ${vol(volOf(it))}" } +
                        " = " + vol(l.volume)),
                    R.color.wait, R.color.wait_bg))
            } else {
                val code = l.codes.firstOrNull()
                all.withIndex().filter { (j, ld) -> j != index && ld.codes.size > 1 && code in ld.codes }.forEach { (j, ld) ->
                    val others = ld.parts.filter { it.first.code != code }.groupBy { it.first.code }
                        .entries.joinToString(", ") { (_, ps) -> "${ps.first().first.shownName} ${vol(ps.sumOf { it.second })}" }
                    val rest = ld.parts.filter { it.first.code == code }.sumOf { it.second }
                    addView(pill(a.getString(R.string.pv_rest_on, vol(rest), j + 1, others), R.color.wait, R.color.wait_bg))
                }
            }
        }
        // One box per city: name and today's total volume, then vehicles going there: total, direct, clubbed.
        v.findViewById<LinearLayout>(R.id.pvCities).apply {
            removeAllViews()
            for (s in l.parts.map { it.first }.distinctBy { cityOf(it) }) {
                val c = cityOf(s)
                val onPlan = result?.loads.orEmpty().filter { ld -> ld.parts.any { cityOf(it.first) == c } }
                val total = onPlan.sumOf { ld -> ld.parts.filter { cityOf(it.first) == c }.sumOf { it.second } }
                val clubbed = onPlan.count { it.codes.size > 1 }
                val box = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.pill_bg)
                    backgroundTintList = ColorStateList.valueOf(Ui.color(a, R.color.bg_light))
                    setPadding((10 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
                }
                box.addView(LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(a).apply {
                        text = c; textSize = 13.5f; setTextColor(Ui.color(a, R.color.ink))
                        typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.jakarta_bold)
                        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(TextView(a).apply {
                        text = a.getString(R.string.pv_city_vol, vol(total)); textSize = 11.5f; setTextColor(Ui.color(a, R.color.muted))
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                fun badge(t: String, fg: Int, bg: Int) = box.addView(pill(t, fg, bg),
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = (5 * dp).toInt() })
                badge(a.resources.getQuantityString(R.plurals.pv_vehicles, onPlan.size, onPlan.size), R.color.ink, R.color.surface)
                if (onPlan.size - clubbed > 0) badge(a.getString(R.string.pv_direct, onPlan.size - clubbed), R.color.ok, R.color.ok_bg)
                if (clubbed > 0) badge(a.getString(R.string.pv_club, clubbed), R.color.wait, R.color.wait_bg)
                addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (4 * dp).toInt() })
            }
        }
        val fill = v.findViewById<TextView>(R.id.pvFill)
        // Over 100%: the load is more than the vehicle (or the biggest size) carries – shown big, bold and red.
        val biggest = PlanData.types(a).filter { it.on && it.capacity > 0 }.maxOfOrNull { it.capacity }
        val shownFill = if (l.type != null) l.fill else biggest?.let { l.volume / it } ?: 0.0
        val over = shownFill > 1.0 + 1e-6
        fill.text = if (over) "⚠ " + pct(shownFill) else pct(l.fill)
        fill.textSize = if (over) 17f else 12f
        fill.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(a, if (over) R.font.bricolage_extrabold else R.font.jakarta_bold))
        val (fg, bg) = when {
            over -> R.color.surface to R.color.no
            l.type == null -> R.color.no to R.color.no_bg
            l.fill >= 0.85 -> R.color.ok to R.color.ok_bg
            l.fill >= 0.6 -> R.color.chk to R.color.chk_bg
            else -> R.color.no to R.color.no_bg
        }
        // A vehicle under 70% full: the whole card is tinted amber so it stands out.
        if (l.type != null && !over && l.fill < 0.7) {
            v.setCardBackgroundColor(Ui.color(a, R.color.warn_bg)); v.strokeColor = Ui.color(a, R.color.warn_line)
        }
        fill.setTextColor(Ui.color(a, fg))
        fill.backgroundTintList = ColorStateList.valueOf(Ui.color(a, bg))
        v.findViewById<LinearProgressIndicator>(R.id.pvBar).apply {
            progress = Math.round(l.fill * 100).toInt().coerceIn(0, 100)
            setIndicatorColor(Ui.color(a, if (l.fill >= 0.6 || l.type == null) R.color.emerald else R.color.no))
        }
        val stops = v.findViewById<LinearLayout>(R.id.pvStops)
        for ((s, part) in l.parts) {
            val row = inflater.inflate(R.layout.row_plan_stop, stops, false)
            // MAIN = the vehicle's own store; CLUB = a store riding along (only on clubbed vehicles).
            row.findViewById<TextView>(R.id.psName).text = if (l.codes.size < 2) "${s.code} · ${s.shownName}" else {
                val isMain = s.code == main?.code
                val tag = if (isMain) a.getString(R.string.pv_tag_main) else a.getString(R.string.pv_tag_club)
                android.text.SpannableStringBuilder("${s.code} · ${s.shownName}  ").apply {
                    val st = length
                    append(tag)
                    setSpan(android.text.style.ForegroundColorSpan(Ui.color(a, if (isMain) R.color.ok else R.color.wait)), st, length, 0)
                    setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), st, length, 0)
                    setSpan(android.text.style.RelativeSizeSpan(0.8f), st, length, 0)
                }
            }
            val at = places[s.code]
            val dc = dcPlace
            row.findViewById<TextView>(R.id.psPlace).text = Ui.joinNonBlank(
                zones[s.code]?.let { zoneName(it) }.orEmpty(),
                if (at != null && dc != null) a.getString(R.string.plan_km_from_dc, km(VehiclePlanner.km(dc, at)))
                    else if (at == null && places.isNotEmpty()) a.getString(R.string.plan_not_on_map) else "",
                s.city, s.region.ifBlank { s.circle },
                if (part < s.volume - 0.01) a.getString(R.string.plan_part_of, vol(s.volume)) else "",
                s.remark,
                s.sheetVehicles?.let { a.resources.getQuantityString(R.plurals.plan_on_sheet, it, it) }.orEmpty()
            )
            row.findViewById<TextView>(R.id.psVol).text = vol(part)
            row.findViewById<View>(R.id.psPin).apply {
                visibility = if (at != null) View.VISIBLE else View.GONE
                if (at != null) setOnClickListener { PlanMap.openInMaps(a, at, PlanMap.dmartName(s)) }
            }
            row.setOnClickListener { if (selectMode || selected.isNotEmpty()) toggle(index) else details(index) }
            row.setOnLongClickListener { vehicleMenu(index); true }
            stops.addView(row)
        }
        v.findViewById<View>(R.id.pvFoot).visibility = if (l.clubbed) View.VISIBLE else View.GONE
        v.findViewById<TextView>(R.id.pvClubTag).apply {
            setTextColor(Ui.color(a, R.color.wait)); backgroundTintList = ColorStateList.valueOf(Ui.color(a, R.color.wait_bg))
            // Store to store as driven (road km, same as Google Maps), shown with "~" (straight line) until known.
            val pts = l.codes.map { places[it] }
            text = if (l.codes.size > 1 && pts.all { it != null }) {
                val p = pts.filterNotNull()
                val road = RoadKm.cached(a, p)
                if (road == null) RoadKm.fetch(a, p) { refresh() }
                if (road != null) a.getString(R.string.plan_clubbed_road, km(road))
                else a.getString(R.string.plan_clubbed_straight, km(RoadKm.straight(p)))
            } else l.extraKm?.let { a.getString(R.string.plan_clubbed_km, km(it)) } ?: a.getString(R.string.plan_clubbed)
        }
        v.findViewById<MaterialButton>(R.id.pvRoute).apply {
            // A vehicle with more than one store: store → store in order (no DC), as directions in Google Maps.
            visibility = if (l.codes.size > 1) View.VISIBLE else View.GONE
            setOnClickListener { openClubRoute(a, l) }
        }
        v.findViewById<MaterialButton>(R.id.pvSplit).setOnClickListener { split(l) }
        val on = index in selected
        v.strokeWidth = if (on) (2.5f * a.resources.displayMetrics.density).toInt() else 0
        v.strokeColor = Ui.color(a, R.color.emerald)
        v.setOnLongClickListener { vehicleMenu(index); true }
        v.setOnClickListener { if (selectMode || selected.isNotEmpty()) toggle(index) else details(index) }
        return v
    }

    private fun toggle(i: Int) {
        if (!selected.remove(i)) {
            // Club by hand: 2 stores (vehicles) at a time – a third tap drops the first one picked.
            if (selectMode && selected.size >= 2) {
                selected.remove(selected.first())
                Toast.makeText(a, R.string.plan_two_at_a_time, Toast.LENGTH_SHORT).show()
            }
            selected += i
        }
        refresh()
        // 2 picked: ask right away (the bar may be scrolled off the screen).
        if (selected.size == 2) askClubTwo()
    }

    /** Two vehicles picked: their stores, total volume and km apart, with a Club button. */
    private fun askClubTwo() {
        val r = result ?: return
        val loads = selected.mapNotNull { r.loads.getOrNull(it) }
        if (loads.size != 2) return
        val names = loads.flatMap { l -> l.parts.map { it.first } }.distinctBy { it.code }.joinToString("\n") { "• ${it.code} ${it.shownName}" }
        val pts = loads.map { l -> l.codes.mapNotNull { places[it] } }
        val apart = pts[0].flatMap { p -> pts[1].map { VehiclePlanner.km(p, it) } }.minOrNull()
        val total = loads.sumOf { it.volume }
        val max = PlanData.types(a).filter { it.on }.maxOfOrNull { it.capacity } ?: 0.0
        val msg = names + "\n\n" + a.getString(R.string.plan_club_two_total, vol(total), vol(max)) +
            (apart?.let { "\n" + a.getString(R.string.plan_club_two_km, km(it)) } ?: "")
        MaterialAlertDialogBuilder(a)
            .setTitle(R.string.plan_club_two_title)
            .setMessage(msg)
            .setPositiveButton(R.string.plan_club_selected) { _, _ -> clubSelected() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setSelectMode(on: Boolean) {
        selectMode = on
        selectModeBtn.isChecked = on
        if (!on) selected.clear()
        refresh()
    }

    private fun updateSelectBar() {
        val r = result
        selectBar.visibility = if ((selected.isEmpty() && !selectMode) || r == null) View.GONE else View.VISIBLE
        selectModeBtn.isChecked = selectMode
        if (r == null) return
        val v = selected.mapNotNull { r.loads.getOrNull(it) }.sumOf { it.volume }
        selectText.text = when (selected.size) {
            0 -> a.getString(R.string.plan_select_hint)
            1 -> a.getString(R.string.plan_select_one, vol(v))
            else -> a.getString(R.string.plan_selected, selected.size, vol(v))
        }
        clubToBtn.visibility = if (selected.size == 1) View.VISIBLE else View.GONE
        clubBtn.visibility = if (selected.size >= 2) View.VISIBLE else View.GONE
    }

    /** One vehicle picked: choose the vehicle to club it to from a list (nearest first, with load and km). */
    private fun clubTo() {
        val r = result ?: return
        val i = selected.firstOrNull() ?: return
        val l = r.loads.getOrNull(i) ?: return
        val pts = l.codes.mapNotNull { places[it] }
        fun dist(o: PlanLoad): Double? = o.codes.mapNotNull { places[it] }.flatMap { p -> pts.map { VehiclePlanner.km(p, it) } }.minOrNull()
        val options = r.loads.withIndex().filter { it.index != i }.sortedBy { dist(it.value) ?: Double.MAX_VALUE }
        if (options.isEmpty()) { Toast.makeText(a, R.string.held_club_none, Toast.LENGTH_SHORT).show(); return }
        fun mainOf(x: PlanLoad) = x.parts.groupBy { it.first.code }.maxByOrNull { (_, ps) -> ps.sumOf { it.second } }?.value?.first()?.first
        val labels = options.map { (k, o) ->
            a.getString(R.string.held_club_item, k + 1, mainOf(o)?.let { "${it.code} ${it.shownName}" }.orEmpty(), vol(o.volume),
                o.type?.name ?: "–") + (dist(o)?.let { " · " + a.getString(R.string.held_club_km, km(it)) } ?: "")
        }.toTypedArray()
        val me = mainOf(l)
        MaterialAlertDialogBuilder(a)
            .setTitle(a.getString(R.string.plan_club_to_title, me?.let { "${it.code} ${it.shownName}" }.orEmpty(), vol(l.volume)))
            .setItems(labels) { _, which ->
                selected.clear(); selected += i; selected += options[which].index
                clubSelected()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** The picked vehicles' stores go on one vehicle (kept from then on, until split). */
    /** A held store put on a vehicle chosen from the list (nearest first); kept until split. */
    private fun clubHeld(s: PlanStop) {
        val r = result ?: return
        if (r.loads.isEmpty()) { Toast.makeText(a, R.string.held_club_none, Toast.LENGTH_SHORT).show(); return }
        val at = places[s.code]
        fun dist(l: PlanLoad): Double? = if (at == null) null else l.codes.mapNotNull { places[it] }.minOfOrNull { VehiclePlanner.km(at, it) }
        val options = r.loads.withIndex().sortedBy { dist(it.value) ?: Double.MAX_VALUE }
        val labels = options.map { (i, l) ->
            val main = l.parts.groupBy { it.first.code }.maxByOrNull { (_, ps) -> ps.sumOf { it.second } }?.value?.first()?.first
            a.getString(R.string.held_club_item, i + 1, main?.let { "${it.code} ${it.shownName}" }.orEmpty(), vol(l.volume),
                l.type?.name ?: "–") + (dist(l)?.let { " · " + a.getString(R.string.held_club_km, km(it)) } ?: "")
        }.toTypedArray()
        MaterialAlertDialogBuilder(a)
            .setTitle(a.getString(R.string.held_club_title, s.shownName, vol(s.volume)))
            .setItems(labels) { _, which -> clubHeldOnto(s, options[which].index) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** The room left on a vehicle for a held store: a big store's rest (not its full loads), else the whole load. */
    private fun roomOn(l: PlanLoad, max: Double): Double {
        val st = l.parts.first().first
        return if (l.codes.size == 1 && st.volume > max + 1e-6 && max > 0)
            st.volume - Math.floor((st.volume - 1e-6) / max) * max else l.volume
    }

    /** A vehicle a held store could ride on: its number, the load, the road km to its nearest store, and whether it fits. */
    private class HeldFit(val index: Int, val load: PlanLoad, val roadKm: Double?, val fits: Boolean)

    private fun heldFits(s: PlanStop): List<HeldFit> {
        val r = result ?: return emptyList()
        val max = PlanData.types(a).filter { it.on }.maxOfOrNull { it.capacity } ?: 0.0
        val most = maxOf(PlanData.maxStops(a), if (zones[s.code] == Zone.UPCOUNTRY) PlanData.upcountryMaxStops(a) else 0)
        val limit = PlanData.maxClubKm(a)
        val at = places[s.code]
        return r.loads.withIndex().map { (i, l) ->
            val road = at?.let { p -> l.codes.mapNotNull { places[it] }.minOfOrNull { VehiclePlanner.km(p, it) * VehiclePlanner.ROAD_FACTOR } }
            val fits = roomOn(l, max) + s.volume <= max + 1e-6 && l.codes.toSet().plus(s.code).size <= most &&
                (limit <= 0 || road == null || road <= limit + 1e-6)
            HeldFit(i, l, road, fits)
        }.sortedWith(compareByDescending<HeldFit> { it.fits }.thenBy { it.roadKm ?: Double.MAX_VALUE })
    }

    private fun clubHeldOnto(s: PlanStop, index: Int) {
        val r = result ?: return
        val l = r.loads.getOrNull(index) ?: return
        val max = PlanData.types(a).filter { it.on }.maxOfOrNull { it.capacity } ?: 0.0
        val room = roomOn(l, max)
        if (room + s.volume > max + 1e-6) {
            Toast.makeText(a, a.getString(R.string.plan_too_much, vol(room + s.volume), vol(max)), Toast.LENGTH_LONG).show(); return
        }
        val codes = l.codes.toSet() + s.code
        val most = maxOf(PlanData.maxStops(a), if (zones[s.code] == Zone.UPCOUNTRY) PlanData.upcountryMaxStops(a) else 0)
        if (codes.size > most) {
            Toast.makeText(a, a.getString(R.string.plan_too_many_stores, codes.size, most), Toast.LENGTH_LONG).show(); return
        }
        val plan = PlanData.load(a)
        PlanData.save(a, plan.copy(
            clubs = plan.clubs.filter { it.intersect(codes).isEmpty() } + listOf(codes),
            noClub = plan.noClub - codes
        ))
        PlanData.setForced(a, PlanData.forced(a) + s.code)
        refresh()
        Toast.makeText(a, a.getString(R.string.held_club_done, s.shownName, index + 1), Toast.LENGTH_SHORT).show()
    }

    private fun clubSelected() {
        val r = result ?: return
        val loads = selected.mapNotNull { r.loads.getOrNull(it) }
        if (loads.size < 2) { Toast.makeText(a, R.string.plan_pick_two, Toast.LENGTH_SHORT).show(); return }
        val total = loads.sumOf { it.volume }
        val max = PlanData.types(a).filter { it.on }.maxOfOrNull { it.capacity } ?: 0.0
        if (total > max + 1e-6) {
            Toast.makeText(a, a.getString(R.string.plan_too_much, vol(total), vol(max)), Toast.LENGTH_LONG).show(); return
        }
        val codes = loads.flatMap { it.codes }.toSet()
        val most = PlanData.maxStops(a)
        if (codes.size > most) {
            Toast.makeText(a, a.getString(R.string.plan_too_many_stores, codes.size, most), Toast.LENGTH_LONG).show(); return
        }
        val plan = PlanData.load(a)
        PlanData.save(a, plan.copy(
            clubs = plan.clubs.filter { it.intersect(codes).isEmpty() } + listOf(codes),
            noClub = plan.noClub - codes
        ))
        selected.clear()
        refresh()
        Toast.makeText(a, a.getString(R.string.plan_club_done, vol(total)), Toast.LENGTH_SHORT).show()
    }

    /** Long-press a vehicle: run it as 22 ft / 24 ft (its stores fill that size and more are clubbed on), back to auto, or pick it to club. */
    private fun vehicleMenu(index: Int) {
        val r = result ?: return
        val l = r.loads.getOrNull(index) ?: return
        val plan = PlanData.load(a)
        val big = PlanData.bigSizes(a)
        val now = l.codes.mapNotNull { plan.sizes[it] }.firstOrNull()
        val items = ArrayList<Pair<String, () -> Unit>>()
        for (t in big) items += (a.getString(R.string.pv_size_item, t.name, vol(t.capacity)) + if (now == t.name) "  ✓" else "") to { setSize(l, t.name) }
        if (now != null) items += a.getString(R.string.pv_size_auto) to { setSize(l, null) }
        items += a.getString(R.string.pv_details) to { details(index) }
        items += a.getString(R.string.pv_cancel) to { confirmCancel(l) }
        items += a.getString(R.string.pv_pick_club) to {
            if (!selectMode) { selectMode = true }
            if (index !in selected) toggle(index) else refresh()
        }
        val main = mainStore(l)
        MaterialAlertDialogBuilder(a)
            .setTitle(a.getString(R.string.pv_menu_title, index + 1, main?.let { "${it.code} ${it.shownName}" }.orEmpty(), vol(l.volume)))
            .setItems(items.map { it.first }.toTypedArray()) { _, w -> items[w].second() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** "Cancel plan": this vehicle's stores are held back for today (their own vehicle is not sent). */
    private fun confirmCancel(l: PlanLoad) {
        val codes = l.codes.toSet()
        MaterialAlertDialogBuilder(a)
            .setTitle(a.getString(R.string.pv_cancel_title, codes.size, vol(l.volume)))
            .setMessage(a.getString(R.string.pv_cancel_msg))
            .setPositiveButton(R.string.pv_cancel_yes) { _, _ ->
                PlanData.setCancelled(a, PlanData.cancelled(a) + codes)
                selected.clear(); refresh()
                Toast.makeText(a, a.getString(R.string.pv_cancel_done, codes.size), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun mainStore(l: PlanLoad) = l.parts.groupBy { it.first.code }.maxByOrNull { (_, ps) -> ps.sumOf { it.second } }?.value?.first()?.first

    /** The vehicle's stores run on [size] ("22 ft" / "24 ft"; null = auto): volume re-filled and clubbing worked out again. */
    private fun setSize(l: PlanLoad, size: String?) {
        val before = result?.vehicles ?: 0
        val plan = PlanData.load(a)
        val sizes = plan.sizes.toMutableMap()
        for (c in l.codes) if (size == null) sizes.remove(c) else sizes[c] = size
        PlanData.save(a, plan.copy(sizes = sizes))
        selected.clear(); refresh()
        val after = result?.vehicles ?: 0
        Toast.makeText(a, if (size == null) a.getString(R.string.pv_size_auto_done, before, after)
            else a.getString(R.string.pv_size_done, size, before, after), Toast.LENGTH_LONG).show()
    }

    /** Tap a vehicle: everything about it – size, load, fill, zone, km, each store's details – with Maps route, size, edit and split. */
    private fun details(index: Int) {
        val r = result ?: return
        val l = r.loads.getOrNull(index) ?: return
        val plan = PlanData.load(a)
        val dc = dcPlace
        val sb = StringBuilder()
        fun line(t: String) { if (t.isNotBlank()) sb.append(t).append('\n') }
        val chosen = l.codes.mapNotNull { plan.sizes[it] }.firstOrNull()
        line(a.getString(R.string.pd_size, l.type?.name ?: a.getString(R.string.plan_no_type),
            if (chosen != null) a.getString(R.string.pd_size_hand) else a.getString(R.string.pd_size_autotag)))
        line(a.getString(R.string.pd_load, vol(l.volume), l.type?.let { vol(it.capacity) } ?: "–", pct(l.fill),
            l.type?.let { vol(maxOf(0.0, it.capacity - l.volume)) } ?: "–"))
        line(a.getString(R.string.pd_zone, zoneName(loadZone(l)), l.codes.size,
            if (l.clubbed) a.getString(R.string.pd_clubbed) else a.getString(R.string.pd_direct)))
        l.routeKm?.let { line(a.getString(R.string.pd_trip, km(it)) + (if (l.clubbed) l.extraKm?.let { e -> " · " + a.getString(R.string.pd_extra, km(e)) }.orEmpty() else "")) }
        if (l.codes.size > 1) {
            val pts = l.codes.map { places[it] }
            if (pts.all { it != null }) {
                val p = pts.filterNotNull()
                line(RoadKm.cached(a, p)?.let { a.getString(R.string.pd_between_road, km(it)) } ?: a.getString(R.string.pd_between_straight, km(RoadKm.straight(p))))
            }
        }
        l.parts.groupBy { it.first.code }.entries.forEachIndexed { n, (code, ps) ->
            val s = ps.first().first
            val on = ps.sumOf { it.second }
            sb.append('\n')
            line("${n + 1}. $code · ${s.shownName}")
            line("   " + Ui.joinNonBlank(s.city, s.region.ifBlank { s.circle }, if (s.circle.isNotBlank() && s.region.isNotBlank()) s.circle else ""))
            line("   " + a.getString(R.string.pd_store_vol, vol(on), vol(s.volume)) +
                (if (s.boxes > 0) " · " + a.getString(R.string.pd_boxes, s.boxes) else "") +
                (if (s.weight > 0) " · " + a.getString(R.string.pd_weight, vol(s.weight)) else ""))
            val at = places[code]
            line("   " + Ui.joinNonBlank(
                if (at != null && dc != null) a.getString(R.string.plan_km_from_dc, km(VehiclePlanner.km(dc, at))) else "",
                a.getString(when (StoreGeo.kind(a, code)) {
                    StoreGeo.Kind.EXACT -> R.string.pd_loc_exact; StoreGeo.Kind.AUTO -> R.string.pd_loc_auto; StoreGeo.Kind.NONE -> R.string.pd_loc_none
                }),
                zones[code]?.let { zoneName(it) }.orEmpty()))
            s.sheetVehicles?.let { line("   " + a.resources.getQuantityString(R.plurals.plan_on_sheet, it, it)) }
            if (s.remark.isNotBlank()) line("   " + a.getString(R.string.pd_remark, s.remark))
            val others = r.loads.withIndex().filter { (j, ld) -> j != index && code in ld.codes }
            if (others.isNotEmpty()) line("   " + a.getString(R.string.pd_other_vehicles,
                others.joinToString(", ") { (j, ld) -> "#${j + 1} (${vol(ld.parts.filter { it.first.code == code }.sumOf { it.second })})" }))
        }
        val d = a.resources.displayMetrics.density
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding((22 * d).toInt(), (6 * d).toInt(), (22 * d).toInt(), 0) }
        box.addView(TextView(a).apply {
            text = sb.toString().trimEnd(); textSize = 13.5f; setTextColor(Ui.color(a, R.color.ink)); setLineSpacing(3 * d, 1f)
            setTextIsSelectable(true)
        })
        val buttons = com.google.android.material.chip.ChipGroup(a).apply { setPadding(0, (10 * d).toInt(), 0, 0) }
        box.addView(buttons)
        val scroll = android.widget.ScrollView(a).apply { addView(box) }
        val main = mainStore(l)
        val dialog = MaterialAlertDialogBuilder(a)
            .setTitle(a.getString(R.string.pd_title, index + 1, main?.let { "${it.code} ${it.shownName}" }.orEmpty()))
            .setView(scroll)
            .setPositiveButton(R.string.pd_close, null)
            .create()
        fun btn(text: Int, go: () -> Unit) = buttons.addView(MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(text); textSize = 12.5f; minHeight = (40 * d).toInt()
            setOnClickListener { dialog.dismiss(); go() }
        })
        val pts = l.codes.mapNotNull { places[it] }
        if (l.codes.size >= 2) btn(R.string.plan_route_maps) { openClubRoute(a, l) }
        else if (pts.size == 1 && main != null) btn(R.string.pd_open_maps) { PlanMap.openInMaps(a, pts[0], PlanMap.dmartName(main)) }
        btn(R.string.pd_change_size) { vehicleMenu(index) }
        if (main != null) btn(R.string.pd_edit_store) {
            val codes = l.codes
            if (codes.size == 1) editStop(codes[0]) else MaterialAlertDialogBuilder(a)
                .setItems(codes.map { c -> "$c ${l.parts.first { it.first.code == c }.first.shownName}" }.toTypedArray()) { _, w -> editStop(codes[w]) }
                .show()
        }
        if (l.codes.size > 1) btn(R.string.plan_split) { split(l) }
        dialog.show()
    }

    /** A clubbed vehicle split back: each of its stores keeps its own vehicle. */
    private fun split(l: PlanLoad) {
        val codes = l.codes.toSet()
        val plan = PlanData.load(a)
        PlanData.save(a, plan.copy(clubs = plan.clubs.filter { it.intersect(codes).isEmpty() }, noClub = plan.noClub + codes))
        selected.clear()
        refresh()
    }

    /** Fix a store read wrong (volume or name), or take it off the plan. */
    private fun editStop(code: String) {
        val plan = PlanData.load(a)
        val s = plan.stops.firstOrNull { it.code == code } ?: return
        val d = a.resources.displayMetrics.density
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0) }
        fun field(hint: Int, value: String, type: Int): TextInputEditText {
            val l = TextInputLayout(a, null, com.google.android.material.R.attr.textInputOutlinedStyle).apply { this.hint = a.getString(hint) }
            val e = TextInputEditText(l.context).apply { setText(value); inputType = type; setSingleLine() }
            l.addView(e)
            box.addView(l, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * d).toInt() })
            return e
        }
        val name = field(R.string.plan_field_name, s.name, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val volume = field(R.string.plan_field_volume, s.volume.toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val placeWas = StoreGeo.query(a, code)?.removeSuffix(", India").orEmpty()
        val place = field(R.string.plan_field_place, placeWas, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        // A Google Maps link copied just before opening this: put in the place box ready to save.
        try {
            val cm = a.getSystemService(android.content.ClipboardManager::class.java)
            val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(a)?.toString().orEmpty()
            if (clip.isNotBlank() && StoreGeo.isLink(clip) && clip.length < 600) place.setText(clip.trim())
        } catch (e: Exception) { }
        box.addView(TextView(a).apply {
            text = (if (StoreGeo.isExact(a, code)) a.getString(R.string.plan_place_exact) + "\n" else "") +
                (places[code]?.let { at -> dcPlace?.let { a.getString(R.string.plan_place_found_km, km(VehiclePlanner.km(it, at))) }
                ?: a.getString(R.string.plan_place_found) } ?: a.getString(R.string.plan_place_missing))
            textSize = 12f; setTextColor(Ui.color(a, R.color.muted)); setPadding((4 * d).toInt(), (6 * d).toInt(), (4 * d).toInt(), 0)
        })
        box.addView(MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.plan_find_in_maps)
            setIconResource(R.drawable.ic_pin)
            setOnClickListener {
                val name = PlanMap.dmartName(s)
                val near = places[code] ?: dcPlace
                try {
                    val uri = if (near != null) Uri.parse(String.format(Locale.US, "geo:%.6f,%.6f?q=%s", near.lat, near.lon, Uri.encode(name)))
                        else Uri.parse("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(name))
                    a.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri))
                } catch (e: Exception) { }
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * d).toInt() })
        box.addView(TextView(a).apply {
            setText(R.string.plan_find_in_maps_help)
            textSize = 12f; setTextColor(Ui.color(a, R.color.muted)); setPadding((4 * d).toInt(), (2 * d).toInt(), (4 * d).toInt(), 0)
        })
        MaterialAlertDialogBuilder(a)
            .setTitle(a.getString(R.string.plan_edit_title, s.code))
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                val v = SheetReader.number(volume.text?.toString().orEmpty())
                if (v == null || v <= 0) { Toast.makeText(a, R.string.plan_bad_volume, Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                PlanData.save(a, plan.copy(stops = plan.stops.map {
                    if (it.code == code) it.copy(volume = v, name = name.text?.toString()?.trim().orEmpty().ifBlank { it.name }) else it
                }))
                val q = place.text?.toString()?.trim().orEmpty()
                if (q.isNotEmpty() && (q != placeWas || places[code] == null)) {
                    StoreGeo.setPlace(a, code, q) { found ->
                        val link = StoreGeo.isLink(q)
                        Toast.makeText(a, when {
                            link && found -> a.getString(R.string.plan_place_pinned)
                            link -> a.getString(R.string.plan_place_link_bad)
                            found -> a.getString(R.string.plan_place_set, q)
                            else -> a.getString(R.string.plan_place_not_found, q)
                        }, Toast.LENGTH_LONG).show()
                        refresh()
                    }
                }
                refresh()
            }
            .setNeutralButton(R.string.plan_remove_store) { _, _ ->
                PlanData.save(a, plan.copy(stops = plan.stops.filter { it.code != code }))
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Vehicle sizes: capacity of each, which are used, and below what volume stores are clubbed. */
    private fun editSizes() {
        val types = PlanData.types(a)
        val d = a.resources.displayMetrics.density
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (6 * d).toInt(), (20 * d).toInt(), 0) }
        val rows = types.map { t ->
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
            val check = CheckBox(a).apply { isChecked = t.on; text = t.name; textSize = 14.5f }
            val cap = TextInputEditText(a).apply {
                setText(vol(t.capacity)); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setSingleLine(); textSize = 14.5f; gravity = android.view.Gravity.END
            }
            row.addView(check, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(cap, LinearLayout.LayoutParams((96 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
            box.addView(row)
            Triple(t, check, cap)
        }
        val clubRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        clubRow.addView(TextView(a).apply { setText(R.string.plan_club_below_label); textSize = 14.5f; setTextColor(Ui.color(a, R.color.ink)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val clubBelow = TextInputEditText(a).apply {
            setText(PlanData.clubBelow(a).takeIf { it > 0 }?.let { vol(it) }.orEmpty()); hint = a.getString(R.string.plan_no_limit); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(); textSize = 14.5f; gravity = android.view.Gravity.END
        }
        clubRow.addView(clubBelow, LinearLayout.LayoutParams((96 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
        box.addView(clubRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (10 * d).toInt() })
        val stopsRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        stopsRow.addView(TextView(a).apply { setText(R.string.plan_max_stops_label); textSize = 14.5f; setTextColor(Ui.color(a, R.color.ink)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val maxStops = TextInputEditText(a).apply {
            setText(PlanData.maxStops(a).toString()); inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(); textSize = 14.5f; gravity = android.view.Gravity.END
        }
        stopsRow.addView(maxStops, LinearLayout.LayoutParams((96 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
        box.addView(stopsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val kmRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        kmRow.addView(TextView(a).apply { setText(R.string.plan_max_club_km_label); textSize = 14.5f; setTextColor(Ui.color(a, R.color.ink)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val maxClubKm = TextInputEditText(a).apply {
            setText(PlanData.maxClubKm(a).takeIf { it > 0 }?.let { km(it) }.orEmpty()); hint = a.getString(R.string.plan_no_limit)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(); textSize = 14.5f; gravity = android.view.Gravity.END
        }
        kmRow.addView(maxClubKm, LinearLayout.LayoutParams((96 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
        box.addView(kmRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val sameCity = android.widget.CheckBox(a).apply {
            setText(R.string.plan_same_city_label); isChecked = PlanData.sameCityOnly(a)
            textSize = 14.5f; setTextColor(Ui.color(a, R.color.ink))
        }
        box.addView(sameCity, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        MaterialAlertDialogBuilder(a)
            .setTitle(R.string.plan_sizes_title)
            .setMessage(R.string.plan_sizes_message)
            .setView(android.widget.ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                PlanData.saveTypes(a, rows.map { (t, check, cap) ->
                    t.copy(capacity = SheetReader.number(cap.text?.toString().orEmpty()) ?: t.capacity, on = check.isChecked)
                })
                PlanData.setClubBelow(a, SheetReader.number(clubBelow.text?.toString().orEmpty()) ?: 0.0)
                maxStops.text?.toString()?.trim()?.toIntOrNull()?.let { PlanData.setMaxStops(a, it) }
                PlanData.setMaxClubKm(a, SheetReader.number(maxClubKm.text?.toString().orEmpty()) ?: 0.0)
                PlanData.setSameCityOnly(a, sameCity.isChecked)
                refresh()
            }
            .setNeutralButton(R.string.plan_sizes_reset) { _, _ ->
                PlanData.saveTypes(a, VehiclePlanner.DEFAULT_TYPES); PlanData.setClubBelow(a, 300.0); PlanData.setMaxStops(a, 2); refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun loadZone(l: PlanLoad): Zone = DispatchZone.ofLoad(l.codes.map { zones[it] ?: Zone.UNKNOWN })

    private fun zoneName(z: Zone): String = a.getString(when (z) {
        Zone.LOCAL -> R.string.zone_local_tag
        Zone.NON_LOCAL -> R.string.zone_non_local_tag
        Zone.UPCOUNTRY -> R.string.zone_upcountry_tag
        Zone.UNKNOWN -> R.string.zone_unknown_tag
    })

    /** The vehicles in the chosen zone as a plan of their own (totals by size for those only). */
    private fun shownResult(): PlanResult? {
        val r = result ?: return null
        if (zoneFilter == null && storeQuery.isEmpty()) return r
        val loads = shown.map { it.value }
        val byType = r.byType.map { (t, _) -> t to loads.count { it.type?.name == t.name } }.filter { it.second > 0 }
        return PlanResult(loads, byType, loads.sumOf { it.volume })
    }

    /** Counts on the Local / Non-local / Upcountry chips, the vehicles of the chosen one, and the DC's city and state. */
    private fun showZones(r: PlanResult) {
        val byZone = r.loads.withIndex().groupBy { loadZone(it.value) }
        val f = zoneFilter
        shown = (if (f == null) r.loads.withIndex().toList() else byZone[f].orEmpty()).filter { matches(it.value) }
        searchBox.visibility = if (r.loads.isNotEmpty()) View.VISIBLE else View.GONE
        val texts = mapOf(null to R.string.zone_all, Zone.LOCAL to R.string.zone_local, Zone.NON_LOCAL to R.string.zone_non_local,
            Zone.UPCOUNTRY to R.string.zone_upcountry, Zone.UNKNOWN to R.string.zone_unknown)
        for ((z, chip) in zoneChip) chip.text = a.getString(texts.getValue(z), if (z == null) r.loads.size else byZone.getOrElse(z) { emptyList() }.size)
        zoneChip.getValue(Zone.UNKNOWN).visibility = if (byZone[Zone.UNKNOWN].isNullOrEmpty() && zoneFilter != Zone.UNKNOWN) View.GONE else View.VISIBLE
        val any = r.loads.isNotEmpty()
        zoneBar.visibility = if (any) View.VISIBLE else View.GONE
        zoneText.visibility = if (any) View.VISIBLE else View.GONE
        val state = PlanData.dcState(a)
        zoneText.text = if (state == null) a.getString(R.string.zone_line_no_state, PlanData.dcCity(a))
            else a.getString(R.string.zone_line, PlanData.dcCity(a), state)
    }

    /** Stores left out for being below their zone's minimum volume; tap one to plan it anyway. */
    private fun showHeld(held: List<PlanStop>) {
        if (held.isEmpty()) return
        val d = a.resources.displayMetrics.density
        list.addView(TextView(a).apply {
            text = a.getString(R.string.held_title, held.size, vol(held.sumOf { it.volume }))
            setTextColor(Ui.color(a, R.color.ink)); textSize = 14.5f
            typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.jakarta_bold)
            setPadding((20 * d).toInt(), (22 * d).toInt(), (20 * d).toInt(), (2 * d).toInt())
        })
        list.addView(TextView(a).apply {
            text = a.getString(R.string.held_hint, vol(PlanData.clubBelow(a)))
            setTextColor(Ui.color(a, R.color.muted)); textSize = 12.5f
            setPadding((20 * d).toInt(), 0, (20 * d).toInt(), (6 * d).toInt())
        })
        if (held.size > 1) list.addView(MaterialButton(a).apply {
            setText(R.string.held_all); setOnClickListener { clubAllHeld(held) }
        }, LinearLayout.LayoutParams(-1, -2).apply { setMargins((16 * d).toInt(), (4 * d).toInt(), (16 * d).toInt(), (4 * d).toInt()) })
        for (s in held.sortedByDescending { it.volume }) list.addView(heldCard(s, d))
    }

    /** Every held store goes on its nearest fitting vehicle (biggest first); a vehicle's room is used up as stores are added. */
    private fun clubAllHeld(held: List<PlanStop>) {
        val r = result ?: return
        val max = PlanData.types(a).filter { it.on }.maxOfOrNull { it.capacity } ?: 0.0
        val added = HashMap<Int, MutableList<PlanStop>>()
        for (s in held.sortedByDescending { it.volume }) {
            val pick = heldFits(s).firstOrNull { f ->
                val extra = added[f.index].orEmpty()
                f.fits && roomOn(f.load, max) + extra.sumOf { it.volume } + s.volume <= max + 1e-6 &&
                    f.load.codes.size + extra.size + 1 <= maxOf(PlanData.maxStops(a), if (zones[s.code] == Zone.UPCOUNTRY) PlanData.upcountryMaxStops(a) else 0)
            } ?: continue
            added.getOrPut(pick.index) { mutableListOf() } += s
        }
        if (added.isEmpty()) { Toast.makeText(a, R.string.held_all_none, Toast.LENGTH_SHORT).show(); return }
        var plan = PlanData.load(a)
        for ((i, ss) in added) {
            val codes = r.loads[i].codes.toSet() + ss.map { it.code }
            plan = plan.copy(clubs = plan.clubs.filter { it.intersect(codes).isEmpty() } + listOf(codes), noClub = plan.noClub - codes)
        }
        PlanData.save(a, plan)
        PlanData.setForced(a, PlanData.forced(a) + added.values.flatten().map { it.code })
        refresh()
        Toast.makeText(a, a.getString(R.string.held_all_done, added.values.sumOf { it.size }), Toast.LENGTH_SHORT).show()
    }

    /** One held-back store as a card: name, zone, volume, and the vehicles it could club with (nearest first) with the distance. */
    private fun heldCard(s: PlanStop, d: Float): View {
        fun dp(x: Int) = (x * d).toInt()
        val card = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 18 * d; setColor(Ui.color(a, R.color.surface)); setStroke(dp(1), Ui.color(a, R.color.line))
            }
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        val names = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        names.addView(TextView(a).apply {
            text = "${s.code} · ${s.shownName}"; setTextColor(Ui.color(a, R.color.ink)); textSize = 15f
            typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.jakarta_bold)
        })
        names.addView(TextView(a).apply {
            text = Ui.joinNonBlank(zones[s.code]?.let { zoneName(it) }.orEmpty(), s.city)
            setTextColor(Ui.color(a, R.color.muted)); textSize = 12.5f
        })
        head.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(TextView(a).apply {
            text = vol(s.volume); setTextColor(Ui.color(a, R.color.ink)); textSize = 22f
            typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.bricolage_extrabold)
        })
        card.addView(head)
        card.addView(TextView(a).apply {
            text = a.getString(R.string.held_suggest)
            setTextColor(Ui.color(a, R.color.muted)); textSize = 11.5f
            typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.jakarta_semibold)
            setPadding(0, dp(10), 0, dp(4))
        })
        val fits = heldFits(s)
        val good = fits.filter { it.fits }.take(3)
        if (good.isEmpty()) {
            card.addView(TextView(a).apply {
                text = a.getString(R.string.held_suggest_none, km(PlanData.maxClubKm(a)))
                setTextColor(Ui.color(a, R.color.warn_text)); textSize = 12.5f
            })
        } else {
            val group = com.google.android.material.chip.ChipGroup(a).apply { chipSpacingHorizontal = dp(6); chipSpacingVertical = dp(2) }
            for (f in good) {
                val main = f.load.parts.groupBy { it.first.code }.maxByOrNull { (_, ps) -> ps.sumOf { it.second } }?.value?.first()?.first
                group.addView(com.google.android.material.chip.Chip(a).apply {
                    text = a.getString(R.string.held_suggest_item, f.index + 1, main?.shownName.orEmpty(), vol(f.load.volume + s.volume)) +
                        (f.roadKm?.let { " · ≈" + km(it) + " km" } ?: "")
                    textSize = 12f
                    chipBackgroundColor = ColorStateList.valueOf(Ui.color(a, R.color.wait_bg))
                    setTextColor(Ui.color(a, R.color.wait)); chipStrokeWidth = 0f
                    setOnClickListener { clubHeldOnto(s, f.index) }
                })
            }
            card.addView(group)
        }
        val actions = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.END }
        fun action(t: Int, run: () -> Unit) = actions.addView(MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(t); textSize = 12f; setOnClickListener { run() }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        action(R.string.held_club) { clubHeld(s) }
        action(R.string.held_plan_yes) { PlanData.setForced(a, PlanData.forced(a) + s.code); refresh() }
        card.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        card.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(6), dp(16), dp(6)) }
        return card
    }

    /** The DC's local city and state, and how near a store with no city must be to count as local. */
    private fun editZones() {
        val d = a.resources.displayMetrics.density
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0) }
        fun field(hint: Int, value: String, type: Int): TextInputEditText {
            val l = TextInputLayout(a, null, com.google.android.material.R.attr.textInputOutlinedStyle).apply { this.hint = a.getString(hint) }
            val e = TextInputEditText(l.context).apply { setText(value); inputType = type; setSingleLine() }
            l.addView(e)
            box.addView(l, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * d).toInt() })
            return e
        }
        val words = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        val city = field(R.string.zone_field_city, PlanData.dcCity(a), words)
        val state = field(R.string.zone_field_state, PlanData.dcState(a).orEmpty(), words)
        val near = field(R.string.zone_field_km, km(PlanData.localKm(a)), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val num = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val minUp = field(R.string.zone_field_min_up, vol(PlanData.zoneMin(a, Zone.UPCOUNTRY)), num)
        val minNon = field(R.string.zone_field_min_non, vol(PlanData.zoneMin(a, Zone.NON_LOCAL)), num)
        val minLocal = field(R.string.zone_field_min_local, vol(PlanData.zoneMin(a, Zone.LOCAL)), num)
        val bufUp = field(R.string.zone_field_buf_up, vol(PlanData.zoneBuffer(a, Zone.UPCOUNTRY)), num)
        val bufLocal = field(R.string.zone_field_buf_local, vol(PlanData.zoneBuffer(a, Zone.LOCAL)), num)
        val upStops = field(R.string.zone_field_up_stops, PlanData.upcountryMaxStops(a).toString(), InputType.TYPE_CLASS_NUMBER)
        MaterialAlertDialogBuilder(a)
            .setTitle(R.string.zone_title)
            .setMessage(R.string.zone_message)
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                val c = city.text?.toString()?.trim().orEmpty()
                val st = state.text?.toString()?.trim().orEmpty()
                // Saved only when changed, so the city and state worked out from the DC keep following it.
                PlanData.setDcCityState(a,
                    if (c == DispatchZone.dcCityLabel(StoreGeo.dcQuery(a)) && PlanData.dcCityTyped(a).isBlank()) "" else c,
                    if (PlanData.dcStateTyped(a).isBlank() && DispatchZone.canonical(st) == PlanData.dcState(a)) "" else st)
                SheetReader.number(near.text?.toString().orEmpty())?.takeIf { it > 0 }?.let { PlanData.setLocalKm(a, it) }
                for ((z, f) in listOf(Zone.UPCOUNTRY to minUp, Zone.NON_LOCAL to minNon, Zone.LOCAL to minLocal)) {
                    SheetReader.number(f.text?.toString().orEmpty())?.let { PlanData.setZoneMin(a, z, it) }
                }
                for ((z, f) in listOf(Zone.UPCOUNTRY to bufUp, Zone.LOCAL to bufLocal)) {
                    SheetReader.number(f.text?.toString().orEmpty())?.let { PlanData.setZoneBuffer(a, z, it) }
                }
                upStops.text?.toString()?.trim()?.toIntOrNull()?.let { PlanData.setUpcountryMaxStops(a, it) }
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun mapLabels() = PlanMap.Labels(
        dcName = a.getString(R.string.plan_map_dc, StoreGeo.dcQuery(a)),
        vehicle = { n, type, part -> a.getString(R.string.plan_map_pin_vehicle, n, type ?: a.getString(R.string.plan_no_type), vol(part)) },
        km = { a.getString(R.string.plan_km_from_dc, km(it)) }
    )

    /** The small map: DC and the day's stores as pins; hidden until there is a plan. */
    private fun showMap(r: PlanResult, stops: List<PlanStop>) {
        if (r.loads.isEmpty()) { mapCard.visibility = View.GONE; return }
        mapCard.visibility = View.VISIBLE
        val m = map ?: try {
            PlanMap.newMap(a, inScroll = true).also {
                mapBox.addView(it, android.widget.FrameLayout.LayoutParams(-1, -1))
                map = it
            }
        } catch (e: Throwable) { mapCard.visibility = View.GONE; return }
        PlanMap.show(m, shownResult(), places, dcPlace, mapLabels(), shown.map { it.index + 1 })
        val shownCodes = shown.flatMap { it.value.codes }.distinct()
        val total = shownCodes.size
        val pinned = shownCodes.count { it in places }      // stores, not pins: a store on two vehicles is one store
        mapText.text = if (pinned == 0) a.getString(R.string.plan_map_none) else a.getString(R.string.plan_map_text, pinned, total)
    }

    /** How many stores are on the map, and from where; looks up the ones missing (once a day for a store not found). */
    /** "N stores need their exact location" – asks them one by one; added to the Store Master as well. */
    private val pinPrompt: MaterialButton by lazy {
        MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).also { b ->
            b.setIconResource(R.drawable.ic_pin)
            // A slim amber banner inside the card: tap to give the missing locations.
            b.isAllCaps = false
            b.textSize = 12.5f
            b.minHeight = 0; b.minimumHeight = 0
            b.insetTop = 0; b.insetBottom = 0
            b.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            b.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            b.backgroundTintList = android.content.res.ColorStateList.valueOf(Ui.color(a, R.color.warn_bg))
            b.strokeColor = android.content.res.ColorStateList.valueOf(Ui.color(a, R.color.warn_line))
            b.setTextColor(Ui.color(a, R.color.chk))
            b.iconTint = android.content.res.ColorStateList.valueOf(Ui.color(a, R.color.chk))
            (geoText.parent as? android.view.ViewGroup)?.let { p ->
                val d = a.resources.displayMetrics.density
                p.addView(b, p.indexOfChild(geoText) + 1, android.view.ViewGroup.MarginLayoutParams(-1, -2).apply {
                    topMargin = (6 * d).toInt()
                })
            }
        }
    }

    private fun showPinPrompt(stops: List<PlanStop>) {
        val todo = stops.distinctBy { it.code }.filter { StoreGeo.kind(a, it.code) != StoreGeo.Kind.EXACT }
        pinPrompt.visibility = if (todo.isEmpty()) View.GONE else View.VISIBLE
        if (todo.isEmpty()) return
        pinPrompt.text = a.resources.getQuantityString(R.plurals.sm_plan_prompt, todo.size, todo.size)
        pinPrompt.setOnClickListener {
            val list = todo.map { Store(it.code, it.shownName, it.city, it.region) }
            StoreLocations.addToMaster(a, list)
            StoreLocations.askOneByOne(a, list) { refresh() }
        }
    }

    private fun showGeo(stops: List<PlanStop>) {
        try { showPinPrompt(stops) } catch (e: Exception) { }
        if (stops.isEmpty()) { geoText.visibility = View.GONE; return }
        geoText.visibility = View.VISIBLE
        val codes = stops.map { it.code }.distinct()
        val onMap = codes.count { it in places }
        val dc = dcPlace
        if (onMap < codes.size || dc == null) StoreGeo.fill(a, stops) { if (stops.isNotEmpty()) refresh() }
        geoText.text = when {
            StoreGeo.busy -> a.getString(R.string.plan_geo_busy, onMap, codes.size)
            onMap == 0 -> a.getString(R.string.plan_geo_none)
            dc == null -> a.getString(R.string.plan_geo_no_dc, onMap, codes.size)
            else -> a.getString(R.string.plan_geo_line, onMap, codes.size, StoreGeo.dcQuery(a), km(PlanData.nearKm(a)))
        }
    }

    /** The DC's place on the map, and how close stores must be to count as nearby. */
    private fun editMap() {
        val d = a.resources.displayMetrics.density
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0) }
        fun field(hint: Int, value: String, type: Int): TextInputEditText {
            val l = TextInputLayout(a, null, com.google.android.material.R.attr.textInputOutlinedStyle).apply { this.hint = a.getString(hint) }
            val e = TextInputEditText(l.context).apply { setText(value); inputType = type; setSingleLine() }
            l.addView(e)
            box.addView(l, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * d).toInt() })
            return e
        }
        val dcWas = StoreGeo.dcQuery(a)
        val dcField = field(R.string.plan_field_dc, dcWas, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val near = field(R.string.plan_field_near, km(PlanData.nearKm(a)), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        MaterialAlertDialogBuilder(a)
            .setTitle(R.string.plan_map_title)
            .setMessage(R.string.plan_map_message)
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                SheetReader.number(near.text?.toString().orEmpty())?.takeIf { it > 0 }?.let { PlanData.setNearKm(a, it) }
                val q = dcField.text?.toString()?.trim().orEmpty()
                if (q.isNotEmpty() && (q != dcWas || dcPlace == null)) {
                    StoreGeo.setDcPlace(a, q) { found ->
                        Toast.makeText(a, if (found) a.getString(R.string.plan_place_set, q) else a.getString(R.string.plan_place_not_found, q), Toast.LENGTH_LONG).show()
                        refresh()
                    }
                }
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun export() {
        chooseScope { r, tag ->
            if (r.loads.isEmpty()) { Toast.makeText(a, R.string.nothing_to_export, Toast.LENGTH_SHORT).show(); return@chooseScope }
            val day = SimpleDateFormat("dd-MM-yyyy", Locale.US).format(Date(PlanData.load(a).created.takeIf { it > 0 } ?: System.currentTimeMillis()))
            Exporter.deliverSheets(a, "Vehicle_Planning_Report_$day$tag.xlsx", planReport(r), numbers = true)
        }
    }

    /**
     * With a zone filter or search on, asks whether to export the overall plan (every vehicle) or only what is shown;
     * with none on, exports the overall plan straight away.
     */
    private fun chooseScope(go: (r: PlanResult, tag: String) -> Unit) {
        val whole = result ?: return
        val shownR = shownResult() ?: return
        val tag = zoneFilter?.let { "_" + zoneName(it).replace(Regex("[^A-Za-z]"), "") }.orEmpty()
        if (shownR === whole) { go(whole, ""); return }
        MaterialAlertDialogBuilder(a)
            .setTitle(R.string.plan_export_scope_title)
            .setItems(arrayOf(a.getString(R.string.plan_export_overall, whole.vehicles), a.getString(R.string.plan_export_shown, shownR.vehicles))) { _, which ->
                if (which == 0) go(whole, "") else go(shownR, tag)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Exports only the clubbed vehicles. */
    private fun exportClubbing() {
        chooseScope { r, tag ->
            val sheet = clubbingSheet(r)
            if (sheet.rows.size <= 1) { Toast.makeText(a, R.string.nothing_to_export, Toast.LENGTH_SHORT).show(); return@chooseScope }
            val day = SimpleDateFormat("dd-MM-yyyy", Locale.US).format(Date(PlanData.load(a).created.takeIf { it > 0 } ?: System.currentTimeMillis()))
            Exporter.deliverSheets(a, "Vehicle_Clubbing_Report_$day$tag.xlsx", listOf(sheet), numbers = true)
        }
    }

    /** One line per clubbed vehicle: its stores in route order, store-to-store road km, trip km from the DC and the extra km clubbing adds. */
    private fun clubbingSheet(r: PlanResult): XlsxWriter.Sheet {
        fun n(v: Double) = "%.3f".format(Locale.US, v).trimEnd('0').trimEnd('.')
        val all = result?.loads.orEmpty()
        val rows = mutableListOf(listOf("Vehicle", "Cities", "Zone", "Region", "Vehicle Type", "Capacity", "Load Volume", "Fill %", "Stops",
            "Route (ship-to)", "Stores", "Store to Store km", "Trip km (DC)", "Extra km", "Boxes", "Total Wght"))
        r.loads.filter { it.clubbed }.forEach { l ->
            val no = all.indexOf(l).let { if (it >= 0) it + 1 else r.loads.indexOf(l) + 1 }
            val pts = l.codes.map { places[it] }
            val between = if (l.codes.size > 1 && pts.all { it != null }) pts.filterNotNull().let { p -> RoadKm.cached(a, p) ?: RoadKm.straight(p) } else null
            val stores = l.parts.groupBy { it.first.code }.entries.joinToString(" + ") { (c, ps) -> "$c ${ps.first().first.shownName} (${n(ps.sumOf { it.second })})" }
            rows += listOf(no.toString(), l.parts.map { cityOf(it.first) }.distinct().joinToString(", "), zoneName(loadZone(l)), l.cluster, l.type?.name ?: "Too big",
                l.type?.let { n(it.capacity) }.orEmpty(), n(l.volume), "${Math.round(l.fill * 100)}", l.codes.size.toString(),
                l.codes.joinToString(" > "), stores,
                between?.let { Math.round(it).toString() }.orEmpty(), l.routeKm?.let { Math.round(it).toString() }.orEmpty(),
                l.extraKm?.let { Math.round(it).toString() }.orEmpty(),
                l.parts.distinctBy { it.first.code }.sumOf { it.first.boxes }.toString(),
                n(l.parts.distinctBy { it.first.code }.sumOf { it.first.weight }))
        }
        return XlsxWriter.Sheet("Clubbing", rows, listOf(8, 22, 11, 12, 13, 9, 11, 7, 6, 22, 52, 14, 11, 9, 8, 11))
    }

    /**
     * The vehicle planning report: Summary (one line per vehicle), Store Lines (one line per store on each vehicle),
     * Clubbing (clubbed vehicles only), By Size, By City, and Held stores.
     */
    private fun planReport(r: PlanResult): List<XlsxWriter.Sheet> {
        fun n(v: Double) = "%.3f".format(Locale.US, v).trimEnd('0').trimEnd('.')
        val plan = PlanData.load(a)
        val all = result?.loads.orEmpty()
        val summary = mutableListOf(listOf("Vehicle", "Cities", "Zone", "Region", "Vehicle Type", "Size", "Capacity", "Load Volume", "Fill %", "Free Volume",
            "Stops", "Stores", "Clubbed", "Trip km (DC)", "Extra km", "Store to Store km", "Boxes", "Total Wght"))
        r.loads.forEach { l ->
            val no = all.indexOf(l).let { if (it >= 0) it + 1 else r.loads.indexOf(l) + 1 }
            val pts = l.codes.map { places[it] }
            val between = if (l.codes.size > 1 && pts.all { it != null }) pts.filterNotNull().let { p -> RoadKm.cached(a, p) ?: RoadKm.straight(p) } else null
            val stores = l.parts.groupBy { it.first.code }.entries.joinToString(" + ") { (c, ps) -> "$c ${ps.first().first.shownName} (${n(ps.sumOf { it.second })})" }
            summary += listOf(no.toString(), l.parts.map { cityOf(it.first) }.distinct().joinToString(", "),
                zoneName(loadZone(l)), l.cluster, l.type?.name ?: "Too big",
                if (l.codes.any { plan.sizes.containsKey(it) }) "By hand" else "Auto",
                l.type?.let { n(it.capacity) }.orEmpty(), n(l.volume), "${Math.round(l.fill * 100)}",
                l.type?.let { n(maxOf(0.0, it.capacity - l.volume)) }.orEmpty(), l.codes.size.toString(), stores,
                if (l.clubbed) "Yes" else "",
                l.routeKm?.let { Math.round(it).toString() }.orEmpty(), if (l.clubbed) l.extraKm?.let { Math.round(it).toString() }.orEmpty() else "",
                between?.let { Math.round(it).toString() }.orEmpty(),
                l.parts.distinctBy { it.first.code }.sumOf { it.first.boxes }.toString(), n(l.parts.distinctBy { it.first.code }.sumOf { it.first.weight }))
        }
        val cap = r.loads.sumOf { it.type?.capacity ?: 0.0 }
        summary += List(18) { "" }
        summary += listOf("TOTAL", "", "", "", "", "", n(cap), n(r.totalVolume), "${Math.round(r.fill * 100)}", n(maxOf(0.0, cap - r.totalVolume)),
            "", "${r.vehicles} vehicles", "${r.loads.count { it.clubbed }} clubbed") + List(5) { "" }

        val bySize = mutableListOf(listOf("Vehicle Type", "Vehicles", "Capacity", "Total Capacity", "Load Volume", "Fill %", "Clubbed"))
        for ((t, c) in r.byType) {
            val ls = r.loads.filter { it.type?.name == t.name }
            val tc = t.capacity * c
            bySize += listOf(t.name, c.toString(), n(t.capacity), n(tc), n(ls.sumOf { it.volume }),
                if (tc > 0) "${Math.round(ls.sumOf { it.volume } / tc * 100)}" else "", ls.count { it.clubbed }.toString())
        }
        bySize += listOf("TOTAL", r.vehicles.toString(), "", n(cap), n(r.totalVolume), "${Math.round(r.fill * 100)}", r.loads.count { it.clubbed }.toString())

        val byCity = mutableListOf(listOf("City", "Region", "Zone", "Stores", "Volume", "Vehicles", "Direct", "Clubbed"))
        r.loads.flatMap { l -> l.parts.map { it.first } }.distinctBy { it.code }.groupBy { cityOf(it) }.forEach { (c, ss) ->
            val ls = r.loads.filter { l -> l.parts.any { cityOf(it.first) == c } }
            val clubbed = ls.count { it.codes.size > 1 }
            byCity += listOf(c, ss.map { it.region.ifBlank { it.circle } }.distinct().joinToString(", "),
                ss.mapNotNull { zones[it.code] }.distinct().joinToString(", ") { zoneName(it) }, ss.size.toString(),
                n(r.loads.sumOf { l -> l.parts.filter { cityOf(it.first) == c }.sumOf { it.second } }),
                ls.size.toString(), (ls.size - clubbed).toString(), clubbed.toString())
        }

        val held = mutableListOf(listOf("Ship-To", "Name", "City", "Region", "Zone", "Volume", "Reason"))
        result?.held.orEmpty().forEach { s ->
            held += listOf(s.code, s.shownName, s.city, s.region.ifBlank { s.circle }, zones[s.code]?.let { zoneName(it) }.orEmpty(), n(s.volume),
                "Below zone minimum, no vehicle going its way")
        }

        return listOf(
            XlsxWriter.Sheet("Summary", summary, listOf(8, 22, 11, 12, 13, 9, 9, 11, 7, 10, 6, 48, 8, 11, 9, 14, 8, 11)),
            XlsxWriter.Sheet("Store Lines", VehiclePlanner.exportRows(r) { zoneName(loadZone(it)) }, VehiclePlanner.EXPORT_WIDTHS),
            clubbingSheet(r),
            XlsxWriter.Sheet("By Size", bySize, listOf(16, 10, 10, 14, 13, 8, 9)),
            XlsxWriter.Sheet("By City", byCity, listOf(20, 14, 14, 8, 11, 10, 8, 9)),
            XlsxWriter.Sheet("Held", held, listOf(10, 30, 16, 14, 12, 10, 40))
        )
    }

    // ---------- Reading the sheet ----------

    /** Reads sheet photos one after another and adds their stores to the plan. */
    fun readPhotos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val wait = MaterialAlertDialogBuilder(a).setMessage(a.getString(R.string.plan_reading, 1, uris.size)).setCancelable(false).show()
        val before = PlanData.load(a).sources.count { it.label.startsWith(a.getString(R.string.plan_photo_label_prefix)) }
        val lines = mutableListOf<String>()
        var failed: Exception? = null
        fun next(i: Int) {
            if (i >= uris.size) {
                wait.dismiss()
                refresh()
                showReadSummary(lines, failed)
                return
            }
            wait.setMessage(a.getString(R.string.plan_reading, i + 1, uris.size))
            PlanData.readPhoto(a, uris[i]) { words, e ->
                val label = a.getString(R.string.plan_photo_label, before + i + 1)
                if (words == null) {
                    failed = e
                    lines += a.getString(R.string.plan_read_failed_line, label)
                } else {
                    val res = SheetReader.fromWords(words, MasterData.get(a).stores.associate { it.code.trim() to it.name })
                    PlanData.add(a, label, res)
                    lines += summaryLine(label, res)
                }
                next(i + 1)
            }
        }
        next(0)
    }

    fun readExcel(uri: Uri) {
        val res = try {
            val bytes = a.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
            SheetReader.fromRows(VehicleListImporter.xlsxSheets(bytes))
        } catch (e: Exception) {
            Toast.makeText(a, a.getString(R.string.plan_excel_failed, e.message ?: ""), Toast.LENGTH_LONG).show(); return
        }
        if (res.stops.isEmpty()) { Toast.makeText(a, R.string.plan_excel_empty, Toast.LENGTH_LONG).show(); return }
        val label = a.getString(R.string.plan_excel_label)
        PlanData.add(a, label, res)
        refresh()
        showReadSummary(listOf(summaryLine(label, res)), null)
    }

    private fun summaryLine(label: String, res: SheetReader.Result): String {
        val t = res.sheetTotal
        return label + ": " + a.getString(R.string.plan_source_rows, res.stops.size) + when {
            t == null -> ""
            res.totalOk -> " · " + a.getString(R.string.plan_total_ok, vol(t))
            else -> " · " + a.getString(R.string.plan_total_bad, vol(t), vol(res.readTotal))
        }
    }

    private fun showReadSummary(lines: List<String>, failed: Exception?) {
        val msg = buildString {
            append(lines.joinToString("\n"))
            if (failed != null) append("\n\n").append(a.getString(R.string.plan_read_failed_hint))
            append("\n\n").append(a.getString(R.string.plan_read_check))
        }
        MaterialAlertDialogBuilder(a).setTitle(R.string.plan_read_title).setMessage(msg).setPositiveButton(R.string.done, null).show()
    }
}
