// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.reminders

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.buliasz.liturgiahorarum.MainActivity
import io.github.buliasz.liturgiahorarum.R
import io.github.buliasz.liturgiahorarum.shared.PrayerReminder

/** Shows a due reminder. After a restart, an app update or a clock change it sets the alarms again. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ReminderScheduler.ACTION_REMIND) {
            ReminderScheduler.scheduleAll(context)
            return
        }
        val reminder = PrayerReminder.fromId(intent.getStringExtra(ReminderScheduler.EXTRA_REMINDER)) ?: return
        val minutes = ReminderScheduler.openSettings(context).activeReminders()[reminder] ?: return
        ReminderScheduler.schedule(context, reminder, minutes)
        show(context, reminder)
    }

    @SuppressLint("MissingPermission") // canNotify checks it
    private fun show(context: Context, reminder: PrayerReminder) {
        ReminderScheduler.createChannel(context)
        if (!ReminderScheduler.canNotify(context)) return
        val open = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_FROM_REMINDER, true)
        val notification = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle(context.getString(ReminderScheduler.title(reminder)))
            .setContentText(context.getString(R.string.reminders_notification_text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
        // An id of its own for each prayer: two reminders may have the same time.
        NotificationManagerCompat.from(context).notify(reminder.ordinal + 1, notification)
    }
}
