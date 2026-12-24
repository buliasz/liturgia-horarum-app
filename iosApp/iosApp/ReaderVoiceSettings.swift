// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import AVFoundation
import SwiftUI
import sharedKit

/// The voice that reads the prayers, chosen separately for every language of the texts.
final class ReaderVoiceModel: NSObject, ObservableObject, AVSpeechSynthesizerDelegate {
    let language: String
    @Published private(set) var voices: [AVSpeechSynthesisVoice] = []
    /// Identifier of the chosen voice; nil for the default one, also when the chosen voice was removed.
    @Published private(set) var chosen: String?

    private let settings: SharedSettings
    private let synthesizer = AVSpeechSynthesizer()

    init(settings: SharedSettings, language: String) {
        self.settings = settings
        self.language = language
        super.init()
        synthesizer.delegate = self
        refresh()
    }

    /// Reads the voices again: the user may have downloaded or removed some in the system settings.
    func refresh() {
        voices = Self.installed(language: language)
        let saved = settings.getReaderVoice(language: language)
        chosen = voices.contains { $0.identifier == saved } ? saved : nil
    }

    func choose(_ identifier: String?) {
        settings.setReaderVoice(language: language, voiceId: identifier)
        chosen = identifier
    }

    func listen(to identifier: String?) {
        synthesizer.stopSpeaking(at: .immediate)
        let utterance = AVSpeechUtterance(string: ReaderVoice.shared.sample(language: language))
        utterance.voice = Self.voice(language: language, identifier: identifier)
        // Audible also with the ring/silent switch set to silent, like the reader itself.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
        try? AVAudioSession.sharedInstance().setActive(true)
        synthesizer.speak(utterance)
    }

    func stopListening() {
        synthesizer.stopSpeaking(at: .immediate)
        releaseAudio()
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        DispatchQueue.main.async { [weak self] in self?.releaseAudio() }
    }

    private func releaseAudio() {
        guard !synthesizer.isSpeaking else { return }
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    func label(_ voice: AVSpeechSynthesisVoice) -> String {
        var details: [String] = []
        if Set(voices.map(\.language)).count > 1,
           let region = voice.language.split(separator: "-").last,
           let name = Locale.current.localizedString(forRegionCode: String(region)) {
            details.append(name)
        }
        // Some systems already put the quality in the name: "Zosia (Enhanced)".
        if !voice.name.contains("(") {
            if voice.quality == .enhanced {
                details.append(String(localized: "enhanced"))
            } else if #available(iOS 16.0, *), voice.quality == .premium {
                details.append(String(localized: "premium"))
            }
        }
        return details.isEmpty ? voice.name : "\(voice.name) – \(details.joined(separator: ", "))"
    }

    var chosenLabel: String {
        voices.first { $0.identifier == chosen }.map(label) ?? String(localized: "System default")
    }

    /// The voice called [identifier], or the default voice of the language when there is no such voice (any more).
    static func voice(language: String, identifier: String?) -> AVSpeechSynthesisVoice? {
        identifier.flatMap { AVSpeechSynthesisVoice(identifier: $0) }
            ?? AVSpeechSynthesisVoice(language: language)
            ?? installed(language: language).first
    }

    private static func installed(language: String) -> [AVSpeechSynthesisVoice] {
        let base = ReaderVoice.shared.baseLanguage(tag: language)
        return AVSpeechSynthesisVoice.speechVoices()
            .filter { voice in
                guard ReaderVoice.shared.baseLanguage(tag: voice.language) == base else { return false }
                // Joke voices (bells, robots) are not for prayers.
                if #available(iOS 17.0, *) { return !voice.voiceTraits.contains(.isNoveltyVoice) }
                return true
            }
            .sorted { ($0.language, $0.name, $0.identifier) < ($1.language, $1.name, $1.identifier) }
    }
}

struct ReaderVoiceSection: View {
    let design: Font.Design
    @StateObject private var model: ReaderVoiceModel

    init(settings: SharedSettings, language: String, design: Font.Design) {
        self.design = design
        _model = StateObject(wrappedValue: ReaderVoiceModel(settings: settings, language: language))
    }

    var body: some View {
        Section(header: Text("Reader")) {
            NavigationLink {
                ReaderVoiceView(model: model)
                    .applyAppFontDesign(design)
            } label: {
                HStack {
                    Text("Reader voice")
                    Spacer()
                    Text(model.chosenLabel)
                        .foregroundColor(.secondary)
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
            }
        }
    }
}

private struct ReaderVoiceView: View {
    @ObservedObject var model: ReaderVoiceModel

    var body: some View {
        List {
            Section {
                row(String(localized: "System default"), identifier: nil)
                ForEach(model.voices, id: \.identifier) { voice in
                    row(model.label(voice), identifier: voice.identifier)
                }
            } footer: {
                Text("Language of the texts: \(languageName). You can download more voices in system Settings > Accessibility > Spoken Content > Voices. Siri voices are not available to other apps.")
            }
        }
        .navigationTitle("Reader voice")
        .navigationBarTitleDisplayMode(.inline)
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
            model.refresh()
        }
        .onDisappear { model.stopListening() }
    }

    private var languageName: String {
        Locale.current.localizedString(forLanguageCode: model.language) ?? model.language
    }

    private func row(_ label: String, identifier: String?) -> some View {
        let selected = model.chosen == identifier
        return HStack {
            Button {
                model.choose(identifier)
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: selected ? "largecircle.fill.circle" : "circle")
                        .foregroundColor(selected ? .accentColor : .secondary)
                    Text(label)
                        .foregroundColor(.primary)
                    Spacer(minLength: 0)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .accessibilityAddTraits(selected ? .isSelected : [])
            Button("Listen") { model.listen(to: identifier) }
                .foregroundColor(.accentColor)
        }
        // Without it a tap anywhere in the row presses both buttons.
        .buttonStyle(.borderless)
    }
}
