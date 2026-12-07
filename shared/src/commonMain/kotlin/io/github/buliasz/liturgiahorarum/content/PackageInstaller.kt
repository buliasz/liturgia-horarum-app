// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import app.cash.sqldelight.db.SqlDriver
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.shared.CONTENT_SCHEMA_VERSION
import io.github.buliasz.liturgiahorarum.shared.ContentPackageInfo
import io.github.buliasz.liturgiahorarum.shared.PackInfoKeys
import io.github.buliasz.liturgiahorarum.shared.PackageEngine
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlScalar
import okio.FileSystem
import okio.HashingSink
import okio.Path
import okio.Path.Companion.toPath
import okio.blackholeSink
import okio.buffer
import okio.openZip
import okio.use

/** Database used when the app has no bundled package and no source is active: the schema without any texts. */
const val EMPTY_PACKAGE_FILE = "empty.db"

/** Platform storage of installed content packages. */
interface PackageStorage {
    /** Absolute directory holding the package database files. */
    val packagesDirectory: String

    /** Absolute directory for temporary downloads. */
    val temporaryDirectory: String

    /** Opens (creating it when missing) the database file [fileName] in [packagesDirectory]. */
    fun openDatabase(fileName: String): SqlDriver
}

/** Storage for small secrets such as access tokens (Keystore / Keychain). */
interface SecretStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

enum class PackageErrorKind {
    /** The file is not a content package (no manifest.json + content.db, no manifest.yaml). */
    NOT_A_PACKAGE,
    /** The package needs a newer version of the app. */
    UNSUPPORTED_SCHEMA,
    CHECKSUM_MISMATCH,
    /** The package sources contain errors ([PackageException.detail] lists them). */
    INVALID_CONTENT,
    NETWORK,
    /** The repository refused access: missing, wrong or expired access code. */
    ACCESS_DENIED,
    /** No such repository, or nothing to download in it. */
    NOT_FOUND,
    RATE_LIMITED,
    STORAGE,
}

class PackageException(val kind: PackageErrorKind, val detail: String? = null, cause: Throwable? = null) :
    Exception("$kind${detail?.let { ": $it" } ?: ""}", cause)

/**
 * Installs a content package from a `.zip` file into a new database file. Accepted forms (at the root of the
 * archive or inside its single top-level folder, as in GitHub archives):
 * - compiled: `manifest.json` + `content.db` (`manifest.json`: id, name, version, schemaVersion, language, sha256);
 * - sources: `manifest.yaml` and the Markdown/YAML files of the source format, compiled on the device; with
 *   `package.engine: rubrics-1962` the data files of Divinum Officium ([Breviary1962Compiler]).
 */
class PackageInstaller(
    private val storage: PackageStorage,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    class Installed(val databaseFile: String, val info: ContentPackageInfo)

    private val packagesDir: Path get() = storage.packagesDirectory.toPath()

    /** @throws PackageException */
    fun install(zip: Path, fileStem: String, stamp: Long): Installed {
        val fileName = "pkg-${fileStem.replace(Regex("[^A-Za-z0-9._-]"), "_")}-$stamp.db"
        val target = packagesDir / fileName
        try {
            fileSystem.createDirectories(packagesDir)
            val zipFs = try {
                fileSystem.openZip(zip)
            } catch (e: Exception) {
                throw PackageException(PackageErrorKind.NOT_A_PACKAGE, cause = e)
            }
            val root = findRoot(zipFs) ?: throw PackageException(PackageErrorKind.NOT_A_PACKAGE)
            val manifestVersion = if (zipFs.exists(root / "manifest.json")) {
                installCompiled(zipFs, root, target)
            } else {
                installSources(zipFs, root, fileName)
                null
            }
            val info = validate(fileName)
            return Installed(fileName, info.copy(version = info.version ?: manifestVersion))
        } catch (e: Throwable) {
            deleteDatabaseFile(fileName)
            throw when (e) {
                is PackageException -> e
                is ContentCompilationException -> PackageException(PackageErrorKind.INVALID_CONTENT, e.message, e)
                else -> PackageException(PackageErrorKind.STORAGE, e.message, e)
            }
        }
    }

    fun deleteDatabaseFile(fileName: String) {
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            fileSystem.delete(packagesDir / (fileName + suffix), mustExist = false)
        }
    }

    private fun findRoot(zipFs: FileSystem): Path? {
        val top = "/".toPath()
        fun isRoot(dir: Path) = zipFs.exists(dir / "manifest.json") || zipFs.exists(dir / "manifest.yaml")
        if (isRoot(top)) return top
        val dirs = zipFs.list(top).filter { zipFs.metadataOrNull(it)?.isDirectory == true && it.name != "__MACOSX" }
        return dirs.singleOrNull()?.takeIf { isRoot(it) }
    }

    /** @return the version declared in manifest.json */
    private fun installCompiled(zipFs: FileSystem, root: Path, target: Path): String? {
        val manifestText = zipFs.read(root / "manifest.json") { readUtf8() }
        val manifest = try {
            (Yaml.default.parseToYamlNode(manifestText) as YamlMap).entries.mapKeys { it.key.content }
        } catch (e: Exception) {
            throw PackageException(PackageErrorKind.NOT_A_PACKAGE, "manifest.json", e)
        }
        fun field(name: String) = (manifest[name] as? YamlScalar)?.content
        val schema = field("schemaVersion")?.toIntOrNull()
        if (schema != null && schema != CONTENT_SCHEMA_VERSION) throw PackageException(PackageErrorKind.UNSUPPORTED_SCHEMA)
        if (!zipFs.exists(root / "content.db")) throw PackageException(PackageErrorKind.NOT_A_PACKAGE, "content.db")

        val hashing = HashingSink.sha256(fileSystem.sink(target))
        hashing.buffer().use { sink -> zipFs.source(root / "content.db").use { sink.writeAll(it) } }
        val expected = field("sha256")?.lowercase()
        if (expected != null && expected != hashing.hash.hex()) throw PackageException(PackageErrorKind.CHECKSUM_MISMATCH)
        return field("version")
    }

    private fun installSources(zipFs: FileSystem, root: Path, fileName: String) {
        val engine = PackageEngine.fromManifest(zipFs.read(root / "manifest.yaml") { readUtf8() })
        val files = mutableMapOf<String, String>()
        for (path in zipFs.listRecursively(root)) {
            val relative = path.relativeTo(root).segments.joinToString("/")
            val ext = path.name.substringAfterLast('.', "").lowercase()
            val dataFile = engine == PackageEngine.RUBRICS_1962 && Breviary1962Compiler.isDataFile(relative)
            if (ext !in setOf("md", "yaml", "yml") && !dataFile) continue
            if (zipFs.metadataOrNull(path)?.isRegularFile != true) continue
            files[relative] = zipFs.read(path) { readUtf8() }
        }
        val driver = storage.openDatabase(fileName)
        try {
            if (engine == PackageEngine.RUBRICS_1962) Breviary1962Compiler.compile(files, driver)
            else ContentCompiler.compile(files, driver)
        } finally {
            driver.close()
        }
    }

    private fun validate(fileName: String): ContentPackageInfo {
        val driver = storage.openDatabase(fileName)
        try {
            val queries = AppDatabase(driver).appDatabaseQueries
            fun info(key: String) = queries.getPackInfo(key).executeAsOneOrNull()?.value_
            val info = ContentPackageInfo(
                id = info(PackInfoKeys.PACKAGE_ID),
                name = info(PackInfoKeys.PACKAGE_NAME),
                version = info(PackInfoKeys.PACKAGE_VERSION),
                language = info(PackInfoKeys.LANGUAGE),
                schemaVersion = info(PackInfoKeys.SCHEMA_VERSION)?.toIntOrNull(),
                engine = info(PackInfoKeys.ENGINE) ?: PackageEngine.LITURGY_OF_THE_HOURS,
            )
            if (!info.isSupported) throw PackageException(PackageErrorKind.UNSUPPORTED_SCHEMA)
            when (info.engine) {
                PackageEngine.LITURGY_OF_THE_HOURS -> if (queries.getAllLabels().executeAsList().isEmpty()) {
                    throw PackageException(PackageErrorKind.INVALID_CONTENT, "labels.yaml")
                }
                PackageEngine.RUBRICS_1962 -> if (AppDatabase(driver).breviary1962Queries.countDoSections().executeAsOne() == 0L) {
                    throw PackageException(PackageErrorKind.INVALID_CONTENT, "divinum-officium")
                }
                else -> throw PackageException(PackageErrorKind.UNSUPPORTED_SCHEMA, info.engine)
            }
            return info
        } finally {
            driver.close()
        }
    }

    /** SHA-256 (hex) of a file, as written to `manifest.json` by the package builder. */
    fun sha256(file: Path): String {
        val hashing = HashingSink.sha256(blackholeSink())
        hashing.buffer().use { sink -> fileSystem.source(file).use { sink.writeAll(it) } }
        return hashing.hash.hex()
    }
}
