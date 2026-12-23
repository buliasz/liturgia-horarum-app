// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

/**
 * Texts produced by the shared code, in Polish or English. Interface texts (errors, font names) use
 * [uiLanguage]; texts that become part of an office or an EPUB file use the language of the content package.
 */
object SharedText {
    /** Language of the app interface ("pl", "en"), set by the platform at startup. */
    var uiLanguage: String = "en"

    fun isPolish(language: String?): Boolean = language?.lowercase()?.startsWith("pl") == true

    private val pl: Boolean get() = isPolish(uiLanguage)

    fun noDataForDate(date: String): String = if (pl) "Brak danych dla daty $date" else "No texts for $date"

    val endDateBeforeStart: String
        get() = if (pl) "Data końcowa nie może być wcześniejsza niż początkowa." else "The end date cannot be earlier than the start date."

    /** Beginning of the names of exported EPUB files. */
    val epubFilePrefix: String get() = if (pl) "Brewiarz" else "Breviary"

    val officeGenerationFailed: String
        get() = if (pl) "Nie udało się przygotować oficjum." else "Could not prepare the office."

    /** Title of an EPUB file with the offices from [start] to [end] (null for one day), in [language]. */
    fun epubTitle(start: String, end: String?, language: String?): String = if (isPolish(language)) {
        if (end == null) "Brewiarz na $start" else "Brewiarz od $start do $end"
    } else {
        if (end == null) "Liturgy of the Hours for $start" else "Liturgy of the Hours from $start to $end"
    }

    /** The options of a memorial that are not a Common, in the [language] of the texts. */
    fun weekdayText(language: String?): String = if (isPolish(language)) "Dzień powszedni" else "Weekday"

    /** Tells apart the hymns that begin with the same words: "st. 2: <line>". */
    fun stanzaText(language: String?, stanza: Int, line: String): String = if (isPolish(language)) "zwr. $stanza: $line" else "st. $stanza: $line"

    fun memorialText(language: String?): String = if (isPolish(language)) "Tekst podany we wspomnieniu" else "Text given in the memorial"

    fun fontName(font: AppFont): String = when (font) {
        AppFont.SYSTEM -> if (pl) "Domyślna (systemowa)" else "Default (system)"
        AppFont.SERIF -> if (pl) "Szeryfowa (Serif)" else "Serif"
        AppFont.SANS_SERIF -> if (pl) "Bezszeryfowa (Sans-serif)" else "Sans-serif"
        AppFont.ROUNDED -> if (pl) "Zaokrąglona (Rounded)" else "Rounded"
        AppFont.MONOSPACE -> if (pl) "O stałej szerokości (Monospace)" else "Monospace"
    }
}
