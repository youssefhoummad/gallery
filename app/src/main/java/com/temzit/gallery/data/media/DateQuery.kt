package com.temzit.gallery.data.media

import java.util.Calendar

/**
 * Turns a search text such as "يناير 2025", "January 2025", "janvier 2025", "01/2025",
 * "2025-01", "2025" or "15/01/2025" into date ranges (epoch ms). Returns null when the
 * text is not a date, so the caller falls back to plain name search.
 */
object DateQuery {
    data class Range(val from: Long, val to: Long)

    private val months: Map<String, Int> = buildMap {
        fun add(m: Int, vararg names: String) = names.forEach { put(norm(it), m) }
        add(1, "يناير", "كانون الثاني", "janvier", "january", "jan", "janv")
        add(2, "فبراير", "شباط", "février", "fevrier", "february", "feb", "fev", "fév")
        add(3, "مارس", "آذار", "mars", "march", "mar")
        add(4, "أبريل", "ابريل", "نيسان", "avril", "april", "apr", "avr")
        add(5, "مايو", "ماي", "أيار", "mai", "may")
        add(6, "يونيو", "يونيه", "حزيران", "juin", "june", "jun")
        add(7, "يوليو", "يوليوز", "تموز", "juillet", "july", "jul", "juil")
        add(8, "أغسطس", "غشت", "آب", "août", "aout", "august", "aug")
        add(9, "سبتمبر", "شتنبر", "أيلول", "septembre", "september", "sep", "sept")
        add(10, "أكتوبر", "تشرين الأول", "octobre", "october", "oct")
        add(11, "نوفمبر", "نونبر", "تشرين الثاني", "novembre", "november", "nov")
        add(12, "ديسمبر", "دجنبر", "كانون الأول", "décembre", "decembre", "december", "dec", "déc")
    }

    private fun norm(s: String): String {
        var t = s.lowercase().trim()
        for (i in "٠١٢٣٤٥٦٧٨٩".indices) t = t.replace("٠١٢٣٤٥٦٧٨٩"[i], '0' + i)
        t = t.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ي').replace('ة', 'ه')
        t = t.replace('é', 'e').replace('è', 'e').replace('û', 'u').replace('ô', 'o')
        return t.replace(Regex("\\s+"), " ")
    }

    private fun month(y: Int, m: Int): Range {
        val a = Calendar.getInstance().apply { clear(); set(y, m - 1, 1) }
        val b = Calendar.getInstance().apply { clear(); set(y, m - 1, 1); add(Calendar.MONTH, 1) }
        return Range(a.timeInMillis, b.timeInMillis)
    }

    private fun year(y: Int): Range {
        val a = Calendar.getInstance().apply { clear(); set(y, 0, 1) }
        val b = Calendar.getInstance().apply { clear(); set(y + 1, 0, 1) }
        return Range(a.timeInMillis, b.timeInMillis)
    }

    private fun day(y: Int, m: Int, d: Int): Range {
        val a = Calendar.getInstance().apply { clear(); set(y, m - 1, d) }
        val b = Calendar.getInstance().apply { clear(); set(y, m - 1, d); add(Calendar.DAY_OF_MONTH, 1) }
        return Range(a.timeInMillis, b.timeInMillis)
    }

    private fun validYear(y: Int) = y in 1970..2100

    fun parse(raw: String): List<Range>? {
        var t = norm(raw)
        if (t.isEmpty()) return null
        // Longest month names first so "تشرين الاول" wins over shorter ones.
        for ((name, m) in months.entries.sortedByDescending { it.key.length }) {
            val re = Regex("(?<![\\p{L}])" + Regex.escape(name) + "(?![\\p{L}])")
            if (re.containsMatchIn(t)) {
                val rest = re.replace(t, " ").replace(Regex("[\\s,/\\-.]+"), " ").trim()
                val y = rest.toIntOrNull()
                return when {
                    rest.isEmpty() -> {
                        val now = Calendar.getInstance().get(Calendar.YEAR)
                        (1990..now).map { month(it, m) }
                    }
                    y != null && validYear(y) -> listOf(month(y, m))
                    else -> null
                }
            }
        }
        Regex("^(\\d{4})$").find(t)?.let {
            val y = it.groupValues[1].toInt(); return if (validYear(y)) listOf(year(y)) else null
        }
        Regex("^(\\d{1,2})\\s*[/\\-.]\\s*(\\d{4})$").find(t)?.let {
            val m = it.groupValues[1].toInt(); val y = it.groupValues[2].toInt()
            return if (m in 1..12 && validYear(y)) listOf(month(y, m)) else null
        }
        Regex("^(\\d{4})\\s*[/\\-.]\\s*(\\d{1,2})$").find(t)?.let {
            val y = it.groupValues[1].toInt(); val m = it.groupValues[2].toInt()
            return if (m in 1..12 && validYear(y)) listOf(month(y, m)) else null
        }
        Regex("^(\\d{1,2})\\s*[/\\-.]\\s*(\\d{1,2})\\s*[/\\-.]\\s*(\\d{4})$").find(t)?.let {
            val d = it.groupValues[1].toInt(); val m = it.groupValues[2].toInt(); val y = it.groupValues[3].toInt()
            return if (d in 1..31 && m in 1..12 && validYear(y)) listOf(day(y, m, d)) else null
        }
        return null
    }
}
