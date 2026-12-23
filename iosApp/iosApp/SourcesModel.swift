// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import sharedKit

/// A question or message of the text sources screen (one alert at a time).
enum SourcesAlert: Identifiable {
    /// A link from a QR code or a deep link, added only after the user's confirmation.
    case confirmLink(SourceLink)
    /// A `.zip` file opened with the app.
    case confirmZip(URL)
    case confirmRemove(SourcesModel.Row)
    case error(String)
    case info(String)

    var id: String {
        switch self {
        case .confirmLink(let link): return "link:\(link.source.id)"
        case .confirmZip(let url): return "zip:\(url.absoluteString)"
        case .confirmRemove(let row): return "remove:\(row.id)"
        case .error(let message): return "error:\(message)"
        case .info(let message): return "info:\(message)"
        }
    }
}

/// UI state and actions of the text sources screen. Used on the main thread only (Kotlin suspend functions
/// may be called from Swift only there).
final class SourcesModel: ObservableObject {
    struct Row: Identifiable {
        let source: ContentSource
        let title: String
        let subtitle: String
        let availableVersion: String?
        var id: String { source.id }
    }

    @Published private(set) var rows: [Row] = []
    @Published private(set) var activeSourceId: String = ""
    @Published private(set) var busyMessage: String?
    @Published var alert: SourcesAlert?
    /// Waits for the screen: an alert set during the opening animation is refused by UIKit and blocks the next ones.
    private var pendingAlert: SourcesAlert?
    /// Whether the screen is fully shown (set by the view).
    var isOnScreen = false {
        didSet { showPendingAlert() }
    }
    /// Closes what covers the screen (QR scanner, file picker, another alert) and then calls back; false when
    /// nothing does. Set by the view.
    var closeCover: ((@escaping () -> Void) -> Bool)?

    private let manager: ContentPackageManager
    /// Name of the bundled package (from the open database when it is the active one).
    private let bundledName: () -> String?
    /// Reopens the content database after the active package changed.
    private let reloadContent: () -> Void
    /// Called when the automatic check finds a new version of the active source.
    var onActiveUpdateAvailable: ((String) -> Void)?

    init(manager: ContentPackageManager, bundledName: @escaping () -> String?, reloadContent: @escaping () -> Void) {
        self.manager = manager
        self.bundledName = bundledName
        self.reloadContent = reloadContent
    }

    var activeSource: ContentSource { manager.activeSource }

    /// Shows [newAlert] now or as soon as the screen is shown and not covered.
    func showAlert(_ newAlert: SourcesAlert) {
        pendingAlert = newAlert
        let closing = closeCover? { [weak self] in
            self?.alert = nil
            // SwiftUI has to notice first that the closed sheet or alert is gone.
            DispatchQueue.main.async { self?.showPendingAlert() }
        } ?? false
        if !closing { showPendingAlert() }
    }

    private func showPendingAlert() {
        guard isOnScreen, let pending = pendingAlert else { return }
        pendingAlert = nil
        alert = pending
    }

    func refresh() {
        let bundled = String(localized: "Built into the app")
        var list: [Row] = []
        if manager.showsBundled {
            list.append(
                bundledName().map { Row(source: ContentSource.Bundled.shared, title: $0, subtitle: bundled, availableVersion: nil) }
                    ?? Row(source: ContentSource.Bundled.shared, title: bundled, subtitle: "", availableVersion: nil)
            )
        }
        list += manager.sources().map(row)
        rows = list
        activeSourceId = manager.activeSource.id
    }

    private func row(_ s: InstalledSource) -> Row {
        let origin: String
        if let gh = s.source as? ContentSource.GitHubRepository {
            origin = gh.slug
        } else if s.source is ContentSource.ImportedFile {
            origin = String(localized: "Imported file")
        } else {
            origin = String(localized: "Built into the app")
        }
        let version = s.version.map { String(localized: "version \($0)") }
        return Row(
            source: s.source,
            title: s.name ?? origin,
            subtitle: [origin, version].compactMap { $0 }.joined(separator: " · "),
            availableVersion: s.availableVersion
        )
    }

    func activate(_ source: ContentSource) {
        guard busyMessage == nil, source != manager.activeSource else { return }
        manager.activate(source: source)
        reloadContent()
        refresh()
    }

    func remove(_ source: ContentSource) {
        guard busyMessage == nil else { return }
        let wasActive = source == manager.activeSource
        manager.remove(source: source)
        if wasActive { reloadContent() }
        refresh()
    }

    /// A link typed by the user: added right away.
    func addLink(_ text: String) {
        guard let link = SourceLink.companion.parse(text: text) else {
            alert = .error(String(localized: "This is not a link to a text source."))
            return
        }
        add(link)
    }

    /// A link scanned or opened with the app: added after confirmation.
    func confirmLink(_ text: String) {
        if let link = SourceLink.companion.parse(text: text) {
            alert = .confirmLink(link)
        } else {
            alert = .error(String(localized: "This is not a link to a text source."))
        }
    }

    func add(_ link: SourceLink) {
        run(String(localized: "Downloading texts…")) { [manager] in
            try await manager.add(link: link)
        }
    }

    func importZip(_ url: URL) {
        run(String(localized: "Importing texts…")) { [manager] in
            let target = FileManager.default.temporaryDirectory
                .appendingPathComponent("import-\(Int64(Date().timeIntervalSince1970 * 1000)).zip")
            let scoped = url.startAccessingSecurityScopedResource()
            defer {
                if scoped { url.stopAccessingSecurityScopedResource() }
                try? FileManager.default.removeItem(at: target)
                // Files opened with the app are copied to Documents/Inbox; they are not needed any more.
                if url.path.contains("/Documents/Inbox/") { try? FileManager.default.removeItem(at: url) }
            }
            try FileManager.default.copyItem(at: url, to: target)
            return try await manager.importZip(zipPath: target.path)
        }
    }

    func checkForUpdates() {
        run(String(localized: "Checking for updates…"), reloadOnInstall: false) { [manager] in
            for s in manager.sources() where s.source is ContentSource.GitHubRepository {
                let result = try await manager.checkForUpdate(source: s.source, minIntervalMillis: 0)
                if result is SourceResult.Failed { return result }
            }
            return nil
        } completion: { [weak self] in
            guard let self else { return }
            if self.rows.allSatisfy({ $0.availableVersion == nil }) {
                self.alert = .info(String(localized: "All texts are up to date."))
            }
        }
    }

    func update(_ source: ContentSource) {
        run(String(localized: "Downloading texts…")) { [manager] in
            try await manager.update(source: source)
        }
    }

    /// Automatic check of the active source, at most once a day.
    func checkActiveSourceInBackground() {
        guard let source = manager.activeSource as? ContentSource.GitHubRepository else { return }
        Task { @MainActor [manager, weak self] in
            let result = try? await manager.checkForUpdate(source: source, minIntervalMillis: 24 * 60 * 60 * 1000)
            if let update = result as? SourceResult.UpdateAvailable {
                self?.onActiveUpdateAvailable?(update.version)
            }
        }
    }

    private func run(
        _ message: String,
        reloadOnInstall: Bool = true,
        action: @escaping @MainActor () async throws -> SourceResult?,
        completion: (() -> Void)? = nil
    ) {
        guard busyMessage == nil else { return }
        busyMessage = message
        Task { @MainActor [weak self] in
            let result: SourceResult?
            do {
                result = try await action()
            } catch {
                result = SourceResult.Failed(kind: .storage, detail: error.localizedDescription)
            }
            guard let self else { return }
            self.busyMessage = nil
            if let installed = result as? SourceResult.Installed,
               reloadOnInstall, installed.entry.source == self.manager.activeSource {
                self.reloadContent()
            }
            self.refresh()
            if let failed = result as? SourceResult.Failed {
                self.showAlert(.error(Self.errorMessage(kind: failed.kind, detail: failed.detail)))
            } else {
                completion?()
            }
        }
    }

    static func errorMessage(kind: PackageErrorKind, detail: String?) -> String {
        let text: String
        switch kind {
        case .notAPackage:
            text = String(localized: "This file is not a text package (no manifest.json with content.db, or manifest.yaml).")
        case .unsupportedSchema:
            text = String(localized: "This text package needs a newer version of the app.")
        case .checksumMismatch:
            text = String(localized: "The package is damaged (checksum mismatch). Try downloading it again.")
        case .invalidContent:
            text = String(localized: "The texts contain errors:")
        case .network:
            text = String(localized: "Cannot connect to the server. Try again later.")
        case .accessDenied:
            text = String(localized: "No access to the repository. The access code is wrong or has expired — scan a new QR code.")
        case .notFound:
            text = String(localized: "No repository or text package found. Check the address or the access code.")
        case .rateLimited:
            text = String(localized: "The server is temporarily limiting requests. Try again in an hour.")
        default:
            text = String(localized: "Could not save the texts on the device.")
        }
        if kind == .invalidContent, let detail { return "\(text)\n\n\(detail)" }
        return text
    }
}
