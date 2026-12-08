// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.db

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.github.buliasz.liturgiahorarum.content.PackageStorage
import io.github.buliasz.liturgiahorarum.content.EMPTY_PACKAGE_FILE

actual class DriverFactory(private val context: Context) : PackageStorage {

    override val packagesDirectory: String
        get() = context.getDatabasePath("lh_base_u.db").parentFile!!.absolutePath

    override val temporaryDirectory: String
        get() = context.cacheDir.absolutePath

    override fun openDatabase(fileName: String): SqlDriver =
        AndroidSqliteDriver(AppDatabase.Schema, context, fileName)

    /**
     * Copies the package shipped in the APK assets to the databases folder when its version changed.
     * Builds without a bundled package (`assets/databases/lh_base_u.db`) get an empty database.
     */
    actual fun openBundledPackage(): SqlDriver {
        val databaseName = "lh_base_u.db"
        val versionAsset = "databases/lh_base_u.version"
        val dbPath = context.getDatabasePath(databaseName)

        val bundledVersion = try {
            context.assets.open(versionAsset).bufferedReader().use { it.readText().trim() }
        } catch (_: java.io.IOException) {
            null
        }
        if (bundledVersion == null) {
            context.deleteDatabase(databaseName)
            return openDatabase(EMPTY_PACKAGE_FILE)
        }
        check(bundledVersion.isNotEmpty()) { "Bundled database version token is empty." }

        val prefs = context.getSharedPreferences("io.github.buliasz.liturgiahorarum.database_versions", Context.MODE_PRIVATE)
        val installedVersion = prefs.getString("$databaseName.version", null)

        if (!dbPath.exists() || dbPath.length() == 0L || installedVersion != bundledVersion) {
            dbPath.parentFile?.mkdirs()
            try {
                context.assets.open("databases/$databaseName").use { inputStream ->
                    dbPath.outputStream().use { outputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
                prefs.edit().putString("$databaseName.version", bundledVersion).apply()
            } catch (e: Exception) {
                throw IllegalStateException("Could not install the bundled liturgy database.", e)
            }
        }

        return AndroidSqliteDriver(AppDatabase.Schema, context, databaseName)
    }

    /**
     * Copies a further package shipped in the assets (`databases/<name>.db` with its `.version`) to the packages
     * directory when its version changed. False, and no copy, when the build does not ship it.
     */
    actual fun installBundledFile(name: String): Boolean {
        val dbPath = context.getDatabasePath("$name.db")
        val bundledVersion = try {
            context.assets.open("databases/$name.version").bufferedReader().use { it.readText().trim() }
        } catch (_: java.io.IOException) {
            null
        }
        if (bundledVersion.isNullOrEmpty()) {
            context.deleteDatabase("$name.db")
            return false
        }
        val prefs = context.getSharedPreferences("io.github.buliasz.liturgiahorarum.database_versions", Context.MODE_PRIVATE)
        if (!dbPath.exists() || dbPath.length() == 0L || prefs.getString("$name.db.version", null) != bundledVersion) {
            dbPath.parentFile?.mkdirs()
            context.deleteDatabase("$name.db")
            context.assets.open("databases/$name.db").use { input -> dbPath.outputStream().use { input.copyTo(it) } }
            prefs.edit().putString("$name.db.version", bundledVersion).apply()
        }
        return true
    }
}
