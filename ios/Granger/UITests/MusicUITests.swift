import AVFAudio
import XCTest

/// Plan I6 Task 6: Listen's Music. Files come in through `-debugImportMusic` (copied into Documents/Music as a pick from
/// Files would be: the picker can't be driven) and `-debugMusicFolder` (read in place as a picked folder, for that
/// launch). The tagged pair is Android's own MP3 fixtures (testdata/audio, read through TagLib); the rest are sine tones
/// this test writes (never real music).
final class MusicUITests: XCTestCase {
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    /// The repository's testdata/audio, from this file's place in the checkout (the Simulator reads the Mac's disk).
    /// A copy of the repository's testdata/audio, from GRANGER_TEST_AUDIO (the Simulator can't read the X10 volume the
    /// checkout lives on, so the fixtures are copied beside the others); skipped without it.
    private var fixtures: String {
        get throws {
            guard let dir = ProcessInfo.processInfo.environment["GRANGER_TEST_AUDIO"], !dir.isEmpty else { throw XCTSkip("no GRANGER_TEST_AUDIO: run through tools/ios/test.sh") }
            return dir
        }
    }

    private func launch(_ extra: [String]) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en"] + extra
        app.launch()
        return app
    }

    /// A screenshot into GRANGER_SHOTS, when it's set.
    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"] else { return }
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/\(name).png"))
    }

    /// A folder of its own for this run, under the runner's temporary folder.
    private func folder(_ name: String) throws -> URL {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("\(name)-\(UUID().uuidString.prefix(6))", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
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

    /// Listen › All music, on [tab].
    private func allMusic(_ app: XCUIApplication, tab: String = "Albums") {
        app.tabBars.buttons["Listen"].tap()
        let all = app.buttons["listen-all-music"]
        for _ in 0..<4 where !all.waitForExistence(timeout: 5) { app.swipeUp() }
        if !all.exists { shot(app, "listen-no-music") }
        XCTAssertTrue(all.waitForExistence(timeout: 20), "All music on Listen")
        all.tap()
        let tabs = app.segmentedControls.firstMatch
        if !tabs.waitForExistence(timeout: 10) { shot(app, "music-no-tabs") }
        XCTAssertTrue(tabs.exists, "Music's tabs")
        tabs.buttons[tab].tap()
    }

    private func album(_ app: XCUIApplication, _ title: String) -> XCUIElement {
        let row = app.buttons["album-\(title)"]
        for _ in 0..<6 where !row.waitForExistence(timeout: 3) { app.swipeUp() }
        XCTAssertTrue(row.waitForExistence(timeout: 20), "the album \(title)")
        return row
    }

    private func song(_ app: XCUIApplication, _ title: String) -> XCUIElement { app.buttons["song-\(title)"] }

    /// Two files imported from "Files" make an album with its tags (TagLib for MP3), and the album plays.
    func testImportTwoTracksAndPlayAnAlbum() throws {
        let dir = try fixtures
        let files = ["gapless-1.mp3", "gapless-2.mp3"].map { "\(dir)/\($0)" }
        guard files.allSatisfy(FileManager.default.fileExists(atPath:)) else { throw XCTSkip("no \(files) in GRANGER_TEST_AUDIO: run tools/ios/test-fixtures.sh again") }
        let app = launch(["-debugImportMusic", files.joined(separator: "|")])
        allMusic(app)
        album(app, "Gapless Test").tap()
        XCTAssertTrue(song(app, "Gapless 1").waitForExistence(timeout: 10), "the first song")
        XCTAssertTrue(song(app, "Gapless 2").exists, "the second song")
        XCTAssertTrue(app.buttons["Test Artist"].exists, "the album artist from the tags")
        app.buttons["music-play"].tap()
        XCTAssertTrue(app.buttons["music-stop"].waitForExistence(timeout: 10), "Play becomes Stop while the album plays")
        XCTAssertTrue(app.otherElements["playing-bars"].firstMatch.waitForExistence(timeout: 5) || app.images["playing-bars"].firstMatch.exists
                      || app.descendants(matching: .any)["playing-bars"].firstMatch.exists, "the playing song is marked")
        app.buttons["music-stop"].tap()
        XCTAssertTrue(app.buttons["music-play"].waitForExistence(timeout: 10), "stopped")
    }

    /// A song goes into a new playlist, and the queue is reordered in the music player.
    func testPlaylistAndQueue() throws {
        let dir = try folder("Tones")
        for (i, name) in ["Tone A", "Tone B", "Tone C"].enumerated() { try tone(dir.appendingPathComponent("\(name).m4a"), seconds: 40, hz: 330 + 110 * Double(i)) }
        let app = launch(["-debugMusicFolder", dir.path])
        allMusic(app)
        album(app, dir.lastPathComponent).tap()
        XCTAssertTrue(song(app, "Tone A").waitForExistence(timeout: 10))

        // Add to playlist › New playlist.
        let list = "Trip \(UUID().uuidString.prefix(4))"
        song(app, "Tone B").press(forDuration: 1.2)
        app.buttons["Add to playlist…"].tap()
        app.buttons["add-new-playlist"].tap()
        let field = app.alerts.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.typeText(list)
        app.alerts.buttons["Create"].tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.segmentedControls.firstMatch.buttons["Playlists"].tap()
        let playlist = app.buttons["playlist-\(list)"]
        XCTAssertTrue(playlist.waitForExistence(timeout: 10), "the new playlist")
        playlist.tap()
        XCTAssertTrue(song(app, "Tone B").waitForExistence(timeout: 10), "the song is in the playlist")

        // Play the album, then move the first song below the second in the queue.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.segmentedControls.firstMatch.buttons["Albums"].tap()
        album(app, dir.lastPathComponent).tap()
        app.buttons["music-play"].tap()
        XCTAssertTrue(app.buttons["music-stop"].waitForExistence(timeout: 10))
        app.tabBars.buttons["Listen"].tap()
        for _ in 0..<5 where !app.navigationBars["Listen"].waitForExistence(timeout: 1) { app.navigationBars.buttons.element(boundBy: 0).tap() }
        let card = app.otherElements["listen-music-card"]
        XCTAssertTrue(card.waitForExistence(timeout: 10), "the music card")
        card.tap()
        XCTAssertTrue(app.staticTexts["player-title"].waitForExistence(timeout: 10), "the music player")
        XCTAssertEqual(app.staticTexts["player-title"].label, "Tone A")
        app.buttons["player-queue"].tap()
        // The queue's rows, top to bottom, by the title each shows.
        func row(_ i: Int) -> String { app.cells.element(boundBy: i).staticTexts.firstMatch.label }
        XCTAssertTrue(app.cells.element(boundBy: 1).waitForExistence(timeout: 10), "the queue")
        XCTAssertEqual(row(0), "Tone A")
        XCTAssertEqual(row(1), "Tone B")
        let handle = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Reorder'")).firstMatch
        if !handle.waitForExistence(timeout: 5) { shot(app, "queue-no-handle") }
        XCTAssertTrue(handle.exists, "the reorder handle")
        let below = app.cells.element(boundBy: 1).coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.9))
        handle.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).press(forDuration: 0.6, thenDragTo: below)
        expectation(for: NSPredicate { _, _ in row(0) == "Tone B" }, evaluatedWith: nil)
        waitForExpectations(timeout: 10)
        XCTAssertEqual(row(1), "Tone A", "the first song moved below the second")

        // A queued song that isn't playing goes on the playlist from its row.
        app.buttons["Add Tone C to playlist"].tap()
        let pick = app.buttons["add-to-\(list)"]
        XCTAssertTrue(pick.waitForExistence(timeout: 10), "the playlists")
        pick.tap()
        XCTAssertTrue(app.buttons["Add Tone C to playlist"].waitForExistence(timeout: 10), "back on the queue")
        shot(app, "queue-add-to-playlist")

        // The playlist: Tone B then Tone C. Dragged by its handle, the first song goes below the second.
        app.terminate()
        let again = launch(["-debugMusicFolder", dir.path])
        allMusic(again)
        again.segmentedControls.firstMatch.buttons["Playlists"].tap()
        let kept = again.buttons["playlist-\(list)"]
        XCTAssertTrue(kept.waitForExistence(timeout: 10), "the playlist is kept")
        kept.tap()
        XCTAssertTrue(song(again, "Tone C").waitForExistence(timeout: 10), "added from the queue")
        func top(_ name: String) -> CGFloat { song(again, name).frame.minY }
        XCTAssertLessThan(top("Tone B"), top("Tone C"))
        shot(again, "playlist-before-drag")
        let grip = again.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Reorder'")).firstMatch
        XCTAssertTrue(grip.waitForExistence(timeout: 5), "the playlist's drag handle")
        grip.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.6, thenDragTo: song(again, "Tone C").coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.95)))
        expectation(for: NSPredicate { _, _ in top("Tone C") < top("Tone B") }, evaluatedWith: nil)
        waitForExpectations(timeout: 10)
        shot(again, "playlist-after-drag")

        // The menu still moves it back.
        song(again, "Tone B").press(forDuration: 1.2)
        XCTAssertTrue(again.buttons["Move up"].waitForExistence(timeout: 5), "touch and hold still opens the menu")
        again.buttons["Move up"].tap()
        expectation(for: NSPredicate { _, _ in top("Tone B") < top("Tone C") }, evaluatedWith: nil)
        waitForExpectations(timeout: 10)
        // And a tap still plays.
        song(again, "Tone C").tap()
        XCTAssertTrue(again.descendants(matching: .any)["mini-player"].firstMatch.waitForExistence(timeout: 10), "a tap plays the song")
    }

    /// GRA-132: Artists, Genres, Folders and Playlists sort as Android's tabs do.
    func testTheOtherTabsSort() throws {
        let dir = try folder("Sorts")
        for (i, name) in ["Alpha", "Beta"].enumerated() {
            let sub = dir.appendingPathComponent(name, isDirectory: true)
            try FileManager.default.createDirectory(at: sub, withIntermediateDirectories: true)
            // Each its own pitch: two files alike would count as one song.
            for n in 0...i { try tone(sub.appendingPathComponent("\(name) \(n).m4a"), seconds: 3, hz: 330 + 110 * Double(n) + 40 * Double(i)) }
        }
        let app = launch(["-debugMusicFolder", dir.path])
        allMusic(app, tab: "Folders")
        // A folder is named from the one above it, which is this run's own.
        func row(_ name: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'folder-' AND identifier ENDSWITH %@", "/\(name)")).firstMatch }
        let alpha = row("Alpha"), beta = row("Beta")
        XCTAssertTrue(beta.waitForExistence(timeout: 20), "both folders")
        XCTAssertLessThan(alpha.frame.minY, beta.frame.minY, "by name")
        pickSort(app, "folders-sort", "Most songs")
        expectation(for: NSPredicate { _, _ in beta.frame.minY < alpha.frame.minY }, evaluatedWith: nil)
        waitForExpectations(timeout: 10)
        shot(app, "sort-folders")

        let tabs = app.segmentedControls.firstMatch
        tabs.buttons["Artists"].tap()
        pickSort(app, "artists-sort", "Most songs")
        shot(app, "sort-artists")
        tabs.buttons["Genres"].tap()
        pickSort(app, "genres-sort", "Most songs")
        shot(app, "sort-genres")

        tabs.buttons["Playlists"].tap()
        let first = "Aaa \(UUID().uuidString.prefix(4))", second = "Zzz \(UUID().uuidString.prefix(4))"
        for name in [first, second] {
            app.buttons["new-playlist"].tap()
            let field = app.alerts.textFields.firstMatch
            XCTAssertTrue(field.waitForExistence(timeout: 5))
            field.typeText(name)
            app.alerts.buttons["Create"].tap()
        }
        let a = app.buttons["playlist-\(first)"], z = app.buttons["playlist-\(second)"]
        XCTAssertTrue(z.waitForExistence(timeout: 10))
        XCTAssertLessThan(a.frame.minY, z.frame.minY, "by name")
        pickSort(app, "playlists-sort", "Newest")
        expectation(for: NSPredicate { _, _ in z.frame.minY < a.frame.minY }, evaluatedWith: nil)
        waitForExpectations(timeout: 10)
        shot(app, "sort-playlists")
    }

    private func pickSort(_ app: XCUIApplication, _ menu: String, _ order: String) {
        let button = app.buttons[menu]
        XCTAssertTrue(button.waitForExistence(timeout: 10), menu)
        // In a list the menu reports the whole row, and only its words at the right end open it.
        if button.frame.width > app.frame.width * 0.8 {
            button.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.5)).tap()
        } else {
            button.tap()
        }
        let choice = app.buttons[order]
        XCTAssertTrue(choice.waitForExistence(timeout: 5), order)
        choice.tap()
        XCTAssertTrue(button.waitForExistence(timeout: 5))
        XCTAssertTrue(button.label.contains(order), "\(menu) says \(order): \(button.label)")
    }

    /// GRA-242: a Music collection you made is deleted from its row on Listen or its own screen (Library's rows are
    /// books': LibraryUITests); its music stays.
    func testDeletingACollectionYouMade() throws {
        let dir = try folder("Delete")
        for (i, name) in ["One", "Two"].enumerated() {
            let album = dir.appendingPathComponent("\(name) Album", isDirectory: true)
            try FileManager.default.createDirectory(at: album, withIntermediateDirectories: true)
            try tone(album.appendingPathComponent("\(name) Song.m4a"), seconds: 3, hz: 330 + 110 * Double(i))
        }
        let app = launch(["-debugMusicFolder", dir.path])
        allMusic(app)
        var names: [String] = []
        for title in ["One", "Two"] {
            album(app, "\(title) Album").press(forDuration: 1.2)
            app.buttons["Move to collection…"].tap()
            let new = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'move-new-'")).firstMatch
            XCTAssertTrue(new.waitForExistence(timeout: 5), "New collection…")
            new.tap()
            let name = "\(title) Shelf"
            let field = app.alerts.textFields.firstMatch
            XCTAssertTrue(field.waitForExistence(timeout: 5), "its name")
            field.typeText(name)
            app.alerts.buttons["Move"].tap()
            names.append(name)
        }
        for _ in 0..<5 where !app.navigationBars["Listen"].waitForExistence(timeout: 1) { app.navigationBars.buttons.element(boundBy: 0).tap() }

        // Listen's row.
        func menu(_ name: String) -> XCUIElement { app.buttons["Options for \(name)"] }
        func delete(_ name: String, _ shotName: String) {
            XCTAssertTrue(app.reveal(menu(name), timeout: 20), "the menu of \(name)")
            menu(name).tap()
            app.buttons["Delete"].tap()
            XCTAssertTrue(app.alerts["Delete collection?"].waitForExistence(timeout: 5), "asked first")
            shot(app, shotName)
            app.alerts.buttons["Delete"].tap()
            XCTAssertTrue(menu(name).waitForNonExistence(timeout: 10), "\(name) is gone")
        }
        delete(names[0], "delete-listen")

        // The collection's own screen.
        app.tabBars.buttons["Listen"].tap()
        let shelf = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", names[1])).firstMatch
        XCTAssertTrue(app.reveal(shelf, timeout: 20))
        shelf.tap()
        let more = app.buttons["collection-more"]
        XCTAssertTrue(more.waitForExistence(timeout: 10), "the collection's menu")
        more.tap()
        app.buttons["Delete"].tap()
        XCTAssertTrue(app.alerts["Delete collection?"].waitForExistence(timeout: 5))
        shot(app, "delete-screen")
        app.alerts.buttons["Delete"].tap()
        XCTAssertTrue(app.navigationBars["Listen"].waitForExistence(timeout: 10), "back on Listen")
        XCTAssertFalse(menu(names[1]).exists)

        allMusic(app)
        for title in ["One", "Two"] { _ = album(app, "\(title) Album") }
        XCTAssertFalse(app.buttons["collection-more"].exists, "All music has no Delete")
    }

    /// GRA-132: a folder left out keeps its music out of Granger, and comes back from Settings.
    func testAFolderLeftOut() throws {
        let dir = try folder("LeaveOut")
        for (i, name) in ["Kept", "Gone"].enumerated() {
            let sub = dir.appendingPathComponent(name, isDirectory: true)
            try FileManager.default.createDirectory(at: sub, withIntermediateDirectories: true)
            try tone(sub.appendingPathComponent("\(name) Song.m4a"), seconds: 3, hz: 330 + 110 * Double(i))
        }
        let app = launch(["-debugMusicFolder", dir.path, "-debugExcludeFolder", dir.appendingPathComponent("Gone").path])
        allMusic(app)
        _ = album(app, "Kept")
        XCTAssertFalse(app.buttons["album-Gone"].waitForExistence(timeout: 3), "left out")
        shot(app, "leave-out-albums")

        for _ in 0..<5 where !app.navigationBars["Listen"].waitForExistence(timeout: 1) { app.navigationBars.buttons.element(boundBy: 0).tap() }
        app.buttons["listen-more"].tap()
        app.buttons["Find music on this phone"].tap()
        let stop = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Stop leaving out'")).firstMatch
        XCTAssertTrue(app.reveal(stop, timeout: 10), "the folder left out is listed")
        XCTAssertTrue(app.reveal(app.buttons["media-leave-out"]) || app.buttons["media-leave-out"].exists, "Choose folder")
        shot(app, "leave-out-settings")
        stop.tap()
        XCTAssertTrue(stop.waitForNonExistence(timeout: 10))
        app.navigationBars.buttons.element(boundBy: 0).tap()
        allMusic(app)
        _ = album(app, "Gone")
    }

    /// An artist opened from a collection shows only its albums there, and so does the artist opened from one of those.
    func testACollectionsPagesStayInIt() throws {
        // Untagged songs: an album per folder, both by the one unknown artist.
        let dir = try folder("Scope")
        for (i, name) in ["Kept", "Moved"].enumerated() {
            let album = dir.appendingPathComponent("\(name) Album", isDirectory: true)
            try FileManager.default.createDirectory(at: album, withIntermediateDirectories: true)
            try tone(album.appendingPathComponent("\(name) Song.m4a"), seconds: 3, hz: 330 + 110 * Double(i))
        }
        let app = launch(["-debugMusicFolder", dir.path])
        allMusic(app)
        _ = album(app, "Kept Album")
        album(app, "Moved Album").press(forDuration: 1.2)
        app.buttons["Move to collection…"].tap()
        let new = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'move-new-'")).firstMatch
        XCTAssertTrue(new.waitForExistence(timeout: 5), "New collection…")
        new.tap()
        let name = "Shelf \(UUID().uuidString.prefix(4))"
        let field = app.alerts.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 5), "its name")
        field.typeText(name)
        app.alerts.buttons["Move"].tap()

        for _ in 0..<5 where !app.navigationBars["Listen"].waitForExistence(timeout: 1) { app.navigationBars.buttons.element(boundBy: 0).tap() }
        let shelf = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
        for _ in 0..<4 where !shelf.waitForExistence(timeout: 5) { app.swipeUp() }
        shelf.tap()
        let tabs = app.segmentedControls.firstMatch
        XCTAssertTrue(tabs.waitForExistence(timeout: 10), "the collection's tabs")
        tabs.buttons["Artists"].tap()
        let artist = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'artist-'")).firstMatch
        XCTAssertTrue(artist.waitForExistence(timeout: 10), "the artist")
        artist.tap()
        XCTAssertTrue(song(app, "Moved Song").waitForExistence(timeout: 10), "the collection's song")
        shot(app, "artist-in-collection")
        XCTAssertFalse(song(app, "Kept Song").exists, "a song outside the collection")

        // On through a song's menu, to its album and back to its artist.
        song(app, "Moved Song").press(forDuration: 1.2)
        app.buttons["Go to album"].tap()
        XCTAssertTrue(app.buttons["music-play"].waitForExistence(timeout: 10), "the album")
        song(app, "Moved Song").press(forDuration: 1.2)
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Go to ' AND label != 'Go to album'")).firstMatch.tap()
        XCTAssertTrue(app.buttons["album-cell-Moved Album"].waitForExistence(timeout: 10), "the artist again")
        XCTAssertFalse(song(app, "Kept Song").exists, "a song outside the collection")
    }

    /// Rescan now finds a file added to a picked folder.
    func testRescanFindsANewFile() throws {
        let dir = try folder("Rescan")
        try tone(dir.appendingPathComponent("First.m4a"), seconds: 3, hz: 440)
        let app = launch(["-debugMusicFolder", dir.path])
        allMusic(app)
        album(app, dir.lastPathComponent).tap()
        XCTAssertTrue(song(app, "First").waitForExistence(timeout: 10))
        XCTAssertFalse(song(app, "Second").exists)

        try tone(dir.appendingPathComponent("Second.m4a"), seconds: 3, hz: 550)
        app.tabBars.buttons["Listen"].tap()
        for _ in 0..<5 where !app.navigationBars["Listen"].waitForExistence(timeout: 1) { app.navigationBars.buttons.element(boundBy: 0).tap() }
        app.buttons["listen-more"].tap()
        app.buttons["Find music on this phone"].tap()
        let rescan = app.buttons["media-rescan"]
        XCTAssertTrue(app.reveal(rescan, timeout: 10))
        rescan.tap()
        let found = NSPredicate { _, _ in app.staticTexts["media-rescan-state"].label.hasPrefix("Found") }
        expectation(for: found, evaluatedWith: nil)
        waitForExpectations(timeout: 30)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        allMusic(app)
        album(app, dir.lastPathComponent).tap()
        XCTAssertTrue(song(app, "Second").waitForExistence(timeout: 10), "Rescan now found the new file")
    }
}
