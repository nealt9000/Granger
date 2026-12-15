import GrangerCoreKit
import SwiftUI

/// A shelf's ink as the Field kit's colour (Android's ShelfTint.color): the same in Field and Night, as a cover is.
extension ShelfTint {
    var color: Color {
        switch self {
        case .rust: Color(argb: 0xFF962E19)
        case .brass: Color(argb: 0xFFA87B52)
        case .leather: Color(argb: 0xFF5B3322)
        case .dusk: Color(argb: 0xFF354059)
        case .gunmetal: Color(argb: 0xFF24292A)
        case .enamel: Color(argb: 0xFF2E4A45)
        case .stone: Color(argb: 0xFF77706A)
        case .umber: Color(argb: 0xFF8A4F1C)
        case .bark: Color(argb: 0xFF5A3A1C)
        case .phosphor: Color(argb: 0xFF91C4BA)
        }
    }
}

/// Library's shelves (Plan LB, Android's ShelfTiles): "Shelves" with how many packs they hold, then a tile per shelf, two
/// across, in the website's order: its name, its card line and its count, its ink along the top. A tap opens the shelf.
struct ShelfTilesView: View {
    let cards: [ShelfCard]
    @Environment(\.palette) private var palette
    /// The tallest tile's natural height (walkthrough 1): every tile takes it, so a two-line name doesn't make one row
    /// taller than another; a larger text size grows them all together.
    @State private var tileHeight: CGFloat = 0

    var body: some View {
        if !cards.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .firstTextBaseline) {
                    Eyebrow(text: L("Shelves")).accessibilityAddTraits(.isHeader)
                    Spacer()
                    let total = cards.reduce(0) { $0 + Int($1.packs) }
                    Text(L("\(total.formatted()) packs, plus Granger's books")).font(.caption).foregroundStyle(palette.onSurfaceVariant)
                }
                // A Grid, not a lazy one: every tile is measured at once, so the tallest is known before any scrolls in.
                Grid(horizontalSpacing: 8, verticalSpacing: 8) {
                    ForEach(Array(stride(from: 0, to: cards.count, by: 2)), id: \.self) { i in
                        GridRow {
                            tile(cards[i])
                            if i + 1 < cards.count { tile(cards[i + 1]) } else { Color.clear.gridCellUnsizedAxes([.horizontal, .vertical]) }
                        }
                    }
                }
                .onPreferenceChange(TileHeightKey.self) { tileHeight = $0 }
            }
            .padding(.horizontal, 16).padding(.top, 18)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("lb-tiles")
        }
    }

    private func tile(_ card: ShelfCard) -> some View {
        NavigationLink(value: Route.shelf(id: card.shelf.id)) {
            words(card, spacer: true)
            .frame(maxWidth: .infinity, minHeight: max(76, tileHeight), alignment: .topLeading)
            // Its natural height, measured on a hidden copy that ignores the height it's given.
            .background(alignment: .topLeading) {
                words(card, spacer: false).frame(maxWidth: .infinity, alignment: .leading).fixedSize(horizontal: false, vertical: true)
                    .hidden().accessibilityHidden(true)
                    .background(GeometryReader { g in Color.clear.preference(key: TileHeightKey.self, value: g.size.height) })
            }
            .padding(.horizontal, 10).padding(.top, 13).padding(.bottom, 9)
            .background(palette.surfaceContainerLowest)
            .overlay(alignment: .top) { card.shelf.tint.color.frame(height: 3) }
            .clipShape(RoundedRectangle(cornerRadius: 10))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("lb-tile-\(card.shelf.id)")
    }

    @ViewBuilder private func words(_ card: ShelfCard, spacer: Bool) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(card.shelf.title.words).font(.subheadline.weight(.semibold)).foregroundStyle(palette.onSurface)
                .multilineTextAlignment(.leading)
            Text(card.shelf.card.words).font(Spectral.italic(13)).foregroundStyle(palette.onSurfaceVariant).multilineTextAlignment(.leading)
            // The measured copy keeps the spacer's place (and the stack's spacing around it) at no height.
            if spacer { Spacer(minLength: 0) } else { Color.clear.frame(height: 0) }
            Text(card.line.words).font(.caption2).foregroundStyle(palette.onSurfaceVariant)
            // Plan LB2: what's kept here from this shelf.
            if card.here > 0 { Text(L("\(Int(card.here)) here")).font(.caption2.weight(.semibold)).foregroundStyle(palette.primary) }
        }
    }
}

/// The tallest shelf tile's natural height (walkthrough 1).
private struct TileHeightKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
}

/// A shelf (Plan LB, Android's ShelfScreen over the same SourceViewModel in its shelf mode): its name, card line and
/// lead; Granger's own first (its reading editions, with what a reading edition is, and Granger's books on it); then its
/// packs, featured first, each with its line, its size and whether it's kept. A pack opens to browse before anything is
/// kept: its collection online when it's a book pack, else a sheet to look through it online or keep it whole.
struct ShelfScreen: View {
    let shelfId: String
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(\.openRoute) private var openRoute
    @Environment(\.openURL) private var openURL
    @State private var holder = SourceHolder()
    @State private var sheet: ItemRow?
    @State private var reading: String?
    @State private var readFailed = false

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                if let core {
                    head(core.library.shelfDef(id: shelfId))
                }
                if let ui = holder.ui, let model = holder.model {
                    content(ui, model)
                } else {
                    ProgressView().frame(maxWidth: .infinity).padding(32)
                }
            }
            .padding(.bottom, 24)
        }
        .background(palette.background)
        .navigationTitle("")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            guard let core else { return }
            holder.start { core.library.shelfSource(shelf: shelfId) }
            holder.model?.refreshVolumes()
        }
        .sheet(item: $sheet) { row in
            PackSheet(row: row, onKeep: { holder.model?.get(itemId: row.id) }, onOpen: { open(row) })
                .presentationDetents([.medium, .large])
        }
        .alert(sizeCheckTitle, isPresented: Binding(get: { holder.ui?.sizeCheck != nil }, set: { if !$0 { holder.model?.dismissSizeCheck() } })) {
            if let check = holder.ui?.sizeCheck {
                if check.sizeBytes < check.freeBytes { Button("Get it") { holder.model?.confirmGet(itemId: check.itemId) } }
                if let smaller = check.smaller { Button("Get \(smaller.label.words) · \(QueueWords.bytes(smaller.sizeBytes))") { holder.model?.chooseFlavour(itemId: smaller.id); holder.model?.confirmGet(itemId: smaller.id) } }
                Button("Not now", role: .cancel) { holder.model?.dismissSizeCheck() }
            }
        } message: {
            if let check = holder.ui?.sizeCheck {
                Text(check.sizeBytes >= check.freeBytes
                     ? L("You have \(QueueWords.bytes(check.freeBytes)) free on this iPhone. That isn't enough room for it.")
                     : L("You have \(QueueWords.bytes(check.freeBytes)) free on this iPhone."))
            }
        }
        .alert(BkWords.couldntOpen, isPresented: $readFailed) { Button("OK", role: .cancel) {} }
    }

    private var sizeCheckTitle: String {
        guard let c = holder.ui?.sizeCheck else { return "" }
        return L("\(c.title) is \(QueueWords.bytes(c.sizeBytes))")
    }

    private func head(_ shelf: ShelfDef) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(shelf.title.words).font(Spectral.semibold(26)).foregroundStyle(palette.onSurface).accessibilityAddTraits(.isHeader)
            Text(shelf.card.words).font(Spectral.italic(16)).foregroundStyle(palette.onSurfaceVariant).padding(.top, 4)
            Text("\(shelf.blurb.words) \(L("Open anything to read it online first; keep what you want on the phone."))")
                .font(.footnote).foregroundStyle(palette.onSurfaceVariant).padding(.top, 8)
            Divider().overlay(palette.outlineVariant).padding(.top, 12)
        }
        .padding(.horizontal, 16)
        .accessibilityIdentifier("lb-shelf-head")
    }

    @ViewBuilder private func content(_ ui: SourceUi, _ model: SourceViewModel) -> some View {
        if !ui.editions.isEmpty { editions(ui.editions) }
        if !ui.grangerOwn.isEmpty {
            Eyebrow(text: L("Granger's books")).padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 4)
            ForEach(ui.grangerOwn, id: \.id) { row in
                Button {
                    // Plan LB2: a book set on its subject's shelf opens its own screen.
                    if let set = row.opensSet { openRoute(.source(scope: CatalogScope.bookSet.name, domain: nil, family: nil, bookSet: set)) }
                    else if let s = row.opensScope { openRoute(.source(scope: s.name, domain: nil, family: nil, bookSet: nil)) }
                } label: {
                    line(row.title, row.meta?.words ?? "", trailing: row.status.isKept ? L("Kept") : L("Open"), look: row.status.isKept ? .kept : .quiet)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("lb-pack-\(row.id)")
            }
        }
        if ui.languageChip {
            Toggle(L("All languages"), isOn: Binding(get: { ui.allLanguages }, set: { model.setAllLanguages(on: $0) }))
                .toggleStyle(.button).padding(.horizontal, 16).padding(.top, 8)
        }
        if let section = ui.sections.first(where: { $0.title == SourceViewModel.companion.SHELF_PACKS }) {
            Eyebrow(text: L("Packs · \(Int(section.total))")).padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 4)
            ForEach(section.rows, id: \.id) { row in packRow(row) }
            if section.rows.count < Int(section.total) || section.foldable {
                let folded = section.rows.count < Int(section.total)
                Button(folded ? L("Show all \(Int(section.total)) packs") : L("Show fewer packs")) { model.toggleSection(title: section.title) }
                    .padding(.horizontal, 16).padding(.vertical, 10)
                    .accessibilityIdentifier("lb-show-all")
            }
        } else if !ui.loading && ui.editions.isEmpty && ui.grangerOwn.isEmpty {
            Text("Nothing on this shelf in your library's languages.").foregroundStyle(palette.onSurfaceVariant).padding(16)
        }
        if ui.loading { ProgressView().frame(maxWidth: .infinity).padding(32) }
    }

    /// The shelf's reading editions, two across, with what a reading edition is under them (call 4, G6).
    private func editions(_ rows: [ItemRow]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Eyebrow(text: L("Granger reading editions"))
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                ForEach(rows, id: \.id) { e in
                    Button { readEdition(e) } label: {
                        HStack(alignment: .top, spacing: 8) {
                            Text(e.title).font(Spectral.regular(8)).foregroundStyle(Color(argb: 0xFFEFE4D0)).padding(4)
                                .frame(width: 38, height: 54, alignment: .topLeading).background(Color(argb: 0xFF2E4A45))
                                .clipShape(RoundedRectangle(cornerRadius: 3)).accessibilityHidden(true)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(e.title).font(.footnote.weight(.semibold)).foregroundStyle(palette.onSurface).lineLimit(3).multilineTextAlignment(.leading)
                                if let meta = e.meta?.words { Text(meta).font(.caption2).foregroundStyle(palette.onSurfaceVariant).lineLimit(2) }
                            }
                            Spacer(minLength: 0)
                        }
                        .padding(8).frame(maxWidth: .infinity, alignment: .leading)
                        .background(palette.surfaceContainerLowest, in: RoundedRectangle(cornerRadius: 10))
                    }
                    .buttonStyle(.plain)
                    .disabled(reading != nil)
                    .accessibilityIdentifier("lb-edition-\(e.id)")
                }
            }
            Text("A reading edition is a whole manual rebuilt by Granger to read on a phone: chapters, contents, pictures sized to the screen, tables checked against the print.")
                .font(.caption).foregroundStyle(palette.onSurfaceVariant)
        }
        .padding(.horizontal, 16).padding(.top, 12)
    }

    private func readEdition(_ e: ItemRow) {
        if let book = e.bookId { openRoute(.book(id: book)); return }
        guard let core else { return }
        reading = e.id
        Task {
            let id = try? await core.library.readWithoutKeeping(itemId: e.id)
            reading = nil
            if let id { openRoute(.book(id: id)) } else { readFailed = true }
        }
    }

    private func packRow(_ row: ItemRow) -> some View {
        let browse = row.packId == nil && core?.library.canBrowseOnline(packEntryId: row.id) == true
        let big = LibraryShelves.shared.isVeryLarge(bytes: row.sizeBytes)
        // Neal 2026-12-15: whether a pack is on this phone reads at a glance down a long shelf (Android's ShelfPackRow).
        let (trailing, look): (String, TrailingLook) = {
            if row.opensFamily != nil { return (L("Open"), .quiet) }
            if row.status.isKept || row.packId != nil { return (L("Kept"), .kept) }
            if row.status.isComing { return (L("Coming"), .coming) }
            if browse || big { return (L("Browse"), browse && big ? .accent : .quiet) }
            return (L("Online"), .quiet)
        }()
        return Button {
            if let family = row.opensFamily { openRoute(.source(scope: CatalogScope.kiwix.name, domain: nil, family: family, bookSet: nil)) }
            else if row.packId != nil { open(row) }
            else if browse { openRoute(.remoteCollection(packId: row.id)) }
            else { sheet = row }
        } label: {
            line(row.title, lineOf(row), trailing: trailing, look: look)
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("lb-pack-\(row.id)")
    }

    /// "Plan ahead for disasters · 2.1 GB", "· very large" over the line; a family's own count.
    private func lineOf(_ row: ItemRow) -> String {
        if row.opensFamily != nil { return row.details.words }
        let description = row.description_.words.components(separatedBy: "\n").first ?? ""
        var parts: [String] = []
        if !description.isEmpty { parts.append(description) }
        if row.sizeBytes > 0 { parts.append(QueueWords.bytes(row.sizeBytes)) }
        if LibraryShelves.shared.isVeryLarge(bytes: row.sizeBytes) { parts.append(L("very large")) }
        return parts.joined(separator: " · ")
    }

    /// How a row's trailing word looks: Kept stands out, Coming in the accent colour, the rest quiet.
    private enum TrailingLook { case kept, coming, accent, quiet }

    private func line(_ title: String, _ sub: String, trailing: String, look: TrailingLook = .quiet) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.body.weight(.medium)).foregroundStyle(palette.onSurface).lineLimit(2).multilineTextAlignment(.leading)
                    if !sub.isEmpty { Text(sub).font(.caption).foregroundStyle(palette.onSurfaceVariant).lineLimit(1) }
                }
                Spacer()
                let color = look == .accent ? palette.tertiary : (look == .quiet ? palette.onSurfaceVariant : palette.primary)
                HStack(spacing: 4) {
                    if look == .kept { Image(systemName: "checkmark").font(.caption.weight(.bold)).accessibilityHidden(true) }
                    Text(trailing).font(.caption.weight(.semibold))
                }
                .foregroundStyle(color)
            }
            .padding(.horizontal, 16).padding(.vertical, 9).frame(minHeight: 56)
            .contentShape(Rectangle())
            Divider().overlay(palette.surfaceVariant).padding(.horizontal, 16)
        }
    }

    /// An installed pack: a book pack as its Library collection, any other at its main page (Android's openPackOrCollection).
    private func open(_ row: ItemRow) {
        guard let core, let pack = row.packId else { return }
        Task {
            if let id = try? await core.library.bookPackCollection(packId: pack) { openRoute(.collection(id: id)) }
            else if let path = core.library.archive(packId: pack)?.mainPath { openRoute(.packReader(pack: pack, path: path, fragment: nil)) }
        }
    }
}

/// A pack opened from a shelf without a collection to browse (Android's PackSheet): what it is, a look through it on
/// Kiwix's own pages in the browser, and Keep the whole pack with its size; over 10 GB that asks first with the free space.
struct PackSheet: View {
    let row: ItemRow
    let onKeep: () -> Void
    let onOpen: () -> Void
    @Environment(\.palette) private var palette
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text(row.title).font(Spectral.semibold(24)).foregroundStyle(palette.onSurface)
                Text(row.details.words).font(.caption).foregroundStyle(palette.onSurfaceVariant)
                let description = row.description_.words
                if !description.isEmpty { Text(description).font(.callout).foregroundStyle(palette.onSurface) }
                if LibraryShelves.shared.isVeryLarge(bytes: row.sizeBytes) {
                    Text(L("This pack is \(QueueWords.bytes(row.sizeBytes)), more than most phones hold. Browse it online and keep the books you want, one at a time."))
                        .font(.footnote).foregroundStyle(palette.onTertiaryContainer).padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(palette.tertiaryContainer, in: RoundedRectangle(cornerRadius: 10))
                }
                if let url = row.previewUrl.flatMap(URL.init(string:)) {
                    Button { openURL(url) } label: { Text("Look through it online").frame(maxWidth: .infinity) }
                        .buttonStyle(.bordered).accessibilityIdentifier("lb-sheet-look")
                }
                if row.packId != nil {
                    Button { dismiss(); onOpen() } label: { Text("Open").frame(maxWidth: .infinity) }
                        .buttonStyle(.borderedProminent).accessibilityIdentifier("lb-sheet-open")
                } else if row.status.isComing {
                    Text("Coming to this phone").foregroundStyle(palette.primary)
                } else {
                    Button { dismiss(); onKeep() } label: { Text(L("Keep the whole pack · \(QueueWords.bytes(row.sizeBytes))")).frame(maxWidth: .infinity) }
                        .buttonStyle(.borderedProminent).accessibilityIdentifier("lb-sheet-keep")
                }
            }
            .padding(20)
        }
        .background(palette.background)
    }
}

extension ItemRow: @retroactive Identifiable {}

private extension ItemStatus {
    var isKept: Bool {
        switch onEnum(of: self) {
        case .installed, .updateAvailable: true
        default: false
        }
    }

    var isComing: Bool {
        switch onEnum(of: self) {
        case .queued, .downloading: true
        default: false
        }
    }
}
