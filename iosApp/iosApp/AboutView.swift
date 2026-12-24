// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// "About": dedication, the app licence, licences and attributions of the bundled texts, links.
struct AboutView: View {
    var body: some View {
        List {
            Section {
                Text("I dedicate this app to my father.\n\"Eternal rest grant unto him, O Lord…\"\n\nThe app is still being developed. If you notice any errors, please contact the author.")
            }
            Section {
                Text("Copyright © 2019–2026 Bartlomiej Uliasz\n\nThis program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License, version 3 or (at your option) any later version. It comes with ABSOLUTELY NO WARRANTY.")
                    .font(.footnote)
                    .foregroundColor(.secondary)
            }
            Section {
                Text("Texts bundled with the app\n\nBreviary Prayer Book (open texts): an example text repository, not the official Liturgy of the Hours. Texts © their authors and translators, licensed under CC BY-SA 4.0 (Creative Commons Attribution-ShareAlike); the source of each text is listed in sources.yaml of github.com/buliasz/liturgia-horarum-texts.\n\nBreviarium Romanum 1962 (Latin): public-domain texts in the transcription of the Divinum Officium project (github.com/DivinumOfficium/divinum-officium), MIT License, Copyright (c) 2026 Divinum Officium. Not an official edition and not affiliated with the Divinum Officium Project.\n\nOther text sources added in the app are under their own licences.")
                    .font(.footnote)
                    .foregroundColor(.secondary)
            }
            Section {
                Text("Code\n\nThe engine of the Breviary of 1962 is a port of the code of the Divinum Officium project, MIT License, Copyright (c) 2026 Divinum Officium.")
                    .font(.footnote)
                    .foregroundColor(.secondary)
            }
            Section {
                NavigationLink("Licences") { LicensesView() }
                Link("Source code", destination: URL(string: "https://github.com/buliasz/liturgia-horarum-app")!)
            }
        }
        .navigationTitle("About")
        .navigationBarTitleDisplayMode(.inline)
    }
}
