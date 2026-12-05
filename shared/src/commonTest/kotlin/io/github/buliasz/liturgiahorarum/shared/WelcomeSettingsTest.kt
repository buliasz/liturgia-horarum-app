// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WelcomeSettingsTest {
    @Test
    fun testWelcomeOnlyOnTheFirstRun() {
        val settings = SharedSettings(FakeSettings())
        assertTrue(settings.needsWelcome)
        settings.welcomeShown = true
        assertFalse(settings.needsWelcome)
    }

    @Test
    fun testNoWelcomeWhenASourceWasChosenBefore() {
        val settings = SharedSettings(FakeSettings())
        settings.contentSourceId = ContentSource.ImportedFile("a").id
        assertFalse(settings.needsWelcome)
    }
}
