// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI
import sharedKit

extension View {
    @ViewBuilder
    func applyAppFontDesign(_ design: Font.Design) -> some View {
        if #available(iOS 16.1, *) {
            self.fontDesign(design)
        } else {
            self
        }
    }
}

struct ContentView: View {
    @StateObject private var viewModel = LiturgyViewModel()
    @Environment(\.colorScheme) private var colorScheme
    @State private var isNarrow = false
    @State private var showingTodayFeastPicker = false
    @State private var showingEveningFeastPicker = false
    @State private var showingEpubExport = false
    @State private var showingEpubShare = false
    @State private var exportStartDate = Date()
    @State private var exportEndDate = Date()
    
    var body: some View {
        TimelineView(.periodic(from: .now, by: 60)) { timeline in
            let isToday = Calendar.current.isDate(viewModel.selectedDate, inSameDayAs: timeline.date)
            let currentOffice = Self.currentOffice(at: timeline.date)

            NavigationView {
                ScrollViewReader { proxy in
                    ScrollView {
                        VStack(alignment: .leading, spacing: 14) {
                        if !viewModel.hasContent && viewModel.breviary1962 == nil {
                            Button {
                                viewModel.showSources()
                            } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text("No liturgical texts")
                                        .font(.system(.headline, design: viewModel.fontDesign))
                                    Text("Add a text source: scan a QR code, enter a link or import a .zip file.")
                                        .font(.system(.subheadline, design: viewModel.fontDesign))
                                        .multilineTextAlignment(.leading)
                                }
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(16)
                                .background(Color.accentColor)
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                            }
                            .buttonStyle(.plain)
                        }
                        VStack(spacing: 0) {
                            HStack {
                                Text("Date")
                                    .font(.system(.body, design: viewModel.fontDesign))
                                Spacer()
                                DatePicker(
                                    "Date",
                                    selection: $viewModel.selectedDate,
                                    displayedComponents: .date
                                )
                                .datePickerStyle(.compact)
                                .labelsHidden()
                            }
                            .padding(.horizontal, 14)
                            .frame(minHeight: 52)

                            if viewModel.breviary1962 != nil {
                                if let office = viewModel.office1962 {
                                    Divider().padding(.leading, 14)
                                    office1962Summary(office)
                                }
                            } else {
                            Divider().padding(.leading, 14)

                            DayFeastSelectorCard(
                                title: "Office",
                                availableFeasts: viewModel.availableFeastsToday,
                                selectedFeast: viewModel.selectedFeastToday,
                                design: viewModel.fontDesign,
                                onTap: { showingTodayFeastPicker = true }
                            )

                            if viewModel.hasEveningExtraFeasts {
                                Divider().padding(.leading, 14)
                                DayFeastSelectorCard(
                                    title: "Evening office",
                                    availableFeasts: viewModel.availableEveningFeasts,
                                    selectedFeast: viewModel.selectedEveningFeast,
                                    design: viewModel.fontDesign,
                                    onTap: { showingEveningFeastPicker = true }
                                )
                            }
                            }

                        }
                        .background(Color(UIColor.secondarySystemGroupedBackground))
                        .clipShape(RoundedRectangle(cornerRadius: 12))

                        if viewModel.breviary1962 != nil {
                            hours1962(current: isToday ? Self.currentHour1962(at: timeline.date) : nil)
                        } else {
                        VStack(alignment: .leading, spacing: 8) {
                            officeGroup {
                                LiturgyButton(title: "Invitatory", subtitle: "At the start of the day", design: viewModel.fontDesign) {
                                    viewModel.loadOffice("Invitatory")
                                }
                                Divider().padding(.leading, 14)
                                LiturgyButton(title: "Office of Readings", subtitle: "At any time", design: viewModel.fontDesign) {
                                    viewModel.loadOffice("OfficeOfReadings")
                                }
                                Divider().padding(.leading, 14)
                                LiturgyButton(
                                    title: "Morning Prayer",
                                    subtitle: "Morning",
                                    isCurrent: isToday && currentOffice == "MorningPrayer",
                                    design: viewModel.fontDesign
                                ) {
                                    viewModel.loadOffice("MorningPrayer")
                                }
                                .id("office-MorningPrayer")
                            }

                            Text("DAYTIME PRAYER")
                                .font(.system(.caption, design: viewModel.fontDesign).weight(.medium))
                                .foregroundColor(.secondary)
                                .padding(.leading, 14)
                                .padding(.top, 2)
                                .accessibilityAddTraits(.isHeader)

                            officeGroup {
                                LiturgyButton(
                                    title: "Midmorning",
                                    time: "9:00",
                                    isCurrent: isToday && currentOffice == "Terce",
                                    design: viewModel.fontDesign
                                ) {
                                    viewModel.loadOffice("Terce")
                                }
                                .id("office-Terce")
                                Divider().padding(.leading, 14)
                                LiturgyButton(title: "Midday", time: "12:00", isCurrent: isToday && currentOffice == "Sext", design: viewModel.fontDesign) {
                                    viewModel.loadOffice("Sext")
                                }
                                .id("office-Sext")
                                Divider().padding(.leading, 14)
                                LiturgyButton(title: "Midafternoon", time: "15:00", isCurrent: isToday && currentOffice == "None", design: viewModel.fontDesign) {
                                    viewModel.loadOffice("None")
                                }
                                .id("office-None")
                            }

                            officeGroup {
                                LiturgyButton(title: "Evening Prayer", isCurrent: isToday && currentOffice == "EveningPrayer", design: viewModel.fontDesign) {
                                    viewModel.loadOffice("EveningPrayer")
                                }
                                .id("office-EveningPrayer")
                                Divider().padding(.leading, 14)
                                LiturgyButton(title: "Night Prayer", isCurrent: isToday && currentOffice == "NightPrayer", design: viewModel.fontDesign) {
                                    viewModel.loadOffice("NightPrayer")
                                }
                                .id("office-NightPrayer")
                            }
                        }
                        }
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 10)
                        .padding(.bottom, 20)
                        .frame(maxWidth: 700)
                    }
                    .background(Color(UIColor.systemGroupedBackground))
                    .onAppear {
                        scrollToCurrentOffice(proxy, isToday: isToday, office: currentOffice)
                    }
                    .onChange(of: currentOffice) { office in
                        scrollToCurrentOffice(proxy, isToday: isToday, office: office)
                    }
                    .onChange(of: isToday) { nowToday in
                        scrollToCurrentOffice(proxy, isToday: nowToday, office: currentOffice)
                    }
                }
                .background(
                    GeometryReader { geometry in
                        Color.clear
                            .onAppear { isNarrow = geometry.size.width < Self.narrowWidth }
                            .onChange(of: geometry.size.width) { isNarrow = $0 < Self.narrowWidth }
                    }
                )
                .navigationTitle(screenTitle)
                .navigationBarTitleDisplayMode(isNarrow ? .inline : .automatic)
                .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button("Today") {
                        viewModel.selectedDate = Date()
                    }
                    .tint(.blue)
                }
                
                ToolbarItemGroup(placement: .navigationBarTrailing) {
                    if viewModel.breviary1962 == nil {
                    Button {
                        exportStartDate = viewModel.selectedDate
                        exportEndDate = viewModel.selectedDate
                        showingEpubExport = true
                    } label: {
                        Image(systemName: "square.and.arrow.up")
                            .frame(minWidth: 44, minHeight: 44)
                    }
                    .accessibilityLabel("Export a date range to an EPUB file")
                    }

                    Button {
                        viewModel.showingSettings = true
                    } label: {
                        Image(systemName: "gearshape")
                            .frame(minWidth: 44, minHeight: 44)
                    }
                    .accessibilityLabel("Settings")
                    
                    Button {
                        viewModel.showingAbout = true
                    } label: {
                        Image(systemName: "info.circle")
                            .frame(minWidth: 44, minHeight: 44)
                    }
                    .accessibilityLabel("About")
                }
            }
            .sheet(isPresented: $viewModel.showingContent, onDismiss: {
                viewModel.htmlContent = nil
            }) {
                if let html = viewModel.htmlContent {
                    OfficeContentView(
                        html: html,
                        title: viewModel.currentOfficeTitle,
                        viewModel: viewModel
                    )
                }
            }
            .background(
                EmptyView()
                    .sheet(isPresented: $viewModel.showingSettings) {
                        SettingsView(viewModel: viewModel)
                    }
            )
            .fullScreenCover(isPresented: $viewModel.showingWelcome) {
                WelcomeView(
                    design: viewModel.fontDesign,
                    onBreviary1962: viewModel.bundled1962Source != nil ? { viewModel.chooseBreviary1962() } : nil,
                    onOpenEdition: viewModel.hasContent && viewModel.breviary1962 == nil ? { viewModel.finishWelcome() } : nil,
                    onOwnSource: { viewModel.finishWelcome(openSources: true) }
                )
            }
            .background(
                EmptyView()
                    .sheet(isPresented: $showingEpubExport) {
                        epubExportSheet
                    }
            )
            .background(
                EmptyView()
                    .sheet(isPresented: $showingEpubShare) {
                        if let url = viewModel.epubExportURL {
                            ActivityViewController(activityItems: [url])
                        }
                    }
            )
            .overlay {
                if showingTodayFeastPicker {
                    DayFeastPickerDialog(
                        title: "Today's office",
                        availableFeasts: viewModel.availableFeastsToday,
                        selectedFeast: viewModel.selectedFeastToday,
                        design: viewModel.fontDesign,
                        onSelect: { feast in
                            viewModel.setFeastToday(feast)
                            showingTodayFeastPicker = false
                        },
                        onCancel: { showingTodayFeastPicker = false }
                    )
                    .transition(.opacity.combined(with: .scale(scale: 0.95)))
                } else if showingEveningFeastPicker {
                    DayFeastPickerDialog(
                        title: "Evening office",
                        availableFeasts: viewModel.availableEveningFeasts,
                        selectedFeast: viewModel.selectedEveningFeast,
                        design: viewModel.fontDesign,
                        onSelect: { feast in
                            viewModel.setEveningFeast(feast)
                            showingEveningFeastPicker = false
                        },
                        onCancel: { showingEveningFeastPicker = false }
                    )
                    .transition(.opacity.combined(with: .scale(scale: 0.95)))
                } else if viewModel.showingFeastSelection {
                    FeastSelectionDialog(
                        feasts: viewModel.availableFeasts,
                        design: viewModel.fontDesign,
                        initialRemember: viewModel.settings.rememberFeastSelection,
                        onSelect: { feast, remember in
                            viewModel.selectFeast(feast, remember: remember)
                        },
                        onCancel: {
                            viewModel.cancelFeastSelection()
                        }
                    )
                    .transition(.opacity.combined(with: .scale(scale: 0.95)))
                }
            }
            .animation(.easeInOut(duration: 0.2), value: showingTodayFeastPicker)
            .animation(.easeInOut(duration: 0.2), value: showingEveningFeastPicker)
            .animation(.easeInOut(duration: 0.2), value: viewModel.showingFeastSelection)
            .alert(isPresented: $viewModel.showingError) {
                Alert(
                    title: Text("Error"),
                    message: Text(viewModel.errorMessage ?? String(localized: "An error occurred")),
                    dismissButton: .default(Text("OK"))
                )
            }
            .background(
                EmptyView()
                    .sheet(isPresented: $viewModel.showingAbout) {
                        NavigationView {
                            AboutView()
                                .toolbar {
                                    ToolbarItem(placement: .navigationBarTrailing) {
                                        Button("OK") { viewModel.showingAbout = false }
                                            .font(.headline)
                                    }
                                }
                        }
                        .navigationViewStyle(.stack)
                        .applyAppFontDesign(viewModel.fontDesign)
                    }
            )
            .background(
                EmptyView()
                    .alert(isPresented: Binding(
                        get: { viewModel.availableTextUpdate != nil && !viewModel.showingSettings },
                        set: { if !$0 { viewModel.availableTextUpdate = nil } }
                    )) {
                        Alert(
                            title: Text("New version of the texts"),
                            message: Text("A new version of the texts (\(viewModel.availableTextUpdate ?? "")) is available. Download it now?"),
                            primaryButton: .default(Text("Update")) { viewModel.updateActiveSource() },
                            secondaryButton: .cancel(Text("Later"))
                        )
                    }
            )
        }
        .navigationViewStyle(.stack)
        .applyAppFontDesign(viewModel.fontDesign)
        .preferredColorScheme(viewModel.preferredColorScheme)
        .onAppear {
            viewModel.updateSystemNightMode(colorScheme == .dark)
        }
        .onChange(of: colorScheme) { newScheme in
            viewModel.updateSystemNightMode(newScheme == .dark)
        }
        .onOpenURL { url in
            let otherSheets = showingEpubExport || showingEpubShare
            showingEpubExport = false
            showingEpubShare = false
            showingTodayFeastPicker = false
            showingEveningFeastPicker = false
            viewModel.handleOpenURL(url, otherSheetsClosed: otherSheets)
        }
        }
    }

    private func officeGroup<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        VStack(spacing: 0, content: content)
            .background(Color(UIColor.secondarySystemGroupedBackground))
            .clipShape(RoundedRectangle(cornerRadius: 12))
    }

    private var epubExportSheet: some View {
        NavigationView {
            Form {
                Section("Date range") {
                    DatePicker("From", selection: $exportStartDate, displayedComponents: .date)
                        .datePickerStyle(.compact)
                    DatePicker("To", selection: $exportEndDate, displayedComponents: .date)
                        .datePickerStyle(.compact)
                }

                Section {
                    Text("The file contains all the hours of every day. The day and evening offices are chosen automatically.")
                        .font(.system(.footnote, design: viewModel.fontDesign))
                        .foregroundColor(.secondary)
                    if let error = viewModel.epubExportError {
                        Text(error)
                            .font(.system(.footnote, design: viewModel.fontDesign))
                            .foregroundColor(.red)
                    }
                    Button {
                        viewModel.exportEpub(from: exportStartDate, through: exportEndDate)
                    } label: {
                        if viewModel.isExportingEpub {
                            ProgressView("Preparing the file…")
                        } else {
                            Label("Create EPUB file", systemImage: "books.vertical")
                        }
                    }
                    .disabled(epubRangeIsInvalid || viewModel.isExportingEpub)
                }
            }
            .navigationTitle("Export to EPUB")
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("Cancel") {
                        showingEpubExport = false
                    }
                }
            }
        }
        .navigationViewStyle(.stack)
        .onChange(of: viewModel.epubExportURL) { url in
            guard url != nil else { return }
            showingEpubExport = false
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
                showingEpubShare = true
            }
        }
    }

    private var epubRangeIsInvalid: Bool {
        Calendar.current.compare(exportStartDate, to: exportEndDate, toGranularity: .day) == .orderedDescending
    }

    /// The hour of the Breviarium Romanum 1962 highlighted at a time of day.
    private static func currentHour1962(at date: Date) -> Hour1962 {
        switch Calendar.current.component(.hour, from: date) {
        case ..<7: return .laudes
        case 7..<9: return .prima
        case 9..<12: return .tertia
        case 12..<15: return .sexta
        case 15..<17: return .nona
        case 17..<20: return .vespera
        default: return .completorium
        }
    }

    /// The office of the day: its name and class, and its commemorations (Latin, as in the breviary).
    private func office1962Summary(_ office: Office1962) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("Office of the day")
                .font(.system(.caption, design: viewModel.fontDesign))
                .foregroundColor(.secondary)
            Text(verbatim: office.headline)
                .font(.system(.body, design: viewModel.fontDesign))
            ForEach(office.commemorations, id: \.self) { name in
                Text(verbatim: "Commemoratio: \(name)")
                    .font(.system(.subheadline, design: viewModel.fontDesign))
                    .foregroundColor(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }

    /// The eight hours of the Breviarium Romanum, with their Latin names.
    private func hours1962(current: Hour1962?) -> some View {
        let groups: [[Hour1962]] = [
            [.matutinum, .laudes],
            [.prima, .tertia, .sexta, .nona],
            [.vespera, .completorium],
        ]
        return VStack(alignment: .leading, spacing: 8) {
            ForEach(groups.indices, id: \.self) { g in
                officeGroup {
                    ForEach(groups[g].indices, id: \.self) { i in
                        let hour = groups[g][i]
                        if i > 0 { Divider().padding(.leading, 14) }
                        LiturgyButton(
                            title: LocalizedStringKey(hour.latinName),
                            isCurrent: hour == current,
                            design: viewModel.fontDesign
                        ) {
                            viewModel.loadHour1962(hour)
                        }
                    }
                }
            }
        }
    }

    private static func currentOffice(at date: Date) -> String {
        switch Calendar.current.component(.hour, from: date) {
        case ..<9: return "MorningPrayer"
        case 9..<12: return "Terce"
        case 12..<15: return "Sext"
        case 15..<17: return "None"
        case 17..<20: return "EveningPrayer"
        default: return "NightPrayer"
        }
    }

    /// The buttons of the bar leave no room for the title on a screen narrower than this (iPhone SE, iPhone mini).
    private static let narrowWidth: CGFloat = 390

    private var screenTitle: Text {
        if isNarrow { return Text(verbatim: "") }
        return viewModel.breviary1962 != nil ? Text(verbatim: "Breviarium Romanum") : Text("Breviary")
    }

    private func scrollToCurrentOffice(_ proxy: ScrollViewProxy, isToday: Bool, office: String) {
        guard isToday else { return }
        DispatchQueue.main.async {
            withAnimation(.easeInOut) {
                proxy.scrollTo("office-\(office)", anchor: .center)
            }
        }
    }
}

private struct LiturgyButton: View {
    let title: LocalizedStringKey
    var subtitle: LocalizedStringKey? = nil
    var time: String? = nil
    var isCurrent = false
    var design: Font.Design = .default
    let action: () -> Void
    
    var body: some View {
        ZStack(alignment: .leading) {
            (isCurrent ? Color.blue.opacity(0.08) : Color.clear)

            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.system(.body, design: design).weight(isCurrent ? .semibold : .regular))
                        .foregroundColor(.primary)
                    if let subtitle {
                        Text(subtitle)
                            .font(.system(.caption, design: design))
                            .foregroundColor(.secondary)
                    }
                }
                Spacer(minLength: 8)
                if isCurrent {
                    Text("Now")
                        .font(.system(.caption, design: design).weight(.semibold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 9)
                        .padding(.vertical, 4)
                        .background(Color.blue)
                        .clipShape(Capsule())
                } else if let time {
                    Text(time)
                        .font(.system(.caption, design: design))
                        .foregroundColor(.secondary)
                }
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(Color(UIColor.tertiaryLabel))
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 14)
        }
        .frame(maxWidth: .infinity, minHeight: subtitle == nil ? 52 : 62)
        .contentShape(Rectangle())
        .onTapGesture(perform: action)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}

private struct DayFeastSelectorCard: View {
    let title: LocalizedStringKey
    let availableFeasts: [FeastInfo]
    let selectedFeast: FeastInfo?
    var design: Font.Design = .default
    let onTap: () -> Void

    var isExpandable: Bool {
        availableFeasts.count > 1
    }

    var body: some View {
        Group {
            if isExpandable {
                cardContent
                .frame(maxWidth: .infinity)
                .contentShape(Rectangle())
                .onTapGesture(perform: onTap)
                .accessibilityAddTraits(.isButton)
                .accessibilityLabel("Choose the office: \(selectedFeast?.feastName ?? selectedFeast?.liturgicalPeriodWeek ?? availableFeasts.first?.feastName ?? availableFeasts.first?.liturgicalPeriodWeek ?? "")")
            } else {
                cardContent
            }
        }
    }

    private var cardContent: some View {
        HStack(spacing: 4) {
            titleAndName
            if isExpandable {
                Image(systemName: "chevron.up.chevron.down")
                    .font(.caption2.weight(.semibold))
                    .foregroundColor(.secondary)
                    .accessibilityHidden(true)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
    }

    /// The name of the celebration stands beside the title; when it does not fit there, it goes below it, in full.
    @ViewBuilder
    private var titleAndName: some View {
        if #available(iOS 16.0, *) {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) {
                    titleText
                    Spacer(minLength: 8)
                    nameText
                }
                VStack(alignment: .leading, spacing: 2) {
                    titleText
                    nameText
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        } else {
            HStack(spacing: 8) {
                titleText
                Spacer(minLength: 8)
                nameText.multilineTextAlignment(.trailing)
            }
        }
    }

    private var titleText: some View {
        Text(title)
            .font(.system(.body, design: design))
            .foregroundColor(.primary)
    }

    @ViewBuilder
    private var nameText: some View {
        if let feast = selectedFeast ?? availableFeasts.first {
            Text(feast.feastName ?? feast.liturgicalPeriodWeek)
                .font(.system(.subheadline, design: design))
                .foregroundColor(.secondary)
        }
    }
}

private struct DayFeastPickerDialog: View {
    let title: LocalizedStringKey
    let availableFeasts: [FeastInfo]
    let selectedFeast: FeastInfo?
    let design: Font.Design
    let onSelect: (FeastInfo) -> Void
    let onCancel: () -> Void
    @AccessibilityFocusState private var titleIsFocused: Bool

    var body: some View {
        ZStack {
            Color.black.opacity(0.4)
                .ignoresSafeArea()
                .onTapGesture(perform: onCancel)
                .accessibilityHidden(true)

            VStack(spacing: 0) {
                HStack {
                    Text(title)
                        .font(.system(.title3, design: design).weight(.bold))
                        .foregroundColor(.primary)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityFocused($titleIsFocused)
                    Spacer()
                    Button(action: onCancel) {
                        Image(systemName: "xmark.circle.fill")
                            .font(.title2)
                            .foregroundColor(.secondary)
                            .frame(minWidth: 44, minHeight: 44)
                    }
                    .accessibilityLabel("Close the office choice")
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
                .background(Color(UIColor.secondarySystemBackground))

                Divider()

                ScrollView {
                    VStack(spacing: 12) {
                        ForEach(availableFeasts, id: \.id) { feast in
                            let isSelected = selectedFeast?.id == feast.id
                            Button {
                                onSelect(feast)
                            } label: {
                                HStack(alignment: .center) {
                                    FeastMenuItem(feast: feast, design: design)
                                    Spacer(minLength: 8)
                                    if isSelected {
                                        Image(systemName: "checkmark")
                                            .font(.system(size: 16, weight: .bold))
                                            .foregroundColor(.blue)
                                            .accessibilityHidden(true)
                                    }
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12)
                                .background(Color(UIColor.secondarySystemGroupedBackground))
                                .cornerRadius(10)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 10)
                                        .stroke(isSelected ? Color.blue : Color.secondary.opacity(0.2), lineWidth: isSelected ? 1.5 : 1)
                                )
                            }
                            .buttonStyle(.plain)
                            .accessibilityElement(children: .combine)
                            .accessibilityAddTraits(isSelected ? .isSelected : [])
                        }
                    }
                    .padding(16)
                }
                .frame(maxHeight: 450)
            }
            .background(Color(UIColor.systemBackground))
            .cornerRadius(16)
            .shadow(color: .black.opacity(0.25), radius: 20, x: 0, y: 10)
            .frame(maxWidth: 560)
            .padding(.horizontal, 20)
            .accessibilityElement(children: .contain)
            .accessibilityAddTraits(.isModal)
        }
        .onAppear { titleIsFocused = true }
    }
}

private struct FeastMenuItem: View {
    let feast: FeastInfo
    let design: Font.Design
    @ScaledMetric(relativeTo: .caption) private var placeFontSize: CGFloat = 14
    @ScaledMetric(relativeTo: .body) private var nameFontSize: CGFloat = 16
    @ScaledMetric(relativeTo: .caption) private var detailFontSize: CGFloat = 14

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            if let place = feast.feastPlace, !place.isEmpty {
                Text(place)
                    .font(.system(size: placeFontSize, weight: .bold, design: design))
                    .foregroundColor(.blue)
                    .multilineTextAlignment(.leading)
            }

            Text(feast.feastName ?? feast.liturgicalPeriodWeek)
                .font(.system(size: nameFontSize, weight: feast.feastPlace == nil ? .bold : .medium, design: design))
                .foregroundColor(.primary)
                .multilineTextAlignment(.leading)

            if let suffix = feast.feastNameSuffix, !suffix.isEmpty {
                Text(suffix)
                    .font(.system(size: detailFontSize, design: design))
                    .foregroundColor(.secondary)
                    .multilineTextAlignment(.leading)
            }

            if let type = feast.feastType, !type.isEmpty {
                Text(type)
                    .font(.system(size: detailFontSize, weight: feast.isSolemnity ? .bold : .semibold, design: design))
                    .foregroundColor(feast.isSolemnityOrFeast ? .red : .secondary)
                    .multilineTextAlignment(.leading)
            }
        }
    }
}

struct FeastSelectionDialog: View {
    let feasts: [FeastInfo]
    var design: Font.Design = .default
    let initialRemember: Bool
    let onSelect: (FeastInfo, Bool) -> Void
    let onCancel: () -> Void

    @State private var rememberChoice: Bool
    @AccessibilityFocusState private var titleIsFocused: Bool
    @ScaledMetric(relativeTo: .body) private var placeFontSize: CGFloat = 17
    @ScaledMetric(relativeTo: .body) private var nameFontSize: CGFloat = 16
    @ScaledMetric(relativeTo: .caption) private var detailFontSize: CGFloat = 14
    @ScaledMetric(relativeTo: .body) private var choiceFontSize: CGFloat = 15
    @ScaledMetric(relativeTo: .body) private var checkmarkFontSize: CGFloat = 20

    init(feasts: [FeastInfo], design: Font.Design = .default, initialRemember: Bool, onSelect: @escaping (FeastInfo, Bool) -> Void, onCancel: @escaping () -> Void) {
        self.feasts = feasts
        self.design = design
        self.initialRemember = initialRemember
        self.onSelect = onSelect
        self.onCancel = onCancel
        self._rememberChoice = State(initialValue: initialRemember)
    }

    var body: some View {
        ZStack {
            Color.black.opacity(0.4)
                .ignoresSafeArea()
                .onTapGesture { onCancel() }
                .accessibilityHidden(true)
            
            VStack(spacing: 0) {
                // Header
                HStack {
                    Text("Choose the celebration")
                        .font(.system(.title3, design: design).weight(.bold))
                        .foregroundColor(.primary)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityFocused($titleIsFocused)
                    Spacer()
                    Button {
                        onCancel()
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.title2)
                            .foregroundColor(.secondary)
                            .frame(minWidth: 44, minHeight: 44)
                    }
                    .accessibilityLabel("Close the celebration choice")
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
                .background(Color(UIColor.secondarySystemBackground))
                
                Divider()
                
                // Feast items list
                ScrollView {
                    VStack(spacing: 12) {
                        ForEach(feasts, id: \.id) { feast in
                            Button {
                                onSelect(feast, rememberChoice)
                            } label: {
                                VStack(alignment: .leading, spacing: 4) {
                                    if let place = feast.feastPlace, !place.isEmpty {
                                        Text(place)
                                            .font(.system(size: placeFontSize, weight: .bold, design: design))
                                            .foregroundColor(.primary)
                                            .multilineTextAlignment(.leading)
                                    }
                                    
                                    let name = feast.feastName ?? feast.liturgicalPeriodWeek
                                    Text(name)
                                        .font(.system(size: nameFontSize, weight: feast.feastPlace == nil ? .bold : .medium, design: design))
                                        .foregroundColor(.primary)
                                        .multilineTextAlignment(.leading)
                                    
                                    if let suffix = feast.feastNameSuffix, !suffix.isEmpty {
                                        Text(suffix)
                                            .font(.system(size: detailFontSize, design: design))
                                            .foregroundColor(.secondary)
                                            .multilineTextAlignment(.leading)
                                    }
                                    
                                    if let type = feast.feastType, !type.isEmpty {
                                        Text(type)
                                            .font(.system(size: detailFontSize, weight: feast.isSolemnity ? .bold : .semibold, design: design))
                                            .foregroundColor(feast.isSolemnityOrFeast ? .red : .secondary)
                                            .multilineTextAlignment(.leading)
                                    }
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12)
                                .background(Color(UIColor.secondarySystemGroupedBackground))
                                .cornerRadius(10)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 10)
                                        .stroke(Color.secondary.opacity(0.2), lineWidth: 1)
                                )
                            }
                            .buttonStyle(PlainButtonStyle())
                            .accessibilityElement(children: .combine)
                        }
                    }
                    .padding(16)
                }
                .frame(maxHeight: 400)

                Divider()

                // Checkbox row
                Button {
                    rememberChoice.toggle()
                } label: {
                    HStack(spacing: 10) {
                        Image(systemName: rememberChoice ? "checkmark.square.fill" : "square")
                            .font(.system(size: checkmarkFontSize))
                            .foregroundColor(rememberChoice ? .blue : .secondary)
                            .accessibilityHidden(true)
                        Text("Remember my choice")
                            .font(.system(size: choiceFontSize, weight: .medium, design: design))
                            .foregroundColor(.primary)
                        Spacer()
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .contentShape(Rectangle())
                }
                .buttonStyle(PlainButtonStyle())
                .accessibilityLabel("Remember my choice")
                .accessibilityValue(rememberChoice ? Text("On") : Text("Off"))
            }
            .background(Color(UIColor.systemBackground))
            .cornerRadius(16)
            .shadow(color: .black.opacity(0.25), radius: 20, x: 0, y: 10)
            .frame(maxWidth: 560)
            .padding(.horizontal, 20)
            .accessibilityElement(children: .contain)
            .accessibilityAddTraits(.isModal)
        }
        .onAppear { titleIsFocused = true }
    }
}

struct OfficeContentView: View {
    let html: String
    let title: String
    @ObservedObject var viewModel: LiturgyViewModel
    @Environment(\.dismiss) var dismiss
    @StateObject private var speechController = OfficeSpeechController()
    @State private var readerControlsPresented = false
    @ScaledMetric(relativeTo: .body) private var dynamicTypePercent: CGFloat = 100
    
    var body: some View {
        NavigationView {
            WebView(
                htmlContent: html,
                textZoom: viewModel.textZoom,
                fontFamilyCss: viewModel.fontFamilyCss,
                dynamicTypeScale: dynamicTypeScale,
                speechController: speechController,
                onTextChoice: { key, option in viewModel.settings.setTextChoice(key: key, optionId: option) }
            )
                .navigationTitle(title)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItemGroup(placement: .navigationBarLeading) {
                        Button {
                            viewModel.zoomOut()
                        } label: {
                            Image(systemName: "minus.magnifyingglass")
                                .frame(minWidth: 44, minHeight: 44)
                        }
                        .disabled(!viewModel.canZoomOut)
                        .opacity(viewModel.canZoomOut ? 1.0 : 0.38)
                        .accessibilityLabel("Decrease text size")
                        
                        Button {
                            viewModel.zoomIn()
                        } label: {
                            Image(systemName: "plus.magnifyingglass")
                                .frame(minWidth: 44, minHeight: 44)
                        }
                        .disabled(!viewModel.canZoomIn)
                        .opacity(viewModel.canZoomIn ? 1.0 : 0.38)
                        .accessibilityLabel("Increase text size")

                        Button {
                            readerControlsPresented.toggle()
                        } label: {
                            Image(systemName: "person.wave.2")
                                .frame(minWidth: 44, minHeight: 44)
                        }
                        .accessibilityLabel("Reader controls")
                        .popover(isPresented: $readerControlsPresented) {
                            Group {
                                if #available(iOS 16.4, *) {
                                    readerControlsContent
                                        .presentationCompactAdaptation(.popover)
                                } else {
                                    readerControlsContent
                                }
                            }
                        }
                    }
                    
                    ToolbarItem(placement: .navigationBarTrailing) {
                        Button("Close") {
                            dismiss()
                        }
                    }
                }
        }
        .navigationViewStyle(.stack)
        .applyAppFontDesign(viewModel.fontDesign)
        .onAppear {
            speechController.language = viewModel.contentLanguage
            speechController.voiceIdentifier = viewModel.settings.getReaderVoice(language: viewModel.contentLanguage)
        }
        .onDisappear {
            speechController.stop()
        }
        .alert(
            "Reader",
            isPresented: Binding(
                get: { speechController.errorMessage != nil },
                set: { if !$0 { speechController.errorMessage = nil } }
            )
        ) {
            Button("OK") { speechController.errorMessage = nil }
        } message: {
            Text(
                "\(speechController.errorMessage ?? "")\n\nTo get a voice for the language of the texts, open system Settings > Accessibility > Spoken Content > Voices and download it."
            )
        }
    }

    private var readerControlsContent: some View {
        HStack(spacing: 16) {
            Button {
                speechController.decreaseSpeed()
            } label: {
                Image(systemName: "tortoise.fill")
                    .frame(minWidth: 44, minHeight: 44)
            }
            .accessibilityLabel("Slower")

            Text("\(speechController.speedMultiplier.formatted(.number.precision(.fractionLength(1))) )×")
                .monospacedDigit()
                .accessibilityLabel("Reading speed")
                .accessibilityValue("\(speechController.speedMultiplier.formatted(.number.precision(.fractionLength(1)))) times")

            Button {
                speechController.increaseSpeed()
            } label: {
                Image(systemName: "hare.fill")
                    .frame(minWidth: 44, minHeight: 44)
            }
            .accessibilityLabel("Faster")

            Button {
                speechController.togglePlayback()
            } label: {
                Image(
                    systemName: speechController.isSpeaking || speechController.isPreparing
                        ? "pause.fill"
                        : "play.fill"
                )
                .frame(minWidth: 44, minHeight: 44)
            }
            .accessibilityLabel(
                speechController.isSpeaking || speechController.isPreparing
                    ? Text("Pause the reader")
                    : Text("Play the prayer")
            )

            Button {
                speechController.stopAndRewind()
            } label: {
                Image(systemName: "stop.fill")
                    .frame(minWidth: 44, minHeight: 44)
            }
            .disabled(!speechController.canStop)
            .accessibilityLabel("Stop and go back to the beginning")
        }
        .buttonStyle(.borderless)
        .padding()
    }

    private var dynamicTypeScale: CGFloat {
        dynamicTypePercent / 100
    }
}

private struct ActivityViewController: UIViewControllerRepresentable {
    let activityItems: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: activityItems, applicationActivities: nil)
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
