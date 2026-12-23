// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import io.github.buliasz.liturgiahorarum.shared.ContentSource
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import io.github.buliasz.liturgiahorarum.shared.SourceLink
import io.github.buliasz.liturgiahorarum.shared.sameVersion
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import okio.FileSystem
import okio.Path.Companion.toPath

/** Result of an operation on text sources; never thrown across the API (safe to call from Swift). */
sealed class SourceResult {
    data class Installed(val entry: InstalledSource) : SourceResult()
    data class UpdateAvailable(val entry: InstalledSource, val version: String) : SourceResult()
    data class UpToDate(val entry: InstalledSource) : SourceResult()
    data class Failed(val kind: PackageErrorKind, val detail: String?) : SourceResult()
}

/**
 * Adds, updates, activates and removes text sources. The active source is opened by `openContentDatabase`;
 * after [activate] or an update of the active source the app reopens its database.
 */
class ContentPackageManager(
    private val storage: PackageStorage,
    private val settings: SharedSettings,
    private val secrets: SecretStore,
    private val http: HttpClient = defaultHttpClient(),
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val apiBase: String = "https://api.github.com",
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    /** For Swift, which does not see Kotlin default arguments. */
    constructor(storage: PackageStorage, settings: SharedSettings, secrets: SecretStore) :
        this(storage, settings, secrets, defaultHttpClient())

    private val registry get() = settings.sources
    private val installer = PackageInstaller(storage, fileSystem)
    private val github by lazy { GitHubClient(http, apiBase) }

    val activeSource: ContentSource get() = ContentSource.fromId(settings.contentSourceId)

    /** Added sources (without the bundled one). */
    fun sources(): List<InstalledSource> = registry.all()

    /**
     * Whether the list of sources shows the bundled package: not when it is registered as installed from its
     * repository (which the list shows instead), unless it is the active one.
     */
    val showsBundled: Boolean
        get() = activeSource == ContentSource.Bundled ||
            registeredBundled == null

    /** The repository source the bundled package is registered as, while it is on the list. */
    private val registeredBundled: ContentSource?
        get() = settings.bundledOriginId?.let { ContentSource.parse(it) }?.takeIf { registry.contains(it) }

    fun activate(source: ContentSource) {
        settings.contentSourceId = source.id
    }

    /**
     * Removes an added source and its files. If it was the active one, the bundled package becomes active: as the
     * source of its repository, which gets updates, when that one is on the list.
     */
    fun remove(source: ContentSource) {
        if (source == ContentSource.Bundled) return
        val wasActive = activeSource == source
        registry.remove(source)
        if (wasActive) activate(registeredBundled ?: ContentSource.Bundled)
        secrets.put(tokenKey(source), null)
        // Files are deleted by cleanUp() at the next start, when no database is open.
    }

    /** Deletes package files no source refers to. Call at start, before the active database is opened. */
    fun cleanUp() = cleanUpPackageFiles(storage, registry, fileSystem)

    /** Imports a `.zip` package file (compiled or sources) and activates it. */
    suspend fun importZip(zipPath: String): SourceResult = guarded {
        val stamp = now()
        val installed = installer.install(zipPath.toPath(), "file", stamp)
        val key = installed.info.id?.takeIf { it.isNotBlank() } ?: "import-$stamp"
        val source = ContentSource.ImportedFile(key)
        val entry = store(source, installed, version = installed.info.version ?: formatStamp(stamp), etag = null)
        activate(source)
        SourceResult.Installed(entry)
    }

    /** Adds a GitHub text repository from a link (QR code, deep link, address), installs and activates it. */
    suspend fun addFromLink(link: String): SourceResult {
        val parsed = SourceLink.parse(link) ?: return SourceResult.Failed(PackageErrorKind.NOT_FOUND, link)
        return add(parsed)
    }

    suspend fun add(link: SourceLink): SourceResult = guarded {
        val source = link.source
        val previousToken = secrets.get(tokenKey(source))
        if (link.token != null) secrets.put(tokenKey(source), link.token)
        try {
            val result = installRemote(source, etag = null, forceDownload = true)
            if (result is SourceResult.Installed) activate(source)
            result
        } catch (e: Throwable) {
            if (!registry.contains(source)) secrets.put(tokenKey(source), previousToken)
            throw e
        }
    }

    /**
     * Checks a GitHub source for a newer version (at most every [minIntervalMillis] unless 0).
     * Returns [SourceResult.UpdateAvailable] when there is one; nothing is downloaded.
     */
    suspend fun checkForUpdate(source: ContentSource, minIntervalMillis: Long = 0): SourceResult = guarded {
        val gh = source as? ContentSource.GitHubRepository ?: return@guarded SourceResult.UpToDate(registry.get(source))
        val entry = registry.get(gh)
        val last = entry.lastCheckMillis
        if (minIntervalMillis > 0 && last != null && now() - last < minIntervalMillis) {
            return@guarded entry.availableVersion?.let { SourceResult.UpdateAvailable(entry, it) } ?: SourceResult.UpToDate(entry)
        }
        when (val remote = github.check(gh, secrets.get(tokenKey(gh)), entry.etag)) {
            RemoteCheck.NotModified -> {
                val updated = entry.copy(lastCheckMillis = now())
                registry.put(updated)
                updated.availableVersion?.let { SourceResult.UpdateAvailable(updated, it) } ?: SourceResult.UpToDate(updated)
            }
            is RemoteCheck.Available -> {
                val newer = remote.version.takeIf { !sameVersion(it, entry.version) }
                val updated = entry.copy(availableVersion = newer, lastCheckMillis = now(), etag = remote.etag)
                registry.put(updated)
                if (newer != null) SourceResult.UpdateAvailable(updated, newer) else SourceResult.UpToDate(updated)
            }
        }
    }

    /** Downloads and installs the newest version of a GitHub source. */
    suspend fun update(source: ContentSource): SourceResult = guarded {
        val gh = source as? ContentSource.GitHubRepository ?: return@guarded SourceResult.UpToDate(registry.get(source))
        installRemote(gh, etag = null, forceDownload = false)
    }

    private suspend fun installRemote(source: ContentSource.GitHubRepository, etag: String?, forceDownload: Boolean): SourceResult {
        val token = secrets.get(tokenKey(source))
        val remote = github.check(source, token, etag) as? RemoteCheck.Available
            ?: return SourceResult.UpToDate(registry.get(source))
        val current = registry.get(source)
        if (!forceDownload && registry.contains(source) && sameVersion(current.version, remote.version) && current.databaseFile != null) {
            val updated = current.copy(availableVersion = null, lastCheckMillis = now(), etag = remote.etag)
            registry.put(updated)
            return SourceResult.UpToDate(updated)
        }
        val tmpDir = storage.temporaryDirectory.toPath()
        fileSystem.createDirectories(tmpDir)
        val zip = tmpDir / "download-${now()}.zip"
        try {
            github.download(remote, token, zip, fileSystem)
            val installed = withContext(Dispatchers.Default) { installer.install(zip, source.id, now()) }
            return SourceResult.Installed(store(source, installed, remote.version, remote.etag))
        } finally {
            fileSystem.delete(zip, mustExist = false)
        }
    }

    private fun store(source: ContentSource, installed: PackageInstaller.Installed, version: String, etag: String?): InstalledSource {
        val old = if (registry.contains(source)) registry.get(source) else null
        val entry = InstalledSource(
            source = source,
            name = installed.info.name,
            version = version,
            language = installed.info.language,
            databaseFile = installed.databaseFile,
            previousDatabaseFile = old?.databaseFile,
            installedAtMillis = now(),
            availableVersion = null,
            lastCheckMillis = now(),
            etag = etag,
        )
        registry.put(entry)
        return entry
    }

    private suspend fun guarded(block: suspend () -> SourceResult): SourceResult = try {
        withContext(Dispatchers.Default) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: PackageException) {
        SourceResult.Failed(e.kind, e.detail)
    } catch (e: Throwable) {
        SourceResult.Failed(PackageErrorKind.STORAGE, e.message)
    }

    private fun formatStamp(millis: Long): String =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()

    companion object {
        fun tokenKey(source: ContentSource) = "token.${source.id}"

        fun defaultHttpClient(): HttpClient = HttpClient {
            followRedirects = false
            expectSuccess = false
        }
    }
}

/**
 * Deletes package database files that no source refers to (removed sources, replaced versions).
 * Must run before any package database is opened.
 */
fun cleanUpPackageFiles(storage: PackageStorage, registry: SourceRegistry, fileSystem: FileSystem = FileSystem.SYSTEM) {
    val keep = registry.all().mapNotNull { it.databaseFile }.toSet()
    val entries = fileSystem.listOrNull(storage.packagesDirectory.toPath()) ?: return
    for (path in entries) {
        val base = path.name.removeSuffix("-wal").removeSuffix("-shm").removeSuffix("-journal")
        if (base.startsWith("pkg-") && base.endsWith(".db") && base !in keep) {
            fileSystem.delete(path, mustExist = false)
        }
    }
    for (entry in registry.all()) {
        if (entry.previousDatabaseFile != null) registry.put(entry.copy(previousDatabaseFile = null))
    }
}
