// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import okio.ByteString.Companion.encodeUtf8

/**
 * Names a text by its content, so that devices whose packages list the texts in another order mean the same one.
 * The hashes travel between devices: any change here makes the ones already sent unknown. For the same result on every
 * platform nothing depends on Unicode tables: letters and punctuation count as written, only markup and spaces do not.
 */
internal object TextHash {
    /** 48 bits: the hash is only compared with the few texts offered for one part of an hour. */
    private const val BYTES = 6

    /** Hash of the texts of one option (field → text): 8 characters of URL-safe Base64. Empty fields do not count. */
    fun of(texts: Map<String, String>): String =
        texts.mapValues { (_, text) -> plain(text) }.filterValues { it.isNotEmpty() }.entries.sortedBy { it.key }
            .joinToString("\n") { (field, text) -> "$field=$text" }
            .encodeUtf8().sha256().substring(0, BYTES).base64Url()

    /** [text] without tags, on one line, with single spaces. */
    internal fun plain(text: String): String = buildString {
        var space = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val tagEnd = if (c == '<' && text.getOrNull(i + 1).let { it != null && (it == '/' || it in 'a'..'z' || it in 'A'..'Z') }) text.indexOf('>', i) else -1
            when {
                tagEnd >= 0 -> { space = true; i = tagEnd + 1 }
                text.startsWith("&nbsp;", i) -> { space = true; i += "&nbsp;".length }
                c == ' ' || c == '\u00A0' || c in '\t'..'\r' -> { space = true; i++ }
                else -> {
                    if (space && isNotEmpty()) append(' ')
                    space = false
                    append(c)
                    i++
                }
            }
        }
    }}
