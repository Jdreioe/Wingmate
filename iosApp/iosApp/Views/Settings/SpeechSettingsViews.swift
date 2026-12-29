import SwiftUI
import Shared

struct SpeechSettingsView: View {
    @ObservedObject var settings: AppSettingsModel
    @ObservedObject var speech: SpeechSettingsModel
    @ObservedObject var callAudio: CallAudioManager
    let onSecondaryLanguageChanged: () -> Void
    @State private var showVoicePicker = false
    @State private var showBackupVoicePicker = false
    @State private var setupProvider: CloudSpeechProvider?
    @State private var showElevenLabsUsage = false
    @State private var voiceCreation: ElevenLabsVoiceCreation?
    @State private var consentRequest: CloudSpeechProvider?
    @State private var afterConsent: (() -> Void)?

    private var languages: [String] {
        speech.availableLanguages.isEmpty ? [speech.primaryLanguage] : speech.availableLanguages
    }

    private var usesCloudVoice: Bool { CloudSpeechProvider(engineId: speech.ttsEngine) != nil }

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

                if let provider = CloudSpeechProvider(engineId: speech.ttsEngine) {
                    Button { setupProvider = provider } label: {
                        SettingsNavigationLabel(
                            title: LocalizedStringKey(provider.setupTitle),
                            value: speech.isConfigured(provider) ? "cloud_setup.configured" : "cloud_setup.not_configured"
                        )
                    }
                }
            }

            if speech.ttsEngine == "ELEVENLABS" && speech.elevenLabsConfigured {
                elevenLabsSection
            }

            Section {
                Button { showVoicePicker = true } label: {
                    SettingsNavigationLabel(
                        title: "settings.speech.voice.choose",
                        value: (speech.selectedVoice?.displayName ?? speech.selectedVoice?.name) ?? "—"
                    )
                }

                if usesCloudVoice {
                    Button { showBackupVoicePicker = true } label: {
                        SettingsNavigationLabel(
                            title: "settings.speech.backup_voice",
                            value: SystemVoicePreferences.voice(forLanguage: speech.primaryLanguage)?.name ?? "voice.system.default"
                        )
                    }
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
            } header: {
                Text("toolbar.voice")
            } footer: {
                if usesCloudVoice { Text("settings.speech.backup_voice.footer") }
            }

            Section {
                SpeechOutputRows(settings: settings)
            } header: {
                Text("speech_output.title")
            } footer: {
                Text("speech_output.footer")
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
        .sheet(isPresented: $showBackupVoicePicker) {
            BackupVoiceSheet(primaryLanguage: speech.primaryLanguage, onClose: { showBackupVoicePicker = false })
        }
        .sheet(item: $setupProvider) { provider in
            CloudSpeechSetupView(
                provider: provider,
                speech: speech,
                onClose: { setupProvider = nil },
                onSaved: { setupProvider = nil }
            )
        }
        .sheet(isPresented: $showElevenLabsUsage) {
            ElevenLabsUsageSheet(speech: speech)
        }
        .sheet(item: $voiceCreation, onDismiss: { speech.refreshElevenLabsUsage() }) { mode in
            ElevenLabsVoiceCreationView(mode: mode)
        }
        .cloudSpeechConsent(speech: speech, request: $consentRequest) { _ in
            afterConsent?()
            afterConsent = nil
        }
    }

    /// Runs `action`, and first asks if the service has a key but no permission. A service without
    /// a key cannot send anything, and asks on the last step of its setup.
    private func withConsent(engine: String, action: @escaping () -> Void) {
        Task {
            guard let provider = await speech.cloudSpeechNeedingPermission(engineId: engine) else {
                action()
                return
            }
            afterConsent = action
            consentRequest = provider
        }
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
