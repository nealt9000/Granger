import GrangerCore
import SwiftUI

/// The plan's passage (the framework has another `Passage`).
typealias StudyPassage = Passage_

/// Today's unit, shared by Home's card and the plan page: what to get, the passages, Done and Undo.
struct StudyTodayBody: View {
    let ui: StudyUi
    let core: Core
    @Environment(\.palette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if ui.bible.missing { StudyGetBible(ui: ui, core: core) }
            if ui.books.contains(where: \.missing) { StudyGetBooks(books: ui.books.filter(\.missing), core: core) }
            if let day = ui.day {
                StudyUnitNotes(unit: day.unit)
                StudyPassages(ui: ui, passages: day.unit.passages, core: core)
                if ui.active {
                    if day.done {
                        HStack(spacing: 8) {
                            Image(systemName: "checkmark").foregroundStyle(palette.primary)
                            Text("Done for today").font(.subheadline)
                            Spacer()
                            Button("Undo") { core.study.setDone(unitId: day.unit.id, done: false) }.accessibilityIdentifier("today-undo")
                        }
                    } else {
                        Button("Done") { core.study.setDone(unitId: day.unit.id, done: true) }
                            .buttonStyle(.borderedProminent).accessibilityIdentifier("today-done")
                    }
                }
            } else {
                Text(ui.plan.sequence ? L("You have finished this plan.") : L("29 February: no reading today. A day to catch up."))
                    .font(.subheadline)
            }
            // At your own pace the next session takes the place of the one just marked: Undo stays for the day.
            if ui.plan.sequence, let last = ui.lastDone, ui.progress?.done[last.id]?.int64Value == ui.today.epochDay {
                HStack {
                    Text("Done: \(last.title)").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    Spacer()
                    Button("Undo") { core.study.setDone(unitId: last.id, done: false) }.accessibilityIdentifier("today-undo")
                }
            }
        }
    }
}

/// What the unit is for, and what to say plainly before reading it.
struct StudyUnitNotes: View {
    let unit: PlanUnit
    @Environment(\.palette) private var palette

    var body: some View {
        if !unit.note.isEmpty { Text(verbatim: unit.note).font(.subheadline).foregroundStyle(palette.onSurfaceVariant) }
        if !unit.care.isEmpty {
            VStack(alignment: .leading, spacing: 4) {
                Text("Before you read").font(.footnote.weight(.semibold))
                ForEach(unit.care, id: \.self) { Text(verbatim: $0).font(.footnote) }
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 10))
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("unit-care")
        }
    }
}

struct StudyPassages: View {
    let ui: StudyUi
    let passages: [StudyPassage]
    let core: Core
    @Environment(\.palette) private var palette
    @Environment(\.openRoute) private var openRoute

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(passages.enumerated()), id: \.offset) { index, passage in
                if !passage.group.isEmpty && (index == 0 || passages[index - 1].group != passage.group) {
                    Text(verbatim: group(passage.group)).font(.footnote).foregroundStyle(palette.onSurfaceVariant).padding(.top, 6)
                        .accessibilityAddTraits(.isHeader)
                }
                let ready = ui.ready(passage: passage)
                Button { Task { await open(passage) } } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(verbatim: core.study.words(passage: passage)).font(Spectral.regular(18)).foregroundStyle(palette.onBackground)
                            if !passage.until.isEmpty {
                                Text("Ends with “\(passage.until)”").font(.caption).foregroundStyle(palette.onSurfaceVariant)
                            }
                        }
                        .multilineTextAlignment(.leading)
                        Spacer()
                        if ready { Image(systemName: "chevron.right").font(.footnote).foregroundStyle(palette.outline) }
                    }
                    .padding(.vertical, 8)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(!ready)
                .accessibilityIdentifier("passage-\(passage.bible ?? "\(passage.book):\(passage.target ?? "")")")
            }
        }
    }

    private func group(_ name: String) -> String {
        switch name {
        case "family": L("Family")
        case "secret": L("Private")
        default: name
        }
    }

    private func open(_ passage: StudyPassage) async {
        guard let place = try? await core.study.place(ui: ui, passage: passage) else { return }
        if let href = place.href {
            openRoute(.bookAt(id: place.bookId, passage: BookPassage(href: href, quote: place.highlight, before: place.before, progression: place.progression)))
        } else {
            openRoute(.book(id: place.bookId))
        }
    }
}

/// Puts catalog books in the download queue, once the catalog is here (Android's get).
@MainActor
private func studyGet(_ ids: [String], core: Core, library: LibraryModel) async -> Bool {
    if let catalog = await library.loadCatalog() { core.library.catalog = catalog }
    var all = true
    // Every one is asked for, even after a failure.
    for id in ids where !((try? await core.study.get(id: id))?.boolValue ?? false) { all = false }
    return all
}

private struct StudyGetBible: View {
    let ui: StudyUi
    let core: Core
    @Environment(\.palette) private var palette
    @Environment(LibraryModel.self) private var library
    @Environment(AppSettings.self) private var settings
    @State private var asked: Bool?

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(line).font(.subheadline)
            switch asked {
            case true?:
                Text("Added to Downloads.").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                if settings.localOnly { Text("Local only is on, so it will download when you turn it off.").font(.footnote).foregroundStyle(palette.onSurfaceVariant) }
            default:
                if let id = ui.bible.getId {
                    Button(L("Get \(StudyWords.bibleName(id))")) { Task { asked = await studyGet([id], core: core, library: library) } }
                        .buttonStyle(.bordered).accessibilityIdentifier("study-get-button")
                }
                if asked == false { Text("Couldn’t start the download. Look for the Bible in Browse.").font(.footnote) }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("study-get")
    }

    private var line: String {
        if let bytes = ui.bible.getBytes?.int64Value {
            return L("This plan needs a Bible (\(GrangerCoreEntry.shared.bytesText(bytes: bytes))).")
        }
        return L("This plan needs a Bible.")
    }
}

private struct StudyGetBooks: View {
    let books: [BookNeed]
    let core: Core
    @Environment(\.palette) private var palette
    @Environment(LibraryModel.self) private var library
    @Environment(AppSettings.self) private var settings
    @State private var asked: Bool?

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(line).font(.subheadline)
            switch asked {
            case true?:
                Text("Added to Downloads.").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                if settings.localOnly { Text("Local only is on, so it will download when you turn it off.").font(.footnote).foregroundStyle(palette.onSurfaceVariant) }
            default:
                Button(books.count == 1 ? L("Get the book") : L("Get the books")) {
                    Task { asked = await studyGet(books.compactMap(\.getId), core: core, library: library) }
                }
                .buttonStyle(.bordered).accessibilityIdentifier("study-get-books-button")
                if asked == false { Text("Couldn’t start the download. Look for the book in Browse.").font(.footnote) }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("study-get-books")
    }

    private var line: String {
        let titles = books.map(\.title).joined(separator: "; ")
        let bytes = books.compactMap { $0.getBytes?.int64Value }
        if bytes.count == books.count {
            return L("This plan reads from \(titles) (\(GrangerCoreEntry.shared.bytesText(bytes: bytes.reduce(0, +)))).")
        }
        return L("This plan reads from \(titles).")
    }
}

/// The catalog, loaded when something is still to be got, so its size can be shown.
struct StudyCatalog: ViewModifier {
    let ui: StudyUi?
    let core: Core?
    @Environment(LibraryModel.self) private var library

    func body(content: Content) -> some View {
        content.task(id: ui.map { $0.bible.missing || $0.books.contains(where: \.missing) } ?? false) {
            guard let ui, let core, ui.bible.missing || ui.books.contains(where: \.missing) else { return }
            if let catalog = await library.loadCatalog() {
                core.library.catalog = catalog
                core.study.refresh()
            }
        }
    }
}
