// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.tool

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.content.Breviary1962Compiler
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.rubrics1962.Breviary1962Calendar
import io.github.buliasz.liturgiahorarum.rubrics1962.DatabaseDoData
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.fail

/**
 * Compares the calendar of the rubrics-1962 engine with Divinum Officium, day by day: the office of the day, its
 * commemorations at Lauds, the office and commemorations of Vespers and the concurrence.
 *
 * Needs a checkout of breviarium-romanum-1962 next to the app (or BREVIARY_1962_DIR) and the reference ordo made by
 * its tools/do-reference/ordo.pl in reference/ordo-*.tsv; without them the test is skipped. Known, documented
 * differences are listed in reference/ordo-differences.txt of that repository (`date<TAB>field`).
 */
class Rubrics1962ConformanceTest {
    private val repository = File(System.getenv("BREVIARY_1962_DIR") ?: "../../../breviarium-romanum-1962")
    // The build passes BREVIARY_1962_DIR (default: breviarium-romanum-1962 next to the app repository).

    @Test
    fun ordoMatchesDivinumOfficium() {
        val references = File(repository, "reference").listFiles { f -> f.name.startsWith("ordo-") && f.name.endsWith(".tsv") }
        if (!repository.isDirectory || references.isNullOrEmpty()) {
            println("Rubrics1962ConformanceTest skipped: no ${repository.absolutePath}/reference/ordo-*.tsv")
            return
        }
        val known = File(repository, "reference/ordo-differences.txt").takeIf { it.isFile }?.readLines()
            ?.filter { it.isNotBlank() && !it.startsWith("#") }?.map { it.substringBefore('#').trim() }?.toSet().orEmpty()

        val db = Files.createTempFile("breviary-1962", ".db").toFile()
        try {
            JdbcSqliteDriver("jdbc:sqlite:${db.absolutePath}").use { driver ->
                Breviary1962Compiler.compile(PackageTool.readSources(repository), driver)
                val calendar = Breviary1962Calendar(DatabaseDoData(AppDatabase(driver)))
                val differences = mutableListOf<String>()
                var days = 0
                for (reference in references.sortedBy { it.name }) {
                    for (line in reference.readLines().filter { it.isNotBlank() }) {
                        val f = line.split('\t')
                        val (y, m, d) = f[0].split('-').map { it.toInt() }
                        days++
                        val ordo = try {
                            calendar.ordo(y, m, d)
                        } catch (e: Exception) {
                            differences += "${f[0]}\terror\t$e"
                            continue
                        }
                        fun norm(s: String) = s.replace(Regex("\\s+"), " ").trim()
                        val actual = mapOf(
                            "winner" to ordo.winner,
                            "rank" to norm(ordo.rank),
                            "lauds" to ordo.laudsCommemorations.joinToString("|"),
                            "vespers" to ordo.vespersWinner,
                            "vespera" to ordo.vespera.toString(),
                            "vespers-commemorations" to ordo.vespersCommemorations.joinToString("|"),
                            "concurrence" to ordo.concurrence,
                            "headline" to ordo.headline,
                        )
                        val expected = listOf("winner", "rank", "lauds", "vespers", "vespera", "vespers-commemorations", "concurrence", "headline")
                            .mapIndexed { i, k -> k to norm(f.getOrElse(i + 1) { "" }) }.toMap()
                        for ((k, v) in expected) {
                            if (norm(actual.getValue(k)) != v && "${f[0]}\t$k" !in known) {
                                differences += "${f[0]}\t$k\texpected: $v\tactual: ${actual[k]}"
                            }
                        }
                    }
                }
                File(repository, "reference/ordo-actual-differences.txt").writeText(differences.joinToString("\n", postfix = "\n"))
                if (differences.isNotEmpty()) {
                    fail("${differences.size} differences in $days days (see reference/ordo-actual-differences.txt):\n" + differences.take(40).joinToString("\n"))
                }
                println("Rubrics1962ConformanceTest: $days days identical to Divinum Officium")
            }
        } finally {
            db.delete()
        }
    }
}
