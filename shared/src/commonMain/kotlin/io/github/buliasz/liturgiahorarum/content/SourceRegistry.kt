// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

import io.github.buliasz.liturgiahorarum.shared.ContentSource
import com.russhwolf.settings.Settings

/** A text source added to the app and the package installed from it. */
data class InstalledSource(
    val source: ContentSource,
    /** Package name from its PackInfo. */
    val name: String?,
    /** Installed version: release tag, commit, or the package's own version. */
    val version: String?,
    val language: String?,
    /** Database file of the installed package (in the packages directory); null for the bundled package. */
    val databaseFile: String?,
    /** The file replaced by the last update, kept until the next start. */
    val previousDatabaseFile: String?,
    val installedAtMillis: Long?,
    /** A newer version found by the last update check. */
    val availableVersion: String?,
    val lastCheckMillis: Long?,
    val etag: String?,
)

/** Persistent list of added text sources (the bundled one is always present and not stored). */
class SourceRegistry(private val settings: Settings) {

    private fun key(source: ContentSource, field: String) = "source.${source.id}.$field"

    private var ids: List<String>
        get() = settings.getString("sources", "").split('\n').filter { it.isNotEmpty() }
        set(value) = settings.putString("sources", value.joinToString("\n"))

    fun all(): List<InstalledSource> = ids.mapNotNull { ContentSource.parse(it) }.map { get(it) }

    fun contains(source: ContentSource): Boolean = source.id in ids

    fun get(source: ContentSource): InstalledSource = InstalledSource(
        source = source,
        name = settings.getStringOrNull(key(source, "name")),
        version = settings.getStringOrNull(key(source, "version")),
        language = settings.getStringOrNull(key(source, "language")),
        databaseFile = settings.getStringOrNull(key(source, "file")),
        previousDatabaseFile = settings.getStringOrNull(key(source, "previousFile")),
        installedAtMillis = settings.getLongOrNull(key(source, "installedAt")),
        availableVersion = settings.getStringOrNull(key(source, "availableVersion")),
        lastCheckMillis = settings.getLongOrNull(key(source, "lastCheck")),
        etag = settings.getStringOrNull(key(source, "etag")),
    )

    fun put(entry: InstalledSource) {
        val s = entry.source
        if (s.id !in ids) ids = ids + s.id
        putOrRemove(key(s, "name"), entry.name)
        putOrRemove(key(s, "version"), entry.version)
        putOrRemove(key(s, "language"), entry.language)
        putOrRemove(key(s, "file"), entry.databaseFile)
        putOrRemove(key(s, "previousFile"), entry.previousDatabaseFile)
        putOrRemove(key(s, "availableVersion"), entry.availableVersion)
        putOrRemove(key(s, "etag"), entry.etag)
        if (entry.installedAtMillis != null) settings.putLong(key(s, "installedAt"), entry.installedAtMillis)
        else settings.remove(key(s, "installedAt"))
        if (entry.lastCheckMillis != null) settings.putLong(key(s, "lastCheck"), entry.lastCheckMillis)
        else settings.remove(key(s, "lastCheck"))
    }

    fun remove(source: ContentSource) {
        ids = ids - source.id
        for (field in listOf("name", "version", "language", "file", "previousFile", "installedAt", "availableVersion", "lastCheck", "etag")) {
            settings.remove(key(source, field))
        }
    }

    /** Database files referenced by any source (current and previous). */
    fun referencedFiles(): Set<String> =
        all().flatMap { listOfNotNull(it.databaseFile, it.previousDatabaseFile) }.toSet()

    private fun putOrRemove(key: String, value: String?) {
        if (value != null) settings.putString(key, value) else settings.remove(key)
    }
}
