// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrayerReminderTest {
    private val warsaw = TimeZone.of("Europe/Warsaw")

    private fun next(minutes: Int, now: String) =
        PrayerReminder.nextOccurrence(minutes, Instant.parse(now), warsaw).toString()

    @Test
    fun testRemindersAreOffByDefault() {
        val settings = SharedSettings(FakeSettings())
        assertTrue(settings.activeReminders().isEmpty())
        settings.remindersEnabled = true
        assertTrue(settings.activeReminders().isEmpty())
    }

    @Test
    fun testOnlyChosenPrayersAreActive() {
        val settings = SharedSettings(FakeSettings())
        settings.remindersEnabled = true
        settings.setReminderMinutes(PrayerReminder.DAYTIME_PRAYER, 15 * 60)
        settings.setReminderMinutes(PrayerReminder.NIGHT_PRAYER, 0)
        assertEquals(
            mapOf(PrayerReminder.DAYTIME_PRAYER to 15 * 60, PrayerReminder.NIGHT_PRAYER to 0),
            settings.activeReminders()
        )
        settings.setReminderMinutes(PrayerReminder.NIGHT_PRAYER, null)
        assertNull(settings.getReminderMinutes(PrayerReminder.NIGHT_PRAYER))
        settings.remindersEnabled = false
        assertTrue(settings.activeReminders().isEmpty())
        assertEquals(15 * 60, settings.getReminderMinutes(PrayerReminder.DAYTIME_PRAYER))
    }

    @Test
    fun testNextOccurrenceIsTodayOrTomorrow() {
        assertEquals("2026-12-20T11:00:00Z", next(12 * 60, "2026-12-20T10:59:59Z"))
        assertEquals("2026-12-21T11:00:00Z", next(12 * 60, "2026-12-20T11:00:00Z"))
    }

    @Test
    fun testNextOccurrenceKeepsTheClockTimeOverDaylightSaving() {
        // 2027-03-28: the clocks in Poland go from 2:00 to 3:00.
        assertEquals("2027-03-28T05:00:00Z", next(7 * 60, "2027-03-27T06:00:00Z"))
        // 2027-10-31: back from 3:00 to 2:00.
        assertEquals("2027-10-31T06:00:00Z", next(7 * 60, "2027-10-30T05:00:00Z"))
    }
}
