import AVFAudio
import AVKit
import Shared
import SwiftUI

/// Speaks on tap and opens the speech-output picker when held. The hold is longer than a normal
/// long press, so slow presses still speak. With touch-down selection the button has already acted
/// on contact, so there the picker is reached from Settings or the accessibility action.
struct SpeakButton<Label: View>: View {
    @ObservedObject var settings: AppSettingsModel
    var isEnabled = true
    let action: () -> Void
    @ViewBuilder let label: () -> Label

    @State private var choosingOutput = false

    var body: some View {
        holdable
            .accessibilityAction(named: Text("speech_output.title")) { choosingOutput = true }
            .sheet(isPresented: $choosingOutput) {
                SpeechOutputSheet(settings: settings) { choosingOutput = false }
            }
    }

    @ViewBuilder
    private var holdable: some View {
        // The release that ends a hold also triggers the button, so it is ignored while choosing.
        let button = Button(action: { if !choosingOutput { action() } }, label: label)
            .buttonStyle(CommunicationButtonStyle(touchDown: settings.selectOnTouchDown))
            .disabled(!isEnabled)
        if settings.selectOnTouchDown {
            button
        } else {
            button
                .contentShape(Rectangle())
                .simultaneousGesture(
                    LongPressGesture(minimumDuration: Double(SpeechOutputSelection.shared.HOLD_MILLIS) / 1_000)
                        .onEnded { _ in
                            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                            choosingOutput = true
                        }
                )
        }
    }
}

private struct SpeechOutputSheet: View {
    @ObservedObject var settings: AppSettingsModel
    let onClose: () -> Void

    var body: some View {
        NavigationStack {
            List { SpeechOutputRows(settings: settings, onChosen: onClose) }
                .navigationTitle(Text("speech_output.title"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("common.done", action: onClose)
                    }
                }
        }
        .presentationDetents([.medium, .large])
    }
}

/// The choices, shared by the sheet and Speech settings. iOS does not let an app list or pick
/// other devices itself, so those are chosen in the system's own output picker.
struct SpeechOutputRows: View {
    @ObservedObject var settings: AppSettingsModel
    var onChosen: () -> Void = {}

    @State private var systemOutputName = Self.currentOutputName()

    private var usesSpeaker: Bool { settings.speechOutput == SpeechOutputSelection.shared.SPEAKER }

    var body: some View {
        Group {
            choice(
                "speech_output.automatic",
                detail: systemOutputName,
                systemImage: "speaker.wave.2",
                selected: !usesSpeaker,
                output: SpeechOutputSelection.shared.AUTOMATIC
            )
            choice(
                "speech_output.speaker",
                systemImage: "iphone",
                selected: usesSpeaker,
                output: SpeechOutputSelection.shared.SPEAKER
            )
            SwiftUI.Label("speech_output.other_devices", systemImage: "airplayaudio")
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                .accessibilityHidden(true)
                .overlay {
                    SystemOutputPicker(accessibilityLabel: NSLocalizedString("speech_output.other_devices", comment: "")) {
                        // The device picked there only gets the speech when Wingmate follows the system.
                        settings.setSpeechOutput(SpeechOutputSelection.shared.AUTOMATIC)
                    }
                }
        }
        .onReceive(
            NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification).receive(on: RunLoop.main)
        ) { _ in
            systemOutputName = Self.currentOutputName()
        }
    }

    private func choice(
        _ title: LocalizedStringKey,
        detail: String? = nil,
        systemImage: String,
        selected: Bool,
        output: String
    ) -> some View {
        Button {
            settings.setSpeechOutput(output)
            onChosen()
        } label: {
            HStack {
                SwiftUI.Label {
                    VStack(alignment: .leading) {
                        Text(title)
                        if let detail { Text(detail).font(.footnote).foregroundStyle(.secondary) }
                    }
                } icon: {
                    Image(systemName: systemImage)
                }
                Spacer()
                if selected {
                    Image(systemName: "checkmark").foregroundStyle(Color.accentColor).accessibilityHidden(true)
                }
            }
            .frame(minHeight: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private static func currentOutputName() -> String? {
        AVAudioSession.sharedInstance().currentRoute.outputs.first?.portName
    }
}

/// The system's output picker button, stretched invisibly over a row so the whole row opens it.
private struct SystemOutputPicker: UIViewRepresentable {
    let accessibilityLabel: String
    let onOpen: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onOpen: onOpen) }

    func makeUIView(context: Context) -> AVRoutePickerView {
        let view = AVRoutePickerView()
        view.tintColor = .clear
        view.activeTintColor = .clear
        view.delegate = context.coordinator
        view.accessibilityLabel = accessibilityLabel
        return view
    }

    func updateUIView(_ view: AVRoutePickerView, context: Context) {
        context.coordinator.onOpen = onOpen
    }

    final class Coordinator: NSObject, AVRoutePickerViewDelegate {
        var onOpen: () -> Void
        init(onOpen: @escaping () -> Void) { self.onOpen = onOpen }
        func routePickerViewWillBeginPresentingRoutes(_ routePickerView: AVRoutePickerView) { onOpen() }
    }
}
