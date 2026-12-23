import Foundation

/// Synchronous startup destination cache backed by `UserDefaults` so the first rendered SwiftUI
/// frame opens directly into the Communicator's configured workspace and startup Screen without
/// flashing Typing or the Screens Library first.
enum StartupLaunchCache {
    struct Destination: Equatable {
        var usesScreens: Bool
        var boardSetId: String?
    }

    private static let usesScreensKey = "startup_launch_uses_screens"
    private static let boardSetIdKey = "startup_launch_board_set_id"
    private static let sharedSettingsKey = "ui_settings_v1"

    static func read(defaults: UserDefaults = .standard) -> Destination {
        if defaults.object(forKey: usesScreensKey) != nil {
            return Destination(
                usesScreens: defaults.bool(forKey: usesScreensKey),
                boardSetId: normalized(defaults.string(forKey: boardSetIdKey))
            )
        }
        // First launch after updating from a version without explicit cache keys: read the tiny
        // persisted Settings JSON synchronously so even the first cold launch routes directly.
        guard let raw = defaults.string(forKey: sharedSettingsKey),
              let data = raw.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return Destination(usesScreens: false, boardSetId: nil)
        }
        let mode = object["startupMode"] as? String
        let usesScreens = mode == "Screens"
        let boardSetId = normalized(object["startupBoardSetId"] as? String)
        save(usesScreens: usesScreens, boardSetId: boardSetId, defaults: defaults)
        return Destination(usesScreens: usesScreens, boardSetId: boardSetId)
    }

    static func save(
        usesScreens: Bool,
        boardSetId: String?,
        defaults: UserDefaults = .standard
    ) {
        defaults.set(usesScreens, forKey: usesScreensKey)
        if let cleanId = normalized(boardSetId) {
            defaults.set(cleanId, forKey: boardSetIdKey)
        } else {
            defaults.removeObject(forKey: boardSetIdKey)
        }
    }

    private static func normalized(_ value: String?) -> String? {
        let trimmed = (value ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }
}
