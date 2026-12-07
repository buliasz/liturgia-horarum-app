// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.tool

import kotlinx.datetime.LocalDate
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Every hour of every day from 2026 to 2030 of the open texts is complete. Runs only when the environment
 * variable LH_OPEN_TEXTS names a checkout of the text repository (for example ../liturgia-horarum-texts).
 */
class OpenTextsCoverageTest {
    @Test
    fun openTextsCoverEveryHourOfEveryDay() {
        val dir = System.getenv("LH_OPEN_TEXTS")?.let(::File) ?: return
        val db = Files.createTempFile("coverage", ".db").toFile()
        try {
            db.delete()
            app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver("jdbc:sqlite:${db.absolutePath}").use { driver ->
                io.github.buliasz.liturgiahorarum.content.ContentCompiler.compile(PackageTool.readSources(dir), driver)
            }
            val gaps = Coverage.check(db, LocalDate(2026, 1, 1), LocalDate(2030, 12, 31))
            assertTrue(gaps.isEmpty(), Coverage.report(gaps))
        } finally {
            db.delete()
        }
    }
}
