import GrangerCoreKit
import SwiftUI

/// Library's two sides under its title (Plan LB2, board B; Android's SideSwitch): On this phone | Get more.
struct LibrarySideSwitch: View {
    let side: LibrarySide
    let choose: (LibrarySide) -> Void

    var body: some View {
        Picker("Library", selection: Binding(get: { side }, set: { choose($0) })) {
            Text("On this phone").tag(LibrarySide.onPhone)
            Text("Get more").tag(LibrarySide.getMore)
        }
        .pickerStyle(.segmented)
        .padding(.horizontal, 16).padding(.vertical, 6)
        .accessibilityIdentifier("library-sides")
    }
}

/// Get more's last line (Plan LB2): today's Get more screen, everything by kind.
struct EverythingByKindLink: View {
    @Environment(\.palette) private var palette

    var body: some View {
        NavigationLink(value: Route.getMore) {
            VStack(alignment: .leading, spacing: 3) {
                Text("\(L("Everything by kind")) →").font(.body.weight(.medium)).foregroundStyle(palette.primary)
                Text("Books by kind, the full Kiwix list, voices and the rest").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    .multilineTextAlignment(.leading)
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.vertical, 14)
        }
        .buttonStyle(.plain)
        .padding(.top, 8)
        .accessibilityIdentifier("everything-by-kind")
    }
}

/// On this phone with nothing kept: where to start.
struct NothingKeptView: View {
    let getMore: () -> Void
    let importBooks: () -> Void
    @Environment(\.palette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Nothing is kept on this phone yet.").font(Spectral.medium(20)).foregroundStyle(palette.onSurface)
            Text("Browse the shelves in Get more: read online first, then keep what you want.").font(.callout).foregroundStyle(palette.onSurfaceVariant)
            Button("\(L("Get more")) →", action: getMore).accessibilityIdentifier("nothing-kept-get-more")
            Button("Import your own EPUB, PDF, TXT or Markdown books", action: importBooks).accessibilityIdentifier("library-import-own")
        }
        .padding(16)
        .accessibilityIdentifier("nothing-kept")
    }
}

/// Continue (Plan LB2 call 4; Android's ContinueRow): books and pack pages together, most recent first; the first large,
/// the next two small beside it, the rest in a row.
struct ContinueView: View {
    let items: [ContinueItem]
    let open: (ContinueItem) -> Void
    @Environment(\.palette) private var palette

    var body: some View {
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Eyebrow(text: L("Continue")).accessibilityAddTraits(.isHeader)
                HStack(alignment: .top, spacing: 12) {
                    // Keyed by its item, so the large tile never keeps an earlier item's state (its cover).
                    card(items[0], width: 150, large: true).id(items[0].key)
                    VStack(spacing: 12) { ForEach(items.dropFirst().prefix(2), id: \.key) { card($0, width: 92, large: false) } }
                }
                if items.count > 3 {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(alignment: .top, spacing: 10) { ForEach(items.dropFirst(3), id: \.key) { card($0, width: 72, large: false) } }
                    }
                }
            }
            .padding(.horizontal, 16).padding(.top, 12)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("library-continue")
        }
    }

    @ViewBuilder private func card(_ item: ContinueItem, width: CGFloat, large: Bool) -> some View {
        if let b = item as? ContinueItemBookItem {
            let percent = Int(b.progress * 100)
            Button { open(item) } label: {
                VStack(alignment: .leading, spacing: 4) {
                    BookCoverView(book: b.book)
                    ProgressView(value: Double(b.progress)).tint(palette.primary).scaleEffect(x: 1, y: 0.75)
                    if large {
                        Text(b.book.title).font(Spectral.regular(17)).lineLimit(2).foregroundStyle(palette.onSurface).multilineTextAlignment(.leading)
                        if !b.book.author.isEmpty { Text(b.book.author).font(.footnote).foregroundStyle(palette.onSurfaceVariant).lineLimit(1) }
                    }
                }
                .frame(width: width)
                .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(b.book.title), \(percent)% read")
            .accessibilityAddTraits(.isButton)
            .accessibilityIdentifier("reading-\(b.book.id)")
        } else if let p = item as? ContinueItemPage {
            Button { open(item) } label: {
                VStack(alignment: .leading, spacing: 4) {
                    // A page has no cover: a card in the shelf's paper with the pack's name over the page's title.
                    VStack(alignment: .leading, spacing: 4) {
                        Text(p.packTitle.uppercased()).font(.system(size: large ? 10 : 8, weight: .semibold)).tracking(0.6)
                            .foregroundStyle(palette.primary).lineLimit(2)
                        Text(p.title).font(Spectral.regular(large ? 18 : 11)).foregroundStyle(palette.onSurface)
                            .lineLimit(large ? 6 : 4).multilineTextAlignment(.leading)
                        Spacer(minLength: 0)
                    }
                    .padding(large ? 12 : 6)
                    .frame(width: width, height: width * 1.5, alignment: .topLeading)
                    .background(palette.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 4))
                    if large {
                        Text(p.title).font(Spectral.regular(17)).lineLimit(2).foregroundStyle(palette.onSurface).multilineTextAlignment(.leading)
                        Text(p.packTitle).font(.footnote).foregroundStyle(palette.onSurfaceVariant).lineLimit(1)
                    }
                }
                .frame(width: width)
                .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(L("\(p.title), in \(p.packTitle)"))
            .accessibilityAddTraits(.isButton)
            .accessibilityIdentifier("continue-page-\(p.packId)")
        }
    }
}

extension ContinueItem {
    /// Where Continue's item opens: a book at its place, a pack page in the reader where it was left.
    var route: Route? {
        if let b = self as? ContinueItemBookItem { return .book(id: b.book.id) }
        if let p = self as? ContinueItemPage { return .packReader(pack: p.packId, path: p.path, fragment: nil) }
        return nil
    }
}

/// By shelf (Plan LB2; Android's PhoneShelfTiles): a tile for each shelf where something's kept, in the shelves' order,
/// each with what's here in words and its size; the total size beside the heading. A tap opens the shelf on this phone.
struct PhoneShelfTilesView: View {
    let phone: OnThisPhoneUi
    @Environment(\.palette) private var palette
    @State private var tileHeight: CGFloat = 0

    var body: some View {
        if !phone.shelves.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .firstTextBaseline) {
                    Eyebrow(text: L("By shelf")).accessibilityAddTraits(.isHeader)
                    Spacer()
                    Text(QueueWords.bytes(phone.totalBytes)).font(.caption).foregroundStyle(palette.onSurfaceVariant)
                        .accessibilityIdentifier("by-shelf-total")
                }
                Grid(horizontalSpacing: 8, verticalSpacing: 8) {
                    ForEach(Array(stride(from: 0, to: phone.shelves.count, by: 2)), id: \.self) { i in
                        GridRow {
                            tile(phone.shelves[i])
                            if i + 1 < phone.shelves.count { tile(phone.shelves[i + 1]) } else { Color.clear.gridCellUnsizedAxes([.horizontal, .vertical]) }
                        }
                    }
                }
                .onPreferenceChange(PhoneTileHeightKey.self) { tileHeight = $0 }
            }
            .padding(.horizontal, 16).padding(.top, 18)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("by-shelf")
        }
    }

    @ViewBuilder private func tile(_ shelf: PhoneShelf) -> some View {
        if let def = shelf.shelf {
            NavigationLink(value: Route.phoneShelf(id: def.id)) {
                words(def, shelf, spacer: true)
                    .frame(maxWidth: .infinity, minHeight: max(76, tileHeight), alignment: .topLeading)
                    .background(alignment: .topLeading) {
                        words(def, shelf, spacer: false).frame(maxWidth: .infinity, alignment: .leading).fixedSize(horizontal: false, vertical: true)
                            .hidden().accessibilityHidden(true)
                            .background(GeometryReader { g in Color.clear.preference(key: PhoneTileHeightKey.self, value: g.size.height) })
                    }
                    .padding(.horizontal, 10).padding(.top, 13).padding(.bottom, 9)
                    .background(palette.surfaceContainerLowest)
                    .overlay(alignment: .top) { def.tint.color.frame(height: 3) }
                    .clipShape(RoundedRectangle(cornerRadius: 10))
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("phone-tile-\(def.id)")
        }
    }

    @ViewBuilder private func words(_ def: ShelfDef, _ shelf: PhoneShelf, spacer: Bool) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(def.title.words).font(.subheadline.weight(.semibold)).foregroundStyle(palette.onSurface).multilineTextAlignment(.leading)
            if spacer { Spacer(minLength: 0) } else { Color.clear.frame(height: 0) }
            Text(shelf.line.words).font(.caption2).foregroundStyle(palette.onSurfaceVariant)
            Text(QueueWords.bytes(shelf.bytes)).font(.caption2).foregroundStyle(palette.onSurfaceVariant)
        }
    }
}

private struct PhoneTileHeightKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
}

/// A row on On this phone: a name, its line.
struct PhoneLine: View {
    let title: String
    let line: String
    @Environment(\.palette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.body.weight(.medium)).foregroundStyle(palette.onSurface).lineLimit(2).multilineTextAlignment(.leading)
                if !line.isEmpty { Text(line).font(.footnote).foregroundStyle(palette.onSurfaceVariant).lineLimit(2).multilineTextAlignment(.leading) }
            }
            .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
            .padding(.horizontal, 16).padding(.vertical, 6)
            .contentShape(Rectangle())
            Divider().overlay(palette.surfaceVariant).padding(.horizontal, 16)
        }
    }
}

/// The words On this phone's rows say (Android's phoneCountText and packLine).
enum PhoneWords {
    /// "3 books · 12 MB".
    static func count(_ c: PhoneCollection) -> String {
        ([ShelfWords.books(Int(c.books))] + (c.bytes > 0 ? [QueueWords.bytes(c.bytes)] : [])).joined(separator: " · ")
    }

    /// "2.1 GB", and "Reading: Chapter 3" when a page in it is being read.
    static func pack(_ p: PhonePack) -> String {
        ([QueueWords.bytes(p.bytes)] + (p.reading.map { [L("Reading: \($0.title)")] } ?? [])).joined(separator: " · ")
    }
}

/// An installed pack: a book pack as its Library collection, any other at its main page (Android's openPackOrCollection).
@MainActor func openInstalledPack(_ core: Core?, _ pack: String, _ openRoute: @escaping (Route) -> Void) {
    guard let core else { return }
    Task {
        if let id = try? await core.library.bookPackCollection(packId: pack) { openRoute(.collection(id: id)) }
        else if let path = core.library.archive(packId: pack)?.mainPath { openRoute(.packReader(pack: pack, path: path, fragment: nil)) }
    }
}

/// A shelf on this phone (Plan LB2, board D; Android's PhoneShelfScreen): its name and ink, what's here and its size, then
/// its packs (with the page being read), its books and collections, its kept articles, and More on this shelf: the
/// shelf's Get more screen.
struct PhoneShelfScreen: View {
    let shelfId: String
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(\.openRoute) private var openRoute
    @State private var holder = LibraryHolder()

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                if let core, let ui = holder.ui {
                    content(core.library.shelfDef(id: shelfId), ui)
                } else {
                    ProgressView().frame(maxWidth: .infinity).padding(32)
                }
            }
            .padding(.bottom, 24)
        }
        .background(palette.background)
        .navigationTitle("On this phone")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            guard let core else { return }
            holder.start(core)
        }
        .onAppear { holder.model?.refresh() }
    }

    @ViewBuilder private func content(_ def: ShelfDef, _ ui: LibraryUi) -> some View {
        let shelf = ui.onPhone.shelf(id: shelfId)
        VStack(alignment: .leading, spacing: 0) {
            def.tint.color.frame(width: 40, height: 4).clipShape(RoundedRectangle(cornerRadius: 2))
            Text(def.title.words).font(Spectral.medium(26, relativeTo: .title)).foregroundStyle(palette.onSurface).padding(.top, 8)
                .accessibilityAddTraits(.isHeader)
            if let shelf {
                Text([shelf.line.words, QueueWords.bytes(shelf.bytes)].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(.callout).foregroundStyle(palette.onSurfaceVariant).padding(.top, 4)
                    .accessibilityIdentifier("phone-shelf-line")
            }
            Divider().overlay(palette.outlineVariant).padding(.top, 12)
        }
        .padding(.horizontal, 16)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("phone-shelf-head")
        if let shelf {
            if !shelf.packs.isEmpty {
                head(L("Packs"))
                ForEach(shelf.packs, id: \.pack.id) { p in
                    Button {
                        if let page = p.reading { openRoute(.packReader(pack: page.packId, path: page.path, fragment: nil)) }
                        else { openInstalledPack(core, p.pack.id, openRoute) }
                    } label: { PhoneLine(title: p.pack.title, line: PhoneWords.pack(p)) }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("phone-pack-\(p.pack.id)")
                }
            }
            if !shelf.collections.isEmpty {
                head(L("Books & collections"))
                ForEach(shelf.collections, id: \.id) { c in
                    let name = ui.nameOf(row: c.row, shown: c.row.collection.shownName().words)
                    HStack(spacing: 0) {
                        NavigationLink(value: Route.collection(id: c.id)) {
                            PhoneLine(title: name, line: PhoneWords.count(c))
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("phone-collection-\(c.id)")
                        if c.row.collection.userCreated {
                            CollectionRowMenu(id: c.id, name: name) { holder.model?.deleteCollection(id: c.id) }
                        }
                    }
                }
            }
            if !shelf.kept.isEmpty {
                head(L("Kept articles"))
                ForEach(shelf.kept, id: \.title) { a in
                    NavigationLink(value: Route.topic(lang: a.lang, path: a.title)) {
                        PhoneLine(title: GrangerCoreEntry.shared.titleOfKey(key: a.title), line: QueueWords.bytes(a.bytes))
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("phone-kept-\(a.title)")
                }
            }
        }
        NavigationLink(value: Route.shelf(id: shelfId)) {
            VStack(alignment: .leading, spacing: 3) {
                Text("\(L("More on this shelf")) →").font(.body.weight(.medium)).foregroundStyle(palette.primary)
                Text("Browse the whole shelf online and keep what you want.").font(.footnote).foregroundStyle(palette.onSurfaceVariant)
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.vertical, 14)
        }
        .buttonStyle(.plain)
        .padding(.top, 12)
        .accessibilityIdentifier("more-on-shelf")
    }

    private func head(_ text: String) -> some View {
        Eyebrow(text: text).padding(.horizontal, 16).padding(.top, 16).padding(.bottom, 4).accessibilityAddTraits(.isHeader)
    }
}
