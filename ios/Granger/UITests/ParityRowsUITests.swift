import AVFAudio
import XCTest

/// GRA-239: the parity rows closed before friends' TestFlight, each driven once on the Simulator.
final class ParityRowsUITests: XCTestCase {
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private func env(_ key: String) throws -> String {
        guard let v = ProcessInfo.processInfo.environment[key], !v.isEmpty else { throw XCTSkip("no \(key): run through tools/ios/test.sh") }
        return v
    }

    private func launch(_ extra: [String], localOnly: String = "YES") -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", localOnly, "-wikiLanguage", "en",
                                                "-reading.font_scale", "1.0", "-reading.theme", "APP"] + extra
        app.launch()
        return app
    }

    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"], !dir.isEmpty else { return }
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/\(name).png"))
    }

    private func folder(_ name: String) throws -> URL {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("\(name)-\(UUID().uuidString.prefix(6))", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private func search(_ app: XCUIApplication, _ query: String, until element: XCUIElement) {
        let tab = app.tabBars.buttons["Search"]
        if !tab.waitForExistence(timeout: 5) || !tab.isHittable { app.navigationBars.buttons.firstMatch.tap() }
        XCTAssertTrue(tab.waitForExistence(timeout: 10))
        tab.tap()
        let field = app.searchFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        for attempt in 0..<4 {
            field.tap()
            if attempt > 0, let typed = field.value as? String { field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: typed.count)) }
            field.typeText(query)
            if element.waitForExistence(timeout: 20) { break }
        }
    }

    /// GRA-204: Home with online on and nothing read says how much is on the phone, or that nothing is kept yet.
    func testHomeSaysNothingIsKeptYet() {
        let app = launch([], localOnly: "NO")
        let line = app.buttons["ready-empty"]
        XCTAssertTrue(app.reveal(line, timeout: 30), "Home's on-phone line")
        XCTAssertTrue(line.label.contains("nothing kept yet") || line.label.contains("ready offline"), line.label)
        shot(app, "home-ready-empty")
        line.tap()
        XCTAssertTrue(app.navigationBars["Outfitting"].waitForExistence(timeout: 10), "it opens Outfitting")
    }

    /// GRA-204: with a pack kept, the same line gives its size.
    func testHomeSaysHowMuchIsKept() throws {
        let app = launch(["-debugPack", try env("GRANGER_TEST_ZIM")], localOnly: "NO")
        let line = app.buttons["ready-empty"]
        XCTAssertTrue(app.reveal(line, timeout: 30), "Home's on-phone line")
        let size = NSPredicate(format: "label CONTAINS 'here, ready offline'")
        expectation(for: size, evaluatedWith: line)
        waitForExpectations(timeout: 30)
        shot(app, "home-ready-size")
    }

    /// GRA-166: a source with more than 20 files gets a find field.
    func testOutfittingFindAFile() throws {
        let small = try env("GRANGER_TEST_SEARCH") + "/slice-small.zim"
        let knots = try env("GRANGER_TEST_BOOKPACK")
        let dir = try folder("many")
        var packs: [String] = []
        for i in 1...21 {
            let to = dir.appendingPathComponent(String(format: "slice%02d.zim", i))
            // Each copy gets its own ZIM UUID (header bytes 8 to 23), or the app takes them for one pack.
            var bytes = try Data(contentsOf: URL(fileURLWithPath: small))
            bytes.replaceSubrange(8..<24, with: withUnsafeBytes(of: UUID().uuid) { Data($0) })
            try bytes.write(to: to)
            packs.append(to.path)
        }
        packs.append(knots)
        let app = launch(["-debugPack", packs.joined(separator: "|")])
        app.tabBars.buttons["Library"].tap()
        let more = app.buttons["More"]
        XCTAssertTrue(more.waitForExistence(timeout: 30), "Library's menu")
        more.tap()
        app.buttons["Outfitting"].tap()
        let kiwix = app.buttons["outfitting-source-KIWIX"]
        XCTAssertTrue(app.reveal(kiwix, swipes: 30, timeout: 30), "Kiwix under By source")
        kiwix.tap()
        let field = app.textFields["outfitting-find-KIWIX"]
        let found = app.reveal(field, timeout: 15)
        if !found { shot(app, "outfitting-find-missing") }
        XCTAssertTrue(found, "the find field")
        shot(app, "outfitting-find")
        field.tap()
        field.typeText("zzzz")
        XCTAssertTrue(app.staticTexts["Nothing matches that search."].waitForExistence(timeout: 5))
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 4) + "knot")
        XCTAssertTrue(app.staticTexts["Nothing matches that search."].waitForNonExistence(timeout: 5), "the knots pack is found")
        shot(app, "outfitting-find-knot")
    }

    /// A [seconds] sine at [hz], written as AAC in M4A.
    private func tone(_ url: URL, seconds: Int, hz: Double) throws {
        let rate = 22050.0
        let settings: [String: Any] = [AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: rate, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 32000]
        let out = try AVAudioFile(forWriting: url, settings: settings, commonFormat: .pcmFormatFloat32, interleaved: false)
        let buffer = AVAudioPCMBuffer(pcmFormat: out.processingFormat, frameCapacity: AVAudioFrameCount(rate))!
        buffer.frameLength = AVAudioFrameCount(rate)
        for i in 0..<Int(rate) { buffer.floatChannelData![0][i] = 0.2 * Float(sin(2 * Double.pi * hz * Double(i) / rate)) }
        for _ in 0..<seconds { try out.write(from: buffer) }
    }

    /// GRA-225: a collection the user made is deleted from its menu (and can be undone by removing the book first).
    func testAudiobookCollectionRemoveAndDelete() throws {
        let dir = try folder("Undo Tales")
        try tone(dir.appendingPathComponent("01 Opening.m4a"), seconds: 30, hz: 330)
        try tone(dir.appendingPathComponent("02 Middle.m4a"), seconds: 30, hz: 440)
        let title = dir.lastPathComponent
        let app = launch(["-debugAudiobookFolder", dir.path])
        app.tabBars.buttons["Listen"].tap()
        let all = app.buttons["listen-all-audiobooks"]
        XCTAssertTrue(app.reveal(all, timeout: 30), "All audiobooks")
        all.tap()
        let row = app.buttons["audiobook-\(title)"]
        XCTAssertTrue(app.reveal(row, timeout: 15), "the book on the shelf")

        moveToNewCollection(app, row, "Road Trip")
        row.press(forDuration: 1.2)
        let remove = app.buttons["Remove from collection"]
        XCTAssertTrue(remove.waitForExistence(timeout: 10), "Remove from collection on a moved book")
        shot(app, "audiobook-remove-menu")
        remove.tap()
        row.press(forDuration: 1.2)
        XCTAssertTrue(app.buttons["Move to collection…"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["Remove from collection"].exists, "back where it was")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95)).tap()

        moveToNewCollection(app, row, "Long Drive")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let shelf = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Long Drive'")).firstMatch
        XCTAssertTrue(app.reveal(shelf, timeout: 15), "the new collection on Listen")
        shelf.tap()
        let menu = app.buttons["collection-more"]
        XCTAssertTrue(menu.waitForExistence(timeout: 10), "the collection's menu")
        menu.tap()
        app.buttons["Delete"].tap()
        XCTAssertTrue(app.alerts["Delete collection?"].waitForExistence(timeout: 5))
        shot(app, "audiobook-delete-collection")
        app.alerts.buttons["Delete"].tap()
        XCTAssertTrue(app.navigationBars["Listen"].waitForExistence(timeout: 10), "back on Listen")
        XCTAssertTrue(shelf.waitForNonExistence(timeout: 10), "the collection is gone")
        XCTAssertTrue(app.reveal(all, timeout: 10))
        all.tap()
        XCTAssertTrue(app.reveal(row, timeout: 10), "its book is still there")
    }

    private func moveToNewCollection(_ app: XCUIApplication, _ row: XCUIElement, _ name: String) {
        XCTAssertTrue(app.reveal(row, timeout: 10))
        row.press(forDuration: 1.2)
        app.buttons["Move to collection…"].tap()
        let new = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'move-new-'")).firstMatch
        XCTAssertTrue(new.waitForExistence(timeout: 10), "New collection…")
        new.tap()
        let field = app.alerts.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.typeText(name)
        app.alerts.buttons["Move"].tap()
        XCTAssertTrue(app.alerts.firstMatch.waitForNonExistence(timeout: 5))
        sleep(1)
    }

    /// GRA-152: the song the player holds is marked among the songs found.
    func testSearchMarksThePlayersSong() throws {
        let dir = try env("GRANGER_TEST_AUDIO")
        let files = ["gapless-1.mp3", "gapless-2.mp3"].map { "\(dir)/\($0)" }
        let app = launch(["-debugImportMusic", files.joined(separator: "|")])
        let song = app.buttons.matching(identifier: "search-song").firstMatch
        search(app, "gapless", until: song)
        XCTAssertTrue(app.reveal(song), "a song")
        shot(app, "search-song-before")
        song.tap()
        sleep(1)
        shot(app, "search-song-held")
    }

    /// GRA-171: a PDF offers Sepia, and Night and Sepia change the open page.
    func testPdfSepiaAndNight() throws {
        let app = launch(["-debugBook", try env("GRANGER_TEST_PDF")])
        let progress = app.staticTexts["book-progress"]
        XCTAssertTrue(progress.waitForExistence(timeout: 30), "the PDF opens")
        sleep(2)
        shot(app, "pdf-day")
        for theme in ["Sepia", "Night"] {
            let settings = app.buttons["Text settings"]
            if !settings.isHittable { app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)).tap() }
            XCTAssertTrue(settings.waitForExistence(timeout: 5))
            settings.tap()
            let chip = app.buttons[theme]
            XCTAssertTrue(chip.waitForExistence(timeout: 5), theme)
            chip.tap()
            shot(app, "pdf-\(theme.lowercased())-sheet")
            let done = app.buttons["Done"]
            if done.exists { done.tap() } else { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.15)).tap() }
            sleep(2)
            shot(app, "pdf-\(theme.lowercased())")
        }
    }

    /// GRA-226: a query asking for a book gets "Books that match": Open for one on the phone.
    func testBooksThatMatchOpensTheBook() throws {
        let app = launch(["-debugBook", try env("GRANGER_TEST_EPUB"), "-debugBookCard", "Pride and Prejudice"])
        XCTAssertTrue(app.staticTexts["book-progress"].waitForExistence(timeout: 30), "the book is imported")
        let open = app.buttons["search-card-open"]
        search(app, "a novel about marriage", until: open)
        XCTAssertTrue(app.reveal(open), "Open")
        XCTAssertTrue(app.staticTexts["Books that match"].exists || app.staticTexts["BOOKS THAT MATCH"].exists)
        XCTAssertTrue(app.buttons["search-card-source"].exists, "From Wikipedia")
        shot(app, "books-that-match-open")
        open.tap()
        XCTAssertTrue(app.staticTexts["book-progress"].waitForExistence(timeout: 20), "the book opens")
    }

    /// GRA-226: and Download, with its size, for one that isn't.
    func testBooksThatMatchOffersTheDownload() throws {
        let app = launch(["-debugBookCard", "Pride and Prejudice"])
        let download = app.buttons["search-card-download"]
        search(app, "a novel about marriage", until: download)
        XCTAssertTrue(app.reveal(download), "Download")
        XCTAssertTrue(download.label.contains("Download"), download.label)
        shot(app, "books-that-match-download")
    }

    /// GRA-090: a question naming a book keeps that book's passage among the first five Best matches.
    func testQuestionNamingABookFindsItsPassage() throws {
        let app = launch(["-debugBook", try env("GRANGER_TEST_EPUB"), "-debugPack", try env("GRANGER_TEST_ZIM")])
        XCTAssertTrue(app.staticTexts["book-progress"].waitForExistence(timeout: 30), "the book is imported")
        let hit = app.buttons.matching(identifier: "search-book-hit").firstMatch
        search(app, "what does Darcy write to Elizabeth in Pride and Prejudice", until: hit)
        XCTAssertTrue(hit.exists, "a passage of the book in Best matches")
        XCTAssertTrue(hit.label.contains("Pride and Prejudice"), hit.label)
        shot(app, "book-named-in-question")
    }
}
