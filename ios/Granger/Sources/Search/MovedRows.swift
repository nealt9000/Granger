import SwiftUI

/// What each place in a list showed lately, to tell a tap meant for the row that was there from one for the row that is
/// (Android's `MovedRows`, GRA-074): a slower section lands above a row as it's being tapped.
struct MovedRows {
    struct Row: Equatable {
        let key: AnyHashable
        let top: CGFloat
        let bottom: CGFloat
    }

    /// About the time it takes to see a row move and hold back a tap already on its way.
    /// (`-debugMovedSettle <seconds>` holds it longer, so a UI test can tap inside it.)
    static let settle: TimeInterval = {
#if DEBUG
        let held = UserDefaults.standard.double(forKey: "debugMovedSettle")
        if held > 0 { return held }
#endif
        return 0.4
    }()

    private var last: [Row] = []
    private var past: [(rows: [Row], until: TimeInterval)] = []

    /// The list shows [rows] since [at].
    mutating func shows(_ rows: [Row], at: TimeInterval) {
        if rows == last { return }
        past.append((last, at))
        last = rows
        forget(at)
    }

    /// The list was scrolled to [rows]: the finger moved them, so nothing here is a surprise.
    mutating func scrolledTo(_ rows: [Row]) {
        past = []
        last = rows
    }

    /// Whether [rows], on screen at [at], have another row at [y] than was there less than `settle` ago.
    mutating func movedUnder(y: CGFloat, rows: [Row], at: TimeInterval) -> Bool {
        forget(at)
        guard let key = Self.key(rows, at: y) else { return false }
        return (past.map(\.rows) + [last]).contains { was in Self.key(was, at: y).map { $0 != key } ?? false }
    }

    private mutating func forget(_ at: TimeInterval) {
        while let first = past.first, at - first.until >= Self.settle { past.removeFirst() }
    }

    private static func key(_ rows: [Row], at y: CGFloat) -> AnyHashable? {
        rows.first { y >= $0.top && y < $0.bottom }?.key
    }
}

/// A list's rows as they stand on screen, for `MovedRows`. A tap is judged at the middle of the row it reached.
@MainActor
final class MovedRowsGuard {
    private var moved = MovedRows()
    private var frames: [AnyHashable: CGRect] = [:]
    /// The list is being scrolled by the finger (or coasting), and a moment after: its last frames are the scroll's too.
    private var scrolling = false

    private var rows: [MovedRows.Row] { frames.map { MovedRows.Row(key: $0.key, top: $0.value.minY, bottom: $0.value.maxY) }.sorted { $0.top < $1.top } }
    private var now: TimeInterval { ProcessInfo.processInfo.systemUptime }

    func place(_ key: AnyHashable, _ frame: CGRect?) {
        frames[key] = frame
        if scrolling { moved.scrolledTo(rows) } else { moved.shows(rows, at: now) }
    }

    func scroll(_ on: Bool) {
        scrolling = on
        moved.scrolledTo(rows)
    }

    /// Runs [open] unless the row [key] has just moved under the finger. VoiceOver's taps name their row, so they always
    /// open it.
    func tap(_ key: AnyHashable, _ open: () -> Void) {
        if !UIAccessibility.isVoiceOverRunning, let frame = frames[key], moved.movedUnder(y: frame.midY, rows: rows, at: now) { return }
        open()
    }
}

extension View {
    /// Tells [list] where this row stands, as [key].
    func movedRow(_ key: AnyHashable, _ list: MovedRowsGuard) -> some View {
        onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { list.place(key, $0) }
            .onDisappear { list.place(key, nil) }
    }
}
