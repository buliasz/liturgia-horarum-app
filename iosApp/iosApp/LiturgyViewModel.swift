// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import SwiftUI
import UIKit
import sharedKit

class LiturgyViewModel: ObservableObject {
    private var content: OpenContentDatabase
    private var service: LiturgyService
    /// The Breviarium Romanum 1962 engine, when the active package is that breviary.
    private(set) var breviary1962: Breviary1962Service? = nil
    /// The office of the selected day in the Breviarium Romanum 1962.
    @Published var office1962: Office1962? = nil
    let settings: SharedSettings
    private let packageManager: ContentPackageManager
    /// Text sources screen; created at the end of init.
    private(set) var sources: SourcesModel!
    @Published var showingSources = false
    /// New version of the active text source found by the automatic check.
    @Published var availableTextUpdate: String? = nil
    
    @Published var htmlContent: String? = nil
    @Published var currentOfficeTitle: String = ""
    @Published var showingContent = false
    @Published var showingFeastSelection = false
    @Published var availableFeasts: [FeastInfo] = []
    @Published var pendingOfficeName: String? = nil
    @Published var selectedDate = Date() {
        didSet {
            refreshDayFeasts()
        }
    }
    @Published var availableFeastsToday: [FeastInfo] = []
    @Published var selectedFeastToday: FeastInfo? = nil
    @Published var availableEveningFeasts: [FeastInfo] = []
    @Published var selectedEveningFeast: FeastInfo? = nil
    @Published var hasEveningExtraFeasts: Bool = false
    @Published var errorMessage: String? = nil
    @Published var showingError = false
    @Published var textZoom: Int = 100
    @Published var isExportingEpub = false
    @Published var epubExportURL: URL? = nil
    @Published var epubExportError: String? = nil
    
    // Settings properties
    @Published var diocese: String {
        didSet {
            settings.diocese = diocese
            refreshDayFeasts()
        }
    }
    @Published var congregation: String {
        didSet {
            settings.congregation = congregation
            refreshDayFeasts()
        }
    }
    @Published var isMoreDetailed: Bool {
        didSet { settings.isMoreDetailed = isMoreDetailed }
    }
    /// What a memorial without a text of its own takes first: the Commons (true) or the weekday.
    @Published var preferCommonTexts: Bool {
        didSet { settings.preferCommonTexts = preferCommonTexts }
    }
    @Published var appTheme: Int {
        didSet { settings.appTheme = Int32(appTheme) }
    }
    @Published var appFont: Int {
        didSet { settings.appFont = Int32(appFont) }
    }
    
    // UI Dialog & Navigation states
    @Published var showingSettings: Bool = false
    @Published var showingAbout: Bool = false
    /// First run: the choice of a text source.
    @Published var showingWelcome: Bool = false
    
    init() {
        SharedText.shared.uiLanguage = Bundle.main.preferredLocalizations.first ?? "en"
        let s = IosSettingsKt.createIosSettings()
        let content = OpenContentDatabase(factory: DriverFactory(), settings: s)
        self.settings = s
        self.content = content
        self.service = LiturgyService(database: content.database, settings: s)
        self.breviary1962 = service.isBreviary1962 ? Breviary1962Service(database: content.database, settings: s) : nil
        self.packageManager = ContentPackageManager(storage: DriverFactory(), settings: s, secrets: KeychainSecretStore())
        self.textZoom = Int(s.textZoom)
        
        self.diocese = s.diocese
        self.congregation = s.congregation
        self.isMoreDetailed = s.isMoreDetailed
        self.preferCommonTexts = s.preferCommonTexts
        self.appTheme = Int(s.appTheme)
        self.appFont = Int(s.appFont)
        self.showingWelcome = s.needsWelcome
        
        refreshDayFeasts()

        let manager = packageManager
        sources = SourcesModel(
            manager: manager,
            bundledName: { [weak self] in
                manager.activeSource is ContentSource.Bundled ? self?.service.packageInfo.name : nil
            },
            reloadContent: { [weak self] in self?.reloadContent() }
        )
        sources.onActiveUpdateAvailable = { [weak self] version in self?.availableTextUpdate = version }
        sources.checkActiveSourceInBackground()

        PrayerReminders.shared.onOpened = { [weak self] in
            self?.showingContent = false
            self?.selectedDate = Date()
        }
    }

    /// False when no texts are installed (a build without a bundled package and no source added).
    var hasContent: Bool { service.hasContent }

    /// The texts have Commons of the saints: only then a memorial has texts to choose from.
    var hasCommons: Bool { service.hasCommons }

    /// Language of the texts, for the text-to-speech voice.
    var contentLanguage: String { service.contentLanguage }

    /// Name of the active text package, for the settings screen.
    var activeSourceName: String? { service.packageInfo.name }

    /// Reopens the content database after the active text source changed.
    func reloadContent() {
        showingContent = false
        htmlContent = nil
        content.close()
        content = OpenContentDatabase(factory: DriverFactory(), settings: settings)
        service = LiturgyService(database: content.database, settings: settings)
        breviary1962 = service.isBreviary1962 ? Breviary1962Service(database: content.database, settings: settings) : nil
        objectWillChange.send()
        refreshDayFeasts()
    }

    /// Shows the text sources screen (closing whatever covers it) and then [alert], e.g. a confirmation
    /// of a link opened with the app.
    func showSources(then alert: SourcesAlert? = nil, otherSheetsClosed: Bool = false) {
        let present = { [weak self] in
            guard let self else { return }
            self.showingSettings = true
            self.showingSources = true
            if let alert {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { self.sources.alert = alert }
            }
        }
        if showingSettings && showingSources {
            sources.alert = alert ?? sources.alert
            return
        }
        let covered = showingContent || otherSheetsClosed
        showingContent = false
        showingFeastSelection = false
        if covered {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.6, execute: present)
        } else {
            present()
        }
    }

    /// Closes the welcome screen for good; with `openSources` goes on to the text sources screen.
    func finishWelcome(openSources: Bool = false) {
        settings.welcomeShown = true
        showingWelcome = false
        if openSources { showSources(otherSheetsClosed: true) }
    }

    /// The bundled Breviarium Romanum 1962 source, when the build ships it.
    var bundled1962Source: String? { settings.bundled1962OriginId }

    /// The welcome screen's choice of the Breviarium Romanum 1962: it becomes the active source.
    func chooseBreviary1962() {
        guard let source = bundled1962Source else { return finishWelcome() }
        finishWelcome()
        if settings.contentSourceId != source {
            settings.contentSourceId = source
            reloadContent()
        }
    }

    /// Opens an hour of the Breviarium Romanum 1962 on the selected day.
    func loadHour1962(_ hour: Hour1962) {
        guard let breviary = breviary1962 else { return }
        let result = breviary.generate(date: getLocalDate(from: selectedDate), hour: hour)
        currentOfficeTitle = hour.latinName
        handleResult(result)
    }

    /// A deep link (`liturgiahorarum://source?...`) or a `.zip` file opened with the app.
    func handleOpenURL(_ url: URL, otherSheetsClosed: Bool) {
        // A source opened with the app answers the welcome screen.
        var otherSheetsClosed = otherSheetsClosed
        if showingWelcome {
            finishWelcome()
            otherSheetsClosed = true
        }
        let alert: SourcesAlert
        if url.isFileURL {
            alert = .confirmZip(url)
        } else if let link = SourceLink.companion.parse(text: url.absoluteString) {
            alert = .confirmLink(link)
        } else {
            alert = .error(String(localized: "This is not a link to a text source."))
        }
        showSources(then: alert, otherSheetsClosed: otherSheetsClosed)
    }

    /// The user accepted the update found by the automatic check.
    func updateActiveSource() {
        availableTextUpdate = nil
        let source = sources.activeSource
        showSources()
        sources.update(source)
    }
    
    func getLocalDate(from date: Date) -> LocalDate {
        let calendar = Calendar.current
        let year = Int32(calendar.component(.year, from: date))
        let month = Int32(calendar.component(.month, from: date))
        let day = Int32(calendar.component(.day, from: date))
        return LocalDate(year: year, monthNumber: month, dayOfMonth: day)
    }
    
    func refreshDayFeasts() {
        let date = getLocalDate(from: selectedDate)
        if let breviary = breviary1962 {
            office1962 = breviary.office(date: date)
            return
        }
        let tomorrow = date.plusDays(days: 1)
        
        let todayFeasts = service.getDaytimeFeasts(date: date)
        self.availableFeastsToday = todayFeasts
        if let savedTodayId = settings.getSelectedFeastId(date: date),
           let savedFeast = todayFeasts.first(where: { $0.id == savedTodayId }) {
            self.selectedFeastToday = savedFeast
        } else {
            self.selectedFeastToday = todayFeasts.first
        }
        
        let tomorrowFeasts = service.getDaytimeFeasts(date: tomorrow)
        let eveningFeasts = service.getAvailableFeastsFromSuffixedTables(officeName: "EveningPrayer", date: date)
        let eveningExtraFeasts = service.getEveningExtraFeasts(date: date)
        self.availableEveningFeasts = eveningFeasts
        let savedTomorrowId = settings.getSelectedFeastId(date: tomorrow)
        let selectedTomorrowFeast = tomorrowFeasts.first(where: { $0.id == savedTomorrowId })
        self.selectedEveningFeast = eveningFeasts.first(where: { $0.id == savedTomorrowId })
            ?? selectedTomorrowFeast.flatMap { selected in eveningExtraFeasts.first(where: { $0.matches(other: selected) }) }
            ?? self.selectedFeastToday.flatMap { selected in eveningFeasts.first(where: { $0.matches(other: selected) }) }
            ?? eveningFeasts.first

        self.hasEveningExtraFeasts = !eveningExtraFeasts.isEmpty
    }
    
    func setFeastToday(_ feast: FeastInfo?) {
        let date = getLocalDate(from: selectedDate)
        settings.setSelectedFeastId(date: date, feastId: feast?.id)
        self.selectedFeastToday = feast
    }
    
    func setFeastTomorrow(_ feast: FeastInfo?) {
        let date = getLocalDate(from: selectedDate)
        let tomorrow = date.plusDays(days: 1)
        settings.setSelectedFeastId(date: tomorrow, feastId: feast?.id)
        self.selectedEveningFeast = feast
    }

    func setEveningFeast(_ feast: FeastInfo) {
        let date = getLocalDate(from: selectedDate)
        let tomorrow = date.plusDays(days: 1)
        let tomorrowExtra = service.getEveningExtraFeasts(date: date).first(where: { $0.matches(other: feast) })

        if let tomorrowExtra {
            let tomorrowDaytimeFeast = service.getDaytimeFeasts(date: tomorrow)
                .first(where: { $0.matches(other: tomorrowExtra) })
            setFeastTomorrow(tomorrowDaytimeFeast ?? tomorrowExtra)
        } else {
            let todayDaytimeFeast = service.getDaytimeFeasts(date: date)
                .first(where: { $0.matches(other: feast) }) ?? feast
            setFeastToday(todayDaytimeFeast)
            setFeastTomorrow(nil)
        }
        self.selectedEveningFeast = feast
    }

    func exportEpub(from startDate: Date, through endDate: Date) {
        let start = getLocalDate(from: startDate)
        let end = getLocalDate(from: endDate)
        guard end.compareTo(other: start) >= 0 else {
            self.epubExportError = SharedText.shared.endDateBeforeStart
            return
        }

        self.epubExportURL = nil
        self.epubExportError = nil
        self.isExportingEpub = true
        defer { self.isExportingEpub = false }
        let result = service.generateEpub(startDate: start, endDate: end)
        if let success = result as? EpubGenerationResult.Success {
            let bytes = success.data
            let data = Data((0..<Int(bytes.size)).map { UInt8(bitPattern: bytes.get(index: Int32($0))) })
            let formatter = DateFormatter()
            formatter.dateFormat = "yyyy-MM-dd"
            let filename = "\(SharedText.shared.epubFilePrefix)_\(formatter.string(from: startDate))_\(formatter.string(from: endDate)).epub"
            saveEpub(data: data, filename: filename)
        } else if let error = result as? EpubGenerationResult.Error {
            self.epubExportError = error.message
        }
    }

    private func saveEpub(data: Data, filename: String) {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(filename)
        do {
            try data.write(to: url, options: .atomic)
            epubExportURL = url
        } catch {
            epubExportError = String(localized: "Could not save the EPUB file: \(error.localizedDescription)")
        }
    }
    
    var fontList: [String] {
        return Array(settings.fontList)
    }
    
    var fontDesign: Font.Design {
        switch appFont {
        case 1: return .serif
        case 2: return .default
        case 3: return .rounded
        case 4: return .monospaced
        default: return .default
        }
    }
    
    var fontFamilyCss: String {
        return settings.currentAppFont.fontFamilyCss
    }
    
    var preferredColorScheme: ColorScheme? {
        switch appTheme {
        case 1: return .light
        case 2: return .dark
        default: return nil
        }
    }
    
    func updateSystemNightMode(_ isNight: Bool) {
        settings.isSystemNightMode = isNight
    }
    
    /// Special groups ("all", "none") first, the rest sorted by name for the current locale.
    private static func sortedChoices(_ choices: [PlaceChoice]) -> [PlaceChoice] {
        let special = [PlaceGroupIds.shared.ALL, PlaceGroupIds.shared.NONE]
        let top = special.compactMap { id in choices.first { $0.id == id } }
        let rest = choices.filter { !special.contains($0.id) }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        return top + rest
    }

    var dioceseChoices: [PlaceChoice] {
        Self.sortedChoices(service.dioceseChoices())
    }

    var congregationChoices: [PlaceChoice] {
        Self.sortedChoices(service.congregationChoices())
    }
    
    static func officeTitle(for name: String) -> String {
        switch name {
        case "Invitatory": return String(localized: "Invitatory")
        case "OfficeOfReadings": return String(localized: "Office of Readings")
        case "MorningPrayer": return String(localized: "Morning Prayer")
        case "Terce": return String(localized: "Midmorning Prayer")
        case "Sext": return String(localized: "Midday Prayer")
        case "None": return String(localized: "Midafternoon Prayer")
        case "EveningPrayer": return String(localized: "Evening Prayer")
        case "NightPrayer": return String(localized: "Night Prayer")
        default: return name
        }
    }
    
    var canZoomIn: Bool {
        settings.canZoomIn
    }
    
    var canZoomOut: Bool {
        settings.canZoomOut
    }
    
    func zoomIn() {
        textZoom = Int(settings.zoomIn())
    }
    
    func zoomOut() {
        textZoom = Int(settings.zoomOut())
    }
    
    func selectFeast(_ feast: FeastInfo, remember: Bool) {
        self.showingFeastSelection = false
        settings.rememberFeastSelection = remember
        if remember {
            let localDate = getLocalDate(from: selectedDate)
            let isEvening = pendingOfficeName == "EveningPrayer" || pendingOfficeName == "NightPrayer"
            let isTomorrowExtra = isEvening && service.getEveningExtraFeasts(date: localDate).contains(where: { ef in
                ef.id == feast.id || ef.matches(other: feast)
            })
            if isTomorrowExtra {
                setFeastTomorrow(feast)
            } else {
                setFeastToday(feast)
            }
        }
        if let name = pendingOfficeName {
            loadOffice(name, selectedFeast: feast)
        }
    }
    
    func cancelFeastSelection() {
        self.showingFeastSelection = false
        self.pendingOfficeName = nil
    }
    
    func loadOffice(_ name: String, selectedFeast: FeastInfo? = nil) {
        let localDate = getLocalDate(from: selectedDate)
        let formattedDate = service.formatDate(date: localDate)
        
        self.currentOfficeTitle = Self.officeTitle(for: name)
        self.pendingOfficeName = name
        
        if selectedFeast == nil {
            let resolution = service.resolveOfficeFeast(officeName: name, date: localDate)
            if let direct = resolution as? FeastResolution.Direct {
                executeLoadOffice(name: name, date: localDate, formattedDate: formattedDate, feast: direct.feast)
            } else if let selReq = resolution as? FeastResolution.SelectionRequired {
                self.availableFeasts = selReq.feasts.sorted(by: { ($0.feastPlace ?? "") < ($1.feastPlace ?? "") })
                self.pendingOfficeName = selReq.officeName
                self.showingFeastSelection = true
            }
        } else {
            executeLoadOffice(name: name, date: localDate, formattedDate: formattedDate, feast: selectedFeast)
        }
    }
    
    private func executeLoadOffice(name: String, date: LocalDate, formattedDate: String, feast: FeastInfo?) {
        let result: LiturgyResult
        switch name {
        case "Invitatory": result = service.generateInvitatory(date: date, formattedDate: formattedDate, selectedFeast: feast)
        case "MorningPrayer": result = service.generateMorningPrayer(date: date, formattedDate: formattedDate, selectedFeast: feast)
        case "EveningPrayer": result = service.generateEveningPrayer(date: date, formattedDate: formattedDate, selectedFeast: feast)
        case "NightPrayer": result = service.generateNightPrayer(date: date, formattedDate: formattedDate, selectedFeast: feast)
        case "OfficeOfReadings": result = service.generateOfficeOfReadings(date: date, formattedDate: formattedDate, selectedFeast: feast)
        case "Terce": result = service.generateMinorOffice(date: date, formattedDate: formattedDate, officeName: "Terce", selectedFeast: feast)
        case "Sext": result = service.generateMinorOffice(date: date, formattedDate: formattedDate, officeName: "Sext", selectedFeast: feast)
        case "None": result = service.generateMinorOffice(date: date, formattedDate: formattedDate, officeName: "None", selectedFeast: feast)
        default: return
        }
        
        handleResult(result)
    }
    
    private func handleResult(_ result: LiturgyResult) {
        if let success = result as? LiturgyResult.Success {
            self.htmlContent = success.html
            self.showingContent = true
        } else if let selection = result as? LiturgyResult.SelectionRequired {
            self.availableFeasts = selection.feasts.sorted(by: { ($0.feastPlace ?? "") < ($1.feastPlace ?? "") })
            self.pendingOfficeName = selection.officeName
            self.showingFeastSelection = true
        } else if let error = result as? LiturgyResult.Error {
            self.errorMessage = error.message
            self.showingError = true
        }
    }
}
