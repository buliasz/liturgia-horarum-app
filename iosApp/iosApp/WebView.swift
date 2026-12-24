// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import AVFoundation
import SwiftUI
import WebKit
import sharedKit

final class OfficeSpeechController: NSObject, ObservableObject, AVSpeechSynthesizerDelegate {
    private struct SpeechLine {
        let text: String
        let domIndex: Int
    }

    @Published private(set) var isSpeaking = false
    @Published private(set) var isPreparing = false
    @Published private(set) var isPaused = false
    var canStop: Bool { isSpeaking || isPreparing || isPaused }
    @Published var errorMessage: String?
    @Published var speedMultiplier: Float = 1

    weak var webView: WKWebView?
    /// Language of the texts (BCP 47, e.g. "pl"); the voice is chosen for it.
    var language = "pl"

    /// Voice chosen in the settings for that language; nil for the default one.
    var voiceIdentifier: String?

    private var voice: AVSpeechSynthesisVoice? {
        ReaderVoiceModel.voice(language: language, identifier: voiceIdentifier)
    }

    private let synthesizer = AVSpeechSynthesizer()
    private var requestID = UUID()
    private var isExtractingText = false
    private var speechLines: [SpeechLine] = []
    private var currentLineIndex = 0
    private var activeUtterance: AVSpeechUtterance?
    private var isAudioSessionActive = false

    override init() {
        super.init()
        synthesizer.delegate = self
    }

    func toggleReading() {
        guard !isSpeaking, !isPreparing, !isPaused, !isExtractingText else { return }

        guard voice != nil else {
            errorMessage = String(localized: "No reader voice for the language of the texts is available on this device.")
            return
        }
        guard let webView else {
            errorMessage = String(localized: "Cannot read the prayer text.")
            return
        }

        let currentRequestID = UUID()
        requestID = currentRequestID
        isExtractingText = true
        isPreparing = true
        webView.evaluateJavaScript(LiturgyConstantsKt.prayerTextExtractionScript as String) { [weak self] result, error in
            DispatchQueue.main.async {
                guard let self, self.requestID == currentRequestID else { return }
                self.isExtractingText = false
                self.isPreparing = false

                if error != nil {
                    self.errorMessage = String(localized: "Could not read the prayer text.")
                    return
                }
                guard let encodedLines = result as? String,
                      let data = encodedLines.data(using: .utf8),
                      let decodedLines = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
                    self.errorMessage = String(localized: "No prayer text to read was found.")
                    return
                }
                self.speechLines = decodedLines.compactMap { line in
                    guard let text = line["text"] as? String,
                          let index = line["line"] as? Int,
                          !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                        return nil
                    }
                    return SpeechLine(text: text, domIndex: index)
                }
                guard !self.speechLines.isEmpty else {
                    self.errorMessage = String(localized: "No prayer text to read was found.")
                    return
                }
                guard self.voice != nil else {
                    self.errorMessage = String(localized: "No reader voice for the language of the texts is available on this device.")
                    return
                }
                self.currentLineIndex = 0
                self.speakCurrentLine()
            }
        }
    }

    func togglePlayback() {
        if isPreparing || isExtractingText {
            stop()
        } else if isPaused {
            if synthesizer.continueSpeaking() {
                isPaused = false
                isSpeaking = true
            }
        } else if isSpeaking {
            if synthesizer.pauseSpeaking(at: .immediate) {
                isSpeaking = false
                isPaused = true
            }
        } else {
            if speechLines.isEmpty {
                toggleReading()
            } else {
                speakCurrentLine()
            }
        }
    }

    func stop() {
        requestID = UUID()
        isExtractingText = false
        isPreparing = false
        isPaused = false
        synthesizer.stopSpeaking(at: .immediate)
        isSpeaking = false
        speechLines = []
        currentLineIndex = 0
        activeUtterance = nil
        clearPrayerLineHighlight()
        deactivateAudioSession()
    }

    func stopAndRewind() {
        stop()
    }

    func decreaseSpeed() {
        speedMultiplier = max(0.6, speedMultiplier - 0.1)
    }

    func increaseSpeed() {
        speedMultiplier = min(1.6, speedMultiplier + 0.1)
    }

    func speechSynthesizer(
        _ synthesizer: AVSpeechSynthesizer,
        willSpeakRangeOfSpeechString characterRange: NSRange,
        utterance: AVSpeechUtterance
    ) {
        guard activeUtterance === utterance,
              currentLineIndex < speechLines.count else { return }
        let lineIndex = speechLines[currentLineIndex].domIndex
        DispatchQueue.main.async { self.highlightPrayerLine(lineIndex) }
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didPause utterance: AVSpeechUtterance) {
        DispatchQueue.main.async {
            self.isSpeaking = false
            self.isPaused = true
        }
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didContinue utterance: AVSpeechUtterance) {
        DispatchQueue.main.async {
            self.isSpeaking = true
            self.isPaused = false
        }
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        DispatchQueue.main.async {
            guard self.activeUtterance === utterance else { return }
            self.activeUtterance = nil
            self.currentLineIndex += 1
            if self.currentLineIndex >= self.speechLines.count {
                self.isSpeaking = false
                self.isPaused = false
                self.speechLines = []
                self.currentLineIndex = 0
                self.clearPrayerLineHighlight()
                self.deactivateAudioSession()
            } else {
                self.speakCurrentLine()
            }
        }
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
        DispatchQueue.main.async {
            guard self.activeUtterance === utterance else { return }
            self.activeUtterance = nil
            self.isSpeaking = false
            self.isPaused = false
        }
    }

    private func speakCurrentLine() {
        guard currentLineIndex < speechLines.count,
              let voice else {
            errorMessage = String(localized: "No reader voice for the language of the texts is available on this device.")
            return
        }
        let line = speechLines[currentLineIndex]
        let utterance = AVSpeechUtterance(string: line.text)
        utterance.voice = voice
        utterance.rate = min(
            max(AVSpeechUtteranceDefaultSpeechRate * speedMultiplier, AVSpeechUtteranceMinimumSpeechRate),
            AVSpeechUtteranceMaximumSpeechRate
        )
        activateAudioSession()
        activeUtterance = utterance
        synthesizer.speak(utterance)
        isSpeaking = true
        isPaused = false
    }

    /// Spoken content must be audible with the ring/silent switch set to silent,
    /// so the reader uses the playback category instead of the default soloAmbient.
    private func activateAudioSession() {
        guard !isAudioSessionActive else { return }
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
            try session.setActive(true)
            isAudioSessionActive = true
        } catch {
            // The synthesizer still speaks through the default session.
        }
    }

    private func deactivateAudioSession() {
        guard isAudioSessionActive else { return }
        isAudioSessionActive = false
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    private func highlightPrayerLine(_ lineIndex: Int) {
        webView?.evaluateJavaScript(
            "window.highlightPrayerLine && window.highlightPrayerLine(\(lineIndex));",
            completionHandler: nil
        )
    }

    private func clearPrayerLineHighlight() {
        webView?.evaluateJavaScript(
            "window.clearPrayerLineHighlight && window.clearPrayerLineHighlight();",
            completionHandler: nil
        )
    }
}

struct WebView: UIViewRepresentable {
    let htmlContent: String
    let textZoom: Int
    let fontFamilyCss: String
    let dynamicTypeScale: CGFloat
    let speechController: OfficeSpeechController
    /// Remembers the text chosen in a list of the prayer: the key of the choice and the id of the option.
    let onTextChoice: (String, String) -> Void
    
    class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
        var onTextChoice: ((String, String) -> Void)? = nil
        var currentHtml: String? = nil
        var currentZoom: Int? = nil
        var currentFontCss: String? = nil
        var currentDynamicTypeScale: CGFloat? = nil
        
        func applyStyles(zoom: Int, fontCss: String, dynamicTypeScale: CGFloat, to webView: WKWebView) {
            let escapedFont = fontCss.replacingOccurrences(of: "'", with: "\\'")
            let scaledZoom = Int((CGFloat(zoom) * dynamicTypeScale).rounded())
            let js = """
            (function() {
                var style = document.getElementById('lh-zoom-style');
                if (!style) {
                    style = document.createElement('style');
                    style.id = 'lh-zoom-style';
                    document.head.appendChild(style);
                }
                style.innerHTML = 'html, body, p, div, table, td, th, select, option, span { font-size: \(scaledZoom)% !important; -webkit-text-size-adjust: \(scaledZoom)% !important; font-family: \(escapedFont) !important; }';
            })();
            """
            webView.evaluateJavaScript(js, completionHandler: nil)
        }
        
        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
            guard let choice = message.body as? [String: String], let key = choice["key"], let option = choice["option"] else { return }
            onTextChoice?(key, option)
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            if let zoom = currentZoom,
               let fontCss = currentFontCss,
               let dynamicTypeScale = currentDynamicTypeScale {
                applyStyles(zoom: zoom, fontCss: fontCss, dynamicTypeScale: dynamicTypeScale, to: webView)
            }
        }
    }
    
    func makeCoordinator() -> Coordinator {
        Coordinator()
    }
    
    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.userContentController.add(context.coordinator, name: "textChoice")
        let webView = WKWebView(frame: .zero, configuration: configuration)
        webView.isOpaque = false
        webView.backgroundColor = .clear
        webView.navigationDelegate = context.coordinator
        return webView
    }
    
    func updateUIView(_ uiView: WKWebView, context: Context) {
        let coordinator = context.coordinator
        speechController.webView = uiView
        coordinator.onTextChoice = onTextChoice
        
        if coordinator.currentHtml != htmlContent || coordinator.currentFontCss != fontFamilyCss {
            if coordinator.currentHtml != nil {
                speechController.stop()
            }
            coordinator.currentHtml = htmlContent
            coordinator.currentZoom = textZoom
            coordinator.currentFontCss = fontFamilyCss
            coordinator.currentDynamicTypeScale = dynamicTypeScale
            
            let bridgeScript = Self.createBridgeScript()
            let scaledZoom = Int((CGFloat(textZoom) * dynamicTypeScale).rounded())
            let injection = """
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=5.0">
            <style id="lh-zoom-style">
            html, body, p, div, table, td, th, select, option, span {
                font-size: \(scaledZoom)% !important;
                -webkit-text-size-adjust: \(scaledZoom)% !important;
                font-family: \(fontFamilyCss) !important;
            }
            </style>
            \(bridgeScript)
            """
            
            let finalHtml: String
            if let headRange = htmlContent.range(of: "</head>", options: .caseInsensitive) {
                var modified = htmlContent
                modified.insert(contentsOf: injection, at: headRange.lowerBound)
                finalHtml = modified
            } else {
                finalHtml = injection + htmlContent
            }
            
            uiView.loadHTMLString(finalHtml, baseURL: nil)
        } else if coordinator.currentZoom != textZoom || coordinator.currentDynamicTypeScale != dynamicTypeScale {
            coordinator.currentZoom = textZoom
            coordinator.currentDynamicTypeScale = dynamicTypeScale
            coordinator.applyStyles(
                zoom: textZoom,
                fontCss: fontFamilyCss,
                dynamicTypeScale: dynamicTypeScale,
                to: uiView
            )
        }
    }
    
    private static func createBridgeScript() -> String {
        return """
        <script id="lh-bridge-script">
        window.Android = {
            showToast: function(msg) {
                console.log("Toast: " + msg);
            },
            saveTextChoice: function(key, option) {
                window.webkit.messageHandlers.textChoice.postMessage({ key: key, option: option });
            }
        };
        </script>
        """
    }
}
