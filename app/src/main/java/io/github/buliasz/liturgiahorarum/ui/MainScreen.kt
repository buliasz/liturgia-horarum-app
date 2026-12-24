// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui

import android.app.DatePickerDialog
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import io.github.buliasz.liturgiahorarum.R
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import io.github.buliasz.liturgiahorarum.ui.components.DayFeastSelector
import io.github.buliasz.liturgiahorarum.ui.components.LiturgyButton
import io.github.buliasz.liturgiahorarum.ui.dialogs.AboutDialog
import io.github.buliasz.liturgiahorarum.ui.dialogs.FeastSelectionDialog
import io.github.buliasz.liturgiahorarum.ui.dialogs.SettingsDialog
import io.github.buliasz.liturgiahorarum.ui.sources.SourcesDialog
import io.github.buliasz.liturgiahorarum.ui.sources.SourcesMessages
import kotlinx.datetime.LocalDate
import io.github.buliasz.liturgiahorarum.shared.formatDisplay
import io.github.buliasz.liturgiahorarum.rubrics1962.Hour1962
import io.github.buliasz.liturgiahorarum.rubrics1962.Office1962
import java.io.IOException
import java.text.DateFormat
import java.util.Calendar
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MainScreen(viewModel: LiturgyViewModel) {
    val context = LocalContext.current
    val selectedDate = viewModel.selectedDate.value
    val currentMinute = remember { mutableIntStateOf(currentLocalMinute()) }
    val currentOfficeBringIntoViewRequester = remember { BringIntoViewRequester() }
    val showingEpubExport = remember { androidx.compose.runtime.mutableStateOf(false) }
    val exportStartDate = remember { androidx.compose.runtime.mutableStateOf(selectedDate) }
    val exportEndDate = remember { androidx.compose.runtime.mutableStateOf(selectedDate) }
    val pendingEpubExport = remember { androidx.compose.runtime.mutableStateOf<Pair<String, ByteArray>?>(null) }
    val epubSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/epub+zip")
    ) { uri ->
        val export = pendingEpubExport.value
        if (uri != null && export != null) {
            try {
                val output = context.contentResolver.openOutputStream(uri)
                    ?: throw IOException(context.getString(R.string.epub_cannot_open_file))
                output.use { it.write(export.second) }
                Toast.makeText(context, context.getString(R.string.epub_saved), Toast.LENGTH_SHORT).show()
            } catch (exception: IOException) {
                viewModel.errorMessage.value = context.getString(
                    R.string.epub_save_failed,
                    exception.localizedMessage ?: context.getString(R.string.file_error)
                )
            }
        }
        pendingEpubExport.value = null
        viewModel.epubExport.value = null
    }

    LaunchedEffect(viewModel.epubExport.value) {
        viewModel.epubExport.value?.let { export ->
            pendingEpubExport.value = export
            viewModel.epubExport.value = null
            showingEpubExport.value = false
            epubSaveLauncher.launch(export.first)
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            currentMinute.intValue = currentLocalMinute()
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    val now = Calendar.getInstance()
    val isToday = selectedDate == LocalDate(
        now.get(Calendar.YEAR),
        now.get(Calendar.MONTH) + 1,
        now.get(Calendar.DAY_OF_MONTH)
    )
    val currentOffice = when (currentMinute.intValue) {
        in 0 until 9 * 60 -> "MorningPrayer"
        in 9 * 60 until 12 * 60 -> "Terce"
        in 12 * 60 until 15 * 60 -> "Sext"
        in 15 * 60 until 17 * 60 -> "None"
        in 17 * 60 until 20 * 60 -> "EveningPrayer"
        else -> "NightPrayer"
    }

    LaunchedEffect(isToday, currentOffice) {
        if (isToday) {
            delay(100)
            currentOfficeBringIntoViewRequester.bringIntoView()
        }
    }
    val dateCalendar = Calendar.getInstance().apply {
        set(selectedDate.year, selectedDate.monthNumber - 1, selectedDate.dayOfMonth)
    }
    val formattedDate = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault())
        .format(dateCalendar.time)

    Scaffold(
        // Under the welcome screen: hidden from screen readers.
        modifier = if (viewModel.showingWelcome.value) Modifier.clearAndSetSemantics { } else Modifier,
        topBar = {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { viewModel.setToToday() }) {
                        Text(stringResource(R.string.today))
                    }
                    Spacer(modifier = Modifier.weight(1f))

                    if (viewModel.breviary1962 == null) {
                        IconButton(onClick = {
                            exportStartDate.value = selectedDate
                            exportEndDate.value = selectedDate
                            showingEpubExport.value = true
                        }) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = stringResource(R.string.export_epub_description),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    IconButton(onClick = { viewModel.showingSettings.value = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = stringResource(R.string.settings),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    IconButton(onClick = { viewModel.showingAbout.value = true }) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = stringResource(R.string.about),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Text(
                    text = if (viewModel.breviary1962 != null) "Breviarium Romanum" else stringResource(R.string.main_title),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 28.sp
                    ),
                    modifier = Modifier.padding(start = 20.dp, top = 2.dp, bottom = 8.dp)
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!viewModel.service.hasContent && viewModel.breviary1962 == null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        onClick = { viewModel.showingSources.value = true }
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                stringResource(R.string.no_texts_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                stringResource(R.string.no_texts_message),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(stringResource(R.string.date_label), style = MaterialTheme.typography.bodyLarge)
                            Spacer(modifier = Modifier.weight(1f))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                onClick = {
                                    DatePickerDialog(
                                        context,
                                        { _, year, month, day ->
                                            viewModel.setDate(LocalDate(year, month + 1, day))
                                        },
                                        selectedDate.year,
                                        selectedDate.monthNumber - 1,
                                        selectedDate.dayOfMonth
                                    ).show()
                                }
                            ) {
                                Text(
                                    text = formattedDate,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                        if (viewModel.breviary1962 != null) {
                            viewModel.office1962.value?.let { office ->
                                HorizontalDivider(modifier = Modifier.padding(start = 14.dp))
                                Office1962Summary(office)
                            }
                        } else {
                        HorizontalDivider(modifier = Modifier.padding(start = 14.dp))
                        DayFeastSelector(
                            title = stringResource(R.string.office_today),
                            availableFeasts = viewModel.availableFeastsToday.value,
                            selectedFeast = viewModel.selectedFeastToday.value,
                            onSelectFeast = { viewModel.setFeastToday(it) }
                        )
                        if (viewModel.hasEveningExtraFeasts.value) {
                            HorizontalDivider(modifier = Modifier.padding(start = 14.dp))
                            DayFeastSelector(
                                title = stringResource(R.string.office_evening),
                                availableFeasts = viewModel.availableEveningFeasts.value,
                                selectedFeast = viewModel.selectedEveningFeast.value,
                                onSelectFeast = { feast -> feast?.let(viewModel::setEveningFeast) }
                            )
                        }
                        }
                }
                }

                if (viewModel.breviary1962 != null) {
                    Hours1962Buttons(
                        isToday = isToday,
                        currentHour = currentHour1962(currentMinute.intValue),
                        bringIntoView = currentOfficeBringIntoViewRequester,
                        onOpen = { viewModel.loadHour1962(context, it) }
                    )
                } else {

                OfficeGroup {
                    LiturgyButton(
                        title = stringResource(R.string.hour_invitatory),
                        subtitle = stringResource(R.string.hour_invitatory_hint),
                        onClick = { viewModel.loadOffice(context, "Invitatory") }
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 14.dp))
                    LiturgyButton(
                        title = stringResource(R.string.hour_office_of_readings),
                        subtitle = stringResource(R.string.hour_office_of_readings_hint),
                        onClick = { viewModel.loadOffice(context, "OfficeOfReadings") }
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 14.dp))
                    LiturgyButton(
                        title = stringResource(R.string.hour_morning_prayer),
                        subtitle = stringResource(R.string.hour_morning_prayer_hint),
                        modifier = if (isToday && currentOffice == "MorningPrayer") {
                            Modifier.bringIntoViewRequester(currentOfficeBringIntoViewRequester)
                        } else Modifier,
                        isCurrent = isToday && currentOffice == "MorningPrayer",
                        onClick = { viewModel.loadOffice(context, "MorningPrayer") }
                    )
                }

                Text(
                    text = stringResource(R.string.daytime_prayer_header),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 14.dp, top = 2.dp)
                )

                OfficeGroup {
                    LiturgyButton(
                        title = stringResource(R.string.hour_terce_short),
                        time = "9:00",
                        modifier = if (isToday && currentOffice == "Terce") {
                            Modifier.bringIntoViewRequester(currentOfficeBringIntoViewRequester)
                        } else Modifier,
                        isCurrent = isToday && currentOffice == "Terce",
                        onClick = { viewModel.loadOffice(context, "Terce") }
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 14.dp))
                    LiturgyButton(
                        title = stringResource(R.string.hour_sext_short),
                        time = "12:00",
                        modifier = if (isToday && currentOffice == "Sext") {
                            Modifier.bringIntoViewRequester(currentOfficeBringIntoViewRequester)
                        } else Modifier,
                        isCurrent = isToday && currentOffice == "Sext",
                        onClick = { viewModel.loadOffice(context, "Sext") }
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 14.dp))
                    LiturgyButton(
                        title = stringResource(R.string.hour_none_short),
                        time = "15:00",
                        modifier = if (isToday && currentOffice == "None") {
                            Modifier.bringIntoViewRequester(currentOfficeBringIntoViewRequester)
                        } else Modifier,
                        isCurrent = isToday && currentOffice == "None",
                        onClick = { viewModel.loadOffice(context, "None") }
                    )
                }

                OfficeGroup {
                    LiturgyButton(
                        title = stringResource(R.string.hour_evening_prayer),
                        modifier = if (isToday && currentOffice == "EveningPrayer") {
                            Modifier.bringIntoViewRequester(currentOfficeBringIntoViewRequester)
                        } else Modifier,
                        isCurrent = isToday && currentOffice == "EveningPrayer",
                        onClick = { viewModel.loadOffice(context, "EveningPrayer") }
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 14.dp))
                    LiturgyButton(
                        title = stringResource(R.string.hour_night_prayer),
                        modifier = if (isToday && currentOffice == "NightPrayer") {
                            Modifier.bringIntoViewRequester(currentOfficeBringIntoViewRequester)
                        } else Modifier,
                        isCurrent = isToday && currentOffice == "NightPrayer",
                        onClick = { viewModel.loadOffice(context, "NightPrayer") }
                    )
                }
                }
            }
        }
    }

    // Modal Overlays
    if (viewModel.showingFeastSelection.value) {
        FeastSelectionDialog(
            feasts = viewModel.availableFeasts.value,
            initialRemember = viewModel.settings.rememberFeastSelection,
            onSelect = { feast, remember ->
                viewModel.selectFeast(context, feast, remember)
            },
            onCancel = { viewModel.cancelFeastSelection() }
        )
    }

    if (viewModel.showingSettings.value) {
        SettingsDialog(
            settings = viewModel.settings,
            dioceseChoices = viewModel.service.dioceseChoices(),
            congregationChoices = viewModel.service.congregationChoices(),
            textSourceName = viewModel.activeSourceName ?: stringResource(R.string.sources_bundled),
            hasCommons = viewModel.service.hasCommons,
            contentLanguage = if (viewModel.breviary1962 != null) "la" else viewModel.service.contentLanguage,
            onOpenSources = { viewModel.showingSources.value = true },
            onThemeChange = viewModel::setAppTheme,
            onFontChange = viewModel::setAppFont,
            onDismiss = { viewModel.showingSettings.value = false }
        )
    }

    if (viewModel.showingWelcome.value) {
        val hasBundledTexts = viewModel.service.hasContent && viewModel.breviary1962 == null
        val has1962 = viewModel.bundled1962Source != null
        WelcomeScreen(
            onBreviary1962 = if (has1962) ({ viewModel.chooseBreviary1962() }) else null,
            onOpenEdition = if (hasBundledTexts) ({ viewModel.finishWelcome() }) else null,
            onOwnSource = { viewModel.finishWelcome(openSources = true) },
            onDismiss = {
                if (hasBundledTexts || !has1962) viewModel.finishWelcome(openSources = !hasBundledTexts)
                else viewModel.chooseBreviary1962()
            }
        )
    }

    if (viewModel.showingSources.value) {
        SourcesDialog(controller = viewModel.sources, onDismiss = { viewModel.showingSources.value = false })
    }
    SourcesMessages(viewModel.sources)

    LaunchedEffect(viewModel.contentReloadRequested.value) {
        if (viewModel.contentReloadRequested.value) (context as? android.app.Activity)?.recreate()
    }

    if (viewModel.showingAbout.value) {
        AboutDialog(
            onLicenses = {
                viewModel.showingAbout.value = false
                viewModel.showingLicenses.value = true
            },
            onDismiss = { viewModel.showingAbout.value = false }
        )
    }
    if (viewModel.showingLicenses.value) {
        LicensesScreen(onClose = {
            viewModel.showingLicenses.value = false
            viewModel.showingAbout.value = true
        })
    }

    if (showingEpubExport.value) {
        val invalidRange = exportStartDate.value > exportEndDate.value
        AlertDialog(
            onDismissRequest = {
                if (!viewModel.isExportingEpub.value) showingEpubExport.value = false
            },
            title = { Text(stringResource(R.string.epub_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.epub_message))
                    TextButton(onClick = {
                        val date = exportStartDate.value
                        DatePickerDialog(
                            context,
                            { _, year, month, day -> exportStartDate.value = LocalDate(year, month + 1, day) },
                            date.year,
                            date.monthNumber - 1,
                            date.dayOfMonth
                        ).show()
                    }) {
                        Text(stringResource(R.string.epub_from, exportStartDate.value.formatDisplay()))
                    }
                    TextButton(onClick = {
                        val date = exportEndDate.value
                        DatePickerDialog(
                            context,
                            { _, year, month, day -> exportEndDate.value = LocalDate(year, month + 1, day) },
                            date.year,
                            date.monthNumber - 1,
                            date.dayOfMonth
                        ).show()
                    }) {
                        Text(stringResource(R.string.epub_to, exportEndDate.value.formatDisplay()))
                    }
                    if (invalidRange) {
                        Text(stringResource(R.string.epub_end_before_start), color = MaterialTheme.colorScheme.error)
                    }
                    if (viewModel.isExportingEpub.value) {
                        Text(stringResource(R.string.epub_preparing))
                    }
                    viewModel.epubExportError.value?.let { error ->
                        Text(error, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !invalidRange && !viewModel.isExportingEpub.value,
                    onClick = {
                        viewModel.exportEpub(exportStartDate.value, exportEndDate.value)
                    }
                ) {
                    Text(stringResource(R.string.next))
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !viewModel.isExportingEpub.value,
                    onClick = { showingEpubExport.value = false }
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    viewModel.errorMessage.value?.let { error ->
        AlertDialog(
            onDismissRequest = { viewModel.errorMessage.value = null },
            title = { Text(text = stringResource(R.string.error_title)) },
            text = { Text(text = error) },
            confirmButton = {
                TextButton(onClick = { viewModel.errorMessage.value = null }) {
                    Text(stringResource(R.string.ok))
                }
            }
        )
    }
}

/** The hour of the Breviarium Romanum 1962 highlighted at a time of day (minutes since midnight). */
private fun currentHour1962(minute: Int): Hour1962 = when (minute) {
    in 0 until 7 * 60 -> Hour1962.LAUDES
    in 7 * 60 until 9 * 60 -> Hour1962.PRIMA
    in 9 * 60 until 12 * 60 -> Hour1962.TERTIA
    in 12 * 60 until 15 * 60 -> Hour1962.SEXTA
    in 15 * 60 until 17 * 60 -> Hour1962.NONA
    in 17 * 60 until 20 * 60 -> Hour1962.VESPERA
    else -> Hour1962.COMPLETORIUM
}

/** The office of the day: its name and class, and its commemorations (Latin, as in the breviary). */
@Composable
private fun Office1962Summary(office: Office1962) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(
            stringResource(R.string.office_1962_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(office.headline, style = MaterialTheme.typography.bodyLarge)
        for (name in office.commemorations) {
            Text(
                "Commemoratio: $name",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** The eight hours of the Breviarium Romanum, with their Latin names. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Hours1962Buttons(
    isToday: Boolean,
    currentHour: Hour1962,
    bringIntoView: BringIntoViewRequester,
    onOpen: (Hour1962) -> Unit,
) {
    val groups = listOf(
        listOf(Hour1962.MATUTINUM, Hour1962.LAUDES),
        listOf(Hour1962.PRIMA, Hour1962.TERTIA, Hour1962.SEXTA, Hour1962.NONA),
        listOf(Hour1962.VESPERA, Hour1962.COMPLETORIUM),
    )
    for (group in groups) {
        OfficeGroup {
            group.forEachIndexed { index, hour ->
                if (index > 0) HorizontalDivider(modifier = Modifier.padding(start = 14.dp))
                val current = isToday && hour == currentHour
                LiturgyButton(
                    title = hour.latinName,
                    modifier = if (current) Modifier.bringIntoViewRequester(bringIntoView) else Modifier,
                    isCurrent = current,
                    onClick = { onOpen(hour) }
                )
            }
        }
    }
}

private fun currentLocalMinute(): Int {
    val now = Calendar.getInstance()
    return now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
}

@Composable
private fun OfficeGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(content = content)
    }
}
