import GrangerCore
import SwiftUI

/// Every bundled plan, the one being read marked.
struct PlansScreen: View {
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(\.openRoute) private var openRoute
    @State private var activeId: String?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(core?.study.plans ?? [], id: \.id) { plan in
                    Button { openRoute(.plan(id: plan.id)) } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(verbatim: plan.title).font(Spectral.medium(19)).foregroundStyle(palette.onBackground)
                            Text(verbatim: (plan.id == activeId ? L("Reading now") + " · " : "") + StudyWords.length(plan))
                                .font(.footnote).foregroundStyle(plan.id == activeId ? palette.primary : palette.onSurfaceVariant)
                            Text(verbatim: plan.throughLine).font(.subheadline).foregroundStyle(palette.onSurfaceVariant)
                        }
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.vertical, 12)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("plan-row-\(plan.id)")
                    Divider()
                }
            }
            .padding(.horizontal, 16)
        }
        .accessibilityIdentifier("plans-page")
        .background(palette.background)
        .navigationTitle("Reading plans")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { activeId = core?.study.activeId }
    }
}

/// One plan's page: start or take it up, today's reading, missed days or all sessions, the source.
struct PlanScreen: View {
    let planId: String?
    @Environment(\.core) private var core
    @State private var resolved: String?
    @State private var looked = false

    var body: some View {
        // A stack, not a Group: an empty Group never appears, so nothing would be looked up.
        ZStack {
            if let core, looked {
                if let resolved { PlanPage(planId: resolved, core: core) } else { PlansScreen() }
            }
        }
        // Once, so stopping the plan on its own page leaves that page up.
        .onAppear {
            if !looked { resolved = planId ?? core?.study.activeId; looked = true }
        }
    }
}

private struct PlanPage: View {
    let planId: String
    let core: Core
    @Environment(\.palette) private var palette
    @Environment(\.openRoute) private var openRoute
    @State private var holder = StudyHolder()
    @State private var expanded: Set<String> = []

    var body: some View {
        ScrollView {
            if let ui = holder.ui {
                VStack(alignment: .leading, spacing: 12) {
                    header(ui)
                    starts(ui)
                    Divider()
                    if !ui.plan.sequence {
                        Text("Today’s reading").font(Spectral.medium(20, relativeTo: .title3)).foregroundStyle(palette.tertiary)
                            .accessibilityAddTraits(.isHeader)
                    }
                    if let day = ui.day {
                        Text(verbatim: StudyWords.dayLine(ui.plan, day)).font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    }
                    StudyTodayBody(ui: ui, core: core)
                    if ui.plan.sequence { sessions(ui) } else if !ui.missed.isEmpty { missed(ui) }
                    Divider()
                    Text("Source: \(ui.plan.source) · \(ui.plan.rights)").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    Button("All plans") { openRoute(.plans) }.accessibilityIdentifier("plan-all")
                    if ui.active {
                        Button("Stop this plan", role: .destructive) { core.study.stop() }.accessibilityIdentifier("plan-stop")
                        Text("Your progress is kept.").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .accessibilityIdentifier("plan-page")
        .background(palette.background)
        .navigationTitle(holder.ui.map { StudyWords.heading($0.plan) } ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .task { await holder.watch(core, planId: planId) }
        .modifier(StudyCatalog(ui: holder.ui, core: core))
    }

    @ViewBuilder private func header(_ ui: StudyUi) -> some View {
        let plan = ui.plan
        Text(verbatim: plan.title).font(Spectral.semibold(26, relativeTo: .title2)).foregroundStyle(palette.onBackground)
            .accessibilityAddTraits(.isHeader)
        if !plan.credit.isEmpty && !plan.author.isEmpty { Text("By \(plan.author)").font(.subheadline) }
        Text(verbatim: (plan.credit.isEmpty ? L("By \(plan.author)") : plan.credit) + " · " + StudyWords.length(plan))
            .font(.subheadline).foregroundStyle(palette.onSurfaceVariant)
        if !plan.context.isEmpty { Text(verbatim: plan.context).font(.body).accessibilityIdentifier("plan-context") }
        if !plan.throughLine.isEmpty { Text(verbatim: plan.throughLine).font(Spectral.italic(17)) }
        needs(ui)
    }

    @ViewBuilder private func needs(_ ui: StudyUi) -> some View {
        let titles = ui.plan.requirements.filter { $0.kind == "book" }.map(\.title).joined(separator: "; ")
        Group {
            if !titles.isEmpty && (ui.bible.missing || ui.books.contains(where: \.missing)) {
                if ui.bible.needed {
                    Text("Needs: \(titles); and a Bible (World English, Berean or King James)")
                } else {
                    Text("Needs: \(titles)")
                }
            } else if ui.bible.missing {
                Text("Needs: a Bible (World English, Berean or King James)")
            } else if ui.bible.needed {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Opens in \(ui.bible.useTitle)")
                    if let suggest = ui.bible.suggestId { Text("This plan was written for the \(StudyWords.bibleName(suggest)).") }
                }
            }
        }
        .font(.footnote).foregroundStyle(palette.onSurfaceVariant)
    }

    @ViewBuilder private func starts(_ ui: StudyUi) -> some View {
        let begun = ui.plan.sequence && !ui.doneIds.isEmpty
        if !ui.active {
            Button(ui.plan.sequence ? (begun ? L("Continue where you left off") : L("Start this plan")) : L("Start with today’s date")) {
                core.study.start(planId: planId, fromDayOne: false)
            }
            .buttonStyle(.borderedProminent).accessibilityIdentifier("plan-start")
            if !ui.plan.sequence || begun {
                Button(ui.plan.sequence ? L("Start again from the beginning") : L("Start from day 1")) {
                    core.study.start(planId: planId, fromDayOne: true)
                }
                .buttonStyle(.bordered).accessibilityIdentifier("plan-start-one")
            }
        } else if ui.plan.sequence && ui.day == nil {
            Button("Start again from the beginning") { core.study.start(planId: planId, fromDayOne: true) }
                .buttonStyle(.bordered).accessibilityIdentifier("plan-restart")
        }
    }

    @ViewBuilder private func sessions(_ ui: StudyUi) -> some View {
        Divider()
        Text("All sessions").font(Spectral.medium(20, relativeTo: .title3)).foregroundStyle(palette.tertiary)
            .accessibilityAddTraits(.isHeader)
        ForEach(Array(ui.plan.units.enumerated()), id: \.element.id) { index, unit in
            let done = ui.doneIds.contains(unit.id)
            Button {
                if expanded.contains(unit.id) { expanded.remove(unit.id) } else { expanded.insert(unit.id) }
            } label: {
                HStack {
                    Text(verbatim: "\(index + 1). \(unit.title)").font(Spectral.regular(17)).foregroundStyle(palette.onBackground)
                        .multilineTextAlignment(.leading)
                    Spacer()
                    if done { Image(systemName: "checkmark").foregroundStyle(palette.primary).accessibilityLabel("Done") }
                    Image(systemName: expanded.contains(unit.id) ? "chevron.up" : "chevron.down").font(.footnote).foregroundStyle(palette.outline)
                }
                .padding(.vertical, 6)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("unit-\(unit.id)")
            if expanded.contains(unit.id) {
                VStack(alignment: .leading, spacing: 6) {
                    StudyUnitNotes(unit: unit)
                    StudyPassages(ui: ui, passages: unit.passages, core: core)
                    if ui.active {
                        Button(done ? L("Undo") : L("Done")) { core.study.setDone(unitId: unit.id, done: !done) }
                            .buttonStyle(.bordered).accessibilityIdentifier("unit-mark")
                    }
                }
                .padding(.leading, 12)
            }
        }
    }

    @ViewBuilder private func missed(_ ui: StudyUi) -> some View {
        Divider()
        Text("Earlier days").font(Spectral.medium(20, relativeTo: .title3)).foregroundStyle(palette.tertiary)
            .accessibilityAddTraits(.isHeader)
        Button("Shift the plan to today") { core.study.shiftToToday() }.buttonStyle(.bordered).accessibilityIdentifier("plan-shift")
        ForEach(ui.missed.suffix(7).reversed(), id: \.date.epochDay) { day in
            HStack(alignment: .firstTextBaseline) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: day.date.medium()).font(.subheadline.weight(.semibold))
                    Text(verbatim: day.unit.passages.map { core.study.words(passage: $0) }.joined(separator: ", "))
                        .font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                }
                Spacer()
                Button("Done") { core.study.setDone(unitId: day.unit.id, done: true) }.buttonStyle(.bordered)
            }
            .padding(.vertical, 4)
        }
        if ui.missed.count > 7 {
            Text("More missed days: \(ui.missed.count - 7)").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
        }
    }
}
