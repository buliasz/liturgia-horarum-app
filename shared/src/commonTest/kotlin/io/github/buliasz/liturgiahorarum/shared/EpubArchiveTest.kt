// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import java.io.ByteArrayInputStream
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import java.util.zip.ZipInputStream
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.db.upgradeContentSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

class EpubArchiveTest {
    @Test
    fun createsValidEpubPackageWithDefaultOfficeText() {
        val chapterTitle = "Niedziela, 1 listopada — Jutrznia"
        val html = """<?xml version="1.0"?><html><head><title></title></head><body><select><option>Wariant</option></select><div>Tekst modlitwy</div><script>selectVariant()</script></body></html>"""
        val epub = createEpub(
            "Liturgia Horarum, 1 listopada",
            listOf(
                EpubChapter(
                    "2026-11-01_MorningPrayer.xhtml",
                    chapterTitle,
                    epubXhtml(chapterTitle, html)
                )
            )
        )

        val files = mutableMapOf<String, ByteArray>()
        val entryNames = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(epub)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryNames += entry.name
                files[entry.name] = zip.readBytes()
            }
        }

        assertEquals("mimetype", entryNames.first())
        assertEquals("application/epub+zip", files["mimetype"]?.decodeToString())
        val packageDocument = assertNotNull(files["OEBPS/content.opf"]).decodeToString()
        assertTrue(packageDocument.contains("""properties="nav""""))
        assertTrue(packageDocument.contains("2026-11-01_MorningPrayer.xhtml"))

        val chapterBytes = assertNotNull(files["OEBPS/2026-11-01_MorningPrayer.xhtml"])
        val chapter = chapterBytes.decodeToString()
        assertTrue(chapter.contains("""xmlns="http://www.w3.org/1999/xhtml""""))
        assertTrue(chapter.contains("Tekst modlitwy"))
        assertTrue(!chapter.contains("<script"))
        assertTrue(!chapter.contains("<select"))
    }

    @Test
    fun exportsAllOfficesForOneDayUsingBundledPackage() {
        var directory: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (directory != null && !File(directory, "app/src/main/assets/databases/lh_base_u.db").exists()) {
            directory = directory.parentFile
        }
        // The bundled content package is optional (not part of the public repository).
        val projectRoot = directory ?: run {
            println("Skipped: no bundled content package in app/src/main/assets/databases")
            return
        }
        EpubExportCheck.checkOneDay(File(projectRoot, "app/src/main/assets/databases/lh_base_u.db"))
    }
}

/** Exports one day (and a date beyond the texts) as EPUB from a content database and validates the chapters. */
internal object EpubExportCheck {
    fun checkOneDay(databaseFile: File) {
        // A copy, brought to the current schema as the app does when it opens a package.
        val copy = File.createTempFile("epub-", ".db").apply { deleteOnExit() }
        databaseFile.copyTo(copy, overwrite = true)
        val driver = JdbcSqliteDriver("jdbc:sqlite:${copy.absolutePath}")
        upgradeContentSchema(driver)
        val service = LiturgyService(
            AppDatabase(driver),
            SharedSettings(FakeSettings())
        )
        if (!service.hasContent) {
            println("Skipped: ${databaseFile.name} holds no office texts")
            driver.close()
            return
        }
        val result = service.generateEpub(LocalDate(2026, 10, 15), LocalDate(2026, 10, 15))
        val success = result as? EpubGenerationResult.Success
        assertNotNull(success, "Expected EPUB generation to succeed")

        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(success.data)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                files[entry.name] = zip.readBytes()
            }
        }

        val chapterFiles = files.keys.filter { it.startsWith("OEBPS/2026-10-15_") }
        assertEquals(8, chapterFiles.size)
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        (chapterFiles + listOf("OEBPS/nav.xhtml", "OEBPS/content.opf", "META-INF/container.xml")).forEach { path ->
            val chapter = assertNotNull(files[path]).decodeToString()
            assertTrue(!chapter.contains("<script"))
            assertTrue(!chapter.contains("<select"))
            parser.parse(ByteArrayInputStream(chapter.encodeToByteArray()))
        }

        val generated = service.generateEpub(LocalDate(2027, 1, 15), LocalDate(2027, 1, 15))
            as? EpubGenerationResult.Success
        assertNotNull(generated, "Expected projected date EPUB generation to succeed")
        driver.close()
    }
}
