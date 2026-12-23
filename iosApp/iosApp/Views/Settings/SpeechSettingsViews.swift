import SwiftUI
import Shared

struct SpeechSettingsView: View {
    @ObservedObject var settings: AppSettingsModel
    @ObservedObject var speech: SpeechSettingsModel
    @ObservedObject var callAudio: CallAudioManager
    let onSecondaryLanguageChanged: () -> Void
    @State private var showVoicePicker = false
    @State private var showAzureSetup = false
    @State private var showGoogleSetup = false
    @State private var showElevenLabsSetup = false
    @State private var showElevenLabsUsage = false
    @State private var voiceCreation: ElevenLabsVoiceCreation?
    @State private var consentRequest: CloudSpeechProvider?
    @State private var afterConsent: (() -> Void)?

    private var languages: [String] {
        speech.availableLanguages.isEmpty ? [speech.primaryLanguage] : speech.availableLanguages
    }

    var body: some View {
        Form {
            Section("settings.interaction.title") {
                Picker("settings.interaction.select_key", selection: Binding(
                    get: { settings.selectKeyBinding }, set: { settings.setSelectKeyBinding($0) }
                )) {
                    Text("common.off").tag("")
                    ForEach(["Space", "Enter", "F8", "F9"], id: \.self) { Text($0).tag($0) }
                }
                Picker("settings.interaction.rest_key", selection: Binding(
                    get: { settings.restModeKeyBinding }, set: { settings.setRestModeKeyBinding($0) }
                )) {
                    Text("common.off").tag("")
                    ForEach(["Space", "Enter", "F8", "F9"], id: \.self) { Text($0).tag($0) }
                }
                Text("settings.interaction.description").font(.footnote).foregroundStyle(.secondary)
            }

            Section("settings.tts.title") {
                Picker("settings.speech.engine", selection: Binding(
                    get: { speech.ttsEngine },
                    set: { engine in
                        withConsent(engine: engine) {
                            let changed = speech.ttsEngine != engine
                            speech.setTtsEngine(engine)
                            if changed { speech.refreshElevenLabsUsage() }
                        }
                    }
                )) {
                    Text("settings.speech.engine.system").tag("SYSTEM")
                    Text("settings.speech.engine.azure").tag("AZURE_USER_RESOURCE")
                    Text("settings.speech.engine.google").tag("GOOGLE_CLOUD")
                    Text("ElevenLabs").tag("ELEVENLABS")
                }
                .pickerStyle(.menu)

                if speech.ttsEngine == "AZURE_USER_RESOURCE" || speech.ttsEngine == "AZURE_MANAGED" {
                    Button {
                        withConsent(engine: speech.ttsEngine) { showAzureSetup = true }
                    } label: {
                        SettingsNavigationLabel(
                            title: "settings.speech.azure.configure",
                            value: speech.azureConfigured ? "settings.speech.azure.configured" : "settings.speech.azure.not_configured"
                        )
                    }
                }
                if speech.ttsEngine == "ELEVENLABS" {
                    Button("elevenlabs.setup") {
                        withConsent(engine: speech.ttsEngine) { showElevenLabsSetup = true }
                    }
                }
                if speech.ttsEngine == "GOOGLE_CLOUD" {
                    Button { withConsent(engine: speech.ttsEngine) { showGoogleSetup = true } } label: {
                        SettingsNavigationLabel(
                            title: "settings.speech.google.configure",
                            value: speech.googleConfigured ? "settings.speech.google.configured" : "settings.speech.google.not_configured"
                        )
                    }
                }
            }

            if speech.ttsEngine == "ELEVENLABS" && speech.elevenLabsConfigured {
                elevenLabsSection
            }

            Section("toolbar.voice") {
                Button { showVoicePicker = true } label: {
                    SettingsNavigationLabel(
                        title: "settings.speech.voice.choose",
                        value: (speech.selectedVoice?.displayName ?? speech.selectedVoice?.name) ?? "—"
                    )
                }

                Picker("toolbar.language", selection: Binding(
                    get: { speech.primaryLanguage },
                    set: { speech.updateLanguage($0) }
                )) {
                    ForEach(languages, id: \.self) { Text($0).tag($0) }
                }

                if speech.canChangeVoiceLanguage {
                    Picker("toolbar.second_language", selection: Binding(
                        get: { speech.secondaryLanguage },
                        set: { lang in
                            speech.updateSecondaryLanguage(lang, onApplied: onSecondaryLanguageChanged)
                        }
                    )) {
                        Text("settings.speech.language.none").tag("")
                        ForEach(languages.filter { $0 != speech.primaryLanguage }, id: \.self) { Text($0).tag($0) }
                    }
                }
            }

            CallAudioSettingsSection(
                settings: settings,
                callAudio: callAudio,
                primaryLanguage: speech.primaryLanguage
            )
        }
        .navigationTitle(Text("settings.category.speech"))
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showVoicePicker) {
            VoiceSelectionSheet(selected: speech.selectedVoice, primaryLanguage: speech.primaryLanguage, onClose: { showVoicePicker = false }) { voice in
                Task {
                    await speech.chooseVoice(voice)
                    showVoicePicker = false
                }
            }
        }
        .sheet(isPresented: $showAzureSetup) {
            F0SetupView(
                onDone: {
                    showAzureSetup = false
                    Task { await speech.refreshAzureConfiguration() }
                },
                onBack: { showAzureSetup = false }
            )
        }
        .sheet(isPresented: $showElevenLabsSetup) {
            ElevenLabsSetupView(speech: speech, onClose: { showElevenLabsSetup = false })
        }
        .sheet(isPresented: $showElevenLabsUsage) {
            ElevenLabsUsageSheet(speech: speech)
        }
        .sheet(item: $voiceCreation, onDismiss: { speech.refreshElevenLabsUsage() }) { mode in
            ElevenLabsVoiceCreationView(mode: mode)
        }
        .sheet(isPresented: $showGoogleSetup) {
            GoogleTtsSetupView(speech: speech, onClose: { showGoogleSetup = false })
        }
        .cloudSpeechConsent(speech: speech, request: $consentRequest) { _ in
            afterConsent?()
            afterConsent = nil
        }
    }

    /// Runs `action` at once for the device voice or an allowed service, and otherwise asks first.
    private func withConsent(engine: String, action: @escaping () -> Void) {
        guard let provider = CloudSpeechProvider(engineId: engine), !speech.isCloudSpeechAllowed(provider) else {
            action()
            return
        }
        afterConsent = action
        consentRequest = provider
    }

    private var elevenLabsSection: some View {
        Section("ElevenLabs") {
            Button("elevenlabs.usage.title") {
                showElevenLabsUsage = true
                if case .loaded = speech.elevenLabsUsage { return }
                speech.refreshElevenLabsUsage()
            }
            Button("elevenlabs.creation.design") { voiceCreation = .design }
            Button("elevenlabs.creation.clone") { voiceCreation = .clone }
        }
    }
}

/// Settings → Speak into calls and apps (#436). Guides the user through enabling iOS
/// "Add Audio in Calls" and granting Wingmate permission, plus setting their name for
/// the in-call introduction.
private struct CallAudioSettingsSection: View {
    @ObservedObject var settings: AppSettingsModel
    @ObservedObject var callAudio: CallAudioManager
    let primaryLanguage: String

    var body: some View {
        Section("settings.speech.calls.title") {
            switch callAudio.status {
            case .unsupportedIos:
                Text("settings.speech.calls.unsupported_ios")
                    .foregroundStyle(.secondary)
            case .serviceDisabled:
                Text("settings.speech.calls.service_disabled")
                Button("settings.speech.calls.action.open_settings") {
                    Task { await callAudio.openSystemSettings() }
                }
            case .permissionRequired:
                Button("settings.speech.calls.action.allow") {
                    Task { await callAudio.requestPermission() }
                }
                .disabled(callAudio.isRequestingPermission)
            case .permissionDenied:
                Text("settings.speech.calls.permission_denied")
                Button("settings.speech.calls.action.open_settings") {
                    Task { await callAudio.openSystemSettings() }
                }
            case .ready:
                Text("settings.speech.calls.ready")
                    .foregroundStyle(.secondary)
                CallIntroductionNameRows(settings: settings, primaryLanguage: primaryLanguage)
            case .inCall:
                Label("settings.speech.calls.in_call", systemImage: "phone.fill")
                    .foregroundStyle(Color.accentColor)
                CallIntroductionNameRows(settings: settings, primaryLanguage: primaryLanguage)
            }
        }
        .onAppear {
            callAudio.refresh()
        }
    }
}

private struct CallIntroductionNameRows: View {
    @ObservedObject var settings: AppSettingsModel
    let primaryLanguage: String
    @State private var editedName: String? = nil

    private var displayedName: String {
        editedName ?? settings.userName
    }

    var body: some View {
        TextField(
            "settings.speech.calls.name_label",
            text: Binding(
                get: { displayedName },
                set: { editedName = $0 }
            )
        )
        .textInputAutocapitalization(.words)
        .task(id: editedName) {
            guard let editedName else { return }
            do {
                try await Task.sleep(nanoseconds: 400_000_000)
            } catch {
                return
            }
            let trimmed = editedName.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed != settings.userName {
                _ = settings.setUserName(trimmed)
            }
        }

        Text("“\(CallIntroduction.shared.text(languageTag: primaryLanguage, userName: displayedName))”")
            .font(.footnote)
            .italic()
            .foregroundStyle(.secondary)
    }
}

private struct ElevenLabsUsageSheet: View {
    @ObservedObject var speech: SpeechSettingsModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                ElevenLabsUsageRow(state: speech.elevenLabsUsage) {
                    speech.refreshElevenLabsUsage()
                }
            }
            .navigationTitle("elevenlabs.usage.title")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("common.done") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

enum GoogleTtsSetupStep {
    case welcome
    case cloudProject
    case apiKey
    case success
}

/// Google refusing the key, being unreachable, or the Keychain failing each need a different next step.
private func googleSetupFailureKey(_ error: Error) -> String {
    let kind = error.nativeFailure?.kind
    if kind == NativeFailureKind.network { return "settings.speech.google.setup.network_failed" }
    if kind == NativeFailureKind.persistence { return "settings.speech.google.setup.save_failed" }
    return "settings.speech.google.setup.validation_failed"
}

struct GoogleTtsSetupView: View {
    @ObservedObject var speech: SpeechSettingsModel
    let onClose: () -> Void
    let onSaved: (() -> Void)?
    @State private var step = GoogleTtsSetupStep.welcome
    @State private var apiKey = ""
    @State private var saving = false
    @State private var errorMessage: String?

    private let billingURL = URL(string: "https://console.cloud.google.com/billing")!
    private let apiURL = URL(string: "https://console.cloud.google.com/apis/library/texttospeech.googleapis.com")!
    private let credentialsURL = URL(string: "https://console.cloud.google.com/apis/credentials")!

    init(speech: SpeechSettingsModel, onClose: @escaping () -> Void, onSaved: (() -> Void)? = nil) {
        self.speech = speech
        self.onClose = onClose
        self.onSaved = onSaved
    }

    var body: some View {
        NavigationStack {
            Form {
                switch step {
                case .welcome:
                    Section {
                        Text("settings.speech.google.setup.welcome_description")
                        Button {
                            step = .cloudProject
                        } label: {
                            Label("settings.speech.google.setup.guided", systemImage: "list.number")
                        }
                        Button("settings.speech.google.setup.have_key") {
                            step = .apiKey
                        }
                        if speech.googleConfigured {
                            Label("settings.speech.google.configured", systemImage: "checkmark.circle.fill")
                                .foregroundStyle(.green)
                            Button("common.continue", action: onClose)
                        }
                    } header: {
                        Text("settings.speech.google.setup.welcome_title")
                    }

                case .cloudProject:
                    Section {
                        Text("settings.speech.google.setup.cloud_steps")
                        Link(destination: billingURL) {
                            Label("settings.speech.google.setup.billing", systemImage: "creditcard")
                        }
                        Link(destination: apiURL) {
                            Label("settings.speech.google.setup.enable_api", systemImage: "checkmark.circle")
                        }
                        Link(destination: credentialsURL) {
                            Label("settings.speech.google.setup.create_key", systemImage: "key")
                        }
                        Button("settings.speech.google.setup.have_created_key") {
                            step = .apiKey
                        }
                    } header: {
                        Text("settings.speech.google.setup.cloud_title")
                    }

                case .apiKey:
                    Section {
                        Text("settings.speech.google.setup.restrict_api")
                        Text(
                            String(
                                format: NSLocalizedString("settings.speech.google.setup.ios_restriction", comment: ""),
                                Bundle.main.bundleIdentifier ?? "—"
                            )
                        )
                        .textSelection(.enabled)
                        .font(.footnote)
                        Text("settings.speech.google.help")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        SecureField("settings.speech.google.api_key", text: $apiKey)
                            .textContentType(.password)
                            .autocorrectionDisabled()
                            .textInputAutocapitalization(.never)
                        if let errorMessage { Text(errorMessage).foregroundStyle(.red) }
                        Button("settings.speech.google.setup.save_validate") {
                            Task {
                                saving = true
                                errorMessage = nil
                                defer { saving = false }
                                do {
                                    try await speech.saveGoogleApiKey(apiKey)
                                    apiKey = ""
                                    step = .success
                                    onSaved?()
                                } catch {
                                    if error.isNativeCancellation { return }
                                    errorMessage = NSLocalizedString(googleSetupFailureKey(error), comment: "")
                                }
                            }
                        }
                        .disabled(apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || saving)
                    } header: {
                        Text("settings.speech.google.setup.key_title")
                    }

                    if speech.googleConfigured {
                        Section {
                            Button("settings.speech.google.clear", role: .destructive) {
                                Task {
                                    do {
                                        try await speech.clearGoogleApiKey()
                                    } catch {
                                        errorMessage = NSLocalizedString("settings.speech.google.clear_failed", comment: "")
                                    }
                                }
                            }
                        }
                    }

                case .success:
                    Section {
                        Label("settings.speech.google.setup.complete_title", systemImage: "checkmark.circle.fill")
                            .foregroundStyle(.green)
                        Text("settings.speech.google.setup.complete_description")
                        Button("common.continue", action: onClose)
                    }
                }
            }
            .navigationTitle(Text("settings.speech.google.configure"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        switch step {
                        case .welcome:
                            onClose()
                        case .cloudProject, .apiKey:
                            step = .welcome
                        case .success:
                            onClose()
                        }
                    } label: {
                        Text(LocalizedStringKey(step == .welcome ? "common.cancel" : "common.back"))
                    }
                }
            }
        }
    }
}

struct ElevenLabsSetupView: View {
    @ObservedObject var speech: SpeechSettingsModel
    let onClose: () -> Void
    let onSaved: (() -> Void)?
    @State private var apiKey = ""
    @State private var busy = false
    @State private var failed = false

    init(speech: SpeechSettingsModel, onClose: @escaping () -> Void, onSaved: (() -> Void)? = nil) {
        self.speech = speech
        self.onClose = onClose
        self.onSaved = onSaved
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("elevenlabs.setup") {
                    Text("elevenlabs.description")
                    Text("elevenlabs.help")
                    Link("elevenlabs.key", destination: URL(string: "https://elevenlabs.io/app/settings/api-keys")!)
                    SecureField("elevenlabs.key", text: $apiKey)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .disabled(busy)
                    if failed { Text("elevenlabs.error").foregroundStyle(.red) }
                    if busy { ProgressView() }
                    Button("elevenlabs.save") {
                        busy = true; failed = false
                        Task { @MainActor in
                            defer { busy = false }
                            do {
                                try await speech.saveElevenLabsApiKey(apiKey)
                                apiKey = ""
                                if let onSaved {
                                    onSaved()
                                } else {
                                    onClose()
                                }
                            } catch { failed = true }
                        }
                    }
                    .disabled(busy || apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    if speech.elevenLabsConfigured {
                        Button("elevenlabs.clear", role: .destructive) {
                            busy = true; failed = false
                            Task { @MainActor in
                                defer { busy = false }
                                do { try await speech.clearElevenLabsApiKey(); apiKey = "" }
                                catch { failed = true }
                            }
                        }.disabled(busy)
                    }
                }
            }
            .navigationTitle("elevenlabs.setup")
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("common.done", action: onClose).disabled(busy) } }
            .interactiveDismissDisabled(busy)
            .task { await speech.refreshElevenLabsConfiguration() }
        }
    }
}

private struct ElevenLabsUsageRow: View {
    let state: ElevenLabsUsageState
    let onRetry: () -> Void

    var body: some View {
        Group {
            switch state {
            case .loading:
                ProgressView()
            case .unavailable:
                HStack {
                    Text("elevenlabs.usage.unavailable")
                    Spacer()
                    Button("common.retry", action: onRetry)
                }
            case .loaded(let usage):
                let fraction = usage.includedCredits > 0
                    ? Double(usage.creditsRemaining) / Double(usage.includedCredits) : nil
                let pace = usagePace(usage)
                VStack(alignment: .leading, spacing: 6) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(String.localizedStringWithFormat(
                            NSLocalizedString("elevenlabs.usage.credits_left", comment: ""),
                            usage.creditsRemaining.formatted(),
                            usage.includedCredits.formatted()
                        ))
                        Spacer()
                        if let fraction {
                            VStack(alignment: .trailing, spacing: 2) {
                                Text(fraction.formatted(.percent.precision(.fractionLength(0))))
                                if let pace {
                                    let label: LocalizedStringKey = pace.isAhead
                                        ? "elevenlabs.usage.ahead_of_pace" : "elevenlabs.usage.on_pace"
                                    Text(label)
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                    if let fraction {
                        usageBar(remainingFraction: fraction, pace: pace)
                    }
                    estimatedSpeechTime(minutes: usage.estimatedSpeechMinutesRemaining)
                    if let reset = usage.resetAtEpochSeconds {
                        let date = Date(timeIntervalSince1970: Double(reset.int64Value))
                        Text(String.localizedStringWithFormat(
                            NSLocalizedString("elevenlabs.usage.resets", comment: ""),
                            date.formatted(date: .abbreviated, time: .omitted)
                        ))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    }
                }
                .accessibilityElement(children: .combine)
            }
        }
    }

    private func usagePace(_ usage: ElevenLabsSubscriptionUsage) -> ElevenLabsUsagePace? {
        guard let reset = usage.resetAtEpochSeconds, let period = usage.refreshPeriod else { return nil }
        let resetDate = Date(timeIntervalSince1970: Double(reset.int64Value))
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        guard let start = calendar.date(byAdding: .month, value: -Int(period.months), to: resetDate),
              let startSeconds = Int64(exactly: start.timeIntervalSince1970.rounded(.towardZero)) else { return nil }
        return usage.pace(
            nowEpochSeconds: Int64(Date().timeIntervalSince1970),
            periodStartEpochSeconds: startSeconds
        )
    }

    private func usageBar(remainingFraction: Double, pace: ElevenLabsUsagePace?) -> some View {
        GeometryReader { geometry in
            let width = geometry.size.width
            ZStack(alignment: .leading) {
                Capsule().fill(Color.primary.opacity(0.12))
                    .frame(height: 8)
                Capsule().fill(Color.accentColor)
                    .frame(width: width * CGFloat(remainingFraction), height: 8)
                if let pace {
                    Capsule().fill(Color.primary)
                        .frame(width: 2, height: 12)
                        .padding(.leading, max(0, width - 2) * CGFloat(pace.expectedRemainingFraction))
                }
            }
            .frame(height: geometry.size.height)
        }
        .frame(height: 12)
        .accessibilityHidden(true)
    }

    private func estimatedSpeechTime(minutes: Double) -> some View {
        let showHours = minutes >= 60
        let duration = showHours
            ? (minutes / 60).formatted(.number.precision(.fractionLength(0...1)))
            : minutes.formatted(.number.precision(.fractionLength(0)))
        let key = showHours ? "elevenlabs.usage.speech_hours_left" : "elevenlabs.usage.speech_minutes_left"
        return Text(String.localizedStringWithFormat(NSLocalizedString(key, comment: ""), duration))
            .font(.footnote)
            .foregroundStyle(.secondary)
    }
}
