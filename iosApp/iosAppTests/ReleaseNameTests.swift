import XCTest
@testable import Wingmate

final class ReleaseNameTests: XCTestCase {
    func testDatedVersionShowsAsReleaseName() {
        XCTAssertEqual(AboutSettingsView.releaseName("2026.12.23"), "v23-12-2026")
        XCTAssertEqual(AboutSettingsView.releaseName("2027.1.5"), "v05-01-2027")
    }

    func testOtherVersionsAreShownUnchanged() {
        XCTAssertEqual(AboutSettingsView.releaseName("1.12.0"), "1.12.0")
        XCTAssertEqual(AboutSettingsView.releaseName("—"), "—")
    }
}
