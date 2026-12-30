// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import kotlinx.datetime.*

/** Eastertide: the fifty days from Easter Sunday to Pentecost, both included. */
internal fun isEastertide(date: LocalDate): Boolean = getEasterDate(date.year).let { date >= it && date <= it.plusDays(49) }

/** From Easter Sunday to the Second Sunday of Easter. */
internal fun isEasterOctave(date: LocalDate): Boolean = getEasterDate(date.year).let { date >= it && date <= it.plusDays(7) }

/** The ending of the fixed texts proper to Holy Thursday, Good Friday and Holy Saturday; null on other days. */
internal fun triduumDayKey(date: LocalDate): String? = when (date) {
    getEasterDate(date.year).plusDays(-3) -> "holy-thursday"
    getEasterDate(date.year).plusDays(-2) -> "good-friday"
    getEasterDate(date.year).plusDays(-1) -> "holy-saturday"
    else -> null
}

/**
 * Whether the opening of the hours ("O God, come to my assistance") goes without its Alleluia: from Ash Wednesday to Night
 * Prayer of Holy Saturday, whatever is celebrated. [isEvening] stands for Evening Prayer and Night Prayer.
 */
internal fun isOpeningWithoutAlleluia(date: LocalDate, isEvening: Boolean): Boolean =
    triduumDayKey(date) != null || SeasonKeys.isLent(calculateLiturgicalPeriodWeek(date, isEvening))

/** 17-24 December, when the texts of Advent go by the date. The evening of the 24th belongs to Christmas. */
internal fun isLateAdvent(date: LocalDate, isEvening: Boolean): Boolean =
    date.monthNumber == 12 && date.dayOfMonth in 17..(if (isEvening) 23 else 24)

/** The number of days after the Epiphany (1 on 7 January) in Christmas time, when the texts go by it; null on other days. */
internal fun daysAfterEpiphany(date: LocalDate, liturgicalPeriodWeek: String): Int? =
    if (liturgicalPeriodWeek == SeasonKeys.CHRISTMAS && date.monthNumber == 1 && date.dayOfMonth in 7..12) date.dayOfMonth - 6 else null

/**
 * Whether the office of a Sunday on [date] (17-24 December; also its evening before) takes [field] from the texts written
 * under the date ("17 December") instead of its own ones.
 */
internal fun isOfDateOnLateAdventSunday(officeName: String, field: String, date: LocalDate): Boolean {
    val day = date.dayOfMonth
    val isSunday = date.dayOfWeek == DayOfWeek.SUNDAY
    return when {
        // The psalms are those of the Sunday; only the antiphons of Morning Prayer of the 24th are proper to the date.
        field.startsWith("psalm") -> day == 24 && officeName == "MorningPrayer" && field.endsWith("antiphon")
        day == 24 || field == "hymn" || field == "antiphon" -> true
        officeName == "OfficeOfReadings" -> field == "verset" || field.startsWith("big_reading_")
        field.endsWith("canticle_antiphon") -> officeName == "EveningPrayer" || day in setOf(17, 21, 23)
        // The Third Sunday; the Fourth has its own ones.
        field == "intercessions" -> isSunday && day == 17
        else -> false
    }
}

fun getEasterDate(year: Int): LocalDate {
    val a = year % 19
    val b = year / 100
    val c = year % 100
    val d = b / 4
    val e = b % 4
    val f = (b + 8) / 25
    val g = (b - f + 1) / 3
    val h = (19 * a + b - d - g + 15) % 30
    val i = c / 4
    val k = c % 4
    val l = (32 + 2 * e + 2 * i - h - k) % 7
    val m = (a + 11 * h + 22 * l) / 451
    val n = (h + l - 7 * m + 114) / 31
    val p = (h + l - 7 * m + 114) % 31
    
    return LocalDate(year, n, p + 1)
}

fun LocalDate.toDbDateString(): String {
    return "${this.year}-${this.monthNumber.toString().padStart(2, '0')}-${this.dayOfMonth.toString().padStart(2, '0')}"
}

// 0 - Sunday, 1 - Monday, ..., 6 - Saturday
fun LocalDate.weekday(): Int {
    return if (this.dayOfWeek == DayOfWeek.SUNDAY) 0 else this.dayOfWeek.isoDayNumber
}

fun LocalDate.minusDays(days: Int): LocalDate {
    return this.minus(DatePeriod(days = days))
}

fun LocalDate.plusDays(days: Int): LocalDate {
    return this.plus(DatePeriod(days = days))
}

fun intToRoman(number: Int): String {
    val valArray = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
    val sybArray = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
    var num = number
    val sb = StringBuilder()
    for (i in valArray.indices) {
        while (num >= valArray[i]) {
            sb.append(sybArray[i])
            num -= valArray[i]
        }
    }
    return sb.toString()
}

/**
 * Language-neutral liturgical day keys.
 * [liturgicalPeriodWeek] is a season key (e.g. "ordinary-week-3", "advent-sunday-1", "easter-day");
 * [psalmsWeek] is the psalter week "1".."4" or "" when the psalter is not used.
 * Display text for the keys comes from the content package (Label table).
 */
data class LiturgicalDayInfo(
    val liturgicalPeriodWeek: String,
    val psalmsWeek: String
)

fun calculateLiturgicalDayInfo(date: LocalDate, isEvening: Boolean = false): LiturgicalDayInfo {
    val prevChristmas = LocalDate(date.year - 1, 12, 25)
    val prevAdvent = prevChristmas.minusDays(prevChristmas.dayOfWeek.isoDayNumber + 21)
    val epiphany = LocalDate(date.year, 1, 6)
    val baptismSunday = epiphany.plusDays(7 - (epiphany.dayOfWeek.isoDayNumber % 7))
    val easterSunday = getEasterDate(date.year)
    val lentStart = easterSunday.minusDays(46)
    val firstLentSunday = lentStart.plusDays(4)
    val pentecostSunday = easterSunday.plusDays(49)
    val christmas = LocalDate(date.year, 12, 25)
    val firstAdventSunday = christmas.minusDays(christmas.dayOfWeek.isoDayNumber + 21)

    val dayToCountWeek = if (date.dayOfWeek == DayOfWeek.SATURDAY && isEvening) {
        date.plusDays(1)
    } else {
        date
    }

    var weekDesc: String
    var psalterWeek: Int

    when {
        dayToCountWeek < baptismSunday -> {
            val week = (dayToCountWeek.toEpochDays() - prevAdvent.toEpochDays()) / 7 + 1 - 4
            psalterWeek = ((week - 1) % 4 + 4) % 4 + 1
            weekDesc = if (date.monthNumber == 1 && date.dayOfMonth == 1) {
                "christmas-octave"
            } else if (dayToCountWeek.dayOfWeek == DayOfWeek.SUNDAY) {
                "christmas-sunday-2"
            } else {
                SeasonKeys.CHRISTMAS
            }
        }
        dayToCountWeek == baptismSunday -> {
            val week = (dayToCountWeek.toEpochDays() - prevAdvent.toEpochDays()) / 7 + 1 - 4
            psalterWeek = ((week - 1) % 4 + 4) % 4 + 1
            weekDesc = "baptism-of-the-lord"
        }
        date < lentStart -> {
            val week = (dayToCountWeek.toEpochDays() - baptismSunday.toEpochDays()) / 7 + 1
            psalterWeek = ((week - 1) % 4 + 4) % 4 + 1
            weekDesc = if (dayToCountWeek.dayOfWeek == DayOfWeek.SUNDAY) {
                "ordinary-sunday-$week"
            } else {
                "ordinary-week-$week"
            }
        }
        dayToCountWeek < firstLentSunday -> {
            psalterWeek = 4
            weekDesc = when (dayToCountWeek.dayOfWeek) {
                DayOfWeek.WEDNESDAY -> "ash-wednesday"
                DayOfWeek.THURSDAY -> "ash-thursday"
                DayOfWeek.FRIDAY -> "ash-friday"
                DayOfWeek.SATURDAY -> "ash-saturday"
                else -> "error"
            }
        }
        dayToCountWeek < easterSunday.minusDays(7) -> {
            val week = (dayToCountWeek.toEpochDays() - firstLentSunday.toEpochDays()) / 7 + 1
            psalterWeek = ((week - 1) % 4 + 4) % 4 + 1
            weekDesc = if (dayToCountWeek.dayOfWeek == DayOfWeek.SUNDAY) {
                "lent-sunday-$week"
            } else {
                "lent-week-$week"
            }
        }
        dayToCountWeek < easterSunday.minusDays(3) || (date == easterSunday.minusDays(3) && !isEvening) -> {
            val week = (dayToCountWeek.toEpochDays() - firstLentSunday.toEpochDays()) / 7 + 1
            psalterWeek = ((week - 1) % 4 + 4) % 4 + 1
            weekDesc = "holy-week"
        }
        dayToCountWeek < easterSunday -> {
            psalterWeek = 0
            weekDesc = "paschal-triduum"
        }
        dayToCountWeek == easterSunday -> {
            psalterWeek = 0
            weekDesc = "easter-day"
        }
        dayToCountWeek < easterSunday.plusDays(7) -> {
            val week = (dayToCountWeek.toEpochDays() - easterSunday.toEpochDays()) / 7 + 1
            psalterWeek = ((week - 1) % 4 + 4) % 4 + 1
            weekDesc = "easter-octave"
        }
        dayToCountWeek < pentecostSunday -> {
            val week = (dayToCountWeek.toEpochDays() - easterSunday.toEpochDays()) / 7 + 1
            psalterWeek = ((week - 1) % 4 + 4) % 4 + 1
            weekDesc = if (dayToCountWeek.dayOfWeek == DayOfWeek.SUNDAY) {
                "easter-sunday-$week"
            } else {
                "easter-week-$week"
            }
        }
        dayToCountWeek == pentecostSunday -> {
            psalterWeek = 0
            weekDesc = "pentecost"
        }
        dayToCountWeek < firstAdventSunday -> {
            val daysUntilAdvent = firstAdventSunday.toEpochDays() - dayToCountWeek.toEpochDays()
            val week = 35 - (daysUntilAdvent + 6) / 7
            psalterWeek = ((week - 1) % 4 + 4) % 4 + 1
            weekDesc = if (dayToCountWeek.dayOfWeek == DayOfWeek.SUNDAY) {
                "ordinary-sunday-$week"
            } else {
                "ordinary-week-$week"
            }
        }
        date < christmas.minusDays(1) || (date == christmas.minusDays(1) && !isEvening) -> {
            val week = (dayToCountWeek.toEpochDays() - firstAdventSunday.toEpochDays()) / 7 + 1
            psalterWeek = ((week - 1) % 4 + 4) % 4 + 1
            weekDesc = if (dayToCountWeek.dayOfWeek == DayOfWeek.SUNDAY) {
                "advent-sunday-$week"
            } else {
                "advent-week-$week"
            }
        }
        else -> {
            val week = (dayToCountWeek.toEpochDays() - firstAdventSunday.toEpochDays()) / 7 + 1
            psalterWeek = ((week - 1) % 4 + 4) % 4 + 1
            weekDesc = "christmas-octave"
        }
    }

    val psalmsWeekDesc = if (psalterWeek == 0) "" else "$psalterWeek"
    return LiturgicalDayInfo(weekDesc, psalmsWeekDesc)
}

fun calculateLiturgicalPeriodWeek(date: LocalDate, isEvening: Boolean = false): String {
    return calculateLiturgicalDayInfo(date, isEvening).liturgicalPeriodWeek
}

fun calculatePsalmsWeek(date: LocalDate, isEvening: Boolean = false): String {
    return calculateLiturgicalDayInfo(date, isEvening).psalmsWeek
}

/** "Środa, 14 października 2026" / "Wednesday, 14 October 2026" */
fun LocalDate.formatDisplay(language: String? = SharedText.uiLanguage): String {
    if (!SharedText.isPolish(language)) {
        val dayNames = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
        val monthNames = listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )
        return "${dayNames[this.weekday()]}, ${this.dayOfMonth} ${monthNames[this.monthNumber - 1]} ${this.year}"
    }
    val dayNames = listOf("Niedziela", "Poniedziałek", "Wtorek", "Środa", "Czwartek", "Piątek", "Sobota")
    val monthNames = listOf(
        "stycznia", "lutego", "marca", "kwietnia", "maja", "czerwca",
        "lipca", "sierpnia", "września", "października", "listopada", "grudnia"
    )
    val dayName = dayNames[this.weekday()]
    val monthName = monthNames[this.monthNumber - 1]
    return "$dayName, ${this.dayOfMonth} $monthName ${this.year}"
}

/** Predicates over language-neutral season keys produced by [calculateLiturgicalDayInfo]. */
object SeasonKeys {
    const val ORDINARY_SUNDAY_3 = "ordinary-sunday-3"
    const val PASCHAL_TRIDUUM = "paschal-triduum"
    const val EASTER_DAY = "easter-day"
    const val PENTECOST = "pentecost"
    /** The antiphons of the psalms proper to the weekdays of 17-24 December, by weekday and without a psalter week. */
    const val LATE_ADVENT = "late-advent"
    const val CHRISTMAS = "christmas-season"
    /** The texts of the weekdays between the Epiphany and the Baptism of the Lord, by the day after the Epiphany (1-6) in place of the weekday. */
    const val AFTER_EPIPHANY = "after-epiphany"

    fun isAdvent(key: String): Boolean = key.startsWith("advent-")

    /** Ash Wednesday and the days after it, Lent weeks and Sundays, Holy Week (not the Triduum). */
    fun isLent(key: String): Boolean = key.startsWith("ash-") || key.startsWith("lent-") || key == "holy-week"

    /** Easter Day, its octave and the weeks and Sundays of Easter (not Pentecost). */
    fun isEaster(key: String): Boolean = key.startsWith("easter-")

    /** Ordinary Time, before Lent and after Pentecost. */
    fun isOrdinary(key: String): Boolean = key.startsWith("ordinary-")

    /** "ordinary-week-5" -> "ordinary-sunday-5"; keys without a numbered week are returned unchanged. */
    fun sundayOfWeek(key: String): String = key.replace("-week-", "-sunday-")
}

/** Language-neutral rank keys stored in *_Feasts.feast_type (pipe-separated when a row covers several places). */
object RankKeys {
    const val SOLEMNITY = "solemnity"
    const val FEAST = "feast"
    const val OBLIGATORY_MEMORIAL = "obligatory-memorial"
    const val OPTIONAL_MEMORIAL = "optional-memorial"
    const val ADDITIONAL_MEMORIAL = "additional-memorial"
    const val OPTIONAL_COMMEMORATION = "optional-commemoration"

    val memorials = setOf(OBLIGATORY_MEMORIAL, OPTIONAL_MEMORIAL, ADDITIONAL_MEMORIAL)
}

/** "MM-DD" key used by the *_Feasts tables. */
fun LocalDate.mmDd(): String = "${monthNumber.toString().padStart(2, '0')}-${dayOfMonth.toString().padStart(2, '0')}"

/** Rule names of the FeastRule table (see AppDatabase.sq). */
object FeastRules {
    /** Celebration kept on the last Sunday of October (its rows live under 10-24 / 10-25). */
    const val LAST_SUNDAY_OF_OCTOBER = "last-sunday-of-october"
    /** Celebration active only when a date in arg ("MM-DD", comma-separated) falls on a Sunday. */
    const val ACTIVE_IF_SUNDAY = "active-if-sunday"
    /** Optional memorial of Our Lady on Saturday: available only on Saturday daytime in Ordinary Time. */
    const val SATURDAY_MEMORIAL = "saturday-memorial"
    /** Celebration that privileged days do not impede. */
    const val NOT_IMPEDED = "not-impeded"
    /** Named weekday (e.g. 17-24 December) replacing the plain feria option. */
    const val REPLACES_FERIA = "replaces-feria"
    /** Obligatory memorial that adds a feria option for the place given in arg. */
    const val ADDS_FERIA_OPTION = "adds-feria-option"
    /** Celebration that the place in arg keeps on another day or not at all: there the day is what it would be without it. */
    const val WEEKDAY_ELSEWHERE = "weekday-elsewhere"
    /** Compline uses the Saturday texts. */
    const val COMPLINE_AS_SATURDAY = "compline-as-saturday"
    /** Solemnity whose minor hours take the Sunday psalmody. */
    const val MINOR_HOURS_SUNDAY_PSALMS = "minor-hours-sunday-psalms"
    /** Third complementary psalm of Terce replaced by the psalm named in arg. */
    const val TERCE_PSALM_3 = "terce-psalm-3"
    /** Celebration not offered in the comma-separated years in arg. */
    const val SKIP_IN_YEARS = "skip-in-years"
    /** In the years in arg, the default option on this date is this celebration instead of the feria. */
    const val REPLACES_DEFAULT_OPTION_IN_YEARS = "replaces-default-option-in-years"
    /**
     * Moveable celebration kept on Easter Sunday plus the number of days in arg (for example 56 for
     * Trinity Sunday, 38 for the eve of the Ascension). Its rows live under the date of the rule, which is
     * only a key: the celebration is not offered on that date unless it falls there.
     */
    const val EASTER_OFFSET = "easter-offset"
    /**
     * Moveable celebration kept on the first given weekday from the date in arg on ("07-15 sunday": the third Sunday of
     * July; its eve: "07-14 saturday"). The date of the rule is only a key, as with [EASTER_OFFSET].
     */
    const val FIRST_WEEKDAY_FROM = "first-weekday-from"
    /** Celebration active on its date only when that is Easter Sunday plus one of the comma-separated numbers of days in arg. */
    const val ACTIVE_ON_EASTER_OFFSET = "active-on-easter-offset"

    /** Whether a package with this rule must declare [CALENDAR_RULES_SCHEMA_VERSION]: apps that read only older schemas misread it. */
    fun needsCalendarRulesSchema(rule: String, hasPlace: Boolean, arg: String?): Boolean = when (rule) {
        WEEKDAY_ELSEWHERE, FIRST_WEEKDAY_FROM, ACTIVE_ON_EASTER_OFFSET -> true
        ACTIVE_IF_SUNDAY -> hasPlace || arg?.contains(',') == true
        else -> false
    }
}
