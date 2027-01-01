import XCTest
@testable import Granger

/// Android's MovedRowsTest (GRA-074): a tap on a place where another row just was is not a tap on the new one.
final class MovedRowsTests: XCTestCase {
    private func rows(_ keys: [String]) -> [MovedRows.Row] {
        keys.enumerated().map { MovedRows.Row(key: $1, top: CGFloat($0) * 100, bottom: CGFloat($0 + 1) * 100) }
    }

    func testARowThatJustMovedUnderTheFingerIsNotOpened() {
        var moved = MovedRows()
        moved.shows(rows(["a", "b"]), at: 0)
        moved.shows(rows(["new", "a", "b"]), at: 10)
        XCTAssertTrue(moved.movedUnder(y: 50, rows: rows(["new", "a", "b"]), at: 10.1))
        XCTAssertTrue(moved.movedUnder(y: 150, rows: rows(["new", "a", "b"]), at: 10.1))
    }

    func testARowThatHasSettledOpens() {
        var moved = MovedRows()
        moved.shows(rows(["a", "b"]), at: 0)
        moved.shows(rows(["new", "a", "b"]), at: 10)
        XCTAssertFalse(moved.movedUnder(y: 50, rows: rows(["new", "a", "b"]), at: 10.5))
    }

    func testARowThatStayedOpensWhileOthersArriveBelow() {
        var moved = MovedRows()
        moved.shows(rows(["a"]), at: 0)
        moved.shows(rows(["a", "b"]), at: 10)
        XCTAssertFalse(moved.movedUnder(y: 50, rows: rows(["a", "b"]), at: 10.1))
        // A place where nothing was is not a surprise either: the tap was aimed at what is there.
        XCTAssertFalse(moved.movedUnder(y: 150, rows: rows(["a", "b"]), at: 10.1))
    }

    func testAScrollIsNotASurprise() {
        var moved = MovedRows()
        moved.shows(rows(["a", "b"]), at: 0)
        moved.scrolledTo(rows(["b", "c"]))
        XCTAssertFalse(moved.movedUnder(y: 50, rows: rows(["b", "c"]), at: 0.1))
    }
}
