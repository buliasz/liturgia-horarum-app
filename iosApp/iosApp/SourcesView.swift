// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI
import UniformTypeIdentifiers
import sharedKit

/// Text sources: the bundled package, GitHub repositories and imported `.zip` files.
struct SourcesView: View {
    @ObservedObject var model: SourcesModel
    let design: Font.Design
    @State private var linkText = ""
    @State private var showingScanner = false
    @State private var scannedText: String?
    @State private var showingImporter = false

    var body: some View {
        Form {
            Section(
                header: Text("Sources"),
                footer: Text("The built-in Breviary Prayer Book (open texts) is first of all an example of a text repository: it shows how to prepare a repository of the official texts for this app. It is not the official Breviary (Liturgy of the Hours) of the Church, but it holds real Catholic texts under open licences, arranged like the Breviary: public-domain texts, free translations and texts written for the project. Bishops' conferences and religious organizations are welcome to extend the common repository, if the licence of their texts allows it, or to publish their texts in a private repository shared with QR codes.")
            ) {
                ForEach(model.rows) { row in
                    sourceRow(row)
                }
            }

            Section(
                header: Text("Add source"),
                footer: Text("Texts come from GitHub repositories or from .zip files. The QR code of a restricted repository contains an access code — share it only with authorized people.")
            ) {
                Button {
                    showingScanner = true
                } label: {
                    Label("Scan QR code", systemImage: "qrcode.viewfinder")
                }
                HStack {
                    TextField("Link or repository address", text: $linkText)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                        .keyboardType(.URL)
                        .submitLabel(.go)
                        .onSubmit(addTypedLink)
                    Button("Add", action: addTypedLink)
                        .buttonStyle(.borderless)
                        .disabled(linkText.trimmingCharacters(in: .whitespaces).isEmpty)
                }
                Button {
                    showingImporter = true
                } label: {
                    Label("Import .zip file", systemImage: "doc.zipper")
                }
            }

            Section {
                Button {
                    model.checkForUpdates()
                } label: {
                    Label("Check for updates", systemImage: "arrow.triangle.2.circlepath")
                }
                .disabled(!model.rows.contains { $0.source is ContentSource.GitHubRepository })
            }
        }
        .navigationTitle(Text("Text source"))
        .navigationBarTitleDisplayMode(.inline)
        .disabled(model.busyMessage != nil)
        .overlay {
            if let message = model.busyMessage {
                BusyView(message: message, design: design)
            }
        }
        .onAppear { model.refresh() }
        .background(ScreenState(model: model) {
            showingScanner = false
            showingImporter = false
        })
        .alert(item: $model.alert, content: alert)
        .sheet(isPresented: $showingScanner, onDismiss: {
            if let text = scannedText {
                scannedText = nil
                model.confirmLink(text)
            }
        }) {
            QRScannerSheet { scannedText = $0 }
        }
        .fileImporter(isPresented: $showingImporter, allowedContentTypes: [.zip]) { result in
            if case .success(let url) = result {
                model.importZip(url)
            }
        }
    }

    private func sourceRow(_ row: SourcesModel.Row) -> some View {
        let isActive = row.id == model.activeSourceId
        return HStack(spacing: 12) {
            Image(systemName: isActive ? "checkmark.circle.fill" : "circle")
                .foregroundColor(isActive ? .accentColor : .secondary)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(row.title)
                if !row.subtitle.isEmpty {
                    Text(row.subtitle)
                        .font(.footnote)
                        .foregroundColor(.secondary)
                }
                if let version = row.availableVersion {
                    Text("Update available: \(version)")
                        .font(.footnote)
                        .foregroundColor(.accentColor)
                }
            }
            Spacer()
            if row.availableVersion != nil {
                Button("Update") { model.update(row.source) }
                    .buttonStyle(.borderless)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture { model.activate(row.source) }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isActive ? [.isButton, .isSelected] : .isButton)
        .swipeActions {
            if !(row.source is ContentSource.Bundled) {
                Button(role: .destructive) {
                    model.alert = .confirmRemove(row)
                } label: {
                    Label("Remove", systemImage: "trash")
                }
            }
        }
    }

    private func addTypedLink() {
        let text = linkText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        linkText = ""
        model.addLink(text)
    }

    private func alert(_ alert: SourcesAlert) -> Alert {
        switch alert {
        case .confirmLink(let link):
            var message = String(localized: "Repository: \(link.source.slug)")
            if link.token != nil {
                message += "\n" + String(localized: "The link contains an access code.")
            }
            return Alert(
                title: Text("Add a text source?"),
                message: Text(message),
                primaryButton: .default(Text("Add")) { model.add(link) },
                secondaryButton: .cancel()
            )
        case .confirmZip(let url):
            return Alert(
                title: Text("Import texts?"),
                message: Text("The texts from this file will be installed and made active."),
                primaryButton: .default(Text("Import")) { model.importZip(url) },
                secondaryButton: .cancel()
            )
        case .confirmRemove(let row):
            return Alert(
                title: Text("Remove source?"),
                message: Text("The source “\(row.title)” and the texts downloaded from it will be removed from this device."),
                primaryButton: .destructive(Text("Remove")) { model.remove(row.source) },
                secondaryButton: .cancel()
            )
        case .error(let message):
            return Alert(title: Text("Something went wrong"), message: Text(message), dismissButton: .default(Text("OK")))
        case .info(let message):
            return Alert(title: Text(message), dismissButton: .default(Text("OK")))
        }
    }
}

/// Tells the model when the screen is fully shown (`onAppear` comes already before the opening animation)
/// and closes what covers it.
private struct ScreenState: UIViewControllerRepresentable {
    let model: SourcesModel
    let onCoverClosed: () -> Void

    func makeUIViewController(context: Context) -> Controller {
        let controller = Controller()
        controller.model = model
        controller.onCoverClosed = onCoverClosed
        model.closeCover = { [weak controller] in controller?.closeCover(then: $0) ?? false }
        return controller
    }

    func updateUIViewController(_ controller: Controller, context: Context) {
        controller.onCoverClosed = onCoverClosed
    }

    final class Controller: UIViewController {
        weak var model: SourcesModel?
        var onCoverClosed: (() -> Void)?

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            model?.isOnScreen = true
        }

        override func viewWillDisappear(_ animated: Bool) {
            super.viewWillDisappear(animated)
            model?.isOnScreen = false
        }

        func closeCover(then completion: @escaping () -> Void) -> Bool {
            guard let cover = presentedViewController, let presenter = cover.presentingViewController else { return false }
            presenter.dismiss(animated: true) { [weak self] in
                self?.onCoverClosed?()
                completion()
            }
            return true
        }
    }
}

private struct BusyView: View {
    let message: String
    let design: Font.Design

    var body: some View {
        ZStack {
            Color.black.opacity(0.25).ignoresSafeArea()
            VStack(spacing: 16) {
                ProgressView()
                Text(message)
                    .font(.system(.body, design: design))
                    .multilineTextAlignment(.center)
            }
            .padding(24)
            .background(Color(UIColor.secondarySystemGroupedBackground))
            .clipShape(RoundedRectangle(cornerRadius: 14))
            .padding(40)
            .accessibilityElement(children: .combine)
        }
    }
}
