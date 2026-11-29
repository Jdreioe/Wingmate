import AVFoundation
import Shared
import SwiftUI
import UniformTypeIdentifiers

enum ElevenLabsVoiceCreation: String, Identifiable {
    case design
    case clone

    var id: Self { self }

    var title: LocalizedStringKey {
        switch self {
        case .design: "elevenlabs.creation.design"
        case .clone: "elevenlabs.creation.clone"
        }
    }
}

struct ElevenLabsVoiceCreationView: View {
    let mode: ElevenLabsVoiceCreation
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @State private var name = ""
    @State private var description = ""
    @State private var previews: [ElevenLabsVoicePreview] = []
    @State private var selected: String?
    @State private var importing = false
    @State private var recording: Recording?
    @State private var captureURL: URL?
    @State private var recorder = AudioRecorder()
    @State private var isVisible = false
    @State private var consent = false
    @State private var busy = false
    @State private var error: LocalizedStringKey?
    @State private var completion: Completion?
    @StateObject private var playback = PreviewPlayback()

    private var facade: Shared.SpeechFacade { IosDiBridge().speechFacade() }

    private var canGenerate: Bool {
        let length = description.trimmingCharacters(in: .whitespacesAndNewlines).utf16.count
        let limits = ElevenLabsVoiceCreationLimits.shared
        return length >= Int(limits.minDescriptionLength) && length <= Int(limits.maxDescriptionLength)
    }

    private var canSave: Bool {
        !busy && captureURL == nil && !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            (mode == .design ? selected != nil : recording != nil && consent)
    }

    var body: some View {
        NavigationStack {
            Form {
                switch completion {
                case .created:
                    Text("elevenlabs.creation.created")
                case .verification:
                    Text("elevenlabs.creation.verify")
                    Link("elevenlabs.creation.open", destination: URL(string: "https://elevenlabs.io/app/voice-lab")!)
                case nil:
                    if mode == .design {
                        designFields
                    } else {
                        recordingFields
                    }
                    if mode == .clone || selected != nil {
                        TextField("elevenlabs.creation.name", text: $name).disabled(busy)
                    }
                    if busy { ProgressView() }
                    if let error { Text(error).foregroundStyle(.red) }
                }
            }
            .navigationTitle(Text(mode.title))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if completion == nil {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("common.cancel") { dismiss() }.disabled(busy)
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        let actionTitle: LocalizedStringKey = mode == .design ? "common.save" : "elevenlabs.creation.clone"
                        Button(actionTitle, action: save)
                            .disabled(!canSave)
                    }
                } else {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("common.done") { dismiss() }
                    }
                }
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.audio], allowsMultipleSelection: false) {
                guard case .success(let urls) = $0, let url = urls.first else {
                    if case .failure = $0 { error = "elevenlabs.creation.invalid_recording" }
                    return
                }
                run {
                    recording = await Task.detached(priority: .userInitiated) { Self.readRecording(url) }.value
                    consent = false
                    if recording == nil { error = "elevenlabs.creation.invalid_recording" }
                }
            }
            .interactiveDismissDisabled(busy)
            .onAppear { isVisible = true }
            .onChange(of: scenePhase) { _, phase in
                if phase == .background { discardCapture() }
            }
            .onDisappear {
                isVisible = false
                playback.stop()
                discardCapture()
            }
        }
    }

    @ViewBuilder
    private var recordingFields: some View {
        if let captureURL {
            Button("common.stop") { finishCapture(at: captureURL) }.disabled(busy)
            Text("phrase.recording").foregroundStyle(.secondary)
        } else {
            Button("phrase.record", action: startCapture).disabled(busy)
        }
        Button {
            playback.stop()
            importing = true
        } label: {
            if let recording {
                Text(recording.name)
            } else {
                Text("elevenlabs.creation.choose_recording")
            }
        }
        .disabled(busy || captureURL != nil)
        if let recording, captureURL == nil {
            Button {
                if playback.playingId == "recording" {
                    playback.stop()
                } else if !playback.play(id: "recording", audioBase64: recording.base64) {
                    error = "elevenlabs.creation.preview_failed"
                }
            } label: {
                if playback.playingId == "recording" {
                    Text("common.stop")
                } else {
                    Text("phrase.play_recording")
                }
            }
            .disabled(busy)
            Toggle("elevenlabs.creation.consent", isOn: $consent).disabled(busy)
        }
    }

    private func startCapture() {
        playback.stop()
        run {
            let granted = await withCheckedContinuation { continuation in
                AVAudioApplication.requestRecordPermission { continuation.resume(returning: $0) }
            }
            guard isVisible, scenePhase != .background else { return }
            guard granted else {
                error = "phrase.mic_permission_denied"
                return
            }
            let url = FileManager.default.temporaryDirectory
                .appendingPathComponent(UUID().uuidString)
                .appendingPathExtension("m4a")
            do {
                captureURL = try await recorder.startRecording(to: url)
                if !isVisible || scenePhase == .background { discardCapture() }
            } catch {
                self.error = "elevenlabs.creation.recording_failed"
            }
        }
    }

    private func finishCapture(at url: URL) {
        run {
            defer {
                captureURL = nil
                try? FileManager.default.removeItem(at: url)
            }
            do {
                _ = try await recorder.stopRecording()
                let sample = await Task.detached(priority: .userInitiated) { Self.readRecording(url) }.value
                guard isVisible else { return }
                if let sample {
                    recording = Recording(
                        name: NSLocalizedString("phrase.recording", comment: ""),
                        fileExtension: sample.fileExtension,
                        base64: sample.base64
                    )
                    consent = false
                } else {
                    error = "elevenlabs.creation.invalid_recording"
                }
            } catch {
                self.error = "elevenlabs.creation.recording_failed"
            }
        }
    }

    private func discardCapture() {
        recorder.discardRecording()
        if let captureURL { try? FileManager.default.removeItem(at: captureURL) }
        captureURL = nil
    }

    private var designFields: some View {
        Section {
            TextField("elevenlabs.creation.description", text: $description,
                      prompt: Text("elevenlabs.creation.example"), axis: .vertical)
                .lineLimit(2...4)
                .disabled(busy)
                .onChange(of: description) {
                    previews = []
                    selected = nil
                    playback.stop()
                }
            traitChips
            if !description.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !canGenerate {
                Text("elevenlabs.creation.description_length").font(.footnote).foregroundStyle(.secondary)
            }
            Button("elevenlabs.creation.generate") {
                playback.stop()
                run {
                    let generated = try await facade.designElevenLabsVoice(description: description)
                    previews = generated
                    selected = generated.first?.id
                }
            }
            .disabled(!canGenerate || busy)

            ForEach(Array(previews.enumerated()), id: \.element.id) { index, preview in
                HStack {
                    Button {
                        selected = preview.id
                    } label: {
                        Label {
                            Text("elevenlabs.creation.preview \(index + 1)")
                        } icon: {
                            Image(systemName: selected == preview.id ? "checkmark.circle.fill" : "circle")
                        }
                    }
                    .buttonStyle(.borderless)
                    .accessibilityAddTraits(selected == preview.id ? .isSelected : [])
                    Spacer()
                    let playing = playback.playingId == preview.id
                    Button {
                        if playing {
                            playback.stop()
                        } else if !playback.play(id: preview.id, audioBase64: preview.audioBase64) {
                            error = "elevenlabs.creation.preview_failed"
                        }
                    } label: {
                        Image(systemName: playing ? "stop.fill" : "play.fill")
                            .frame(minWidth: 44, minHeight: 44)
                    }
                    .buttonStyle(.borderless)
                    .accessibilityLabel(playing
                        ? Text("elevenlabs.creation.stop \(index + 1)")
                        : Text("elevenlabs.creation.play \(index + 1)"))
                }
                .disabled(busy)
            }
        }
    }

    private var traitChips: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: 6)], spacing: 6) {
            ForEach(Self.voiceDesignTraits, id: \.key) { trait in
                let label = LocalizedStringKey("elevenlabs.trait.\(trait.key)")
                let phrase = NSLocalizedString("elevenlabs.prompt.\(trait.key)", comment: "Voice design prompt")
                let updated = ElevenLabsVoiceDesignPrompt.shared.addTrait(
                    description: description, trait: phrase, prepend: trait.prepend
                )
                Button {
                    if let updated { description = updated }
                } label: {
                    Text(label)
                        .font(.subheadline)
                        .padding(.horizontal, 6)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(.quaternary, in: Capsule())
                }
                .buttonStyle(.borderless)
                .disabled(busy || updated == nil)
            }
        }
    }

    private static let voiceDesignTraits: [(key: String, prepend: Bool)] = [
        ("warm", false), ("clear", false), ("calm", false), ("bright", false),
        ("deep", false), ("steady", false), ("conversational", false),
        ("danish", true), ("english", true), ("german", true)
    ]

    private func save() {
        playback.stop()
        run {
            if mode == .design, let selected {
                try await facade.saveDesignedElevenLabsVoice(name: name, description: description, previewId: selected)
                completion = .created
            } else if mode == .clone, let recording, consent {
                let result = try await facade.cloneElevenLabsVoice(
                    name: name, recordingBase64: recording.base64, fileExtension: recording.fileExtension
                )
                self.recording = nil
                completion = result.requiresVerification ? .verification : .created
            }
        }
    }

    private func run(_ operation: @escaping @MainActor () async throws -> Void) {
        guard !busy else { return }
        busy = true
        error = nil
        Task { @MainActor in
            defer { busy = false }
            do {
                try await operation()
            } catch {
                guard !error.isNativeCancellation else { return }
                self.error = error.nativeFailure?.kind == .validation
                    ? "elevenlabs.creation.refused" : "elevenlabs.creation.failed"
            }
        }
    }

    private enum Completion { case created, verification }

    private struct Recording: Sendable {
        let name: String
        let fileExtension: String
        let base64: String
    }

    nonisolated private static func readRecording(_ url: URL) -> Recording? {
        let granted = url.startAccessingSecurityScopedResource()
        defer { if granted { url.stopAccessingSecurityScopedResource() } }
        let fileExtension = url.pathExtension.lowercased()
        guard ["mp3", "wav", "m4a"].contains(fileExtension) else { return nil }
        let limit = Int(ElevenLabsVoiceCreationLimits.shared.maxRecordingBytes)
        do {
            let file = try FileHandle(forReadingFrom: url)
            defer { try? file.close() }
            var data = Data()
            while let chunk = try file.read(upToCount: 64 * 1024), !chunk.isEmpty {
                guard chunk.count <= limit - data.count else { return nil }
                data.append(chunk)
            }
            guard !data.isEmpty else { return nil }
            return Recording(name: url.lastPathComponent, fileExtension: fileExtension, base64: data.base64EncodedString())
        } catch {
            return nil
        }
    }
}

private final class PreviewPlayback: NSObject, ObservableObject, AVAudioPlayerDelegate {
    @Published private(set) var playingId: String?
    private var player: AVAudioPlayer?

    func play(id: String, audioBase64: String) -> Bool {
        stop()
        guard let data = Data(base64Encoded: audioBase64),
              let next = try? AVAudioPlayer(data: data) else { return false }
        AudioSessionHelper.activatePlayback()
        next.delegate = self
        player = next
        playingId = id
        guard next.play() else {
            stop()
            return false
        }
        return true
    }

    func stop() {
        player?.stop()
        player = nil
        playingId = nil
    }

    func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        if self.player === player { stop() }
    }
}
