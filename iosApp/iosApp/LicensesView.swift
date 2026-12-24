// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI
import sharedKit

/// The licence texts shipped with the app (the same files as on Android).
struct LicensesView: View {
    var body: some View {
        List(LicenseDocument.companion.all, id: \.fileName) { document in
            NavigationLink(Self.title(of: document)) {
                LicenseTextView(document: document)
                    .navigationTitle(Self.title(of: document))
            }
        }
        .navigationTitle("Licences")
        .navigationBarTitleDisplayMode(.inline)
    }

    private static func title(of document: LicenseDocument) -> String {
        document.title ?? String(localized: "Notices and components")
    }
}

private struct LicenseTextView: View {
    let document: LicenseDocument
    @State private var paragraphs: [String] = []

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 10) {
                ForEach(Array(paragraphs.enumerated()), id: \.offset) { _, paragraph in
                    Text(verbatim: paragraph)
                        .font(.footnote)
                        .textSelection(.enabled)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding()
        }
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            guard paragraphs.isEmpty,
                  let url = Bundle.main.url(forResource: document.fileName, withExtension: nil, subdirectory: "licenses"),
                  let text = try? String(contentsOf: url, encoding: .utf8) else { return }
            paragraphs = LicenseDocument.companion.paragraphs(text: text)
        }
    }
}
