import Foundation

/// Photos and recordings stored in the app's Documents folder.
enum StoredMedia {
    private static let lastDocumentsPathKey = "stored_media_documents_path"
    private static let documentsPattern =
        #"/(?:[^/"\s]+/)+Containers/Data/Application/[0-9A-Fa-f-]{36}/Documents(?=/)"#

    static var documents: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    }

    /// Imported Screens store paths relative to Documents; recordings store full paths.
    static func url(for path: String) -> URL {
        path.hasPrefix("/") ? URL(fileURLWithPath: path) : documents.appendingPathComponent(path)
    }

    /// iOS may move the app's data folder when the app is updated or restored to a new device. Saved
    /// phrases, Screens and history hold full paths to photos and recordings, so point them at the
    /// folder's current place.
    static func repairPathsAfterUpdate(
        defaults: UserDefaults = .standard,
        domain: String = Bundle.main.bundleIdentifier ?? "",
        documentsPath: String = documents.path,
        boardsFile: URL = StoredBoards.file,
        boardsDirectory: URL? = nil
    ) {
        guard defaults.string(forKey: lastDocumentsPathKey) != documentsPath,
              let pattern = try? NSRegularExpression(pattern: documentsPattern) else { return }
        let replacement = NSRegularExpression.escapedTemplate(for: documentsPath)
        func repair(_ text: String) -> String {
            guard text.contains("/Containers/Data/Application/") else { return text }
            return pattern.stringByReplacingMatches(
                in: text,
                range: NSRange(text.startIndex..., in: text),
                withTemplate: replacement
            )
        }
        func repairFile(_ url: URL) -> Bool {
            guard let text = try? String(contentsOf: url, encoding: .utf8) else { return true }
            let repaired = repair(text)
            if repaired != text {
                // Tried again at the next launch if the file cannot be written.
                return (try? repaired.write(to: url, atomically: true, encoding: .utf8)) != nil
            }
            return true
        }
        for (key, value) in defaults.persistentDomain(forName: domain) ?? [:] {
            guard let text = value as? String else { continue }
            let repaired = repair(text)
            if repaired != text { defaults.set(repaired, forKey: key) }
        }
        guard repairFile(boardsFile) else { return }
        let resolvedBoardsDirectory = boardsDirectory
            ?? boardsFile.deletingLastPathComponent().appendingPathComponent("boards", isDirectory: true)
        if let boardFiles = try? FileManager.default.contentsOfDirectory(
            at: resolvedBoardsDirectory,
            includingPropertiesForKeys: nil,
            options: [.skipsHiddenFiles]
        ) {
            for file in boardFiles where file.pathExtension == "json" {
                guard repairFile(file) else { return }
            }
        }
        defaults.set(documentsPath, forKey: lastDocumentsPathKey)
    }
}
