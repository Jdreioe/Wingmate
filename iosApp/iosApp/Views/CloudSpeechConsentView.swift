import SwiftUI

/// Says that text is sent, and to whom. Shown right above the button that allows it.
struct CloudSpeechDisclosure: View {
    let provider: CloudSpeechProvider

    var body: some View {
        Text(provider.format("cloud_consent.text"))
            .fixedSize(horizontal: false, vertical: true)
        Link(provider.format("cloud_consent.provider_privacy"), destination: provider.privacyURL)
    }
}

/// Asks for a service that was set up before Wingmate asked for permission. New setups ask on
/// their last step instead.
struct CloudSpeechConsentView: View {
    let provider: CloudSpeechProvider
    let onAllow: () -> Void
    let onDecline: () -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(provider.format("cloud_consent.title"))
                        .font(.title3.bold())
                        .accessibilityAddTraits(.isHeader)
                    CloudSpeechDisclosure(provider: provider)
                }
                .frame(maxWidth: 560, alignment: .leading)
                .padding(24)
                .frame(maxWidth: .infinity)
            }
            .safeAreaInset(edge: .bottom) {
                VStack(spacing: 8) {
                    Button(action: onAllow) {
                        Text(provider.format("cloud_consent.allow")).frame(maxWidth: .infinity, minHeight: 44)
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
        .presentationDetents([.medium, .large])
        .presentationBackground(Color(.systemBackground))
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
