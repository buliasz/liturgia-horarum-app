// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.db

import app.cash.sqldelight.db.SqlDriver
import io.github.buliasz.liturgiahorarum.content.PackageStorage
import io.github.buliasz.liturgiahorarum.content.InstalledSource
import io.github.buliasz.liturgiahorarum.content.cleanUpPackageFiles
import io.github.buliasz.liturgiahorarum.shared.SourceLink
import io.github.buliasz.liturgiahorarum.shared.sameVersion
import kotlinx.datetime.Clock
import io.github.buliasz.liturgiahorarum.shared.isSupportedSchema
import io.github.buliasz.liturgiahorarum.shared.ContentSource
import io.github.buliasz.liturgiahorarum.shared.PackInfoKeys
import io.github.buliasz.liturgiahorarum.shared.PackageEngine
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import okio.FileSystem
import okio.Path.Companion.toPath

expect class DriverFactory : PackageStorage {
    /** Opens the package shipped with the app, installing it first when it is missing or outdated. */
    fun openBundledPackage(): SqlDriver

    /**
     * Installs a further package shipped with the app (`<name>.db`, such as [BUNDLED_1962_NAME]) in the packages
     * directory, refreshing it when the app ships another version. False when the build does not ship it.
     */
    fun installBundledFile(name: String): Boolean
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
    try {
        adoptBundledPackage(factory, factory::openBundledPackage, settings)
    } catch (_: Exception) {
        // The bundled package stays available as itself.
    }
    try {
        if (factory.installBundledFile(BUNDLED_1962_NAME)) {
            adoptBundledPackage(factory, { factory.openDatabase("$BUNDLED_1962_NAME.db") }, settings, slot = BundledSlot.BREVIARY_1962)
        } else {
            settings.bundled1962OriginId = null
        }
    } catch (_: Exception) {
        // The app goes on without it.
    }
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
                if ((schema == null || schema.toIntOrNull()?.let { isSupportedSchema(it) } == true) && hasPackageContent(database)) {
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

/** File name of the bundled package in the packages directory (see the platform `openBundledPackage`). */
internal const val BUNDLED_PACKAGE_FILE = "lh_base_u.db"

/** Name of the second bundled package, the Breviarium Romanum 1962 (`br1962.db`, see [DriverFactory.installBundledFile]). */
const val BUNDLED_1962_NAME = "br1962"

/** The engine of a package (PackInfo `package.engine`; none: the Liturgy of the Hours). */
fun packageEngine(database: AppDatabase): String =
    database.appDatabaseQueries.getPackInfo(PackInfoKeys.ENGINE).executeAsOneOrNull()?.value_ ?: PackageEngine.LITURGY_OF_THE_HOURS

/** Whether a package holds the content its engine needs: labels, or the data files of the Breviarium Romanum 1962. */
internal fun hasPackageContent(database: AppDatabase): Boolean = when (packageEngine(database)) {
    PackageEngine.LITURGY_OF_THE_HOURS -> database.appDatabaseQueries.getAllLabels().executeAsList().isNotEmpty()
    PackageEngine.RUBRICS_1962 -> database.breviary1962Queries.countDoSections().executeAsOne() > 0
    else -> false
}

/**
 * Where a bundled package is registered: the file it is copied from, the settings that remember its origin and the
 * version last registered, and whether it becomes active when the bundled package was the active source.
 */
internal class BundledSlot(
    val file: String,
    val copyPrefix: String,
    val origin: (SharedSettings) -> String?,
    val setOrigin: (SharedSettings, String?) -> Unit,
    val adoptedVersion: (SharedSettings) -> String?,
    val setAdoptedVersion: (SharedSettings, String?) -> Unit,
    val activates: Boolean,
) {
    companion object {
        val MAIN = BundledSlot(
            BUNDLED_PACKAGE_FILE, "pkg-bundled-",
            { it.bundledOriginId }, { s, v -> s.bundledOriginId = v },
            { it.bundledAdoptedVersion }, { s, v -> s.bundledAdoptedVersion = v },
            activates = true,
        )
        val BREVIARY_1962 = BundledSlot(
            "$BUNDLED_1962_NAME.db", "pkg-bundled-1962-",
            { it.bundled1962OriginId }, { s, v -> s.bundled1962OriginId = v },
            { it.bundled1962AdoptedVersion }, { s, v -> s.bundled1962AdoptedVersion = v },
            activates = false,
        )
    }
}

/**
 * Registers the bundled package as installed from the GitHub repository it names (`package.repository`), as if
 * its version had been downloaded from there, so that the releases of the repository update the texts. Done once
 * per bundled version: the package is copied into a package file of that source when the source is not installed
 * yet or holds another version, and the source becomes active when the bundled package was.
 */
internal fun adoptBundledPackage(
    storage: PackageStorage,
    openBundled: () -> SqlDriver,
    settings: SharedSettings,
    fileSystem: FileSystem = FileSystem.SYSTEM,
    now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    slot: BundledSlot = BundledSlot.MAIN,
) {
    val info = openBundled().let { driver ->
        try {
            val queries = AppDatabase(driver).appDatabaseQueries
            listOf(PackInfoKeys.REPOSITORY, PackInfoKeys.PACKAGE_VERSION, PackInfoKeys.PACKAGE_NAME, PackInfoKeys.LANGUAGE)
                .associateWith { queries.getPackInfo(it).executeAsOneOrNull()?.value_ }
        } finally {
            driver.close()
        }
    }
    val origin = info[PackInfoKeys.REPOSITORY]?.let { SourceLink.parse(it)?.source }
    val version = info[PackInfoKeys.PACKAGE_VERSION]
    if (origin == null || version.isNullOrBlank()) {
        slot.setOrigin(settings, null)
        return
    }
    slot.setOrigin(settings, origin.id)
    val registry = settings.sources
    if (slot.adoptedVersion(settings) == version) {
        // Back from the bundled package itself (chosen when another source was removed or could not be opened).
        if (registry.contains(origin)) activateAdopted(slot, settings, origin)
        return
    }

    val current = if (registry.contains(origin)) registry.get(origin) else null
    if (current?.databaseFile == null || !sameVersion(current.version, version)) {
        val dir = storage.packagesDirectory.toPath()
        val stamp = now()
        val fileName = "${slot.copyPrefix}$stamp.db"
        fileSystem.copy(dir / slot.file, dir / fileName)
        registry.put(
            InstalledSource(
                source = origin,
                name = info[PackInfoKeys.PACKAGE_NAME],
                version = version,
                language = info[PackInfoKeys.LANGUAGE],
                databaseFile = fileName,
                previousDatabaseFile = current?.databaseFile,
                installedAtMillis = stamp,
                availableVersion = null,
                lastCheckMillis = null,
                etag = null,
            )
        )
    }
    activateAdopted(slot, settings, origin)
    slot.setAdoptedVersion(settings, version)
}

/** The source a bundled package is registered as takes over when the bundled package was the active one. */
private fun activateAdopted(slot: BundledSlot, settings: SharedSettings, origin: ContentSource) {
    if (slot.activates && settings.contentSourceId == ContentSource.Bundled.id) settings.contentSourceId = origin.id
}

/** The open database of the active content package; [close] it before opening another one (used by iOS). */
class OpenContentDatabase(factory: DriverFactory, settings: SharedSettings) {
    private val driver = openContentDriver(factory, settings)
    val database: AppDatabase = AppDatabase(driver)

    fun close() = driver.close()
}
