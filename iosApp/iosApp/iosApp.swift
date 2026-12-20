// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

@main
struct iosApp: App {
    init() {
        PrayerReminders.shared.start()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}
