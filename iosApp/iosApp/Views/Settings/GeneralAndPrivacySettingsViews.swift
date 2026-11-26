import SwiftUI
import Shared
import UniformTypeIdentifiers

struct GeneralSettingsView: View {
    @ObservedObject var model: IosViewModel
    @ObservedObject var settings: AppSettingsModel
    let onRestartSetup: () -> Void

    var body: some View {
        Form {
            Section {
                Toggle("settings.general.power_saving", isOn: Binding(
                    get: { settings.powerSavingOptimizationsEnabled },
                    set: { settings.setPowerSavingOptimizationsEnabled($0) }
                ))
            } header: {
                Text("settings.general.power")
            } footer: {
                Text("settings.general.power_saving.footer")
            }

            Section {
                Picker("settings.general.startup_mode", selection: Binding(
                    get: { settings.startupUsesScreens }, set: { settings.setStartupUsesScreens($0) }
                )) {
                    Text("settings.general.keyboard").tag(false)
                    Text("settings.general.screens").tag(true)
                }
                .pickerStyle(.segmented)

                if settings.startupUsesScreens {
                    Picker("settings.general.startup_screen", selection: Binding(
                        get: { settings.startupBoardSetId ?? "" },
                        set: { settings.setStartupBoardSetId($0.isEmpty ? nil : $0) }
                    )) {
                        Text("settings.general.screen_library").tag("")
                        ForEach(model.screens.boardSets) { set in
                            Text(set.name).tag(set.id)
                        }
                    }
                }
            } header: {
                Text("settings.general.startup")
            } footer: {
                Text("settings.general.startup.footer")
            }

            Section {
                Button(action: onRestartSetup) {
                    Label("settings.restart_setup", systemImage: "arrow.counterclockwise")
                }
            }
        }
        .navigationTitle(Text("settings.category.general"))
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct EditingAccessSettingsView: View {
    @ObservedObject var editingAccess: EditingAccessModel
    @State private var pinMode: EditingAccessPinMode?

    var body: some View {
        Group {
            if !editingAccess.supported {
                Text("editing_access.unavailable").foregroundStyle(.red)
            } else {
                if editingAccess.enabled {
                    Button("editing_access.change") { pinMode = .change }
                        .frame(minHeight: 44)
                } else {
                    Button("editing_access.enable") { pinMode = .create }
                        .frame(minHeight: 44)
                }
                if editingAccess.enabled {
                    Button("editing_access.disable", role: .destructive) {
                        pinMode = .disable
                    }
                    .frame(minHeight: 44)
                }
            }
        }
        .task { _ = await editingAccess.refresh() }
        .sheet(item: $pinMode) { mode in
            EditingAccessPinSheet(editingAccess: editingAccess, mode: mode, onSuccess: {
                pinMode = nil
            }, onCancel: { pinMode = nil })
        }
    }
}

struct PrivacySettingsView: View {
    @ObservedObject var model: IosViewModel
    @ObservedObject var settings: AppSettingsModel
    @ObservedObject var backup: BackupModel
    @State private var importingBackup = false
    @State private var confirmRestoreURL: URL? = nil

    var body: some View {
        Form {
            Section {
                Button("backup.create") {
                    backup.exportBackup()
                }
                .disabled(backup.state.isBusy)
                Button("backup.restore") { importingBackup = true }
                    .disabled(backup.state.isBusy)
                if backup.state.isBusy {
                    ProgressView()
                } else if let backupStatus = backup.state.statusMessage {
                    Text(backupStatus).font(.footnote)
                }
            } header: {
                Text("backup.title")
            } footer: {
                Text("backup.description")
            }

            Section {
                Toggle("settings.predictions.enabled", isOn: Binding(
                    get: { settings.predictionsEnabled },
                    set: { enabled in
                        settings.setPredictionsEnabled(enabled)
                        model.communication.refreshPredictions(for: model.communication.input)
                    }
                ))
                Toggle("settings.predictions.learning", isOn: Binding(
                    get: { settings.predictionLearningEnabled },
                    set: { settings.setPredictionLearningEnabled($0) }
                ))
                if settings.predictionsEnabled {
                    Toggle("settings.predictions.symbols", isOn: Binding(
                        get: { settings.symbolAssistedPredictionsEnabled },
                        set: { settings.setSymbolAssistedPredictionsEnabled($0) }
                    ))
                }
            } header: {
                Text("settings.predictions.title")
            } footer: {
                Text("settings.predictions.footer")
            }

            Section {
                Toggle("settings.privacy.show_history", isOn: Binding(
                    get: { settings.historyVisible },
                    set: { visible in
                        if !visible {
                            model.communication.clearHistoryDisplay()
                        }
                        settings.setHistoryVisible(visible) {
                            if visible { await model.communication.loadHistory() }
                        }
                    }
                ))
                Toggle("settings.likely_next", isOn: Binding(
                    get: { settings.likelyNextPageEnabled },
                    set: { enabled in
                        if !enabled { model.communication.clearLikelyNextDisplay() }
                        settings.setLikelyNextPageEnabled(enabled) {
                            await model.communication.loadHistory()
                        }
                    }
                ))
                    .disabled(!settings.historyVisible)
                Text("settings.likely_next.footer").font(.footnote).foregroundStyle(.secondary)
            } header: {
                Text("settings.privacy.local_data")
            } footer: {
                Text("settings.privacy.show_history.footer")
            }

            Section {
                ForEach(model.screens.boardSets) { set in
                    Toggle(set.name, isOn: Binding(
                        get: { set.cacheWholeSentences },
                        set: { model.screens.setBoardSetSentenceCaching(id: set.id, enabled: $0) }
                    ))
                }
            } header: {
                Text("settings.privacy.board_cache")
            } footer: {
                Text("settings.privacy.board_cache.footer")
            }

            Section {
                Toggle("settings.general.analytics", isOn: Binding(
                    get: { settings.featureUsageReportingEnabled },
                    set: { settings.setFeatureUsageReportingEnabled($0) }
                ))
                Toggle("settings.accessibility.usage_logging", isOn: Binding(
                    get: { settings.usageLoggingEnabled },
                    set: { settings.setUsageLoggingEnabled($0) }
                ))
            } header: {
                Text("settings.privacy.data_collection")
            } footer: {
                Text("settings.general.analytics.footer")
            }

            Section {
                Link("about.privacy_policy", destination: WingmateLinks.privacyPolicy)
            }
        }
        .navigationTitle(Text("settings.category.privacy"))
        .navigationBarTitleDisplayMode(.inline)
        .fileImporter(isPresented: $importingBackup, allowedContentTypes: [.zip, .data]) { result in
            if case .success(let url) = result { confirmRestoreURL = url }
        }
        .confirmationDialog(
            "backup.replace_title",
            isPresented: Binding(get: { confirmRestoreURL != nil }, set: { if !$0 { confirmRestoreURL = nil } }),
            titleVisibility: .visible
        ) {
            Button("backup.replace_action", role: .destructive) {
                guard let url = confirmRestoreURL else { return }
                confirmRestoreURL = nil
                backup.restoreBackup(from: url) {
                    try await model.reloadAfterBackupRestore()
                }
            }
            Button("common.cancel", role: .cancel) { confirmRestoreURL = nil }
        } message: {
            Text("backup.replace_warning")
        }
    }
}
