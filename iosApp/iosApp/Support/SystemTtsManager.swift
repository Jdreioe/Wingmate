import Foundation
import AVFoundation
import Shared

/// The device voice. Kotlin's Communication session drives it through `IosDeviceSpeech`
/// whenever the System engine speaks, including when a cloud voice falls back to it.
final class SystemTtsManager: NSObject, AVSpeechSynthesizerDelegate, IosDeviceSpeech {
    static let shared = SystemTtsManager()
    private let synth = AVSpeechSynthesizer()

    /// The utterances of the request in progress and how to report its end.
    private var request: (utterances: [AVSpeechUtterance], onFinished: (KotlinBoolean) -> Void)?

    private let voiceCacheLock = NSLock()
    private var cachedVoices: [AVSpeechSynthesisVoice]?
    private var voiceLoadTask: Task<[AVSpeechSynthesisVoice], Never>?
    private var voiceCacheGeneration: UInt64 = 0
    private var voicesObserver: NSObjectProtocol?

    private override init() {
        super.init()
        synth.delegate = self
        // Share the app's AVAudioSession so microphone injection (.spokenAudio) and
        // private preview routing apply consistently to System voices (#406, #436).
        synth.usesApplicationAudioSession = true
        voicesObserver = NotificationCenter.default.addObserver(
            forName: AVSpeechSynthesizer.availableVoicesDidChangeNotification,
            object: nil,
            queue: nil
        ) { [weak self] _ in
            self?.invalidateVoiceCache()
        }
    }

    deinit {
        if let voicesObserver {
            NotificationCenter.default.removeObserver(voicesObserver)
        }
    }

    private enum VoiceLoadAction {
        case cached([AVSpeechSynthesisVoice])
        case join(Task<[AVSpeechSynthesisVoice], Never>)
        case started(Task<[AVSpeechSynthesisVoice], Never>, UInt64)
    }

    private func withVoiceCacheLock<T>(_ body: () -> T) -> T {
        voiceCacheLock.lock()
        defer { voiceCacheLock.unlock() }
        return body()
    }

    /// Returns the already-cached voice catalog without triggering a blocking AVFoundation query.
    var cachedSystemVoicesSnapshot: [AVSpeechSynthesisVoice]? {
        withVoiceCacheLock { cachedVoices }
    }

    func invalidateVoiceCache() {
        withVoiceCacheLock {
            voiceCacheGeneration &+= 1
            cachedVoices = nil
            voiceLoadTask = nil
        }
    }

    /// Pre-loads the system voice catalog on a background thread so opening Voice settings
    /// or speaking for the first time does not stall the UI thread.
    func warmUpVoices() {
        if cachedSystemVoicesSnapshot != nil { return }
        Task.detached(priority: .utility) { [weak self] in
            _ = await self?.loadSystemVoices(forceRefresh: false)
        }
    }

    /// Loads installed system voices off the main thread, coalescing concurrent callers.
    func loadSystemVoices(forceRefresh: Bool = false) async -> [AVSpeechSynthesisVoice] {
        let action: VoiceLoadAction = withVoiceCacheLock {
            if forceRefresh {
                voiceCacheGeneration &+= 1
                cachedVoices = nil
                voiceLoadTask = nil
            } else if let cached = cachedVoices {
                return .cached(cached)
            } else if let existing = voiceLoadTask {
                return .join(existing)
            }
            let generation = voiceCacheGeneration
            let task = Task.detached(priority: .userInitiated) {
                AVSpeechSynthesisVoice.speechVoices()
            }
            voiceLoadTask = task
            return .started(task, generation)
        }

        switch action {
        case .cached(let voices):
            return voices
        case .join(let existing):
            return await existing.value
        case .started(let task, let loadGeneration):
            let loaded = await task.value
            withVoiceCacheLock {
                if voiceCacheGeneration == loadGeneration {
                    cachedVoices = loaded
                    voiceLoadTask = nil
                }
            }
            return loaded
        }
    }

    private func availableVoicesSnapshot() -> [AVSpeechSynthesisVoice] {
        if let cached = cachedSystemVoicesSnapshot {
            return cached
        }
        let loaded = AVSpeechSynthesisVoice.speechVoices()
        return withVoiceCacheLock {
            if cachedVoices == nil {
                cachedVoices = loaded
            }
            return cachedVoices ?? loaded
        }
    }

    func speak(
        segments: [SpeechSegment],
        languageTag: String,
        rate: Double,
        pitch: Double,
        onFinished: @escaping (KotlinBoolean) -> Void
    ) {
        speak(
            segments: segments,
            languageTag: languageTag,
            rate: rate,
            pitch: pitch,
            audioRoute: AudioRouteDecision(route: .systemdefault, duckAudio: false, requiresRouteOverride: false, outputKey: ""),
            onFinished: onFinished
        )
    }

    func speak(
        segments: [SpeechSegment],
        languageTag: String,
        rate: Double,
        pitch: Double,
        audioRoute: AudioRouteDecision,
        onFinished: @escaping (KotlinBoolean) -> Void
    ) {
        finishRequest(spoken: false)
        if synth.isSpeaking { synth.stopSpeaking(at: .immediate) }

        let utteranceVolume: Float = audioRoute.duckAudio ? AudioSessionHelper.duckedPreviewVolume : 1.0
        let utterances: [AVSpeechUtterance] = segments.compactMap { segment in
            guard !segment.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
            let utterance = AVSpeechUtterance(string: segment.text)
            utterance.voice = resolveVoice(for: segment.languageTag ?? languageTag)
            utterance.rate = Float(min(
                max(Double(AVSpeechUtteranceDefaultSpeechRate) * rate, Double(AVSpeechUtteranceMinimumSpeechRate)),
                Double(AVSpeechUtteranceMaximumSpeechRate)
            ))
            utterance.pitchMultiplier = Float(min(max(pitch, 0.5), 2.0))
            utterance.volume = utteranceVolume
            if segment.pauseDurationMs > 0 {
                utterance.postUtteranceDelay = TimeInterval(segment.pauseDurationMs) / 1_000.0
            }
            return utterance
        }
        guard !utterances.isEmpty else {
            onFinished(KotlinBoolean(bool: true))
            return
        }

        AudioSessionHelper.activate(for: audioRoute)
        request = (utterances, onFinished)
        utterances.forEach { synth.speak($0) }
    }

    func pause() {
        _ = synth.pauseSpeaking(at: .immediate)
    }

    func resume() {
        _ = synth.continueSpeaking()
    }

    func stop() {
        finishRequest(spoken: false)
        synth.stopSpeaking(at: .immediate)
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        if let request, request.utterances.last === utterance {
            finishRequest(spoken: true)
        }
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
        if let request, request.utterances.contains(where: { $0 === utterance }) {
            finishRequest(spoken: false)
        }
    }

    private func finishRequest(spoken: Bool) {
        guard let finished = request else { return }
        request = nil
        finished.onFinished(KotlinBoolean(bool: spoken))
    }

    func preview(_ voice: AVSpeechSynthesisVoice, text: String) {
        stop()
        let utterance = AVSpeechUtterance(string: text)
        utterance.voice = voice
        utterance.rate = AVSpeechUtteranceDefaultSpeechRate
        AudioSessionHelper.activatePlayback()
        synth.speak(utterance)
    }

    /// Resolves the voice for a language: the voice the user picked in Wingmate for that
    /// language wins; otherwise fall back to a language-based match.
    func resolveVoice(for language: String?) -> AVSpeechSynthesisVoice? {
        let raw = language?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if let chosen = SystemVoicePreferences.voice(forLanguage: raw.isEmpty ? Locale.current.identifier : raw) {
            return chosen
        }
        guard !raw.isEmpty else { return nil }

        let candidates = normalizedLanguageCandidates(from: raw)
        let allVoices = availableVoicesSnapshot()

        // 1) Prefer exact locale matches among installed voices.
        if let exact = allVoices.first(where: { voice in
            candidates.contains(where: { $0.caseInsensitiveCompare(voice.language) == .orderedSame })
        }) {
            return exact
        }

        // 2) Fall back to matching language code prefix (e.g. "da" -> "da-DK").
        let languageCode = languageCodeOnly(from: raw)
        if !languageCode.isEmpty,
           let prefix = allVoices.first(where: { $0.language.lowercased().hasPrefix(languageCode + "-") || $0.language.lowercased() == languageCode }) {
            return prefix
        }

        // 3) Try Apple resolver with normalized candidates.
        for candidate in candidates {
            if let voice = AVSpeechSynthesisVoice(language: candidate) {
                return voice
            }
        }

        // 4) Final fallback: language-only (e.g. "da").
        if !languageCode.isEmpty {
            return AVSpeechSynthesisVoice(language: languageCode)
        }

        return nil
    }

    private func normalizedLanguageCandidates(from raw: String) -> [String] {
        var out: [String] = []

        func add(_ value: String) {
            let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { return }
            if !out.contains(where: { $0.caseInsensitiveCompare(trimmed) == .orderedSame }) {
                out.append(trimmed)
            }
        }

        let dash = raw.replacingOccurrences(of: "_", with: "-")
        add(raw)
        add(dash)

        // Locale canonicalization can produce underscore form, so add both styles.
        let localeCanonical = Locale(identifier: dash).identifier
        add(localeCanonical)
        add(localeCanonical.replacingOccurrences(of: "_", with: "-"))

        let code = languageCodeOnly(from: dash)
        if !code.isEmpty {
            add(code)
        }

        return out
    }

    private func languageCodeOnly(from value: String) -> String {
        let normalized = value.replacingOccurrences(of: "_", with: "-").lowercased()
        return normalized.split(separator: "-").first.map(String.init) ?? ""
    }
}

/// In-app choice of on-device voice per language, keyed by language code (e.g. "da").
/// Stores `AVSpeechSynthesisVoice.identifier`, so it covers Apple voices, Personal Voice and
/// voices from third-party speech-synthesis provider apps — without relying on the
/// Spoken Content defaults in iOS Accessibility settings.
enum SystemVoicePreferences {
    private static let key = "ios_system_voice_by_language"

    static func languageCode(of language: String) -> String {
        let normalized = language.replacingOccurrences(of: "_", with: "-").lowercased()
        return normalized.split(separator: "-").first.map(String.init) ?? normalized
    }

    static var all: [String: String] {
        UserDefaults.standard.dictionary(forKey: key) as? [String: String] ?? [:]
    }

    static func identifier(forLanguage language: String) -> String? {
        all[languageCode(of: language)]
    }

    static func voice(forLanguage language: String) -> AVSpeechSynthesisVoice? {
        guard let id = identifier(forLanguage: language) else { return nil }
        // Returns nil if the voice was deleted or Personal Voice access was revoked.
        return AVSpeechSynthesisVoice(identifier: id)
    }

    static func setIdentifier(_ identifier: String?, forLanguage language: String) {
        var map = all
        map[languageCode(of: language)] = identifier
        UserDefaults.standard.set(map, forKey: key)
    }
}
