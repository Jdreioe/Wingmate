import Shared
import SwiftUI
import UniformTypeIdentifiers

/// What reading a Word document or Google Docs link into the speech import produced.
enum SpeechDocumentOutcome: Equatable {
    case imported(title: String?, text: String)
    case failed(SpeechDocumentFailure)
    case cancelled
}

/// The speech fields of the New Screen sheet.
struct SpeechDraft: Equatable {
    var name = ""
    var text = ""
    var paragraphsPerPage = 4
}

/// What saving an edited speech into its Screen did.
enum SpeechUpdateOutcome: Equatable {
    case saved
    /// Nothing was saved yet: this many customized Buttons no longer match the text.
    case wouldLoseButtons(Int)
    case failed
}

/// An existing speech Screen open in the speech editor.
struct SpeechEditSession: Equatable {
    let boardSetId: String
    let saved: SpeechDraft
    /// An unfinished new speech, put back when editing ends.
    let newSpeech: SpeechDraft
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

/// Quick actions for importing a Word file or a Google Docs link, with inline status.
struct SpeechDocumentSection: View {
    @Binding var link: String
    @Binding var showLinkInput: Bool
    let status: SpeechDocumentStatus
    let onOpenDocument: () -> Void
    let onSubmitLink: () -> Void

    @State private var wasLoading = false

    private var canSubmitLink: Bool {
        status != .loading && !link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        Section {
            Button(action: onOpenDocument) {
                Label("speech_import.open_document", systemImage: "doc.text")
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            }
            .disabled(status == .loading)
            Button {
                showLinkInput.toggle()
            } label: {
                Label("speech_import.google_docs", systemImage: "link")
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            }
            .disabled(status == .loading)
            if showLinkInput {
                TextField(NSLocalizedString("speech_import.link", comment: ""), text: $link)
                    .keyboardType(.URL)
                    .textContentType(.URL)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.go)
                    .onSubmit { if canSubmitLink { onSubmitLink() } }
                    .disabled(status == .loading)
                Button("speech_import.link_submit", action: onSubmitLink)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .disabled(!canSubmitLink)
            }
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
            if showLinkInput {
                Text("speech_import.link_hint")
            }
        }
        .onChange(of: status) { _, newStatus in
            if newStatus == .loading {
                wasLoading = true
            } else {
                if wasLoading && newStatus == .idle {
                    showLinkInput = false
                }
                wasLoading = false
            }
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
        case .notdocx: return NSLocalizedString("speech_import.error.not_docx", comment: "")
        case .toolarge: return NSLocalizedString("speech_import.error.too_large", comment: "")
        case .notext: return NSLocalizedString("speech_import.error.no_text", comment: "")
        case .notgoogledocslink: return NSLocalizedString("speech_import.error.not_google_docs", comment: "")
        case .notsharedpublicly: return NSLocalizedString("speech_import.error.not_shared", comment: "")
        case .network: return NSLocalizedString("speech_import.error.network", comment: "")
        default: return NSLocalizedString("speech_import.error.unreadable", comment: "")
        }
    }
}
