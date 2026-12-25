package io.github.buliasz.liturgiahorarum.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class TextInheritanceTest {

    private val antiphons = (1..3).flatMap { listOf("psalm_${it}__opening_antiphon", "psalm_${it}__closing_antiphon") }

    /** The antiphons of an hour whose day has "day" everywhere; [own] marks with + those the celebration has. */
    private fun shown(own: String): String {
        val celebration = antiphons.filterIndexed { i, _ -> own[i] == '+' }.associateWith { "own" }
        val day = antiphons.associateWith { "day" }
        return antiphons.joinToString("") { field ->
            when (TextInheritance.find(field, listOf(celebration::get, day::get))) { "own" -> "+"; "day" -> "d"; else -> "-" }
        }
    }

    @Test
    fun oneAntiphonForSeveralPsalmsHasNothingOfTheDayInside() {
        assertEquals("+----+", shown("+----+"))
        assertEquals("+--+dd", shown("+--+--"))
        assertEquals("+++--+", shown("+++--+"))
    }

    @Test
    fun missingAntiphonsAreThoseOfTheDay() {
        assertEquals("dddddd", shown("------"))
        assertEquals("++++++", shown("++++++"))
        assertEquals("++dd++", shown("++--++"))
        assertEquals("dd++dd", shown("--++--"))
        assertEquals("dddd+d", shown("----+-"))
    }

    private fun find(field: String, own: Map<String, String>, day: Map<String, String>) = TextInheritance.find(field, listOf(own::get, day::get))

    @Test
    fun whatBelongsToAnOwnTextIsNotInherited() {
        val psalm = mapOf("psalm_1__summary" to "day", "psalm_1__verset" to "day", "psalm_1__verset_address" to "day")
        psalm.keys.forEach { assertNull(find(it, mapOf("psalm_1__psalm_name" to "Psalm 8"), psalm), it) }
        psalm.keys.forEach { assertEquals("day", find(it, mapOf("psalm_2__psalm_name" to "Psalm 8"), psalm), it) }
        assertNull(find("psalm_1__verset_address", mapOf("psalm_1__verset" to "own"), psalm))

        val reading = listOf("title", "address", "summary").associate { "big_reading_2__$it" to "day" }
        reading.keys.forEach { assertNull(find(it, mapOf("big_reading_2__text" to "own"), reading), it) }
        reading.keys.forEach { assertEquals("day", find(it, mapOf("big_reading_1__text" to "own"), reading), it) }
        val address = mapOf("big_reading_1__responsory_address" to "day", "reading_address" to "day")
        assertNull(find("big_reading_1__responsory_address", mapOf("big_reading_1__responsory" to "own"), address))
        assertNull(find("reading_address", mapOf("reading" to "own"), address))
    }

    @Test
    fun theRuleHoldsBetweenEveryTwoSources() {
        val season = mapOf("psalm_1__psalm_name" to "Psalm 8")
        val psalter = mapOf("psalm_1__psalm_name" to "Psalm 9", "psalm_1__verset" to "psalter")
        val nothing = emptyMap<String, String>()
        assertNull(TextInheritance.find("psalm_1__verset", listOf(nothing::get, season::get, psalter::get)))
    }

    @Test
    fun solemnityWithOneAntiphonAtTerce() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        val date = LocalDate(2027, 8, 17)
        listOf(
            "INSERT INTO PlaceGroup VALUES ('diocese', 'all', 'All', 0)",
            "INSERT INTO PlaceGroup VALUES ('congregation', 'none', 'None', 0)",
            "INSERT INTO FixedPsalm VALUES ('complementary', 1, 'Psalm 120', 'Summary', 'Verse of the psalm', 'Ps 1', '<div>First psalm</div>')",
            "INSERT INTO Terce_Feasts (date, feast_place, feast_name, feast_type, psalm_1__opening_antiphon, psalm_3__closing_antiphon, " +
                "psalm_1__verset, reading) VALUES ('08-17', '', 'Great Day', 'solemnity', 'Own antiphon', 'Own antiphon', 'Own verse', 'Own reading')",
            "INSERT INTO Terce_Psalter (psalms_week, weekday, psalm_1__opening_antiphon, psalm_1__closing_antiphon, psalm_2__opening_antiphon, " +
                "psalm_2__closing_antiphon, psalm_3__opening_antiphon, psalm_3__closing_antiphon, reading, reading_address, prayer) VALUES " +
                "('${calculatePsalmsWeek(date)}', '${date.weekday()}', 'Weekday', 'Weekday', 'Weekday', 'Weekday', 'Weekday', 'Weekday', 'r', 'Weekday', 'Prayer')",
        ).forEach { driver.execute(null, it, 0) }
        val settings = SharedSettings(FakeSettings())
        settings.diocese = PlaceGroupIds.ALL
        settings.congregation = PlaceGroupIds.NONE
        settings.isMoreDetailed = true
        val service = LiturgyService(AppDatabase(driver), settings)

        val feast = service.getAvailableFeastsFromSuffixedTables("Terce", date).single { it.feastName == "Great Day" }
        val html = (service.generateMinorOffice(date, officeName = "Terce", selectedFeast = feast) as LiturgyResult.Success).html
        assertEquals(2, html.split("Own antiphon").size - 1)
        assertContains(html, "Psalm 120")
        assertContains(html, "Own verse")
        assertFalse("Ps 1<" in html || "(Ps 1)" in html, "The reference of the psalm's usual verse")
        assertFalse("Weekday" in html)

        val weekday = (service.generateMinorOffice(LocalDate(2027, 9, 14), officeName = "Terce") as LiturgyResult.Success).html
        assertEquals(7, weekday.split("Weekday").size - 1, "Six antiphons and the reference of the reading")
    }
}
