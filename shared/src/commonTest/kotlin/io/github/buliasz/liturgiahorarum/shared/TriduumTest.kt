// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.content.ContentCompiler
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The opening, the heading and the rubrics of the hours before Easter. All texts are invented. */
class TriduumTest {

    private val hours = listOf("office-of-readings", "morning-prayer", "terce", "sext", "none", "evening-prayer", "night-prayer")
    private val offices = listOf("OfficeOfReadings", "MorningPrayer", "Terce", "Sext", "None", "EveningPrayer", "NightPrayer")
    private val everyHour = hours.joinToString("") { "# $it\n## hymn\nHymn.\n" }

    private val names = "rubric.alleluia: Alleluia of the opening\npaschal-triduum: Three days\neaster-day: Easter Sunday\n"

    private fun service(labels: String = names): LiturgyService {
        val files = mapOf(
            "manifest.yaml" to "package.id: test\npackage.name: Test\npackage.language: en\nschema.version: 2\n",
            "labels.yaml" to labels,
            "places/dioceses.yaml" to "- id: all\n  name: All\n",
            "places/congregations.yaml" to "- id: all\n  name: All\n- id: none\n  name: None\n",
            "sanctorale/03/03-19.md" to "---\ndate: \"03-19\"\nname: SPRING\nrank: solemnity\n---\n\n$everyHour",
            "sanctorale/03/03-24.md" to "---\ndate: \"03-24\"\nname: FLORA\nrank: feast\n---\n\n$everyHour",
        ) + (1..4).flatMap { week -> (0..6).map { day ->
            "psalter/week-$week/day-$day.md" to "---\npsalter-week: $week\nweekday: $day\n---\n\n$everyHour"
        } } + (listOf(4, 5, 6).map { "paschal-triduum" to it } + listOf(6, 0).map { "easter-day" to it }).map { (season, day) ->
            "seasons/$season/day-$day.md" to "---\nseason-week: $season\npsalter-week: \"\"\nweekday: $day\n---\n\n$everyHour"
        }
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ContentCompiler.compile(files, driver)
        return LiturgyService(AppDatabase(driver), SharedSettings(FakeSettings()))
    }

    private fun LiturgyService.html(office: String, date: LocalDate): String = when (office) {
        "OfficeOfReadings" -> generateOfficeOfReadings(date)
        "MorningPrayer" -> generateMorningPrayer(date)
        "EveningPrayer" -> generateEveningPrayer(date)
        "NightPrayer" -> generateNightPrayer(date)
        else -> generateMinorOffice(date, officeName = office)
    }.let { (it as LiturgyResult.Success).html }

    @Test
    fun testTheOpeningHasNoAlleluiaFromAshWednesdayToHolySaturday() {
        val service = service()
        // Ash Wednesday, Easter Sunday; in 2038 Easter is on its latest day.
        val years = listOf(
            LocalDate(2026, 2, 18) to LocalDate(2026, 4, 5),
            LocalDate(2027, 2, 10) to LocalDate(2027, 3, 28),
            LocalDate(2038, 3, 10) to LocalDate(2038, 4, 25),
        )
        for ((ashWednesday, easter) in years) {
            var date = ashWednesday.minusDays(2)
            while (date <= easter.plusDays(1)) {
                // The Office of Readings of Easter Sunday has no opening: it begins with the readings.
                for (office in offices.filterNot { it == "OfficeOfReadings" && date == easter }) {
                    val expected = date < ashWednesday || date >= easter
                    assertEquals(expected, "Alleluia of the opening" in service.html(office, date), "$office of $date")
                }
                date = date.plusDays(1)
            }
        }
    }

    @Test
    fun testSolemnitiesAndFeastsInLentHaveNoAlleluiaInTheOpening() {
        val service = service()
        for ((date, name) in listOf(LocalDate(2026, 3, 19) to "SPRING", LocalDate(2026, 3, 24) to "FLORA")) {
            for (office in offices) {
                val html = service.html(office, date)
                assertTrue(name in html, "$office of $date is that of the celebration")
                assertTrue("Alleluia of the opening" !in html, "$office of $date")
            }
        }
    }

    private val dayNames = "holy-thursday: Holy Thursday\nholy-thursday-evening: Supper of the Lord\ngood-friday: Good Friday\n" +
        "holy-saturday: Holy Saturday\neaster-vigil: Easter Vigil\n"

    /** The headings of the hours of [date], from the Office of Readings to Night Prayer. */
    private fun LiturgyService.headings(date: LocalDate) = offices.map { office ->
        val heading = (resolveOfficeFeast(office, date) as FeastResolution.Direct).feast!!.liturgicalPeriodWeek
        assertTrue("<div>$heading</div>" in html(office, date), "$office of $date")
        heading
    }

    private val easters = listOf(LocalDate(2026, 4, 5), LocalDate(2027, 3, 28), LocalDate(2038, 4, 25))

    @Test
    fun testEveryHourOfTheTriduumHasTheNameOfItsDay() {
        val service = service(names + "holy-week: Holy Week\neaster-octave: Octave\n" + dayNames)
        for (easter in easters) {
            assertEquals(List(7) { "Holy Week" }, service.headings(easter.minusDays(4)))
            assertEquals(List(5) { "Holy Thursday" } + List(2) { "Supper of the Lord" }, service.headings(easter.minusDays(3)))
            assertEquals(List(7) { "Good Friday" }, service.headings(easter.minusDays(2)))
            assertEquals(List(6) { "Holy Saturday" } + "Easter Vigil", service.headings(easter.minusDays(1)))
            assertEquals(List(7) { "Easter Sunday" }, service.headings(easter))
            assertEquals(List(7) { "Octave" }, service.headings(easter.plusDays(1)))

            // The main screen shows the name of the morning, with nothing more to choose in the evening.
            val mainScreen = listOf("Holy Week", "Holy Thursday", "Good Friday", "Holy Saturday", "Easter Sunday")
            assertEquals(mainScreen, (4 downTo 0).map { service.getDaytimeFeasts(easter.minusDays(it)).single().liturgicalPeriodWeek })
            for (day in 1..3) assertEquals(emptyList(), service.getEveningExtraFeasts(easter.minusDays(day)))
        }
    }

    @Test
    fun testWithoutTheNamesOfTheDaysTheNameOfTheSeasonStays() {
        val service = service(names + "holy-week: Holy Week\n")
        for (easter in easters) {
            assertEquals(List(5) { "Holy Week" } + List(2) { "Three days" }, service.headings(easter.minusDays(3)))
            assertEquals(List(7) { "Three days" }, service.headings(easter.minusDays(2)))
            assertEquals(List(7) { "Three days" }, service.headings(easter.minusDays(1)))
            assertEquals(List(7) { "Easter Sunday" }, service.headings(easter))
        }
    }

    @Test
    fun testRubricsOfTheEveningsOfTheTriduum() {
        val rubrics = mapOf(
            (3 to "EveningPrayer") to "rubric.evening-prayer-holy-thursday",
            (2 to "EveningPrayer") to "rubric.evening-prayer-good-friday",
            (1 to "EveningPrayer") to "rubric.evening-prayer-holy-saturday",
            (1 to "NightPrayer") to "rubric.night-prayer-holy-saturday",
        )
        val with = service(names + rubrics.values.joinToString("") { "$it: Who prays, $it\n" })
        val without = service()
        for (easter in easters) for (day in 5 downTo -1) for (office in offices) {
            val date = easter.minusDays(day)
            val html = with.html(office, date)
            val plain = without.html(office, date)
            val rubric = rubrics[day to office]?.let { "<div><span class=\"red\">Who prays, $it</span><br/><br/></div>\n" }
            if (rubric == null) {
                assertEquals(plain, html, "$office of $date")
            } else {
                assertTrue("</h2>$rubric" in html, "$office of $date")
                assertEquals(plain, html.replace(rubric, ""), "$office of $date")
            }
        }
    }
}
