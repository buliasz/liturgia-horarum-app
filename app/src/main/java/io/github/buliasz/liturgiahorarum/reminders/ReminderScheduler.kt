// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.russhwolf.settings.SharedPreferencesSettings
import io.github.buliasz.liturgiahorarum.R
import io.github.buliasz.liturgiahorarum.shared.PrayerReminder
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone

/** Prayer reminders: one alarm for each chosen prayer; [ReminderReceiver] shows it and sets the next day's one. */
object ReminderScheduler {
    const val CHANNEL_ID = "prayer_reminders"
    const val ACTION_REMIND = "io.github.buliasz.liturgiahorarum.REMIND"
    const val EXTRA_REMINDER = "reminder"

    fun openSettings(context: Context) =
        SharedSettings(SharedPreferencesSettings(context.getSharedPreferences("settings", Context.MODE_PRIVATE)))

    /** Sets the alarms of the chosen reminders and cancels the others. */
    fun scheduleAll(context: Context, settings: SharedSettings = openSettings(context)) {
        val active = settings.activeReminders()
        if (active.isNotEmpty()) createChannel(context)
        PrayerReminder.entries.forEach { schedule(context, it, active[it]) }
    }

    fun schedule(context: Context, reminder: PrayerReminder, minutes: Int?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction(ACTION_REMIND)
            .putExtra(EXTRA_REMINDER, reminder.id)
        val pending = PendingIntent.getBroadcast(
            context, reminder.ordinal, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (minutes == null) {
            alarms.cancel(pending)
            return
        }
        val at = PrayerReminder.nextOccurrence(minutes, Clock.System.now(), TimeZone.currentSystemDefault())
            .toEpochMilliseconds()
        if (canBeExact(context)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                return
            } catch (_: SecurityException) {
                // The permission was withdrawn in the meantime.
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    /** Without the "Alarms & reminders" access the system may delay a reminder, even by an hour. */
    fun canBeExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** False when the user blocked the notifications of the app or of the reminders. */
    fun canNotify(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, context.getString(R.string.reminders_title), NotificationManager.IMPORTANCE_HIGH
            )
        )
    }

    fun title(reminder: PrayerReminder): Int = when (reminder) {
        PrayerReminder.OFFICE_OF_READINGS -> R.string.hour_office_of_readings
        PrayerReminder.MORNING_PRAYER -> R.string.hour_morning_prayer
        PrayerReminder.DAYTIME_PRAYER -> R.string.reminders_daytime_prayer
        PrayerReminder.EVENING_PRAYER -> R.string.hour_evening_prayer
        PrayerReminder.NIGHT_PRAYER -> R.string.hour_night_prayer
    }
}
