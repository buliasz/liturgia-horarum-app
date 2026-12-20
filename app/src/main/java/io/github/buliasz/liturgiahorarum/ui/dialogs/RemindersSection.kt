// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui.dialogs

import android.Manifest
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.buliasz.liturgiahorarum.R
import io.github.buliasz.liturgiahorarum.reminders.ReminderScheduler
import io.github.buliasz.liturgiahorarum.shared.PrayerReminder
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import java.util.Calendar

/** Prayer reminders: the main switch and, when it is on, a tick and a time for each prayer. */
@Composable
fun RemindersSection(settings: SharedSettings) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(settings.remindersEnabled) }
    val times = remember {
        mutableStateMapOf<PrayerReminder, Int>().apply {
            PrayerReminder.entries.forEach { r -> settings.getReminderMinutes(r)?.let { put(r, it) } }
        }
    }
    var canNotify by remember { mutableStateOf(ReminderScheduler.canNotify(context)) }
    var canBeExact by remember { mutableStateOf(ReminderScheduler.canBeExact(context)) }

    // The permissions may change in the system settings or in the permission question.
    LifecycleResumeEffect(Unit) {
        canNotify = ReminderScheduler.canNotify(context)
        canBeExact = ReminderScheduler.canBeExact(context)
        onPauseOrDispose { }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        canNotify = ReminderScheduler.canNotify(context)
    }

    fun setTime(reminder: PrayerReminder, minutes: Int?) {
        if (minutes == null) times.remove(reminder) else times[reminder] = minutes
        settings.setReminderMinutes(reminder, minutes)
        ReminderScheduler.scheduleAll(context, settings)
    }

    SettingsSectionHeader(title = stringResource(R.string.settings_section_reminders))
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            SettingsToggleRow(
                title = stringResource(R.string.reminders_title),
                checked = enabled,
                onCheckedChange = {
                    enabled = it
                    settings.remindersEnabled = it
                    ReminderScheduler.scheduleAll(context, settings)
                    if (it && !canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            )
            if (enabled) {
                PrayerReminder.entries.forEach { reminder ->
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
                    )
                    ReminderRow(
                        title = stringResource(ReminderScheduler.title(reminder)),
                        minutes = times[reminder],
                        onCheckedChange = { setTime(reminder, if (it) reminder.defaultMinutes else null) },
                        onTimeChange = { setTime(reminder, it) }
                    )
                }
                if (!canNotify) {
                    ReminderWarning(
                        text = stringResource(R.string.reminders_blocked),
                        onOpenSettings = { openNotificationSettings(context) }
                    )
                } else if (!canBeExact) {
                    ReminderWarning(
                        text = stringResource(R.string.reminders_inexact),
                        onOpenSettings = { openExactAlarmSettings(context) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ReminderRow(
    title: String,
    minutes: Int?,
    onCheckedChange: (Boolean) -> Unit,
    onTimeChange: (Int) -> Unit
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .toggleable(value = minutes != null, role = Role.Checkbox, onValueChange = onCheckedChange)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = minutes != null, onCheckedChange = null)
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
        if (minutes != null) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                onClick = {
                    TimePickerDialog(
                        context,
                        { _, hour, minute -> onTimeChange(hour * 60 + minute) },
                        minutes / 60,
                        minutes % 60,
                        DateFormat.is24HourFormat(context)
                    ).show()
                }
            ) {
                Text(
                    text = formatTime(context, minutes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun ReminderWarning(text: String, onOpenSettings: () -> Unit) {
    HorizontalDivider(
        modifier = Modifier.padding(start = 16.dp),
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f)
    )
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = onOpenSettings, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.reminders_open_settings))
        }
    }
}

private fun formatTime(context: Context, minutes: Int): String {
    val time = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minutes / 60)
        set(Calendar.MINUTE, minutes % 60)
    }
    return DateFormat.getTimeFormat(context).format(time.time)
}

private fun openNotificationSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    } else {
        appDetailsIntent(context)
    }
    start(context, intent)
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    start(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
}

private fun start(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(appDetailsIntent(context))
    }
}

private fun appDetailsIntent(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
