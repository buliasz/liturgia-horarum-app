// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/**
 * A prayer the user can be reminded of. Only one of the daytime prayers is said each day, so they share one
 * reminder; the invitatory belongs to the first prayer of the day and has none.
 */
enum class PrayerReminder(val id: String, /** Time proposed when the reminder is switched on. */ val defaultMinutes: Int) {
    OFFICE_OF_READINGS("OfficeOfReadings", 6 * 60 + 30),
    MORNING_PRAYER("MorningPrayer", 7 * 60),
    DAYTIME_PRAYER("DaytimePrayer", 12 * 60),
    EVENING_PRAYER("EveningPrayer", 18 * 60),
    NIGHT_PRAYER("NightPrayer", 21 * 60);

    companion object {
        const val MINUTES_PER_DAY = 24 * 60

        fun fromId(id: String?): PrayerReminder? = entries.firstOrNull { it.id == id }

        /** The first moment after [now] when the clock in [timeZone] shows [minutes] after midnight. */
        fun nextOccurrence(minutes: Int, now: Instant, timeZone: TimeZone): Instant {
            val time = LocalTime(minutes / 60, minutes % 60)
            val today = now.toLocalDateTime(timeZone).date
            val candidate = LocalDateTime(today, time).toInstant(timeZone)
            if (candidate > now) return candidate
            return LocalDateTime(today.plus(1, DateTimeUnit.DAY), time).toInstant(timeZone)
        }
    }
}
