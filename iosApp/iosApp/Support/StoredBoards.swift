import Foundation

/// The file with all Pages, written by the shared `IosBoardRepository`.
enum StoredBoards {
    private static let legacyKey = "obf_boards_v1"
    /// iOS stops loading an app's preferences when they hold more than this.
    private static let preferencesLimit = 4_194_304

    static var file: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("wingmate/boards.json")
    }

    /// Directory holding one JSON file per Page after splitting out of `boards.json`.
    static var directory: URL {
        file.deletingLastPathComponent().appendingPathComponent("boards", isDirectory: true)
    }

    /// Older versions kept Pages in the preferences. After a large vocabulary exceeded the limit, iOS
    /// stopped saving there. Moving the Pages out of the file on disk keeps them and makes settings
    /// save again. The large Screen itself was never listed, so it has to be installed again.
    static func recoverFromOversizedPreferences(
        defaults: UserDefaults = .standard,
        domain: String = Bundle.main.bundleIdentifier ?? "",
        preferencesFile: URL = FileManager.default.urls(for: .libraryDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Preferences/\(Bundle.main.bundleIdentifier ?? "").plist"),
        boardsFile: URL = file
    ) {
        let migratedMarker = boardsFile.deletingLastPathComponent().appendingPathComponent("boards/.migrated")
        guard let size = try? preferencesFile.resourceValues(forKeys: [.fileSizeKey]).fileSize,
              size >= preferencesLimit,
              !FileManager.default.fileExists(atPath: boardsFile.path),
              !FileManager.default.fileExists(atPath: migratedMarker.path),
              let data = try? Data(contentsOf: preferencesFile),
              var stored = try? PropertyListSerialization.propertyList(from: data, format: nil) as? [String: Any],
              let boards = stored.removeValue(forKey: legacyKey) as? String else { return }
        do {
            try FileManager.default.createDirectory(
                at: boardsFile.deletingLastPathComponent(),
                withIntermediateDirectories: true
            )
            try boards.write(to: boardsFile, atomically: true, encoding: .utf8)
        } catch {
            return
        }
        defaults.setPersistentDomain(stored, forName: domain)
    }
}
