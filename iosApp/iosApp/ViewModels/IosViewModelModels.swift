import Foundation

struct BoardSetInfo: Codable, Identifiable, Equatable {
    var id: String
    var name: String
    var rootBoardId: String
    var boardIds: [String]
    var isLocked: Bool
    var cacheWholeSentences: Bool
    var updatedAt: TimeInterval
    var remoteName: String? = nil
    var remoteWritable: Bool = false
    var remoteConflict: Bool = false
    var remoteKind: String? = nil
    var remoteLocation: String? = nil
    var remoteOwnership: String? = nil
    var remoteOwnerName: String? = nil
    /// Deleting may also delete the Google Drive / OneDrive file (asked each time).
    var remoteOffersDelete: Bool = false
}

struct ScreenPreviewCell: Identifiable, Equatable {
    var row: Int
    var column: Int
    var rowSpan: Int
    var columnSpan: Int
    var colorHex: String?
    var label: String?
    var imageUrl: String?

    var id: String { "\(row):\(column)" }
}

/// The home page of a screen, reduced to what a library thumbnail needs.
struct ScreenPreview: Equatable {
    var rows: Int
    var columns: Int
    var backgroundHex: String?
    var cells: [ScreenPreviewCell]
    /// The Page was generated from a speech, so its Screen can offer Edit speech.
    var isSpeech = false
}

/// A starter vocabulary shown before it is installed.
struct StarterScreenPreviewInfo: Equatable {
    var preview: ScreenPreview
    var pageCount: Int
    var wordCount: Int
}

struct AlternateButtonActionInfo: Identifiable, Equatable, Hashable {
    var trigger: String
    var label: String? = nil
    var vocalization: String? = nil
    var linkedBoardId: String? = nil
    var actions: [String] = []

    var id: String { trigger }
}

struct BoardCellInfo: Identifiable, Equatable {
    var row: Int
    var col: Int
    var buttonId: String
    var label: String?
    var vocalization: String?
    var backgroundColor: String?
    var resolvedBackgroundColor: String?
    var wordType: String?
    var borderColor: String?
    var linkedBoardId: String?
    var imageId: String?
    var imageUrl: String?
    var hidden: Bool
    var actions: [String]
    var soundId: String? = nil
    var soundDataUrl: String? = nil
    var soundPath: String? = nil
    var shape: String
    var language: String? = nil
    var mathMode: Bool = false
    var alternateActions: [AlternateButtonActionInfo] = []

    var id: String { "\(row):\(col)" }
}

struct BoardFieldItem: Identifiable, Equatable {
    var row: Int
    var column: Int
    var rowSpan: Int
    var columnSpan: Int
    var buttonId: String?

    var id: String { "\(row):\(column)" }
}

struct SentencePhraseToken: Identifiable, Equatable {    var id: String = UUID().uuidString
    var phraseId: String
    var text: String
    var title: String
    var imageUrl: String?
}

struct WordFinderStepInfo: Identifiable, Equatable {
    var boardId: String
    var boardName: String
    var buttonId: String
    var buttonLabel: String
    var targetBoardId: String?
    var isHidden: Bool

    var id: String { "\(boardId):\(buttonId)" }
}

struct WordFinderMatchInfo: Identifiable, Equatable {
    var targetBoardId: String
    var targetBoardName: String
    var buttonId: String
    var label: String
    var vocalization: String?
    var isHidden: Bool
    var startsFromRoot: Bool
    var steps: [WordFinderStepInfo]
    var formattedPath: String

    var startingBoardId: String? { steps.first?.boardId }
    var hasHiddenStep: Bool { steps.contains { $0.isHidden } }
    var id: String { "\(targetBoardId):\(buttonId):\(formattedPath)" }
}

struct WordFinderGuidanceState: Equatable {
    var match: WordFinderMatchInfo
    var currentStepIndex: Int = 0

    var currentStep: WordFinderStepInfo? {
        guard match.steps.indices.contains(currentStepIndex) else { return nil }
        return match.steps[currentStepIndex]
    }

    var totalSteps: Int { match.steps.count }

    var isOnFinalStep: Bool {
        !match.steps.isEmpty && currentStepIndex == match.steps.count - 1
    }

    func highlightedButtonId(for boardId: String?) -> String? {
        guard let boardId, let step = currentStep, step.boardId == boardId else { return nil }
        return step.buttonId
    }
}

extension Float {
    func clamped(to range: ClosedRange<Float>) -> Float {
        min(max(self, range.lowerBound), range.upperBound)
    }
}

