import Shared
import SwiftUI
import UniformTypeIdentifiers

/// What reading a Word document or Google Docs link into the speech import produced.
enum SpeechDocumentOutcome: Equatable {
    case imported(title: String?, text: String)
    case failed(SpeechDocumentFailure)
    case cancelled
}

/// Reading a document into the speech draft. A failure keeps the draft as it was.
enum SpeechDocumentStatus: Equatable {
    case idle
    case loading
    case failed(SpeechDocumentFailure)
}

extension UTType {
    /// Word documents; the system declares this type, so the lookup does not fail in practice.
    static let wordDocument = UTType("org.openxmlformats.wordprocessingml.document") ?? .data
}

/// Opens a Word document or a Google Docs link to fill the speech, with loading and failure shown as text.
struct SpeechDocumentSection: View {
    @Binding var link: String
    let status: SpeechDocumentStatus
    let onOpenDocument: () -> Void
    let onSubmitLink: () -> Void

    private var canSubmitLink: Bool {
        status != .loading && !link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        Section {
            Text("speech_import.document_help")
            Button(action: onOpenDocument) {
                Label("speech_import.open_document", systemImage: "doc.text")
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            }
            .disabled(status == .loading)
            TextField(NSLocalizedString("speech_import.link", comment: ""), text: $link)
                .keyboardType(.URL)
                .textContentType(.URL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.go)
                .onSubmit { if canSubmitLink { onSubmitLink() } }
                .disabled(status == .loading)
            Button(action: onSubmitLink) {
                Label("speech_import.link_submit", systemImage: "link")
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            }
            .disabled(!canSubmitLink)
            switch status {
            case .idle:
                EmptyView()
            case .loading:
                HStack(spacing: 12) {
                    ProgressView()
                    Text("speech_import.loading")
                }
                .accessibilityElement(children: .combine)
            case .failed(let failure):
                Label {
                    Text(failure.message)
                } icon: {
                    Image(systemName: "exclamationmark.triangle.fill")
                }
                .foregroundStyle(.red)
                .accessibilityElement(children: .combine)
                if failure.isRetryable {
                    Button("common.retry", action: onSubmitLink)
                        .frame(minHeight: 44)
                }
            }
        } footer: {
            Text("speech_import.link_hint")
        }
        .onChange(of: status) { _, newStatus in
            if case .failed(let failure) = newStatus {
                UIAccessibility.post(notification: .announcement, argument: failure.message)
            }
        }
    }
}

private extension SpeechDocumentFailure {
    /// Why the document could not be read, and what to do about it.
    var message: String {
        switch self {
        case .notDocx: return NSLocalizedString("speech_import.error.not_docx", comment: "")
        case .tooLarge: return NSLocalizedString("speech_import.error.too_large", comment: "")
        case .noText: return NSLocalizedString("speech_import.error.no_text", comment: "")
        case .notGoogleDocsLink: return NSLocalizedString("speech_import.error.not_google_docs", comment: "")
        case .notSharedPublicly: return NSLocalizedString("speech_import.error.not_shared", comment: "")
        case .network: return NSLocalizedString("speech_import.error.network", comment: "")
        default: return NSLocalizedString("speech_import.error.unreadable", comment: "")
        }
    }
}
