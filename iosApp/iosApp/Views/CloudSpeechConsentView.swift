import SwiftUI

/// Says what an online voice sends, and to whom, before anything is sent.
struct CloudSpeechConsentView: View {
    let provider: CloudSpeechProvider
    let onAllow: () -> Void
    let onDecline: () -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    Text(format("cloud_consent.title"))
                        .font(.title2.bold())
                        .accessibilityAddTraits(.isHeader)
                    point(Text(format("cloud_consent.text")), icon: "text.bubble")
                    if provider == .elevenLabs {
                        point(Text("cloud_consent.recordings"), icon: "mic")
                    }
                    point(Text(format("cloud_consent.account")), icon: "key")
                    point(Text("cloud_consent.alternative"), icon: "iphone")
                    Link(format("cloud_consent.provider_privacy"), destination: provider.privacyURL)
                        .frame(minHeight: 44)
                    Link("about.privacy_policy", destination: WingmateLinks.privacyPolicy)
                        .frame(minHeight: 44)
                }
                .frame(maxWidth: 560, alignment: .leading)
                .padding(24)
                .frame(maxWidth: .infinity)
            }
            .safeAreaInset(edge: .bottom) {
                VStack(spacing: 8) {
                    Button(action: onAllow) {
                        Text(format("cloud_consent.allow")).frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .buttonStyle(.borderedProminent)
                    Button(action: onDecline) {
                        Text("cloud_consent.decline").frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .buttonStyle(.bordered)
                }
                .frame(maxWidth: 560)
                .padding(.horizontal, 24)
                .padding(.vertical, 12)
                .frame(maxWidth: .infinity)
                .background(Color(.systemBackground))
            }
        }
    }

    /// A line of text beside an icon, with every line of text starting at the same place.
    private func point(_ text: Text, icon: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Image(systemName: icon)
                .foregroundStyle(.tint)
                .frame(minWidth: 28)
                .accessibilityHidden(true)
            text.fixedSize(horizontal: false, vertical: true)
        }
    }

    private func format(_ key: String) -> String {
        String(format: NSLocalizedString(key, comment: ""), provider.companyName)
    }
}

private struct CloudSpeechConsentModifier: ViewModifier {
    @ObservedObject var speech: SpeechSettingsModel
    @Binding var request: CloudSpeechProvider?
    let onAllowed: (CloudSpeechProvider) -> Void
    @State private var allowed: CloudSpeechProvider?

    func body(content: Content) -> some View {
        // Continue after dismissal, because the next step may present its own sheet.
        content.sheet(item: $request, onDismiss: {
            guard let provider = allowed else { return }
            allowed = nil
            onAllowed(provider)
        }) { provider in
            CloudSpeechConsentView(
                provider: provider,
                onAllow: {
                    speech.allowCloudSpeech(provider)
                    allowed = provider
                    request = nil
                },
                onDecline: { request = nil }
            )
        }
    }
}

extension View {
    func cloudSpeechConsent(
        speech: SpeechSettingsModel,
        request: Binding<CloudSpeechProvider?>,
        onAllowed: @escaping (CloudSpeechProvider) -> Void
    ) -> some View {
        modifier(CloudSpeechConsentModifier(speech: speech, request: request, onAllowed: onAllowed))
    }
}
