import XCTest
@testable import Wingmate

final class StoredMediaTests: XCTestCase {
    private let domain = "StoredMediaTests"
    private var defaults: UserDefaults!

    override func setUp() {
        defaults = UserDefaults(suiteName: domain)
        defaults.removePersistentDomain(forName: domain)
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: domain)
    }

    func testPhotosAndRecordingsFollowTheAppWhenIosMovesItsFolder() {
        let old = "/var/mobile/Containers/Data/Application/11111111-2222-3333-4444-555555555555/Documents"
        let new = "/private/var/mobile/Containers/Data/Application/AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE/Documents"
        defaults.set(
            #"[{"text":"Hi","imageUrl":"file://\#(old)/WingmateSymbols/a.png","recordingPath":"\#(old)/r.m4a"}]"#,
            forKey: "phrases_v1"
        )
        defaults.set("https://example.com/a.png", forKey: "other")
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let boardsFile = folder.appendingPathComponent("boards.json")
        let boardsDir = folder.appendingPathComponent("boards", isDirectory: true)
        let splitBoardFile = boardsDir.appendingPathComponent("page1.json")
        defer { try? FileManager.default.removeItem(at: folder) }
        XCTAssertNoThrow(try FileManager.default.createDirectory(at: boardsDir, withIntermediateDirectories: true))
        XCTAssertNoThrow(try #"[{"path":"\#(old)/b.png"}]"#.write(to: boardsFile, atomically: true, encoding: .utf8))
        XCTAssertNoThrow(try #"{"path":"\#(old)/c.png"}"#.write(to: splitBoardFile, atomically: true, encoding: .utf8))

        StoredMedia.repairPathsAfterUpdate(
            defaults: defaults, domain: domain, documentsPath: new, boardsFile: boardsFile
        )

        XCTAssertEqual(try? String(contentsOf: boardsFile, encoding: .utf8), #"[{"path":"\#(new)/b.png"}]"#)
        XCTAssertEqual(try? String(contentsOf: splitBoardFile, encoding: .utf8), #"{"path":"\#(new)/c.png"}"#)

        XCTAssertEqual(
            defaults.string(forKey: "phrases_v1"),
            #"[{"text":"Hi","imageUrl":"file://\#(new)/WingmateSymbols/a.png","recordingPath":"\#(new)/r.m4a"}]"#
        )
        XCTAssertEqual(defaults.string(forKey: "other"), "https://example.com/a.png")
    }

    func testPagesAndSettingsAreRecoveredFromPreferencesThatGrewTooLarge() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let preferences = folder.appendingPathComponent("old.plist")
        let boardsFile = folder.appendingPathComponent("wingmate/boards.json")
        let boards = String(repeating: "x", count: 4_200_000)
        try PropertyListSerialization.data(
            fromPropertyList: ["obf_boards_v1": boards, "obf_board_sets_v1": "[]", "use_system_tts": true],
            format: .binary, options: 0
        ).write(to: preferences)

        StoredBoards.recoverFromOversizedPreferences(
            defaults: defaults, domain: domain, preferencesFile: preferences, boardsFile: boardsFile
        )

        XCTAssertEqual(try String(contentsOf: boardsFile, encoding: .utf8), boards)
        XCTAssertNil(defaults.string(forKey: "obf_boards_v1"))
        XCTAssertEqual(defaults.string(forKey: "obf_board_sets_v1"), "[]")
        XCTAssertTrue(defaults.bool(forKey: "use_system_tts"))
    }

    func testRelativePathsAreInDocumentsAndFullPathsStay() {
        XCTAssertEqual(
            StoredMedia.url(for: "boardsets/a/sounds/b.mp3"),
            StoredMedia.documents.appendingPathComponent("boardsets/a/sounds/b.mp3")
        )
        XCTAssertEqual(StoredMedia.url(for: "/tmp/r.m4a").path, "/tmp/r.m4a")
    }
}
