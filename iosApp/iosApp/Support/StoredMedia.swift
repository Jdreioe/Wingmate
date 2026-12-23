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
        boardsFile: URL = StoredBoards.file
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
        for (key, value) in defaults.persistentDomain(forName: domain) ?? [:] {
            guard let text = value as? String else { continue }
            let repaired = repair(text)
            if repaired != text { defaults.set(repaired, forKey: key) }
        }
        if let text = try? String(contentsOf: boardsFile, encoding: .utf8) {
            let repaired = repair(text)
            if repaired != text {
                // Tried again at the next launch if the file cannot be written.
                guard (try? repaired.write(to: boardsFile, atomically: true, encoding: .utf8)) != nil else { return }
            }
        }
        defaults.set(documentsPath, forKey: lastDocumentsPathKey)
    }
}
