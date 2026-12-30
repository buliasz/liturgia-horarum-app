// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.shared.CONTENT_SCHEMA_VERSION
import io.github.buliasz.liturgiahorarum.shared.ContentSource
import io.github.buliasz.liturgiahorarum.shared.FakeSettings
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import io.github.buliasz.liturgiahorarum.shared.SourceLink
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContentPackageManagerTest {

    private val dir = java.nio.file.Files.createTempDirectory("packages").toFile()

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private val storage = object : PackageStorage {
        override val packagesDirectory: String = java.io.File(dir, "db").apply { mkdirs() }.absolutePath
        override val temporaryDirectory: String = java.io.File(dir, "tmp").apply { mkdirs() }.absolutePath
        override fun openDatabase(fileName: String): SqlDriver =
            JdbcSqliteDriver("jdbc:sqlite:${java.io.File(packagesDirectory, fileName).absolutePath}")
    }

    private val secrets = object : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    private val settings = SharedSettings(FakeSettings())

    private fun sources(name: String = "Test pack") = mapOf(
        "manifest.yaml" to "package.id: test\npackage.name: $name\npackage.language: en\nschema.version: \"1\"\n",
        "labels.yaml" to "office.invitatory: Invitatory\n",
        "psalter/week-1/day-1.md" to "---\npsalter-week: 1\nweekday: 1\n---\n# invitatory\n## antiphon\nCome, let us worship.\n",
    )

    private fun zip(entries: Map<String, ByteArray>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            for ((name, bytes) in entries) {
                z.putNextEntry(java.util.zip.ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun sourceZip(prefix: String = "owner-repo-abc123/", name: String = "Test pack") =
        zip(sources(name).mapKeys { prefix + it.key }.mapValues { it.value.encodeToByteArray() })

    private fun writeTemp(bytes: ByteArray): String =
        java.io.File.createTempFile("import", ".zip", dir).apply { writeBytes(bytes) }.absolutePath

    private fun compiledZip(sha: String? = null, schema: Int = 1): ByteArray {
        val db = java.io.File(dir, "built.db").apply { delete() }
        JdbcSqliteDriver("jdbc:sqlite:${db.absolutePath}").use { ContentCompiler.compile(sources("Compiled pack"), it) }
        val actualSha = PackageInstaller(storage).sha256(db.absolutePath.toPath())
        val manifest = """{"id": "compiled", "name": "Compiled pack", "version": "2.0", "schemaVersion": $schema, "sha256": "${sha ?: actualSha}"}"""
        return zip(mapOf("manifest.json" to manifest.encodeToByteArray(), "content.db" to db.readBytes()))
    }

    private fun manager(handler: (suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData)? = null): ContentPackageManager {
        val engine = MockEngine { request ->
            handler?.invoke(this, request) ?: respond("", HttpStatusCode.NotFound)
        }
        val client = HttpClient(engine) { followRedirects = false; expectSuccess = false }
        return ContentPackageManager(storage, settings, secrets, client)
    }

    private fun labelsOf(entry: InstalledSource): List<String> =
        storage.openDatabase(entry.databaseFile!!).use { AppDatabase(it).appDatabaseQueries.getAllLabels().executeAsList().map { l -> l.text } }

    @Test
    fun testImportSourceZipCompilesAndActivates() = runBlocking {
        val m = manager()
        val result = m.importZip(writeTemp(sourceZip()))
        val installed = assertIs<SourceResult.Installed>(result).entry
        assertEquals(ContentSource.ImportedFile("test"), installed.source)
        assertEquals("Test pack", installed.name)
        assertEquals("en", installed.language)
        assertEquals(ContentSource.ImportedFile("test"), m.activeSource)
        assertEquals(listOf("Invitatory"), labelsOf(installed))
        assertEquals(listOf(installed), m.sources())
    }

    @Test
    fun testImportCompiledPackageVerifiesChecksumAndSchema() = runBlocking {
        val m = manager()
        val ok = assertIs<SourceResult.Installed>(m.importZip(writeTemp(compiledZip(schema = CONTENT_SCHEMA_VERSION)))).entry
        assertEquals("Compiled pack", ok.name)
        assertEquals("2.0", ok.version)

        val badSha = assertIs<SourceResult.Failed>(m.importZip(writeTemp(compiledZip(sha = "00"))))
        assertEquals(PackageErrorKind.CHECKSUM_MISMATCH, badSha.kind)
        val newer = assertIs<SourceResult.Failed>(m.importZip(writeTemp(compiledZip(schema = CONTENT_SCHEMA_VERSION + 1))))
        assertEquals(PackageErrorKind.UNSUPPORTED_SCHEMA, newer.kind)
        val junk = assertIs<SourceResult.Failed>(m.importZip(writeTemp(zip(mapOf("readme.txt" to "x".encodeToByteArray())))))
        assertEquals(PackageErrorKind.NOT_A_PACKAGE, junk.kind)
        // Failed imports leave no files behind.
        assertEquals(1, java.io.File(storage.packagesDirectory).listFiles()!!.count { it.name.startsWith("pkg-") })
    }

    @Test
    fun testImportReportsSourceErrors() = runBlocking {
        val broken = zip(sources().plus("psalter/week-1/day-2.md" to "---\npsalter-week: 1\nweekday: 2\n---\n# lauds\n")
            .mapValues { it.value.encodeToByteArray() })
        val failed = assertIs<SourceResult.Failed>(manager().importZip(writeTemp(broken)))
        assertEquals(PackageErrorKind.INVALID_CONTENT, failed.kind)
        assertTrue(failed.detail!!.contains("unknown hour 'lauds'"), failed.detail)
    }

    @Test
    fun testGitHubReleaseWithTokenAndUpdates() = runBlocking {
        var tag = "v1"
        val seen = mutableListOf<String>()
        val m = manager { request ->
            val url = request.url.toString()
            val auth = request.headers[HttpHeaders.Authorization]
            seen += "${request.url.host}${request.url.encodedPath} auth=$auth"
            when {
                url.endsWith("/repos/owner/texts/releases/latest") ->
                    if (request.headers[HttpHeaders.IfNoneMatch] == "\"etag-$tag\"") respond("", HttpStatusCode.NotModified)
                    else respond(
                        """{"tag_name": "$tag", "assets": [{"name": "package.zip", "url": "https://api.github.com/repos/owner/texts/releases/assets/7"}]}""",
                        HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"etag-$tag\"")
                    )
                url.endsWith("/releases/assets/7") ->
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://objects.example.com/package.zip?sig=1"))
                request.url.host == "objects.example.com" -> respond(compiledZip(), HttpStatusCode.OK)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val added = assertIs<SourceResult.Installed>(m.addFromLink("liturgiahorarum://source?repo=owner/texts&token=secret%2B1")).entry
        assertEquals(ContentSource.GitHubRepository("owner", "texts"), m.activeSource)
        assertEquals("v1", added.version)
        assertEquals("secret+1", secrets.get(ContentPackageManager.tokenKey(added.source)))
        assertTrue(seen.contains("api.github.com/repos/owner/texts/releases/latest auth=Bearer secret+1"), seen.toString())
        assertTrue(seen.contains("objects.example.com/package.zip auth=null"), seen.toString())

        assertIs<SourceResult.UpToDate>(m.checkForUpdate(added.source))
        tag = "v2"
        val available = assertIs<SourceResult.UpdateAvailable>(m.checkForUpdate(added.source))
        assertEquals("v2", available.version)
        // Within the interval the stored result is returned without a request.
        val requests = seen.size
        assertIs<SourceResult.UpdateAvailable>(m.checkForUpdate(added.source, minIntervalMillis = 3_600_000))
        assertEquals(requests, seen.size)

        val updated = assertIs<SourceResult.Installed>(m.update(added.source)).entry
        assertEquals("v2", updated.version)
        assertNull(updated.availableVersion)
        assertEquals(added.databaseFile, updated.previousDatabaseFile)
    }

    @Test
    fun testGitHubRepositoryWithoutReleasesUsesSources() = runBlocking {
        val m = manager { request ->
            when (request.url.encodedPath) {
                "/repos/someone/fork/releases/latest" -> respond("""{"message": "Not Found"}""", HttpStatusCode.NotFound)
                "/repos/someone/fork/commits" -> respond("""[{"sha": "0123456789abcdef"}]""", HttpStatusCode.OK)
                "/repos/someone/fork/zipball" ->
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://codeload.example.com/someone/fork/zip"))
                "/someone/fork/zip" -> respond(sourceZip(name = "Fork"), HttpStatusCode.OK)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val entry = assertIs<SourceResult.Installed>(m.addFromLink("https://github.com/someone/fork")).entry
        assertEquals("0123456", entry.version)
        assertEquals("Fork", entry.name)
    }

    @Test
    fun testAccessDeniedKeepsNoSource() = runBlocking {
        val m = manager { respond("", HttpStatusCode.Unauthorized) }
        val failed = assertIs<SourceResult.Failed>(m.addFromLink("liturgiahorarum://source?repo=owner/private&token=old"))
        assertEquals(PackageErrorKind.ACCESS_DENIED, failed.kind)
        assertTrue(m.sources().isEmpty())
        assertNull(secrets.get("token.github:owner/private"))
        assertEquals(ContentSource.Bundled, m.activeSource)
    }

    @Test
    fun testRemoveFallsBackToBundled() = runBlocking {
        val m = manager()
        val entry = assertIs<SourceResult.Installed>(m.importZip(writeTemp(sourceZip()))).entry
        m.remove(entry.source)
        assertEquals(ContentSource.Bundled, m.activeSource)
        assertTrue(m.sources().isEmpty())
        m.cleanUp()
        assertEquals(0, java.io.File(storage.packagesDirectory).listFiles()!!.count { it.name.startsWith("pkg-") })
    }

    @Test
    fun testRemoveFallsBackToTheRepositoryOfTheBundledPackage() = runBlocking {
        val m = manager()
        val origin = ContentSource.GitHubRepository("owner", "texts")
        settings.bundledOriginId = origin.id
        settings.sources.put(InstalledSource(origin, "Open texts", "1", "en", "pkg-bundled-1.db", null, 1L, null, null, null))
        val entry = assertIs<SourceResult.Installed>(m.importZip(writeTemp(sourceZip()))).entry

        m.remove(entry.source)
        assertEquals(origin, m.activeSource)
        assertFalse(m.showsBundled)

        m.remove(origin)
        assertEquals(ContentSource.Bundled, m.activeSource)
        assertTrue(m.showsBundled)
    }

    @Test
    fun testSourceLinks() {
        val repo = ContentSource.GitHubRepository("o", "r")
        assertEquals(SourceLink(repo, "t"), SourceLink.parse("liturgiahorarum://source?repo=o/r&token=t"))
        assertEquals(SourceLink(repo, null), SourceLink.parse("liturgiahorarum://source?repo=o%2Fr"))
        assertEquals(SourceLink(repo, null), SourceLink.parse("https://github.com/o/r.git"))
        assertEquals(SourceLink(repo, null), SourceLink.parse(" o/r "))
        assertNull(SourceLink.parse("https://example.com/o/r"))
        assertEquals("liturgiahorarum://source?repo=o/r&token=a%2Bb", SourceLink(repo, "a+b").toUri())
        assertEquals(repo, ContentSource.fromId(repo.id))
        assertEquals(ContentSource.ImportedFile("x"), ContentSource.fromId("file:x"))
        assertEquals(ContentSource.Bundled, ContentSource.fromId("github:bad"))
    }
}
