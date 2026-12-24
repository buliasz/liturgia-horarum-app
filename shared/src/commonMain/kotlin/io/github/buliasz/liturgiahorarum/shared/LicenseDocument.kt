// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

/**
 * The licence texts shipped with the app, in the order of the "Licences" page. The builds copy them from the root of
 * the repository and from `licenses/` to the directory `licenses` of the app. [title] is null for the notices, whose
 * title is translated.
 */
enum class LicenseDocument(val fileName: String, val title: String?) {
    NOTICE("NOTICE.txt", null),
    GPL("GPL-3.0.txt", "GNU General Public License 3.0"),
    APACHE("Apache-2.0.txt", "Apache License 2.0"),
    CC_BY_SA("CC-BY-SA-4.0.txt", "Creative Commons BY-SA 4.0");

    companion object {
        val all: List<LicenseDocument> = entries.toList()

        /** The paragraphs of a text wrapped at a fixed width, each in one line, so that it fits a narrow screen. */
        fun paragraphs(text: String): List<String> =
            text.replace("\r\n", "\n").split(Regex("\n[ \t]*\n"))
                .map { block ->
                    block.lines().map { it.trim() }
                        .filterNot { line -> line.isEmpty() || line.all { it == '=' } }
                        .joinToString(" ")
                }
                .filter { it.isNotEmpty() }
    }
}
