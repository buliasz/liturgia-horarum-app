// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale
import java.util.MissingResourceException

/** Voices of this engine for the language of [locale] that are installed and work offline, in a stable order. */
fun TextToSpeech.readerVoices(locale: Locale): List<Voice> {
    // Some engines throw or return null here instead of an empty set.
    val all = try {
        voices
    } catch (_: RuntimeException) {
        null
    } ?: return emptyList()
    val language = locale.iso3()
    return all.filterNotNull()
        .filter { voice ->
            voice.locale.iso3() == language &&
                !voice.isNetworkConnectionRequired &&
                voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true &&
                // Google's alias of the default voice, which the list offers anyway.
                !voice.name.endsWith("-language")
        }
        .sortedWith(compareBy({ it.locale.toLanguageTag() }, { it.name }))
}

/** Uses the voice called [name], or the default voice of [locale] when there is no such voice (any more). */
fun TextToSpeech.useReaderVoice(locale: Locale, name: String?) {
    language = locale
    if (name != null) readerVoices(locale).firstOrNull { it.name == name }?.let { voice = it }
}

/** Engines name languages with two letters or three ("pl", "pol"). */
private fun Locale.iso3(): String = try {
    isO3Language
} catch (_: MissingResourceException) {
    language
}
