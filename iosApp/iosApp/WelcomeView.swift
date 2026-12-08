// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// First run: the choice of a text source. `onBreviary1962` and `onOpenEdition` are nil when the build does not ship that package.
struct WelcomeView: View {
    let design: Font.Design
    let onBreviary1962: (() -> Void)?
    let onOpenEdition: (() -> Void)?
    let onOwnSource: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("Welcome")
                    .font(.system(.largeTitle, design: design).bold())
                Text("The official translations of the Liturgy of the Hours are protected by copyright, so this app does not include them. Choose where the texts should come from:")
                    .font(.system(.body, design: design))
                if let onBreviary1962 {
                    choice(
                        icon: "building.columns",
                        title: "Breviarium Romanum 1962 (Latin)",
                        text: "The complete Roman Breviary from before the liturgical reform, according to the rubrics of 1960: every hour from Matins to Compline, the whole year, in Latin. Texts of the Divinum Officium project.",
                        action: onBreviary1962
                    )
                }
                if let onOpenEdition {
                    choice(
                        icon: "book",
                        title: "Breviary Prayer Book (open texts)",
                        text: "Not the official Liturgy of the Hours: for licensing reasons, a prayer book of Catholic texts in English arranged like the breviary — public-domain texts, free translations and texts written for the project. It is also an example of how to prepare a repository of the official texts for this app.",
                        action: onOpenEdition
                    )
                }
                choice(
                    icon: "qrcode.viewfinder",
                    title: "Add your own source",
                    text: "A QR code, a link or a text package file — for example texts shared by your community.",
                    action: onOwnSource
                )
                Text("You can change this later in Settings → Text source.")
                    .font(.system(.footnote, design: design))
                    .foregroundColor(.secondary)
                Text("Bishops' conferences, religious orders and publishers: if the licence of your texts allows it, you are welcome to extend our free repository; if not, publish them in a private repository and share access with QR codes. See the project page.")
                    .font(.system(.subheadline, design: design))
                    .foregroundColor(.secondary)
                    .padding(.top, 12)
                Button("Project page") {
                    if let url = URL(string: "https://github.com/buliasz/liturgia-horarum-app") {
                        UIApplication.shared.open(url)
                    }
                }
                .font(.system(.subheadline, design: design))
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Color(UIColor.systemGroupedBackground).ignoresSafeArea())
    }

    private func choice(icon: String, title: LocalizedStringKey, text: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(alignment: .top, spacing: 16) {
                Image(systemName: icon)
                    .font(.title2)
                    .foregroundColor(.accentColor)
                    .frame(width: 32)
                VStack(alignment: .leading, spacing: 4) {
                    Text(title)
                        .font(.system(.headline, design: design))
                        .foregroundColor(.primary)
                    Text(text)
                        .font(.system(.subheadline, design: design))
                        .foregroundColor(.secondary)
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .padding(16)
            .background(Color(UIColor.secondarySystemGroupedBackground))
            .clipShape(RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
    }
}
