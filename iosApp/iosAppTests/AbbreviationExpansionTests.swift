import XCTest
import Shared
@testable import Wingmate

final class AbbreviationExpansionTests: XCTestCase {
    func testExpandAbbreviationOnBoundaryAndUndoPreservesOriginalText() {
        let entries = [
            Shared.AbbreviationEntry(shortcut: "ty", expansion: "Thank you"),
            Shared.AbbreviationEntry(shortcut: "omw", expansion: "On my way"),
        ]

        let result = TextEditingPolicy.shared.expandAbbreviationOnBoundary(
            text: "ty ",
            cursor: 3,
            abbreviations: entries
        )

        XCTAssertNotNil(result)
        XCTAssertEqual(result?.text, "Thank you ")
        XCTAssertEqual(result?.cursor, 10)
        XCTAssertEqual(result?.originalText, "ty ")
        XCTAssertEqual(result?.originalCursor, 3)
    }

    func testAbbreviationFacadeAddAndDeleteRoundTrip() async throws {
        let facade = IosDiBridge().abbreviationFacade()
        let added = try await facade.add(shortcut: "wingmatetest", expansion: "Hello world")
        XCTAssertTrue(added.contains { $0.shortcut == "wingmatetest" && $0.expansion == "Hello world" })

        let afterDelete = try await facade.delete(shortcut: "wingmatetest")
        XCTAssertFalse(afterDelete.contains { $0.shortcut == "wingmatetest" })
    }
}
