// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.tool

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.content.Breviary1962Compiler
import io.github.buliasz.liturgiahorarum.content.ContentCompilationException
import io.github.buliasz.liturgiahorarum.content.ContentCompiler
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.shared.CONTENT_SCHEMA_VERSION
import io.github.buliasz.liturgiahorarum.shared.PackInfoKeys
import io.github.buliasz.liturgiahorarum.shared.PackageEngine
import io.github.buliasz.liturgiahorarum.shared.SourceLink
import kotlinx.datetime.LocalDate
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Validation and building of text packages from the Markdown/YAML source format (docs/TEXT_FORMAT.md) or, for
 * `package.engine: rubrics-1962`, from the data files of Divinum Officium (docs/BREVIARY_1962.md).
 */
object PackageTool {
    private val sourceExtensions = setOf("md", "yaml", "yml")

    /** The engine named in the repository's manifest.yaml. */
    fun engine(dir: File): String =
        File(dir, "manifest.yaml").takeIf { it.isFile }?.let { PackageEngine.fromManifest(it.readText()) }
            ?: PackageEngine.LITURGY_OF_THE_HOURS

    /**
     * The source files of a text repository: Markdown and YAML, outside hidden directories (.git, .github), and
     * for the rubrics-1962 engine the data files of Divinum Officium.
     */
    fun readSources(dir: File): Map<String, String> {
        require(dir.isDirectory) { "Not a directory: $dir" }
        val dataFiles = engine(dir) == PackageEngine.RUBRICS_1962
        return dir.walkTopDown()
            .onEnter { it == dir || !it.name.startsWith(".") }
            .filter { it.isFile && it.name != ".DS_Store" }
            .map { it.relativeTo(dir).invariantSeparatorsPath to it }
            .filter { (path, file) -> file.extension.lowercase() in sourceExtensions || dataFiles && Breviary1962Compiler.isDataFile(path) }
            .associate { (path, file) -> path to file.readText() }
    }

    /** Whether the compiled package has its essential content; prints the problem when not. */
    private fun hasContent(driver: JdbcSqliteDriver, engine: String): Boolean {
        val database = AppDatabase(driver)
        val ok = when (engine) {
            PackageEngine.RUBRICS_1962 -> database.breviary1962Queries.countDoSections().executeAsOne() > 0
            else -> database.appDatabaseQueries.getAllLabels().executeAsList().isNotEmpty()
        }
        if (!ok) System.err.println(if (engine == PackageEngine.RUBRICS_1962) "divinum-officium: the package has no data files" else "labels.yaml: the package has no labels")
        return ok
    }

    fun validate(dir: File): Int {
        val db = Files.createTempFile("content", ".db").toFile()
        return try {
            compile(dir, db)
            val ok = JdbcSqliteDriver("jdbc:sqlite:${db.absolutePath}").use { hasContent(it, engine(dir)) }
            if (ok) println("OK")
            if (ok) 0 else 1
        } catch (e: ContentCompilationException) {
            report(e)
            1
        } finally {
            db.delete()
        }
    }

    fun build(dir: File, output: File, version: String?): Int {
        val work = Files.createTempDirectory("content-package").toFile()
        try {
            val db = File(work, "content.db")
            try {
                compile(dir, db)
            } catch (e: ContentCompilationException) {
                report(e)
                return 1
            }
            val info = JdbcSqliteDriver("jdbc:sqlite:${db.absolutePath}").use { driver ->
                if (version != null) {
                    driver.execute(null, "INSERT OR REPLACE INTO PackInfo(key, value) VALUES (?, ?)", 2) {
                        bindString(0, PackInfoKeys.PACKAGE_VERSION)
                        bindString(1, version)
                    }
                }
                if (!hasContent(driver, engine(dir))) return 1
                val queries = AppDatabase(driver).appDatabaseQueries
                listOf(PackInfoKeys.PACKAGE_ID, PackInfoKeys.PACKAGE_NAME, PackInfoKeys.PACKAGE_VERSION, PackInfoKeys.LANGUAGE, PackInfoKeys.ENGINE,
                    PackInfoKeys.SCHEMA_VERSION)
                    .associateWith { queries.getPackInfo(it).executeAsOneOrNull()?.value_ }
            }
            val manifest = buildString {
                append("{\n")
                append("  \"id\": ${json(info[PackInfoKeys.PACKAGE_ID])},\n")
                append("  \"name\": ${json(info[PackInfoKeys.PACKAGE_NAME])},\n")
                append("  \"version\": ${json(info[PackInfoKeys.PACKAGE_VERSION])},\n")
                append("  \"language\": ${json(info[PackInfoKeys.LANGUAGE])},\n")
                info[PackInfoKeys.ENGINE]?.let { append("  \"engine\": ${json(it)},\n") }
                append("  \"schemaVersion\": ${info[PackInfoKeys.SCHEMA_VERSION]?.toIntOrNull() ?: CONTENT_SCHEMA_VERSION},\n")
                append("  \"sha256\": \"${sha256(db)}\"\n")
                append("}\n")
            }
            output.absoluteFile.parentFile?.mkdirs()
            ZipOutputStream(output.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest.toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("content.db"))
                db.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            println("Built $output (version ${info[PackInfoKeys.PACKAGE_VERSION] ?: "-"})")
            return 0
        } finally {
            work.deleteRecursively()
        }
    }

    /** Compiles the sources and checks that every hour of every day from [from] to [to] is complete. */
    fun coverage(dir: File, from: LocalDate, to: LocalDate, listAll: Boolean = false): Int {
        if (engine(dir) != PackageEngine.LITURGY_OF_THE_HOURS) {
            System.err.println("coverage: not available for the engine ${engine(dir)}")
            return 1
        }
        val db = Files.createTempFile("content", ".db").toFile()
        return try {
            compile(dir, db)
            val gaps = Coverage.check(db, from, to)
            if (listAll) gaps.forEach { println(it) }
            print(Coverage.report(gaps))
            if (gaps.isEmpty()) 0 else 1
        } catch (e: ContentCompilationException) {
            report(e)
            1
        } finally {
            db.delete()
        }
    }

    fun link(repository: String, token: String?): String {
        val parsed = SourceLink.parse(repository) ?: throw UsageException("Not a repository: '$repository' (expected owner/name).")
        return SourceLink(parsed.source, token?.takeIf { it.isNotBlank() }).toUri()
    }

    private fun compile(dir: File, db: File) {
        db.delete()
        JdbcSqliteDriver("jdbc:sqlite:${db.absolutePath}").use { driver ->
            if (engine(dir) == PackageEngine.RUBRICS_1962) Breviary1962Compiler.compile(readSources(dir), driver)
            else ContentCompiler.compile(readSources(dir), driver)
        }
    }

    private fun report(e: ContentCompilationException) {
        for (p in e.problems) System.err.println("${p.path}${p.line?.let { ":$it" } ?: ""}: ${p.message}")
        System.err.println("${e.problems.size} problem(s)")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun json(value: String?): String = if (value == null) "null" else buildString {
        append('"')
        for (c in value) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }

}
