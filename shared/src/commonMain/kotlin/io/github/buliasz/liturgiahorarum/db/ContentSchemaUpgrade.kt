// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver

private val psalmFields = listOf(
    "opening_antiphon", "psalm_name", "summary", "verset", "verset_address", "psalm_text", "closing_antiphon",
)

/**
 * Columns added to the content schema (at the end of their tables) after packages had been compiled.
 * The daytime hours of the psalter got their psalms and then their hymn (the open texts keep them there).
 */
internal val addedContentColumns: Map<String, List<String>> =
    listOf("Terce", "Sext", "None").associate { hour ->
        "${hour}_Psalter" to (1..3).flatMap { i -> psalmFields.map { "psalm_${i}__$it" } } + "hymn"
    }

/** Tables added to the content schema after packages had been compiled (as in AppDatabase.sq). */
internal val addedContentTables: List<String> = listOf(
    "Common (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, position INTEGER NOT NULL)",
    "CommonText (common_id TEXT NOT NULL, season TEXT NOT NULL, hour TEXT NOT NULL, field TEXT NOT NULL, " +
        "text TEXT NOT NULL, PRIMARY KEY (common_id, season, hour, field))",
    "CommonVersion (common_id TEXT NOT NULL, season TEXT NOT NULL, hour TEXT NOT NULL, field TEXT NOT NULL, " +
        "number INTEGER NOT NULL, saint TEXT NOT NULL, PRIMARY KEY (common_id, season, hour, field, number, saint))",
    "FeastCommon (date TEXT, feast_place TEXT, feast_name TEXT, feast_name_suffix TEXT, feast_type TEXT, " +
        "position INTEGER NOT NULL, common_id TEXT NOT NULL)",
    "FeastNameForm (date TEXT, feast_place TEXT, feast_name TEXT, feast_name_suffix TEXT, feast_type TEXT, " +
        "form TEXT NOT NULL, text TEXT NOT NULL)",
    "FeastSaint (date TEXT, feast_place TEXT, feast_name TEXT, feast_name_suffix TEXT, feast_type TEXT, saint TEXT NOT NULL)",
)

/**
 * Adds [addedContentTables] and [addedContentColumns] missing from a package compiled with an older schema, so that its rows read
 * like new ones (the generated queries read the columns by position).
 */
fun upgradeContentSchema(driver: SqlDriver) {
    for (table in addedContentTables) driver.execute(null, "CREATE TABLE IF NOT EXISTS $table", 0)
    for ((table, columns) in addedContentColumns) {
        val existing = driver.executeQuery(null, "PRAGMA table_info(\"$table\")", { cursor ->
            val names = mutableListOf<String>()
            while (cursor.next().value) names += cursor.getString(1)!!
            QueryResult.Value(names)
        }, 0).value
        if (existing.isEmpty()) continue
        for (column in columns) {
            if (column !in existing) driver.execute(null, "ALTER TABLE \"$table\" ADD COLUMN \"$column\" TEXT", 0)
        }
    }
}
