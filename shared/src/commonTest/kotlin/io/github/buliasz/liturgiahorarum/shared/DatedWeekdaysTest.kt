// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.content.ContentCompiler
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertTrue

/** The days whose texts go partly by the date and partly by the weekday: 17-24 December and those after the Epiphany. All texts are invented. */
class DatedWeekdaysTest {

    private val psalmHours = listOf("office-of-readings", "morning-prayer", "terce", "sext", "none", "evening-prayer")

    /** Every hour with the fields that differ on these days; each text names where it is from. */
    private fun texts(from: String, psalms: Boolean, antiphons: Boolean = psalms, isPsalter: Boolean = false): String = psalmHours.joinToString("") { hour ->
        buildString {
            append("# $hour\n## hymn\nHymn of $from.\n")
            if (psalms) append("## psalm_1.psalm_name\nPsalm of $from\n## psalm_1.psalm_text\nVerses of $from.\n")
            if (antiphons) append("## psalm_1.opening_antiphon\nAntiphon of $from.\n## psalm_1.closing_antiphon\nAntiphon of $from.\n")
            when (hour) {
                "office-of-readings" -> append("## verset\nVerset of $from.\n" + if (isPsalter) "" else "## big_reading_1.text\nLong reading of $from.\n")
                "morning-prayer", "evening-prayer" -> append("## reading\nReading of $from.\n## intercessions\nIntercessions of $from.\n" +
                    "## opening_canticle_antiphon\nCanticle of $from.\n## closing_canticle_antiphon\nCanticle of $from.\n")
                else -> append("## reading\nReading of $from.\n")
            }
            if (!isPsalter || hour != "office-of-readings") append("## prayer\nPrayer of $from.\n")
        }
    }

    private fun season(key: String, week: String, day: Int, body: String) =
        "seasons/$key/week-$week-day-$day.md" to "---\nseason-week: $key\npsalter-week: \"$week\"\nweekday: $day\n---\n\n$body"

    private val service: LiturgyService by lazy {
        val files = mapOf(
            "manifest.yaml" to "package.id: test\npackage.name: Test\npackage.language: en\nschema.version: 2\n",
            "labels.yaml" to "rubric.prayer: Prayer\n",
            "places/dioceses.yaml" to "- id: all\n  name: All\n",
            "places/congregations.yaml" to "- id: all\n  name: All\n- id: none\n  name: None\n",
            "rules.yaml" to (17..24).joinToString("") { "- name: \"$it December\"\n  rule: replaces-feria\n" },
        ) + (1..4).flatMap { week -> (0..6).map { day ->
            "psalter/week-$week/day-$day.md" to "---\npsalter-week: $week\nweekday: $day\n---\n\n" + texts("psalter $week/$day", psalms = true, isPsalter = true)
        } } + (17..24).associate {
            "sanctorale/12/12-$it.md" to "---\ndate: \"12-$it\"\nname: $it December\nrank: \"\"\n---\n\n" + texts("$it December", psalms = false, antiphons = it == 24)
        } + (1..6).associate { season(SeasonKeys.LATE_ADVENT, "", it, listOf("morning-prayer", "evening-prayer").joinToString("") { hour ->
            "# $hour\n## psalm_1.opening_antiphon\nLate antiphon of weekday $it.\n## psalm_1.closing_antiphon\nLate antiphon of weekday $it.\n"
        }) } + listOf("3" to "advent-sunday-3", "4" to "advent-sunday-4").flatMap { (week, key) ->
            listOf(season(key, week, 0, texts("Sunday $week", psalms = false, antiphons = true)), season(key, week, 6, texts("Sunday $week", psalms = false, antiphons = true)))
        } + (1..6).flatMap { listOf(
            season(SeasonKeys.CHRISTMAS, "2", it, texts("Christmas weekday $it", psalms = false, antiphons = true)),
            season(SeasonKeys.AFTER_EPIPHANY, "", it, texts("day $it after", psalms = false)),
        ) }
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ContentCompiler.compile(files, driver)
        LiturgyService(AppDatabase(driver), SharedSettings(FakeSettings()))
    }

    private fun check(office: String, date: LocalDate, shown: List<String>, notShown: List<String> = emptyList()) {
        val html = when (office) {
            "OfficeOfReadings" -> service.generateOfficeOfReadings(date)
            "MorningPrayer" -> service.generateMorningPrayer(date)
            "EveningPrayer" -> service.generateEveningPrayer(date)
            else -> service.generateMinorOffice(date, officeName = office)
        }.let { (it as? LiturgyResult.Success ?: error("$office of $date: $it")).html }
        for (text in shown) assertTrue("$text." in html, "$office of $date has '$text'")
        for (text in notShown) assertTrue("$text." !in html, "$office of $date does not have '$text'")
    }

    @Test
    fun testAWeekdayBeforeChristmasHasTheTextsOfTheDateAndThePsalmsOfTheWeekday() {
        // 20 December on a Monday and on a Wednesday.
        for ((date, psalter) in listOf(LocalDate(2027, 12, 20) to "4/1", LocalDate(2023, 12, 20) to "3/3")) {
            val weekday = psalter.last()
            check("MorningPrayer", date, listOf("Verses of psalter $psalter", "Late antiphon of weekday $weekday", "Reading of 20 December", "Canticle of 20 December"))
            check("EveningPrayer", date, listOf("Verses of psalter $psalter", "Late antiphon of weekday $weekday", "Prayer of 20 December"))
            check("OfficeOfReadings", date, listOf("Verses of psalter $psalter", "Antiphon of psalter $psalter", "Long reading of 20 December"))
            check("Terce", date, listOf("Verses of psalter $psalter", "Reading of 20 December", "Prayer of 20 December"))
        }
    }

    @Test
    fun testTheAntiphonsOfMorningPrayerOf24DecemberAreProperToTheDate() {
        for (date in listOf(LocalDate(2027, 12, 24), LocalDate(2023, 12, 24))) {
            check("MorningPrayer", date, listOf("Antiphon of 24 December", "Canticle of 24 December", "Prayer of 24 December"), listOf("Late antiphon of weekday 5"))
        }
    }

    @Test
    fun testASundayBeforeChristmasTakesOnlySomeTextsOfTheDate() {
        val fourthSunday = LocalDate(2027, 12, 19)
        check("OfficeOfReadings", fourthSunday, listOf("Long reading of 19 December", "Verset of 19 December", "Prayer of Sunday 4"))
        check("MorningPrayer", fourthSunday, listOf("Hymn of 19 December", "Antiphon of Sunday 4", "Reading of Sunday 4", "Canticle of Sunday 4", "Intercessions of Sunday 4"))
        check("EveningPrayer", fourthSunday, listOf("Antiphon of Sunday 4", "Canticle of 19 December", "Prayer of Sunday 4"), listOf("Canticle of Sunday 4"))
        check("EveningPrayer", LocalDate(2027, 12, 18), listOf("Canticle of 18 December", "Prayer of Sunday 4"))
        // The Third Sunday on the 17th; its evening before is not yet in these days.
        val thirdSunday = LocalDate(2028, 12, 17)
        check("MorningPrayer", thirdSunday, listOf("Canticle of 17 December", "Intercessions of 17 December", "Reading of Sunday 3"))
        check("EveningPrayer", LocalDate(2028, 12, 16), listOf("Canticle of Sunday 3"))
    }

    @Test
    fun testTheWeekdaysAfterTheEpiphanyHaveTheTextsOfTheDayAfterIt() {
        // 7 January on a Wednesday and on a Thursday, 9 January on a Friday.
        for ((date, day, weekday) in listOf(Triple(LocalDate(2026, 1, 7), 1, 3), Triple(LocalDate(2027, 1, 7), 1, 4), Triple(LocalDate(2026, 1, 9), 3, 5))) {
            check("OfficeOfReadings", date, listOf("Antiphon of Christmas weekday $weekday", "Long reading of day $day after", "Verset of day $day after"))
            check("MorningPrayer", date, listOf("Antiphon of Christmas weekday $weekday", "Reading of day $day after", "Canticle of day $day after"))
            check("Sext", date, listOf("Antiphon of Christmas weekday $weekday", "Reading of day $day after", "Prayer of day $day after"))
            check("EveningPrayer", date, listOf("Intercessions of day $day after", "Prayer of day $day after"), listOf("Prayer of Christmas weekday $weekday"))
        }
        // Ordinary Time has begun, and 5 January is before the Epiphany.
        check("MorningPrayer", LocalDate(2024, 1, 9), listOf("Reading of psalter 1/2"))
        check("MorningPrayer", LocalDate(2026, 1, 5), listOf("Reading of Christmas weekday 1"))
    }
}
