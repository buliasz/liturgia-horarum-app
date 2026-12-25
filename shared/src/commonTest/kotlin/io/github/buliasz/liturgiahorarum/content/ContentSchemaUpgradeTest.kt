// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.db.upgradeContentSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContentSchemaUpgradeTest {
    @Test
    fun testPackagesOfTheOlderSchemaReadLikeNewOnes() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE Terce_Psalter (psalms_week TEXT, weekday TEXT, reading_address TEXT, reading TEXT, verset TEXT, prayer TEXT)", 0)
        driver.execute(null, "INSERT INTO Terce_Psalter VALUES ('1', '1', 'Rom 13:8', 'Owe no one anything.', 'V.', 'Prayer')", 0)

        upgradeContentSchema(driver)
        upgradeContentSchema(driver) // already upgraded: nothing to add

        val row = AppDatabase(driver).appDatabaseQueries.getTercePsalter("1", "1").executeAsOne()
        assertEquals("Owe no one anything.", row.reading)
        assertEquals("Prayer", row.prayer)
        assertNull(row.psalm_1__psalm_name)
        assertNull(row.psalm_3__closing_antiphon)
        assertNull(row.hymn)
        // A package without Commons offers none.
        assertEquals(emptyList(), AppDatabase(driver).appDatabaseQueries.getCommons().executeAsList())
        assertEquals(emptyList(), AppDatabase(driver).appDatabaseQueries.getFeastCommons("01-01", "Name").executeAsList())
        assertEquals(emptyList(), AppDatabase(driver).appDatabaseQueries.getCommonVersions("pastors").executeAsList())
        assertEquals(emptyList(), AppDatabase(driver).appDatabaseQueries.getFeastSaints("01-01", "Name").executeAsList())
        driver.close()
    }

    @Test
    fun testAddedTablesAreThoseOfTheSchema() {
        fun columns(driver: JdbcSqliteDriver, table: String): List<String> = driver.executeQuery(null, "PRAGMA table_info($table)", { cursor ->
            val rows = mutableListOf<String>()
            while (cursor.next().value) rows += (1..5).joinToString(" ") { cursor.getString(it) ?: "-" }
            QueryResult.Value(rows)
        }, 0).value

        val upgraded = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { upgradeContentSchema(it) }
        val created = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) }
        for (table in listOf("Common", "CommonText", "CommonVersion", "FeastCommon", "FeastNameForm", "FeastSaint")) {
            assertTrue(columns(created, table).isNotEmpty())
            assertEquals(columns(created, table), columns(upgraded, table), table)
        }
        upgraded.close()
        created.close()
    }
}
