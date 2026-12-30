// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

/** Newest version of the content package schema (AppDatabase.sq) this build of the app understands. */
const val CONTENT_SCHEMA_VERSION = 3

/** The schema since which the texts of a celebration may be references to the Commons (`@common <id> <number>`). */
const val COMMON_REFERENCES_SCHEMA_VERSION = 2

/** The schema since which the calendar rules may be those of [FeastRules.needsCalendarRulesSchema]. */
const val CALENDAR_RULES_SCHEMA_VERSION = 3

/** Whether this build reads packages of schema [version] (null: the package does not say). */
fun isSupportedSchema(version: Int?): Boolean = version == null || version in 1..CONTENT_SCHEMA_VERSION

/** Where a content package (texts, calendars, labels, rules) comes from. */
sealed class ContentSource(val id: String) {
    /** Package shipped inside the app. */
    data object Bundled : ContentSource("bundled")

    /**
     * A text repository on GitHub: the `.zip` package of its latest release or, when it has no releases,
     * the Markdown/YAML sources of its default branch (compiled on the device).
     */
    data class GitHubRepository(val owner: String, val repo: String) : ContentSource("github:$owner/$repo") {
        val slug: String get() = "$owner/$repo"
    }

    /** A package imported from a `.zip` file; [key] is the package id. */
    data class ImportedFile(val key: String) : ContentSource("file:$key")

    companion object {
        private val repoPart = Regex("[A-Za-z0-9_.-]+")

        fun fromId(id: String?): ContentSource = parse(id) ?: Bundled

        fun parse(id: String?): ContentSource? = when {
            id == null -> null
            id == Bundled.id -> Bundled
            id.startsWith("github:") -> id.removePrefix("github:").split('/').takeIf {
                it.size == 2 && it.all { part -> repoPart.matches(part) }
            }?.let { GitHubRepository(it[0], it[1]) }
            id.startsWith("file:") && id.length > 5 -> ImportedFile(id.removePrefix("file:"))
            else -> null
        }
    }
}

/**
 * A link that adds a text source: `liturgiahorarum://source?repo=<owner>/<name>[&token=<token>]`
 * (from a QR code or a deep link), a GitHub address `https://github.com/<owner>/<name>`, or just `<owner>/<name>`.
 */
data class SourceLink(val source: ContentSource.GitHubRepository, val token: String?) {
    /** The link in its canonical form (what a QR code should contain). */
    fun toUri(): String = "$SCHEME://source?repo=${source.slug}" + (token?.let { "&token=${encode(it)}" } ?: "")

    companion object {
        const val SCHEME = "liturgiahorarum"
        private val slug = Regex("([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)")

        fun parse(text: String): SourceLink? {
            val t = text.trim()
            if (t.startsWith("$SCHEME://", ignoreCase = true)) {
                val rest = t.substringAfter("://")
                val host = rest.substringBefore('?').trimEnd('/')
                if (!host.equals("source", true)) return null
                val params = rest.substringAfter('?', "").split('&').filter { '=' in it }
                    .associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=')) }
                val repo = params["repo"] ?: return null
                return fromSlug(repo, params["token"]?.takeIf { it.isNotBlank() })
            }
            val path = t.removePrefix("https://").removePrefix("http://").removePrefix("www.")
            if (path.startsWith("github.com/", ignoreCase = true)) {
                val parts = path.substringAfter('/').substringBefore('?').substringBefore('#').split('/')
                if (parts.size < 2) return null
                return fromSlug("${parts[0]}/${parts[1].removeSuffix(".git")}", null)
            }
            return fromSlug(t, null)
        }

        private fun fromSlug(text: String, token: String?): SourceLink? {
            val m = slug.matchEntire(text.trim()) ?: return null
            return SourceLink(ContentSource.GitHubRepository(m.groupValues[1], m.groupValues[2]), token)
        }

        private fun decode(s: String): String {
            val bytes = mutableListOf<Byte>()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%' && i + 2 <= s.lastIndex) {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) { bytes += v.toByte(); i += 3; continue }
                }
                if (c == '+') bytes += ' '.code.toByte() else c.toString().encodeToByteArray().forEach { bytes += it }
                i++
            }
            return bytes.toByteArray().decodeToString()
        }

        private fun encode(s: String): String = buildString {
            for (b in s.encodeToByteArray()) {
                val c = b.toInt() and 0xff
                if (c.toChar().isLetterOrDigit() && c < 128 || c.toChar() in "-_.~") append(c.toChar())
                else append('%').append(c.toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
}

/** True when two package versions name the same release (`v1.2` and `1.2` do). */
fun sameVersion(a: String?, b: String?): Boolean =
    a != null && b != null && a.removePrefix("v").removePrefix("V") == b.removePrefix("v").removePrefix("V")

/** Keys of the PackInfo table. */
object PackInfoKeys {
    const val PACKAGE_ID = "package.id"
    const val PACKAGE_NAME = "package.name"
    const val PACKAGE_VERSION = "package.version"
    const val LANGUAGE = "package.language"
    const val SCHEMA_VERSION = "schema.version"
    /** GitHub repository (`owner/name`) whose releases update the package (the bundled package acts as installed from it). */
    const val REPOSITORY = "package.repository"
    const val LAST_SUNDAY_OF_OCTOBER_FERIA_PLACE = "last-sunday-of-october.feria-place"
    /** Engine that reads the package ([PackageEngine]); missing in packages of the Liturgy of the Hours. */
    const val ENGINE = "package.engine"
    /** Languages of a multilingual package, comma-separated (manifest.yaml: a list). */
    const val LANGUAGES = "package.languages"
}

/** Engines that read content packages, named by `package.engine` in the manifest. */
object PackageEngine {
    /** The Liturgy of the Hours (LiturgyService); the default when the manifest names no engine. */
    const val LITURGY_OF_THE_HOURS = "liturgia-horarum"
    /** Breviarium Romanum according to the rubrics of 1960 (data files of Divinum Officium). */
    const val RUBRICS_1962 = "rubrics-1962"

    /** The engine named in a manifest.yaml, by a plain look-up of its key. */
    fun fromManifest(text: String): String =
        Regex("""^\s*"?${Regex.escape(PackInfoKeys.ENGINE)}"?\s*:\s*"?([\w.-]+)"?""", RegexOption.MULTILINE)
            .find(text)?.groupValues?.get(1) ?: LITURGY_OF_THE_HOURS
}

/** Metadata of a content package, read from its PackInfo table. */
data class ContentPackageInfo(
    val id: String?,
    val name: String?,
    val version: String?,
    val language: String?,
    val schemaVersion: Int?,
    val engine: String = PackageEngine.LITURGY_OF_THE_HOURS,
) {
    val isSupported: Boolean get() = isSupportedSchema(schemaVersion)
}
