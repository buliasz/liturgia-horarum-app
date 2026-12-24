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
                    Picker("Diocese", selection: $viewModel.diocese) {
                        ForEach(viewModel.dioceseChoices, id: \.id) { d in
                            Text(d.name).tag(d.id)
                        }
                    }
                    
                    Picker("Congregation", selection: $viewModel.congregation) {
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
                        HStack {
                            Text("Text source")
                            Spacer()
                            Text(viewModel.activeSourceName ?? "")
                                .foregroundColor(.secondary)
                                .lineLimit(1)
                                .truncationMode(.tail)
                        }
                    }
                    Toggle("Show more details\n(sigla and introductions to psalms and readings)", isOn: $viewModel.isMoreDetailed)
                    if viewModel.hasCommons {
                        Picker("Chosen first in memorials", selection: $viewModel.preferCommonTexts) {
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
                    Picker("Typeface", selection: $viewModel.appFont) {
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
