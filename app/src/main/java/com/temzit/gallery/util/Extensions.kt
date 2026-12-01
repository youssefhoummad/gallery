package com.temzit.gallery.util

import android.content.Context
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val arDigits = charArrayOf('٠','١','٢','٣','٤','٥','٦','٧','٨','٩')

/** Arabic-Indic digits -> Western digits (0-9), per the app's digit style. */
fun String.toWesternDigits(): String {
    var s = this
    for (i in arDigits.indices) s = s.replace(arDigits[i], '0' + i)
    return s
}

fun dayStart(ms: Long): Long {
    val cal = Calendar.getInstance()
    cal.timeInMillis = ms
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    return cal.timeInMillis
}

fun formatDay(ms: Long): String {
    val today = dayStart(System.currentTimeMillis())
    val day = dayStart(ms)
    return when (day) {
        today -> "اليوم"
        today - 24L * 60 * 60 * 1000 -> "أمس"
        else -> SimpleDateFormat("d MMMM yyyy", Locale("ar")).format(Date(day)).toWesternDigits()
    }
}

fun formatDateTime(ms: Long): String =
    SimpleDateFormat("d MMMM yyyy، h:mm a", Locale("ar")).format(Date(ms)).toWesternDigits()

fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 \u0628"
    val units = arrayOf("\u0628", "\u0643.\u0628", "\u0645.\u0628", "\u062c.\u0628")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return String.format(Locale.US, if (i == 0) "%.0f %s" else "%.1f %s", v, units[i])
}

fun formatDuration(ms: Long): String {
    if (ms <= 0) return ""
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
