import Foundation
import GrangerCore
import Observation
import WidgetKit

/// What a plan screen draws: the shared study model's state for one plan (nil: the one being read).
@MainActor @Observable
final class StudyHolder {
    private(set) var ui: StudyUi?

    func watch(_ core: Core, planId: String?) async {
        for await next in core.study.ui(planId: planId) { ui = next }
    }
}

/// Keeps the study widget's saved copy as the plan being read is (Android's keepWidget).
@MainActor
enum StudyWidgetPublisher {
    static func follow(_ core: Core) async {
        for await ui in core.study.ui(planId: nil) { publish(snapshot(core.study.shot(ui: ui))) }
    }

    static func snapshot(_ shot: StudyShot?) -> StudySnapshot {
        guard let shot else { return StudySnapshot() }
        return StudySnapshot(
            title: shot.title, total: Int(shot.total), needsBible: shot.needsBible, needsBooks: shot.needsBooks,
            sequence: shot.sequence, finished: shot.finished,
            days: shot.days.map { StudySnapshot.Day(epochDay: $0.epochDay, number: Int($0.number), done: $0.done, passages: $0.passages) })
    }

    private static func publish(_ snapshot: StudySnapshot) {
        guard snapshot != StudySnapshot.load() else { return }
        snapshot.save()
        WidgetCenter.shared.reloadTimelines(ofKind: StudySnapshot.kind)
    }
}

/// The words the card and the plan page share (Android's StudyScreens).
enum StudyWords {
    static func bibleName(_ id: String?) -> String {
        switch id {
        case "gc-berean-standard-bible": L("Berean Standard Bible")
        case "gc-king-james-bible": L("King James Bible")
        default: L("World English Bible")
        }
    }

    static func heading(_ plan: StudyPlan) -> String { plan.sequence ? L("Your reading plan") : L("Today’s reading") }

    static func dayLine(_ plan: StudyPlan, _ day: PlanDay) -> String {
        let number = Int(day.index) + 1, total = plan.units.count
        return plan.sequence
            ? L("Session \(number) of \(total)") + " · " + day.unit.title
            : L("Day \(number) of \(total)") + " · " + day.date.medium()
    }

    static func length(_ plan: StudyPlan) -> String {
        let count = plan.units.count
        return plan.sequence ? L("\(count) sessions") : L("365 days")
    }
}
