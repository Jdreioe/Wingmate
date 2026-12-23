import SwiftUI
import Shared

/// Connects an online voice service with the person's own key. Every service has the same two
/// pages: get a key, then enter it and allow Wingmate to send text to the service.
struct CloudSpeechSetupView: View {
    let provider: CloudSpeechProvider
    @ObservedObject var speech: SpeechSettingsModel
    let onClose: () -> Void
    let onSaved: () -> Void
    @State private var saving = false

    var body: some View {
        NavigationStack {
            CloudSpeechGetKeyPage(provider: provider, speech: speech) {
                CloudSpeechKeyPage(provider: provider, speech: speech, saving: $saving, onSaved: onSaved)
            }
            .navigationTitle(provider.setupTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("common.cancel", action: onClose)
                }
            }
        }
        .interactiveDismissDisabled(saving)
        .task { await speech.refreshConfiguration(of: provider) }
    }
}

private struct CloudSpeechGetKeyPage<KeyPage: View>: View {
    let provider: CloudSpeechProvider
    @ObservedObject var speech: SpeechSettingsModel
    @ViewBuilder let keyPage: () -> KeyPage
    @State private var removing = false
    @State private var removeFailed = false

    var body: some View {
        Form {
            if speech.isConfigured(provider) {
                Section {
                    Label("cloud_setup.configured", systemImage: "checkmark.circle.fill")
                        .foregroundStyle(.green)
                    if removeFailed { Text("cloud_setup.error.remove").foregroundStyle(.red) }
                    Button("cloud_setup.remove_key", role: .destructive, action: removeKey)
                        .disabled(removing)
                }
            }
            Section {
                Text(LocalizedStringKey(provider.setupStepsKey))
                ForEach(provider.setupLinks) { link in
                    Link(destination: link.url) {
                        Label(LocalizedStringKey(link.titleKey), systemImage: "arrow.up.right.square")
                    }
                }
            } header: {
                Text("cloud_setup.get_key")
            } footer: {
                if let note = provider.setupNote { Text(note).textSelection(.enabled) }
            }
            Section {
                NavigationLink("cloud_setup.have_key", destination: keyPage)
            }
        }
    }

    private func removeKey() {
        removing = true
        removeFailed = false
        Task {
            defer { removing = false }
            do {
                try await speech.removeKey(of: provider)
            } catch {
                removeFailed = !error.isNativeCancellation
            }
        }
    }
}

private struct CloudSpeechKeyPage: View {
    let provider: CloudSpeechProvider
    @ObservedObject var speech: SpeechSettingsModel
    @Binding var saving: Bool
    let onSaved: () -> Void
    @State private var endpoint = ""
    @State private var key = ""
    @State private var errorMessage: String?

    private var isComplete: Bool {
        !key.isBlank && (provider != .azure || !endpoint.isBlank)
    }

    var body: some View {
        Form {
            Section {
                if provider == .azure {
                    TextField("azure_setup.endpoint.label", text: $endpoint)
                        .keyboardType(.URL)
                }
                SecureField("cloud_setup.key", text: $key)
            } footer: {
                Text("cloud_setup.key_storage")
            }
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .disabled(saving)

            Section {
                CloudSpeechDisclosure(provider: provider)
                if let errorMessage { Text(errorMessage).foregroundStyle(.red) }
            }

            Section {
                Button(action: save) {
                    HStack(spacing: 8) {
                        if saving { ProgressView() }
                        Text("cloud_consent.allow_save").bold()
                    }
                    .frame(maxWidth: .infinity, minHeight: 36)
                }
                .buttonStyle(.borderedProminent)
                .disabled(saving || !isComplete)
                .listRowInsets(EdgeInsets())
                .listRowBackground(Color.clear)
            }
        }
        .navigationTitle(provider.setupTitle)
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(saving)
    }

    private func save() {
        if provider == .azure, !speech.isValidAzureEndpoint(endpoint) {
            errorMessage = NSLocalizedString("azure_setup.error.endpoint", comment: "")
            return
        }
        speech.allowCloudSpeech(provider)
        saving = true
        errorMessage = nil
        Task {
            defer { saving = false }
            do {
                try await speech.saveKey(key, endpoint: endpoint, for: provider)
                onSaved()
            } catch {
                if error.isNativeCancellation { return }
                errorMessage = provider.saveFailure(error)
            }
        }
    }
}

private extension String {
    var isBlank: Bool { trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
}

private struct CloudSpeechSetupLink: Identifiable {
    let titleKey: String
    let url: URL
    var id: String { titleKey }

    init(_ titleKey: String, _ url: String) {
        self.titleKey = titleKey
        self.url = URL(string: url)!
    }
}

extension CloudSpeechProvider {
    var setupTitle: String { format("cloud_setup.title") }
}

private extension CloudSpeechProvider {
    var setupStepsKey: String {
        switch self {
        case .azure: "azure_setup.steps"
        case .google: "google_setup.steps"
        case .elevenLabs: "elevenlabs.setup.steps"
        }
    }

    var setupNote: String? {
        switch self {
        case .azure: NSLocalizedString("azure_setup.note", comment: "")
        case .google: String(
            format: NSLocalizedString("google_setup.note", comment: ""),
            Bundle.main.bundleIdentifier ?? "—"
        )
        case .elevenLabs: NSLocalizedString("elevenlabs.setup.note", comment: "")
        }
    }

    var setupLinks: [CloudSpeechSetupLink] {
        switch self {
        case .azure: [
            // A prefilled deployment of the free F0 tier.
            CloudSpeechSetupLink("azure_setup.open_portal", "https://portal.azure.com/#create/Microsoft.Template/uri/https%3A%2F%2Fraw.githubusercontent.com%2Fjdreioe%2Fwingmate%2Fmain%2Finfra%2Fazure-user-f0%2Fazuredeploy.json"),
            CloudSpeechSetupLink("azure_setup.open_resources", "https://portal.azure.com/#view/HubsExtension/BrowseResource/resourceType/Microsoft.CognitiveServices%2Faccounts"),
        ]
        case .google: [
            CloudSpeechSetupLink("google_setup.billing", "https://console.cloud.google.com/billing"),
            CloudSpeechSetupLink("google_setup.enable_api", "https://console.cloud.google.com/apis/library/texttospeech.googleapis.com"),
            CloudSpeechSetupLink("google_setup.create_key", "https://console.cloud.google.com/apis/credentials"),
        ]
        case .elevenLabs: [
            CloudSpeechSetupLink("elevenlabs.setup.open_keys", "https://elevenlabs.io/app/settings/api-keys"),
        ]
        }
    }

    /// The service refusing the key, being unreachable, or the Keychain failing each need a
    /// different next step.
    func saveFailure(_ error: Error) -> String {
        let kind = error.nativeFailure?.kind
        if kind == NativeFailureKind.persistence {
            return NSLocalizedString("cloud_setup.error.storage", comment: "")
        }
        if kind == NativeFailureKind.network {
            // A mistyped region gives an address that does not exist.
            return format(self == .azure ? "azure_setup.error.network" : "cloud_setup.error.network")
        }
        return format("cloud_setup.error.refused")
    }
}
