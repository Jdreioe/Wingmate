import SwiftUI
import UIKit
import Shared

/// Author-facing alternate trigger options matching `Shared.ButtonActionTrigger`.
enum AlternateButtonTriggerOption: String, CaseIterable, Identifiable {
    case doubleTap = "double_tap"
    case tripleTap = "triple_tap"
    case hold = "hold"
    case secondaryClick = "secondary_click"

    var id: String { rawValue }

    var sharedTrigger: Shared.ButtonActionTrigger {
        switch self {
        case .doubleTap: return .doubletap
        case .tripleTap: return .tripletap
        case .hold: return .hold
        case .secondaryClick: return .secondaryclick
        }
    }

    init?(sharedTrigger: Shared.ButtonActionTrigger) {
        self.init(rawValue: sharedTrigger.wireValue)
    }

    var localizationKey: LocalizedStringKey {
        switch self {
        case .doubleTap: return "boardset.cell.alternate.trigger.double_tap"
        case .tripleTap: return "boardset.cell.alternate.trigger.triple_tap"
        case .hold: return "boardset.cell.alternate.trigger.hold"
        case .secondaryClick: return "boardset.cell.alternate.trigger.secondary_click"
        }
    }

    var localizedTitle: String {
        switch self {
        case .doubleTap: return NSLocalizedString("boardset.cell.alternate.trigger.double_tap", comment: "")
        case .tripleTap: return NSLocalizedString("boardset.cell.alternate.trigger.triple_tap", comment: "")
        case .hold: return NSLocalizedString("boardset.cell.alternate.trigger.hold", comment: "")
        case .secondaryClick: return NSLocalizedString("boardset.cell.alternate.trigger.secondary_click", comment: "")
        }
    }
}

/// Additional special OBF actions available for alternate Button slots.
enum AlternateSpecialActionOption: String, CaseIterable, Identifiable {
    case speak = ":speak"
    case clear = ":clear"
    case backspace = ":backspace"
    case space = ":space"
    case home = ":home"
    case holdMessage = ":hold-message"
    case pause = ":pause"
    case resume = ":resume"
    case stop = ":stop"
    case nativeKeyboard = ":native-keyboard"

    var id: String { rawValue }

    var localizedTitle: String {
        switch self {
        case .speak: return NSLocalizedString("boardset.cell.action.speak", comment: "")
        case .clear: return NSLocalizedString("boardset.cell.action.clear", comment: "")
        case .backspace: return NSLocalizedString("boardset.cell.action.backspace", comment: "")
        case .space: return NSLocalizedString("boardset.cell.action.space", comment: "")
        case .home: return NSLocalizedString("boardset.cell.action.home", comment: "")
        case .holdMessage: return NSLocalizedString("boardset.cell.action.hold_message", comment: "")
        case .pause: return NSLocalizedString("boardset.cell.action.pause", comment: "")
        case .resume: return NSLocalizedString("boardset.cell.action.resume", comment: "")
        case .stop: return NSLocalizedString("boardset.cell.action.stop", comment: "")
        case .nativeKeyboard: return NSLocalizedString("boardset.cell.action.native_keyboard", comment: "")
        }
    }

    static func title(for rawAction: String) -> String {
        let trimmed = rawAction.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.hasPrefix("+") {
            return String(trimmed.dropFirst())
        }
        return Self(rawValue: trimmed.lowercased())?.localizedTitle ?? trimmed
    }
}

/// Resolves the shared Kotlin gesture policy for a single Screen Button on iOS.
func resolveIosButtonGesturePolicy(
    alternateActions: [AlternateButtonActionInfo],
    isEditMode: Bool,
    holdToSelectMillis: Double,
    selectOnTouchDown: Bool,
    touchExitActive: Bool,
    isVoiceOverRunning: Bool,
    hasSecondaryPointerInput: Bool = true
) -> Shared.ButtonGesturePolicy {
    ButtonActionArbitratorKt.resolveButtonGesturePolicyForWireTriggers(
        configuredWireTriggers: alternateActions.map(\.trigger),
        isEditMode: isEditMode,
        holdToSelectMillis: Int64(holdToSelectMillis),
        selectOnTouchDown: selectOnTouchDown,
        touchExitActive: touchExitActive,
        isTouchExplorationEnabled: isVoiceOverRunning,
        hasSecondaryPointerInput: hasSecondaryPointerInput
    )
}

/// Main-actor driver connecting SwiftUI touch/hold events to the shared `Shared.ButtonGestureArbitrator`.
@MainActor
final class IosButtonGestureDriver: ObservableObject {
    private let arbitrator: Shared.ButtonGestureArbitrator
    private var pendingTapTask: Task<Void, Never>?

    init(multiTapWindowMillis: Int64 = ButtonActionArbitratorKt.DEFAULT_MULTI_TAP_WINDOW_MILLIS) {
        self.arbitrator = Shared.ButtonGestureArbitrator(multiTapWindowMillis: multiTapWindowMillis)
    }

    deinit {
        pendingTapTask?.cancel()
    }

    func pressDown() {
        pendingTapTask?.cancel()
        pendingTapTask = nil
        arbitrator.onPressDown(nowMillis: currentMillis())
    }

    func holdTriggered(
        policy: Shared.ButtonGesturePolicy,
        onPrimary: @escaping () -> Void,
        onAlternate: @escaping (Shared.ButtonActionTrigger) -> Void
    ) {
        pendingTapTask?.cancel()
        pendingTapTask = nil
        let decision = arbitrator.onHoldTriggered(policy: policy)
        applyDecision(decision, policy: policy, onPrimary: onPrimary, onAlternate: onAlternate)
    }

    func tapUp(
        policy: Shared.ButtonGesturePolicy,
        onPrimary: @escaping () -> Void,
        onAlternate: @escaping (Shared.ButtonActionTrigger) -> Void
    ) {
        let decision = arbitrator.onTapUp(policy: policy, nowMillis: currentMillis())
        applyDecision(decision, policy: policy, onPrimary: onPrimary, onAlternate: onAlternate)
    }

    func secondaryClick(
        policy: Shared.ButtonGesturePolicy,
        onAlternate: @escaping (Shared.ButtonActionTrigger) -> Void
    ) {
        pendingTapTask?.cancel()
        pendingTapTask = nil
        let decision = arbitrator.onSecondaryClick(policy: policy)
        applyDecision(decision, policy: policy, onPrimary: {}, onAlternate: onAlternate)
    }

    func cancel() {
        pendingTapTask?.cancel()
        pendingTapTask = nil
        arbitrator.cancel()
    }

    private func applyDecision(
        _ decision: any Shared.ButtonGestureDecision,
        policy: Shared.ButtonGesturePolicy,
        onPrimary: @escaping () -> Void,
        onAlternate: @escaping (Shared.ButtonActionTrigger) -> Void
    ) {
        if let dispatch = decision as? Shared.ButtonGestureDecisionDispatch {
            pendingTapTask?.cancel()
            pendingTapTask = nil
            if dispatch.slot is Shared.ButtonActionSlotPrimary {
                onPrimary()
            } else if let alt = dispatch.slot as? Shared.ButtonActionSlotAlternate {
                onAlternate(alt.trigger)
            }
        } else if let wait = decision as? Shared.ButtonGestureDecisionWaitForMultiTap {
            pendingTapTask?.cancel()
            let delayNs = UInt64(max(0, wait.delayMillis)) * 1_000_000
            pendingTapTask = Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: delayNs)
                guard !Task.isCancelled, let self else { return }
                let timeoutDecision = self.arbitrator.onMultiTapTimeout(
                    policy: policy,
                    nowMillis: self.currentMillis()
                )
                self.applyDecision(
                    timeoutDecision,
                    policy: policy,
                    onPrimary: onPrimary,
                    onAlternate: onAlternate
                )
            }
        }
    }

    private func currentMillis() -> Int64 {
        Int64(ProcessInfo.processInfo.systemUptime * 1_000)
    }
}

/// Captures ONLY mouse/trackpad secondary (right) clicks without intercepting any touch,
/// primary click, drag, hold-to-select, Touch Exit, or VoiceOver interaction.
struct SecondaryClickOverlay: UIViewRepresentable {
    var onSecondaryClick: () -> Void

    func makeUIView(context: Context) -> SecondaryClickInterceptorView {
        let view = SecondaryClickInterceptorView()
        view.onSecondaryClick = onSecondaryClick
        return view
    }

    func updateUIView(_ uiView: SecondaryClickInterceptorView, context: Context) {
        uiView.onSecondaryClick = onSecondaryClick
    }
}

final class SecondaryClickInterceptorView: UIView {
    var onSecondaryClick: (() -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isOpaque = false
        isAccessibilityElement = false
        accessibilityElementsHidden = true
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        guard let event,
              event.buttonMask.contains(.secondary),
              self.point(inside: point, with: event) else {
            return nil
        }
        return self
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard event?.buttonMask.contains(.secondary) == true else {
            super.touchesBegan(touches, with: event)
            return
        }
        onSecondaryClick?()
    }
}

/// Arbitrates single tap, multi-tap, and direct hold for Buttons with direct touch alternate gestures.
/// Unconfigured Buttons never mount this view, preserving zero-latency native `Button` activation.
struct ArbitratedBoardCellButton<Label: View>: View {
    let buttonId: String
    let policy: Shared.ButtonGesturePolicy
    let onPrimary: () -> Void
    let onAlternate: (Shared.ButtonActionTrigger) -> Void
    @ViewBuilder let label: () -> Label

    @StateObject private var driver = IosButtonGestureDriver()
    @State private var pressActive = false
    @State private var holdFiredForCurrentPress = false

    private var holdDurationSeconds: Double {
        Double(ButtonActionArbitratorKt.DEFAULT_ALTERNATE_HOLD_MILLIS) / 1_000.0
    }

    var body: some View {
        label()
            .contentShape(Rectangle())
            .gesture(
                LongPressGesture(minimumDuration: policy.recognizesDirectHold ? holdDurationSeconds : 10_000)
                    .onEnded { _ in
                        guard policy.recognizesDirectHold else { return }
                        holdFiredForCurrentPress = true
                        driver.holdTriggered(
                            policy: policy,
                            onPrimary: onPrimary,
                            onAlternate: onAlternate
                        )
                    }
            )
            .simultaneousGesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        let moved = hypot(value.translation.width, value.translation.height)
                        if !pressActive {
                            pressActive = true
                            holdFiredForCurrentPress = false
                            driver.pressDown()
                        } else if moved > 24 {
                            driver.cancel()
                        }
                    }
                    .onEnded { value in
                        pressActive = false
                        let moved = hypot(value.translation.width, value.translation.height)
                        if holdFiredForCurrentPress {
                            holdFiredForCurrentPress = false
                            driver.tapUp(policy: policy, onPrimary: onPrimary, onAlternate: onAlternate)
                            return
                        }
                        if moved <= 24 {
                            driver.tapUp(policy: policy, onPrimary: onPrimary, onAlternate: onAlternate)
                        } else {
                            driver.cancel()
                        }
                    }
            )
            .accessibilityAddTraits(.isButton)
            .onChange(of: buttonId) { _, _ in
                pressActive = false
                holdFiredForCurrentPress = false
                driver.cancel()
            }
            .onChange(of: policy) { _, _ in
                pressActive = false
                holdFiredForCurrentPress = false
                driver.cancel()
            }
            .onDisappear {
                pressActive = false
                holdFiredForCurrentPress = false
                driver.cancel()
            }
    }
}

/// Attaches equivalent VoiceOver / Switch Control custom accessibility actions for every configured
/// alternate action slot on a Button.
struct AlternateButtonAccessibilityActions: ViewModifier {
    let entries: [(trigger: Shared.ButtonActionTrigger, title: String)]
    let onAlternate: (Shared.ButtonActionTrigger) -> Void

    func body(content: Content) -> some View {
        let doubleTap = entries.first { $0.trigger.wireValue == AlternateButtonTriggerOption.doubleTap.rawValue }
        let tripleTap = entries.first { $0.trigger.wireValue == AlternateButtonTriggerOption.tripleTap.rawValue }
        let hold = entries.first { $0.trigger.wireValue == AlternateButtonTriggerOption.hold.rawValue }
        let secondaryClick = entries.first { $0.trigger.wireValue == AlternateButtonTriggerOption.secondaryClick.rawValue }

        content
            .modifier(OptionalCustomAccessibilityAction(entry: doubleTap, onAlternate: onAlternate))
            .modifier(OptionalCustomAccessibilityAction(entry: tripleTap, onAlternate: onAlternate))
            .modifier(OptionalCustomAccessibilityAction(entry: hold, onAlternate: onAlternate))
            .modifier(OptionalCustomAccessibilityAction(entry: secondaryClick, onAlternate: onAlternate))
    }
}

private struct OptionalCustomAccessibilityAction: ViewModifier {
    let entry: (trigger: Shared.ButtonActionTrigger, title: String)?
    let onAlternate: (Shared.ButtonActionTrigger) -> Void

    func body(content: Content) -> some View {
        if let entry {
            content.accessibilityAction(named: Text(entry.title)) {
                onAlternate(entry.trigger)
            }
        } else {
            content
        }
    }
}

/// Editor sheet for assigning, modifying, or removing one alternate action slot without changing
/// the Button's primary action.
struct AlternateActionEditorSheet: View {
    enum Mode: String, CaseIterable, Identifiable {
        case text
        case openPage
        case special

        var id: String { rawValue }
    }

    let trigger: AlternateButtonTriggerOption
    let initial: AlternateButtonActionInfo?
    let linkableBoards: [(id: String, name: String)]
    let onSave: (AlternateButtonActionInfo?) -> Void
    let onRemove: () -> Void
    let onCancel: () -> Void

    @State private var mode: Mode
    @State private var customName: String
    @State private var vocalization: String
    @State private var linkedBoardId: String
    @State private var selectedSpecialActions: [String]
    @State private var insertedText: String

    init(
        trigger: AlternateButtonTriggerOption,
        initial: AlternateButtonActionInfo?,
        linkableBoards: [(id: String, name: String)],
        onSave: @escaping (AlternateButtonActionInfo?) -> Void,
        onRemove: @escaping () -> Void,
        onCancel: @escaping () -> Void
    ) {
        self.trigger = trigger
        self.initial = initial
        self.linkableBoards = linkableBoards
        self.onSave = onSave
        self.onRemove = onRemove
        self.onCancel = onCancel

        let existingActions = initial?.actions ?? []
        let initialMode: Mode
        if !existingActions.isEmpty {
            initialMode = .special
        } else if let link = initial?.linkedBoardId?.trimmingCharacters(in: .whitespacesAndNewlines), !link.isEmpty {
            initialMode = .openPage
        } else {
            initialMode = .text
        }
        _mode = State(initialValue: initialMode)
        _customName = State(initialValue: initial?.label ?? "")
        _vocalization = State(initialValue: initial?.vocalization ?? initial?.label ?? "")
        _linkedBoardId = State(initialValue: initial?.linkedBoardId ?? "")
        _selectedSpecialActions = State(initialValue: existingActions.filter { !$0.hasPrefix("+") })
        _insertedText = State(
            initialValue: existingActions.first(where: { $0.hasPrefix("+") }).map { String($0.dropFirst()) } ?? ""
        )
    }

    private var canSave: Bool {
        switch mode {
        case .text:
            return !vocalization.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .openPage:
            return !linkedBoardId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .special:
            return !selectedSpecialActions.isEmpty || !insertedText.isEmpty
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("boardset.cell.alternate.mode", selection: $mode) {
                        Text("boardset.cell.alternate.mode.text").tag(Mode.text)
                        Text("boardset.cell.alternate.mode.page").tag(Mode.openPage)
                        Text("boardset.cell.alternate.mode.special").tag(Mode.special)
                    }
                    .pickerStyle(.segmented)
                }

                switch mode {
                case .text:
                    Section("boardset.cell.alternate.text_label") {
                        TextField(
                            NSLocalizedString("boardset.cell.alternate.text_label", comment: ""),
                            text: $vocalization
                        )
                    }
                case .openPage:
                    Section("boardset.cell.linked_board") {
                        Picker("boardset.cell.linked_board", selection: $linkedBoardId) {
                            Text("boardset.cell.choose_page").tag("")
                            ForEach(linkableBoards, id: \.id) { board in
                                Text(board.name).tag(board.id)
                            }
                        }
                        .disabled(linkableBoards.isEmpty)
                    }
                case .special:
                    Section("boardset.cell.special_actions") {
                        ForEach(AlternateSpecialActionOption.allCases) { option in
                            Toggle(
                                option.localizedTitle,
                                isOn: Binding(
                                    get: { selectedSpecialActions.contains(option.rawValue) },
                                    set: { enabled in
                                        if enabled {
                                            if !selectedSpecialActions.contains(option.rawValue) {
                                                selectedSpecialActions.append(option.rawValue)
                                            }
                                        } else {
                                            selectedSpecialActions.removeAll { $0 == option.rawValue }
                                        }
                                    }
                                )
                            )
                        }
                        TextField(
                            NSLocalizedString("boardset.cell.insert_text", comment: ""),
                            text: $insertedText
                        )
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled(true)
                    }
                }

                Section {
                    TextField(
                        NSLocalizedString("boardset.cell.alternate.name_optional", comment: ""),
                        text: $customName
                    )
                } footer: {
                    Text(
                        LocalizedStringKey(
                            trigger == .secondaryClick
                                ? "boardset.cell.alternate.secondary_click_note"
                                : "boardset.cell.alternate.touch_fallback_note"
                        )
                    )
                }

                if initial != nil {
                    Section {
                        Button("boardset.cell.alternate.remove", role: .destructive) {
                            onRemove()
                        }
                    }
                }
            }
            .navigationTitle(Text(trigger.localizationKey))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("common.cancel") { onCancel() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("common.save") {
                        let trimmedLabel = customName.trimmingCharacters(in: .whitespacesAndNewlines)
                        let optionalLabel = trimmedLabel.isEmpty ? nil : trimmedLabel
                        let result: AlternateButtonActionInfo
                        switch mode {
                        case .text:
                            let spoken = vocalization.trimmingCharacters(in: .whitespacesAndNewlines)
                            result = AlternateButtonActionInfo(
                                trigger: trigger.rawValue,
                                label: optionalLabel,
                                vocalization: spoken.isEmpty ? nil : spoken,
                                linkedBoardId: nil,
                                actions: []
                            )
                        case .openPage:
                            let link = linkedBoardId.trimmingCharacters(in: .whitespacesAndNewlines)
                            result = AlternateButtonActionInfo(
                                trigger: trigger.rawValue,
                                label: optionalLabel,
                                vocalization: nil,
                                linkedBoardId: link.isEmpty ? nil : link,
                                actions: []
                            )
                        case .special:
                            let actions = selectedSpecialActions + (insertedText.isEmpty ? [] : ["+\(insertedText)"])
                            result = AlternateButtonActionInfo(
                                trigger: trigger.rawValue,
                                label: optionalLabel,
                                vocalization: nil,
                                linkedBoardId: nil,
                                actions: actions
                            )
                        }
                        onSave(result)
                    }
                    .disabled(!canSave)
                }
            }
        }
    }
}
