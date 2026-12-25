import SwiftUI
import Shared
import PhotosUI
import UIKit
import AudioToolbox

extension SymbolBoardWorkspaceView {
    /// The shared Message, as shown in the Screens message bar: each Button with its
    /// label and symbol, wherever it came from. Token ids are part indices, so deleting
    /// a token removes the matching Message part.
    var boardSentenceTokens: [SentencePhraseToken] {
        model.communication.messageParts.enumerated().map { index, part in
            let text = part.displayText.trimmingCharacters(in: .whitespacesAndNewlines)
            let source = part.source as? Shared.MessagePartSourceScreenButton
            let looks = source.flatMap { model.communication.screenButtonLooks["\($0.pageId)|\($0.buttonId)"] }
            return SentencePhraseToken(
                id: "part-\(index)",
                phraseId: source?.buttonId ?? "",
                text: text,
                title: part.screenWord == nil ? (looks.map { $0.label.isEmpty ? text : $0.label } ?? text) : text,
                imageUrl: looks?.imageUrl
            )
        }
    }

    var boardSentenceText: String { model.communication.input }

    var boardPredictionTaskId: String {
        let predictors = model.screens.boardCells
            .filter { $0.actions.contains(where: { $0.lowercased().hasPrefix(":prediction") }) }
            .map(\.buttonId)
            .joined(separator: ",")
        return "\(model.screens.selectedBoardId ?? "")|\(predictors)|\(boardSentenceText)"
    }

    func activateBoardCell(_ cell: BoardCellInfo?, pageId: String, row: Int, col: Int, sourceCellId: String) {
        // Gate every activation route (Touch Exit, tap, hold, dwell, switch, accessibility)
        // on the rendered Page still owning the active loaded cells.
        guard let cell, model.screens.boardCellsReady(for: pageId) else { return }
        if cell.actions.isEmpty, trimmed(cell.linkedBoardId) != nil {
            if model.settings.selectionSoundEnabled { AudioServicesPlaySystemSound(1104) }
            AccessHaptics.perform(.confirm)
            model.screens.advanceWordFinderGuidanceIfMatching(boardId: pageId, buttonId: cell.buttonId)
            model.screens.pushBoardNavigationStack(pageId)
            Task { await model.screens.activateBoardCell(cell, onPageId: pageId, checkDebounce: false) }
            return
        }
        // #118 / #405: enforce per-Page, per-Button debounce and confirm/reject haptics for every non-link Button.
        guard model.settings.acceptActivation(targetId: model.screens.screenButtonDebounceKey(pageId: pageId, buttonId: cell.buttonId)) else { return }
        model.screens.advanceWordFinderGuidanceIfMatching(boardId: pageId, buttonId: cell.buttonId)
        if model.settings.selectionSoundEnabled { AudioServicesPlaySystemSound(1104) }
        if cell.actions.isEmpty {
            let behavior = model.screens.boardActivationBehavior
            let shouldAdd = behavior != "SpeakOnly"
            let shouldSpeak = model.screens.shouldSpeakSelectionImmediately
            let hasContent = (trimmed(cell.vocalization) ?? trimmed(cell.label)) != nil
            let hasSound = trimmed(cell.soundPath) != nil || trimmed(cell.soundDataUrl) != nil
            // A Button's own sound replaces its spoken text, so it is said once.
            if shouldSpeak { playCellSound(cell) }
            let previousCount = model.communication.messageParts.count
            if shouldAdd {
                appendCellToSentenceIfNeeded(cell, pageId: pageId, sourceCellId: sourceCellId)
            }
            var spokenCell = cell
            if model.communication.messageParts.count > previousCount,
               let part = model.communication.messageParts.last, part.screenWord != nil {
                spokenCell.vocalization = trimmed(part.spokenText)
            }
            Task {
                if shouldSpeak && !hasSound {
                    await model.screens.activateBoardCell(spokenCell, onPageId: pageId, checkDebounce: false)
                }
                await model.screens.activateBoardSelectionHighlight(buttonId: cell.buttonId)
                if hasContent || hasSound {
                    await model.screens.applyBoardReturnBehavior()
                }
            }
            return
        }

        var isContentActivation = false
        for rawAction in cell.actions {
            let action = rawAction.trimmingCharacters(in: .whitespacesAndNewlines)
            switch action.lowercased() {
            case ":space":
                isContentActivation = true
                appendCellToSentenceIfNeeded(cell, pageId: pageId, textOverride: " ", sourceCellId: sourceCellId)
            case ":backspace":
                backspaceBoardSentence()
            case ":clear":
                model.communication.clearMessage()
            case ":speak":
                if let boardSetId = model.screens.selectedBoardSetId {
                    model.communication.speakBoardMessage(boardSetId: boardSetId)
                }
            case ":home":
                Task { await model.screens.navigateBoardHome() }
            case ":pause":
                model.communication.pauseSpeech()
            case ":resume":
                model.communication.resumeSpeech()
            case ":stop":
                model.communication.stopSpeech()
            case ":hold-message":
                model.communication.toggleHoldThatThought()
            case ":secondary-language":
                model.screens.boardStatusMessage = NSLocalizedString("boardset.status.unsupported_action", comment: "")
            case ":native-keyboard":
                nativeKeyboardDraft = boardSentenceText
                showNativeKeyboardSheet = true
            case ":prediction", ":predictions":
                if let suggestion = model.screens.boardPrediction(for: cell.buttonId) {
                    isContentActivation = true
                    let insertion = predictionInsertion(sentence: boardSentenceText, suggestion: suggestion)
                    appendCellToSentenceIfNeeded(cell, pageId: pageId, textOverride: insertion, sourceCellId: sourceCellId, isPrediction: true)
                }
            case ":spell":
                isContentActivation = true
                if let text = trimmed(cell.vocalization) ?? trimmed(cell.label) {
                    appendCellToSentenceIfNeeded(cell, pageId: pageId, textOverride: text, sourceCellId: sourceCellId)
                }
            default:
                if action.hasPrefix("+") {
                    isContentActivation = true
                    appendCellToSentenceIfNeeded(cell, pageId: pageId, textOverride: String(action.dropFirst()), sourceCellId: sourceCellId)
                }
            }
        }
        if isContentActivation {
            playCellSound(cell)
            Task { await model.screens.activateBoardSelectionHighlight(buttonId: cell.buttonId) }
            Task { await model.screens.applyBoardReturnBehavior() }
        }
    }

    func activateBoardCellAlternate(
        _ cell: BoardCellInfo?,
        trigger: Shared.ButtonActionTrigger,
        pageId: String,
        row: Int,
        col: Int,
        sourceCellId: String
    ) {
        guard let cell, model.screens.boardCellsReady(for: pageId) else { return }
        guard let alternate = cell.alternateActions.first(where: { $0.trigger == trigger.wireValue }) else { return }

        if alternate.actions.isEmpty, let linkedBoardId = trimmed(alternate.linkedBoardId) {
            if model.settings.selectionSoundEnabled { AudioServicesPlaySystemSound(1104) }
            AccessHaptics.perform(.confirm)
            model.screens.pushBoardNavigationStack(pageId)
            Task { await model.screens.selectBoard(id: linkedBoardId) }
            return
        }

        // #118 / #115: enforce per-Page, per-Button debounce and haptics for alternate activations too.
        guard model.settings.acceptActivation(targetId: model.screens.screenButtonDebounceKey(pageId: pageId, buttonId: cell.buttonId)) else { return }
        if model.settings.selectionSoundEnabled { AudioServicesPlaySystemSound(1104) }

        if alternate.actions.isEmpty {
            let behavior = model.screens.boardActivationBehavior
            let shouldAdd = behavior != "SpeakOnly"
            let shouldSpeak = model.screens.shouldSpeakSelectionImmediately
            let spokenText = trimmed(alternate.vocalization) ?? trimmed(alternate.label)
            let displayText = trimmed(alternate.label) ?? spokenText
            guard let spokenText, let displayText else { return }
            if shouldAdd {
                appendAlternateTextToSentence(
                    displayText: displayText,
                    pageId: pageId,
                    languageTag: cell.language,
                    mathMode: cell.mathMode,
                    sourceCellId: sourceCellId
                )
            }
            Task {
                if shouldSpeak {
                    model.communication.speak(spokenText)
                }
                await model.screens.activateBoardSelectionHighlight(buttonId: cell.buttonId)
                await model.screens.applyBoardReturnBehavior()
            }
            return
        }

        var isContentActivation = false
        for rawAction in alternate.actions {
            let action = rawAction.trimmingCharacters(in: .whitespacesAndNewlines)
            switch action.lowercased() {
            case ":space":
                isContentActivation = true
                appendAlternateTextToSentence(
                    displayText: " ",
                    pageId: pageId,
                    languageTag: cell.language,
                    mathMode: cell.mathMode,
                    sourceCellId: sourceCellId
                )
            case ":backspace":
                backspaceBoardSentence()
            case ":clear":
                model.communication.clearMessage()
            case ":speak":
                if let boardSetId = model.screens.selectedBoardSetId {
                    model.communication.speakBoardMessage(boardSetId: boardSetId)
                }
            case ":home":
                Task { await model.screens.navigateBoardHome() }
            case ":pause":
                model.communication.pauseSpeech()
            case ":resume":
                model.communication.resumeSpeech()
            case ":stop":
                model.communication.stopSpeech()
            case ":hold-message":
                model.communication.toggleHoldThatThought()
            case ":secondary-language":
                model.screens.boardStatusMessage = NSLocalizedString("boardset.status.unsupported_action", comment: "")
            case ":native-keyboard":
                nativeKeyboardDraft = boardSentenceText
                showNativeKeyboardSheet = true
            case ":prediction", ":predictions":
                if let suggestion = model.screens.boardPrediction(for: cell.buttonId) {
                    isContentActivation = true
                    let insertion = predictionInsertion(sentence: boardSentenceText, suggestion: suggestion)
                    appendAlternateTextToSentence(
                        displayText: insertion,
                        pageId: pageId,
                        languageTag: cell.language,
                        mathMode: cell.mathMode,
                        sourceCellId: sourceCellId,
                        isPrediction: true
                    )
                }
            case ":spell":
                isContentActivation = true
                if let text = trimmed(alternate.vocalization) ?? trimmed(alternate.label) {
                    appendAlternateTextToSentence(
                        displayText: text,
                        pageId: pageId,
                        languageTag: cell.language,
                        mathMode: cell.mathMode,
                        sourceCellId: sourceCellId
                    )
                }
            default:
                if rawAction.hasPrefix("+") {
                    let payload = String(rawAction.dropFirst())
                    if !payload.isEmpty {
                        isContentActivation = true
                        appendAlternateTextToSentence(
                            displayText: payload,
                            pageId: pageId,
                            languageTag: cell.language,
                            mathMode: cell.mathMode,
                            sourceCellId: sourceCellId
                        )
                    }
                } else {
                    model.screens.boardStatusMessage = NSLocalizedString("boardset.status.unsupported_action", comment: "")
                }
            }
        }
        Task { await model.screens.activateBoardSelectionHighlight(buttonId: cell.buttonId) }
        if isContentActivation {
            Task { await model.screens.applyBoardReturnBehavior() }
        }
    }

    func appendAlternateTextToSentence(
        displayText: String,
        pageId: String,
        languageTag: String?,
        mathMode: Bool,
        sourceCellId: String,
        isPrediction: Bool = false
    ) {
        guard !displayText.isEmpty else { return }
        if !PowerSavingPolicy.shared.allowAnimations(powerSaving: isPowerSavingMode) {
            model.communication.appendScreenPart(
                text: displayText,
                buttonId: "",
                pageId: pageId,
                languageTag: languageTag,
                mathMode: mathMode,
                isPrediction: isPrediction
            )
            return
        }
        var placement = Transaction()
        placement.disablesAnimations = true
        var tokenId = ""
        withTransaction(placement) {
            // Empty buttonId keeps the Message bar chip showing the alternate text rather than
            // substituting the primary Button's label/symbol.
            model.communication.appendScreenPart(
                text: displayText,
                buttonId: "",
                pageId: pageId,
                languageTag: languageTag,
                mathMode: mathMode,
                isPrediction: isPrediction
            )
            tokenId = "part-\(model.communication.messageParts.count - 1)"
            activeSentenceAnimation = ActiveSentenceAnimation(sourceCellId: sourceCellId, tokenId: tokenId)
        }
        DispatchQueue.main.async {
            guard activeSentenceAnimation?.tokenId == tokenId else { return }
            withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                activeSentenceAnimation = nil
            }
        }
    }

    func alternateActionSummary(_ action: AlternateButtonActionInfo) -> String {
        if let customName = trimmed(action.label) {
            return customName
        }
        if !action.actions.isEmpty {
            return action.actions.map(AlternateSpecialActionOption.title(for:)).joined(separator: " → ")
        }
        if let linkedBoardId = trimmed(action.linkedBoardId) {
            return String(
                format: NSLocalizedString("board_cell_opens_board", comment: ""),
                model.screens.boardDisplayName(id: linkedBoardId)
            )
        }
        return trimmed(action.vocalization) ?? NSLocalizedString("boardset.cell.alternate.not_set", comment: "")
    }

    func alternateAccessibilityActionTitle(_ action: AlternateButtonActionInfo) -> String {
        let triggerTitle = AlternateButtonTriggerOption(rawValue: action.trigger)?.localizedTitle ?? action.trigger
        let summary = alternateActionSummary(action)
        return String(
            format: NSLocalizedString("boardset.cell.alternate.accessibility_action", comment: ""),
            triggerTitle,
            summary
        )
    }

    func appendCellToSentenceIfNeeded(_ cell: BoardCellInfo?, pageId: String, textOverride: String? = nil, sourceCellId: String? = nil, isPrediction: Bool = false) {
        guard let cell else { return }
        let text = textOverride ?? trimmed(cell.vocalization) ?? trimmed(cell.label)
        guard let text, !text.isEmpty else { return }

        if !PowerSavingPolicy.shared.allowAnimations(powerSaving: isPowerSavingMode) {
            let useGrammar = textOverride == nil && model.settings.smartGrammarEnabled && model.screens.boardMessageBarVisible
            model.communication.appendScreenPart(
                text: text, buttonId: cell.buttonId, pageId: pageId, languageTag: cell.language,
                mathMode: cell.mathMode, vocabularyPage: useGrammar ? model.screens.selectedBoard : nil,
                isPrediction: isPrediction
            )
            return
        }

        // The new token first renders on top of the tapped cell, then flies to its
        // place in the message bar on the very next frame.
        var placement = Transaction()
        placement.disablesAnimations = true
        var tokenId = ""
        withTransaction(placement) {
            let useGrammar = textOverride == nil && model.settings.smartGrammarEnabled && model.screens.boardMessageBarVisible
            model.communication.appendScreenPart(
                text: text, buttonId: cell.buttonId, pageId: pageId, languageTag: cell.language,
                mathMode: cell.mathMode, vocabularyPage: useGrammar ? model.screens.selectedBoard : nil,
                isPrediction: isPrediction
            )
            // Read after appending: in spelling mode a letter may join the last part.
            tokenId = "part-\(model.communication.messageParts.count - 1)"
            activeSentenceAnimation = ActiveSentenceAnimation(sourceCellId: sourceCellId ?? cell.id, tokenId: tokenId)
        }
        DispatchQueue.main.async {
            guard activeSentenceAnimation?.tokenId == tokenId else { return }
            withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                activeSentenceAnimation = nil
            }
        }
    }

    func playCellSound(_ cell: BoardCellInfo) {
        if let path = trimmed(cell.soundPath) {
            model.communication.playBoardButtonFile(path)
        } else if let sound = trimmed(cell.soundDataUrl) {
            model.communication.playBoardButtonSound(sound)
        }
    }

    func backspaceBoardSentence() {
        model.communication.removeLastMessagePart()
    }

    func predictionInsertion(sentence: String, suggestion: String) -> String {
        model.screens.nGramPredictionInsertion(sentence: sentence, suggestion: suggestion)
    }

    func boardCellDisplayLabel(_ cell: BoardCellInfo?) -> String {
        guard let cell else { return "" }
        if cell.actions.contains(where: { $0.lowercased() == ":prediction" || $0.lowercased() == ":predictions" }),
           let prediction = model.screens.boardPrediction(for: cell.buttonId) {
            return prediction
        }
        if let expanded = ScreenButtonText.expandedText(label: cell.label, vocalization: cell.vocalization) {
            return expanded
        }
        return trimmed(cell.label) ?? trimmed(cell.vocalization) ?? ""
    }

    /// Resolves the spoken auditory-fishing preview for a Button.
    /// Live prediction suggestions always win over stored labels/vocalizations; empty prediction slots stay silent.
    func boardCellPreviewText(_ cell: BoardCellInfo?) -> String? {
        guard let cell else { return nil }
        let isPrediction = cell.actions.contains {
            let lower = $0.lowercased()
            return lower == ":prediction" || lower == ":predictions"
        }
        if isPrediction {
            return trimmed(model.screens.boardPrediction(for: cell.buttonId))
        }
        return trimmed(cell.vocalization) ?? trimmed(boardCellDisplayLabel(cell))
    }

    func boardCellAccessibilityHint(_ cell: BoardCellInfo?) -> String {
        guard let action = cell?.actions.first else { return "" }
        switch action.lowercased() {
        case ":space": return NSLocalizedString("boardset.cell.action.space", comment: "")
        case ":backspace": return NSLocalizedString("boardset.cell.action.backspace", comment: "")
        case ":clear": return NSLocalizedString("boardset.cell.action.clear", comment: "")
        case ":home": return NSLocalizedString("boardset.cell.action.home", comment: "")
        case ":speak": return NSLocalizedString("boardset.cell.action.speak", comment: "")
        case ":prediction", ":predictions": return NSLocalizedString("boardset.cell.action.prediction", comment: "")
        default: return ""
        }
    }

    func moveEditingAction(at index: Int, by offset: Int) {
        let target = index + offset
        guard editingActions.indices.contains(index), editingActions.indices.contains(target) else { return }
        editingActions.swapAt(index, target)
    }

    func boardKeyActionLabel(_ rawAction: String) -> String {
        guard let action = BoardKeyAction(rawValue: rawAction) else { return rawAction }
        switch action {
        case .none: return NSLocalizedString("boardset.cell.action.none", comment: "")
        case .spell: return NSLocalizedString("boardset.cell.action.spell", comment: "")
        case .space: return NSLocalizedString("boardset.cell.action.space", comment: "")
        case .backspace: return NSLocalizedString("boardset.cell.action.backspace", comment: "")
        case .clear: return NSLocalizedString("boardset.cell.action.clear", comment: "")
        case .home: return NSLocalizedString("boardset.cell.action.home", comment: "")
        case .speak: return NSLocalizedString("boardset.cell.action.speak", comment: "")
        case .prediction: return NSLocalizedString("boardset.cell.action.prediction", comment: "")
        }
    }

    var currentEditingSpan: GridFieldSpanInfo {
        if case .custom(let span) = editingSpan { return span }
        return GridFieldSpanInfo(rows: 1, columns: 1)
    }

    func spanIsAllowed(rows: Int, columns: Int) -> Bool {
        rows >= 1 && columns >= 1 && editingSpanOptions.contains(GridFieldSpanInfo(rows: rows, columns: columns))
    }

    // MARK: - Editor Setup, Media, Lock & Export

    func openCellEditor(row: Int, col: Int, existing: BoardCellInfo?) {
        editingRow = row
        editingCol = col
        editingCellHasButton = existing != nil
        editingLabel = existing?.label ?? ""
        editingVocalization = existing?.vocalization ?? ""
        editingSpan = .single
        editingSpanOptions = []
        Task {
            let options = await model.screens.availableFieldSpanOptions(row: row, col: col)
            let currentField = model.screens.boardFieldItems.first { $0.row == row && $0.column == col }
            await MainActor.run {
                editingSpanOptions = options
                if let field = currentField, existing != nil,
                   let match = options.first(where: { $0.rows == field.rowSpan && $0.columns == field.columnSpan }) {
                    editingSpan = .custom(match)
                }
            }
        }
        let directText = existing?.actions.first(where: { $0.hasPrefix("+") }).map { String($0.dropFirst()) } ?? ""
        editingInsertedText = directText
        editingInsertedTextFollowsLabel = !directText.isEmpty && directText == (trimmed(existing?.vocalization) ?? trimmed(existing?.label) ?? "")
        editingActions = existing?.actions.filter { !$0.hasPrefix("+") } ?? []
        editingAlternateActions = existing?.alternateActions ?? []
        editingAlternateTrigger = nil
        if let backgroundHex = trimmed(existing?.backgroundColor) {
            useCustomBackgroundColor = true
            editingBackgroundPickerColor = colorFromHex(backgroundHex, fallback: Color(.tertiarySystemBackground))
        } else {
            useCustomBackgroundColor = false
            editingBackgroundPickerColor = Color(.tertiarySystemBackground)
        }

        if let borderHex = trimmed(existing?.borderColor) {
            useCustomBorderColor = true
            editingBorderPickerColor = colorFromHex(borderHex, fallback: Color(.separator))
        } else {
            useCustomBorderColor = false
            editingBorderPickerColor = Color(.separator)
        }
        editingLinkedBoardId = existing?.linkedBoardId ?? ""
        editingOpensPage = trimmed(existing?.linkedBoardId) != nil
        editingHidden = existing?.hidden ?? false
        editingMathMode = existing?.mathMode ?? false
        let shape = existing?.shape.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        editingShape = shape.isEmpty ? "rounded" : shape
        editingLanguage = existing?.language ?? ""
        editingRecordingPath = existing?.soundPath
        editingClearsRecording = false
        isRecordingCell = false
        cellMicDenied = false
        editingWordType = existing?.wordType ?? ""
        editingSelectedSymbolUrl = existing?.imageUrl
        shouldClearEditingSymbol = false
        editingSymbolQuery = ""
        editingSymbolResults = []
        editingSymbolError = nil
        if let imageUrl = existing?.imageUrl,
           imageUrl.lowercased().hasPrefix("file://") {
            editingSymbolSource = .userPhotos
        } else {
            editingSymbolSource = .openSymbols
        }
        showEditCellSheet = true
    }

    func trimmed(_ value: String?) -> String? {
        let text = (value ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty ? nil : text
    }

    func colorFromHex(_ hex: String?, fallback: Color) -> Color {
        var value = (hex ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty else { return fallback }
        if value.hasPrefix("#") {
            value.removeFirst()
        }

        guard let parsed = UInt64(value, radix: 16) else { return fallback }

        if value.count == 6 {
            let red = Double((parsed >> 16) & 0xFF) / 255.0
            let green = Double((parsed >> 8) & 0xFF) / 255.0
            let blue = Double(parsed & 0xFF) / 255.0
            return Color(red: red, green: green, blue: blue)
        }

        if value.count == 8 {
            let alpha = Double((parsed >> 24) & 0xFF) / 255.0
            let red = Double((parsed >> 16) & 0xFF) / 255.0
            let green = Double((parsed >> 8) & 0xFF) / 255.0
            let blue = Double(parsed & 0xFF) / 255.0
            return Color(.sRGB, red: red, green: green, blue: blue, opacity: alpha)
        }

        return fallback
    }

    func contrastingColor(for hex: String?, fallback: Color) -> Color {
        var value = (hex ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if value.hasPrefix("#") { value.removeFirst() }
        guard value.count == 6, let parsed = UInt64(value, radix: 16) else { return fallback }
        func linear(_ channel: UInt64) -> Double {
            let value = Double(channel) / 255.0
            return value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
        }
        let luminance = 0.2126 * linear((parsed >> 16) & 0xFF)
            + 0.7152 * linear((parsed >> 8) & 0xFF)
            + 0.0722 * linear(parsed & 0xFF)
        let blackContrast = (luminance + 0.05) / 0.05
        let whiteContrast = 1.05 / (luminance + 0.05)
        return blackContrast >= whiteContrast ? .black : .white
    }

    func hexFromColor(_ color: Color) -> String {
        let uiColor = UIColor(color)
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0

        guard uiColor.getRed(&red, green: &green, blue: &blue, alpha: &alpha) else {
            return "#000000"
        }

        let r = Int(round(red * 255.0))
        let g = Int(round(green * 255.0))
        let b = Int(round(blue * 255.0))
        let a = Int(round(alpha * 255.0))

        if a < 255 {
            return String(format: "#%02X%02X%02X%02X", a, r, g, b)
        }
        return String(format: "#%02X%02X%02X", r, g, b)
    }

    func searchCellOpenSymbols() async {
        let trimmed = editingSymbolQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }

        await MainActor.run {
            isSearchingCellSymbols = true
            editingSymbolError = nil
            editingSymbolResults = []
        }

        // Cancellation ends the search without an error.
        guard let result = await model.communication.searchSymbols(query: trimmed, symbolPackage: editingSymbolPackage.rawValue) else {
            await MainActor.run { isSearchingCellSymbols = false }
            return
        }

        await MainActor.run {
            if result.isSuccess {
                editingSymbolResults = result.symbols.map {
                    CellOpenSymbolsSymbolResult(
                        id: $0.id,
                        name: $0.name,
                        image_url: $0.imageUrl,
                        source: $0.source
                    )
                }
            } else {
                editingSymbolError = NSLocalizedString(
                    "phrase.symbol.error.\(symbolSearchErrorCode(result.status))", comment: ""
                )
            }
            isSearchingCellSymbols = false
        }
    }

    func importCellPhotoItem(_ item: PhotosPickerItem) async {
        do {
            guard let data = try await item.loadTransferable(type: Data.self) else {
                await MainActor.run {
                    editingSymbolError = NSLocalizedString("phrase.symbol.error.photo_load_failed", comment: "")
                }
                return
            }
            let imageUrl = try persistCellImageData(data, preferredExtension: "jpg")
            await MainActor.run {
                editingSymbolSource = .userPhotos
                editingSelectedSymbolUrl = imageUrl
                editingSymbolError = nil
                shouldClearEditingSymbol = false
            }
        } catch {
            await MainActor.run {
                editingSymbolError = NSLocalizedString("phrase.symbol.error.photo_load_failed", comment: "")
            }
        }
    }

    func importCellImageFile(_ sourceUrl: URL) async {
        do {
            let shouldStop = sourceUrl.startAccessingSecurityScopedResource()
            defer {
                if shouldStop { sourceUrl.stopAccessingSecurityScopedResource() }
            }

            let data = try Data(contentsOf: sourceUrl)
            let ext = sourceUrl.pathExtension.isEmpty ? "png" : sourceUrl.pathExtension
            let imageUrl = try persistCellImageData(data, preferredExtension: ext)
            await MainActor.run {
                editingSymbolSource = .userPhotos
                editingSelectedSymbolUrl = imageUrl
                editingSymbolError = nil
                shouldClearEditingSymbol = false
            }
        } catch {
            await MainActor.run {
                editingSymbolError = NSLocalizedString("phrase.symbol.error.import_failed", comment: "")
            }
        }
    }

    func persistCellImageData(_ data: Data, preferredExtension: String) throws -> String {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        let symbolsDir = docs.appendingPathComponent("WingmateSymbols", isDirectory: true)
        if !FileManager.default.fileExists(atPath: symbolsDir.path) {
            try FileManager.default.createDirectory(at: symbolsDir, withIntermediateDirectories: true)
        }
        let filename = "\(UUID().uuidString).\(preferredExtension)"
        let destination = symbolsDir.appendingPathComponent(filename)
        try data.write(to: destination, options: .atomic)
        return destination.absoluteString
    }

    /// Locking a screen for the first time asks the carer to choose a PIN.
    /// Unlocking always asks for that PIN. The device passcode is not used.
    @MainActor
    func beginScreenLockToggle(_ set: BoardSetInfo) async {
        _ = await model.editingAccess.refresh()
        pendingEditingBoardSetId = nil
        pendingDeleteBoardSetId = nil
        if !set.isLocked && model.editingAccess.enabled {
            await model.screens.selectBoardSet(id: set.id)
            model.screens.setSelectedBoardSetLocked(true)
            return
        }
        pendingBoardLockId = set.id
        pendingBoardLockUnlocks = set.isLocked
        pendingSpeechEditId = nil
        pinMode = model.editingAccess.enabled ? .unlock : .create
        showEditingAccessSheet = true
    }

    @MainActor
    func finishEditingAccessSuccess() async {
        if pendingRemoteScreen {
            // Present remote storage once the PIN sheet has finished dismissing.
            pendingRemoteScreen = false
            openRemoteAfterUnlock = true
            return
        }
        if let speechId = pendingSpeechEditId {
            // Same as remote storage: the PIN sheet has to be gone first.
            pendingSpeechEditId = nil
            openSpeechAfterUnlock = speechId
            return
        }
        if let lockId = pendingBoardLockId {
            let unlocks = pendingBoardLockUnlocks
            pendingBoardLockId = nil
            await model.screens.selectBoardSet(id: lockId)
            model.screens.setSelectedBoardSetLocked(!unlocks)
            return
        }
        if let deleteId = pendingDeleteBoardSetId {
            pendingDeleteBoardSetId = nil
            await model.screens.deleteBoardSet(id: deleteId, deleteRemote: pendingDeleteRemote)
            pendingDeleteRemote = false
        } else if let id = pendingEditingBoardSetId {
            pendingEditingBoardSetId = nil
            route = .workspace(boardSetId: id, mode: .edit)
        }
    }

    /// Deleting is protected by Editing access; [deleteRemote] also trashes the Screen's cloud file.
    func confirmDeleteScreen(_ target: BoardSetInfo, deleteRemote: Bool) {
        Task {
            if await model.editingAccess.isAuthorized() {
                await model.screens.deleteBoardSet(id: target.id, deleteRemote: deleteRemote)
            } else {
                pendingDeleteBoardSetId = target.id
                pendingDeleteRemote = deleteRemote
                pendingEditingBoardSetId = nil
                pendingBoardLockId = nil
                pendingSpeechEditId = nil
                pinMode = .unlock
                showEditingAccessSheet = true
            }
            deleteTargetSet = nil
        }
    }

    /// Remote storage (linking, opening, conflicts) is protected by Editing access.
    func manageRemoteScreen(id: String?) {
        Task {
            remoteScreenId = id
            if await model.editingAccess.isAuthorized() {
                showRemoteScreen = true
            } else {
                pendingEditingBoardSetId = nil
                pendingDeleteBoardSetId = nil
                pendingBoardLockId = nil
                pendingRemoteScreen = true
                pendingSpeechEditId = nil
                pinMode = .unlock
                showEditingAccessSheet = true
            }
        }
    }

    /// Editing a speech's text rewrites its Pages, so it is protected by Editing access.
    func editSpeech(boardSetId: String) {
        Task {
            if await model.editingAccess.isAuthorized() {
                await openSpeechEditor(boardSetId: boardSetId)
            } else {
                pendingEditingBoardSetId = nil
                pendingDeleteBoardSetId = nil
                pendingBoardLockId = nil
                pendingRemoteScreen = false
                pendingSpeechEditId = boardSetId
                pinMode = .unlock
                showEditingAccessSheet = true
            }
        }
    }

    @MainActor
    func openSpeechEditor(boardSetId: String) async {
        guard let draft = await model.screens.speechDraft(id: boardSetId) else { return }
        speechEdit = SpeechEditSession(boardSetId: boardSetId, saved: draft, newSpeech: speechFields)
        speechFields = draft
        speechLink = ""
        speechShowLinkInput = false
        speechShowTextEditor = true
        createBoardsetKind = .speech
        createBoardsetInDetail = true
        showCreateBoardsetSheet = true
    }

    /// The speech fields as one value.
    var speechFields: SpeechDraft {
        get { SpeechDraft(name: speechName, text: speechText, paragraphsPerPage: speechParagraphsPerPage) }
        nonmutating set {
            speechName = newValue.name
            speechText = newValue.text
            speechParagraphsPerPage = newValue.paragraphsPerPage
        }
    }

    var speechHasUnsavedEdits: Bool {
        speechEdit.map { $0.saved != speechFields } ?? false
    }

    func saveSpeechEdit(allowLostButtons: Bool) {
        guard let edit = speechEdit else { return }
        speechImportFailed = false
        Task {
            switch await model.screens.updateSpeech(
                id: edit.boardSetId, draft: speechFields, allowLostButtons: allowLostButtons
            ) {
            case .saved: showCreateBoardsetSheet = false
            case .wouldLoseButtons(let count): speechLostButtons = count
            case .failed: speechImportFailed = true
            }
        }
    }

    /// Puts the fields back to the new speech that was there before editing an existing one.
    func endSpeechEdit() {
        guard let edit = speechEdit else { return }
        speechFields = edit.newSpeech
        speechLink = ""
        createBoardsetKind = .blank
        speechEdit = nil
    }

    /// An iCloud share link was tapped: show the Screen if it is already here, otherwise offer to open it.
    func openAcceptedShare(_ share: AcceptedCloudKitScreenShare) {
        Task {
            await model.screens.loadBoardSets()
            if let existing = model.screens.boardSets.first(where: { $0.remoteLocation == share.location }) {
                cloudShares.pendingShare = nil
                await model.screens.selectBoardSet(id: existing.id)
                route = .workspace(boardSetId: existing.id, mode: .run)
                await model.screens.syncRemoteScreensAutomatic(force: true)
            } else if !showRemoteScreen {
                manageRemoteScreen(id: nil)
            }
        }
    }

    @MainActor
    func requestEnterEditing(boardSetId: String) async {
        if await model.editingAccess.isAuthorized() {
            route = .workspace(boardSetId: boardSetId, mode: .edit)
        } else {
            pendingEditingBoardSetId = boardSetId
            pendingDeleteBoardSetId = nil
            pendingBoardLockId = nil
            pendingSpeechEditId = nil
            pinMode = .unlock
            showEditingAccessSheet = true
        }
    }

    func printScreen(id: String) {
        guard !exportingPdf else { return }
        exportingPdf = true
        model.screens.boardStatusMessage = nil
        Task {
            defer { exportingPdf = false }
            do { pdfUrl = try await exportScreenPdf(id: id) }
            catch { model.screens.boardStatusMessage = NSLocalizedString("boardset.print_failed", comment: "") }
        }
    }

    func exportBoardSet(id: String) async {
        await model.screens.exportBoardSetAsObz(id: id)
    }

    func exportBoardSetAsGridset(id: String) async {
        await model.screens.exportBoardSetAsGridset(id: id)
    }
}
