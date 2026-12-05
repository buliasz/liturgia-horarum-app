// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.db

import app.cash.sqldelight.db.SqlDriver
import io.github.buliasz.liturgiahorarum.content.PackageStorage
import io.github.buliasz.liturgiahorarum.content.cleanUpPackageFiles
import io.github.buliasz.liturgiahorarum.shared.CONTENT_SCHEMA_VERSION
import io.github.buliasz.liturgiahorarum.shared.ContentSource
import io.github.buliasz.liturgiahorarum.shared.PackInfoKeys
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import okio.FileSystem
import okio.Path.Companion.toPath

expect class DriverFactory : PackageStorage {
    /** Opens the package shipped with the app, installing it first when it is missing or outdated. */
    fun openBundledPackage(): SqlDriver
}

fun createDatabase(driver: SqlDriver): AppDatabase {
    return AppDatabase(driver)
}

/**
 * Opens the content package of the source selected in settings. Falls back to the bundled package (and selects it)
 * when the selected one is missing, damaged or needs a newer app.
 */
fun openContentDatabase(factory: DriverFactory, settings: SharedSettings): AppDatabase =
    AppDatabase(openContentDriver(factory, settings))

/** Like [openContentDatabase], returning the driver so that the caller can close it when switching sources. */
fun openContentDriver(factory: DriverFactory, settings: SharedSettings): SqlDriver {
    cleanUpPackageFiles(factory, settings.sources)
    val source = ContentSource.fromId(settings.contentSourceId)
    if (source != ContentSource.Bundled) {
        val file = settings.sources.takeIf { it.contains(source) }?.get(source)?.databaseFile
        if (file != null && FileSystem.SYSTEM.exists(factory.packagesDirectory.toPath() / file)) {
            var driver: SqlDriver? = null
            try {
                driver = factory.openDatabase(file)
                upgradeContentSchema(driver)
                val database = AppDatabase(driver)
                val schema = database.appDatabaseQueries.getPackInfo(PackInfoKeys.SCHEMA_VERSION).executeAsOneOrNull()?.value_
                if ((schema == null || schema.toIntOrNull() == CONTENT_SCHEMA_VERSION) &&
                    database.appDatabaseQueries.getAllLabels().executeAsList().isNotEmpty()
                ) {
                    return driver
                }
            } catch (_: Exception) {
            }
            driver?.close()
        }
        settings.contentSourceId = ContentSource.Bundled.id
    }
    return factory.openBundledPackage().also { driver ->
        try {
            upgradeContentSchema(driver)
        } catch (_: Exception) {
        }
    }
}

/** The open database of the active content package; [close] it before opening another one (used by iOS). */
class OpenContentDatabase(factory: DriverFactory, settings: SharedSettings) {
    private val driver = openContentDriver(factory, settings)
    val database: AppDatabase = AppDatabase(driver)

    fun close() = driver.close()
}
