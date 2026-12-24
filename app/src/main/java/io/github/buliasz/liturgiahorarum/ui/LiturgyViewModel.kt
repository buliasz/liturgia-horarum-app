// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.ui

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.buliasz.liturgiahorarum.content.ContentPackageManager
import io.github.buliasz.liturgiahorarum.shared.ContentSource
import io.github.buliasz.liturgiahorarum.ui.sources.SourcesController
import io.github.buliasz.liturgiahorarum.ActivityTextContent
import io.github.buliasz.liturgiahorarum.shared.FeastInfo
import io.github.buliasz.liturgiahorarum.shared.FeastResolution
import io.github.buliasz.liturgiahorarum.shared.EpubGenerationResult
import io.github.buliasz.liturgiahorarum.shared.LiturgyResult
import io.github.buliasz.liturgiahorarum.shared.LiturgyService
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import io.github.buliasz.liturgiahorarum.shared.SharedText
import io.github.buliasz.liturgiahorarum.R
import io.github.buliasz.liturgiahorarum.shared.plusDays
import io.github.buliasz.liturgiahorarum.rubrics1962.Breviary1962Service
import io.github.buliasz.liturgiahorarum.rubrics1962.Hour1962
import io.github.buliasz.liturgiahorarum.rubrics1962.Office1962
import kotlinx.datetime.LocalDate
import java.util.Calendar

class LiturgyViewModel(
    val service: LiturgyService,
    val settings: SharedSettings,
    packageManager: ContentPackageManager,
    /** The Breviarium Romanum 1962 when the open package is one; the main screen then shows its hours. */
    val breviary1962: Breviary1962Service? = null,
) : ViewModel() {

    /** Set when the active content package changed; the activity then reopens the database. */
    val contentReloadRequested = mutableStateOf(false)
    val showingSources = mutableStateOf(false)

    val sources = SourcesController(
        manager = packageManager,
        scope = viewModelScope,
        bundledName = { if (packageManager.activeSource == ContentSource.Bundled) service.packageInfo.name else null },
        reloadContent = { contentReloadRequested.value = true },
    )

    /** Name of the active text package for the settings screen. */
    val activeSourceName: String?
        get() = service.packageInfo.name

    private fun getToday(): LocalDate {
        val cal = Calendar.getInstance()
        return LocalDate(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
    }

    val selectedDate = mutableStateOf(getToday())

    fun showToday() = setDate(getToday())

    val showingFeastSelection = mutableStateOf(false)
    val availableFeasts = mutableStateOf<List<FeastInfo>>(emptyList())
    val pendingOfficeName = mutableStateOf<String?>(null)

    val availableFeastsToday = mutableStateOf<List<FeastInfo>>(emptyList())
    val selectedFeastToday = mutableStateOf<FeastInfo?>(null)
    val availableEveningFeasts = mutableStateOf<List<FeastInfo>>(emptyList())
    val selectedEveningFeast = mutableStateOf<FeastInfo?>(null)
    val hasEveningExtraFeasts = mutableStateOf(false)


    /** Observable copies of the stored theme and typeface, so that a change redraws the app at once. */
    val appTheme = mutableStateOf(settings.appTheme)
    val appFont = mutableStateOf(settings.appFont)

    fun setAppTheme(theme: Int) {
        settings.appTheme = theme
        appTheme.value = theme
    }

    fun setAppFont(font: Int) {
        settings.appFont = font
        appFont.value = font
    }

    val showingSettings = mutableStateOf(false)
    val showingAbout = mutableStateOf(false)
    val showingLicenses = mutableStateOf(false)

    /** First run: the choice of a text source. */
    val showingWelcome = mutableStateOf(settings.needsWelcome)

    /** Closes the welcome screen for good; with [openSources] goes on to the text sources screen. */
    fun finishWelcome(openSources: Boolean = false) {
        settings.welcomeShown = true
        showingWelcome.value = false
        if (openSources) showingSources.value = true
    }

    /** Source of the bundled Breviarium Romanum 1962, or null when the build does not ship it. */
    val bundled1962Source: String? get() = settings.bundled1962OriginId

    /** The welcome screen's choice of the Breviarium Romanum 1962: it becomes the active source. */
    fun chooseBreviary1962() {
        val source = bundled1962Source ?: return finishWelcome()
        finishWelcome()
        if (settings.contentSourceId != source) {
            settings.contentSourceId = source
            contentReloadRequested.value = true
        }
    }

    /** The office of the selected day in the Breviarium Romanum 1962. */
    val office1962 = mutableStateOf<Office1962?>(null)

    /** Opens an hour of the Breviarium Romanum 1962 on the selected day. */
    fun loadHour1962(context: Context, hour: Hour1962) {
        val breviary = breviary1962 ?: return
        when (val result = breviary.generate(selectedDate.value, hour)) {
            is LiturgyResult.Success -> openOfficeViewer(context, result.html, hour.latinName, "la")
            is LiturgyResult.Error -> errorMessage.value = result.message
            is LiturgyResult.SelectionRequired -> Unit
        }
    }

    val errorMessage = mutableStateOf<String?>(null)
    val isExportingEpub = mutableStateOf(false)
    val epubExport = mutableStateOf<Pair<String, ByteArray>?>(null)
    val epubExportError = mutableStateOf<String?>(null)

    init {
        refreshDayFeasts()
        sources.checkActiveSourceInBackground()
    }

    fun refreshDayFeasts() {
        val date = selectedDate.value
        breviary1962?.let { breviary ->
            office1962.value = try { breviary.office(date) } catch (_: Exception) { null }
            return
        }
        val tomorrow = date.plusDays(1)

        val todayFeasts = service.getDaytimeFeasts(date)
        availableFeastsToday.value = todayFeasts
        val savedTodayId = settings.getSelectedFeastId(date)
        selectedFeastToday.value = if (savedTodayId != null) {
            todayFeasts.firstOrNull { it.id == savedTodayId } ?: todayFeasts.firstOrNull()
        } else {
            todayFeasts.firstOrNull()
        }

        val tomorrowFeasts = service.getDaytimeFeasts(tomorrow)
        val eveningFeasts = service.getAvailableFeastsFromSuffixedTables("EveningPrayer", date)
        val eveningExtraFeasts = service.getEveningExtraFeasts(date)
        availableEveningFeasts.value = eveningFeasts
        val savedTomorrowId = settings.getSelectedFeastId(tomorrow)
        val selectedTomorrowFeast = tomorrowFeasts.firstOrNull { it.id == savedTomorrowId }
        selectedEveningFeast.value = eveningFeasts.firstOrNull { it.id == savedTomorrowId }
            ?: selectedTomorrowFeast?.let { selected -> eveningExtraFeasts.firstOrNull { it.matches(selected) } }
            ?: selectedFeastToday.value?.let { selected -> eveningFeasts.firstOrNull { it.matches(selected) } }
            ?: eveningFeasts.firstOrNull()

        hasEveningExtraFeasts.value = eveningExtraFeasts.isNotEmpty()
    }

    fun setFeastToday(feast: FeastInfo?) {
        settings.setSelectedFeastId(selectedDate.value, feast?.id)
        selectedFeastToday.value = feast
    }

    fun setFeastTomorrow(feast: FeastInfo?) {
        settings.setSelectedFeastId(selectedDate.value.plusDays(1), feast?.id)
        selectedEveningFeast.value = feast
    }

    fun setEveningFeast(feast: FeastInfo) {
        val date = selectedDate.value
        val tomorrow = date.plusDays(1)
        val tomorrowExtra = service.getEveningExtraFeasts(date).firstOrNull { it.matches(feast) }

        if (tomorrowExtra != null) {
            val tomorrowDaytimeFeast = service.getDaytimeFeasts(tomorrow).firstOrNull { it.matches(tomorrowExtra) }
            setFeastTomorrow(tomorrowDaytimeFeast ?: tomorrowExtra)
        } else {
            val todayDaytimeFeast = service.getDaytimeFeasts(date).firstOrNull { it.matches(feast) } ?: feast
            setFeastToday(todayDaytimeFeast)
            setFeastTomorrow(null)
        }
        selectedEveningFeast.value = feast
    }

    fun setDate(date: LocalDate) {
        selectedDate.value = date
        refreshDayFeasts()
    }

    fun setToToday() {
        selectedDate.value = getToday()
        refreshDayFeasts()
    }

    fun exportEpub(startDate: LocalDate, endDate: LocalDate) {
        if (startDate > endDate) {
            epubExportError.value = SharedText.endDateBeforeStart
            return
        }
        epubExportError.value = null
        isExportingEpub.value = true
        Thread {
            try {
                when (val result = service.generateEpub(startDate, endDate)) {
                    is EpubGenerationResult.Success -> {
                        val filename = "${SharedText.epubFilePrefix}_${startDate.year}-${startDate.monthNumber.toString().padStart(2, '0')}-${startDate.dayOfMonth.toString().padStart(2, '0')}_${endDate.year}-${endDate.monthNumber.toString().padStart(2, '0')}-${endDate.dayOfMonth.toString().padStart(2, '0')}.epub"
                        epubExport.value = filename to result.data
                    }
                    is EpubGenerationResult.Error -> epubExportError.value = result.message
                }
            } finally {
                isExportingEpub.value = false
            }
        }.start()
    }

    fun selectFeast(context: Context, feast: FeastInfo, remember: Boolean) {
        showingFeastSelection.value = false
        settings.rememberFeastSelection = remember
        if (remember) {
            val office = pendingOfficeName.value
            val date = selectedDate.value
            val isEvening = office == "EveningPrayer" || office == "NightPrayer"
            val isTomorrowExtra = isEvening && service.getEveningExtraFeasts(date).any { ef ->
                ef.id == feast.id || ef.matches(feast)
            }
            if (isTomorrowExtra) {
                setFeastTomorrow(feast)
            } else {
                setFeastToday(feast)
            }
        }
        val office = pendingOfficeName.value ?: return
        loadOffice(context, office, selectedFeast = feast)
    }

    fun cancelFeastSelection() {
        showingFeastSelection.value = false
        pendingOfficeName.value = null
    }

    fun loadOffice(context: Context, name: String, selectedFeast: FeastInfo? = null) {
        val date = selectedDate.value
        val formattedDate = service.formatDate(date)
        val title = officeTitle(context, name)
        pendingOfficeName.value = name

        if (selectedFeast == null) {
            when (val resolution = service.resolveOfficeFeast(name, date)) {
                is FeastResolution.Direct -> {
                    executeLoadOffice(context, name, date, formattedDate, title, resolution.feast)
                }
                is FeastResolution.SelectionRequired -> {
                    availableFeasts.value = resolution.feasts.sortedBy { it.feastPlace ?: "" }
                    pendingOfficeName.value = resolution.officeName
                    showingFeastSelection.value = true
                }
            }
        } else {
            executeLoadOffice(context, name, date, formattedDate, title, selectedFeast)
        }
    }

    private fun executeLoadOffice(context: Context, name: String, date: LocalDate, formattedDate: String, title: String, feast: FeastInfo?) {
        val result: LiturgyResult = when (name) {
            "Invitatory" -> service.generateInvitatory(date, formattedDate, feast)
            "OfficeOfReadings" -> service.generateOfficeOfReadings(date, formattedDate, feast)
            "MorningPrayer" -> service.generateMorningPrayer(date, formattedDate, feast)
            "Terce" -> service.generateMinorOffice(date, formattedDate, "Terce", feast)
            "Sext" -> service.generateMinorOffice(date, formattedDate, "Sext", feast)
            "None" -> service.generateMinorOffice(date, formattedDate, "None", feast)
            "EveningPrayer" -> service.generateEveningPrayer(date, formattedDate, feast)
            "NightPrayer" -> service.generateNightPrayer(date, formattedDate, feast)
            else -> return
        }

        handleResult(context, result, title)
    }

    private fun handleResult(context: Context, result: LiturgyResult, title: String) {
        when (result) {
            is LiturgyResult.Success -> {
                openOfficeViewer(context, result.html, title)
            }
            is LiturgyResult.SelectionRequired -> {
                availableFeasts.value = result.feasts.sortedBy { it.feastPlace ?: "" }
                pendingOfficeName.value = result.officeName
                showingFeastSelection.value = true
            }
            is LiturgyResult.Error -> {
                errorMessage.value = result.message
            }
        }
    }

    private fun openOfficeViewer(context: Context, html: String, title: String, language: String = service.contentLanguage) {
        val intent = Intent(context, ActivityTextContent::class.java).apply {
            putExtra("LiturgyText", html)
            putExtra("OfficeTitle", title)
            putExtra("ContentLanguage", language)
        }
        context.startActivity(intent)
    }

    companion object {
        fun officeTitle(context: Context, name: String): String {
            val res = when (name) {
                "Invitatory" -> R.string.hour_invitatory
                "OfficeOfReadings" -> R.string.hour_office_of_readings
                "MorningPrayer" -> R.string.hour_morning_prayer
                "Terce" -> R.string.hour_terce
                "Sext" -> R.string.hour_sext
                "None" -> R.string.hour_none
                "EveningPrayer" -> R.string.hour_evening_prayer
                "NightPrayer" -> R.string.hour_night_prayer
                else -> return name
            }
            return context.getString(res)
        }
    }
}
