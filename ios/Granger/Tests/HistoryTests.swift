import GrangerCoreKit
import XCTest
@testable import Granger

/// GRA-239: what History and Saved list (Android's HistoryViewModel), through the iPhone's shared model.
final class HistoryTests: XCTestCase {
    private struct Never: Error {}

    private func wait(_ model: IosHistory, _ why: String, _ done: @escaping (HistoryUi) -> Bool) async throws -> HistoryUi {
        let found = expectation(description: why)
        let task = Task { () -> HistoryUi? in
            for await ui in model.ui {
                if let ui, done(ui) { found.fulfill(); return ui }
            }
            return nil
        }
        await fulfillment(of: [found], timeout: 20)
        task.cancel()
        guard let ui = await task.value else { throw Never() }
        return ui
    }

    func testOnlineAndRemovedPagesInHistoryAndSaved() async throws {
        let core = try XCTUnwrap(Core.shared, "the host app's core")
        let tag = String(UUID().uuidString.prefix(6))
        let wikipedia = core.pack(for: "en")
        try await core.library.clearHistory()
        try await core.library.pageOpened(packId: wikipedia, path: "Moon_\(tag)", title: "Moon \(tag)")
        try await core.library.pageOpened(packId: "gone_\(tag)", path: "A/Gone", title: "Gone \(tag)")
        try await core.library.setSaved(packId: wikipedia, path: "Moon_\(tag)", title: "Moon \(tag)", saved: true)
        let model = core.library.history()

        var ui = try await wait(model, "both pages") { $0.history.count == 2 }
        XCTAssertEqual(ui.history.map(\.title), ["Gone \(tag)", "Moon \(tag)"], "newest first")
        XCTAssertFalse(ui.history[0].available, "its pack isn't here")
        XCTAssertNil(ui.history[0].source)
        XCTAssertTrue(ui.history[1].available, "Wikipedia read online counts")
        XCTAssertNotNil(ui.history[1].source)
        XCTAssertTrue(ui.saved.contains { $0.title == "Moon \(tag)" }, "starred")
        let continuing = try await core.library.packPages()
        XCTAssertFalse(continuing.contains { $0.title == "Moon \(tag)" }, "online reads aren't a pack's Continue")

        model.setFilter(text: "moon \(tag)")
        ui = try await wait(model, "filtered by title") { $0.history.count == 1 }
        XCTAssertEqual(ui.history[0].title, "Moon \(tag)")
        XCTAssertTrue(ui.saved.contains { $0.title == "Moon \(tag)" }, "the filter is History's alone")
        model.setFilter(text: "")

        try await core.library.clearHistory()
        ui = try await wait(model, "cleared") { $0.history.isEmpty }
        XCTAssertTrue(ui.saved.contains { $0.title == "Moon \(tag)" }, "Clear history keeps what's saved")
        try await core.library.setSaved(packId: wikipedia, path: "Moon_\(tag)", title: "Moon \(tag)", saved: false)
        _ = try await wait(model, "unsaved") { !$0.saved.contains { $0.title == "Moon \(tag)" } }
    }
}
