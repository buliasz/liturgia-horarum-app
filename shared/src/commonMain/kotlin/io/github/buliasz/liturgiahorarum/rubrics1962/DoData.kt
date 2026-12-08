// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.rubrics1962

import io.github.buliasz.liturgiahorarum.db.AppDatabase

/** One `[name] (condition)` section of a data file, as compiled by Breviary1962Compiler. */
class DoRawSection(val name: String, val condition: String?, val body: String)

/** The data files of a Breviarium Romanum 1962 package. Paths have no `.txt`; language "" is Ordinarium. */
interface DoData {
    /** Sections of a file in file order, or null when the language has no such file. */
    fun sections(lang: String, path: String): List<DoRawSection>?

    /** A table of Tabulae/ (path without `.txt`), or null. */
    fun table(path: String): String?
}

/** [DoData] read from the content database of an installed package, cached per file. */
class DatabaseDoData(database: AppDatabase) : DoData {
    private val queries = database.breviary1962Queries
    private val sectionCache = mutableMapOf<Pair<String, String>, List<DoRawSection>?>()
    private val tableCache = mutableMapOf<String, String?>()

    override fun sections(lang: String, path: String): List<DoRawSection>? = sectionCache.getOrPut(lang to path) {
        queries.getDoSections(lang, path).executeAsList()
            .map { DoRawSection(it.name, it.condition, it.body) }
            .ifEmpty { null }
    }

    override fun table(path: String): String? = tableCache.getOrPut(path) {
        queries.getDoTable(path).executeAsOneOrNull()
    }
}
