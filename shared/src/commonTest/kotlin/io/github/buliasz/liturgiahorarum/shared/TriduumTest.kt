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

/** The opening and the heading of the hours before Easter. All texts are invented. */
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

    @Test
    fun testTheEveningOfHolySaturdayIsNotEasterSundayYet() {
        fun headings(service: LiturgyService, date: LocalDate) = offices.map { office ->
            val feast = (service.resolveOfficeFeast(office, date) as FeastResolution.Direct).feast!!
            val heading = feast.liturgicalPeriodWeek
            assertTrue("<div>$heading</div>" in service.html(office, date), "$office of $date")
            heading
        }
        val complete = service(names + "holy-saturday: Holy Saturday\neaster-vigil: Easter Vigil\n")
        val without = service()
        for (easter in listOf(LocalDate(2026, 4, 5), LocalDate(2027, 3, 28))) {
            assertEquals(List(7) { "Three days" }, headings(complete, easter.minusDays(2)))
            assertEquals(List(5) { "Three days" } + "Holy Saturday" + "Easter Vigil", headings(complete, easter.minusDays(1)))
            assertEquals(List(7) { "Three days" }, headings(without, easter.minusDays(1)))
            for (service in listOf(complete, without)) assertEquals(List(7) { "Easter Sunday" }, headings(service, easter))
        }
    }
}
