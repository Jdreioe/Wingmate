import Foundation

/// An online speech service that receives the text Wingmate speaks. The Communicator must allow
/// each one before it can be set up or selected (App Store Review Guideline 5.1.2).
enum CloudSpeechProvider: String, Identifiable {
    case azure, google, elevenLabs

    init?(engineId: String) {
        switch engineId {
        case "AZURE_USER_RESOURCE", "AZURE_MANAGED": self = .azure
        case "GOOGLE_CLOUD": self = .google
        case "ELEVENLABS": self = .elevenLabs
        default: return nil
        }
    }

    var id: String { rawValue }

    /// The company that receives the text.
    var companyName: String {
        switch self {
        case .azure: "Microsoft Azure"
        case .google: "Google Cloud"
        case .elevenLabs: "ElevenLabs"
        }
    }

    var privacyURL: URL {
        switch self {
        case .azure: URL(string: "https://privacy.microsoft.com/privacystatement")!
        case .google: URL(string: "https://cloud.google.com/terms/cloud-privacy-notice")!
        case .elevenLabs: URL(string: "https://elevenlabs.io/privacy-policy")!
        }
    }
}

/// Public pages linked from the app and from App Store Connect.
enum WingmateLinks {
    static let privacyPolicy = URL(string: "https://github.com/Jdreioe/Wingmate/blob/main/PRIVACY_POLICY.md")!
    static let support = URL(string: "https://github.com/Jdreioe/Wingmate/blob/main/SUPPORT.md")!
    static let sourceCode = URL(string: "https://github.com/Jdreioe/Wingmate")!
    static let arasaac = URL(string: "https://arasaac.org")!
    static let openSymbols = URL(string: "https://www.opensymbols.org")!
    static let supportEmail = "wingmate@dreioe.dk"
}
