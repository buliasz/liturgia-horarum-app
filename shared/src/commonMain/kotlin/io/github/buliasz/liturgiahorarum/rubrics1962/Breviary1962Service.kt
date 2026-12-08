// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.rubrics1962

import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.shared.LiturgyResult
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import io.github.buliasz.liturgiahorarum.shared.headerDay
import io.github.buliasz.liturgiahorarum.shared.headerNight
import io.github.buliasz.liturgiahorarum.shared.xhtmlFooter
import io.github.buliasz.liturgiahorarum.shared.xhtmlHeader
import kotlinx.datetime.LocalDate

/** The office of a day as the main screen shows it: its name and class, and its commemorations. */
data class Office1962(val headline: String, val commemorations: List<String>)

/**
 * The Breviarium Romanum 1962 for the screens of the app: the office of a day and the text of its hours, as HTML
 * for the text viewer. Reads the data files of a package whose engine is `rubrics-1962`.
 */
class Breviary1962Service(database: AppDatabase, private val settings: SharedSettings) {
    private val calendar = Breviary1962Calendar(DatabaseDoData(database))

    /** The hours in their order. */
    val hours: List<Hour1962> = Hour1962.entries

    /** The office of [date] and the commemorations at Lauds. */
    fun office(date: LocalDate): Office1962 {
        val ordo = calendar.ordo(date.year, date.monthNumber, date.dayOfMonth)
        val commemorations = ordo.laudsCommemorations.map { calendar.officeName(it) }.filter { it.isNotEmpty() }
        return Office1962(ordo.headline, commemorations)
    }

    /** The text of [hour] on [date] as an HTML document. */
    fun generate(date: LocalDate, hour: Hour1962): LiturgyResult = try {
        val text = calendar.hour(date.year, date.monthNumber, date.dayOfMonth, hour)
        LiturgyResult.Success(html(text))
    } catch (e: Exception) {
        LiturgyResult.Error(e.message ?: e.toString())
    }

    private fun html(text: HourText): String {
        val body = text.parts.joinToString("\n") { "<div class=\"cell\">${it.trim()}</div>" }
        val theme = if (settings.isNightMode) headerNight else headerDay
        val fontCss = settings.currentAppFont.fontFamilyCss
        val style = "  <style>body, p, div, span, font { font-family: $fontCss; }\n$CSS</style>\n"
        return xhtmlHeader + style + theme + body + xhtmlFooter
    }

    private companion object {
        /** The styles of Divinum Officium (horas.setup): red rubrics, large red titles and initials. */
        const val CSS = """
  div.cell { margin-bottom: 1em }
  font.red { color: red; font-style: italic }
  font.large { color: red; font-style: italic; font-weight: bold; font-size: 1.2em }
  font.initiale { color: red; font-style: italic; font-weight: bold; font-size: 1.5em }
  font.small { color: red; font-size: 0.8em }
  font.smallblack { font-size: 0.85em }
  font.italic { font-style: italic }
  font.cross { color: red }
  span.nigra { color: inherit; font-style: normal }
"""
    }
}
