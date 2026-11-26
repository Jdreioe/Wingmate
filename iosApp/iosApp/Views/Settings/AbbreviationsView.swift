import SwiftUI
import Shared

struct AbbreviationsView: View {
    @ObservedObject var model: AbbreviationsModel
    @State private var shortcut = ""
    @State private var expansion = ""

    private var canAdd: Bool {
        let s = shortcut.trimmingCharacters(in: .whitespacesAndNewlines)
        let e = expansion.trimmingCharacters(in: .whitespacesAndNewlines)
        return !s.isEmpty && !e.isEmpty && s.rangeOfCharacter(from: .whitespacesAndNewlines) == nil
    }

    var body: some View {
        Form {
            if let error = model.errorMessage {
                Label(error, systemImage: "exclamationmark.triangle")
                    .foregroundStyle(.red)
            }
            Section {
                TextField("abbreviations.shortcut_placeholder", text: $shortcut)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled(true)
                TextField("abbreviations.expansion_placeholder", text: $expansion)
                Button("abbreviations.add") {
                    let s = shortcut.trimmingCharacters(in: .whitespacesAndNewlines)
                    let e = expansion.trimmingCharacters(in: .whitespacesAndNewlines)
                    Task {
                        guard await model.add(shortcut: s, expansion: e).value else { return }
                        shortcut = ""
                        expansion = ""
                    }
                }
                .disabled(!canAdd)
            } header: {
                Text("abbreviations.add")
            } footer: {
                Text("abbreviations.description")
            }

            Section("abbreviations.title") {
                if model.entries.isEmpty {
                    Text("abbreviations.empty")
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(model.entries, id: \.shortcut) { entry in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(entry.shortcut).font(.headline)
                                Text(entry.expansion)
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                        }
                        .swipeActions {
                            Button("common.delete", role: .destructive) {
                                model.delete(shortcut: entry.shortcut)
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle(Text("abbreviations.title"))
        .navigationBarTitleDisplayMode(.inline)
        .task { await model.load() }
    }
}
