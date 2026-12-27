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

    /** A Common whose hymns are for one kind of saint each, but the last one; two of them begin with the same words. */
    private val singers = mapOf(
        "labels.yaml" to "rubric.alleluia: alleluia\nsaint.abbot: for an abbot\nsaint.bishop: for a bishop\nsaint.pope: for a pope\nsaint.king: for a king\n",
        "commons/3.md" to ("---\ncommon: singers\nname: Common of singers\norder: 3\n---\n# morning-prayer\n## hymn\n" +
            "@for abbot\n1 We sing of the shepherd.\n\n2 He kept the house.\n|\n@for bishop, pope\n1 We sing of the shepherd.\n\n2 He kept the city.\n|\n" +
            "@for abbot\nRise, abbot.\n|\nFor every singer.\n"),
        "commons/3-easter.md" to "---\ncommon: singers\nseason: easter\n---\n# evening-prayer\n## hymn\n@for bishop\nEaster bishop.\n|\n@for abbot\nEaster abbot.\n",
    )

    private fun singer(saint: String?, body: String = "# morning-prayer\n", date: LocalDate = ordinary) =
        service(body, date, commons = "singers" + saint?.let { "]\nsaint: [$it" }.orEmpty(), more = singers)

    private fun LiturgyService.hymns(date: LocalDate = ordinary, office: String = "MorningPrayer") = options(html(office, date), "hymn")!!

    @Test
    fun testTheVersionsOfACommonShowForWhomTheyAre() {
        // The kind of saint is not known: every version is offered, the first one is chosen.
        val (all, chosen) = singer(null).hymns()
        assertEquals(mapOf(
            "common:singers" to "1. We sing of the shepherd.... (for an abbot)", "common:singers/2" to "2. We sing of the shepherd.... (for a bishop, for a pope)",
            "common:singers/3" to "3. Rise, abbot. (for an abbot)", "common:singers/4" to "4. For every singer.", "weekday" to "Weekday",
        ), all)
        assertEquals("common:singers", chosen)
        // A kind for which the Common has no version tells nothing about the versions.
        assertEquals(all to chosen, singer("king").hymns())
    }

    @Test
    fun testVersionsForAnotherKindOfSaintAreNotOffered() {
        val (bishop, first) = singer("bishop").hymns()
        assertEquals(listOf("common:singers/2", "common:singers/4", "weekday"), bishop.keys.toList(), "the ids do not change")
        assertEquals(listOf("1. We sing of the shepherd.... (for a bishop, for a pope)", "2. For every singer.", "Weekday"), bishop.values.toList())
        assertEquals("common:singers/2", first)
        val book = singer("bishop").also { it.interactive = false }.html("MorningPrayer", ordinary)
        assertTrue("He kept the city." in book && "He kept the house." !in book)
        assertEquals(listOf("common:singers", "common:singers/3", "common:singers/4", "weekday"), singer("abbot").hymns().first.keys.toList())
        assertEquals(5, singer("abbot, pope").hymns().first.size)
    }

    @Test
    fun testAVersionGivenOrChosenBeforeStaysThoughItDoesNotFit() {
        val given = singer("bishop", "# morning-prayer\n## hymn\n@common singers 3\n").hymns()
        assertEquals(listOf("common:singers/2", "common:singers/3", "common:singers/4", "weekday") to "common:singers/3", given.first.keys.toList() to given.second)

        val service = singer("bishop")
        val key = key(service.html("MorningPrayer", ordinary), "hymn")
        for (id in listOf("common:singers/4", "common:singers", "common:singers/3")) {
            settings.setTextChoice(key, id)
            assertEquals(id, service.hymns().second)
        }
        settings.setTextChoice(key, "common:singers/2")
        assertEquals(listOf("common:singers/2", "common:singers/4", "weekday"), service.hymns().first.keys.toList())
    }

    @Test
    fun testVersionsOfEastertideHaveTheirOwnKinds() {
        val service = singer("bishop", "# morning-prayer\n# evening-prayer\n", easter)
        assertEquals(listOf("common:singers/2", "common:singers/4", "weekday"), service.hymns(easter).first.keys.toList(), "the texts of the year")
        assertEquals(mapOf("common:singers" to "Common of singers", "weekday" to "Weekday"), service.hymns(easter, "EveningPrayer").first)
    }

    @Test
    fun testMistakesInTheKindsOfSaints() {
        fun problem(hymn: String, header: String = "commons: [singers]", field: String = "hymn"): String = try {
            ContentCompiler.compile(base + singers + mapOf(
                "commons/3.md" to "---\ncommon: singers\nname: S\norder: 3\n---\n# morning-prayer\n## $field\n$hymn\n",
                "sanctorale/06-19.md" to "---\ndate: \"06-19\"\nname: FLORA\nrank: optional-memorial\n$header\n---\n\n# morning-prayer\n",
            ), JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
            ""
        } catch (e: ContentCompilationException) { e.problems.joinToString("\n") }
        assertEquals("", problem("@for pope\nText."))
        assertTrue("unknown kind of saint 'sailor'" in problem("@for sailor\nText."))
        assertTrue("unknown kind of saint 'sailor'" in problem("Text.", "commons: [singers]\nsaint: [sailor]"))
        assertTrue("names no kind" in problem("@for\nText."))
        assertTrue("stands before no text" in problem("Text.\n|\n@for pope"))
        assertTrue("may only be the first line" in problem("Text.\n@for pope"))
        assertTrue("belongs to the main field" in problem("@for pope\nText.", field = "responsory"))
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
        settings.setTextChoice(TextChoice.key(ordinary, "morning-prayer", null, "FLORA", CommonElement.INTERCESSIONS.id), "weekday")
        val html = service.html("MorningPrayer", ordinary)
        assertTrue("Green hymn." in html && "Day prayers." in html)
        assertFalse("Seed hymn." in html || "Day hymn." in html || "Water us." in html || "text-choice" in html || "textChoiceSelected" in html)
    }

    private fun nightPrayer(service: LiturgyService, date: LocalDate) = (service.generateNightPrayer(date) as LiturgyResult.Success).html

    private val anthems = listOf("1" to "First anthem", "2" to "Second anthem", "3" to "Third anthem").associate { (number, title) ->
        "ordinary/texts/marian-anthem.$number.md" to "---\nkey: marian-anthem.$number\ntitle: $title\n---\n\nText of the ${title.lowercase()}.\n"
    } + (1..4).flatMap { week -> (0..6).map { day ->
        "psalter/week-$week/night-$day.md" to "---\npsalter-week: $week\nweekday: $day\n---\n\n# night-prayer\n## hymn\nOne night hymn.\n|\nOther night hymn.\n## reading\nReading.\n"
    } }
    private val easterAnthem = mapOf(
        "ordinary/texts/marian-anthem-easter.md" to "---\nkey: marian-anthem-easter\ntitle: Easter anthem\n---\n\nText for Eastertide.\n")

    @Test
    fun testTheMarianAnthemIsRememberedForTheDay() {
        val service = service("# morning-prayer\n", more = anthems + easterAnthem)
        val html = nightPrayer(service, ordinary)
        val (all, first) = options(html, "marian-anthem")!!
        assertEquals(mapOf("marian-anthem.1" to "First anthem", "marian-anthem.2" to "Second anthem", "marian-anthem.3" to "Third anthem"), all)
        assertFalse("Text for Eastertide." in html)
        val other = all.keys.first { it != first }
        settings.setTextChoice(key(html, "marian-anthem"), other)
        val again = nightPrayer(service, ordinary)
        assertEquals(other, options(again, "marian-anthem")!!.second)
        assertTrue("Text of the ${all.getValue(other).lowercase()}." in shown(again, "marian-anthem"))
        assertEquals("marian-anthem.${ordinary.dayOfYear % 3 + 1}", first)
        assertEquals("marian-anthem.${(ordinary.dayOfYear + 1) % 3 + 1}", options(nightPrayer(service, ordinary.plusDays(1)), "marian-anthem")!!.second)
    }

    @Test
    fun testEastertideHasItsOwnMarianAnthem() {
        val service = service("# morning-prayer\n", more = anthems + easterAnthem)
        val html = nightPrayer(service, easter)
        assertTrue("Text for Eastertide." in html)
        assertNull(options(html, "marian-anthem"), "no other anthem is offered in Eastertide")
        // Easter 2026 is on 5 April, Pentecost on 24 May.
        val days = listOf(LocalDate(2026, 4, 4), LocalDate(2026, 4, 5), LocalDate(2026, 5, 24), LocalDate(2026, 5, 25))
        assertEquals(listOf(false, true, true, false), days.map(::isEastertide))
        val without = service("# morning-prayer\n", more = anthems)
        assertEquals(3, options(nightPrayer(without, easter), "marian-anthem")!!.first.size, "a package without the anthem keeps the list")
    }

    @Test
    fun testEastertideHasItsOwnFixedTextsOfNightPrayer() {
        fun fixed(vararg texts: Pair<String, String>) = texts.associate { (key, text) -> "ordinary/texts/$key.md" to "---\nkey: $key\n---\n\n$text\n" }
        // Days without a week of the psalter: Holy Saturday, Easter Sunday and Pentecost.
        val days = listOf("easter-day" to 6, "easter-day" to 0, "pentecost" to 0).associate { (season, day) ->
            "seasons/$season/day-$day.md" to "---\nseason-week: $season\npsalter-week: \"\"\nweekday: $day\n---\n\n# night-prayer\n## reading\nReading.\n"
        }
        val ordinaryTexts = anthems + days + fixed("compline-responsory" to "Usual responsory.", "canticle-of-simeon" to "Usual canticle.")
        val easterTexts = fixed("compline-responsory-easter" to "Easter responsory.", "canticle-of-simeon-easter" to "Easter canticle.")
        val octaveText = fixed("compline-responsory-easter-octave" to "Octave responsory.")
        val all = listOf("Usual responsory.", "Easter responsory.", "Octave responsory.", "Usual canticle.", "Easter canticle.")
        fun shownOn(service: LiturgyService, vararg days: LocalDate) = days.map { day -> nightPrayer(service, day).let { html -> all.filter { it in html } } }

        // Easter 2026 is on 5 April, its octave ends on 12 April, Pentecost is on 24 May.
        val usual = listOf("Usual responsory.", "Usual canticle.")
        val easter = listOf("Easter responsory.", "Easter canticle.")
        val octave = listOf("Octave responsory.", "Easter canticle.")
        val complete = service("# morning-prayer\n", more = ordinaryTexts + easterTexts + octaveText)
        assertEquals(
            listOf(usual, octave, octave, octave, easter, easter, usual),
            shownOn(complete, LocalDate(2026, 4, 4), LocalDate(2026, 4, 5), LocalDate(2026, 4, 8), LocalDate(2026, 4, 12),
                LocalDate(2026, 4, 13), LocalDate(2026, 5, 24), LocalDate(2026, 5, 25)),
        )
        val withoutOctave = service("# morning-prayer\n", more = ordinaryTexts + easterTexts)
        assertEquals(listOf(easter), shownOn(withoutOctave, LocalDate(2026, 4, 8)))
        val withoutEaster = service("# morning-prayer\n", more = ordinaryTexts)
        assertEquals(listOf(usual, usual), shownOn(withoutEaster, LocalDate(2026, 4, 8), LocalDate(2026, 5, 24)))
    }

    @Test
    fun testTheDaysBeforeEasterHaveTheirOwnResponsoryOfNightPrayer() {
        fun responsory(ending: String, text: String) =
            "ordinary/texts/compline-responsory$ending.md" to "---\nkey: compline-responsory$ending\n---\n\n$text responsory.\n"
        val days = (listOf(4, 5, 6).map { "paschal-triduum" to it } + listOf(6, 0).map { "easter-day" to it }).associate { (season, day) ->
            "seasons/$season/day-$day.md" to "---\nseason-week: $season\npsalter-week: \"\"\nweekday: $day\n---\n\n# night-prayer\n## reading\nReading.\n"
        }
        val canticle = "ordinary/texts/canticle-of-simeon.md" to "---\nkey: canticle-of-simeon\n---\n\nUsual canticle.\n"
        val ordinaryTexts = anthems + days + canticle + responsory("", "Usual")
        val thursday = responsory("-holy-thursday", "Thursday")
        val friday = responsory("-good-friday", "Friday")
        val saturday = responsory("-holy-saturday", "Saturday")
        val names = listOf("Usual", "Thursday", "Friday", "Saturday", "Easter")
        fun shownOn(service: LiturgyService, first: LocalDate) = (0..4).map { day ->
            val html = nightPrayer(service, first.plusDays(day))
            assertTrue("Usual canticle." in html, "the canticle has no form of its own on these days")
            names.single { "$it responsory." in html }
        }

        val complete = service("# morning-prayer\n", more = ordinaryTexts + thursday + friday + saturday + responsory("-easter", "Easter"))
        // From Wednesday to Easter Sunday: 5 April 2026 and 28 March 2027.
        listOf(LocalDate(2026, 4, 1), LocalDate(2027, 3, 24)).forEach { wednesday ->
            assertEquals(listOf("Usual", "Thursday", "Friday", "Saturday", "Easter"), shownOn(complete, wednesday))
        }
        val onlyFriday = service("# morning-prayer\n", more = ordinaryTexts + friday)
        assertEquals(listOf("Usual", "Usual", "Friday", "Usual", "Usual"), shownOn(onlyFriday, LocalDate(2027, 3, 24)))
        val without = service("# morning-prayer\n", more = ordinaryTexts)
        assertEquals(List(5) { "Usual" }, shownOn(without, LocalDate(2027, 3, 24)))
    }

    @Test
    fun testVariantsOfOneTextAreRemembered() {
        val service = service("# morning-prayer\n## hymn\nProper hymn.\n|\nSecond proper hymn.\n", rank = "feast", commons = "", more = anthems)
        val feast = flora.copy(rankKey = RankKeys.FEAST)
        val html = service.html("MorningPrayer", ordinary, feast)
        assertEquals(mapOf("proper" to "1. Proper hymn.", "proper/2" to "2. Second proper hymn.") to "proper", options(html, "hymn"))
        assertFalse("<optgroup" in html)
        settings.setTextChoice(key(html, "hymn"), "proper/2")
        assertTrue("Second proper hymn." in shown(service.html("MorningPrayer", ordinary, feast), "hymn"))

        val night = nightPrayer(service, ordinary)
        assertEquals(listOf("weekday", "weekday/2"), options(night, "hymn")!!.first.keys.toList())
        assertEquals(1, Regex("function textChoiceSelected").findAll(night).count())
        settings.setTextChoice(key(night, "hymn"), "weekday/2")
        service.interactive = false
        val book = nightPrayer(service, ordinary)
        assertTrue("Other night hymn." in book)
        assertFalse("One night hymn." in book || "<select" in book || "<script" in book)
    }

    @Test
    fun testTheInvitatoryPsalmIsRemembered() {
        val psalms = listOf("Psalm 95", "Psalm 100").withIndex().associate { (i, name) ->
            "ordinary/psalms/invitatory/$i.md" to "---\nrole: invitatory\nposition: ${i + 1}\nname: $name\nsummary: S\nverset: V\nverset-address: A\n---\n\n[ANT]Words of $name.\n[ANT]\n"
        }
        val service = service("# morning-prayer\n", more = psalms)
        val html = service.html("Invitatory", ordinary)
        val (all, first) = options(html, "invitatory-psalm")!!
        assertEquals(listOf("Psalm 95", "Psalm 100"), all.keys.toList())
        val other = all.keys.first { it != first }
        settings.setTextChoice(key(html, "invitatory-psalm"), other)
        val again = service.html("Invitatory", ordinary)
        assertEquals(other, options(again, "invitatory-psalm")!!.second)
        val visible = again.substringAfter("<div class=\"choice-invitatory-psalm-${all.keys.indexOf(other)}\" style=\"display:block;\">")
        assertTrue("Words of $other." in visible)
    }

    /** The Hebdomadarz chooses the text with these [fields] for a [part] of an [hour]. */
    private fun arrange(hour: String, part: String, vararg fields: Pair<String, String>, date: LocalDate = ordinary) =
        settings.arrangements.arrange(date, hour, part, TextHash.of(fields.toMap()), now = 1000, today = date)

    private fun LiturgyService.result(office: String, date: LocalDate = ordinary, feast: FeastInfo? = flora) = when (office) {
        "Invitatory" -> generateInvitatory(date, selectedFeast = feast)
        "MorningPrayer" -> generateMorningPrayer(date, selectedFeast = feast)
        "NightPrayer" -> generateNightPrayer(date)
        else -> generateMinorOffice(date, officeName = office, selectedFeast = feast)
    } as LiturgyResult.Success

    @Test
    fun testTheUsersChoiceComesBeforeTheHebdomadarzAndTheDefault() {
        val service = service("# morning-prayer\n")
        val default = service.result("MorningPrayer")
        val key = key(default.html, "hymn")
        assertEquals(emptyList(), default.missingArrangements)
        arrange("morning-prayer", "hymn", "hymn" to "Seed hymn.")
        val arranged = service.result("MorningPrayer")
        assertEquals("common:gardeners/2", options(arranged.html, "hymn")!!.second)
        assertTrue("Seed hymn." in shown(arranged.html, "hymn"))
        assertEquals("common:gardeners", options(arranged.html, "intercessions")!!.second, "only the hymn is arranged")
        assertEquals("common:gardeners", options(service.html("EveningPrayer", ordinary), "hymn")!!.second, "only in the morning")
        assertNull(settings.getTextChoice(key), "an arrangement is not a choice of the user")
        service.interactive = false
        assertTrue(service.result("MorningPrayer").html.let { "Seed hymn." in it && "Green hymn." !in it }, "a book follows it too")
        service.interactive = true

        settings.setTextChoice(key, "common:bakers")
        val own = service.result("MorningPrayer")
        assertEquals("common:bakers", options(own.html, "hymn")!!.second)
        assertEquals(emptyList(), own.missingArrangements)
        settings.setTextChoice(key, "common:sailors")
        assertEquals("common:gardeners/2", options(service.html("MorningPrayer", ordinary), "hymn")!!.second, "the user's text is gone")
        settings.removeTextChoice(key)
        assertEquals(arranged, service.result("MorningPrayer"))
        settings.arrangements.arrange(ordinary, "morning-prayer", "hymn", null, now = 1000, today = ordinary)
        assertEquals(default, service.result("MorningPrayer"), "withdrawn")
    }

    @Test
    fun testTheArrangedTextIsFoundAtAnotherPlaceOfTheList() {
        arrange("morning-prayer", "hymn", "hymn" to "Seed hymn.")
        val reordered = mapOf("commons/1.md" to base.getValue("commons/1.md").replace("Green hymn.\n|\nSeed hymn.", "Another.\n|\nGreen hymn.\n|\nSeed hymn."))
        val html = service("# morning-prayer\n", more = reordered).html("MorningPrayer", ordinary)
        assertEquals("common:gardeners/3", options(html, "hymn")!!.second)
        assertTrue("Seed hymn." in shown(html, "hymn"))
    }

    @Test
    fun testAMissingTextLeavesTheDefaultAndIsReported() {
        val service = service("# morning-prayer\n## intercessions\nHer own prayers.\n")
        val default = service.html("MorningPrayer", ordinary)
        val missing = listOf(
            arrange("morning-prayer", "hymn", "hymn" to "Hymn of another package."),
            // A part with a proper text is not to be chosen, though the package has the text.
            arrange("morning-prayer", "intercessions", "intercessions" to "Water us."),
        )
        settings.arrangements.arrange(ordinary, "morning-prayer", "later-element", "abc", now = 1000, today = ordinary)
        val result = service.result("MorningPrayer")
        assertEquals(default, result.html)
        assertEquals(missing, result.missingArrangements)
        // The only text of the part is the arranged one: nothing to report.
        arrange("morning-prayer", "intercessions", "intercessions" to "Her own prayers.")
        assertEquals(listOf("hymn"), service.result("MorningPrayer").missingArrangements.map { it.element })
        arrange("night-prayer", "marian-anthem", "text" to "x")
        val night = service("# morning-prayer\n", more = anthems.filterKeys { "psalter" in it })
        assertEquals(listOf("marian-anthem"), night.result("NightPrayer").missingArrangements.map { it.element }, "a package without anthems")
    }

    @Test
    fun testEveryKindOfChoiceFollowsTheArrangement() {
        val psalms = listOf("Psalm 95", "Psalm 100").withIndex().associate { (i, name) ->
            "ordinary/psalms/invitatory/$i.md" to "---\nrole: invitatory\nposition: ${i + 1}\nname: $name\nsummary: S\nverset: V\nverset-address: A\n---\n\n[ANT]Words of $name.\n[ANT]\n"
        }
        val daytime = (1..4).associate { week -> "psalter/week-$week/sext.md" to
            "---\npsalter-week: $week\nweekday: 5\n---\n\n# sext\n## hymn\nNoon hymn.\n|\nOther noon hymn.\n## reading\nReading.\n" }
        val body = "# morning-prayer\n## responsory\nHer own responsory.\n"
        // The psalter of the test already has these days: its hours and the hymns of the daytime go into one file.
        val merged = daytime.keys.withIndex().associate { (i, path) -> "psalter/week-${i + 1}/day-5.md" to
            base.getValue("psalter/week-${i + 1}/day-5.md") + daytime.getValue(path).substringAfter("---\n\n") }
        val service = service(body, more = psalms + anthems + merged)
        val hours = mapOf("Invitatory" to "invitatory", "MorningPrayer" to "morning-prayer", "Sext" to "sext", "NightPrayer" to "night-prayer")
        var checked = 0
        for ((office, hour) in hours) {
            val parts = Regex("data-part=\"([^\"]*)\"").findAll(service.result(office).html).map { it.groupValues[1] }.toList()
            for (part in parts) {
                val (all, default) = options(service.result(office).html, part)!!
                val other = all.keys.last { it != default }
                val texts = when (part) {
                    "invitatory-psalm" -> mapOf("text" to service.invitatoryPsalms.first { it.name == other }.text)
                    "marian-anthem" -> mapOf("text" to service.fixedText(other))
                    "invitatory-antiphon" -> mapOf("antiphon" to "Day invitatory.")
                    "hymn" -> mapOf("hymn" to when (office) { "Sext" -> "Other noon hymn."; "NightPrayer" -> "Other night hymn."; else -> "Day hymn." })
                    "short-reading" -> mapOf("reading" to "Day reading.", "reading_address" to "Day 1:1", "responsory" to "Her own responsory.")
                    "canticle-antiphon" -> mapOf("opening_canticle_antiphon" to "Day antiphon.", "closing_canticle_antiphon" to "Day antiphon.")
                    else -> mapOf("intercessions" to "Day prayers.")
                }
                arrange(hour, part, *texts.toList().toTypedArray())
                val result = service.result(office)
                assertEquals(other, options(result.html, part)!!.second, "$office $part")
                assertEquals(emptyList(), result.missingArrangements, "$office $part")
                checked++
            }
        }
        assertEquals(9, checked)
        // In Eastertide there is one anthem: another one is not allowed (General Instruction, 92).
        arrange("night-prayer", "marian-anthem", "text" to "Text of the first anthem.", date = easter)
        val night = service("# morning-prayer\n", more = anthems + easterAnthem).result("NightPrayer", easter)
        assertTrue("Text for Eastertide." in night.html && "first anthem" !in night.html)
        assertEquals(listOf("marian-anthem"), night.missingArrangements.map { it.element })
    }

    @Test
    fun testAnArrangedVersionForAnotherSaintIsShown() {
        val service = singer("bishop")
        assertFalse("common:singers/3" in service.hymns().first)
        arrange("morning-prayer", "hymn", "hymn" to "Rise, abbot.")
        assertEquals("common:singers/3", service.hymns().second)
        assertEquals(emptyList(), service.result("MorningPrayer").missingArrangements)
    }

    @Test
    fun testAnotherCelebrationTakesTheArrangedTextWhenItHasIt() {
        val service = service("# morning-prayer\n")
        val weekday = FeastInfo(1, "ordinary-week-11", null, null, null, null)
        arrange("morning-prayer", "hymn", "hymn" to "Day hymn.")
        assertEquals(emptyList(), service.result("MorningPrayer", feast = weekday).missingArrangements)
        val missing = arrange("morning-prayer", "hymn", "hymn" to "Seed hymn.")
        assertEquals(listOf(missing), service.result("MorningPrayer", feast = weekday).missingArrangements)
    }
}
