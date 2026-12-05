// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// First run: the choice of a text source. `onOpenEdition` is nil when the build has no bundled texts.
struct WelcomeView: View {
    let design: Font.Design
    let onOpenEdition: (() -> Void)?
    let onOwnSource: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("Welcome")
                    .font(.system(.largeTitle, design: design).bold())
                Text("The official translations of the Liturgy of the Hours are protected by copyright, so this app does not include them. Choose where the texts should come from:")
                    .font(.system(.body, design: design))
                if let onOpenEdition {
                    choice(
                        icon: "book",
                        title: "Liturgy of the Hours — open edition",
                        text: "Experimental and incomplete, in English: the psalter and the short readings from the World English Bible (public domain). The other parts are still being prepared — help is welcome.",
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
                Text("Episcopal conferences and publishers: if you can make the official texts available to this free app, please get in touch through the project page.")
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
