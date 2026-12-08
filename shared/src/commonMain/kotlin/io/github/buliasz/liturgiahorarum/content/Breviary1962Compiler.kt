// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import app.cash.sqldelight.db.SqlDriver
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlScalar
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.shared.PackInfoKeys
import io.github.buliasz.liturgiahorarum.shared.PackageEngine

/**
 * Compiles a Breviarium Romanum 1962 package (engine `rubrics-1962`) into the content database.
 *
 * Package layout (as in the repository breviarium-romanum-1962):
 * ```
 * manifest.yaml                    package information (PackInfo); package.languages is a list
 * sources.yaml                     where the texts come from (id, title, author, license, url, notes)
 * files.yaml                       which directories were copied from Divinum Officium, and their sources
 * divinum-officium/horas/<Language>/<dir>/<file>.txt   data files of one language  → DoSection
 * divinum-officium/horas/Ordinarium/<hour>.txt         order of the hours           → DoSection (lang "")
 * divinum-officium/Tabulae/<dir>/<file>.txt            calendars, transfer tables   → DoTable
 * ```
 * A data file is split into its `[name] (condition)` sections (text before the first one is the section
 * `__preamble`); the conditions and the bodies are kept as written, since they depend on the day and the
 * hour. Paths are stored relative to the language directory and without `.txt`, as Divinum Officium names
 * them in its `@file:section` inclusions.
 *
 * Checks: every file is covered by files.yaml, whose sources are listed in sources.yaml. Inclusions are not
 * checked here: many of them belong to other rubrics (monastic, Cistercian, Dominican) or to the Mass and are
 * never resolved for 1960; the comparison with the output of Divinum Officium checks the result.
 */
object Breviary1962Compiler {
    const val ROOT = "divinum-officium/"
    private const val HORAS = "${ROOT}horas/"
    private const val TABULAE = "${ROOT}Tabulae/"
    const val PREAMBLE = "__preamble"
    const val NEUTRAL_LANGUAGE = ""
    const val LATIN = "Latin"

    /** The files of a package that this compiler reads, besides Markdown and YAML. */
    fun isDataFile(path: String): Boolean = path.startsWith(ROOT)

    private val sectionHeader = Regex("""^\s*\[([\p{L}\p{N}_ #,:-]+)\]\s*(?:\((.*)\))?""")

    class Section(val name: String, val condition: String?, val body: String, val line: Int)

    /** Splits a data file into its sections. */
    fun parseSections(text: String): List<Section> {
        val sections = mutableListOf<Section>()
        var name = PREAMBLE
        var condition: String? = null
        var start = 1
        val body = StringBuilder()
        fun flush() {
            if (name != PREAMBLE || body.isNotBlank()) sections += Section(name, condition, body.toString(), start)
            body.clear()
        }
        // as Divinum Officium reads a file: trailing empty lines are dropped, every line ends with a newline
        text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n').dropLastWhile { it.isEmpty() }.forEachIndexed { i, line ->
            val header = if (line.startsWith("[")) sectionHeader.find(line) else null
            if (header != null) {
                flush()
                name = header.groupValues[1]
                condition = header.groups[2]?.value?.trim()?.ifEmpty { null }
                start = i + 1
            } else {
                body.append(line).append('\n')
            }
        }
        flush()
        return sections
    }

    /**
     * Creates the schema in the empty database behind [driver] and fills it from [files] (relative path → text).
     * @throws ContentCompilationException listing every problem found.
     */
    fun compile(files: Map<String, String>, driver: SqlDriver) {
        AppDatabase.Schema.create(driver)
        val compilation = Compilation(files, driver)
        AppDatabase(driver).transaction { compilation.run() }
        if (compilation.problems.isNotEmpty()) throw ContentCompilationException(compilation.problems)
    }

    private class Compilation(val files: Map<String, String>, val driver: SqlDriver) {
        val problems = mutableListOf<ContentProblem>()
        /** (language, path) → section names. */
        val sectionNames = mutableMapOf<Pair<String, String>, MutableSet<String>>()

        fun problem(path: String, line: Int?, message: String) {
            problems += ContentProblem(path, line, message)
        }

        fun yaml(path: String): YamlNode? {
            val text = files[path] ?: return null.also { problem(path, null, "missing file") }
            return try {
                Yaml.default.parseToYamlNode(text)
            } catch (e: Exception) {
                problem(path, null, "invalid YAML: ${e.message}")
                null
            }
        }

        fun YamlMap.node(key: String): YamlNode? = entries.entries.firstOrNull { it.key.content == key }?.value

        fun YamlMap.text(key: String): String? = (node(key) as? YamlScalar)?.content

        fun run() {
            compileManifest()
            val sourceIds = compileSources()
            val copied = compileFiles(sourceIds)
            for ((path, text) in files.entries.sortedBy { it.key }.map { it.key to it.value }) {
                if (!isDataFile(path) || path.endsWith("/UPSTREAM")) continue
                if (copied.none { path.startsWith(it) }) problem(path, null, "not covered by files.yaml")
                when {
                    path.startsWith(TABULAE) -> insert("DoTable", listOf("path" to stem(path.removePrefix(TABULAE)), "body" to text), path)
                    path.startsWith(HORAS) -> compileDataFile(path, text)
                    else -> problem(path, null, "unexpected file (expected horas/ or Tabulae/)")
                }
            }
            if (sectionNames.isEmpty()) problem(ROOT, null, "the package has no data files")
        }

        fun compileManifest() {
            val manifest = yaml("manifest.yaml") as? YamlMap ?: return
            for ((key, value) in manifest.entries) {
                val text = when (value) {
                    is YamlScalar -> value.content
                    is YamlList -> value.items.joinToString(",") { (it as? YamlScalar)?.content.orEmpty() }
                    else -> null.also { problem("manifest.yaml", key.location.line, "'${key.content}': expected a value or a list") }
                }
                insert("PackInfo", listOf("key" to key.content, "value" to text))
            }
            if (manifest.text(PackInfoKeys.ENGINE) != PackageEngine.RUBRICS_1962) {
                problem("manifest.yaml", null, "'${PackInfoKeys.ENGINE}' must be '${PackageEngine.RUBRICS_1962}'")
            }
        }

        fun compileSources(): Set<String> {
            val list = yaml("sources.yaml") as? YamlList ?: return emptySet()
            val ids = mutableSetOf<String>()
            for (item in list.items) {
                val map = item as? YamlMap ?: continue.also { problem("sources.yaml", item.location.line, "expected a source") }
                val id = map.text("id")
                if (id.isNullOrBlank() || !ids.add(id)) problem("sources.yaml", item.location.line, "missing or repeated 'id'")
                for (required in listOf("title", "license")) {
                    if (map.text(required).isNullOrBlank()) problem("sources.yaml", item.location.line, "source '${id ?: "?"}' has no '$required'")
                }
            }
            return ids
        }

        /** @return the copied directories (package paths ending with `/`) */
        fun compileFiles(sourceIds: Set<String>): List<String> {
            val list = yaml("files.yaml") as? YamlList ?: return emptyList()
            return list.items.mapNotNull { item ->
                val map = item as? YamlMap ?: return@mapNotNull null.also { problem("files.yaml", item.location.line, "expected an entry") }
                val sources = (map.node("sources") as? YamlList)?.items?.mapNotNull { (it as? YamlScalar)?.content }.orEmpty()
                if (sources.isEmpty()) problem("files.yaml", item.location.line, "entry without 'sources'")
                sources.filter { it !in sourceIds }.forEach { problem("files.yaml", item.location.line, "unknown source '$it'") }
                map.text("to")?.trim('/')?.let { "$ROOT$it/" } ?: null.also { problem("files.yaml", item.location.line, "entry without 'to'") }
            }
        }

        fun compileDataFile(path: String, text: String) {
            val rest = path.removePrefix(HORAS)
            val (lang, file) = if (rest.startsWith("Ordinarium/")) NEUTRAL_LANGUAGE to stem(rest)
            else rest.substringBefore('/') to stem(rest.substringAfter('/'))
            if (text.isBlank()) return // an empty file left upstream
            val sections = parseSections(text)
            if (sections.isEmpty()) problem(path, null, "no sections")
            val names = sectionNames.getOrPut(lang to file) { mutableSetOf() }
            sections.forEachIndexed { i, s ->
                names += s.name
                insert(
                    "DoSection",
                    listOf("lang" to lang, "path" to file, "ordinal" to i.toLong(), "name" to s.name, "condition" to s.condition, "body" to s.body),
                    path,
                )
            }
        }


        fun stem(path: String) = path.removeSuffix(".txt")

        fun insert(table: String, values: List<Pair<String, Any?>>, path: String = "manifest.yaml") {
            val sql = "INSERT INTO \"$table\" (${values.joinToString(", ") { "\"${it.first}\"" }}) VALUES (${values.joinToString(", ") { "?" }})"
            try {
                driver.execute(null, sql, values.size) {
                    values.forEachIndexed { i, (_, v) ->
                        when (v) {
                            null -> bindString(i, null)
                            is Long -> bindLong(i, v)
                            else -> bindString(i, v.toString())
                        }
                    }
                }
            } catch (e: Exception) {
                problem(path, null, "cannot store $table: ${e.message}")
            }
        }
    }
}
