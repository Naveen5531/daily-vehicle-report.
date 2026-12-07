package com.logistics.vehiclereport

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Your last outgoing call to a driver, read from this phone's call log (needs the Call log permission). */
object CallHistory {
    const val PERMISSION = Manifest.permission.READ_CALL_LOG
    const val REQUEST_CODE = 7310

    data class Last(val time: Long, val seconds: Long)

    fun allowed(c: Context) =
        ContextCompat.checkSelfPermission(c, PERMISSION) == PackageManager.PERMISSION_GRANTED

    private fun last10(s: String) = s.filter { it.isDigit() }.takeLast(10)

    /**
     * The newest outgoing call to this mobile since [since] (default: the start of today), or null.
     * Matches on the last 10 digits. Calls from earlier days are not shown.
     */
    fun lastOutgoing(c: Context, mobile: String, since: Long = ReportBuilder.startOfDay()): Last? {
        val digits = last10(mobile)
        if (digits.length < 10 || !allowed(c)) return null
        return try {
            c.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.DATE, CallLog.Calls.DURATION),
                "${CallLog.Calls.TYPE} = ? AND ${CallLog.Calls.NUMBER} LIKE ? AND ${CallLog.Calls.DATE} >= ?",
                arrayOf(CallLog.Calls.OUTGOING_TYPE.toString(), "%$digits", since.toString()),
                "${CallLog.Calls.DATE} DESC"
            )?.use { cur ->
                if (cur.moveToFirst()) Last(cur.getLong(0), cur.getLong(1)) else null
            }
        } catch (e: SecurityException) {
            null
        }
    }

    /** "Sun 6 Dec · 09:49 am · 3 min", or "not answered" when the call never connected. */
    fun describe(l: Last): String {
        val at = SimpleDateFormat("EEE d MMM · hh:mm a", Locale.getDefault()).format(Date(l.time))
        return if (l.seconds > 0) "$at · ${(l.seconds + 59) / 60} min" else "$at · not answered"
    }
}
