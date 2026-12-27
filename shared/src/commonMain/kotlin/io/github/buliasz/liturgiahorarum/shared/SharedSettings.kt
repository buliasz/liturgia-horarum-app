// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import io.github.buliasz.liturgiahorarum.content.SourceRegistry
import com.russhwolf.settings.Settings

class SharedSettings(private val settings: Settings) {
	/** Id of the active [ContentSource]. */
	var contentSourceId: String
		get() = settings.getString("contentSourceId", ContentSource.Bundled.id)
		set(value) = settings.putString("contentSourceId", value)

	/** Added text sources and their installed packages. */
	val sources: SourceRegistry by lazy { SourceRegistry(settings) }

	/** The welcome screen (the choice of a text source on the first run) was answered. */
	var welcomeShown: Boolean
		get() = settings.getBoolean("welcomeShown", false)
		set(value) = settings.putBoolean("welcomeShown", value)

	/**
	 * Source id of the repository the bundled package comes from (its `package.repository`): the bundled package is
	 * registered as installed from it, so that its releases update the texts.
	 */
	var bundledOriginId: String?
		get() = settings.getStringOrNull("bundled.origin")
		set(value) = if (value != null) settings.putString("bundled.origin", value) else settings.remove("bundled.origin")

	/** Version of the bundled package last registered as installed from [bundledOriginId]. */
	var bundledAdoptedVersion: String?
		get() = settings.getStringOrNull("bundled.adoptedVersion")
		set(value) = if (value != null) settings.putString("bundled.adoptedVersion", value) else settings.remove("bundled.adoptedVersion")

	/** Source id of the repository of the second bundled package, the Breviarium Romanum 1962 (see [bundledOriginId]). */
	var bundled1962OriginId: String?
		get() = settings.getStringOrNull("bundled1962.origin")
		set(value) = if (value != null) settings.putString("bundled1962.origin", value) else settings.remove("bundled1962.origin")

	/** Version of the bundled Breviarium Romanum 1962 last registered as installed from [bundled1962OriginId]. */
	var bundled1962AdoptedVersion: String?
		get() = settings.getStringOrNull("bundled1962.adoptedVersion")
		set(value) = if (value != null) settings.putString("bundled1962.adoptedVersion", value) else settings.remove("bundled1962.adoptedVersion")

	/** First run: show the welcome screen. Not shown when a text source was already added or chosen. */
	val needsWelcome: Boolean
		get() {
			val bundled = setOfNotNull(ContentSource.Bundled.id, bundledOriginId, bundled1962OriginId)
			return !welcomeShown && contentSourceId in bundled && sources.all().all { it.source.id in bundled }
		}

	var isMoreDetailed: Boolean
		get() = settings.getBoolean("moreDetails", false)
		set(value) = settings.putBoolean("moreDetails", value)

	var appTheme: Int
		get() = settings.getInt("appTheme", 0) // 0: System, 1: Day, 2: Night
		set(value) = settings.putInt("appTheme", value)

	var isSystemNightMode: Boolean = false

	val isNightMode: Boolean
		get() = when (appTheme) {
			1 -> false
			2 -> true
			else -> isSystemNightMode
		}

	var diocese: String
		get() = settings.getString("diocese", PlaceGroupIds.ALL)
		set(value) = settings.putString("diocese", value)

	var congregation: String
		get() = settings.getString("congregation", PlaceGroupIds.ALL)
		set(value) = settings.putString("congregation", value)

	/** The system's id of the voice chosen to read texts in [language], or null for the default voice. */
	fun getReaderVoice(language: String): String? =
		settings.getStringOrNull("reader.voice.${ReaderVoice.baseLanguage(language)}")

	fun setReaderVoice(language: String, voiceId: String?) {
		val key = "reader.voice.${ReaderVoice.baseLanguage(language)}"
		if (voiceId == null) settings.remove(key) else settings.putString(key, voiceId)
	}

	/** Main switch of the prayer reminders. */
	var remindersEnabled: Boolean
		get() = settings.getBoolean("reminders.enabled", false)
		set(value) = settings.putBoolean("reminders.enabled", value)

	/** Time chosen for [reminder] in minutes after midnight, or null when the user wants no reminder of that prayer. */
	fun getReminderMinutes(reminder: PrayerReminder): Int? =
		settings.getIntOrNull("reminders.${reminder.id}")?.takeIf { it in 0 until PrayerReminder.MINUTES_PER_DAY }

	fun setReminderMinutes(reminder: PrayerReminder, minutes: Int?) {
		val key = "reminders.${reminder.id}"
		if (minutes == null) settings.remove(key) else settings.putInt(key, minutes)
	}

	/** Times of the reminders to schedule: empty when the main switch is off. */
	fun activeReminders(): Map<PrayerReminder, Int> {
		if (!remindersEnabled) return emptyMap()
		return PrayerReminder.entries.mapNotNull { r -> getReminderMinutes(r)?.let { r to it } }.toMap()
	}

	/**
	 * What a memorial takes when it has no text of its own and the user has not chosen in the prayer:
	 * the texts of the Commons (true) or of the weekday (false).
	 */
	var preferCommonTexts: Boolean
		get() = settings.getBoolean("memorials.preferCommonTexts", true)
		set(value) = settings.putBoolean("memorials.preferCommonTexts", value)

	/** The option chosen in a prayer under [key] (a [TextChoice.key]), or null when the user has not chosen. */
	fun getTextChoice(key: String): String? =
		if (key.startsWith(TextChoice.KEY_PREFIX)) settings.getStringOrNull(key) else null

	/** Remembers a choice made in a prayer. Called by the page of the prayer, so other keys are ignored. */
	fun setTextChoice(key: String, optionId: String) {
		if (key.startsWith(TextChoice.KEY_PREFIX)) settings.putString(key, optionId)
	}

	/** Forgets the user's own choice under [key]: the arrangement of the Hebdomadarz counts again, or else the default. */
	fun removeTextChoice(key: String) {
		if (key.startsWith(TextChoice.KEY_PREFIX)) settings.remove(key)
	}

	/** What the Hebdomadarz of the community has chosen. The user's own choices come first. */
	val arrangements: ArrangementStore by lazy { ArrangementStore(settings) }

	companion object {
		const val TEXT_ZOOM_DEFAULT = 100
		const val TEXT_ZOOM_MIN = 80
		const val TEXT_ZOOM_MAX = 200
		const val TEXT_ZOOM_STEP_PCT = 5
	}

	val minTextZoom: Int get() = TEXT_ZOOM_MIN
	val maxTextZoom: Int get() = TEXT_ZOOM_MAX
	val canZoomIn: Boolean get() = textZoom < TEXT_ZOOM_MAX
	val canZoomOut: Boolean get() = textZoom > TEXT_ZOOM_MIN

	var textZoom: Int
		get() = settings.getInt("textZoom", TEXT_ZOOM_DEFAULT)
		set(value) {
			val clampedValue = when {
				value > TEXT_ZOOM_MAX -> TEXT_ZOOM_MAX
				value < TEXT_ZOOM_MIN -> TEXT_ZOOM_MIN
				else -> value
			}
			settings.putInt("textZoom", clampedValue)
		}

	fun zoomIn(): Int {
		textZoom += textZoom * TEXT_ZOOM_STEP_PCT / 100
		return textZoom
	}

	fun zoomOut(): Int {
		textZoom -= textZoom * TEXT_ZOOM_STEP_PCT / 100
		return textZoom
	}

	var appFont: Int
		get() = settings.getInt("appFont", 0) // 0: System, 1: Serif, 2: Sans-serif, 3: Rounded, 4: Monospace
		set(value) = settings.putInt("appFont", value)

	val currentAppFont: AppFont
		get() = AppFont.fromId(appFont)

	val fontList: List<String>
		get() = AppFont.entries.map { it.displayName }

	var rememberFeastSelection: Boolean
		get() = settings.getBoolean("remember_feast_selection", true)
		set(value) = settings.putBoolean("remember_feast_selection", value)

	fun getSelectedFeastId(date: kotlinx.datetime.LocalDate): String? {
		val key = "feast_selection_${date.year}-${date.monthNumber.toString().padStart(2, '0')}-${date.dayOfMonth.toString().padStart(2, '0')}"
		val id = settings.getStringOrNull(key)
		return if (id.isNullOrBlank()) null else id
	}

	fun setSelectedFeastId(date: kotlinx.datetime.LocalDate, feastId: String?) {
		val key = "feast_selection_${date.year}-${date.monthNumber.toString().padStart(2, '0')}-${date.dayOfMonth.toString().padStart(2, '0')}"
		if (feastId.isNullOrBlank()) {
			settings.remove(key)
		} else {
			settings.putString(key, feastId)
		}
	}
}

enum class AppFont(val id: Int, val fontFamilyCss: String, val androidFontFamily: String) {
	SYSTEM(
		0,
		"system-ui, -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif",
		"sans-serif"
	),
	SERIF(
		1,
		"Georgia, Cambria, 'Times New Roman', Times, serif",
		"serif"
	),
	SANS_SERIF(
		2,
		"'Helvetica Neue', Helvetica, Arial, Roboto, sans-serif",
		"sans-serif"
	),
	ROUNDED(
		3,
		"ui-rounded, 'Comic Sans MS', 'Arial Rounded MT Bold', sans-serif",
		"casual"
	),
	MONOSPACE(
		4,
		"ui-monospace, Menlo, Monaco, 'Courier New', monospace",
		"monospace"
	);

	/** Name for the settings screen, in the interface language. */
	val displayName: String get() = SharedText.fontName(this)

	companion object {
		fun fromId(id: Int): AppFont = entries.firstOrNull { it.id == id } ?: SYSTEM
	}
}