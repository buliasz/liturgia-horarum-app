// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.content

/**
 * Light text markup of the source format, decoded into the HTML fragments stored in the content database.
 *
 * Inline (all fields): `{X}` red text, `**X**` bold, `//X//` italic, `\` line break; other HTML is kept as is.
 *
 * Field modes:
 * - [FieldMode.VERSE] psalms and canticles: one verse per line, a 2-space indent marks an indented verse.
 * - [FieldMode.STANZA] hymns: one line per line.
 * - [FieldMode.PARAGRAPHS] long readings: paragraphs separated by a blank line.
 * - [FieldMode.INLINE] everything else.
 *
 * In verse and stanza modes a blank line ends a stanza; the last line of a field always ends one.
 * Variants of a field (alternatives the user can choose from) are separated by a line containing only `|`.
 * A field written inside a ` ```surowy ` fence is decoded with the inline rules only, keeping its exact form.
 */
enum class FieldMode { VERSE, STANZA, PARAGRAPHS, INLINE }

object Markup {
    const val RAW_OPEN = "```surowy\n"
    const val RAW_CLOSE = "\n```"
    const val VARIANT_SEPARATOR = "\n|\n"

    private const val RED_OPEN = "<span class=\"red\">"
    private const val RED_CLOSE = "</span>"
    private val bigReadingText = Regex("big_reading_\\d__text")

    fun modeOf(column: String): FieldMode = when {
        column.endsWith("psalm_text") -> FieldMode.VERSE
        column == "hymn" -> FieldMode.STANZA
        bigReadingText.matches(column) -> FieldMode.PARAGRAPHS
        else -> FieldMode.INLINE
    }

    /** Decodes the body of a field (as written in a source file, without surrounding blank lines). */
    fun decodeField(text: String, mode: FieldMode): String {
        if (text.isEmpty()) return ""
        if (text.startsWith(RAW_OPEN) && text.endsWith(RAW_CLOSE)) {
            return inline(text.substring(RAW_OPEN.length, text.length - RAW_CLOSE.length))
        }
        return text.split(VARIANT_SEPARATOR).joinToString("|") { part ->
            if (part.isEmpty()) "" else when (mode) {
                FieldMode.VERSE -> block(part) { indent -> if (indent.isEmpty()) "<div class=nwc>" else "<div class=wci>" }
                FieldMode.STANZA -> block(part) { indent -> "<div>$indent" }
                FieldMode.PARAGRAPHS -> paragraphs(part)
                FieldMode.INLINE -> inline(part)
            }
        }
    }

    fun inline(text: String): String {
        val out = StringBuilder(text.length + 32)
        var bold = false
        var italic = false
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("**", i) -> { out.append(if (bold) "</b>" else "<b>"); bold = !bold; i += 2 }
                text.startsWith("//", i) -> { out.append(if (italic) "</i>" else "<i>"); italic = !italic; i += 2 }
                else -> {
                    when (val ch = text[i]) {
                        '{' -> out.append(RED_OPEN)
                        '}' -> out.append(RED_CLOSE)
                        '\\' -> out.append("<br/>")
                        else -> out.append(ch)
                    }
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun block(text: String, open: (indent: String) -> String): String {
        val lines = text.split('\n')
        return lines.mapIndexed { n, line ->
            if (line.isEmpty()) {
                ""
            } else {
                val indent = if (line.startsWith("  ")) "  " else ""
                val stanzaEnd = n == lines.lastIndex || lines[n + 1].isEmpty()
                open(indent) + inline(line.substring(indent.length)) + "<br/>" + (if (stanzaEnd) "<br/>" else "") + "</div>"
            }
        }.joinToString("\n")
    }

    private fun paragraphs(text: String): String {
        val paras = text.split("\n\n")
        return paras.mapIndexed { n, p ->
            "<div>\n" + inline(p) + (if (n == paras.lastIndex) "<br/></div>" else "\n<br/></div>")
        }.joinToString("\n\n")
    }
}
