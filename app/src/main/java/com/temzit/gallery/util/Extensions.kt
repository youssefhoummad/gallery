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

fun appLocale(): Locale {
    val requested = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()
    return if (requested.language == "en") Locale.ENGLISH else Locale("ar")
}

fun formatDay(ms: Long, locale: Locale = appLocale()): String {
    val today = dayStart(System.currentTimeMillis())
    val yesterday = Calendar.getInstance().apply { timeInMillis = today; add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
    val ar = locale.language == "ar"
    return when (val day = dayStart(ms)) {
        today -> if (ar) "اليوم" else "Today"
        yesterday -> if (ar) "أمس" else "Yesterday"
        else -> SimpleDateFormat("d MMMM yyyy", locale).format(Date(day)).toWesternDigits()
    }
}

fun formatDateTime(ms: Long, locale: Locale = appLocale()): String =
    SimpleDateFormat(if (locale.language == "ar") "d MMMM yyyy، h:mm a" else "d MMMM yyyy, h:mm a", locale).format(Date(ms)).toWesternDigits()

/** The date half of the info sheet line; tapped to edit the date on its own. */
fun formatDateOnly(ms: Long, locale: Locale = appLocale()): String =
    SimpleDateFormat("d MMMM yyyy", locale).format(Date(ms)).toWesternDigits()

/** The time half of the info sheet line; tapped to edit the time on its own. */
fun formatTimeOnly(ms: Long, locale: Locale = appLocale()): String =
    SimpleDateFormat("h:mm a", locale).format(Date(ms)).toWesternDigits()

fun formatSize(bytes: Long, locale: Locale = appLocale()): String {
    val units = if (locale.language == "ar") arrayOf("ب", "ك.ب", "م.ب", "ج.ب") else arrayOf("B", "KB", "MB", "GB")
    var v = bytes.coerceAtLeast(0).toDouble()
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
