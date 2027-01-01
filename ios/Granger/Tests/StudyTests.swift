import SwiftUI
import XCTest
@testable import Granger

/// The study plans on the iPhone (GRA-209, GRA-219, GRA-232): the bundled files and the widget's saved copy.
final class StudyTests: XCTestCase {
    private var folder: URL { Bundle.main.resourceURL!.appendingPathComponent("studyplans") }

    /// Every plan is in the app, and so is the chapter table of every Bible and volume it can open.
    func testThePlanFilesAreBundled() throws {
        for id in ["mcheyne-1842", "granger-city-of-god", "granger-socrates", "granger-friendship", "granger-meditations"] {
            let data = try Data(contentsOf: folder.appendingPathComponent("plans/\(id).json"))
            let plan = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
            for requirement in try XCTUnwrap(plan["requirements"] as? [[String: Any]]) {
                let tables = requirement["kind"] as? String == "bible" ? "bibles" : "books"
                for accepted in try XCTUnwrap(requirement["accepts"] as? [String]) {
                    let file = folder.appendingPathComponent("\(tables)/\(accepted).json")
                    XCTAssertTrue(FileManager.default.fileExists(atPath: file.path), "\(tables)/\(accepted).json")
                }
            }
        }
    }

    func testTheWidgetTurnsOverAtEachMidnight() throws {
        let zone = try XCTUnwrap(TimeZone(identifier: "America/Chicago"))
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let evening = try XCTUnwrap(calendar.date(from: DateComponents(year: 2026, month: 12, day: 31, hour: 18)))
        let moments = StudySnapshot.moments(from: evening, timeZone: zone)
        XCTAssertEqual(moments.count, 15)
        XCTAssertEqual(moments[0], evening)
        XCTAssertEqual(calendar.dateComponents([.year, .month, .day, .hour], from: moments[1]), DateComponents(year: 2027, month: 1, day: 1, hour: 0))
        XCTAssertEqual(StudySnapshot.epochDay(moments[1], timeZone: zone), StudySnapshot.epochDay(evening, timeZone: zone) + 1)
    }

    /// The widget's face in each of its states, drawn to PNGs when GRANGER_SHOTS is set.
    @MainActor func testTheWidgetDraws() throws {
        let now = Date()
        let today = StudySnapshot.epochDay(now, timeZone: .current)
        let passages = ["Genesis 1", "Matthew 1", "Ezra 1", "Acts 1"]
        let dated = StudySnapshot(title: "M’Cheyne’s Calendar", total: 365,
                                  days: [StudySnapshot.Day(epochDay: today, number: 1, done: false, passages: passages)])
        var done = dated
        done.days[0].done = true
        var needs = dated
        needs.needsBible = true
        let finished = StudySnapshot(title: "Plato", total: 8, sequence: true, finished: true)
        let faces = [("none", StudySnapshot()), ("today", dated), ("done", done), ("needs-bible", needs), ("finished", finished)]
        for (name, snapshot) in faces {
            for tall in [false, true] {
                let view = StudyWidgetContent(snapshot: snapshot, date: now, tall: tall)
                    .padding(16).frame(width: 340, height: tall ? 170 : 150, alignment: .topLeading)
                    .background(Color(red: 0.96, green: 0.94, blue: 0.89))
                let renderer = ImageRenderer(content: view)
                renderer.scale = 2
                let image = try XCTUnwrap(renderer.uiImage, name)
                guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"], !dir.isEmpty else { continue }
                try FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
                try image.pngData()?.write(to: URL(fileURLWithPath: "\(dir)/widget-\(name)-\(tall ? "medium" : "small").png"))
            }
        }
    }
}
