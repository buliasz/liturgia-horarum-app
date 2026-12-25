// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI
import sharedKit

struct SettingsView: View {
    @ObservedObject var viewModel: LiturgyViewModel
    @Environment(\.dismiss) var dismiss
    
    var body: some View {
        NavigationView {
            Form {
                Section(header: Text("Region and religious order")) {
                    SettingsPicker(
                        title: "Diocese",
                        value: viewModel.dioceseChoices.first { $0.id == viewModel.diocese }?.name ?? viewModel.diocese,
                        selection: $viewModel.diocese
                    ) {
                        ForEach(viewModel.dioceseChoices, id: \.id) { d in
                            Text(d.name).tag(d.id)
                        }
                    }
                    
                    SettingsPicker(
                        title: "Congregation",
                        value: viewModel.congregationChoices.first { $0.id == viewModel.congregation }?.name
                            ?? viewModel.congregation,
                        selection: $viewModel.congregation
                    ) {
                        ForEach(viewModel.congregationChoices, id: \.id) { c in
                            Text(c.name).tag(c.id)
                        }
                    }
                }
                
                Section(header: Text("Liturgical texts")) {
                    NavigationLink(isActive: $viewModel.showingSources) {
                        SourcesView(model: viewModel.sources, design: viewModel.fontDesign)
                            .applyAppFontDesign(viewModel.fontDesign)
                    } label: {
                        SettingsValueLabel(title: "Text source", value: viewModel.activeSourceName ?? "")
                    }
                    Toggle("Show more details\n(sigla and introductions to psalms and readings)", isOn: $viewModel.isMoreDetailed)
                    if viewModel.hasCommons {
                        SettingsPicker(
                            title: "Chosen first in memorials",
                            value: viewModel.preferCommonTexts
                                ? String(localized: "Commons of the saints") : String(localized: "Weekday"),
                            selection: $viewModel.preferCommonTexts
                        ) {
                            Text("Commons of the saints").tag(true)
                            Text("Weekday").tag(false)
                        }
                    }
                }
                
                ReaderVoiceSection(
                    settings: viewModel.settings,
                    language: viewModel.contentLanguage,
                    design: viewModel.fontDesign
                )
                .id(viewModel.contentLanguage)

                RemindersSection()

                Section(header: Text("Light/Dark mode")) {
                    Picker("Light/Dark mode", selection: $viewModel.appTheme) {
                        Text("Same as system").tag(0)
                        Text("Light").tag(1)
                        Text("Dark").tag(2)
                    }
                    .pickerStyle(.segmented)
                }
                
                Section(header: Text("Font")) {
                    SettingsPicker(
                        title: "Typeface",
                        value: viewModel.fontList[min(max(Int(viewModel.appFont), 0), viewModel.fontList.count - 1)],
                        selection: $viewModel.appFont
                    ) {
                        ForEach(0..<viewModel.fontList.count, id: \.self) { idx in
                            Text(viewModel.fontList[idx]).tag(idx)
                        }
                    }
                }

                Section {
                    NavigationLink("About") { AboutView() }
                }
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("OK") {
                        dismiss()
                    }
                    .font(.headline)
                }
            }
        }
        .navigationViewStyle(.stack)
        .applyAppFontDesign(viewModel.fontDesign)
    }
}

/// The title and the chosen value of a settings row. A value which does not fit beside the title goes below it, in full.
struct SettingsValueLabel: View {
    let title: LocalizedStringKey
    let value: String

    var body: some View {
        if #available(iOS 16.0, *) {
            ViewThatFits(in: .horizontal) {
                HStack {
                    Text(title)
                    Spacer()
                    valueText
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                    valueText
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .multilineTextAlignment(.leading)
        } else {
            HStack {
                Text(title)
                Spacer()
                valueText.multilineTextAlignment(.trailing)
            }
        }
    }

    private var valueText: some View {
        Text(value).foregroundColor(.secondary)
    }
}

/// A menu of choices whose row shows the whole chosen value: the row of a plain `Picker` cuts it to one line.
private struct SettingsPicker<Selection: Hashable, Choices: View>: View {
    let title: LocalizedStringKey
    let value: String
    @Binding var selection: Selection
    @ViewBuilder let choices: () -> Choices

    var body: some View {
        Menu {
            Picker(title, selection: $selection, content: choices)
        } label: {
            HStack {
                SettingsValueLabel(title: title, value: value)
                Image(systemName: "chevron.up.chevron.down")
                    .font(.footnote)
                    .foregroundColor(.secondary)
                    .accessibilityHidden(true)
            }
            .foregroundColor(.primary)
            .contentShape(Rectangle())
        }
    }
}
