import SwiftUI
import WidgetKit

/// The study widget (GRA-209): one entry a day, so it turns over at midnight with the app closed.
struct StudyWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: StudySnapshot.kind, provider: StudyProvider()) { entry in
            StudyWidgetEntryView(entry: entry)
        }
        .configurationDisplayName("Today’s reading")
        .description("The passages your reading plan has for today.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

struct StudyEntry: TimelineEntry {
    let date: Date
    let snapshot: StudySnapshot
}

struct StudyProvider: TimelineProvider {
    func placeholder(in context: Context) -> StudyEntry { StudyEntry(date: Date(), snapshot: StudySnapshot()) }

    func getSnapshot(in context: Context, completion: @escaping (StudyEntry) -> Void) {
        completion(StudyEntry(date: Date(), snapshot: StudySnapshot.load()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<StudyEntry>) -> Void) {
        let snapshot = StudySnapshot.load()
        let entries = StudySnapshot.moments(from: Date()).map { StudyEntry(date: $0, snapshot: snapshot) }
        completion(Timeline(entries: entries, policy: .atEnd))
    }
}

private struct StudyWidgetEntryView: View {
    let entry: StudyEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        StudyWidgetContent(snapshot: entry.snapshot, date: entry.date, tall: family != .systemSmall)
            .widgetURL(StudySnapshot.link)
            .containerBackground(Color(red: 0.96, green: 0.94, blue: 0.89), for: .widget)
    }
}
