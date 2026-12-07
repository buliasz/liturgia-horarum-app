// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.tool

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.russhwolf.settings.PropertiesSettings
import io.github.buliasz.liturgiahorarum.db.AppDatabase
import io.github.buliasz.liturgiahorarum.shared.FeastInfo
import io.github.buliasz.liturgiahorarum.shared.LiturgyResult
import io.github.buliasz.liturgiahorarum.shared.LiturgyService
import io.github.buliasz.liturgiahorarum.shared.PlaceGroupIds
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import io.github.buliasz.liturgiahorarum.shared.calculateLiturgicalDayInfo
import io.github.buliasz.liturgiahorarum.shared.plusDays
import kotlinx.datetime.LocalDate
import java.io.File
import java.util.Properties

/**
 * Coverage of a compiled package: every hour of every day in a range of dates, with every celebration the
 * day offers, must be complete — no part replaced by the label `text.missing` and no day without texts.
 * The general calendar is used (all dioceses, no congregation).
 */
object Coverage {
    /** An hour of a day that is not complete. */
    data class Gap(val date: LocalDate, val office: String, val option: String, val problem: String) {
        override fun toString() = "$date $office [$option]: $problem"
    }

    private val offices = listOf(
        "Invitatory", "OfficeOfReadings", "MorningPrayer", "Terce", "Sext", "None", "EveningPrayer", "NightPrayer",
    )

    fun check(db: File, from: LocalDate, to: LocalDate): List<Gap> =
        JdbcSqliteDriver("jdbc:sqlite:${db.absolutePath}").use { driver ->
            val settings = SharedSettings(PropertiesSettings(Properties())).apply {
                diocese = PlaceGroupIds.ALL
                congregation = PlaceGroupIds.NONE
            }
            val service = LiturgyService(AppDatabase(driver), settings)
            val missing = service.label("text.missing").takeIf { it != "text.missing" && it.isNotBlank() }
            val gaps = mutableListOf<Gap>()
            var date = from
            while (date <= to) {
                for (office in offices) {
                    val options: List<FeastInfo?> = service.getAvailableFeastsFromSuffixedTables(office, date).ifEmpty { listOf(null) }
                    for (feast in options) {
                        val option = feast?.feastName ?: feast?.periodKey
                            ?: calculateLiturgicalDayInfo(date, office == "EveningPrayer" || office == "NightPrayer").liturgicalPeriodWeek
                        val problem = when (val result = generate(service, office, date, feast)) {
                            is LiturgyResult.Error -> "no texts"
                            is LiturgyResult.Success ->
                                if (missing != null && missing in result.html) "missing: ${missingParts(result.html, missing)}" else null
                            else -> "unexpected result"
                        }
                        if (problem != null) gaps += Gap(date, office, option, problem)
                    }
                }
                date = date.plusDays(1)
            }
            gaps
        }

    private fun generate(service: LiturgyService, office: String, date: LocalDate, feast: FeastInfo?): LiturgyResult {
        val formatted = service.formatDate(date)
        return when (office) {
            "Invitatory" -> service.generateInvitatory(date, formatted, feast)
            "OfficeOfReadings" -> service.generateOfficeOfReadings(date, formatted, feast)
            "MorningPrayer" -> service.generateMorningPrayer(date, formatted, feast)
            "EveningPrayer" -> service.generateEveningPrayer(date, formatted, feast)
            "NightPrayer" -> service.generateNightPrayer(date, formatted, feast)
            else -> service.generateMinorOffice(date, formatted, office, feast)
        }
    }

    /** The headings (red rubrics) right before each missing part, e.g. "Responsory, Prayer". */
    private fun missingParts(html: String, missing: String): String {
        val rubric = Regex("""<span class="red">([^<]*)</span>|<font color="red">([^<]*)</font>""")
        val parts = mutableListOf<String>()
        var i = html.indexOf(missing)
        while (i >= 0) {
            val before = rubric.findAll(html.substring(0, i)).lastOrNull()
            val heading = before?.let { (it.groupValues[1].ifEmpty { it.groupValues[2] }).trim() } ?: "?"
            // After the psalmody of the Office of Readings the last heading is the name of the last psalm.
            parts += if (heading.startsWith("Psalm") || heading.startsWith("Canticle")) "verse" else heading
            i = html.indexOf(missing, i + missing.length)
        }
        return parts.joinToString(", ")
    }

    /** Prints the gaps grouped by hour and missing parts, with the first dates of each group. */
    fun report(gaps: List<Gap>): String = buildString {
        val groups = gaps.groupBy { "${it.office}: ${it.problem}" }.toList().sortedByDescending { it.second.size }
        for ((key, list) in groups) {
            appendLine("${list.size}× $key")
            list.take(5).forEach { appendLine("    ${it.date} [${it.option}]") }
        }
        appendLine("${gaps.size} incomplete hour(s)")
    }
}
