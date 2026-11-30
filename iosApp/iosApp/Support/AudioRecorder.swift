import Foundation
import AVFoundation

@MainActor
final class AudioRecorder: NSObject, AVAudioRecorderDelegate, AVAudioPlayerDelegate {
    private(set) var isRecording = false
    private var recorder: AVAudioRecorder?
    private var player: AVAudioPlayer?

    func startRecording(to destination: URL? = nil) async throws -> URL {
        let url: URL
        if let destination {
            url = destination
        } else {
            let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
            let dir = docs.appendingPathComponent("Recordings", isDirectory: true)
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            url = dir.appendingPathComponent("phrase_\(UUID().uuidString).m4a")
        }
        let session = AVAudioSession.sharedInstance()
        let settings: [String: Any] = [
            AVFormatIDKey: Int(kAudioFormatMPEG4AAC),
            AVSampleRateKey: 44100,
            AVNumberOfChannelsKey: 1,
            AVEncoderAudioQualityKey: AVAudioQuality.medium.rawValue
        ]
        do {
            try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker])
            try session.setActive(true)
            let capture = try AVAudioRecorder(url: url, settings: settings)
            capture.delegate = self
            guard capture.record() else { throw CocoaError(.fileWriteUnknown) }
            recorder = capture
            isRecording = true
            return url
        } catch {
            try? session.setActive(false, options: .notifyOthersOnDeactivation)
            try? FileManager.default.removeItem(at: url)
            throw error
        }
    }

    func stopRecording() async throws -> URL {
        guard let recorder else { throw CocoaError(.fileNoSuchFile) }
        recorder.stop()
        self.recorder = nil
        isRecording = false
        try AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        return recorder.url
    }

    func discardRecording() {
        guard let recorder else { return }
        recorder.stop()
        self.recorder = nil
        isRecording = false
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        try? FileManager.default.removeItem(at: recorder.url)
    }

    func play(url: URL) {
        do {
            player?.stop()
            player = try AVAudioPlayer(contentsOf: url)
            player?.prepareToPlay()
            player?.play()
        } catch {
            print("Failed to play: \(error)")
        }
    }

    func stopPlayback() {
        player?.stop()
        player = nil
    }
}
