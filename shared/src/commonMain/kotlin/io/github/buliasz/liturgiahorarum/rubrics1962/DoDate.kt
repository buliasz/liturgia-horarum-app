// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.rubrics1962

/**
 * Date arithmetic of Divinum Officium (DivinumOfficium/Date.pm): the names of the liturgical weeks
 * (`Adv1`, `Nat25`, `Epi3`, `Quadp2`, `Quad6`, `Pasc0`, `Pent12`, …) and the day keys of the sanctoral (`mm-dd`).
 * Days of the year count from 1; days of the week from 0 (Sunday).
 */
internal object DoDate {
    private val monthsUp = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)

    fun leapYear(year: Int): Boolean = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)

    fun dateToYdays(day: Int, month: Int, year: Int): Int =
        monthsUp[month - 1] + day + if (month > 2 && leapYear(year)) 1 else 0

    /** @return (day, month, year) */
    fun ydaysToDate(days: Int, year: Int): Triple<Int, Int, Int> {
        val months = intArrayOf(0, 31, if (leapYear(year)) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        var month = 1
        var day = days
        while (month < 13 && day > months[month]) {
            day -= months[month]
            month++
        }
        return Triple(day, month, year)
    }

    fun dayOfWeek(day: Int, month: Int, year: Int): Int =
        ((year.toLong() * 365 + (year - 1) / 4 - (year - 1) / 100 + (year - 1) / 400 - 1 + dateToYdays(day, month, year)) % 7).toInt()

    /** Easter Sunday: (day, month). */
    fun easter(year: Int): Pair<Int, Int> {
        val g = year % 19
        val c = year / 100
        val h = (c - c / 4 - (8 * c + 13) / 25 + 19 * g + 15) % 30
        val i = h - (h / 28) * (1 - (h / 28) * (29 / (h + 1)) * ((21 - g) / 11))
        val j = (year + year / 4 + i + 2 - c + c / 4) % 7
        val l = i - j
        val month = 3 + (l + 40) / 44
        val day = l + 28 - 31 * (month / 4)
        return day to month
    }

    /** Day of the year of the first Sunday of Advent. */
    fun advent(year: Int): Int {
        val christmas = dateToYdays(25, 12, year)
        val dow = dayOfWeek(25, 12, year).let { if (it == 0) 7 else it }
        return christmas - dow - 21
    }

    fun week(day: Int, month: Int, year: Int, tomorrow: Boolean = false, missa: Boolean = false): String {
        var t = dateToYdays(day, month, year)
        if (tomorrow) t++
        val advent1 = advent(year)
        val christmas = dateToYdays(25, 12, year)
        val tDay = if (tomorrow) day + 1 else day
        if (t >= advent1) {
            if (t < christmas) {
                val n = 1 + (t - advent1).floorDiv(7)
                if (month == 11 || day < 25) return "Adv$n"
            }
            return "Nat$tDay"
        }
        val ordtime = 6 + 7 - dayOfWeek(6, 1, year)
        if (month == 1 && t < ordtime) return "Nat" + tDay.toString().padStart(2, '0')
        val (ed, em) = easter(year)
        val easter = dateToYdays(ed, em, year)
        if (t < easter - 63) return "Epi" + ((t - ordtime).floorDiv(7) + 1)
        if (t < easter - 56) return "Quadp1"
        if (t < easter - 49) return "Quadp2"
        if (t < easter - 42) return "Quadp3"
        if (t < easter) return "Quad" + (1 + (t - (easter - 42)).floorDiv(7))
        if (t < easter + 56) return "Pasc" + (t - easter).floorDiv(7)
        val n = (t - (easter + 49)).floorDiv(7)
        if (n < 23) return "Pent" + n.toString().padStart(2, '0')
        val wdist = (advent1 - t + 6).floorDiv(7)
        if (wdist < 2) return "Pent24"
        if (n == 23) return "Pent23"
        return if (missa) "PentEpi${8 - wdist}" else "Epi${8 - wdist}"
    }

    /** Key of the sanctoral (`mm-dd`); in leap years 24 February is `02-29` and the following days shift back. */
    fun sday(month: Int, day: Int, year: Int): String {
        var d = day
        if (leapYear(year) && month == 2) {
            if (d == 24) d = 29 else if (d > 24) d -= 1
        }
        return month.toString().padStart(2, '0') + "-" + d.toString().padStart(2, '0')
    }

    fun nextSday(month: Int, day: Int, year: Int): String {
        val time = dateToYdays(day, month, year) + 1
        return if (time > 365 && (!leapYear(year) || time == 367)) sday(1, 1, year + 1)
        else ydaysToDate(time, year).let { (d, m, y) -> sday(m, d, y) }
    }

    /** Week of the month of the scripture of August to November (`mmw-d`), or "" outside that season. */
    fun monthday(day: Int, month: Int, year: Int, modernStyle: Boolean, tomorrow: Boolean): String {
        if (month < 7) return ""
        val leap = if (leapYear(year)) 1 else 0
        var dayOfYear = dateToYdays(day, month, year)
        if (tomorrow) dayOfYear++
        var litMonth = 0
        val firstSunday = mutableListOf<Int>()
        for (m in 8..12) {
            val firstOfMonth = monthsUp[m - 1] + 1 + leap
            val dow = dayOfWeek(1, m, year)
            var first = firstOfMonth - dow
            if (dow >= 4 || (dow != 0 && modernStyle)) first += 7
            firstSunday += first
            if (dayOfYear >= first) litMonth = m else break
        }
        if (litMonth == 0) return ""
        var advent = 0
        if (litMonth > 10) {
            advent = advent(year)
            if (dayOfYear >= advent) return ""
        }
        var week = (dayOfYear - firstSunday[litMonth - 8]) / 7
        if (litMonth == 10 && modernStyle && week >= 2 && ydaysToDate(firstSunday[10 - 8], year).first >= 4) week++
        if (litMonth == 11 && (week > 0 || modernStyle)) {
            week = 4 - (advent - dayOfYear - 1).floorDiv(7)
            if (modernStyle && week == 1) week = 0
        }
        var dow = dayOfWeek(day, month, year)
        if (tomorrow) dow = (dow + 1) % 7
        return litMonth.toString().padStart(2, '0') + (week + 1) + "-" + dow
    }
}
