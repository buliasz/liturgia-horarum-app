// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReaderVoiceTest {
    @Test
    fun testVoiceIsRememberedForEachLanguage() {
        val settings = SharedSettings(FakeSettings())
        assertNull(settings.getReaderVoice("pl"))
        settings.setReaderVoice("pl", "voice-a")
        settings.setReaderVoice("en-US", "voice-b")
        assertEquals("voice-a", settings.getReaderVoice("pl-PL"))
        assertEquals("voice-b", settings.getReaderVoice("en"))
        settings.setReaderVoice("pl", null)
        assertNull(settings.getReaderVoice("pl"))
        assertEquals("voice-b", settings.getReaderVoice("en"))
    }
}
