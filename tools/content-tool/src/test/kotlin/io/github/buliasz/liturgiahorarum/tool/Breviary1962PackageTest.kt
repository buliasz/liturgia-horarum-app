// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.tool

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.content.PackageInstaller
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.db.DriverFactory
import io.github.buliasz.liturgiahorarum.shared.PackageEngine
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Packages of the rubrics-1962 engine (data files in the format of Divinum Officium; the texts are invented). */
class Breviary1962PackageTest {
    private val work = Files.createTempDirectory("breviary-1962-test").toFile()

    @AfterTest
    fun cleanUp() {
        work.deleteRecursively()
    }

    private fun write(dir: File, path: String, text: String) = File(dir, path).apply { parentFile.mkdirs(); writeText(text) }

    private fun sources(coveredTables: Boolean = true): File = File(work, "src").apply {
        write(this, "manifest.yaml", "package.id: b62\npackage.name: Test breviary\npackage.engine: rubrics-1962\npackage.language: la\npackage.languages: [la, en]\nschema.version: \"1\"\n")
        write(this, "sources.yaml", "- id: test-source\n  title: Test source\n  license: Public domain\n")
        write(
            this, "files.yaml",
            "- from: web/www/horas/Latin/Sancti/**/*\n  to: horas/Latin/Sancti\n  sources: [test-source]\n" +
                if (coveredTables) "- from: web/www/Tabulae/**/*\n  to: Tabulae\n  sources: [test-source]\n" else "",
        )
        write(
            this, "divinum-officium/horas/Latin/Sancti/01-02.txt",
            "[Officium]\nIn festo testis\n\n[Rank]\n;;Simplex;;1.1\n(sed rubrica 196)\n;;Commemoratio;;0.9\n\n" +
                "[Oratio] (nisi rubrica 1960)\nOratio prima.\n\n[Oratio] (rubrica 1960)\nOratio altera.\n\$Per Dominum\n",
        )
        write(this, "divinum-officium/horas/Latin/Sancti/01-03.txt", "@Sancti/01-02\n\n[Officium]\nAlterum festum\n")
        write(this, "divinum-officium/Tabulae/Kalendaria/1960.txt", "01-02=01-02=In festo testis=1=\n")
        write(this, "divinum-officium/UPSTREAM", "https://example.org/upstream abc\n")
    }

    @Test
    fun readSourcesIncludesDataFilesOnlyForTheEngine() {
        val files = PackageTool.readSources(sources())
        assertTrue("divinum-officium/horas/Latin/Sancti/01-02.txt" in files)
        assertEquals(PackageEngine.RUBRICS_1962, PackageTool.engine(sources()))
    }

    @Test
    fun validateChecksFilesYaml() {
        assertEquals(0, PackageTool.validate(sources()))
        work.deleteRecursively()
        assertEquals(1, PackageTool.validate(sources(coveredTables = false)))
    }

    @Test
    fun builtPackageKeepsSectionsAndConditions() {
        val zip = File(work, "out/package.zip")
        assertEquals(0, PackageTool.build(sources(), zip, "2026.12.07"))
        ZipFile(zip).use { z ->
            val manifest = z.getInputStream(z.getEntry("manifest.json")).reader().readText()
            assertTrue("\"engine\": \"rubrics-1962\"" in manifest, manifest)
        }
        val installed = PackageInstaller(DriverFactory(File(work, "packages"))).install(zip.toOkioPath(), "b62", 1)
        assertEquals(PackageEngine.RUBRICS_1962, installed.info.engine)
        assertEquals("Test breviary", installed.info.name)

        JdbcSqliteDriver("jdbc:sqlite:${File(work, "packages/${installed.databaseFile}").absolutePath}").use { driver ->
            val queries = AppDatabase(driver).breviary1962Queries
            val sections = queries.getDoSections("Latin", "Sancti/01-02").executeAsList()
            assertEquals(listOf("Officium", "Rank", "Oratio", "Oratio"), sections.map { it.name })
            assertEquals(listOf(null, null, "nisi rubrica 1960", "rubrica 1960"), sections.map { it.condition })
            assertEquals(";;Simplex;;1.1\n(sed rubrica 196)\n;;Commemoratio;;0.9\n\n", sections[1].body)
            val preamble = queries.getDoSections("Latin", "Sancti/01-03").executeAsList().first()
            assertEquals("__preamble" to "@Sancti/01-02\n\n", preamble.name to preamble.body)
            assertEquals("01-02=01-02=In festo testis=1=\n", queries.getDoTable("Kalendaria/1960").executeAsOne())
        }
    }

    @Test
    fun sourcePackageInstallsOnTheDevice() {
        val dir = sources()
        val zip = File(work, "sources.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
            dir.walkTopDown().filter { it.isFile }.forEach {
                out.putNextEntry(java.util.zip.ZipEntry("repo-main/" + it.relativeTo(dir).invariantSeparatorsPath))
                it.inputStream().use { input -> input.copyTo(out) }
                out.closeEntry()
            }
        }
        val installed = PackageInstaller(DriverFactory(File(work, "packages"))).install(zip.toOkioPath(), "b62", 2)
        assertEquals(PackageEngine.RUBRICS_1962, installed.info.engine)
    }
}
