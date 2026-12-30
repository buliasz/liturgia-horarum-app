// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContentCompilerTest {

    private val files = mapOf(
        "README.md" to "ignored",
        "manifest.yaml" to "package.id: test\npackage.name: Test pack\nschema.version: \"1\"\n",
        "labels.yaml" to "office.invitatory: Invitatory\nsolemnity: Solemnity\n",
        "rules.yaml" to "- name: \"17 December\"\n  rule: replaces-feria\n- date: \"06-24\"\n  rule: moves\n  arg: \"2\"\n",
        "places/dioceses.yaml" to "- id: all\n  name: ALL DIOCESES\n- id: north\n  name: North diocese\n- id: south\n  name: South diocese\n",
        "places/congregations.yaml" to "- id: all\n  name: ALL CONGREGATIONS\n- id: none\n  name: NO CONGREGATION\n- id: monks\n  name: Monks\n",
        "places/areas.yaml" to """
            - id: country
              name: In the country
              dioceses: [north, south]
            - id: north-town
              name: In the north
              local-in: [north]
            - id: south-town
              name: In the south
              local-in: [south]
            - id: north-monks
              name: In the north and with the monks
              dioceses: [north]
              congregations: [monks]
        """.trimIndent(),
        "ordinary/texts/our-father.md" to "---\nkey: our-father\ntitle: Our Father\n---\n\n**Our Father**\\who art in heaven\n",
        "ordinary/psalms/invitatory/psalm-95.md" to
            "---\nrole: invitatory\nposition: 1\nname: Psalm 95\nsummary: Call\nverset: Encourage\nverset-address: Heb 3:13\n---\n[ANT]\n<div>\nCome, let us sing<br/>\n</div>\n",
        "psalter/week-1/day-1.md" to """
            ---
            psalter-week: 1
            weekday: 1
            ---

            # invitatory

            ## antiphon
            Come, let us worship.

            # morning-prayer

            ## hymn
            First line,
            second line.

            Last stanza.

            ## psalm_1.psalm_text
            Verse one *
              indented verse.
        """.trimIndent(),
        "sanctorale/06/06-24-birth-of-john.md" to """
            ---
            date: "06-24"
            place:
              - ""
              - north-town
            name: BIRTH OF JOHN THE BAPTIST
            rank: solemnity
            ---

            # invitatory

            ## psalm_name
            Psalm 95

            ## psalm
            @psalm Psalm 95

            # night-prayer
        """.trimIndent(),
    )

    private fun compiled(input: Map<String, String> = files): AppDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ContentCompiler.compile(input, driver)
        return AppDatabase(driver)
    }

    @Test
    fun testCompilesPackageTables() {
        val q = compiled().appDatabaseQueries
        assertEquals("Test pack", q.getPackInfo("package.name").executeAsOne().value_)
        assertEquals("1", q.getPackInfo("schema.version").executeAsOne().value_)
        assertEquals("Invitatory", q.getAllLabels().executeAsList().first { it.key == "office.invitatory" }.text)
        val rules = q.getAllFeastRules().executeAsList()
        assertEquals(listOf("replaces-feria", "moves"), rules.map { it.rule })
        assertEquals("2", rules[1].arg)
        assertNull(rules[0].date)
        assertEquals(listOf("all", "north", "south"), q.getPlaceGroups("diocese").executeAsList().map { it.id })
        // Areas become the place tags of their groups.
        val north = q.getPlaceTags("diocese").executeAsList().filter { it.group_id == "north" }.map { it.scope to it.tag }
        assertEquals(listOf("general" to "In the country", "general" to "In the north and with the monks",
            "specific" to "In the north"), north)
        assertEquals(listOf("In the north and with the monks"),
            q.getPlaceTags("congregation").executeAsList().filter { it.group_id == "monks" }.map { it.tag })
        assertEquals("<b>Our Father</b><br/>who art in heaven", q.getAllFixedTexts().executeAsList().single().text)
        assertEquals("Psalm 95", q.getFixedPsalms("invitatory").executeAsList().single().name)
    }

    @Test
    fun testCompilesOfficeFiles() {
        val q = compiled().appDatabaseQueries
        val morning = q.getMorningPrayerPsalter("1", "1").executeAsOne()
        assertEquals("<div>First line,<br/></div>\n<div>second line.<br/><br/></div>\n\n<div>Last stanza.<br/><br/></div>", morning.hymn)
        assertEquals("<div class=nwc>Verse one *<br/></div>\n<div class=wci>indented verse.<br/><br/></div>", morning.psalm_1__psalm_text)
        assertNull(morning.reading)
        assertEquals("Come, let us worship.", q.getInvitatoryPsalter("1", "1").executeAsOne().antiphon)

        val feast = q.getInvitatoryFeasts("06-24", "BIRTH OF JOHN THE BAPTIST", "solemnity").executeAsOne()
        assertEquals("|In the north", feast.feast_place)
        assertNull(feast.feast_name_suffix)
        assertEquals("[ANT]\n<div>\nCome, let us sing<br/>\n</div>", feast.psalm)
        // An hour heading without fields still defines the celebration for that hour.
        assertEquals(1, q.getNightPrayerFeasts("06-24", "BIRTH OF JOHN THE BAPTIST", "solemnity").executeAsList().size)
    }

    @Test
    fun testReportsProblemsWithLocations() {
        val broken = files + mapOf(
            "psalter/week-1/day-2.md" to "---\npsalter-week: 1\nweekday: 2\ncolour: red\n---\n# lauds\n## hymn\nx\n",
            "psalter/week-1/day-3.md" to "---\npsalter-week: 1\nweekday: 3\n---\n# morning-prayer\n## hymm\nx\n## psalm\n@psalm Psalm 999\n",
            "psalter/copy.md" to files.getValue("psalter/week-1/day-1.md"),
            "ordinary/texts/our-father-2.md" to files.getValue("ordinary/texts/our-father.md"),
        )
        val e = assertFailsWith<ContentCompilationException> { compiled(broken) }
        val messages = e.problems.map { it.toString() }
        assertTrue(messages.any { it.startsWith("psalter/week-1/day-2.md:4: unknown key 'colour'") }, messages.toString())
        assertTrue(messages.any { it.startsWith("psalter/week-1/day-2.md:6: unknown hour 'lauds'") }, messages.toString())
        assertTrue(messages.any { it.startsWith("psalter/week-1/day-3.md:6: unknown field 'hymm'") }, messages.toString())
        assertTrue(messages.any { it.contains("also defined in psalter/copy.md") }, messages.toString())
        assertTrue(messages.any { it.startsWith("ordinary/texts/our-father.md: cannot store FixedText (key=our-father") }, messages.toString())
    }

    private val john = "sanctorale/06/06-24-birth-of-john.md"
    /** The birth of John file with another place list (and optionally another name). */
    private fun johnCopy(place: String, name: String = "BIRTH OF JOHN THE BAPTIST") = files.getValue(john)
        .replace("place:\n  - \"\"\n  - north-town", "place: $place")
        .replace("name: BIRTH OF JOHN THE BAPTIST", "name: $name")

    private fun problemsOf(input: Map<String, String>): List<String> =
        assertFailsWith<ContentCompilationException> { compiled(input) }.problems.map { it.toString() }

    @Test
    fun testReportsUnknownPlacesAndGroups() {
        val messages = problemsOf(files + mapOf(
            "sanctorale/06/06-24-other.md" to johnCopy("west-town"),
            "rules.yaml" to "- place: [north-town, nowhere]\n  rule: moves\n",
            "places/areas.yaml" to files.getValue("places/areas.yaml") +
                "\n- id: east-town\n  name: In the east\n  local-in: [east]\n- id: lost\n  name: Nowhere in particular\n",
        ))
        assertTrue(messages.any { it.startsWith("sanctorale/06/06-24-other.md:3: unknown place 'west-town'") }, messages.toString())
        assertTrue(messages.any { it.startsWith("rules.yaml:1: unknown place 'nowhere'") }, messages.toString())
        assertTrue(messages.any { it.contains("area 'east-town': no group 'east' in places/dioceses.yaml") }, messages.toString())
        assertTrue(messages.any { it.contains("area 'lost' has no dioceses, local-in or congregations") }, messages.toString())
        assertEquals(4, messages.size, messages.toString())
    }

    @Test
    fun testNewerCalendarRulesNeedSchema3() {
        fun rules(schema: Int, rules: String) = files + mapOf(
            "manifest.yaml" to "package.id: test\npackage.name: Test pack\nschema.version: $schema\n", "rules.yaml" to rules)
        val newer = listOf(
            "- date: \"07-15\"\n  rule: first-weekday-from\n  arg: 07-15 sunday\n",
            "- date: \"06-24\"\n  rule: active-on-easter-offset\n  arg: \"68\"\n",
            "- date: \"06-24\"\n  rule: weekday-elsewhere\n  arg: In the north\n",
            "- date: \"06-24\"\n  place: north-town\n  rule: active-if-sunday\n  arg: 06-23\n",
            "- date: \"06-24\"\n  rule: active-if-sunday\n  arg: 06-23,06-24\n",
        )
        for (rule in newer) {
            val messages = problemsOf(rules(2, rule))
            assertTrue(messages.single().let { it.startsWith("rules.yaml:1: the rule ") && "schema.version: 3" in it }, messages.toString())
            compiled(rules(3, rule))
        }
        compiled(rules(2, "- date: \"06-24\"\n  rule: active-if-sunday\n  arg: 06-23\n"))
    }

    @Test
    fun testManifestPlaceKeysAreAreaIds() {
        val manifest = files.getValue("manifest.yaml")
        val q = compiled(files + ("manifest.yaml" to "${manifest}last-sunday-of-october.feria-place: north-town\n"))
            .appDatabaseQueries
        assertEquals("In the north", q.getPackInfo("last-sunday-of-october.feria-place").executeAsOne().value_)
        val messages = problemsOf(files + ("manifest.yaml" to "${manifest}last-sunday-of-october.feria-place: In the north\n"))
        assertTrue(messages.any { it.startsWith("manifest.yaml:4: unknown place 'In the north'") }, messages.toString())
    }

    private fun withSources(source: String?): Map<String, String> = files.mapValues { (path, text) ->
        if (source != null && path.endsWith(".md") && text.trimStart().startsWith("---"))
            text.replaceFirst("---\n", "---\nsource: $source\n") else text
    } + mapOf(
        "manifest.yaml" to files.getValue("manifest.yaml") + "package.require-sources: \"true\"\n",
        "sources.yaml" to "- id: example-bible\n  title: Example Bible\n  license: Public domain\n" +
            "- id: example-hymnal\n  title: Example Hymnal\n  author: A. Writer\n  license: Public domain\n",
    )

    @Test
    fun testRequiresKnownSourcesWhenTheManifestSaysSo() {
        compiled(withSources("example-bible"))
        compiled(withSources("[example-bible, example-hymnal]"))
        val textFiles = files.keys.count { it.endsWith(".md") && it != "README.md" }
        val missing = problemsOf(withSources(null))
        assertEquals(textFiles, missing.count { it.contains("missing 'source' (required by package.require-sources)") }, missing.toString())
        val unknown = problemsOf(withSources("[example-bible, nowhere]"))
        assertTrue(unknown.isNotEmpty() && unknown.all { it.contains("unknown source 'nowhere'") }, unknown.toString())
        val noList = problemsOf(withSources("example-bible") - "sources.yaml")
        assertTrue(noList.any { it.startsWith("sources.yaml: missing file") }, noList.toString())
        val badList = problemsOf(withSources("example-bible") + ("sources.yaml" to "- id: example-bible\n  title: Example Bible\n"))
        assertTrue(badList.any { it.contains("source 'example-bible' has no 'license'") }, badList.toString())
    }

    @Test
    fun testRejectsPlaceTagsInTheGroupLists() {
        val messages = problemsOf(files + ("places/dioceses.yaml" to
            "- id: north\n  name: North diocese\n  specific:\n    - In the north\n"))
        assertTrue(messages.any { it.startsWith("places/dioceses.yaml:1: places are listed in places/areas.yaml") }, messages.toString())
    }

    @Test
    fun testReportsDuplicateCelebrations() {
        // Same date, name and rank, overlapping places ("In the north") and the same invitatory texts.
        val messages = problemsOf(files + mapOf("sanctorale/06/06-24-copy.md" to johnCopy("north-town")))
        assertEquals(
            listOf("sanctorale/06/06-24-copy.md: duplicate of sanctorale/06/06-24-birth-of-john.md: same celebration, places and texts (invitatory)"),
            messages,
        )
    }

    @Test
    fun testAllowsSharedTextsOfDifferentCelebrationsOrPlaces() {
        compiled(files + mapOf(
            // Another place: each diocese sees one celebration.
            "sanctorale/06/06-24-south.md" to johnCopy("south-town"),
            // Another celebration sharing the common texts.
            "sanctorale/06/06-24-other.md" to johnCopy("north-town", name = "ANOTHER SAINT"),
        ))
    }
}
