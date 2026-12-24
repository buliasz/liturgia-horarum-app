// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.content.ContentCompilationException
import io.github.buliasz.liturgiahorarum.content.ContentCompiler
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Commons of the saints, from the source files to the choices the app offers. All texts are invented. */
class CommonTextsTest {

    private fun memorial(date: String, name: String, frontMatter: String, body: String = "# morning-prayer\n", rank: String = "optional-memorial") =
        "sanctorale/$date-${name.lowercase()}.md" to "---\ndate: \"$date\"\nname: $name\nrank: $rank\n$frontMatter\n---\n\n$body"

    private val base = mapOf(
        "manifest.yaml" to "package.id: test\npackage.name: Test\n",
        "labels.yaml" to "rubric.alleluia: alleluia\n",
        "places/dioceses.yaml" to "- id: all\n  name: All\n",
        "places/congregations.yaml" to "- id: all\n  name: All\n- id: none\n  name: None\n",
        "commons/1-gardeners.md" to """
            ---
            common: gardeners
            name: Common of gardeners
            order: 1
            ---
            # invitatory
            ## antiphon
            Praise the Maker of gardens, with [TITLE:genitive] gardener [NAME:genitive].

            # morning-prayer
            ## hymn
            Green is the morning,
            green is the field.
            |
            Second hymn of seeds.
            ## reading_address
            Test 1:1
            ## reading
            The seed was good.
            ## responsory
            The seed grows. And grows.
            ## opening_canticle_antiphon
            [TITLE:vocative] [NAME:vocative], * tender of roses.
            ## closing_canticle_antiphon
            [TITLE:vocative] [NAME:vocative], tender of roses.
            ## intercessions
            Water our fields.

            # terce
            ## reading
            Not for the daytime.
        """.trimIndent(),
        "commons/1-gardeners-easter.md" to """
            ---
            common: gardeners
            season: easter
            ---
            # morning-prayer
            ## reading
            The seed has risen.
            ## responsory
            It has risen. Alleluia.
            ## intercessions
        """.trimIndent(),
        "commons/2-bakers.md" to "---\ncommon: bakers\nname: Common of bakers\norder: 2\n---\n# morning-prayer\n## hymn\nWarm bread.\n",
    )

    private val settings = SharedSettings(FakeSettings())

    private fun service(vararg files: Pair<String, String>): LiturgyService {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ContentCompiler.compile(base + files, driver)
        return LiturgyService(AppDatabase(driver), settings)
    }

    private fun feast(name: String, rank: String = RankKeys.OPTIONAL_MEMORIAL) =
        FeastInfo(1, "ordinary-week-10", null, name, null, rank)

    private val forms = "name-forms:\n  genitive: Florae\n  title-genitive: Sanctae\n  vocative: Flora\n  title-vocative: Sancta"

    private fun problems(vararg files: Pair<String, String>): String =
        assertFailsWith<ContentCompilationException> { service(*files) }.problems.joinToString("\n")

    @Test
    fun testMemorialTakesMissingPartsFromItsCommons() {
        val service = service(memorial("06-12", "FLORA", "commons: [gardeners, bakers]\n$forms"))
        val choices = service.commonChoices("MorningPrayer", LocalDate(2026, 6, 12), feast("FLORA"))
        assertEquals(
            listOf(CommonElement.HYMN, CommonElement.SHORT_READING, CommonElement.CANTICLE_ANTIPHON, CommonElement.INTERCESSIONS),
            choices.map { it.element },
        )
        assertEquals(listOf("gardeners", "bakers"), choices[0].options.map { it.commonId })
        assertEquals("Common of gardeners", choices[0].options[0].commonName)
        assertEquals(2, choices[0].options[0].texts.getValue("hymn").split("|").size)
        assertEquals(setOf("reading", "reading_address", "responsory"), choices[1].options.single().texts.keys)
        assertEquals("Sancta Flora, * tender of roses.", choices[2].options.single().texts["opening_canticle_antiphon"])

        val invitatory = service.commonChoices("Invitatory", LocalDate(2026, 6, 12), feast("FLORA")).single()
        assertEquals("Praise the Maker of gardens, with Sanctae gardener Florae.", invitatory.options.single().texts["antiphon"])
    }

    @Test
    fun testMissingNameFormShowsTheTitleInBrackets() {
        val service = service(memorial("06-12", "FLORA", "commons: [gardeners]"))
        val choices = service.commonChoices("MorningPrayer", LocalDate(2026, 6, 12), feast("FLORA"))
        assertEquals("N. (FLORA), * tender of roses.", choices.first { it.element == CommonElement.CANTICLE_ANTIPHON }
            .options.single().texts["opening_canticle_antiphon"])
        assertEquals("Praise the Maker of gardens, with gardener N. (FLORA).",
            service.commonChoices("Invitatory", LocalDate(2026, 6, 12), feast("FLORA")).single().options.single().texts["antiphon"])
    }

    @Test
    fun testProperTextsAreNotReplacedAndCopiesAre() {
        val body = "# morning-prayer\n## hymn\nA hymn of her own.\n## opening_canticle_antiphon\nSancta Flora, tender of roses!\n" +
            "## reading\nThe seed was good\n## intercessions\nProper prayers.\n"
        val service = service(memorial("06-12", "FLORA", "commons: [gardeners]\n$forms", body))
        assertEquals(listOf(CommonElement.SHORT_READING, CommonElement.CANTICLE_ANTIPHON),
            service.commonChoices("MorningPrayer", LocalDate(2026, 6, 12), feast("FLORA")).map { it.element })
    }

    @Test
    fun testEastertideUsesItsOwnTexts() {
        val service = service(memorial("05-06", "FLORA", "commons: [gardeners, bakers]\n$forms"))
        val choices = service.commonChoices("MorningPrayer", LocalDate(2026, 5, 6), feast("FLORA")).associateBy { it.element }
        // An empty field of the Eastertide file is not available; a Common without that file is not offered.
        assertEquals(setOf(CommonElement.HYMN, CommonElement.SHORT_READING, CommonElement.CANTICLE_ANTIPHON), choices.keys)
        assertEquals(listOf("gardeners"), choices.getValue(CommonElement.HYMN).options.map { it.commonId })
        val reading = choices.getValue(CommonElement.SHORT_READING).options.single().texts
        assertEquals("The seed has risen.", reading["reading"])
        assertEquals("Test 1:1", reading["reading_address"])
        assertEquals("Sancta Flora, * tender of roses, alleluia.",
            choices.getValue(CommonElement.CANTICLE_ANTIPHON).options.single().texts["opening_canticle_antiphon"])
    }

    @Test
    fun testNothingIsOfferedWhereTheMemorialGivesNothing() {
        val service = service(
            memorial("06-12", "FLORA", "commons: [gardeners]"), memorial("06-13", "ROSA", ""),
            memorial("03-04", "HORTUS", "commons: [gardeners]"), memorial("12-18", "NIX", "commons: [gardeners]"),
            memorial("06-15", "MAGNA", "commons: [gardeners]", rank = "feast"),
        )
        val day = LocalDate(2026, 6, 12)
        assertTrue(service.commonChoices("MorningPrayer", day, feast("FLORA")).isNotEmpty())
        for (hour in listOf("Terce", "Sext", "None", "NightPrayer")) assertEquals(emptyList(), service.commonChoices(hour, day, feast("FLORA")))
        assertEquals(emptyList(), service.commonChoices("MorningPrayer", day, null))
        assertEquals(emptyList(), service.commonChoices("MorningPrayer", LocalDate(2026, 6, 13), feast("ROSA")))
        assertEquals(emptyList(), service.commonChoices("MorningPrayer", LocalDate(2026, 3, 4), feast("HORTUS")), "weekday of Lent")
        assertEquals(emptyList(), service.commonChoices("MorningPrayer", LocalDate(2026, 12, 18), feast("NIX")), "17-24 December")
        assertEquals(emptyList(), service.commonChoices("MorningPrayer", LocalDate(2026, 6, 15), feast("MAGNA", RankKeys.FEAST)))
    }

    @Test
    fun testCommonsDoNotChangeTheHoursWithTheTextsOfTheWeekdayPreferred() {
        val weekdays = (1..4).map { week ->
            "psalter/week-$week/day-5.md" to "---\npsalter-week: $week\nweekday: 5\n---\n\n# morning-prayer\n## reading\nDay reading.\n" +
                "## responsory\nDay responsory.\n## opening_canticle_antiphon\nDay antiphon.\n## closing_canticle_antiphon\nDay antiphon.\n## intercessions\nDay prayers.\n"
        }.toTypedArray()
        val body = "# morning-prayer\n## hymn\nA hymn of her own.\n"
        val with = service(memorial("06-12", "FLORA", "commons: [gardeners]\n$forms", body), *weekdays).also { it.interactive = false }
        settings.preferCommonTexts = false
        val without = service(memorial("06-12", "FLORA", "", body), *weekdays).also { it.interactive = false }
        val day = LocalDate(2026, 6, 12)
        assertEquals(without.generateMorningPrayer(day, selectedFeast = feast("FLORA")), with.generateMorningPrayer(day, selectedFeast = feast("FLORA")))
    }

    @Test
    fun testProblemsInCommonsAreReported() {
        fun common(name: String, text: String) = "commons/$name.md" to text
        assertTrue("unknown Common 'sailors'" in problems(memorial("06-12", "FLORA", "commons: [sailors]")))
        assertTrue("a Common is listed twice" in problems(memorial("06-12", "FLORA", "commons: [bakers, bakers]")))
        assertTrue("unknown key 'ablative'" in problems(memorial("06-12", "FLORA", "name-forms:\n  ablative: Flora")))
        assertTrue("missing 'common'" in problems(common("x", "---\nname: X\n---\n")))
        assertTrue("missing 'name'" in problems(common("x", "---\ncommon: x\n---\n")))
        assertTrue("also defined in another file" in problems(common("x", "---\ncommon: bakers\nname: X\n---\n")))
        assertTrue("without 'season'" in problems(common("x", "---\ncommon: x\nseason: easter\n---\n")))
        assertTrue("unknown season 'lent'" in problems(common("x", "---\ncommon: bakers\nseason: lent\n---\n")))
        val head = "---\ncommon: x\nname: X\n---\n"
        assertTrue("unknown hour 'lunch'" in problems(common("x", "$head# lunch\n")))
        assertTrue("unknown field 'dessert'" in problems(common("x", "$head# morning-prayer\n## dessert\nCake.\n")))
        assertTrue("field 'hymn' has no text" in problems(common("x", "$head# morning-prayer\n## hymn\n")))
        assertTrue("unknown name form 'plural'" in problems(common("x", "$head# morning-prayer\n## hymn\n[NAME:plural]\n")))
    }

    private val schema2 = "manifest.yaml" to "package.id: test\npackage.name: Test\nschema.version: 2\n"

    /** The hour of FLORA with the Morning Prayer texts [body]. */
    private fun morning(date: LocalDate, body: String): LiturgyResult = service(
        schema2, memorial(date.toString().drop(5), "FLORA", "commons: [gardeners, bakers]\n$forms", "# morning-prayer\n$body"),
    ).generateMorningPrayer(date, selectedFeast = feast("FLORA"))

    @Test
    fun testReferencesGiveTheSameHourAsTheirTexts() {
        val copy = "## hymn\nWarm bread.\n|\nSecond hymn of seeds.\n|\nA hymn of her own.\n## reading\nThe seed was good.\n" +
            "## responsory\nThe seed grows. And grows.\n## opening_canticle_antiphon\nSancta Flora, * tender of roses.\n" +
            "## intercessions\nWater our fields.\n"
        val references = "## hymn\n@common bakers 1\n|\n@common gardeners 2\n|\nA hymn of her own.\n## reading\n@common gardeners 1\n" +
            "## responsory\n@common gardeners 1\n## opening_canticle_antiphon\n@common gardeners 1\n" +
            "## intercessions\n@common gardeners 1\n"
        val day = LocalDate(2026, 6, 15)
        val expected = morning(day, copy)
        assertTrue("Sancta Flora" in (expected as LiturgyResult.Success).html)
        assertEquals<LiturgyResult>(expected, morning(day, references))
    }

    @Test
    fun testReferencesInEastertide() {
        val references = "## reading\n@common gardeners 1\n## opening_canticle_antiphon\n@common gardeners 1\n"
        // 1 June is in Eastertide in 2025 and after it in 2026.
        val easter = morning(LocalDate(2025, 6, 1), references) as LiturgyResult.Success
        assertTrue("The seed has risen." in easter.html && "tender of roses, alleluia." in easter.html, easter.html)
        val later = morning(LocalDate(2026, 6, 1), references) as LiturgyResult.Success
        assertTrue("The seed was good." in later.html && "alleluia." !in later.html.substringAfter("tender of roses"), later.html)
    }

    @Test
    fun testReferenceIsNotAProperText() {
        val service = service(schema2, memorial("06-15", "FLORA", "commons: [gardeners, bakers]\n$forms", "# morning-prayer\n## hymn\n@common bakers 1\n"))
        val choices = service.commonChoices("MorningPrayer", LocalDate(2026, 6, 15), feast("FLORA"))
        assertEquals(CommonElement.HYMN, choices.first().element)
    }

    @Test
    fun testProblemsInReferencesAreReported() {
        fun of(text: String, date: String = "06-15", field: String = "hymn", hour: String = "morning-prayer", commons: String = "gardeners, bakers",
               rank: String = "optional-memorial") =
            problems(schema2, memorial(date, "FLORA", "commons: [$commons]", "# $hour\n## $field\n$text\n", rank))
        assertTrue("unknown Common 'sailors'" in of("@common sailors 1"))
        assertTrue("is not in the 'commons'" in of("@common bakers 1", commons = "gardeners"))
        assertTrue("has no text number 3" in of("@common gardeners 3"))
        assertTrue("@common <id> <number>" in of("@common gardeners"))
        assertTrue("@common <id> <number>" in of("@common gardeners 1\nand more"))
        assertTrue("cannot be taken from the Commons" in of("@common gardeners 1", field = "prayer"))
        assertTrue("cannot be taken from the Commons" in of("@common gardeners 1", field = "reading", hour = "terce"))
        assertTrue("for Eastertide" in of("@common bakers 1", date = "05-06", rank = "feast"), "a Common without texts for Eastertide")
        assertTrue("for Eastertide" in of("@common gardeners 1", date = "05-06", field = "intercessions", rank = "feast"), "an empty text")
        val noReading = "commons/1-gardeners-easter.md" to "---\ncommon: gardeners\nseason: easter\n---\n# morning-prayer\n## responsory\n"
        val body = "# morning-prayer\n## reading\n@common gardeners 1\n## responsory\n@common gardeners 1\n"
        assertTrue("for Eastertide" in problems(schema2, noReading, memorial("05-06", "FLORA", "commons: [gardeners]", body)),
            "a responsory without a text beside a reading that has one")
        val old = memorial("06-15", "FLORA", "commons: [bakers]", "# morning-prayer\n## hymn\n@common bakers 1\n")
        assertTrue("schema.version: 2" in problems(old))
        assertTrue("only a celebration" in problems(schema2, "commons/x.md" to "---\ncommon: x\nname: X\n---\n# morning-prayer\n## hymn\n@common bakers 1\n"))
    }
}
