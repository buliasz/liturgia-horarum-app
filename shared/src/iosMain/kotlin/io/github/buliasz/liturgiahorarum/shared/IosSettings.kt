// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import platform.Foundation.NSUserDefaults

fun createIosSettings(): SharedSettings {
    val delegate = NSUserDefaults.standardUserDefaults
    return SharedSettings(NSUserDefaultsSettings(delegate))
}
