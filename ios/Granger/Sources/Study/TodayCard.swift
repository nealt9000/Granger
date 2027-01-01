import GrangerCore
import SwiftUI

/// Home's Today card (GRA-209): the plan's passages for today, or an offer to choose a plan.
struct TodayCard: View {
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(\.openRoute) private var openRoute
    @State private var holder = StudyHolder()

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let core, let ui = holder.ui {
                if ui.active {
                    Button { openRoute(.plan(id: nil)) } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            HStack {
                                Text(verbatim: StudyWords.heading(ui.plan)).font(Spectral.medium(20, relativeTo: .title3)).foregroundStyle(palette.tertiary)
                                Spacer()
                                Image(systemName: "chevron.right").font(.footnote).foregroundStyle(palette.outline)
                            }
                            Text(verbatim: ui.plan.title).font(.subheadline).foregroundStyle(palette.onBackground)
                            if let day = ui.day {
                                Text(verbatim: StudyWords.dayLine(ui.plan, day)).font(.caption).foregroundStyle(palette.onSurfaceVariant)
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("today-header")
                    StudyTodayBody(ui: ui, core: core)
                    if !ui.missed.isEmpty {
                        Text("Earlier days not marked done: \(ui.missed.count)").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                            .accessibilityIdentifier("today-missed")
                    }
                } else {
                    Text("Reading plans").font(Spectral.medium(20, relativeTo: .title3)).foregroundStyle(palette.tertiary)
                        .accessibilityAddTraits(.isHeader)
                    Text("The Bible in a year, or a short plan at your own pace. On this phone only.")
                        .font(.subheadline).foregroundStyle(palette.onSurfaceVariant)
                    Button("Choose a plan") { openRoute(.plans) }.buttonStyle(.bordered).accessibilityIdentifier("today-choose")
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(palette.surfaceContainerLow, in: RoundedRectangle(cornerRadius: 14))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("today-card")
        .task { if let core { await holder.watch(core, planId: nil) } }
        .modifier(StudyCatalog(ui: holder.ui?.active == true ? holder.ui : nil, core: core))
    }
}
