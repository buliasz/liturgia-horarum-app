// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// First run: the choice of a text source. `onBreviary1962` and `onOpenEdition` are nil when the build does not ship that package.
struct WelcomeView: View {
    let design: Font.Design
    let onBreviary1962: (() -> Void)?
    let onOpenEdition: (() -> Void)?
    let onOwnSource: () -> Void
    @State private var invitationExpanded = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("Welcome")
                    .font(.system(.largeTitle, design: design).bold())
                Text("Official translations are protected by copyright and not included. Choose a text source:")
                    .font(.system(.body, design: design))
                if let onOpenEdition {
                    ChoiceCard(
                        design: design,
                        icon: "book",
                        title: "Breviary Prayer Book (open texts)",
                        text: "Catholic texts in English, arranged like the breviary. NOT THE OFFICIAL BREVIARY.",
                        details: "An example of a text repository: it shows how to prepare the official texts for this app. It is not the official breviary, but it holds real Catholic texts in English under open licences — public-domain texts, free translations and texts written for the project — arranged like the breviary.",
                        badge: "Recommended for your first visit",
                        action: onOpenEdition
                    )
                }
                if let onBreviary1962 {
                    ChoiceCard(
                        design: design,
                        icon: "building.columns",
                        title: "Breviarium Romanum 1962 (Latin language)",
                        text: "The complete Roman Breviary from before the reform, in Latin.",
                        details: "The complete Roman Breviary from before the liturgical reform, according to the rubrics of 1960: every hour from Matins to Compline, the whole year, in Latin, the language of the Church's liturgy at that time. Texts of the Divinum Officium project.",
                        action: onBreviary1962
                    )
                }
                ChoiceCard(
                    design: design,
                    icon: "qrcode.viewfinder",
                    title: "Add your own source",
                    text: "A QR code, a link or a text package file.",
                    action: onOwnSource
                )
                Text("You can change this later in Settings → Text source.")
                    .font(.system(.footnote, design: design))
                    .foregroundColor(.secondary)
                VStack(alignment: .leading, spacing: 8) {
                    ExpandableText(
                        text: "Do you publish liturgical texts? Share them in this app.",
                        details: "Bishops' conferences, religious orders and publishers: if the licence of your texts allows it, you are welcome to extend our free repository; if not, publish them in a private repository and share access with QR codes. See the project page.",
                        expanded: invitationExpanded
                    )
                    HStack(spacing: 24) {
                        MoreButton(expanded: $invitationExpanded)
                        if invitationExpanded {
                            Button("Project page") {
                                if let url = URL(string: "https://github.com/buliasz/liturgia-horarum-app") {
                                    UIApplication.shared.open(url)
                                }
                            }
                        }
                    }
                }
                .font(.system(.subheadline, design: design))
                .padding(.top, 12)
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Color(UIColor.systemGroupedBackground).ignoresSafeArea())
    }
}

/// A text source to choose. With `details` a "More" button replaces the short `text` with them.
/// A `badge` above the title and an accent border mark the recommended choice.
private struct ChoiceCard: View {
    let design: Font.Design
    let icon: String
    let title: LocalizedStringKey
    let text: LocalizedStringKey
    var details: LocalizedStringKey? = nil
    var badge: LocalizedStringKey? = nil
    let action: () -> Void
    @State private var expanded = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button(action: action) {
                HStack(alignment: .top, spacing: 16) {
                    Image(systemName: icon)
                        .font(.title2)
                        .foregroundColor(.accentColor)
                        .frame(width: 32)
                    VStack(alignment: .leading, spacing: 4) {
                        if let badge {
                            Text(badge)
                                .font(.system(.caption, design: design).bold())
                                .foregroundColor(Color(UIColor.systemBackground))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 3)
                                .background(Capsule().fill(Color.accentColor))
                                .padding(.bottom, 2)
                        }
                        Text(title)
                            .font(.system(.headline, design: design))
                            .foregroundColor(.primary)
                        ExpandableText(text: text, details: details, expanded: expanded)
                    }
                    .multilineTextAlignment(.leading)
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            // Outside the choice button, so that it does not choose the source.
            if details != nil {
                MoreButton(expanded: $expanded)
                    .padding(.leading, 48)
            }
        }
        .font(.system(.subheadline, design: design))
        .padding(16)
        .background(Color(UIColor.secondarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay {
            if badge != nil {
                RoundedRectangle(cornerRadius: 12).strokeBorder(Color.accentColor, lineWidth: 1.5)
            }
        }
    }
}

private struct ExpandableText: View {
    let text: LocalizedStringKey
    let details: LocalizedStringKey?
    let expanded: Bool

    var body: some View {
        Text(expanded ? details ?? text : text)
            .foregroundColor(.secondary)
    }
}

private struct MoreButton: View {
    @Binding var expanded: Bool

    var body: some View {
        Button {
            withAnimation { expanded.toggle() }
        } label: {
            Text(expanded ? LocalizedStringKey("Less") : LocalizedStringKey("More"))
                .padding(.vertical, 6)
                .contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
    }
}
