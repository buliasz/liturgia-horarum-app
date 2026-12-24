// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class LicenseDocumentTest {
    @Test
    fun wrappedLinesAreJoinedAndRulesDropped() {
        val text = "   TITLE\n   Version 1\n\n=====\n\n  a. first line\n     second line\n \nlast\n"
        assertEquals(listOf("TITLE Version 1", "a. first line second line", "last"), LicenseDocument.paragraphs(text))
    }
}
