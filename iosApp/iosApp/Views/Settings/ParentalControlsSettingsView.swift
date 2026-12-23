import SwiftUI

/// The editing code, and what symbol search may show. While a code is set, it is needed to
/// change the choices here.
struct ParentalControlsSettingsView: View {
    @ObservedObject var settings: AppSettingsModel
    @ObservedObject var editingAccess: EditingAccessModel
    @State private var pendingChange: (() -> Void)?
    @State private var showUnlockSheet = false

    var body: some View {
        Form {
            Section {
                EditingAccessSettingsView(editingAccess: editingAccess)
            } header: {
                Text("editing_access.title")
            } footer: {
                Text("settings.parental.code.footer")
            }

            Section {
                Toggle("settings.parental.symbol_search", isOn: Binding(
                    get: { settings.symbolSearchEnabled },
                    set: { enabled in whenUnlocked { settings.setSymbolSearchEnabled(enabled) } }
                ))
            } header: {
                Text("settings.parental.symbols")
            } footer: {
                Text("settings.parental.symbol_search.footer")
            }

            Section {
                Toggle("settings.parental.sensitive_symbols", isOn: Binding(
                    get: { settings.showSensitiveSymbols },
                    set: { enabled in whenUnlocked { settings.setShowSensitiveSymbols(enabled) } }
                ))
                .disabled(!settings.symbolSearchEnabled)
            } footer: {
                Text("settings.parental.sensitive_symbols.footer")
            }
        }
        .navigationTitle(Text("settings.category.parental"))
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showUnlockSheet, onDismiss: {
            guard let change = pendingChange else { return }
            pendingChange = nil
            Task {
                if await editingAccess.isAuthorized() { change() }
            }
        }) {
            EditingAccessPinSheet(editingAccess: editingAccess, mode: .unlock, onSuccess: {
                showUnlockSheet = false
            }, onCancel: {
                pendingChange = nil
                showUnlockSheet = false
            })
        }
    }

    private func whenUnlocked(_ change: @escaping () -> Void) {
        Task {
            if await editingAccess.isAuthorized() {
                change()
            } else {
                pendingChange = change
                showUnlockSheet = true
            }
        }
    }
}
