// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.db.BUNDLED_PACKAGE_FILE
import io.github.buliasz.liturgiahorarum.db.adoptBundledPackage
import io.github.buliasz.liturgiahorarum.shared.ContentSource
import io.github.buliasz.liturgiahorarum.shared.FakeSettings
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BundledPackageTest {

    private val dir = java.nio.file.Files.createTempDirectory("bundled").toFile()

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private val storage = object : PackageStorage {
        override val packagesDirectory: String = dir.absolutePath
        override val temporaryDirectory: String = dir.absolutePath
        override fun openDatabase(fileName: String): SqlDriver =
            JdbcSqliteDriver("jdbc:sqlite:${java.io.File(packagesDirectory, fileName).absolutePath}")
    }

    private val origin = ContentSource.GitHubRepository("owner", "texts")

    /** Writes the bundled package with the given PackInfo and returns a function opening it. */
    private fun bundled(vararg info: Pair<String, String>): () -> SqlDriver {
        java.io.File(dir, BUNDLED_PACKAGE_FILE).delete()
        storage.openDatabase(BUNDLED_PACKAGE_FILE).use { driver ->
            AppDatabase.Schema.create(driver)
            for ((k, v) in info) {
                driver.execute(null, "INSERT INTO PackInfo(key, value) VALUES (?, ?)", 2) {
                    bindString(0, k)
                    bindString(1, v)
                }
            }
        }
        return { storage.openDatabase(BUNDLED_PACKAGE_FILE) }
    }

    private fun openTexts(version: String) = bundled(
        "package.repository" to "owner/texts", "package.version" to version, "package.name" to "Open texts",
    )

    @Test
    fun testBundledPackageActsAsInstalledFromItsRepository() {
        val settings = SharedSettings(FakeSettings())
        assertTrue(settings.needsWelcome)

        adoptBundledPackage(storage, openTexts("1.1.1"), settings, now = { 1L })

        assertEquals(origin.id, settings.contentSourceId)
        val entry = settings.sources.get(origin)
        assertEquals("1.1.1", entry.version)
        assertEquals("Open texts", entry.name)
        assertTrue(java.io.File(dir, entry.databaseFile!!).length() > 0)
        // Still the first run: the adopted source is no choice of the user.
        assertTrue(settings.needsWelcome)
    }

    @Test
    fun testNewBundledVersionReplacesTheOlderOneOnce() {
        val settings = SharedSettings(FakeSettings())
        adoptBundledPackage(storage, openTexts("1.1.1"), settings, now = { 1L })
        val first = settings.sources.get(origin).databaseFile

        adoptBundledPackage(storage, openTexts("1.1.2"), settings, now = { 2L })
        val second = settings.sources.get(origin)
        assertEquals("1.1.2", second.version)
        assertEquals(first, second.previousDatabaseFile)

        // The user chose another source and removed the adopted one: the same version is not adopted again.
        settings.contentSourceId = ContentSource.ImportedFile("x").id
        settings.sources.remove(origin)
        adoptBundledPackage(storage, openTexts("1.1.2"), settings, now = { 3L })
        assertFalse(settings.sources.contains(origin))
        assertEquals(ContentSource.ImportedFile("x").id, settings.contentSourceId)
    }

    @Test
    fun testDownloadedSameVersionIsKept() {
        val settings = SharedSettings(FakeSettings())
        settings.sources.put(
            InstalledSource(origin, "Open texts", "v1.1.1", "en", "pkg-github-5.db", null, 5L, null, null, "etag")
        )
        adoptBundledPackage(storage, openTexts("1.1.1"), settings, now = { 6L })
        assertEquals("pkg-github-5.db", settings.sources.get(origin).databaseFile)
    }

    @Test
    fun testPackageWithoutRepositoryStaysBundled() {
        val settings = SharedSettings(FakeSettings())
        adoptBundledPackage(storage, bundled("package.version" to "1"), settings, now = { 1L })
        assertEquals(ContentSource.Bundled.id, settings.contentSourceId)
        assertNull(settings.bundledOriginId)
        assertTrue(settings.sources.all().isEmpty())
    }
}
