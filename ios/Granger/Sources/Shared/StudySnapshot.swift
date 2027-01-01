import SwiftUI

// GRA-209: the study widget's saved copy and its drawing, in both targets so the app writes it and a test can draw it.

/// The coming weeks, written by the app so the widget turns over at midnight without reading the plan (Android's
/// StudySnapshot).
struct StudySnapshot: Codable, Equatable {
    struct Day: Codable, Equatable {
        var epochDay: Int64
        var number: Int
        var done: Bool
        var passages: [String]
    }

    var title = ""
    var total = 0
    var needsBible = false
    var needsBooks = false
    var sequence = false
    var finished = false
    var days: [Day] = []

    static var fileURL: URL? { AppGroup.folder?.appendingPathComponent("study-widget.json") }

    static func load() -> StudySnapshot {
        guard let url = fileURL, let data = try? Data(contentsOf: url), let s = try? JSONDecoder().decode(StudySnapshot.self, from: data) else { return StudySnapshot() }
        return s
    }

    func save() {
        guard let url = StudySnapshot.fileURL, let data = try? JSONEncoder().encode(self) else { return }
        try? data.write(to: url, options: .atomic)
    }

    /// The widget's kind, for reloading its timelines.
    static let kind = "GrangerStudy"
    /// What a tap on the widget opens.
    static let link = URL(string: "granger://plan")!

    /// The day a moment falls on in this time zone, counted as the plan engine counts (days since 1970-01-01).
    static func epochDay(_ date: Date, timeZone: TimeZone = .current) -> Int64 {
        var local = Calendar(identifier: .gregorian)
        local.timeZone = timeZone
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(identifier: "UTC")!
        let day = utc.date(from: local.dateComponents([.year, .month, .day], from: date))!
        return Int64((day.timeIntervalSince1970 / 86400).rounded())
    }

    /// The timeline's moments: now, then each midnight for two weeks (WidgetKit asks again after the last).
    static func moments(from now: Date, timeZone: TimeZone = .current) -> [Date] {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        let start = calendar.startOfDay(for: now)
        return [now] + (1...14).compactMap { calendar.date(byAdding: .day, value: $0, to: start).map { calendar.startOfDay(for: $0) } }
    }
}

/// "Today's reading": the day's passages, or the next unit's (Android's StudyWidgetContent).
struct StudyWidgetContent: View {
    let snapshot: StudySnapshot
    let date: Date
    /// The medium size: up to six lines and a footer; the small one joins them in two.
    let tall: Bool

    private static let lines = 6
    private var ink: Color { Color(red: 0.16, green: 0.20, blue: 0.16) }
    private var quiet: Color { ink.opacity(0.7) }

    private var day: StudySnapshot.Day? {
        if snapshot.sequence { return snapshot.days.first }
        let today = StudySnapshot.epochDay(date)
        return snapshot.days.first { $0.epochDay == today }
    }

    private var heading: String { snapshot.sequence ? L("Your reading plan") : L("Today’s reading") }

    private var empty: String? {
        if snapshot.days.isEmpty && snapshot.title.isEmpty { return L("Choose a reading plan") }
        if snapshot.finished { return L("You have finished this plan.") }
        if day != nil { return nil }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .current
        let c = calendar.dateComponents([.month, .day], from: date)
        return c.month == 2 && c.day == 29 ? L("29 February: no reading today. A day to catch up.") : L("Open Granger to see today’s reading.")
    }

    private var needs: String? {
        if snapshot.needsBooks { return L("Needs its books. Tap to get them.") }
        return snapshot.needsBible ? L("Needs a Bible. Tap to get one.") : nil
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(alignment: .firstTextBaseline) {
                Text(verbatim: heading).font(.caption.weight(.semibold)).foregroundStyle(quiet).lineLimit(1)
                Spacer(minLength: 4)
                if let day, !snapshot.sequence, tall {
                    Text(verbatim: day.done ? "✓ " + L("Done") : date.formatted(date: .abbreviated, time: .omitted)).font(.caption).foregroundStyle(quiet).lineLimit(1)
                }
            }
            if let empty {
                Text(verbatim: empty).font(.footnote).foregroundStyle(ink)
                Spacer(minLength: 0)
            } else if let day {
                if tall {
                    let shown = day.passages.count > Self.lines ? Self.lines - 1 : day.passages.count
                    ForEach(Array(day.passages.prefix(shown).enumerated()), id: \.offset) { _, line in
                        Text(verbatim: line).font(.footnote).foregroundStyle(ink).lineLimit(1)
                    }
                    if day.passages.count > shown {
                        Text("\(day.passages.count - shown) more").font(.footnote).foregroundStyle(quiet)
                    }
                    Spacer(minLength: 0)
                    if let needs {
                        Text(verbatim: needs).font(.caption2).foregroundStyle(quiet).lineLimit(2)
                    } else {
                        footer(day).font(.caption2).foregroundStyle(quiet)
                    }
                } else {
                    Text(verbatim: needs ?? day.passages.joined(separator: " · ")).font(.footnote).foregroundStyle(ink).lineLimit(4)
                    Spacer(minLength: 0)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    private func footer(_ day: StudySnapshot.Day) -> Text {
        snapshot.sequence ? Text("Session \(day.number) of \(snapshot.total)") : Text("Day \(day.number) of \(snapshot.total)")
    }
}
