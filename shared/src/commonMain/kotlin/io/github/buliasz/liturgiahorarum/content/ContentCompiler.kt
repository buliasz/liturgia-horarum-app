// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.shared.CALENDAR_RULES_SCHEMA_VERSION
import io.github.buliasz.liturgiahorarum.shared.COMMON_REFERENCES_SCHEMA_VERSION
import io.github.buliasz.liturgiahorarum.shared.COMMON_SEASON_EASTER
import io.github.buliasz.liturgiahorarum.shared.CommonReference
import io.github.buliasz.liturgiahorarum.shared.CommonTexts
import io.github.buliasz.liturgiahorarum.shared.SAINT_LABEL_PREFIX
import io.github.buliasz.liturgiahorarum.shared.FeastRules
import io.github.buliasz.liturgiahorarum.shared.PackInfoKeys
import io.github.buliasz.liturgiahorarum.shared.RankKeys
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import com.charleskorn.kaml.YamlTaggedNode

/**
 * Compiles a content package in the Markdown/YAML source format into the content database.
 *
 * Package layout (paths relative to the package root, `/`-separated):
 * ```
 * manifest.yaml                     package information (PackInfo); `*.feria-place` values are area ids
 * labels.yaml                       key: text                     (Label)
 * rules.yaml                        list of calendar rules        (FeastRule)
 * places/dioceses.yaml              dioceses offered in the settings (PlaceGroup)
 * places/congregations.yaml         congregations offered in the settings (PlaceGroup)
 * places/areas.yaml                 places of celebrations and where they apply (PlaceTag)
 * sources.yaml                      where the texts come from: id, title, author, licence, url, notes
 * ordinary/texts/<key>.md           fixed texts                   (FixedText)
 * ordinary/psalms/<role>/<name>.md  fixed psalms                  (FixedPsalm)
 * psalter/…/<file>.md                  four-week psalter             (*_Psalter)
 * seasons/…/<file>.md                  seasons                       (*_Periodical)
 * sanctorale/…/<file>.md                 dated celebrations            (*_Feasts)
 * commons/…/<file>.md                  Commons of the saints         (Common, CommonText)
 * ```
 * Celebrations of one date are stored in the order of their `order` front matter value (then path); the app
 * offers them in that order and defaults to the first applicable one.
 * Office files have one `# <hour>` section per hour and one `## <field>` section per text field
 * (`psalm_1.psalm_text` stands for the `psalm_1__psalm_text` column). A missing field is NULL. A field body
 * `@psalm <name>` is replaced by the text of the fixed psalm with that name. Other files are ignored.
 * Text files may name their sources (`source: <id>` or a list of ids from sources.yaml); with
 * `package.require-sources: "true"` in the manifest every text file must name one.
 *
 * Places: `dioceses.yaml` and `congregations.yaml` list `id` and `name` of each group (ids `all` and `none`
 * are the special "all dioceses/congregations" and "no congregation" choices). Each entry of `areas.yaml` is
 * a place a celebration can have (a country, a diocese, a town, a church, an order):
 * ```
 * - id: brusy
 *   name: W Brusach            # shown with the celebration
 *   dioceses: [...]            # the whole of these dioceses celebrates it (diocesan calendar)
 *   local-in: [...]            # a local celebration (town, church) in these dioceses, offered as an option
 *   congregations: [...]       # these congregations celebrate it
 * ```
 * Celebrations (`place`) and rules name areas by id; an empty item of a `place` list stands for the general
 * calendar (a celebration with variants for some places).
 *
 * Commons: a file has `common` (id), `name`, `order` and the hours and fields of an office. A second file with the
 * same `common` and `season: easter` holds the fields that differ in Eastertide; an empty field there means that
 * the text is not available in Eastertide, and a Common without that file is not offered then. A celebration names
 * the Commons it may use (`commons: [martyrs, pastors]`, the preferred one first) and the saint's name in the
 * forms they need: `name-forms:` with `genitive`, … (the name, put in place of `[NAME:genitive]` in their texts) and
 * `title-genitive`, … ("saint" or "blessed", in place of `[TITLE:genitive]`).
 *
 * A version of the main field of a part may begin with the line `@for <kind>[, <kind>…]`: it is meant for these kinds of saints
 * (CommonVersion). A celebration names the kinds it is about: `saint: [bishop, martyr]` (FeastSaint). The app then offers only the
 * versions for them, and all when no version is. A kind is an id with a name in labels.yaml: `saint.<kind>`.
 *
 * A text of a celebration may be a reference to one of its Commons: `@common <id> <number>` stands for that variant of
 * the same field of the same hour there, with the saint's name (each variant of the text may be a reference). In
 * Eastertide it is the text of Eastertide; where the Common has none then, a memorial takes the whole part of the hour
 * from the weekday, and any other celebration needs its own text. Such a package needs `schema.version: 2`.
 *
 * Consistency checks (reported as problems like syntax errors):
 * - every area has at least one diocese or congregation, all of them defined in the group lists;
 * - every place of a celebration or rule is an area id;
 * - two celebrations of one date with the same name, suffix and rank, overlapping places and identical
 *   texts of an hour are duplicates (the app would offer the same office twice).
 */
object ContentCompiler {

    val hours: List<Pair<String, String>> = listOf(
        "invitatory" to "Invitatory",
        "office-of-readings" to "OfficeOfReadings",
        "morning-prayer" to "MorningPrayer",
        "terce" to "Terce",
        "sext" to "Sext",
        "none" to "None",
        "evening-prayer" to "EveningPrayer",
        "night-prayer" to "NightPrayer",
    )

    /** [keys]: front matter key → key column; `order` (sanctorale only) sets the order of a date's celebrations. */
    internal class OfficeKind(
        val directory: String,
        val tableSuffix: String,
        val keys: List<Pair<String, String>>,
        val ordered: Boolean = false,
    )

    /** Manifest key: "true" makes `source` required in every text file. */
    internal const val REQUIRE_SOURCES = "package.require-sources"

    /** Manifest keys whose values are area ids (places/areas.yaml). */
    internal val manifestPlaceKeys = setOf(PackInfoKeys.LAST_SUNDAY_OF_OCTOBER_FERIA_PLACE)

    internal val officeKinds = listOf(
        OfficeKind(
            "sanctorale", "Feasts", listOf(
                "date" to "date", "place" to "feast_place", "name" to "feast_name",
                "suffix" to "feast_name_suffix", "rank" to "feast_type",
            ),
            ordered = true,
        ),
        OfficeKind("seasons", "Periodical", listOf("season-week" to "liturgical_period_week", "psalter-week" to "psalms_week", "weekday" to "weekday")),
        OfficeKind("psalter", "Psalter", listOf("psalter-week" to "psalms_week", "weekday" to "weekday")),
    )

    const val PSALM_REFERENCE = "@psalm "

    /** Begins the line before a version of a text of a Common that names the kinds of saints it is for. */
    internal const val VERSION_FOR = "@for"

    internal const val COMMONS_DIRECTORY = "commons"

    /** Grammatical forms of a saint's name, as in the `[NAME:<form>]` and `[TITLE:<form>]` placeholders. */
    private val cases = listOf("nominative", "genitive", "dative", "accusative", "instrumental", "locative", "vocative")

    /** Keys of `name-forms`. */
    internal val nameForms = cases + cases.map { "title-$it" }

    private val namePlaceholder = Regex("\\[(?:NAME|TITLE)(?::([^\\]]*))?]")

    /**
     * Creates the schema in the empty database behind [driver] and fills it from [files] (relative path → text).
     * @throws ContentCompilationException listing every problem found; nothing is guaranteed to be written then.
     */
    fun compile(files: Map<String, String>, driver: SqlDriver) {
        AppDatabase.Schema.create(driver)
        val compilation = Compilation(files, driver)
        AppDatabase(driver).transaction { compilation.run() }
        if (compilation.problems.isNotEmpty()) throw ContentCompilationException(compilation.problems)
    }

    private class Compilation(val files: Map<String, String>, val driver: SqlDriver) {
        val problems = mutableListOf<ContentProblem>()
        private val columnsCache = mutableMapOf<String, List<String>>()
        private val psalmsByName = mutableMapOf<String, String>()
        private val seenKeys = mutableMapOf<Pair<String, List<String?>>, String>()
        /** Group ids per kind ("diocese", "congregation"). */
        private val groupIds = mutableMapOf<String, MutableSet<String>>()
        /** Area id → name (the text stored with celebrations and matched against the place tags). */
        private val areaNames = mutableMapOf<String, String>()
        private val feastRows = mutableListOf<FeastRow>()
        /** Source ids from sources.yaml; null when the package has no sources.yaml. */
        private var sourceIds: Set<String>? = null
        private var requireSources = false
        private val commonIds = mutableSetOf<String>()
        /** (common, season, hour, column) → the variants of the text. */
        private val commonVariants = mutableMapOf<List<String>, List<String>>()
        /** The kinds of saints named in labels.yaml. */
        private val saintKinds = mutableSetOf<String>()
        private var schemaVersion: Int? = null
        /** (date, name) of the rules `easter-offset` → days after Easter Sunday. */
        private val easterOffsets = mutableMapOf<Pair<String?, String?>, Int?>()

        /** A stored `*_Feasts` row: [content] holds the hour's text fields (column → value). */
        inner class FeastRow(val path: String, val table: String, val keys: Map<String, String?>, val content: Map<String, String?>)

        fun run() {
            val manifest = yamlFile("manifest.yaml")?.let { asMap("manifest.yaml", it) }
            if (manifest == null) problems.add(ContentProblem("manifest.yaml", null, "missing file"))
            requireSources = manifest?.value(REQUIRE_SOURCES)?.let { scalar("manifest.yaml", it) } == "true"
            schemaVersion = manifest?.value(PackInfoKeys.SCHEMA_VERSION)?.let { scalar("manifest.yaml", it) }?.toIntOrNull()
            yamlFile("sources.yaml")?.let { compileSources(it) }
                ?: run { if (requireSources) problems += ContentProblem("sources.yaml", null, "missing file (required by $REQUIRE_SOURCES)") }

            yamlFile("labels.yaml")?.let { node ->
                asMap("labels.yaml", node)?.forEach { (key, value) ->
                    val text = scalar("labels.yaml", value)
                    if (text == null) problem("labels.yaml", value, "label '${key.content}' has no text")
                    else insert("Label", listOf("key" to key.content, "text" to text))
                    if (key.content.startsWith(SAINT_LABEL_PREFIX)) saintKinds += key.content.removePrefix(SAINT_LABEL_PREFIX)
                }
            }

            yamlFile("places/dioceses.yaml")?.let { compileGroups("places/dioceses.yaml", "diocese", it) }
            yamlFile("places/congregations.yaml")?.let { compileGroups("places/congregations.yaml", "congregation", it) }
            yamlFile("places/areas.yaml")?.let { compileAreas(it) }
            // After the areas: some manifest values are area ids, stored as area names like the celebrations' places.
            manifest?.forEach { (key, value) ->
                val text = if (key.content in manifestPlaceKeys) placeNames("manifest.yaml", value)
                else scalar("manifest.yaml", value)
                insert("PackInfo", listOf("key" to key.content, "value" to text))
            }
            yamlFile("rules.yaml")?.let { node -> compileRules(node) }

            val paths = files.keys.filter { it.endsWith(".md") }.sorted()
            paths.filter { it.startsWith("ordinary/texts/") }.forEach { compileFixedText(it) }
            paths.filter { it.startsWith("ordinary/psalms/") }.forEach { compileFixedPsalm(it) }
            // Before the celebrations, which name the Commons they may use.
            compileCommons(paths.filter { it.startsWith("$COMMONS_DIRECTORY/") })
            for (kind in officeKinds) {
                // Celebrations are offered (and the first applicable one is the default) in table order.
                paths.filter { it.startsWith(kind.directory + "/") }
                    .mapNotNull { prepareOffices(it, kind) }
                    .sortedWith(compareBy<OfficeFile> { it.keyValues.first().second }
                        .thenBy { it.order ?: Long.MAX_VALUE }
                        .thenBy { it.doc.path })
                    .forEach { compileOffices(it, kind) }
            }
            checkDuplicateCelebrations()
        }

        // --- YAML helpers ---------------------------------------------------------------------------

        fun yamlFile(path: String): YamlNode? {
            currentPath = path
            val text = files[path] ?: return null
            return parseYaml(path, text, 0)
        }

        fun parseYaml(path: String, text: String, lineOffset: Int): YamlNode? {
            if (text.isBlank()) return null
            return try {
                Yaml.default.parseToYamlNode(text)
            } catch (e: YamlException) {
                problems += ContentProblem(path, e.line + lineOffset, "invalid YAML: ${e.message}")
                null
            }
        }

        fun problem(path: String, node: YamlNode?, message: String) {
            problems += ContentProblem(path, node?.location?.line, message)
        }

        fun asMap(path: String, node: YamlNode): Map<YamlScalar, YamlNode>? = when (val n = untag(node)) {
            is YamlMap -> n.entries
            is YamlNull -> emptyMap()
            else -> { problem(path, n, "expected a map of 'key: value' entries"); null }
        }

        fun untag(node: YamlNode): YamlNode = if (node is YamlTaggedNode) untag(node.innerNode) else node

        /** Scalar text; a list becomes its items joined with `|` (the database form of alternatives). */
        fun scalar(path: String, node: YamlNode?): String? = when (val n = node?.let { untag(it) }) {
            null, is YamlNull -> null
            is YamlScalar -> n.content
            is YamlList -> n.items.joinToString("|") { scalar(path, it) ?: "" }
            else -> { problem(path, n, "expected a text value"); null }
        }

        fun stringList(path: String, node: YamlNode?): List<String> = when (val n = node?.let { untag(it) }) {
            null, is YamlNull -> emptyList()
            is YamlList -> n.items.mapNotNull { scalar(path, it) }
            else -> { problem(path, n, "expected a list"); emptyList() }
        }

        fun checkKeys(path: String, map: Map<YamlScalar, YamlNode>, allowed: Collection<String>, lineOffset: Int = 0) {
            for (key in map.keys) {
                if (key.content !in allowed) {
                    problems += ContentProblem(
                        path, key.location.line + lineOffset,
                        "unknown key '${key.content}' (allowed: ${allowed.joinToString(", ")})"
                    )
                }
            }
        }

        fun Map<YamlScalar, YamlNode>.value(key: String): YamlNode? = entries.firstOrNull { it.key.content == key }?.value

        // --- package tables -------------------------------------------------------------------------

        fun compileRules(node: YamlNode) {
            val path = "rules.yaml"
            val list = untag(node) as? YamlList ?: return problem(path, node, "expected a list of rules")
            val keys = listOf("date" to "date", "place" to "feast_place", "name" to "feast_name",
                "suffix" to "feast_name_suffix", "rank" to "feast_type", "rule" to "rule", "arg" to "arg")
            for (item in list.items) {
                val map = asMap(path, item) ?: continue
                checkKeys(path, map, keys.map { it.first })
                val rule = scalar(path, map.value("rule"))
                if (rule == null) {
                    problem(path, item, "a rule needs a 'rule' value")
                    continue
                }
                val hasPlace = !scalar(path, map.value("place")).isNullOrBlank()
                if ((schemaVersion ?: 0) < CALENDAR_RULES_SCHEMA_VERSION &&
                    FeastRules.needsCalendarRulesSchema(rule, hasPlace, scalar(path, map.value("arg")))) {
                    val form = if (rule == FeastRules.ACTIVE_IF_SUNDAY) " with a 'place' or several dates" else ""
                    problem(path, item, "the rule '$rule'$form needs " +
                        "'${PackInfoKeys.SCHEMA_VERSION}: $CALENDAR_RULES_SCHEMA_VERSION' in manifest.yaml")
                }
                if (rule == FeastRules.EASTER_OFFSET) {
                    easterOffsets[scalar(path, map.value("date")) to scalar(path, map.value("name"))] =
                        scalar(path, map.value("arg"))?.trim()?.toIntOrNull()
                }
                insert("FeastRule", keys.map { (k, column) ->
                    column to if (k == "place") placeNames(path, map.value(k)) else scalar(path, map.value(k))
                })
            }
        }

        fun compileGroups(path: String, kind: String, node: YamlNode) {
            val list = untag(node) as? YamlList ?: return problem(path, node, "expected a list of groups")
            val ids = groupIds.getOrPut(kind) { mutableSetOf() }
            list.items.forEachIndexed { position, item ->
                val map = asMap(path, item) ?: return@forEachIndexed
                if (map.keys.any { it.content == "general" || it.content == "specific" }) {
                    problem(path, item, "places are listed in places/areas.yaml (with the groups they belong to)")
                }
                checkKeys(path, map, listOf("id", "name", "general", "specific"))
                val id = scalar(path, map.value("id"))
                val name = scalar(path, map.value("name"))
                if (id == null || name == null) {
                    problem(path, item, "a group needs 'id' and 'name'")
                    return@forEachIndexed
                }
                if (!ids.add(id)) problem(path, item, "id '$id' appears twice")
                insert("PlaceGroup", listOf("kind" to kind, "id" to id, "name" to name, "position" to position.toLong()))
            }
        }

        fun compileAreas(node: YamlNode) {
            val path = "places/areas.yaml"
            val list = untag(node) as? YamlList ?: return problem(path, node, "expected a list of areas")
            // key → (group kind, scope)
            val memberships = listOf(
                "dioceses" to ("diocese" to "general"),
                "local-in" to ("diocese" to "specific"),
                "congregations" to ("congregation" to "general"),
            )
            val positions = mutableMapOf<Triple<String, String, String>, Long>()
            for (item in list.items) {
                val map = asMap(path, item) ?: continue
                checkKeys(path, map, listOf("id", "name") + memberships.map { it.first })
                val id = scalar(path, map.value("id"))
                val name = scalar(path, map.value("name"))
                if (id == null || name == null) {
                    problem(path, item, "an area needs 'id' and 'name'")
                    continue
                }
                if (id in areaNames) problem(path, item, "area id '$id' appears twice")
                areaNames[id] = name
                var groups = 0
                for ((key, kindScope) in memberships) {
                    val (kind, scope) = kindScope
                    val file = if (kind == "diocese") "places/dioceses.yaml" else "places/congregations.yaml"
                    for (groupId in stringList(path, map.value(key)).distinct()) {
                        groups++
                        if (groupId !in groupIds[kind].orEmpty()) {
                            problem(path, map.value(key), "area '$id': no group '$groupId' in $file")
                            continue
                        }
                        val position = positions[Triple(kind, groupId, scope)] ?: 0L
                        positions[Triple(kind, groupId, scope)] = position + 1
                        insert("PlaceTag", listOf("kind" to kind, "group_id" to groupId, "scope" to scope,
                            "position" to position, "tag" to name))
                    }
                }
                if (groups == 0) {
                    problem(path, item, "area '$id' has no dioceses, local-in or congregations: nobody would see its celebrations")
                }
            }
        }

        /** Area ids of a `place` value → their names joined with `|` (empty items stay empty). */
        fun placeNames(path: String, node: YamlNode?, lineOffset: Int = 0): String? {
            val n = node?.let { untag(it) } ?: return null
            if (n is YamlNull) return null
            val items = if (n is YamlList) n.items else listOf(n)
            return items.joinToString("|") { item ->
                val id = scalar(path, item) ?: ""
                if (id.isEmpty()) "" else areaNames[id] ?: run {
                    problems += ContentProblem(path, item.location.line + lineOffset,
                        "unknown place '$id' (not an area id in places/areas.yaml)")
                    id
                }
            }
        }

        fun document(path: String): SourceDocument? = try {
            currentPath = path
            SourceDocument.parse(path, files.getValue(path))
        } catch (e: ContentCompilationException) {
            problems += e.problems
            null
        }

        fun compileSources(node: YamlNode) {
            val path = "sources.yaml"
            val list = untag(node) as? YamlList ?: return problem(path, node, "expected a list of sources")
            val ids = mutableSetOf<String>()
            for (item in list.items) {
                val map = asMap(path, item) ?: continue
                checkKeys(path, map, listOf("id", "title", "author", "license", "url", "notes"))
                val id = scalar(path, map.value("id"))
                when {
                    id.isNullOrBlank() -> problem(path, item, "source without 'id'")
                    !ids.add(id) -> problem(path, item, "source id '$id' appears twice")
                }
                for (required in listOf("title", "license")) {
                    if (scalar(path, map.value(required)).isNullOrBlank()) problem(path, item, "source '${id ?: "?"}' has no '$required'")
                }
            }
            sourceIds = ids
        }

        /** The `source` of a text file: known ids from sources.yaml, required when the manifest says so. */
        fun checkSource(doc: SourceDocument, meta: Map<YamlScalar, YamlNode>) {
            val node = meta.value("source")
            val lineOffset = doc.frontMatterLine - 1
            val line = node?.location?.line?.plus(lineOffset)
            val ids = when (val n = node?.let { untag(it) }) {
                null, is YamlNull -> emptyList()
                is YamlList -> stringList(doc.path, n)
                else -> listOfNotNull(scalar(doc.path, n))
            }
            if (ids.isEmpty()) {
                if (requireSources) problems += ContentProblem(doc.path, null, "missing 'source' (required by $REQUIRE_SOURCES)")
                return
            }
            val known = sourceIds ?: return run { problems += ContentProblem(doc.path, line, "'source' given but the package has no sources.yaml") }
            ids.filter { it !in known }.forEach { problems += ContentProblem(doc.path, line, "unknown source '$it' (not an id in sources.yaml)") }
        }

        fun frontMatter(doc: SourceDocument): Map<YamlScalar, YamlNode> =
            parseYaml(doc.path, doc.frontMatter, doc.frontMatterLine - 1)?.let { asMap(doc.path, it) } ?: emptyMap()

        fun singleBody(doc: SourceDocument): String? {
            if (doc.sections.isNotEmpty()) {
                problems += ContentProblem(doc.path, doc.sections.first().line, "headings are not allowed in this file")
            }
            return doc.preamble?.body ?: run { problems += ContentProblem(doc.path, null, "the text is missing"); null }
        }

        fun compileFixedText(path: String) {
            val doc = document(path) ?: return
            val meta = frontMatter(doc)
            checkKeys(path, meta, listOf("key", "title", "source"), doc.frontMatterLine - 1)
            checkSource(doc, meta)
            val key = scalar(path, meta.value("key")) ?: return run { problems += ContentProblem(path, null, "missing 'key'") }
            val body = singleBody(doc) ?: return
            insert("FixedText", listOf("key" to key, "title" to scalar(path, meta.value("title")),
                "text" to Markup.decodeField(body, FieldMode.INLINE)))
        }

        fun compileFixedPsalm(path: String) {
            val doc = document(path) ?: return
            val meta = frontMatter(doc)
            val keys = listOf("role", "position", "name", "summary", "verset", "verset-address")
            checkKeys(path, meta, keys + "source", doc.frontMatterLine - 1)
            checkSource(doc, meta)
            val values = keys.associateWith { scalar(path, meta.value(it)) }
            val missing = values.filterValues { it == null }.keys
            if (missing.isNotEmpty()) return run { problems += ContentProblem(path, null, "missing ${missing.joinToString(", ")}") }
            val position = values["position"]!!.toLongOrNull()
                ?: return run { problems += ContentProblem(path, null, "'position' must be a number") }
            val body = singleBody(doc) ?: return
            val role = values["role"]!!
            val text = Markup.decodeField(body, if (role == "invitatory") FieldMode.INLINE else FieldMode.VERSE)
            psalmsByName[values["name"]!!] = text
            insert("FixedPsalm", listOf("role" to role, "position" to position, "name" to values["name"],
                "summary" to values["summary"], "verset" to values["verset"],
                "verset_address" to values["verset-address"], "text" to text))
        }

        // --- offices --------------------------------------------------------------------------------

        fun columns(table: String): List<String> = columnsCache.getOrPut(table) {
            driver.executeQuery(null, "PRAGMA table_info(\"$table\")", { cursor ->
                val names = mutableListOf<String>()
                while (cursor.next().value) names += cursor.getString(1)!!
                QueryResult.Value(names)
            }, 0).value
        }

        inner class OfficeFile(
            val doc: SourceDocument,
            val keyValues: List<Pair<String, String?>>,
            val order: Long?,
            val commons: List<String> = emptyList(),
            val nameForms: List<Pair<String, String>> = emptyList(),
            val saints: List<String> = emptyList(),
        )

        /** The front matter value of [key] as a number; reports anything else. */
        fun number(doc: SourceDocument, meta: Map<YamlScalar, YamlNode>, key: String): Long? {
            val text = scalar(doc.path, meta.value(key)) ?: return null
            return text.toLongOrNull() ?: run {
                problems += ContentProblem(doc.path, lineOf(doc, meta.value(key)), "'$key' must be a number")
                null
            }
        }

        fun lineOf(doc: SourceDocument, node: YamlNode?): Int? = node?.location?.line?.plus(doc.frontMatterLine - 1)

        fun prepareOffices(path: String, kind: OfficeKind): OfficeFile? {
            val doc = document(path) ?: return null
            val meta = frontMatter(doc)
            val allowed = kind.keys.map { it.first } + (if (kind.ordered) listOf("order", "commons", "name-forms", "saint") else emptyList()) + "source"
            checkKeys(path, meta, allowed, doc.frontMatterLine - 1)
            checkSource(doc, meta)
            val order = if (kind.ordered) number(doc, meta, "order") else null
            val keyValues = kind.keys.map { (k, column) ->
                column to if (k == "place") placeNames(path, meta.value(k), doc.frontMatterLine - 1) else scalar(path, meta.value(k))
            }
            if (!kind.ordered) return OfficeFile(doc, keyValues, order)
            return OfficeFile(doc, keyValues, order, commonsOf(doc, meta), nameFormsOf(doc, meta), saintsOf(doc, meta))
        }

        fun saintsOf(doc: SourceDocument, meta: Map<YamlScalar, YamlNode>): List<String> {
            val node = meta.value("saint") ?: return emptyList()
            return stringList(doc.path, node).distinct().onEach { checkSaintKind(doc.path, lineOf(doc, node), it) }
        }

        fun checkSaintKind(path: String, line: Int?, kind: String) {
            if (kind !in saintKinds) problems += ContentProblem(path, line, "unknown kind of saint '$kind' (labels.yaml has no '$SAINT_LABEL_PREFIX$kind')")
        }

        fun commonsOf(doc: SourceDocument, meta: Map<YamlScalar, YamlNode>): List<String> {
            val node = meta.value("commons") ?: return emptyList()
            val ids = stringList(doc.path, node)
            ids.filter { it !in commonIds }.forEach {
                problems += ContentProblem(doc.path, lineOf(doc, node), "unknown Common '$it' (no file in $COMMONS_DIRECTORY/ has this id)")
            }
            if (ids.toSet().size != ids.size) problems += ContentProblem(doc.path, lineOf(doc, node), "a Common is listed twice")
            return ids.distinct()
        }

        fun nameFormsOf(doc: SourceDocument, meta: Map<YamlScalar, YamlNode>): List<Pair<String, String>> {
            val map = meta.value("name-forms")?.let { asMap(doc.path, it) } ?: return emptyList()
            checkKeys(doc.path, map, nameForms, doc.frontMatterLine - 1)
            return map.mapNotNull { (key, value) ->
                val text = scalar(doc.path, value)
                if (text.isNullOrBlank()) {
                    problems += ContentProblem(doc.path, lineOf(doc, value), "name form '${key.content}' has no text")
                    null
                } else key.content to text
            }
        }

        fun compileCommons(paths: List<String>) {
            class CommonFile(val doc: SourceDocument, val meta: Map<YamlScalar, YamlNode>, val id: String, val season: String)

            val files = paths.mapNotNull { path ->
                val doc = document(path) ?: return@mapNotNull null
                val meta = frontMatter(doc)
                checkKeys(path, meta, listOf("common", "name", "season", "order", "source"), doc.frontMatterLine - 1)
                checkSource(doc, meta)
                val id = scalar(path, meta.value("common"))
                val season = scalar(path, meta.value("season")).orEmpty()
                if (season.isNotEmpty() && season != COMMON_SEASON_EASTER) {
                    problems += ContentProblem(path, lineOf(doc, meta.value("season")), "unknown season '$season' (allowed: $COMMON_SEASON_EASTER)")
                }
                if (id.isNullOrBlank()) {
                    problems += ContentProblem(path, null, "missing 'common' (the id of the Common)")
                    null
                } else CommonFile(doc, meta, id, season)
            }
            val seasonFiles = mutableMapOf<Pair<String, String>, String>()
            for ((position, file) in files.filter { it.season.isEmpty() }
                .sortedWith(compareBy({ number(it.doc, it.meta, "order") ?: Long.MAX_VALUE }, { it.doc.path })).withIndex()) {
                currentPath = file.doc.path
                val name = scalar(file.doc.path, file.meta.value("name"))
                if (name.isNullOrBlank()) problems += ContentProblem(file.doc.path, null, "missing 'name'")
                if (!commonIds.add(file.id)) {
                    problems += ContentProblem(file.doc.path, null, "the Common '${file.id}' is also defined in another file")
                    continue
                }
                insert("Common", listOf("id" to file.id, "name" to name.orEmpty(), "position" to position.toLong()))
            }
            for (file in files) {
                currentPath = file.doc.path
                val other = seasonFiles.put(file.id to file.season, file.doc.path)
                if (other != null && file.season.isNotEmpty()) {
                    problems += ContentProblem(file.doc.path, null, "the same Common and season are also in $other")
                    continue
                }
                if (file.id !in commonIds) {
                    problems += ContentProblem(file.doc.path, null, "no file defines the Common '${file.id}' for the whole year (without 'season')")
                    continue
                }
                compileCommonTexts(file.doc, file.id, file.season)
            }
        }

        fun compileCommonTexts(doc: SourceDocument, id: String, season: String) {
            val path = doc.path
            doc.preamble?.let { problems += ContentProblem(path, it.line, "text before the first '# <hour>' heading") }
            var hour: Pair<String, String>? = null
            val seen = mutableSetOf<Pair<String, String>>()
            for (section in doc.sections) {
                if (section.level == 1) {
                    hour = hours.firstOrNull { it.first == section.title }
                    if (hour == null) problems += unknownHour(path, section)
                    if (section.body.isNotEmpty()) problems += ContentProblem(path, section.line, "text directly under an hour heading")
                    continue
                }
                val (hourId, table) = hour ?: continue
                val column = section.title.replace(".", "__")
                val feasts = officeKinds.first { it.tableSuffix == "Feasts" }
                if (column !in columns("${table}_Feasts") || feasts.keys.any { it.second == column }) {
                    problems += ContentProblem(path, section.line, "unknown field '${section.title}' in $hourId")
                    continue
                }
                if (!seen.add(hourId to column)) {
                    problems += ContentProblem(path, section.line, "field '${section.title}' appears twice")
                    continue
                }
                val (body, versions) = versionsOf(section.body)
                if (versions.isNotEmpty() && CommonTexts.elementsOf(hourId).none { it.fields.first() == column }) {
                    problems += ContentProblem(path, section.line, "'$VERSION_FOR' belongs to the main field of a part, not to '${section.title}' of $hourId")
                }
                val text = fieldValue(path, section.copy(body = body), column) ?: continue
                for ((number, kinds) in versions) {
                    if (kinds.isEmpty()) problems += ContentProblem(path, section.line, "'$VERSION_FOR' names no kind of saint")
                    if (text.split("|").getOrNull(number - 1).isNullOrBlank()) problems += ContentProblem(path, section.line, "'$VERSION_FOR' stands before no text")
                    for (kind in kinds) {
                        checkSaintKind(path, section.line, kind)
                        insert("CommonVersion", listOf("common_id" to id, "season" to season, "hour" to hourId, "field" to column,
                            "number" to number.toLong(), "saint" to kind))
                    }
                }
                if (text.isBlank() && season.isEmpty()) {
                    problems += ContentProblem(path, section.line, "field '${section.title}' has no text")
                }
                for (match in namePlaceholder.findAll(text)) {
                    val form = match.groups[1]?.value ?: continue
                    if (form !in cases) {
                        problems += ContentProblem(path, section.line, "unknown name form '$form' (allowed: ${cases.joinToString(", ")})")
                    }
                }
                commonVariants[listOf(id, season, hourId, column)] = text.split("|")
                insert("CommonText", listOf("common_id" to id, "season" to season, "hour" to hourId, "field" to column, "text" to text))
            }
        }

        /** [body] without its `@for` lines, and the kinds they name: number of the version → kinds. */
        fun versionsOf(body: String): Pair<String, Map<Int, List<String>>> {
            if (body.startsWith("```")) return body to emptyMap()
            val versions = mutableMapOf<Int, List<String>>()
            val texts = body.split("\n|\n").mapIndexed { i, text ->
                val first = text.substringBefore('\n')
                if (!isVersionFor(first)) return@mapIndexed text
                versions[i + 1] = first.removePrefix(VERSION_FOR).split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                text.substringAfter('\n', "")
            }
            return texts.joinToString("\n|\n") to versions
        }

        fun isVersionFor(line: String) = line.trimEnd() == VERSION_FOR || line.startsWith("$VERSION_FOR ")

        fun unknownHour(path: String, section: SourceDocument.Section) = ContentProblem(path, section.line,
            "unknown hour '${section.title}' (allowed: ${hours.joinToString(", ") { it.first }})")

        fun compileOffices(file: OfficeFile, kind: OfficeKind) {
            val doc = file.doc
            val path = doc.path
            currentPath = path
            val keyValues = file.keyValues
            doc.preamble?.let { problems += ContentProblem(path, it.line, "text before the first '# <hour>' heading") }
            file.commons.forEachIndexed { position, id ->
                insert("FeastCommon", keyValues + listOf("position" to position.toLong(), "common_id" to id))
            }
            file.saints.forEach { insert("FeastSaint", keyValues + listOf("saint" to it)) }
            file.nameForms.forEach { (form, text) -> insert("FeastNameForm", keyValues + listOf("form" to form, "text" to text)) }

            var table: String? = null
            var row = mutableMapOf<String, String?>()
            fun flush() {
                val t = table ?: return
                val identity = t to keyValues.map { it.second }
                seenKeys[identity]?.let { other ->
                    problems += ContentProblem(path, null, "$t: the same celebration is also defined in $other")
                    return
                }
                seenKeys[identity] = path
                insert(t, keyValues + row.toList())
                if (kind.ordered) feastRows += FeastRow(path, t, keyValues.toMap(), row.toMap())
            }
            for (section in doc.sections) {
                if (section.level == 1) {
                    flush()
                    val prefix = hours.firstOrNull { it.first == section.title }?.second
                    if (prefix == null) {
                        problems += unknownHour(path, section)
                        table = null
                        continue
                    }
                    table = "${prefix}_${kind.tableSuffix}"
                    row = mutableMapOf()
                    if (section.body.isNotEmpty()) problems += ContentProblem(path, section.line, "text directly under an hour heading")
                    continue
                }
                val t = table ?: run {
                    problems += ContentProblem(path, section.line, "a '## field' section must follow a '# <hour>' heading")
                    null
                } ?: continue
                val column = section.title.replace(".", "__")
                if (column !in columns(t) || kind.keys.any { it.second == column }) {
                    problems += ContentProblem(path, section.line, "unknown field '${section.title}' in ${t}")
                    continue
                }
                if (column in row) {
                    problems += ContentProblem(path, section.line, "field '${section.title}' appears twice")
                    continue
                }
                row[column] = if (kind.ordered && hasReference(section.body)) {
                    referencedText(file, section, t, column)
                } else fieldValue(path, section, column)
            }
            flush()
        }

        /** Whether a line outside an exact (fenced) block starts a reference to a Common. */
        fun hasReference(body: String) =
            !body.startsWith("```") && body.lineSequence().any { it.trimEnd() == "@common" || it.startsWith(CommonReference.PREFIX) }

        /** A text with references to the Commons: they are checked and stored as references, one in place of each variant. */
        fun referencedText(file: OfficeFile, section: SourceDocument.Section, table: String, column: String): String? {
            fun fail(message: String) { problems += ContentProblem(file.doc.path, section.line, message) }
            val hour = hours.first { table.startsWith(it.second + "_") }.first
            if ((schemaVersion ?: 0) < COMMON_REFERENCES_SCHEMA_VERSION) {
                fail("references to the Commons need '${PackInfoKeys.SCHEMA_VERSION}: $COMMON_REFERENCES_SCHEMA_VERSION' in manifest.yaml")
            }
            if (CommonTexts.elementsOf(hour).none { column in it.fields }) {
                fail("field '${section.title}' of $hour cannot be taken from the Commons")
                return null
            }
            return section.body.split("\n|\n").joinToString("|") { part ->
                if (!hasReference(part)) return@joinToString Markup.decodeField(part, Markup.modeOf(column))
                val reference = CommonReference.parse(part)
                if (reference == null) {
                    fail("a reference to a Common is written '@common <id> <number>', alone in its variant")
                    return@joinToString ""
                }
                val (id, number) = reference
                fun has(season: String) = commonVariants[listOf(id, season, hour, column)]?.getOrNull(number - 1).isNullOrBlank().not()
                when {
                    id !in commonIds -> fail("unknown Common '$id' (no file in $COMMONS_DIRECTORY/ has this id)")
                    id !in file.commons -> fail("the Common '$id' is not in the 'commons' of this celebration")
                    !has("") -> fail("the Common '$id' has no text number $number in $hour, field '${section.title}'")
                    mayFallInEastertide(file) && !hasInEastertide(reference, hour, column) && !isPartOfWeekday(file, section, hour, column) ->
                        fail("the Common '$id' has no text number $number for Eastertide in $hour, field '${section.title}': " +
                            "this celebration may fall in Eastertide and needs its own text")
                }
                reference.toString()
            }
        }

        fun hasInEastertide(reference: CommonReference, hour: String, column: String): Boolean {
            val (id, number) = reference
            if (commonVariants.keys.none { it[0] == id && it[1] == COMMON_SEASON_EASTER }) return false
            val texts = commonVariants[listOf(id, COMMON_SEASON_EASTER, hour, column)] ?: commonVariants[listOf(id, "", hour, column)]
            return !texts?.getOrNull(number - 1).isNullOrBlank()
        }

        /**
         * Whether the part of the hour with the field [column] comes from the weekday in Eastertide: in a memorial whose main
         * field of that part consists of references without a text for Eastertide. A responsory alone would answer another reading.
         */
        fun isPartOfWeekday(file: OfficeFile, section: SourceDocument.Section, hour: String, column: String): Boolean {
            val ranks = file.keyValues.toMap()["feast_type"].orEmpty().split("|")
            if (ranks.any { it !in RankKeys.memorials }) return false
            val main = CommonTexts.elementsOf(hour).first { column in it.fields }.fields.first()
            val sections = file.doc.sections
            val start = sections.subList(0, sections.indexOf(section)).indexOfLast { it.level == 1 }
            val body = sections.drop(start + 1).takeWhile { it.level != 1 }.firstOrNull { it.title == main }?.body ?: return false
            return body.split("\n|\n").all { part -> CommonReference.parse(part)?.let { !hasInEastertide(it, hour, main) } ?: false }
        }

        /** Easter Sunday is at the earliest on 22 March, Pentecost at the latest on 13 June. */
        fun mayFallInEastertide(file: OfficeFile): Boolean {
            val keys = file.keyValues.toMap()
            val key = keys["date"] to keys["feast_name"]
            if (key in easterOffsets) return easterOffsets[key]?.let { it in 0..49 } ?: true
            return keys["date"].orEmpty() in "03-22".."06-13"
        }

        fun fieldValue(path: String, section: SourceDocument.Section, column: String): String? {
            val body = section.body
            if (hasReference(body)) {
                problems += ContentProblem(path, section.line, "only a celebration (sanctorale/) may refer to the Commons")
                return null
            }
            if (!body.startsWith("```") && body.lineSequence().any(::isVersionFor)) {
                problems += ContentProblem(path, section.line, "'$VERSION_FOR' may only be the first line of a version of a text in $COMMONS_DIRECTORY/")
                return null
            }
            if (body.startsWith(PSALM_REFERENCE) && '\n' !in body) {
                val name = body.removePrefix(PSALM_REFERENCE).trim()
                return psalmsByName[name] ?: run {
                    problems += ContentProblem(path, section.line, "no psalm named '$name' in ordinary/psalms")
                    null
                }
            }
            return Markup.decodeField(body, Markup.modeOf(column))
        }

        // --- consistency ----------------------------------------------------------------------------

        fun checkDuplicateCelebrations() {
            fun places(row: FeastRow) = row.keys["feast_place"].orEmpty().split("|").filter { it.isNotEmpty() }.toSet()
            val identity = listOf("feast_name", "feast_name_suffix", "feast_type")
            val duplicates = mutableMapOf<Pair<String, String>, MutableList<String>>()
            for (rows in feastRows.groupBy { it.table to it.keys["date"] }.values) {
                for (i in rows.indices) for (j in i + 1 until rows.size) {
                    val a = rows[i]
                    val b = rows[j]
                    if (a.content.values.all { it.isNullOrBlank() } || a.content != b.content) continue
                    if (identity.any { a.keys[it] != b.keys[it] } || a.keys["feast_name"].isNullOrBlank()) continue
                    val pa = places(a)
                    val pb = places(b)
                    if (pa != pb && pa.intersect(pb).isEmpty()) continue
                    val (first, second) = listOf(a.path, b.path).sorted()
                    duplicates.getOrPut(first to second) { mutableListOf() } += a.table
                }
            }
            for ((pair, tables) in duplicates.entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))) {
                val (first, second) = pair
                val hourNames = tables.map { table -> hours.first { table.startsWith(it.second + "_") }.first }
                problems += ContentProblem(second, null,
                    "duplicate of $first: same celebration, places and texts (${hourNames.joinToString(", ")})")
            }
        }

        // --- writing --------------------------------------------------------------------------------

        var currentPath = ""

        fun insert(table: String, values: List<Pair<String, Any?>>) {
            try {
                insertRow(table, values)
            } catch (e: Exception) {
                val key = values.take(2).joinToString(", ") { "${it.first}=${it.second}" }
                problems += ContentProblem(currentPath, null, "cannot store $table ($key): ${e.message}")
            }
        }

        fun insertRow(table: String, values: List<Pair<String, Any?>>) {
            val sql = "INSERT INTO \"$table\" (${values.joinToString(", ") { "\"${it.first}\"" }}) " +
                "VALUES (${values.joinToString(", ") { "?" }})"
            driver.execute(null, sql, values.size) {
                values.forEachIndexed { i, (_, v) ->
                    when (v) {
                        null -> bindString(i, null)
                        is Long -> bindLong(i, v)
                        else -> bindString(i, v.toString())
                    }
                }
            }
        }
    }
}
