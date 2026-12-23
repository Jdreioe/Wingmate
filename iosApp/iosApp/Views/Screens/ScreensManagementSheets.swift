import SwiftUI
import Shared
import PhotosUI
import UniformTypeIdentifiers

extension SymbolBoardWorkspaceView {
    @ViewBuilder
    func boardManagementSheet(_ sheet: BoardManagementSheet) -> some View {
        NavigationStack {
            Form {
                switch sheet {
                case .renameSet, .renameBoard:
                    Section {
                        TextField("boardset.name_placeholder", text: $managementName)
                            .textInputAutocapitalization(.words)
                    }
                case .resizeBoard:
                    Section {
                        Stepper(value: $managementRows, in: 1...12) {
                            Text(String(format: NSLocalizedString("boardset.rows", comment: ""), managementRows))
                        }
                        Stepper(value: $managementColumns, in: 1...12) {
                            Text(String(format: NSLocalizedString("boardset.columns", comment: ""), managementColumns))
                        }
                    } header: {
                        Text("boardset.grid")
                    } footer: {
                        Text("boardset.resize_warning")
                    }
                case .backgroundColor:
                    Section {
                        Toggle("boardset.background_custom", isOn: $useCustomManagementBackground)
                        if useCustomManagementBackground {
                            ColorPicker(
                                "boardset.background_color",
                                selection: $managementBackgroundColor,
                                supportsOpacity: false
                            )
                        }
                    } footer: {
                        Text("boardset.background_footer")
                    }
                }
            }
            .navigationTitle(Text(managementTitle(sheet)))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("common.cancel") { managementSheet = nil }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("common.save") {
                        Task {
                            switch sheet {
                            case .renameSet:
                                await model.screens.renameSelectedBoardSet(managementName)
                            case .renameBoard:
                                await model.screens.renameSelectedBoard(managementName)
                            case .resizeBoard:
                                await model.screens.resizeSelectedBoard(rows: managementRows, columns: managementColumns)
                            case .backgroundColor:
                                await model.screens.setSelectedBoardBackgroundColor(
                                    useCustomManagementBackground ? hexFromColor(managementBackgroundColor) : nil
                                )
                            }
                            managementSheet = nil
                        }
                    }
                    .disabled((sheet == .renameSet || sheet == .renameBoard) && managementName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .presentationDetents([.medium])
    }

    func managementTitle(_ sheet: BoardManagementSheet) -> LocalizedStringKey {
        switch sheet {
        case .renameSet: "boardset.rename_set"
        case .renameBoard: "boardset.rename_board"
        case .resizeBoard: "boardset.resize_board"
        case .backgroundColor: "boardset.background_color"
        }
    }

    /// Fills the speech text, and its name unless one was typed, so the preview shows before
    /// the Screen is created. A failure keeps what was typed.
    func loadSpeechDocument(_ load: @escaping @MainActor () async -> SpeechDocumentOutcome) {
        guard speechDocumentStatus != .loading else { return }
        speechDocumentStatus = .loading
        speechDocumentTask = Task { @MainActor in
            switch await load() {
            case .imported(let title, let text):
                if speechName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, let title {
                    speechName = title
                }
                speechText = text
                speechShowLinkInput = false
                speechShowTextEditor = false
                speechDocumentStatus = .idle
            case .failed(let failure):
                speechDocumentStatus = .failed(failure)
            case .cancelled:
                speechDocumentStatus = .idle
            }
        }
    }

    var createBoardsetSheet: some View {
        let speechPages = createBoardsetKind == .speech
            ? model.screens.previewSpeech(name: speechName, text: speechText, paragraphsPerPage: speechParagraphsPerPage)
            : []
        let speechCannotCreate = speechName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            || speechPages.isEmpty
            || speechDocumentStatus == .loading
        let detailTitleKey: LocalizedStringKey = {
            switch createBoardsetKind {
            case .speech: return speechEdit == nil ? "new_screen.speech.title" : "speech_edit.title"
            case .starter: return "boardset.create_starter"
            case .blank: return "boardset.create_blank"
            case .qwerty, .alphabetical: return "boardset.create_keyboard"
            }
        }()
        return NavigationStack {
            Group {
                if !createBoardsetInDetail {
                    newScreenGalleryView
                } else {
                    newScreenDetailForm(speechPages: speechPages)
                }
            }
            .disabled(model.screens.isCreatingBoardSet)
            .navigationTitle(Text(createBoardsetInDetail ? detailTitleKey : LocalizedStringKey("boardset.create")))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    if speechEdit != nil {
                        Button("common.cancel") {
                            if speechHasUnsavedEdits {
                                showSpeechDiscard = true
                            } else {
                                showCreateBoardsetSheet = false
                            }
                        }
                        .disabled(model.screens.isCreatingBoardSet)
                    } else if createBoardsetInDetail {
                        Button("common.back") {
                            speechDocumentTask?.cancel()
                            createBoardsetInDetail = false
                        }
                        .disabled(model.screens.isCreatingBoardSet)
                    } else {
                        Button("common.cancel") {
                            speechDocumentTask?.cancel()
                            showCreateBoardsetSheet = false
                        }
                        .disabled(model.screens.isCreatingBoardSet)
                    }
                }
                if createBoardsetInDetail {
                    ToolbarItem(placement: .confirmationAction) {
                        if model.screens.isCreatingBoardSet {
                            ProgressView()
                        } else if speechEdit != nil {
                            Button("common.save") { saveSpeechEdit(allowLostButtons: false) }
                                .disabled(speechCannotCreate)
                        } else if createBoardsetKind == .speech {
                            Button("speech_import.create") {
                                speechImportFailed = false
                                Task {
                                    if let id = await model.screens.importSpeech(
                                        name: speechName, text: speechText, paragraphsPerPage: speechParagraphsPerPage
                                    ) {
                                        showCreateBoardsetSheet = false
                                        createBoardsetInDetail = false
                                        speechName = ""
                                        speechText = ""
                                        speechLink = ""
                                        createBoardsetKind = .blank
                                        route = .workspace(boardSetId: id, mode: .run)
                                    } else {
                                        speechImportFailed = true
                                    }
                                }
                            }
                            .disabled(speechCannotCreate)
                        } else {
                            Button(LocalizedStringKey(createBoardsetKind == .starter ? "boardset.starter.download" : "common.save")) {
                                showCreateBoardsetSheet = false
                                createBoardsetInDetail = false
                                Task {
                                    if createBoardsetKind == .starter {
                                        await model.screens.installStarterScreen(cells: createStarterSize, languageCode: createStarterLanguage)
                                    } else if createBoardsetKind == .blank {
                                        await model.screens.createBoardSet(name: createBoardsetName, rows: createBoardsetRows, columns: createBoardsetColumns)
                                    } else {
                                        await model.screens.createKeyboardBoardSet(name: createBoardsetName, preset: createBoardsetKind.rawValue)
                                    }
                                    createBoardsetName = ""
                                    createBoardsetRows = 4
                                    createBoardsetColumns = 4
                                    createBoardsetKind = .blank
                                }
                            }
                        }
                    }
                }
            }
            .alert(
                LocalizedStringKey(speechEdit == nil ? "speech_import.error" : "speech_edit.error"),
                isPresented: $speechImportFailed
            ) {
                Button("common.ok", role: .cancel) { }
            }
            .alert("speech_edit.discard_title", isPresented: $showSpeechDiscard) {
                Button("speech_edit.discard", role: .destructive) { showCreateBoardsetSheet = false }
                Button("speech_edit.keep_editing", role: .cancel) { }
            } message: {
                Text("speech_edit.discard_message")
            }
            .alert(
                "speech_edit.lose_title",
                isPresented: Binding(
                    get: { speechLostButtons != nil },
                    set: { if !$0 { speechLostButtons = nil } }
                ),
                presenting: speechLostButtons
            ) { _ in
                Button("speech_edit.save_anyway", role: .destructive) { saveSpeechEdit(allowLostButtons: true) }
                Button("speech_edit.keep_editing", role: .cancel) { }
            } message: { count in
                Text(String(format: NSLocalizedString("speech_edit.lose_message", comment: ""), count))
            }
            .fileImporter(
                isPresented: $isPickingSpeechDocument,
                allowedContentTypes: [.wordDocument],
                allowsMultipleSelection: false
            ) { result in
                switch result {
                case .success(let urls):
                    guard let url = urls.first else { return }
                    loadSpeechDocument { await model.screens.speechDocument(fromFile: url) }
                case .failure:
                    speechDocumentStatus = .failed(.unreadable)
                }
            }
            .interactiveDismissDisabled(model.screens.isCreatingBoardSet || speechHasUnsavedEdits)
            .onDisappear {
                speechDocumentTask?.cancel()
                speechDocumentStatus = .idle
                createBoardsetInDetail = false
                endSpeechEdit()
            }
        }
    }

    private var newScreenGalleryView: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("new_screen.section.speech")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)

                VStack(alignment: .leading, spacing: 14) {
                    HStack(spacing: 12) {
                        Image(systemName: "mic.fill")
                            .font(.title3)
                            .foregroundStyle(Color.accentColor)
                            .frame(width: 44, height: 44)
                            .background(Color.accentColor.opacity(0.15))
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                        VStack(alignment: .leading, spacing: 2) {
                            Text("new_screen.speech.title")
                                .font(.headline)
                            Text("new_screen.speech.subtitle")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    HStack(spacing: 8) {
                        Button {
                            createBoardsetKind = .speech
                            speechShowLinkInput = false
                            speechShowTextEditor = false
                            createBoardsetInDetail = true
                            isPickingSpeechDocument = true
                        } label: {
                            Label("new_screen.speech.action.word", systemImage: "doc.text")
                                .font(.subheadline.weight(.semibold))
                                .lineLimit(1)
                                .frame(maxWidth: .infinity, minHeight: 44)
                        }
                        .buttonStyle(.bordered)
                        Button {
                            createBoardsetKind = .speech
                            speechShowLinkInput = true
                            speechShowTextEditor = false
                            createBoardsetInDetail = true
                        } label: {
                            Label("new_screen.speech.action.link", systemImage: "link")
                                .font(.subheadline.weight(.semibold))
                                .lineLimit(1)
                                .frame(maxWidth: .infinity, minHeight: 44)
                        }
                        .buttonStyle(.bordered)
                        Button {
                            createBoardsetKind = .speech
                            speechShowLinkInput = false
                            speechShowTextEditor = true
                            createBoardsetInDetail = true
                        } label: {
                            Label("new_screen.speech.action.paste", systemImage: "doc.on.clipboard")
                                .font(.subheadline.weight(.semibold))
                                .lineLimit(1)
                                .frame(maxWidth: .infinity, minHeight: 44)
                        }
                        .buttonStyle(.bordered)
                    }
                }
                .padding(16)
                .background(Color.accentColor.opacity(0.08))
                .overlay(
                    RoundedRectangle(cornerRadius: 18)
                        .stroke(Color.accentColor.opacity(0.28), lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 18))

                Text("new_screen.section.templates")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .padding(.top, 4)

                LazyVGrid(
                    columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)],
                    spacing: 12
                ) {
                    newScreenTemplateCard(
                        title: "boardset.create_starter",
                        subtitle: "new_screen.starter.subtitle",
                        rows: 2,
                        columns: 3,
                        tinted: true
                    ) {
                        createBoardsetKind = .starter
                        createBoardsetInDetail = true
                    }
                    newScreenTemplateCard(
                        title: "boardset.create_blank",
                        subtitle: "new_screen.blank.subtitle",
                        rows: 2,
                        columns: 2,
                        tinted: false
                    ) {
                        createBoardsetKind = .blank
                        createBoardsetInDetail = true
                    }
                    newScreenTemplateCard(
                        title: "boardset.create_keyboard",
                        subtitle: "new_screen.keyboard.subtitle",
                        rows: 2,
                        columns: 4,
                        tinted: false
                    ) {
                        createBoardsetKind = .qwerty
                        createBoardsetInDetail = true
                    }
                }
            }
            .padding(16)
            .frame(maxWidth: 640)
            .frame(maxWidth: .infinity)
        }
        .background(Color(.systemGroupedBackground))
    }

    private func newScreenTemplateCard(
        title: LocalizedStringKey,
        subtitle: LocalizedStringKey,
        rows: Int,
        columns: Int,
        tinted: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 10) {
                VStack(spacing: 4) {
                    ForEach(0..<rows, id: \.self) { row in
                        HStack(spacing: 4) {
                            ForEach(0..<columns, id: \.self) { col in
                                let tintColors: [Color] = [.blue, .green, .orange, .purple]
                                let fill: Color = tinted
                                    ? tintColors[(row * columns + col) % tintColors.count].opacity(0.25)
                                    : Color(.secondarySystemGroupedBackground)
                                RoundedRectangle(cornerRadius: 5)
                                    .fill(fill)
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 5)
                                            .stroke(Color(.separator).opacity(0.5), lineWidth: 0.5)
                                    )
                            }
                        }
                    }
                }
                .padding(6)
                .frame(height: 68)
                .background(Color(.tertiarySystemGroupedBackground))
                .clipShape(RoundedRectangle(cornerRadius: 10))

                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(.secondarySystemGroupedBackground))
            .clipShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(.plain)
    }

    private func newScreenDetailForm(speechPages: [SpeechImportPage]) -> some View {
        let showSpeechText = speechShowTextEditor || speechPages.isEmpty
        return Form {
            if createBoardsetKind == .speech {
                SpeechDocumentSection(
                    link: $speechLink,
                    showLinkInput: $speechShowLinkInput,
                    status: speechDocumentStatus,
                    onOpenDocument: { isPickingSpeechDocument = true },
                    onSubmitLink: {
                        let link = speechLink
                        loadSpeechDocument { await model.screens.speechDocument(fromLink: link) }
                    }
                )
                Section {
                    TextField(NSLocalizedString("speech_import.name", comment: ""), text: $speechName)
                    if showSpeechText {
                        TextEditor(text: $speechText)
                            .frame(minHeight: 140)
                            .accessibilityLabel(Text("speech_import.text"))
                    }
                    Stepper(value: $speechParagraphsPerPage, in: 1...8) {
                        Text(String(format: NSLocalizedString("speech_import.count", comment: ""), speechParagraphsPerPage))
                    }
                    if !speechPages.isEmpty {
                        Button(LocalizedStringKey(showSpeechText ? "new_screen.speech.hide_text" : "new_screen.speech.edit_text")) {
                            speechShowTextEditor.toggle()
                        }
                    }
                } footer: {
                    if showSpeechText {
                        Text("speech_import.help")
                    }
                }
                // A document fills these fields, so typing waits until it has.
                .disabled(speechDocumentStatus == .loading)
                if !speechPages.isEmpty {
                    Section {
                        ForEach(Array(speechPages.enumerated()), id: \.offset) { index, page in
                            VStack(alignment: .leading, spacing: 8) {
                                Text("\(index + 1). \(page.name)").font(.headline)
                                ForEach(Array(page.paragraphs.enumerated()), id: \.offset) { _, paragraph in
                                    Text(paragraph)
                                        .lineLimit(3)
                                }
                            }
                        }
                    } header: {
                        Text(String(format: NSLocalizedString("speech_import.preview", comment: ""), speechPages.count))
                    }
                }
            } else {
                if createBoardsetKind != .starter {
                    Section("boardset.name") {
                        TextField(NSLocalizedString("boardset.name_placeholder", comment: ""), text: $createBoardsetName)
                    }
                }
                if createBoardsetKind == .qwerty || createBoardsetKind == .alphabetical {
                    Section("boardset.keyboard_layout") {
                        Picker("boardset.keyboard_layout", selection: $createBoardsetKind) {
                            Text("boardset.create_keyboard_qwerty").tag(BoardSetCreationKind.qwerty)
                            Text("boardset.create_keyboard_alphabetical").tag(BoardSetCreationKind.alphabetical)
                        }
                        .pickerStyle(.segmented)
                    }
                }
                if createBoardsetKind == .starter {
                    Section {
                        Picker("boardset.starter.size", selection: $createStarterSize) {
                            ForEach([4, 6, 8], id: \.self) { cells in
                                Text("\(cells)×\(cells)").tag(cells)
                            }
                        }
                        .pickerStyle(.segmented)
                        Picker("boardset.starter.language", selection: $createStarterLanguage) {
                            // Language names stay in their own language, as in language pickers.
                            ForEach(["da", "en", "de"], id: \.self) { code in
                                Text((Locale(identifier: code).localizedString(forLanguageCode: code) ?? code).capitalized).tag(code)
                            }
                        }
                    } header: {
                        Text("boardset.starter.size")
                    } footer: {
                        Text(LocalizedStringKey(createStarterSize == 4 ? "boardset.starter.note_small" : "boardset.starter.note_large"))
                    }
                    Section {
                        StarterScreenPreviewSection(cells: createStarterSize, languageCode: createStarterLanguage) { cells, code in
                            await model.screens.loadStarterPreview(cells: cells, languageCode: code)
                        }
                    }
                }
                if createBoardsetKind == .blank {
                    Section("boardset.grid") {
                        Stepper(value: $createBoardsetRows, in: 1...12) {
                            Text(String(format: NSLocalizedString("boardset.rows", comment: ""), createBoardsetRows))
                        }
                        Stepper(value: $createBoardsetColumns, in: 1...12) {
                            Text(String(format: NSLocalizedString("boardset.columns", comment: ""), createBoardsetColumns))
                        }
                    }
                }
            }
        }
    }

    var addBoardSheet: some View {
        NavigationStack {
            Form {
                Section("boardset.board_name") {
                    TextField(NSLocalizedString("boardset.board_name_placeholder", comment: ""), text: $addBoardName)
                }
                Section("boardset.grid") {
                    Stepper(value: $addBoardRows, in: 1...12) {
                        Text(String(format: NSLocalizedString("boardset.rows", comment: ""), addBoardRows))
                    }
                    Stepper(value: $addBoardColumns, in: 1...12) {
                        Text(String(format: NSLocalizedString("boardset.columns", comment: ""), addBoardColumns))
                    }
                }
                if model.screens.selectedBoardKeyboardLayout != nil {
                    Section("boardset.keyboard_layout") {
                        Picker("boardset.keyboard_layout", selection: $addBoardKeyboardLayout) {
                            Text("boardset.create_keyboard_qwerty").tag("qwerty")
                            Text("boardset.create_keyboard_alphabetical").tag("alphabetical")
                            Text("boardset.keyboard_symbols").tag("symbols")
                        }
                    }
                }
            }
            .navigationTitle(Text("boardset.add_board"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("common.cancel") {
                        showAddBoardSheet = false
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("common.save") {
                        Task {
                            if model.screens.selectedBoardKeyboardLayout != nil {
                                await model.screens.addKeyboardBoardToSelectedSet(
                                    name: addBoardName,
                                    rows: addBoardRows,
                                    columns: addBoardColumns,
                                    layout: addBoardKeyboardLayout
                                )
                            } else {
                                await model.screens.addBoardToSelectedSet(name: addBoardName, rows: addBoardRows, columns: addBoardColumns)
                            }
                            addBoardName = ""
                            addBoardRows = 4
                            addBoardColumns = 4
                            showAddBoardSheet = false
                        }
                    }
                    .disabled(!model.screens.canEditSelectedBoardSet)
                }
            }
        }
    }

    var editCellSheet: some View {
        NavigationStack {
            Form {
                Section("boardset.cell.label") {
                    TextField(NSLocalizedString("boardset.cell.label", comment: ""), text: $editingLabel)
                }

                Section("boardset.cell.vocalization") {
                    TextField(NSLocalizedString("boardset.cell.vocalization", comment: ""), text: $editingVocalization)
                }

                Section {
                    Toggle("boardset.cell.hidden", isOn: $editingHidden)
                } footer: {
                    Text("boardset.cell.hidden_footer")
                }

                if model.speech.ttsEngine.contains("AZURE") {
                    Section {
                        Toggle("boardset.cell.math", isOn: $editingMathMode)
                    } footer: {
                        Text("boardset.cell.math_footer")
                    }
                }

                if model.screens.canEditSelectedBoardSet, editingCellHasButton {
                    Section {
                        HStack(spacing: 12) {
                            fieldNudgeButton("boardset.cell.move.up", systemImage: "arrow.up") {
                                Task { await moveField(from: BoardCellAnchor(row: editingRow, column: editingCol), directionRow: -1, directionColumn: 0, fromEditor: true) }
                            }
                            fieldNudgeButton("boardset.cell.move.down", systemImage: "arrow.down") {
                                Task { await moveField(from: BoardCellAnchor(row: editingRow, column: editingCol), directionRow: 1, directionColumn: 0, fromEditor: true) }
                            }
                            fieldNudgeButton("boardset.cell.move.left", systemImage: "arrow.left") {
                                Task { await moveField(from: BoardCellAnchor(row: editingRow, column: editingCol), directionRow: 0, directionColumn: -1, fromEditor: true) }
                            }
                            fieldNudgeButton("boardset.cell.move.right", systemImage: "arrow.right") {
                                Task { await moveField(from: BoardCellAnchor(row: editingRow, column: editingCol), directionRow: 0, directionColumn: 1, fromEditor: true) }
                            }
                        }
                        .frame(maxWidth: .infinity)
                    } header: {
                        Text("boardset.cell.move")
                    } footer: {
                        Text("boardset.cell.move.footer")
                    }

                    Section {
                        spanAdjustRow(
                            title: "boardset.cell.size.width",
                            value: currentEditingSpan.columns,
                            decreaseKey: "boardset.cell.size.narrower",
                            increaseKey: "boardset.cell.size.wider",
                            canDecrease: spanIsAllowed(rows: currentEditingSpan.rows, columns: currentEditingSpan.columns - 1),
                            canIncrease: spanIsAllowed(rows: currentEditingSpan.rows, columns: currentEditingSpan.columns + 1),
                            decrease: { Task { await resizeField(BoardCellAnchor(row: editingRow, column: editingCol), deltaRows: 0, deltaColumns: -1, fromEditor: true) } },
                            increase: { Task { await resizeField(BoardCellAnchor(row: editingRow, column: editingCol), deltaRows: 0, deltaColumns: 1, fromEditor: true) } }
                        )
                        spanAdjustRow(
                            title: "boardset.cell.size.height",
                            value: currentEditingSpan.rows,
                            decreaseKey: "boardset.cell.size.shorter",
                            increaseKey: "boardset.cell.size.taller",
                            canDecrease: spanIsAllowed(rows: currentEditingSpan.rows - 1, columns: currentEditingSpan.columns),
                            canIncrease: spanIsAllowed(rows: currentEditingSpan.rows + 1, columns: currentEditingSpan.columns),
                            decrease: { Task { await resizeField(BoardCellAnchor(row: editingRow, column: editingCol), deltaRows: -1, deltaColumns: 0, fromEditor: true) } },
                            increase: { Task { await resizeField(BoardCellAnchor(row: editingRow, column: editingCol), deltaRows: 1, deltaColumns: 0, fromEditor: true) } }
                        )
                    } header: {
                        Text("boardset.cell.merge")
                    } footer: {
                        Text("boardset.cell.merge_footer")
                    }
                }

                if model.screens.selectedBoardKeyboardLayout != nil {
                    Section("boardset.cell.keyboard_action") {
                        TextField("boardset.cell.insert_text", text: $editingInsertedText)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled(true)
                            .onChange(of: editingInsertedText) { _, text in
                                editingInsertedTextFollowsLabel = false
                                if !text.isEmpty { editingActions = [] }
                            }
                    }
                }

                Section {
                        ForEach(BoardKeyAction.allCases.filter { $0 != .none }) { action in
                            Toggle(
                                action.localizationKey,
                                isOn: Binding(
                                    get: { editingActions.contains(action.rawValue) },
                                    set: { enabled in
                                        if enabled {
                                            editingInsertedText = ""
                                            editingInsertedTextFollowsLabel = false
                                            if !editingActions.contains(action.rawValue) {
                                                editingActions.append(action.rawValue)
                                            }
                                        } else {
                                            editingActions.removeAll { $0 == action.rawValue }
                                        }
                                    }
                                )
                            )
                        }
                        if editingActions.count > 1 {
                            ForEach(Array(editingActions.enumerated()), id: \.offset) { index, rawAction in
                                HStack {
                                    Text(boardKeyActionLabel(rawAction))
                                    Spacer()
                                    Button {
                                        moveEditingAction(at: index, by: -1)
                                    } label: {
                                        Image(systemName: "arrow.up")
                                    }
                                    .disabled(index == 0)
                                    .accessibilityLabel(Text("boardset.cell.action.move_up"))
                                    Button {
                                        moveEditingAction(at: index, by: 1)
                                    } label: {
                                        Image(systemName: "arrow.down")
                                    }
                                    .disabled(index == editingActions.count - 1)
                                    .accessibilityLabel(Text("boardset.cell.action.move_down"))
                                }
                            }
                        }
                } header: {
                    Text("boardset.cell.special_actions")
                } footer: {
                    Text("boardset.cell.special_actions_footer")
                }

                Section {
                    ForEach(AlternateButtonTriggerOption.allCases) { triggerOption in
                        let current = editingAlternateActions.first(where: { $0.trigger == triggerOption.rawValue })
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(triggerOption.localizationKey)
                                    .font(.body)
                                Text(current.map(alternateActionSummary) ?? NSLocalizedString("boardset.cell.alternate.not_set", comment: ""))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                            }
                            Spacer()
                            Button(LocalizedStringKey(current == nil ? "boardset.cell.alternate.add" : "boardset.cell.alternate.edit")) {
                                editingAlternateTrigger = triggerOption
                            }
                            .buttonStyle(.borderless)
                            if current != nil {
                                Button("boardset.cell.alternate.remove", role: .destructive) {
                                    editingAlternateActions.removeAll { $0.trigger == triggerOption.rawValue }
                                }
                                .buttonStyle(.borderless)
                            }
                        }
                    }
                } header: {
                    Text("boardset.cell.alternate_actions")
                } footer: {
                    Text("boardset.cell.alternate_actions_footer")
                }

                Section("phrase.symbol.section") {
                    Picker("phrase.symbol.source", selection: $editingSymbolSource) {
                        Text("phrase.symbol.source.opensymbols").tag(CellSymbolSource.openSymbols)
                        Text("phrase.symbol.source.user_photos").tag(CellSymbolSource.userPhotos)
                    }
                    .pickerStyle(.segmented)

                    if editingSymbolSource == .openSymbols {
                        Picker("phrase.symbol.package", selection: $editingSymbolPackage) {
                            ForEach(CellSymbolPackageFilter.allCases) { option in
                                Text(option.localizedTitle).tag(option)
                            }
                        }
                        .pickerStyle(.segmented)

                        HStack(spacing: 8) {
                            TextField(NSLocalizedString("phrase.symbol.search.placeholder", comment: ""), text: $editingSymbolQuery)
                                .textFieldStyle(.roundedBorder)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled(true)
                                .onSubmit {
                                    Task { await searchCellOpenSymbols() }
                                }

                            Button {
                                Task { await searchCellOpenSymbols() }
                            } label: {
                                if isSearchingCellSymbols {
                                    ProgressView()
                                } else {
                                    Text("common.search")
                                }
                            }
                            .disabled(isSearchingCellSymbols || editingSymbolQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        }

                        if !editingSymbolResults.isEmpty {
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 10) {
                                    ForEach(editingSymbolResults.prefix(30), id: \.id) { symbol in
                                        Button {
                                            editingSelectedSymbolUrl = symbol.image_url
                                            shouldClearEditingSymbol = false
                                        } label: {
                                            VStack(spacing: 4) {
                                                if let imageUrl = symbol.image_url, let url = URL(string: imageUrl) {
                                                    AsyncImage(url: url) { phase in
                                                        if case .success(let image) = phase {
                                                            image.resizable().scaledToFit()
                                                        } else if case .empty = phase {
                                                            ProgressView()
                                                        } else {
                                                            Image(systemName: "photo").foregroundStyle(.secondary)
                                                        }
                                                    }
                                                    .frame(width: 56, height: 56)
                                                }
                                                Text(symbol.name).font(.caption2).lineLimit(1)
                                                Text(CellSymbolPackageFilter.title(for: symbol.source))
                                                    .font(.caption2)
                                                    .foregroundStyle(.secondary)
                                            }
                                            .frame(width: 92, height: 116)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }
                    } else {
                        HStack(spacing: 8) {
                            PhotosPicker(selection: $editingSelectedPhotoItem, matching: .images, photoLibrary: .shared()) {
                                Label("phrase.symbol.pick_photo", systemImage: "photo.on.rectangle")
                            }
                            .buttonStyle(.bordered)

                            Button(action: { isImportingCellSymbolFile = true }) {
                                Label("phrase.symbol.import_file", systemImage: "folder")
                            }
                            .buttonStyle(.bordered)
                        }
                    }

                    if let selectedUrl = editingSelectedSymbolUrl,
                       let url = URL(string: selectedUrl) {
                        HStack(spacing: 12) {
                            AsyncImage(url: url) { phase in
                                switch phase {
                                case .success(let image):
                                    image
                                        .resizable()
                                        .scaledToFit()
                                case .failure(_):
                                    Image(systemName: "photo")
                                        .foregroundStyle(.secondary)
                                case .empty:
                                    ProgressView()
                                @unknown default:
                                    EmptyView()
                                }
                            }
                            .frame(width: 56, height: 56)
                            .background(Color(.secondarySystemBackground))
                            .cornerRadius(10)

                            Text("phrase.symbol.selected")
                                .font(.footnote)
                                .foregroundStyle(.secondary)

                            Spacer()

                            Button("common.clear") {
                                editingSelectedSymbolUrl = nil
                                shouldClearEditingSymbol = true
                            }
                            .font(.footnote)
                        }
                    }
                }

                Section {
                    Picker("boardset.cell.behavior", selection: $editingOpensPage) {
                        Text("boardset.cell.behavior.speak").tag(false)
                        Text("boardset.cell.behavior.open_page").tag(true)
                    }
                    .pickerStyle(.segmented)
                    .disabled(linkableBoardIds.isEmpty)
                    if editingOpensPage {
                        Picker("boardset.cell.linked_board", selection: $editingLinkedBoardId) {
                            Text("boardset.cell.choose_page").tag("")
                            ForEach(linkableBoardIds, id: \.self) { boardId in
                                Text(model.screens.boardDisplayName(id: boardId)).tag(boardId)
                            }
                        }
                    }
                } header: {
                    Text("boardset.cell.behavior")
                }

                Section("boardset.cell.shape") {
                    Picker("boardset.cell.shape", selection: $editingShape) {
                        Text("boardset.cell.shape.rounded").tag("rounded")
                        Text("boardset.cell.shape.square").tag("square")
                        Text("boardset.cell.shape.pill").tag("pill")
                        Text("boardset.cell.shape.speech").tag("speech")
                        Text("boardset.cell.shape.thought").tag("thought")
                    }
                }

                Section("boardset.cell.language") {
                    Picker("boardset.cell.language", selection: $editingLanguage) {
                        Text("boardset.cell.language.default").tag("")
                        ForEach(cellLanguageChoices, id: \.tag) { choice in
                            Text(choice.title).tag(choice.tag)
                        }
                    }
                }

                Section {
                    if isRecordingCell {
                        Button("common.stop", role: .destructive) {
                            Task { await stopCellRecording() }
                        }
                    } else {
                        Button(LocalizedStringKey(editingRecordingPath == nil ? "phrase.record" : "phrase.record.replace")) {
                            AVAudioApplication.requestRecordPermission { granted in
                                Task { @MainActor in
                                    guard granted else { cellMicDenied = true; return }
                                    cellMicDenied = false
                                    _ = try? await cellRecorder.startRecording()
                                    isRecordingCell = true
                                }
                            }
                        }
                    }
                    if let path = editingRecordingPath {
                        Button("phrase.play_recording") { cellRecorder.play(url: StoredMedia.url(for: path)) }
                        Button("common.clear", role: .destructive) {
                            editingRecordingPath = nil
                            editingClearsRecording = true
                        }
                    }
                    if cellMicDenied {
                        Text("phrase.mic_permission_denied")
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                } header: {
                    Text("phrase.recording")
                }

                Section("boardset.cell.colors") {
                    Toggle("boardset.cell.background_enabled", isOn: $useCustomBackgroundColor)
                    if useCustomBackgroundColor {
                        ColorPicker("boardset.cell.background_picker", selection: $editingBackgroundPickerColor, supportsOpacity: true)
                    }

                    Toggle("boardset.cell.border_enabled", isOn: $useCustomBorderColor)
                    if useCustomBorderColor {
                        ColorPicker("boardset.cell.border_picker", selection: $editingBorderPickerColor, supportsOpacity: true)
                    }
                }

                Section("boardset.cell.word_type") {
                    Picker("boardset.cell.word_type", selection: $editingWordType) {
                        Text("boardset.cell.word_type.automatic").tag("")
                        Text("boardset.cell.word_type.pronoun").tag("pronoun")
                        Text("boardset.cell.word_type.verb").tag("verb")
                        Text("boardset.cell.word_type.descriptor").tag("descriptor")
                        Text("boardset.cell.word_type.noun").tag("noun")
                        Text("boardset.cell.word_type.question").tag("question")
                        Text("boardset.cell.word_type.social").tag("social")
                        Text("boardset.cell.word_type.other").tag("other")
                    }
                }
            }
            .navigationTitle(Text("boardset.cell.edit_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.visible, for: .navigationBar)
            .toolbarBackground(Color(.systemGroupedBackground), for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("common.cancel") {
                        if isRecordingCell { Task { await stopCellRecording() } }
                        showEditCellSheet = false
                    }
                }
                if editingCellHasButton {
                    ToolbarItem(placement: .bottomBar) {
                        Button("boardset.cell.clear", role: .destructive) {
                            Task {
                                await model.screens.clearSelectedBoardCell(row: editingRow, col: editingCol)
                                showEditCellSheet = false
                            }
                        }
                        .disabled(!model.screens.canEditSelectedBoardSet)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("common.save") {
                        Task {
                            let backgroundColorHex = useCustomBackgroundColor ? hexFromColor(editingBackgroundPickerColor) : nil
                            let borderColorHex = useCustomBorderColor ? hexFromColor(editingBorderPickerColor) : nil
                            let followedText = trimmed(editingVocalization) ?? trimmed(editingLabel) ?? ""
                            let insertedText = editingInsertedTextFollowsLabel ? followedText : editingInsertedText
                            let actions = editingActions + (insertedText.isEmpty ? [] : ["+\(insertedText)"])
                            await model.screens.upsertSelectedBoardCell(
                                row: editingRow,
                                col: editingCol,
                                label: editingLabel,
                                vocalization: editingVocalization,
                                backgroundColor: backgroundColorHex,
                                borderColor: borderColorHex,
                                linkedBoardId: editingOpensPage ? editingLinkedBoardId : "",
                                imageUrl: editingSelectedSymbolUrl,
                                clearImage: shouldClearEditingSymbol,
                                actions: actions,
                                wordType: editingWordType,
                                hidden: editingHidden,
                                shape: editingShape,
                                language: editingLanguage,
                                mathMode: editingMathMode,
                                recordingPath: editingClearsRecording ? nil : editingRecordingPath,
                                clearRecording: editingClearsRecording,
                                alternateActions: editingAlternateActions
                            )
                            if case .custom(let span) = editingSpan, editingCellHasButton {
                                await model.screens.resizeSelectedBoardField(
                                    row: editingRow,
                                    col: editingCol,
                                    rows: span.rows,
                                    columns: span.columns
                                )
                            }
                            showEditCellSheet = false
                        }
                    }
                    .disabled(!model.screens.canEditSelectedBoardSet || trimmed(editingLabel) == nil || (editingOpensPage && trimmed(editingLinkedBoardId) == nil))
                }
            }
            .sheet(item: $editingAlternateTrigger) { triggerOption in
                AlternateActionEditorSheet(
                    trigger: triggerOption,
                    initial: editingAlternateActions.first(where: { $0.trigger == triggerOption.rawValue }),
                    linkableBoards: linkableBoardIds.map { id in
                        (id: id, name: model.screens.boardDisplayName(id: id))
                    },
                    onSave: { updated in
                        editingAlternateActions.removeAll { $0.trigger == triggerOption.rawValue }
                        if let updated {
                            editingAlternateActions.append(updated)
                        }
                        editingAlternateTrigger = nil
                    },
                    onRemove: {
                        editingAlternateActions.removeAll { $0.trigger == triggerOption.rawValue }
                        editingAlternateTrigger = nil
                    },
                    onCancel: {
                        editingAlternateTrigger = nil
                    }
                )
            }
        }
    }

    var cellLanguageChoices: [(tag: String, title: String)] {
        var choices: [(tag: String, title: String)] = []
        let primary = model.speech.primaryLanguage.trimmingCharacters(in: .whitespacesAndNewlines)
        if !primary.isEmpty {
            choices.append((primary, String(format: NSLocalizedString("boardset.cell.language.primary", comment: ""), primary)))
        }
        let secondary = model.speech.secondaryLanguage.trimmingCharacters(in: .whitespacesAndNewlines)
        if !secondary.isEmpty, secondary != primary {
            choices.append((secondary, String(format: NSLocalizedString("boardset.cell.language.secondary", comment: ""), secondary)))
        }
        let current = editingLanguage.trimmingCharacters(in: .whitespacesAndNewlines)
        if !current.isEmpty, !choices.contains(where: { $0.tag == current }) {
            choices.append((current, current))
        }
        return choices
    }

    func stopCellRecording() async {
        if let url = try? await cellRecorder.stopRecording() {
            editingRecordingPath = url.path
            editingClearsRecording = false
        }
        isRecordingCell = false
    }

    var linkableBoardIds: [String] {
        guard let set = model.screens.selectedBoardSet else { return [] }
        return set.boardIds.filter { $0 != model.screens.selectedBoardId }
    }
}

/// The chosen starter vocabulary's Home Page, downloaded and shown before anything is installed.
struct StarterScreenPreviewSection: View {
    var cells: Int
    var languageCode: String
    var load: (Int, String) async -> StarterScreenPreviewInfo?

    @State private var info: StarterScreenPreviewInfo?
    @State private var failed = false
    @State private var attempt = 0

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let info {
                ScreenLibraryPreview(preview: info.preview, isLoaded: true, isLocked: false)
                    .aspectRatio(1, contentMode: .fit)
                Text(String(format: NSLocalizedString("boardset.starter.preview_summary", comment: ""), info.pageCount, info.wordCount))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            } else if failed {
                Text("boardset.starter.preview_failed")
                    .foregroundStyle(.secondary)
                Button("common.retry") { attempt += 1 }
                    .frame(minHeight: 44)
            } else {
                ProgressView()
                    .frame(maxWidth: .infinity, minHeight: 160)
            }
        }
        .task(id: "\(cells)-\(languageCode)-\(attempt)") {
            info = nil
            failed = false
            let loaded = await load(cells, languageCode)
            guard !Task.isCancelled else { return }
            info = loaded
            failed = loaded == nil
        }
    }
}
