// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

/** The voice that reads the prayers aloud: what both platforms share about choosing it. */
object ReaderVoice {
	/** Language code without the region: "en" for "en-US". */
	fun baseLanguage(tag: String): String = tag.substringBefore('-').substringBefore('_').lowercase()

	/** A sentence that lets the user hear a voice, in the [language] of the texts. */
	fun sample(language: String): String = when (baseLanguage(language)) {
		"pl" -> "Tak będzie brzmiał głos czytający modlitwy."
		"en" -> "This is how the prayers will be read."
		"la" -> "In nomine Patris, et Filii, et Spiritus Sancti. Amen."
		else -> "Amen. Alleluia."
	}
}
