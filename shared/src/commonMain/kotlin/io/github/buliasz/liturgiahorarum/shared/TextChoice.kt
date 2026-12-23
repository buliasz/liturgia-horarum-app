// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import kotlinx.datetime.LocalDate

/**
 * One of the texts the user may take for a part of an hour. The [id] is the same on every device with the same texts:
 * `common:<id of the Common>`, [WEEKDAY] or [MEMORIAL], followed by `/2`, `/3`… for the further texts of the same source.
 * [name] is the source; when it has more texts, it is the heading of the group and [title] tells the text.
 */
internal data class TextOption(val id: String, val name: String, val texts: Map<String, String>, val title: String? = null) {
    /** Position of the text in its source, from 1. */
    val number: Int get() = id.substringAfter('/', "1").toInt()

    companion object {
        const val COMMON_PREFIX = "common:"
        const val WEEKDAY = "weekday"
        /** The text given in the memorial, when it differs from the text its Common has in the season. */
        const val MEMORIAL = "memorial"
    }
}

/** A part of an hour of a memorial with its [options]; [key] is the name under which the settings keep the choice. */
internal data class TextChoice(val key: String, val element: CommonElement, val options: List<TextOption>, val selected: Int) {
    /** Class of the parts of the page that belong to the option number [index]. */
    fun cssClass(index: Int) = "choice-${element.id}-$index"

    companion object {
        const val KEY_PREFIX = "text_choice_"

        /** A choice counts for one part of one hour of one celebration on one day. */
        fun key(date: LocalDate, hour: String, place: String?, name: String, element: CommonElement) =
            "$KEY_PREFIX${date}_${hour}_${element.id}_${place.orEmpty()}_$name"
    }
}

/** Names of texts that begin with the same words: they are told apart by the first line that differs. */
internal object TextTitles {
    /** [stanza] is null in a text without numbered stanzas. */
    data class Difference(val stanza: Int?, val line: String)

    private data class Line(val stanza: Int?, val text: String)

    private val lineBreak = Regex("<br\\s*/?>|</(?:div|p)>|\n", RegexOption.IGNORE_CASE)
    private val stanzaNumber = Regex("^(\\d+)[.\\s]*")

    private fun linesOf(html: String): List<Line> {
        var stanza: Int? = null
        return html.split(lineBreak).mapNotNull { raw ->
            val line = raw.replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ").replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()
            val number = stanzaNumber.find(line)
            if (number != null) stanza = number.groupValues[1].toIntOrNull()
            line.substring(number?.value?.length ?: 0).takeIf { it.isNotEmpty() }?.let { Line(stanza, it) }
        }
    }

    /** For each of [texts] the line at the first place where all differ, or else where any does; null when a text ends before it. */
    fun differences(texts: List<String>): List<Difference?> {
        val all = texts.map(::linesOf)
        fun distinct(i: Int) = all.map { it.getOrNull(i)?.text }.toSet().size
        val places = 0 until (all.maxOfOrNull { it.size } ?: 0)
        val place = places.firstOrNull { distinct(it) == texts.size } ?: places.firstOrNull { distinct(it) > 1 } ?: return texts.map { null }
        return all.map { lines -> lines.getOrNull(place)?.let { Difference(it.stanza, it.text) } }
    }
}
