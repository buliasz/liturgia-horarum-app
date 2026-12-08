// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.db

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import platform.Foundation.*
import kotlinx.cinterop.ExperimentalForeignApi
import io.github.buliasz.liturgiahorarum.content.PackageStorage
import io.github.buliasz.liturgiahorarum.content.EMPTY_PACKAGE_FILE

actual class DriverFactory : PackageStorage {

    // Touchlab SQLiter on iOS stores databases in Application Support/databases/
    private val databaseDir: String
        get() {
            val paths = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
            return "${paths.firstOrNull() as? String ?: ""}/databases"
        }

    override val packagesDirectory: String get() = databaseDir

    override val temporaryDirectory: String get() = NSTemporaryDirectory().trimEnd('/')

    @OptIn(ExperimentalForeignApi::class)
    override fun openDatabase(fileName: String): SqlDriver {
        NSFileManager.defaultManager.createDirectoryAtPath(databaseDir, withIntermediateDirectories = true, attributes = null, error = null)
        return NativeSqliteDriver(
            schema = AppDatabase.Schema,
            name = fileName,
            onConfiguration = { config ->
                config.copy(extendedConfig = config.extendedConfig.copy(basePath = databaseDir))
            }
        )
    }

    /**
     * Copies the package shipped in the app bundle to Application Support when its version changed.
     * Builds without a bundled package get an empty database.
     */
    @OptIn(ExperimentalForeignApi::class)
    actual fun openBundledPackage(): SqlDriver {
        val databaseName = "lh_base_u.db"
        val fileManager = NSFileManager.defaultManager
        val databaseDir = this.databaseDir
        val dbPath = "$databaseDir/$databaseName"

        if (!fileManager.fileExistsAtPath(databaseDir)) {
            fileManager.createDirectoryAtPath(databaseDir, withIntermediateDirectories = true, attributes = null, error = null)
        }

        val versionUrl = NSBundle.mainBundle.URLForResource("lh_base_u", "version")
        if (versionUrl == null) {
            // A build without a bundled package: texts come only from added sources.
            for (suffix in listOf("", "-wal", "-shm", "-journal")) fileManager.removeItemAtPath("$dbPath$suffix", null)
            return openDatabase(EMPTY_PACKAGE_FILE)
        }
        val bundledVersion = NSString.stringWithContentsOfURL(versionUrl, NSUTF8StringEncoding, null)?.trim()
            ?: error("Could not read the bundled database version token.")
        check(bundledVersion.isNotBlank()) { "Bundled database version token is empty." }

        val userDefaults = NSUserDefaults.standardUserDefaults
        val installedVersion = userDefaults.stringForKey("database_version_token")

        val attributes = fileManager.attributesOfItemAtPath(dbPath, error = null)
        val fileSize = (attributes?.get(NSFileSize) as? NSNumber)?.longValue ?: 0L

        if (!fileManager.fileExistsAtPath(dbPath) || fileSize == 0L || installedVersion != bundledVersion) {
            val bundleUrl = NSBundle.mainBundle.URLForResource("lh_base_u", "db")
            check(bundleUrl != null && bundleUrl.path != null) { "Bundled liturgy database is missing." }
            if (fileManager.fileExistsAtPath(dbPath)) {
                fileManager.removeItemAtPath(dbPath, null)
            }
            fileManager.removeItemAtPath("$dbPath-wal", null)
            fileManager.removeItemAtPath("$dbPath-shm", null)
            fileManager.removeItemAtPath("$dbPath-journal", null)

            check(fileManager.copyItemAtPath(bundleUrl.path!!, dbPath, null)) {
                "Could not install the bundled liturgy database."
            }
            userDefaults.setObject(bundledVersion, "database_version_token")
        }

        // Clean up legacy location in Documents if it was placed there previously
        val documentsDirectory = fileManager.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask).firstOrNull() as? NSURL
        val legacyPath = documentsDirectory?.URLByAppendingPathComponent(databaseName)?.path
        if (legacyPath != null && fileManager.fileExistsAtPath(legacyPath)) {
            fileManager.removeItemAtPath(legacyPath, null)
        }

        return openDatabase(databaseName)
    }

    /**
     * Copies a further package shipped in the app bundle (`<name>.db` with its `.version`) to the packages
     * directory when its version changed. False, and no copy, when the build does not ship it.
     */
    @OptIn(ExperimentalForeignApi::class)
    actual fun installBundledFile(name: String): Boolean {
        val fileManager = NSFileManager.defaultManager
        val databaseDir = this.databaseDir
        val dbPath = "$databaseDir/$name.db"
        val versionUrl = NSBundle.mainBundle.URLForResource(name, "version")
        val bundledVersion = versionUrl?.let { NSString.stringWithContentsOfURL(it, NSUTF8StringEncoding, null)?.trim() }
        if (bundledVersion.isNullOrEmpty()) {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) fileManager.removeItemAtPath("$dbPath$suffix", null)
            return false
        }
        if (!fileManager.fileExistsAtPath(databaseDir)) {
            fileManager.createDirectoryAtPath(databaseDir, withIntermediateDirectories = true, attributes = null, error = null)
        }
        val userDefaults = NSUserDefaults.standardUserDefaults
        val key = "database_version_token.$name"
        val attributes = fileManager.attributesOfItemAtPath(dbPath, error = null)
        val fileSize = (attributes?.get(NSFileSize) as? NSNumber)?.longValue ?: 0L
        if (!fileManager.fileExistsAtPath(dbPath) || fileSize == 0L || userDefaults.stringForKey(key) != bundledVersion) {
            val bundleUrl = NSBundle.mainBundle.URLForResource(name, "db")
            check(bundleUrl != null && bundleUrl.path != null) { "Bundled package $name is missing." }
            for (suffix in listOf("", "-wal", "-shm", "-journal")) fileManager.removeItemAtPath("$dbPath$suffix", null)
            check(fileManager.copyItemAtPath(bundleUrl.path!!, dbPath, null)) { "Could not install the bundled package $name." }
            userDefaults.setObject(bundledVersion, key)
        }
        return true
    }
}
