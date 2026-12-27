// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import com.russhwolf.settings.Settings
import kotlinx.datetime.LocalDate

/**
 * What the Hebdomadarz (the person who leads the prayer of a community) has chosen for one [element] of one [hour] of a day.
 *
 * [hour] is the name of the hour in the text packages (`morning-prayer`), [element] the part of the hour ([TextChoice.part]).
 * [value] is an identifier: for a text its [TextHash]. Null withdraws the choice: the default is back. Elements this version
 * does not know are kept and passed on, but not applied.
 *
 * [number] counts the changes: a new change gets a higher number than every change its author knows of. [time] is the author's
 * clock in seconds since 1970; it only decides between changes with the same number, so a wrong clock cannot
 * make an old change win over one that was made with knowledge of it.
 */
data class Arrangement(
    val date: LocalDate, val hour: String, val element: String, val value: String?, val number: Long, val time: Long,
) {
    init {
        require(isValid(hour, element, value, number, time)) { "Invalid arrangement" }
    }

    /** The place the choice is for: only one arrangement counts there. */
    internal val place: Triple<LocalDate, String, String> get() = Triple(date, hour, element)

    /** A total order: every device picks the same one of two changes, in whatever order they arrive. */
    fun isNewerThan(other: Arrangement): Boolean = compareValuesBy(this, other, { it.number }, { it.time }, { it.value }) > 0

    companion object {
        const val MAX_NUMBER = 999_999_999_999
        private const val MAX_TIME = 253_402_300_799 // the end of the year 9999
        private val name = Regex("[a-z0-9-]{1,40}")
        private val identifier = Regex("[A-Za-z0-9_.:/=+-]{1,64}")

        fun isValid(hour: String, element: String, value: String?, number: Long, time: Long): Boolean =
            name.matches(hour) && name.matches(element) && (value == null || identifier.matches(value)) &&
                number in 1..MAX_NUMBER && time in 0..MAX_TIME
    }
}

/** What a message with arrangements turned out to be. */
sealed class ArrangementMessage {
    /** The valid [arrangements]; [ignored] counts the entries that were not. */
    data class Read(val arrangements: List<Arrangement>, val ignored: Int) : ArrangementMessage()
    /** Written by a newer version of the app, in a format this one cannot read. */
    data object NewerFormat : ArrangementMessage()
    data object Malformed : ArrangementMessage()
}

/**
 * Arrangements as JSON, short because they travel over Bluetooth Low Energy:
 * `{"v":1,"days":{"2026-12-27":{"morning-prayer":{"hymn":["<value>",<number>,<time>]}}}}`, with `null` for a withdrawn value.
 * The same arrangements always give the same text. A reader skips what it does not know: further keys beside `days` and
 * further items at the end of an entry; [FORMAT] grows only when older versions must not read the message.
 */
object ArrangementJson {
    const val FORMAT = 1
    /** Longer messages are not read; [ArrangementStore.MAX_ENTRIES] of the longest entries fit in it. */
    const val MAX_LENGTH = 128 * 1024
    /** Deeper nesting than the format has could exhaust the stack of the parser. */
    private const val MAX_DEPTH = 10
    private val dateSyntax = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    /** Of several arrangements for one place the newest one is written. */
    fun write(arrangements: Collection<Arrangement>): String = buildString {
        append("{\"v\":$FORMAT,\"days\":{")
        // The values are identifiers without characters that JSON would escape.
        append(newest(arrangements).groupBy { it.date }.entries.joinToString(",") { (date, ofDay) ->
            "\"$date\":{" + ofDay.groupBy { it.hour }.entries.joinToString(",") { (hour, ofHour) ->
                "\"$hour\":{" + ofHour.joinToString(",") { a ->
                    "\"${a.element}\":[${a.value?.let { "\"$it\"" }},${a.number},${a.time}]"
                } + "}"
            } + "}"
        })
        append("}}")
    }

    fun read(json: String): ArrangementMessage {
        if (json.length > MAX_LENGTH || !json.trimStart().startsWith("{") || !hasSafeDepth(json)) return ArrangementMessage.Malformed
        val root = try {
            Yaml.default.parseToYamlNode(json) // JSON is a subset of YAML
        } catch (_: Exception) {
            return ArrangementMessage.Malformed
        }
        val format = root["v"].text()?.toIntOrNull() ?: return ArrangementMessage.Malformed
        if (format > FORMAT) return ArrangementMessage.NewerFormat
        val days = root["days"] as? YamlMap
        if (format < 1 || days == null) return ArrangementMessage.Malformed

        val found = mutableListOf<Arrangement>()
        var ignored = 0
        for ((day, hours) in days.entries) {
            val date = dateOf(day.content)
            if (date == null || hours !is YamlMap) { ignored++; continue }
            for ((hour, elements) in hours.entries) {
                if (elements !is YamlMap) { ignored++; continue }
                for ((element, entry) in elements.entries) {
                    val arrangement = arrangementOf(date, hour.content, element.content, entry)
                    if (arrangement != null) found += arrangement else ignored++
                }
            }
        }
        return ArrangementMessage.Read(found, ignored)
    }

    private fun arrangementOf(date: LocalDate, hour: String, element: String, entry: YamlNode): Arrangement? {
        val items = (entry as? YamlList)?.items ?: return null
        if (items.size < 3) return null
        val value = items[0].text()
        if (value == null && items[0] !is YamlNull) return null
        val number = items[1].text()?.toLongOrNull() ?: return null
        val time = items[2].text()?.toLongOrNull() ?: return null
        return if (Arrangement.isValid(hour, element, value, number, time)) Arrangement(date, hour, element, value, number, time) else null
    }

    private fun dateOf(text: String): LocalDate? = try {
        if (dateSyntax.matches(text)) LocalDate.parse(text) else null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Brackets inside of strings count too: the format has none there. */
    private fun hasSafeDepth(json: String): Boolean {
        var depth = 0
        for (c in json) when (c) {
            '{', '[' -> if (++depth > MAX_DEPTH) return false
            '}', ']' -> depth--
        }
        return true
    }

    private operator fun YamlNode.get(key: String): YamlNode? = (this as? YamlMap)?.entries?.entries?.firstOrNull { it.key.content == key }?.value

    private fun YamlNode?.text(): String? = (this as? YamlScalar)?.content
}

/** The newest arrangement for each place, by day, hour and element. */
internal fun newest(arrangements: Collection<Arrangement>): List<Arrangement> =
    arrangements.groupBy { it.place }.values.map { same -> same.reduce { a, b -> if (b.isNewerThan(a)) b else a } }
        .sortedWith(compareBy({ it.date }, { it.hour }, { it.element }))

/**
 * The arrangements of the community, received from the Hebdomadarz or made on this device by the Hebdomadarz. They are kept apart
 * from the user's own choices ([SharedSettings.getTextChoice]), which come first and which nothing here changes.
 * Kept in the settings, because the database of the texts is replaced with every update of a package.
 */
class ArrangementStore(private val settings: Settings) {
    private var cached: Pair<String, List<Arrangement>>? = null

    /** Everything stored, withdrawn choices included: this is also what a Hebdomadarz sends. */
    fun all(): List<Arrangement> {
        val stored = settings.getStringOrNull(KEY) ?: return emptyList()
        cached?.let { (text, arrangements) -> if (text == stored) return arrangements }
        val read = (ArrangementJson.read(stored) as? ArrangementMessage.Read)?.arrangements.orEmpty()
        cached = stored to read
        return read
    }

    /** The choices in force for [hour] of [date]. */
    fun of(date: LocalDate, hour: String): List<Arrangement> = all().filter { it.date == date && it.hour == hour && it.value != null }

    /**
     * Adds [received] arrangements; for each place the newest one stays. Days before yesterday and days too far ahead are
     * left out. Returns the arrangements that changed something, for a page that is open.
     */
    fun merge(received: Collection<Arrangement>, today: LocalDate): List<Arrangement> {
        val days = today.plusDays(-1)..today.plusDays(DAYS_AHEAD)
        val before = all()
        val after = newest(before + received).filter { it.date in days }.take(MAX_ENTRIES)
        if (after != before) settings.putString(KEY, ArrangementJson.write(after))
        return after - before.toSet()
    }

    /** A choice of the Hebdomadarz on this device; a null [value] withdraws it. [now]: seconds since 1970. */
    fun arrange(date: LocalDate, hour: String, element: String, value: String?, now: Long, today: LocalDate): Arrangement {
        val number = ((all().maxOfOrNull { it.number } ?: 0) + 1).coerceAtMost(Arrangement.MAX_NUMBER)
        return Arrangement(date, hour, element, value, number, now).also { merge(listOf(it), today) }
    }

    /** Forgets all arrangements, for example those of a community the user has left. */
    fun clear() = settings.remove(KEY)

    companion object {
        private const val KEY = "hebdomadarz.arrangements"
        /** The Hebdomadarz sends today and 7 days; the rest allows for clocks and time zones that differ. */
        const val DAYS_AHEAD = 14
        /** Far more than the choices of all these days; the limit is for faulty devices. */
        const val MAX_ENTRIES = 500
    }
}
