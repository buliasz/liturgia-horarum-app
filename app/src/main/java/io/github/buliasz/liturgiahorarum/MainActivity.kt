// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.buliasz.liturgiahorarum.content.AndroidSecretStore
import io.github.buliasz.liturgiahorarum.content.ContentPackageManager
import io.github.buliasz.liturgiahorarum.db.DriverFactory
import io.github.buliasz.liturgiahorarum.reminders.ReminderScheduler
import io.github.buliasz.liturgiahorarum.shared.SourceLink
import io.github.buliasz.liturgiahorarum.db.openContentDatabase
import io.github.buliasz.liturgiahorarum.shared.LiturgyService
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import io.github.buliasz.liturgiahorarum.shared.SharedText
import io.github.buliasz.liturgiahorarum.rubrics1962.Breviary1962Service
import io.github.buliasz.liturgiahorarum.ui.LiturgiaHorarumTheme
import io.github.buliasz.liturgiahorarum.ui.LiturgyViewModel
import io.github.buliasz.liturgiahorarum.ui.MainScreen
import com.russhwolf.settings.SharedPreferencesSettings
import kotlinx.datetime.LocalDate

class MainActivity : ComponentActivity() {
    companion object {
        /** Set when the app is opened from a prayer reminder: it then shows the current day. */
        const val EXTRA_FROM_REMINDER = "fromReminder"
    }

    private lateinit var settings: SharedSettings
    private lateinit var liturgyService: LiturgyService
    private lateinit var viewModel: LiturgyViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SharedText.uiLanguage = getString(R.string.ui_language)

        settings = SharedSettings(SharedPreferencesSettings(getSharedPreferences("settings", MODE_PRIVATE)))
        settings.isSystemNightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        val factory = DriverFactory(this)
        val database = openContentDatabase(factory, settings)
        liturgyService = LiturgyService(database, settings)

        val packageManager = ContentPackageManager(factory, settings, AndroidSecretStore(this))
        val breviary1962 = if (liturgyService.isBreviary1962) Breviary1962Service(database, settings) else null
        viewModel = LiturgyViewModel(liturgyService, settings, packageManager, breviary1962)
        if (savedInstanceState == null) handleViewIntent(intent)
        ReminderScheduler.scheduleAll(this, settings)

        if (savedInstanceState != null) {
            val y = savedInstanceState.getInt("chosenYear", 0)
            val m = savedInstanceState.getInt("chosenMonth", 0)
            val d = savedInstanceState.getInt("chosenDay", 0)
            if (y > 0 && m > 0 && d > 0) {
                viewModel.setDate(LocalDate(y, m, d))
            }
            if (savedInstanceState.getBoolean("settingsShowing", false)) {
                viewModel.showingSettings.value = true
            }
        }

        if (intent.getBooleanExtra("EXIT", false)) {
            finish()
            return
        }

        setContent {
            LiturgiaHorarumTheme(
                appTheme = viewModel.appTheme.value,
                appFont = viewModel.appFont.value
            ) {
                MainScreen(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_FROM_REMINDER, false)) viewModel.showToday()
        handleViewIntent(intent)
    }

    /** Source links (QR code, deep link) and .zip files opened with the app; confirmed by the user first. */
    private fun handleViewIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val data = intent.data ?: return
        // A source opened with the app answers the welcome screen.
        if (viewModel.showingWelcome.value) viewModel.finishWelcome()
        if (data.scheme == SourceLink.SCHEME) {
            val link = SourceLink.parse(data.toString())
            if (link != null) viewModel.sources.pendingLink.value = link
            else viewModel.sources.error.value = getString(R.string.sources_error_bad_link)
        } else if (data.scheme == "content" || data.scheme == "file") {
            viewModel.sources.pendingZip.value = data
        }
        setIntent(Intent(this, MainActivity::class.java))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        settings.isSystemNightMode = (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val d = viewModel.selectedDate.value
        outState.putInt("chosenYear", d.year)
        outState.putInt("chosenMonth", d.monthNumber)
        outState.putInt("chosenDay", d.dayOfMonth)
        if (viewModel.showingSettings.value) {
            outState.putBoolean("settingsShowing", true)
        }
    }
}
