import Foundation
import GrangerCoreKit

/// The shared Kotlin core, as the app uses it: one Wikimedia client, and the library (Plan I3 Task 6) that reads
/// Wikipedia online through Saved for now and the kept copies. Every call into it blocks, so screens call it through
/// [background].
final class Core: PageSource {
    /// The one Core, for the app delegate (the background download session's events arrive there).
    nonisolated(unsafe) static weak var shared: Core?
    let client: WikimediaClient
    let library: IosLibrary
    /// Where the library keeps its files: Application Support/granger (Android's files folder).
    let folder: URL
    /// Where packs live: Documents/Packs, which the Files app shows as On My iPhone › Granger › Packs (Plan I4
    /// builder's call 2). Left out of iCloud backup: packs are big and can be fetched again.
    let packsFolder: URL
    /// Where books live: Documents/Books, beside Packs in the Files app (Plan I5 Task 5): imports, and the PDFs and EPUBs
    /// copied out of packs (`packs/`, `gutenberg/`, `nautilus/`, `kiwix/`; those copies are left out of iCloud backup).
    let booksFolder: URL

    init(version: String) {
        GrangerCoreEntry.shared.setZimBase(base: ZimSchemeHandler.base)
        // The gate (Plan O5/O3), which AppSettings keeps current; the core asks it from any thread.
        client = GrangerCoreEntry.shared.wikimedia(version: version) { KotlinBoolean(value: NetworkGate.shared.open) }
        folder = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("granger", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        packsFolder = Core.makePacksFolder()
        booksFolder = Core.makeBooksFolder()
        // PDFKit for the shared book rules (import, covers, outlines).
        PdfKitEngine.install()
        // libarchive and UIGraphicsPDFRenderer for comics (CBZ, CBR) imported as books (Plan I5 Task 6).
        ComicNatives.install()
        #if DEBUG
        // UI tests and checks: `-debugPack <path on the Mac>` copies that pack in (the Simulator reads the Mac's disk);
        // several packs are `|`-separated.
        for from in (UserDefaults.standard.string(forKey: "debugPack") ?? "").split(separator: "|").map(String.init)
        where FileManager.default.fileExists(atPath: from) {
            let to = packsFolder.appendingPathComponent((from as NSString).lastPathComponent)
            if !FileManager.default.fileExists(atPath: to.path) { try? FileManager.default.copyItem(atPath: from, toPath: to.path) }
        }
        #endif
        library = IosLibrary(
            dir: folder.path, client: client,
            languages: { LibraryGate.shared.languages },
            gateOpen: { KotlinBoolean(value: NetworkGate.shared.open) },
            savePictures: { KotlinBoolean(value: LibraryGate.shared.savePictures) },
            savedCapMb: { KotlinLong(value: Int64(LibraryGate.shared.savedCapMb)) },
            keepAdultOff: { KotlinBoolean(value: LibraryGate.shared.keepAdultOff) },
            cacheDir: FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("granger").path,
            appVersion: version,
            opener: { path in
                switch KiwixArchive.open(path) {
                case let .success(archive): ZimOpenResultOpened(archive: archive)
                case let .failure(why): ZimOpenResultFailed(reason: why.reason)
                }
            },
            packsDir: packsFolder.path,
            // Downloads go when the gate is open (Local only stops them, as Android's NetworkGate does).
            unmetered: { KotlinBoolean(value: NetworkPath.shared.unmetered) },
            connected: { KotlinBoolean(value: NetworkPath.shared.connected && NetworkGate.shared.open) },
            wifiOnly: { KotlinBoolean(value: LibraryGate.shared.wifiOnly) },
            booksDir: booksFolder.path,
            pdfCovers: PdfKitCovers()
        )
        // Search by meaning (Plan I7 call 6): EmbeddingGemma 2 on LiteRT-LM, loaded by the core when Best matches need it.
        library.meaning.natives = EmbedderNativesImpl()
        #if DEBUG
        // `-debugBestDelay <ms>`: Best matches wait first, so a test sees "Looking through your library…".
        library.debugBestDelayMs = Int64(UserDefaults.standard.integer(forKey: "debugBestDelay"))
        // `-debugListDir <folder on the Mac>`: book packs' lists read from there, not fetched (Plan LB3 round 3's UI tests).
        library.debugListDir = UserDefaults.standard.string(forKey: "debugListDir")
        // `-debugBookCard <title>`: one card under "Books that match" (GRA-226), without the card files or the model.
        library.debugBookCard = UserDefaults.standard.string(forKey: "debugBookCard")
        // `-debugEmbedder <model on the Mac>`: that embedder in place of an installed one (Plan I8 G4's UI test).
        if let model = UserDefaults.standard.string(forKey: "debugEmbedder"), FileManager.default.fileExists(atPath: model) {
            library.meaning.debugModelPath = model
        }
        #endif
        library.setTextbookWords(words: { Core.textbookWords() })
        #if DEBUG
        // UI tests (Plan LB3): a `.gbooks` beside a `-debugPack` file is that pack's book manifest.
        var manifests: [String: String] = [:]
        for from in (UserDefaults.standard.string(forKey: "debugPack") ?? "").split(separator: "|").map(String.init) {
            let gbooks = (from as NSString).deletingPathExtension + ".gbooks"
            guard FileManager.default.fileExists(atPath: gbooks) else { continue }
            let to = folder.appendingPathComponent("debug-" + (gbooks as NSString).lastPathComponent)
            try? FileManager.default.removeItem(at: to)
            try? FileManager.default.copyItem(atPath: gbooks, toPath: to.path)
            manifests[(from as NSString).lastPathComponent] = to.path
        }
        library.debugManifests = manifests
        #endif
        Core.shared = self
        NetworkPath.shared.changed = { [weak self] in self?.library.networkChanged() }
        library.startDownloads()
        library.startBooks()
    }

    /// The reading plans (GRA-209): the plan files bundled with the app, progress on this phone.
    private(set) lazy var study = IosStudy(library: library, folder: Bundle.main.resourceURL!.appendingPathComponent("studyplans").path)

    private static func makePacksFolder() -> URL {
        var url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("Packs", isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? url.setResourceValues(values)
        return url
    }

    private static func makeBooksFolder() -> URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("Books", isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        // Copies out of packs can be made again from the pack; imports are the reader's own and are backed up.
        for name in ["packs", "gutenberg", "nautilus", "kiwix"] {
            var sub = url.appendingPathComponent(name, isDirectory: true)
            try? FileManager.default.createDirectory(at: sub, withIntermediateDirectories: true)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? sub.setResourceValues(values)
        }
        return url
    }

    /// The words a textbook's pages carry (Plan LB3), from the String Catalog; `{title}`, `{read}` and `{total}` stay.
    /// Read as each page is made (round 1), off the main thread.
    static func textbookWords() -> TextbookWords {
        TextbookWords(
            contents: L("Contents"), previous: L("Previous"), next: L("Next"), start: L("Start reading"),
            continueAt: L("Continue · {title}"), pagesRead: L("{read} of {total} pages read"), read: L("Already read"),
            ownSite: L("Open the pack's own site"), video: L("Watch the video online"),
            noText: L("This page has no text in this pack.")
        )
    }

    /// The online source's pack id for [lang] (`wikipedia_en_online`).
    func pack(for lang: String) -> String { GrangerCoreEntry.shared.onlinePackId(lang: lang) }

    /// A page or picture for the reader: Wikipedia online's by language, a pack's from its archive (Plan I4 Task 5).
    func item(pack: String, path: String) -> (data: Data, mimeType: String)? {
        // A LibreTexts textbook's page or contents, made from the pack's clean HTML (Plan LB3).
        if let made = library.textbookItem(packId: pack, path: path) {
            return (GrangerCoreEntry.shared.bytes(of: made.bytes), made.mimeType)
        }
        let source: ZimArchive? = GrangerCoreEntry.shared.languageOfPack(packId: pack).map { wikipedia($0) } ?? library.archive(packId: pack)
        guard let item = source?.read(path: path) else { return nil }
        return (GrangerCoreEntry.shared.bytes(of: item.bytes), item.mimeType)
    }

    /// Wikipedia in [lang], read online through Saved for now and the kept copies.
    func wikipedia(_ lang: String) -> OnlineWikipediaArchive { library.wikipedia(lang: lang) }

    /// The app's version and build, for the User-Agent and About.
    static var version: String {
        let info = Bundle.main.infoDictionary
        return "\(info?["CFBundleShortVersionString"] as? String ?? "0")-ios.\(info?["CFBundleVersion"] as? String ?? "0")"
    }
}

/// Runs a blocking core call off the main thread.
func background<T>(_ work: @escaping () -> T) async -> T {
    await Task.detached(priority: .userInitiated) { work() }.value
}
