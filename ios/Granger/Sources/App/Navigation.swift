import Foundation
import GrangerCoreKit

/// A place on a tab's navigation stack.
enum Route: Hashable {
    /// An article's topic page (in front of the article, as on Android since LL2).
    case topic(lang: String, path: String)
    /// A pack article's topic page (Plan I4 Task 5); Wikipedia online's go by language, `topic`.
    case packTopic(pack: String, path: String)
    /// The full article in the reader.
    case reader(lang: String, path: String, fragment: String?)
    /// A pack article in the reader.
    case packReader(pack: String, path: String, fragment: String?)
    /// The full timeline, opened at an article when given (Show in time, Plan H5b).
    case timeline(packId: String?, path: String?)
    /// Explore (Plan I3 Task 9): a subject's page, a room (facet nil: the whole subject's listing).
    case subject(id: String)
    case room(subject: String, facet: String?)
    /// Wander from an article, or anywhere with nil; inside a subject or room.
    case wander(packId: String?, path: String?)
    case wanderIn(subject: String, facet: String?)
    /// The Games screen, and a subject's quiz.
    case games
    /// The download queue (Plan I4 Task 6).
    case downloads
    /// What's on the phone and out of date (GRA-243).
    case updates
    /// Get more's hub, and one source's screen (CatalogScope by name) narrowed to a domain, family or book set.
    case getMore
    /// Outfitting: Ready offline, kept articles, the knowledge domains, storage (Plan I4 Task 8).
    case outfitting
    /// Explore's Your sources, and one pack's PDFs and EPUBs (Plan I4 Task 7).
    case yourSources
    case packFiles(pack: String)
    /// A book pack as a collection of its books.
    case bookPack(pack: String)
    case source(scope: String, domain: String?, family: String?, bookSet: String?)
    case quiz(subject: String)
    /// The connections quilt round a topic.
    case quilt(lang: String, path: String)
    /// One of the Library's collections (Plan I5 Task 6), by the shelves' id (`c:<default key>` for an app-made one).
    case collection(id: String)
    /// A book on the shelf in the e-book or PDF reader, at its saved place (Plan I5 Task 5).
    case book(id: String)
    /// Search with words already typed (the e-book reader's selection menu, as Android's SearchRoute(text)).
    case search(query: String)
    /// A book opened at a passage (an article's In your books, Plan LL1 Task 9).
    case bookAt(id: String, passage: BookPassage)
    /// A catalog book pack's collection read online before (or without) the pack (Plan BK), by its catalog id.
    case remoteCollection(packId: String)
    /// One of Library's shelves (Plan LB), by its id (a catalog `domain`, or `games`).
    case shelf(id: String)
    /// A shelf on this phone (Plan LB2, board D), by its id.
    case phoneShelf(id: String)
    /// archive.org's texts (Plan I5 Task 7).
    case archive
    /// Settings › Voice, also Get more's Models & voices (Plan I5 Task 8).
    case voiceSettings
    /// Music (Plan I6 Task 6): a Music collection's tabs (nil: all music), an album by its key, an artist, a genre, a
    /// folder by its stored path, a playlist; the music player; Settings › Music & audiobooks.
    case music(collectionId: String?)
    /// An album, with a song marked for a moment (a Best match's media card: Android's AlbumRoute's trackId).
    /// `collection` here and below: the Music collection the page was opened from, which its links stay in.
    case album(key: String, track: String? = nil, collection: String? = nil)
    case artist(name: String, collection: String? = nil)
    case genre(name: String, collection: String? = nil)
    case musicFolder(path: String, collection: String? = nil)
    /// Playlists span collections, so this carries none.
    case playlist(id: Int64)
    case musicPlayer
    case mediaSettings
    /// Audiobooks (Plan I6 Task 7): a collection's shelf (nil: every audiobook), a book's page by its id, the audiobook
    /// player; LibriVox; archive.org's spoken word or music (ArchiveKind by name).
    case audiobooks(collectionId: String?)
    /// An audiobook's page, a chapter marked for a moment when given (Android's AudiobookRoute's chapter).
    case audiobook(id: String, chapter: Int? = nil)
    case audiobookPlayer
    case librivox
    case archiveAudio(kind: String)
    /// Listen's +: Get more's audiobooks and music only (Android's GetMoreFor.LISTEN).
    case getMoreAudio
    /// One reading plan's page (GRA-209); with nil, the plan being read, or the list of plans when none.
    case plan(id: String?)
    case plans
    /// History and Saved (Android's HistoryRoute).
    case history
}

/// What the user has read lately (Android's Continue / history): the last 50 articles, newest first.
@Observable
final class RecentStore {
    struct Entry: Codable, Hashable, Identifiable {
        let lang: String
        let path: String
        let title: String
        let at: Date
        var id: String { "\(lang):\(path)" }
    }

    /// A book open lately (Plan I5 Task 6: the rail's open books), with where the reader is in it.
    struct BookEntry: Codable, Hashable, Identifiable {
        let id: String
        let title: String
        /// "Chapter 3 · 42%", from the saved place; blank until the book has one.
        var place: String
        var at: Date
    }

    private(set) var entries: [Entry]
    /// Books, newest first; kept apart from [entries], which Home's Continue and Ready offline read as articles.
    private(set) var books: [BookEntry]
    private let defaults: UserDefaults
    private static let key = "recentArticles"
    private static let booksKey = "recentBooks"
    static let limit = 50

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        entries = (defaults.data(forKey: Self.key)).flatMap { try? JSONDecoder().decode([Entry].self, from: $0) } ?? []
        books = (defaults.data(forKey: Self.booksKey)).flatMap { try? JSONDecoder().decode([BookEntry].self, from: $0) } ?? []
    }

    func addBook(id: String, title: String, at: Date = Date()) {
        let place = books.first { $0.id == id }?.place ?? ""
        books.removeAll { $0.id == id }
        books.insert(BookEntry(id: id, title: title, place: place, at: at), at: 0)
        if books.count > Self.limit { books.removeLast(books.count - Self.limit) }
        defaults.set(try? JSONEncoder().encode(books), forKey: Self.booksKey)
    }

    /// The reading place of a book open lately, as the reader saves it.
    func setPlace(bookId: String, place: String) {
        guard let i = books.firstIndex(where: { $0.id == bookId }), books[i].place != place else { return }
        books[i].place = place
        defaults.set(try? JSONEncoder().encode(books), forKey: Self.booksKey)
    }

    /// One item open lately: an article or a book.
    enum Item: Identifiable {
        case article(Entry)
        case book(BookEntry)
        var id: String { switch self { case let .article(e): "a:\(e.id)"; case let .book(b): "b:\(b.id)" } }
        var at: Date { switch self { case let .article(e): e.at; case let .book(b): b.at } }
    }

    /// Articles and books open lately, newest first: the rail's open items on the iPhone.
    func recentlyOpen(_ count: Int) -> [Item] {
        (entries.prefix(count).map(Item.article) + books.prefix(count).map(Item.book)).sorted { $0.at > $1.at }.prefix(count).map { $0 }
    }

    func add(lang: String, path: String, title: String, at: Date = Date()) {
        entries.removeAll { $0.lang == lang && $0.path == path }
        entries.insert(Entry(lang: lang, path: path, title: title, at: at), at: 0)
        if entries.count > Self.limit { entries.removeLast(entries.count - Self.limit) }
        save()
    }

    func clear() {
        entries = []
        books = []
        save()
        defaults.removeObject(forKey: Self.booksKey)
    }

    private func save() {
        defaults.set(try? JSONEncoder().encode(entries), forKey: Self.key)
    }
}

import SwiftUI

/// Recently open (Plan I3 builder's call 8; Android's open items on the rail): the last four articles and books, and
/// History and Saved, from each tab's toolbar; a book reopens at its place, which its row says (Plan I5 Task 6).
struct RecentlyOpenMenu: View {
    @Environment(RecentStore.self) private var recent
    @Environment(\.openRoute) private var openRoute

    var body: some View {
        Menu {
            if !recent.entries.isEmpty || !recent.books.isEmpty {
                Section("Recently open") {
                    ForEach(recent.recentlyOpen(4)) { item in
                        switch item {
                        case let .article(e):
                            Button(e.title) { openRoute(.reader(lang: e.lang, path: e.path, fragment: nil)) }
                        case let .book(b):
                            Button { openRoute(.book(id: b.id)) } label: {
                                Text(b.title)
                                if !b.place.isEmpty { Text(b.place) }
                                Image(systemName: "book.closed")
                            }
                            .accessibilityIdentifier("recent-book-\(b.id)")
                        }
                    }
                }
            }
            Button(L("History"), systemImage: "list.bullet.rectangle") { openRoute(.history) }
                .accessibilityIdentifier("open-history")
        } label: {
            Image(systemName: "clock.arrow.circlepath")
        }
        .accessibilityLabel("Recently open")
        .accessibilityIdentifier("recently-open")
    }
}

extension Route {
    /// An article's topic page wherever it lives: Wikipedia online by its language, a pack by its id.
    static func article(packId: String, path: String) -> Route {
        // A book on the shelf (Search's Books and titles): its reader.
        if packId.hasPrefix("book:") { return .book(id: packId) }
        if let lang = OnlineWikipediaArchive.companion.languageOf(packId: packId) { return .topic(lang: lang, path: path) }
        return .packTopic(pack: packId, path: path)
    }

    /// An article in the reader wherever it lives.
    static func read(packId: String, path: String, fragment: String? = nil) -> Route {
        if let lang = OnlineWikipediaArchive.companion.languageOf(packId: packId) { return .reader(lang: lang, path: path, fragment: fragment) }
        return .packReader(pack: packId, path: path, fragment: fragment)
    }
}

/// The page the voice is reading (GRA-244): where the mini player's button goes.
enum SpokenPage {
    /// The reader for a read-aloud source key; nil for text with no page of its own (a Research answer).
    static func route(sourceKey: String) -> Route? {
        guard let key = ReadSourceKeyCompanion.shared.parse(key: sourceKey) else { return nil }
        switch onEnum(of: key) {
        case let .article(a): return .read(packId: a.packId, path: a.path)
        case let .book(b): return .book(id: b.bookId)
        case .text: return nil
        }
    }

    /// The tab's stack with [page] on top: back down to it where the stack already holds it, else pushed.
    static func path(_ path: [Route], opening page: Route) -> [Route] {
        if let i = path.lastIndex(where: { $0.page == page.page }) { return Array(path.prefix(i + 1)) }
        return path + [page]
    }
}

extension Route {
    /// This route without the place within its book or article.
    fileprivate var page: Route {
        switch self {
        case let .bookAt(id, _): .book(id: id)
        case let .reader(lang, path, _): .reader(lang: lang, path: path, fragment: nil)
        case let .packReader(pack, path, _): .packReader(pack: pack, path: path, fragment: nil)
        default: self
        }
    }
}

/// A trail's step (Android's TrailStep): Explore's start, a subject, or one of its rooms (Plan I8 F6).
enum TrailPlace: Hashable {
    case explore
    case subject(String)
    case room(subject: String, facet: String?)

    /// The route the step goes back to; nil for Explore's own start.
    var route: Route? {
        switch self {
        case .explore: nil
        case let .subject(id): .subject(id: id)
        case let .room(subject, facet): .room(subject: subject, facet: facet)
        }
    }

    /// A topic's trail (Android's TopicPage and BroadSpread): Explore › subject › room.
    static func steps(_ place: TopicPlace, lang: String) -> [(String, TrailPlace)] { steps(subject: place.subject, room: place.room, lang: lang) }

    /// A broad topic's trail (Android's BroadSpread).
    static func steps(_ place: BroadPlace, lang: String) -> [(String, TrailPlace)] { steps(subject: place.subject, room: place.room, lang: lang) }

    private static func steps(subject id: String, room: Facet?, lang: String) -> [(String, TrailPlace)] {
        let subject = ScreenText.strings[Subject.companion.of(id: id)?.labelKey ?? ""] ?? id
        return [(L("Explore"), .explore), (subject, .subject(id))]
            + (room.map { [($0.name(language: lang), .room(subject: id, facet: $0.id))] } ?? [])
    }

    /// Where a stack goes for this step: back to it when it's on [path] (Android's popBackStack), else it's pushed.
    /// Explore's start is the Explore tab's root, which the caller shows.
    static func path(_ path: [Route], to place: TrailPlace) -> [Route] {
        guard let route = place.route else { return [] }
        if let i = path.lastIndex(of: route) { return Array(path[...i]) }
        return path + [route]
    }
}

private struct OpenTrailKey: EnvironmentKey {
    static let defaultValue: (TrailPlace) -> Void = { _ in }
}

extension EnvironmentValues {
    /// Goes to a trail's step from the current tab's stack.
    var openTrail: (TrailPlace) -> Void {
        get { self[OpenTrailKey.self] }
        set { self[OpenTrailKey.self] = newValue }
    }
}
