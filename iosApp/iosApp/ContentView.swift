import SwiftUI
import Shared
import AVFoundation
import UIKit

struct ContentView: View {
    var systemLowPowerMode: Bool = ProcessInfo.processInfo.isLowPowerModeEnabled
    @StateObject private var model: IosViewModel = {
        let vm = IosViewModel()
        vm.beginStartupIfNeeded()
        return vm
    }()
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject private var cloudShares = CloudKitScreenShareService.shared
    @State private var showVoiceSheet = false
    @State private var showLanguageSheet = false
    @State private var showSecondaryLanguageSheet = false
    @State private var showWelcomeFlow = false
    @State private var hasCompletedWelcome = UserDefaults.standard.bool(forKey: "welcome_flow_completed")
    @State private var showAddCategory = false
    @State private var showAddPhrase = false
    @State private var showUiSizeSheet = false
    @State private var showPronunciationSheet = false
    @State private var showSettingsPanel = false
    @State private var editingPhrase: Shared.Phrase? = nil
    @State private var restBannerVisible = false
    @State private var isEditingScreen = false
    @State private var isMessageFullscreen = false
    @State private var partnerDisplayAvailable = false
    @State private var partnerDisplayMuted = false
    @State private var hingePosture: DuoHingePosture = .unavailable
    @State private var restingWindowHeight: CGFloat = 0

    @State private var recorder = AudioRecorder()
    @State private var recordingForPhraseId: String? = nil

    @AppStorage("ui_textFieldHeight") private var uiTextFieldHeight: Double = 72
    @AppStorage("ui_inputFontSize") private var uiInputFontSize: Double = 20
    @AppStorage("ui_chipFontSize") private var uiChipFontSize: Double = 18
    @AppStorage("ui_playIconSize") private var uiPlayIconSize: Double = 36
    @AppStorage("partner_display_mode") private var partnerDisplayModeRaw: String = PartnerDisplayMode.whileCommunicating.rawValue

    private var isPowerSavingMode: Bool {
        systemLowPowerMode && model.settings.powerSavingOptimizationsEnabled
    }

    private var shouldShowWelcomeFlow: Bool {
        showWelcomeFlow || !hasCompletedWelcome
    }

    private var partnerDisplayMode: PartnerDisplayMode {
        PartnerDisplayMode(rawValue: partnerDisplayModeRaw) ?? .whileCommunicating
    }

    private var isConfiguringOrUnlocking: Bool {
        showSettingsPanel || showVoiceSheet || showLanguageSheet || showSecondaryLanguageSheet
            || showAddCategory || showAddPhrase || showUiSizeSheet || showPronunciationSheet
            || editingPhrase != nil
    }

    private struct DwellLoopKey: Equatable {
        let enabled: Bool
        let needsTick: Bool
        let powerSaving: Bool
    }

    private var dwellLoopKey: DwellLoopKey {
        DwellLoopKey(
            enabled: model.settings.dwellToSelectMillis > 0,
            needsTick: model.settings.needsDwellTick,
            powerSaving: isPowerSavingMode
        )
    }

    private var shouldShowPartnerDisplay: Bool {
        guard !partnerDisplayMuted else { return false }
        let isSpeakingOrActive = model.communication.playback.name != "Idle"
        return PartnerDisplayPolicy.shouldShow(
            mode: partnerDisplayMode,
            inWelcomeFlow: shouldShowWelcomeFlow,
            isConfiguringOrUnlocking: isConfiguringOrUnlocking,
            isEditingScreen: isEditingScreen,
            inputIsPaused: model.settings.inputIsPaused,
            hingePosture: hingePosture,
            messageText: model.communication.input,
            hasMessageParts: !model.communication.messageParts.isEmpty,
            isSpeakingOrActive: isSpeakingOrActive,
            isFullscreenMessage: isMessageFullscreen,
            isPowerSavingMode: isPowerSavingMode
        )
    }

    private func runOptionalAnimation(_ animation: Animation, _ body: () -> Void) {
        if PowerSavingPolicy.shared.allowAnimations(powerSaving: isPowerSavingMode) {
            withAnimation(animation, body)
        } else {
            body()
        }
    }

    @ViewBuilder
    private var mainContent: some View {
        if model.boardModeEnabled {
            SymbolBoardWorkspaceView(
                model: model,
                isEditingScreen: $isEditingScreen
            ) {
                runOptionalAnimation(.spring(response: 0.45, dampingFraction: 0.85, blendDuration: 0.1)) {
                    showSettingsPanel = true
                }
            }
        } else {
            TypingWorkspaceView(
                model: model,
                recorder: recorder,
                editingPhrase: $editingPhrase,
                showAddCategory: $showAddCategory,
                showAddPhrase: $showAddPhrase,
                isMessageFullscreen: $isMessageFullscreen,
                uiInputFontSize: uiInputFontSize,
                uiTextFieldHeight: uiTextFieldHeight,
                uiChipFontSize: uiChipFontSize,
                uiPlayIconSize: uiPlayIconSize,
                restingWindowHeight: restingWindowHeight,
                requestMicAndStart: requestMicAndStart
            )
        }
    }

    var body: some View {
        ContentViewSheetsAndEvents(
            model: model,
            showWelcomeFlow: $showWelcomeFlow,
            showVoiceSheet: $showVoiceSheet,
            showLanguageSheet: $showLanguageSheet,
            showSecondaryLanguageSheet: $showSecondaryLanguageSheet,
            showAddCategory: $showAddCategory,
            showAddPhrase: $showAddPhrase,
            showUiSizeSheet: $showUiSizeSheet,
            showPronunciationSheet: $showPronunciationSheet,
            showSettingsPanel: $showSettingsPanel,
            editingPhrase: $editingPhrase,
            uiTextFieldHeight: $uiTextFieldHeight,
            uiInputFontSize: $uiInputFontSize,
            uiChipFontSize: $uiChipFontSize,
            uiPlayIconSize: $uiPlayIconSize,
            recorder: recorder,
            saveRecordingPath: { phraseId, path in
                model.communication.setRecordingPath(path, for: phraseId)
            }
        ) {
            NavigationStack {
                Group {
                    if shouldShowWelcomeFlow {
                        WelcomeFlow(
                            model: model,
                            speech: model.speech,
                            backup: model.backup,
                            onComplete: {
                                model.settings.setStartupUsesScreens(model.boardModeEnabled)
                                hasCompletedWelcome = true
                                showWelcomeFlow = false
                                UserDefaults.standard.set(true, forKey: "welcome_flow_completed")
                            },
                            onSkip: {
                                model.settings.setStartupUsesScreens(model.boardModeEnabled)
                                hasCompletedWelcome = true
                                showWelcomeFlow = false
                                UserDefaults.standard.set(true, forKey: "welcome_flow_completed")
                            },
                            onRestoreComplete: {
                                hasCompletedWelcome = true
                                showWelcomeFlow = false
                                UserDefaults.standard.set(true, forKey: "welcome_flow_completed")
                            }
                        )
                    } else {
                        GeometryReader { proxy in
                            let widePadding = WindowLayoutClass.of(width: proxy.size.width).isLarge

                            VStack(spacing: model.boardModeEnabled ? 0 : 8) {
                                CommunicationNoticeBanner(communication: model.communication)
                                    .padding(.horizontal, (model.boardModeEnabled || widePadding) ? 16 : 0)
                                    .padding(.top, model.boardModeEnabled ? 8 : 0)
                                mainContent
                            }
                            // Screens owns its full-screen edge-to-edge padding; Typing adapts to window size.
                            .padding(model.boardModeEnabled ? 0 : (widePadding ? 12 : 16))
                            .frame(width: proxy.size.width, height: proxy.size.height)
                        }
                        // Measure resting window height outside the keyboard-inset GeometryReader so
                        // raising the on-screen keyboard on iPad or unfolded Duo never shrinks it.
                        .background {
                            GeometryReader { restingProxy in
                                Color.clear
                                    .onAppear { restingWindowHeight = restingProxy.size.height }
                                    .onChange(of: restingProxy.size.height) { _, h in restingWindowHeight = h }
                            }
                            .ignoresSafeArea(.keyboard)
                        }
                    }
                }
                .background(isPowerSavingMode ? Color.black : Color(.systemBackground))
                .navigationTitle(Text(LocalizedStringKey(model.boardModeEnabled ? "symbol.workspace.title" : "app.title")))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    if !shouldShowWelcomeFlow {
                        if partnerDisplayAvailable && partnerDisplayMode != .off {
                            ToolbarItem(placement: .topBarTrailing) {
                                Button(action: { partnerDisplayMuted.toggle() }) {
                                    Image(systemName: partnerDisplayMuted ? "rectangle.on.rectangle.slash" : "rectangle.on.rectangle")
                                        .accessibilityLabel(Text(LocalizedStringKey(
                                            partnerDisplayMuted ? "toolbar.partner_display.resume" : "toolbar.partner_display.pause"
                                        )))
                                }
                                .accessibilityHidden(model.settings.scanningEnabled && !model.settings.scanTopBarEnabled)
                            }
                        }

                        ToolbarItem(placement: .topBarTrailing) {
                            Button(action: {
                                runOptionalAnimation(.easeInOut(duration: 0.2)) {
                                    model.boardModeEnabled.toggle()
                                }
                            }) {
                                Image(systemName: model.boardModeEnabled ? "text.bubble" : "square.grid.3x3.fill")
                                    .accessibilityLabel(Text(LocalizedStringKey(model.boardModeEnabled ? "toolbar.switch_phrase_mode" : "toolbar.switch_symbol_mode")))
                            }
                            .accessibilityHidden(model.settings.scanningEnabled && !model.settings.scanTopBarEnabled)
                        }

                        ToolbarItem(placement: .topBarTrailing) {
                            Button(action: {
                                runOptionalAnimation(.spring(response: 0.45, dampingFraction: 0.85, blendDuration: 0.1)) {
                                    showSettingsPanel = true
                                }
                            }) {
                                Image(systemName: "slider.horizontal.3")
                                    .accessibilityLabel(Text("toolbar.settings_panel"))
                            }
                            .accessibilityHidden(model.settings.scanningEnabled && !model.settings.scanTopBarEnabled)
                        }
                    }
                }
            }
            .preferHorizontalToolbarOnDuo()
            .partnerDisplayAccessory(
                model: model,
                isEnabled: shouldShowPartnerDisplay,
                isAvailable: $partnerDisplayAvailable,
                hingePosture: $hingePosture
            )
            // Editing access relocks whenever Wingmate leaves the foreground, in either workspace.
            // Refresh call-audio permission when returning from iOS Settings (#436).
            .onChange(of: scenePhase) { _, phase in
                if phase == .active {
                    model.callAudio.refresh()
                } else {
                    model.editingAccess.lock()
                }
            }
            .onKeyPress(phases: [.down, .up]) { press -> KeyPress.Result in
                guard !shouldShowWelcomeFlow else { return .ignored }
                return model.settings.accessKey(press.characters, isDown: press.phase == .down) ? .handled : .ignored
            }
            .onChange(of: cloudShares.pendingShare) { _, share in
                // An accepted iCloud share link opens in the Screens workspace.
                if share != nil { model.boardModeEnabled = true }
            }
            .task(id: dwellLoopKey) {
                guard dwellLoopKey.enabled, dwellLoopKey.needsTick else { return }
                let intervalNs = UInt64(
                    PowerSavingPolicy.shared.dwellTickIntervalMillis(powerSaving: dwellLoopKey.powerSaving)
                ) * 1_000_000
                while !Task.isCancelled {
                    model.settings.tickAccessInput()
                    try? await Task.sleep(nanoseconds: intervalNs)
                }
            }
            .overlay(alignment: .bottomTrailing) {
                if !shouldShowWelcomeFlow && (model.settings.dwellToSelectMillis > 0 || !model.settings.selectKeyBinding.isEmpty) {
                    Button(action: model.settings.toggleInputPause) {
                        Image(systemName: model.settings.inputIsPaused ? "play.fill" : "pause.fill")
                            .font(.title2.weight(.semibold))
                            .frame(minWidth: 56, minHeight: 56)
                    }
                    .buttonStyle(.borderedProminent)
                    .buttonBorderShape(.circle)
                    .padding(16)
                    .accessibilityLabel(Text(LocalizedStringKey(model.settings.inputIsPaused ? "interaction.resume" : "interaction.rest_mode")))
                    .accessibilityAddTraits(.isButton)
                }
            }
            .overlay(alignment: .bottom) {
                if model.settings.inputIsPaused && restBannerVisible {
                    HStack(spacing: 12) {
                        Text("interaction.paused_status")
                            .font(.subheadline.weight(.semibold))
                        Button(action: model.settings.toggleInputPause) {
                            Text("interaction.resume")
                                .font(.subheadline.weight(.semibold))
                        }
                        .buttonStyle(.bordered)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .background {
                        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
                        if PowerSavingPolicy.shared.allowTranslucentMaterials(powerSaving: isPowerSavingMode) {
                            shape.fill(.regularMaterial)
                        } else {
                            shape.fill(Color.black)
                        }
                    }
                    .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(Color.accentColor, lineWidth: 2))
                    .padding(.bottom, 84)
                    .transition(
                        PowerSavingPolicy.shared.allowAnimations(powerSaving: isPowerSavingMode)
                            ? .move(edge: .bottom).combined(with: .opacity)
                            : .identity
                    )
                    .accessibilityAddTraits(.updatesFrequently)
                }
            }
            .task(id: model.settings.inputIsPaused) {
                if model.settings.inputIsPaused {
                    runOptionalAnimation(.easeInOut(duration: 0.2)) { restBannerVisible = true }
                    try? await Task.sleep(nanoseconds: 10_000_000_000)
                    runOptionalAnimation(.easeInOut(duration: 0.2)) { restBannerVisible = false }
                } else {
                    runOptionalAnimation(.easeInOut(duration: 0.2)) { restBannerVisible = false }
                }
            }
        }
        .environment(\.isPowerSavingMode, isPowerSavingMode)
        .preferredColorScheme(isPowerSavingMode ? .dark : nil)
        .background(isPowerSavingMode ? Color.black : Color(.systemBackground))
        .onChange(of: model.settings.powerSavingOptimizationsEnabled) { _, enabled in
            IosDiBridge().powerSavingState().setOptimizationsEnabled(enabled: enabled)
        }
    }

    private func requestMicAndStart(for phraseId: String) {
        func stopAndSaveCurrentRecording() {
            Task { @MainActor in
                guard let activePhraseId = recordingForPhraseId else { return }
                if let url = try? await recorder.stopRecording() {
                    model.communication.setRecordingPath(url.path, for: activePhraseId)
                }
                recordingForPhraseId = nil
            }
        }

        if recorder.isRecording {
            // Tapping mic while recording toggles stop/save. If a different phrase is tapped,
            // stop current recording first and then begin for the new phrase.
            let currentId = recordingForPhraseId
            stopAndSaveCurrentRecording()
            if currentId == phraseId {
                return
            }
        }

        AVAudioApplication.requestRecordPermission { granted in
            if granted {
                Task { @MainActor in
                    recordingForPhraseId = phraseId
                    _ = try? await recorder.startRecording()
                }
            }
        }
    }
}

struct ContentView_Previews: PreviewProvider {
    static var previews: some View { ContentView() }
}
