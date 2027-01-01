import SwiftUI
import Shared

/// Fix it, and a pencil for saying the selection in the Communicator's own words.
struct SentenceEditRow: View {
    @ObservedObject var communication: CommunicationModel
    let settings: AppSettingsModel
    /// Screens offer the pencil without a suggestion too. In Typing the Message is already editable.
    var offersWordingAlone = false
    @State private var editing: EditedWording?

    private struct EditedWording: Identifiable {
        let id = UUID()
        let draft: Shared.WordingDraft
    }

    var body: some View {
        HStack(spacing: 8) {
            SentenceEditButton(communication: communication)
            if let draft = communication.wordingDraft, offersWordingAlone || communication.sentenceEdit != nil {
                Button {
                    editing = EditedWording(draft: draft)
                } label: {
                    Image(systemName: "pencil").frame(minWidth: 44, minHeight: 44)
                }
                .buttonStyle(.bordered)
                .accessibilityLabel(Text("wording.title"))
            }
        }
        .sheet(item: $editing) { edited in
            let selection = edited.draft.selection.displayText.trimmingCharacters(in: .whitespacesAndNewlines)
            WordingEditor(selection: selection, initialWording: edited.draft.wording) { wording in
                guard await settings.saveWording(selection: selection, wording: wording) else { return false }
                communication.useWording(wording, for: edited.draft)
                return true
            }
        }
    }
}

/// Everything Wingmate has remembered, newest first. Each can be edited or forgotten.
struct PersonalWordingsView: View {
    @ObservedObject var settings: AppSettingsModel

    var body: some View {
        List {
            if settings.personalWordings.isEmpty {
                Text("wording.empty").foregroundStyle(.secondary)
            }
            ForEach(settings.personalWordings, id: \.selection) { entry in
                NavigationLink {
                    WordingForm(
                        selection: entry.selection,
                        initialWording: entry.wording,
                        onSave: { await settings.saveWording(selection: entry.selection, wording: $0) },
                        onForget: { await settings.forgetWording(selection: entry.selection) }
                    )
                } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(verbatim: entry.wording)
                        Text("wording.selection \(entry.selection)")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
        .navigationTitle(Text("wording.title"))
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct WordingEditor: View {
    let selection: String
    let initialWording: String
    let onSave: (String) async -> Bool
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            WordingForm(selection: selection, initialWording: initialWording, onSave: onSave)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("common.cancel") { dismiss() }
                    }
                }
        }
    }
}

/// Closes once a change is saved. After a failure it stays open and keeps the text.
private struct WordingForm: View {
    let selection: String
    let onSave: (String) async -> Bool
    let onForget: (() async -> Bool)?
    @State private var wording: String
    @State private var isSaving = false
    @State private var failed = false
    @Environment(\.dismiss) private var dismiss

    init(
        selection: String,
        initialWording: String,
        onSave: @escaping (String) async -> Bool,
        onForget: (() async -> Bool)? = nil
    ) {
        self.selection = selection
        self.onSave = onSave
        self.onForget = onForget
        _wording = State(initialValue: initialWording)
    }

    var body: some View {
        Form {
            Section {
                TextField("wording.label", text: $wording, axis: .vertical)
            } header: {
                Text("wording.selection \(selection)").textCase(nil)
            } footer: {
                Text("wording.help")
            }
            if failed {
                Label("wording.save_failed", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(.red)
            }
            Section {
                Button("common.save") { submit { await onSave(wording) } }
                    .disabled(wording.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                if let onForget {
                    Button("wording.forget", role: .destructive) { submit(onForget) }
                }
            }
            .disabled(isSaving)
        }
        .navigationTitle(Text("wording.title"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func submit(_ change: @escaping () async -> Bool) {
        isSaving = true
        Task {
            let saved = await change()
            isSaving = false
            failed = !saved
            if saved { dismiss() }
        }
    }
}
