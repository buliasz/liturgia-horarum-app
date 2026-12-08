// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.tool

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.content.Breviary1962Compiler
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.rubrics1962.Breviary1962Calendar
import io.github.buliasz.liturgiahorarum.rubrics1962.DatabaseDoData
import io.github.buliasz.liturgiahorarum.rubrics1962.Hour1962
import io.github.buliasz.liturgiahorarum.rubrics1962.HourText
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.fail

/**
 * Compares the text of the hours of the rubrics-1962 engine with Divinum Officium, line by line.
 *
 * Needs a checkout of breviarium-romanum-1962 next to the app (or BREVIARY_1962_DIR) and the reference texts made by
 * its tools/do-reference/hours.pl in reference/hours/<year>/<date>.txt; without them the test is skipped. Known,
 * documented differences are listed in reference/hours-differences.txt of that repository (`date<TAB>hour`).
 * BREVIARY_1962_HOURS limits the hours compared (names separated by commas); BREVIARY_1962_DUMP ("yyyy-mm-dd Hour")
 * writes the text of one hour to reference/hours-actual.txt.
 */
class Rubrics1962HoursConformanceTest {
    private val repository = File(System.getenv("BREVIARY_1962_DIR") ?: "../../../breviarium-romanum-1962")

    @Test
    fun hoursMatchDivinumOfficium() {
        val root = File(repository, "reference/hours")
        val files = root.walkTopDown().filter { it.isFile && it.name.endsWith(".txt") }.sortedBy { it.name }.toList()
        if (files.isEmpty()) {
            println("Rubrics1962HoursConformanceTest skipped: no ${root.absolutePath}")
            return
        }
        val hours = (System.getenv("BREVIARY_1962_HOURS") ?: "Laudes,Vespera,Completorium").split(',').map { it.trim() }.toSet()
        val known = File(repository, "reference/hours-differences.txt").takeIf { it.isFile }?.readLines()
            ?.filter { it.isNotBlank() && !it.startsWith("#") }?.map { it.substringBefore('#').trim() }?.toSet().orEmpty()

        val db = Files.createTempFile("breviary-1962-hours", ".db").toFile()
        try {
            JdbcSqliteDriver("jdbc:sqlite:${db.absolutePath}").use { driver ->
                Breviary1962Compiler.compile(PackageTool.readSources(repository), driver)
                val calendar = Breviary1962Calendar(DatabaseDoData(AppDatabase(driver)))
                System.getenv("BREVIARY_1962_DUMP")?.let { dump ->
                    val (date, hourName) = dump.split(' ')
                    val (y, m, d) = date.split('-').map { it.toInt() }
                    val text = plainText(calendar.hour(y, m, d, Hour1962.entries.first { it.doName == hourName }))
                    File(repository, "reference/hours-actual.txt").writeText(text.joinToString("\n", postfix = "\n"))
                    return
                }
                val differences = mutableListOf<String>()
                var compared = 0
                for (file in files) {
                    for ((key, expected) in referenceHours(file)) {
                        val (date, hourName) = key.split(' ')
                        if (hourName !in hours) continue
                        val hour = Hour1962.entries.first { it.doName == hourName }
                        val (y, m, d) = date.split('-').map { it.toInt() }
                        compared++
                        val actual = try {
                            plainText(calendar.hour(y, m, d, hour))
                        } catch (e: Exception) {
                            differences += "$date\t$hourName\terror\t$e\t${e.stackTrace.take(3).joinToString(" < ")}"
                            continue
                        }
                        if (actual != expected && "$date\t$hourName" !in known) {
                            val i = (0 until maxOf(actual.size, expected.size)).first { actual.getOrNull(it) != expected.getOrNull(it) }
                            differences += "$date\t$hourName\tline ${i + 1}\texpected: ${expected.getOrNull(i)}\tactual: ${actual.getOrNull(i)}"
                        }
                    }
                }
                File(repository, "reference/hours-actual-differences.txt").writeText(differences.joinToString("\n", postfix = "\n"))
                if (differences.isNotEmpty()) {
                    fail("${differences.size} of $compared hours differ (see reference/hours-actual-differences.txt):\n" + differences.take(30).joinToString("\n"))
                }
                println("Rubrics1962HoursConformanceTest: $compared hours identical to Divinum Officium")
            }
        } finally {
            db.delete()
        }
    }

    /** The hours of a reference file: "date hour" → lines. */
    private fun referenceHours(file: File): Map<String, List<String>> {
        val out = linkedMapOf<String, MutableList<String>>()
        var current: MutableList<String>? = null
        for (line in file.readLines()) {
            if (line.startsWith("=== ")) {
                current = mutableListOf()
                out[line.removePrefix("=== ")] = current
            } else {
                current?.add(line)
            }
        }
        return out
    }

    private val entities = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "nbsp" to " ", "emsp" to " ", "ensp" to " ", "thinsp" to " ")

    /** The text of an hour as tools/do-reference/hours.pl writes it. */
    private fun plainText(hour: HourText): List<String> {
        var html = hour.parts.joinToString("") { "<TR>$it" }
        html = html.replace("<TR>", "\n---")
        html = Regex("<br\\s*/?>|<P[^>]*>|</P>", RegexOption.IGNORE_CASE).replace(html, "\n")
        html = Regex("<[^>]*>").replace(html, "")
        html = Regex("&(\\w+);").replace(html) { entities[it.groupValues[1]] ?: it.value }
        html = Regex("&#(\\d+);").replace(html) { String(Character.toChars(it.groupValues[1].toInt())) }
        return html.split("\n").map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
            .map { if (it.startsWith("---")) "--- " + it.substring(3).removePrefix(" ") else it }
    }
}
