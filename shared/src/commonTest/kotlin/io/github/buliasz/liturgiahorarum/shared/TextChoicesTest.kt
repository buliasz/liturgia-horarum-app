// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.content.ContentCompiler
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The choice between the texts of the weekday and of the Commons in the hours of a memorial. All texts are invented. */
class TextChoicesTest {

    private val hour = "## hymn\nDay hymn.\n## reading_address\nDay 1:1\n## reading\nDay reading.\n## responsory\nDay responsory.\n" +
        "## opening_canticle_antiphon\nDay antiphon.\n## closing_canticle_antiphon\nDay antiphon.\n## intercessions\nDay prayers.\n## prayer\nDay prayer.\n"

    private val base = mapOf(
        "manifest.yaml" to "package.id: test\npackage.name: Test\npackage.language: en\nschema.version: 2\n",
        "labels.yaml" to "rubric.alleluia: alleluia\n",
        "places/dioceses.yaml" to "- id: all\n  name: All\n",
        "places/congregations.yaml" to "- id: all\n  name: All\n- id: none\n  name: None\n",
        "commons/1.md" to ("---\ncommon: gardeners\nname: Common of gardeners\norder: 1\n---\n# invitatory\n## antiphon\nCome to the garden.\n" +
            "# office-of-readings\n## hymn\nNight in the garden.\n" +
            listOf("morning-prayer", "evening-prayer").joinToString("") {
                "# $it\n## hymn\nGreen hymn.\n|\nSeed hymn.\n## reading_address\nGarden 1:1\n## reading\nGood seed.\n## responsory\nIt grows.\n" +
                    "## opening_canticle_antiphon\nTender of roses.\n## closing_canticle_antiphon\nTender of roses.\n## intercessions\nWater us.\n"
            }),
        "commons/1-easter.md" to "---\ncommon: gardeners\nseason: easter\n---\n# morning-prayer\n## reading\nRisen seed.\n## responsory\nIt has risen.\n",
        "commons/2.md" to "---\ncommon: bakers\nname: Common of bakers\norder: 2\n---\n# morning-prayer\n## hymn\nWarm bread.\n",
    ) + (1..4).associate { week ->
        "psalter/week-$week/day-5.md" to "---\npsalter-week: $week\nweekday: 5\n---\n\n# invitatory\n## antiphon\nDay invitatory.\n" +
            "# office-of-readings\n## hymn\nDay night hymn.\n# morning-prayer\n$hour# evening-prayer\n$hour"
    }

    /** A Friday in Ordinary Time, and one in Eastertide. */
    private val ordinary = LocalDate(2026, 6, 19)
    private val easter = LocalDate(2026, 5, 8)

    private val settings = SharedSettings(FakeSettings())

    private fun service(body: String, date: LocalDate = ordinary, rank: String = "optional-memorial",
                        commons: String = "gardeners, bakers", more: Map<String, String> = emptyMap()): LiturgyService {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val day = date.toString().drop(5)
        ContentCompiler.compile(base + more + ("sanctorale/$day-flora.md" to
            "---\ndate: \"$day\"\nname: FLORA\nrank: $rank\ncommons: [$commons]\n---\n\n$body"), driver)
        return LiturgyService(AppDatabase(driver), settings)
    }

    private val flora = FeastInfo(1, "ordinary-week-11", null, "FLORA", null, RankKeys.OPTIONAL_MEMORIAL)

    private fun LiturgyService.html(office: String, date: LocalDate, feast: FeastInfo? = flora): String = when (office) {
        "Invitatory" -> generateInvitatory(date, selectedFeast = feast)
        "OfficeOfReadings" -> generateOfficeOfReadings(date, selectedFeast = feast)
        "MorningPrayer" -> generateMorningPrayer(date, selectedFeast = feast)
        else -> generateEveningPrayer(date, selectedFeast = feast)
    }.let { (it as LiturgyResult.Success).html }

    /** The options of the list of [part]: id → name, and the id of the chosen one. */
    private fun options(html: String, part: String): Pair<Map<String, String>, String>? {
        val list = Regex("<select class=\"text-choice\"[^>]*data-part=\"$part\".*?</select>", RegexOption.DOT_MATCHES_ALL).find(html)?.value ?: return null
        val all = Regex("<option value=\"([^\"]*)\"( selected=\"selected\")?>([^<]*)</option>").findAll(list).toList()
        return all.associate { it.groupValues[1] to it.groupValues[3] } to all.single { it.groupValues[2].isNotEmpty() }.groupValues[1]
    }

    private fun shown(html: String, part: String): String =
        Regex("<div class=\"choice-$part-\\d+\" style=\"display:block;\">(.*?)</div>", RegexOption.DOT_MATCHES_ALL).findAll(html)
            .joinToString(" ") { it.groupValues[1] }

    private fun key(html: String, part: String) = Regex("data-key=\"([^\"]*)\" data-part=\"$part\"").find(html)!!.groupValues[1]

    @Test
    fun testEveryPartOfferedByTheInstructionHasAList() {
        val service = service("# morning-prayer\n")
        val parts = mapOf(
            "Invitatory" to listOf("invitatory-antiphon"), "OfficeOfReadings" to listOf("hymn"),
            "MorningPrayer" to listOf("hymn", "short-reading", "canticle-antiphon", "intercessions"),
            "EveningPrayer" to listOf("hymn", "short-reading", "canticle-antiphon", "intercessions"),
        )
        for ((office, expected) in parts) {
            val html = service.html(office, ordinary)
            assertEquals(expected, Regex("data-part=\"([^\"]*)\"").findAll(html).map { it.groupValues[1] }.toList(), office)
            for (part in expected) assertEquals("common:gardeners", options(html, part)!!.second, "$office $part")
        }
        val hymns = options(service.html("MorningPrayer", ordinary), "hymn")!!.first
        assertEquals(listOf("common:gardeners", "common:gardeners/2", "common:bakers", "weekday"), hymns.keys.toList())
        assertEquals(listOf("1. Green hymn.", "2. Seed hymn.", "Common of bakers", "Weekday"), hymns.values.toList())
        val list = service.html("MorningPrayer", ordinary).substringAfter("<optgroup label=\"Common of gardeners\">").substringBefore("</optgroup>")
        assertEquals(2, Regex("<option ").findAll(list).count(), "the name of the Common stands once, above its hymns")
    }

    @Test
    fun testHymnsWithTheSameBeginningShowTheStanzaThatDiffers() {
        val first = "1 We sing today of the good gardener\nwho kept the garden.\n\n"
        val common = "---\ncommon: singers\nname: Common of \"singers\"\norder: 3\n---\n# evening-prayer\n## hymn\n" +
            "${first}2 He watered every rose at dawn\nand sang.\n|\n${first}2 He planted trees\nand sang.\n|\nAnother hymn for the evening, sung, by all of us.\n"
        val html = service("# evening-prayer\n", commons = "singers", more = mapOf("commons/3.md" to common)).html("EveningPrayer", ordinary)
        assertEquals(
            listOf("1. We sing today of... (st. 2: He watered every rose at...)", "2. We sing today of... (st. 2: He planted trees)", "3. Another hymn for the evening...", "Weekday"),
            options(html, "hymn")!!.first.values.toList(),
        )
        assertTrue("<optgroup label=\"Common of &quot;singers&quot;\">" in html)

        val second = listOf("He watered every rose at dawn", "He planted trees", "He watered every rose at dawn")
        assertEquals(
            listOf(TextTitles.Difference(2, "of all year 1."), TextTitles.Difference(2, "of all year 2."), TextTitles.Difference(2, "of all year 3.")),
            TextTitles.differences(second.mapIndexed { i, line -> "<b>1</b>&nbsp;Same.<br/><b>2</b>\u00A0 $line<br/>of all year ${i + 1}." }),
        )
        assertEquals(listOf(null, null), TextTitles.differences(listOf("Same.", "Same.")))
        assertEquals(listOf(TextTitles.Difference(null, "End."), null), TextTitles.differences(listOf("Same.<br/>End.", "Same.")))
    }

    @Test
    fun testTheSettingDecidesWhatIsChosenFirst() {
        val service = service("# morning-prayer\n## reading\nGood seed.\n## responsory\nIt grows.\n")
        assertTrue("Good seed." in shown(service.html("MorningPrayer", ordinary), "short-reading"))
        settings.preferCommonTexts = false
        val html = service.html("MorningPrayer", ordinary)
        for (part in listOf("hymn", "short-reading", "canticle-antiphon", "intercessions")) assertEquals("weekday", options(html, part)!!.second)
        assertTrue("Day reading." in shown(html, "short-reading"))
    }

    @Test
    fun testTheChoiceIsRememberedForThatPartOfThatHourAndDay() {
        val service = service("# morning-prayer\n")
        val key = key(service.html("MorningPrayer", ordinary), "hymn")
        settings.setTextChoice(key, "common:gardeners/2")
        val html = service.html("MorningPrayer", ordinary)
        assertEquals("common:gardeners/2", options(html, "hymn")!!.second)
        assertTrue("Seed hymn." in shown(html, "hymn"))
        assertEquals("common:gardeners", options(html, "intercessions")!!.second)
        assertEquals("common:gardeners", options(service.html("EveningPrayer", ordinary), "hymn")!!.second)
        // A choice the texts no longer have gives the choice of the settings.
        settings.setTextChoice(key, "common:sailors")
        assertEquals("common:gardeners", options(service.html("MorningPrayer", ordinary), "hymn")!!.second)
        settings.setTextChoice("contentSourceId", "x")
        assertNull(settings.getTextChoice("contentSourceId"))
        assertEquals(ContentSource.Bundled.id, settings.contentSourceId, "a page may write choices only")
    }

    @Test
    fun testProperTextsAreNotAChoice() {
        val html = service("# morning-prayer\n## hymn\nHer own hymn.\n## responsory\nHer own responsory.\n").html("MorningPrayer", ordinary)
        assertNull(options(html, "hymn"))
        assertTrue("Her own hymn." in html && "Green hymn." !in html && "Day hymn." !in html)
        assertTrue("It grows." !in html && "Day responsory." !in html, "a proper responsory stays")
        assertEquals(listOf("common:gardeners", "weekday"), options(html, "short-reading")!!.first.keys.toList())
    }

    @Test
    fun testATextGivenInTheMemorialStaysChosen() {
        // The second hymn of the Common, once as a reference and once as a copy with other punctuation.
        for (text in listOf("@common gardeners 2", "Seed hymn!")) {
            val html = service("# morning-prayer\n## hymn\n$text\n").html("MorningPrayer", ordinary)
            assertEquals("common:gardeners/2", options(html, "hymn")!!.second)
            assertTrue((if (text.startsWith("@")) "Seed hymn." else text) in shown(html, "hymn"))
        }
    }

    @Test
    fun testAReferenceWithoutATextForEastertideGivesTheWeekday() {
        val noReading = mapOf("commons/1-easter.md" to "---\ncommon: gardeners\nseason: easter\n---\n# morning-prayer\n## reading\n## responsory\n")
        val body = "# morning-prayer\n## hymn\n@common bakers 1\n## reading\n@common gardeners 1\n## responsory\n@common gardeners 1\n"
        val service = service(body, easter, more = noReading)
        val html = service.html("MorningPrayer", easter)
        // The other Common has hymns for Eastertide: they are offered, but not chosen.
        assertEquals(listOf("common:gardeners", "common:gardeners/2", "weekday") to "weekday", options(html, "hymn")!!.let { it.first.keys.toList() to it.second })
        assertTrue("Day hymn." in shown(html, "hymn"))
        assertTrue("Day reading." in html && "Day responsory." in html && "Good seed." !in html && "It grows." !in html)
        assertEquals("common:gardeners", options(html, "canticle-antiphon")!!.second, "an empty field takes the first Common")

        settings.setTextChoice(key(html, "hymn"), "common:gardeners/2")
        assertEquals("common:gardeners/2", options(service.html("MorningPrayer", easter), "hymn")!!.second)
        val inYear = service(body, more = noReading).html("MorningPrayer", ordinary)
        assertEquals("common:bakers", options(inYear, "hymn")!!.second)
        assertTrue("Good seed." in shown(inYear, "short-reading"))
    }

    @Test
    fun testEastertideUsesItsOwnTexts() {
        val html = service("# morning-prayer\n", easter).html("MorningPrayer", easter)
        assertTrue("Risen seed." in shown(html, "short-reading") && "Good seed." !in html)
        assertTrue("Tender of roses, alleluia." in shown(html, "canticle-antiphon"))
        assertFalse("Warm bread." in html, "a Common without texts for Eastertide")

        // The memorial gives the text of the rest of the year: it stays until the user chooses, under its own name.
        val copy = service("# morning-prayer\n## reading\nGood seed.\n", easter).html("MorningPrayer", easter)
        assertEquals(listOf("memorial", "common:gardeners", "weekday") to "memorial", options(copy, "short-reading")!!.let { it.first.keys.toList() to it.second })
        assertTrue("Good seed." in shown(copy, "short-reading"))
    }

    @Test
    fun testNoListWhereNothingMayBeChosen() {
        val service = service("# morning-prayer\n", rank = "feast")
        assertFalse("text-choice" in service.html("MorningPrayer", ordinary, flora.copy(rankKey = RankKeys.FEAST)))
        assertFalse("text-choice" in service("# morning-prayer\n").html("MorningPrayer", LocalDate(2026, 6, 26), FeastInfo(1, "ordinary-week-12", null, null, null, null)))
        val lent = LocalDate(2026, 3, 6)
        assertFalse("text-choice" in service("# morning-prayer\n", lent).html("MorningPrayer", lent, flora.copy(periodKey = "lent-week-2")))
    }

    @Test
    fun testABookHasOnlyTheChosenTexts() {
        val service = service("# morning-prayer\n").also { it.interactive = false }
        settings.setTextChoice(TextChoice.key(ordinary, "morning-prayer", null, "FLORA", CommonElement.INTERCESSIONS), "weekday")
        val html = service.html("MorningPrayer", ordinary)
        assertTrue("Green hymn." in html && "Day prayers." in html)
        assertFalse("Seed hymn." in html || "Day hymn." in html || "Water us." in html || "text-choice" in html || "textChoiceSelected" in html)
    }
}
