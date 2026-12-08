// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.db

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.content.EMPTY_PACKAGE_FILE
import io.github.buliasz.liturgiahorarum.content.PackageStorage
import java.io.File
import java.util.Properties

/** Package storage in a directory, for the command-line tools. */
actual class DriverFactory(private val directory: File) : PackageStorage {

    override val packagesDirectory: String get() = directory.absolutePath

    override val temporaryDirectory: String get() = System.getProperty("java.io.tmpdir")

    override fun openDatabase(fileName: String): SqlDriver {
        directory.mkdirs()
        return JdbcSqliteDriver("jdbc:sqlite:${File(directory, fileName).absolutePath}", Properties(), AppDatabase.Schema)
    }

    /** The tools have no bundled package. */
    actual fun openBundledPackage(): SqlDriver = openDatabase(EMPTY_PACKAGE_FILE)

    actual fun installBundledFile(name: String): Boolean = false
}
