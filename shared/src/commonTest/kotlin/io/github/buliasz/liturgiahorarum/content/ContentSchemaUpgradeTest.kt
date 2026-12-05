// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.db.upgradeContentSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
        driver.close()
    }
}
