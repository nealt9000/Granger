import XCTest

/// Plan I5 Task 8: read aloud with the Owl (sherpa-onnx through AVAudioEngine), the mini player above the tab bar, Listen's
/// Reading part, the sleep timer, and coming back to the saved sentence. The voice comes in through `-debugVoice`
/// (TEST_RUNNER_GRANGER_TEST_VOICE: the catalog's Owl zip unpacked), the book through `-debugBook`
/// (GRANGER_TEST_EPUB) and the article's pack through `-debugPack` (GRANGER_TEST_ZIM); skipped without them.
final class ReadAloudUITests: XCTestCase {
    /// Plan LB3 round 3: the next run (the unit tests' host is this app) doesn't inherit this class's data.
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private func env(_ key: String) throws -> String {
        guard let v = ProcessInfo.processInfo.environment[key], !v.isEmpty else { throw XCTSkip("no \(key): run through tools/ios/test.sh") }
        return v
    }

    private func launch(_ extra: [String]) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                               "-reading.font_scale", "1.0", "-reading.theme", "APP", "-voice.speed", "1.0"] + extra
        app.launch()
        return app
    }

    private func shot(_ app: XCUIApplication, _ name: String) {
        if let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"] {
            try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
            try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/\(name).png"))
        }
    }

    private func showBookBars(_ app: XCUIApplication) {
        let label = app.staticTexts["book-progress"]
        if label.exists && label.isHittable { return }
        for _ in 0..<3 {
            app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)).tap()
            if label.waitForExistence(timeout: 3) { return }
        }
        XCTFail("the bars come back")
    }

    private func waitFor(_ element: XCUIElement, label text: String, timeout: TimeInterval = 20) {
        expectation(for: NSPredicate(format: "label CONTAINS %@", text), evaluatedWith: element)
        waitForExpectations(timeout: timeout)
    }

    /// The book: Listen starts the Owl, the mini player shows it reading and pauses it; Listen's Reading part shows the
    /// sentence; after the app is closed, Listen offers to resume the book and goes on at the same sentence.
    func testReadAloudInABookPauseFromTheMiniPlayerAndResumeAtTheSavedSentence() throws {
        let voice = try env("GRANGER_TEST_VOICE")
        let epub = try env("GRANGER_TEST_EPUB")
        let app = launch(["-debugVoice", voice, "-debugBook", epub])
        XCTAssertTrue(app.staticTexts["book-progress"].waitForExistence(timeout: 30), "the book opens")
        showBookBars(app)
        let listen = app.buttons["book-listen"]
        XCTAssertTrue(listen.waitForExistence(timeout: 10), "Listen in the book's bar")
        listen.tap()

        let mini = app.otherElements["mini-player"]
        XCTAssertTrue(mini.waitForExistence(timeout: 30), "the mini player above the tab bar")
        let pause = app.buttons["mini-play-pause"]
        waitFor(pause, label: "Pause", timeout: 30)
        sleep(4)   // a few sentences heard
        shot(app, "readaloud-book-reading")
        pause.tap()
        waitFor(pause, label: "Play")
        shot(app, "readaloud-mini-paused")

        // Listen's Reading part: the sentence the voice stopped on.
        app.tabBars.buttons["Listen"].tap()
        let sentence = app.staticTexts["listen-sentence"]
        XCTAssertTrue(sentence.waitForExistence(timeout: 10), "Listen shows the sentence")
        let stoppedOn = sentence.label
        XCTAssertFalse(stoppedOn.isEmpty)
        shot(app, "readaloud-listen")

        // Closed and opened again: Listen resumes the book at that sentence.
        app.terminate()
        let again = launch([])
        again.tabBars.buttons["Listen"].tap()
        let resume = again.buttons["listen-resume"]
        XCTAssertTrue(resume.waitForExistence(timeout: 15), "Resume the last thing read")
        XCTAssertTrue(resume.label.contains("Pride"), "names the book: \(resume.label)")
        resume.tap()
        let resumed = again.staticTexts["listen-sentence"]
        XCTAssertTrue(resumed.waitForExistence(timeout: 30))
        XCTAssertEqual(resumed.label, stoppedOn, "goes on at the saved sentence")
        shot(again, "readaloud-resumed")
        again.buttons["listen-stop"].tap()
    }

    /// GRA-244: from Listen, one tap on the mini player is the book again, at the spoken sentence (not where the pages
    /// were turned to afterwards), and Back is Listen.
    func testTheMiniPlayerOpensTheBookBeingReadAtTheSpokenPlace() throws {
        let voice = try env("GRANGER_TEST_VOICE")
        let epub = try env("GRANGER_TEST_EPUB")
        let app = launch(["-debugVoice", voice, "-debugBook", epub])
        let progress = app.staticTexts["book-progress"]
        XCTAssertTrue(progress.waitForExistence(timeout: 30), "the book opens")
        showBookBars(app)
        app.buttons["book-listen"].tap()
        let pause = app.buttons["mini-play-pause"]
        waitFor(pause, label: "Pause", timeout: 30)
        sleep(3)
        pause.tap()
        waitFor(pause, label: "Play")
        sleep(2)
        showBookBars(app)
        let spoken = progress.label
        shot(app, "gra244-book-spoken-place")
        // Pages turned by hand while it's paused: the saved place moves on, the spoken one doesn't.
        for _ in 0..<8 {
            app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
            usleep(700_000)
        }
        showBookBars(app)
        XCTAssertNotEqual(progress.label, spoken, "the pages were turned")
        app.tabBars.buttons["Listen"].tap()
        XCTAssertTrue(app.staticTexts["listen-sentence"].waitForExistence(timeout: 10))
        let open = app.buttons["mini-open-page"]
        XCTAssertTrue(open.waitForExistence(timeout: 5), "the mini player's Open book")
        shot(app, "gra244-listen-with-open-book")
        open.tap()
        XCTAssertTrue(app.descendants(matching: .any)["book-page"].firstMatch.waitForExistence(timeout: 20), "the reader, on Listen's stack")
        sleep(3)
        showBookBars(app)
        shot(app, "gra244-back-in-the-book")
        XCTAssertEqual(progress.label, spoken, "at the spoken place")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(app.staticTexts["listen-sentence"].waitForExistence(timeout: 10), "Back is Listen")
        app.buttons["listen-stop"].tap()
    }

    /// GRA-033: at the largest text size Listen's controls stay where they are as the sentences change, on screen.
    func testListenControlsStayPutAtTheLargestText() throws {
        let voice = try env("GRANGER_TEST_VOICE")
        let zim = try env("GRANGER_TEST_ZIM")
        let app = launch(["-debugVoice", voice, "-debugPack", zim, "-debugPackReader", "YES",
                          "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
        XCTAssertTrue(app.webViews.firstMatch.waitForExistence(timeout: 30), "the pack's page in the reader")
        let listen = app.buttons["reader-listen"]
        XCTAssertTrue(listen.waitForExistence(timeout: 20), "Listen in the reader's bar")
        sleep(2)
        listen.tap()
        let pause = app.buttons["mini-play-pause"]
        waitFor(pause, label: "Pause", timeout: 30)
        pause.tap()
        waitFor(pause, label: "Play")
        app.tabBars.buttons["Listen"].tap()
        let sentence = app.staticTexts["listen-sentence"]
        XCTAssertTrue(sentence.waitForExistence(timeout: 10))
        let play = app.buttons["listen-play-pause"]
        XCTAssertTrue(play.isHittable, "on screen without scrolling")
        let stop = app.buttons["listen-stop"]
        let before = (play.frame.minY, stop.frame.minY)
        var heights: Set<CGFloat> = [sentence.frame.height]
        for i in 1...6 {
            let was = sentence.label
            app.buttons["Next sentence"].tap()
            expectation(for: NSPredicate(format: "label != %@", was), evaluatedWith: sentence)
            waitForExpectations(timeout: 10)
            heights.insert(sentence.frame.height)
            XCTAssertEqual(play.frame.minY, before.0, accuracy: 1, "Play after \(i)")
            XCTAssertEqual(stop.frame.minY, before.1, accuracy: 1, "Stop after \(i)")
        }
        XCTAssertGreaterThan(heights.count, 1, "the sentences were of different heights")
        shot(app, "readaloud-largest-text")
        stop.tap()
    }

    /// The sleep timer: set from Listen, it says when it stops; cancelled, it's off; End of chapter says so.
    func testSleepTimer() throws {
        let voice = try env("GRANGER_TEST_VOICE")
        let epub = try env("GRANGER_TEST_EPUB")
        let app = launch(["-debugVoice", voice, "-debugBook", epub])
        XCTAssertTrue(app.staticTexts["book-progress"].waitForExistence(timeout: 30))
        showBookBars(app)
        app.buttons["book-listen"].tap()
        XCTAssertTrue(app.otherElements["mini-player"].waitForExistence(timeout: 30))
        app.tabBars.buttons["Listen"].tap()
        let sleepRow = app.buttons["listen-sleep"]
        XCTAssertTrue(app.reveal(sleepRow, timeout: 10))
        let state = app.staticTexts["listen-sleep-state"]
        XCTAssertEqual(state.label, "Off")
        // A tap while the last sheet is still going away can be lost: tried again until the sheet is up.
        func openSleep() {
            // The last sheet gone first, so its rows aren't taken for the new one's.
            _ = app.buttons["sleep-5"].waitForNonExistence(timeout: 5)
            for _ in 0..<3 {
                XCTAssertTrue(app.reveal(sleepRow))
                sleepRow.tap()
                if app.buttons["sleep-5"].waitForExistence(timeout: 3) || app.buttons["sleep-cancel"].exists { return }
            }
        }
        openSleep()
        XCTAssertTrue(app.reveal(app.buttons["sleep-5"], timeout: 10)); app.buttons["sleep-5"].tap()
        waitFor(state, label: "Stops in 4:")
        shot(app, "readaloud-sleep")
        openSleep()
        XCTAssertTrue(app.reveal(app.buttons["sleep-cancel"], timeout: 10)); app.buttons["sleep-cancel"].tap()
        waitFor(state, label: "Off")
        // Paused, so the page holds still: at the accessibility sizes each new sentence moves the rows under the sentences.
        app.buttons["mini-play-pause"].tap()
        openSleep()
        let chapterButton = app.buttons["sleep-chapter"]
        XCTAssertTrue(app.reveal(chapterButton, timeout: 10)); chapterButton.tap()
        waitFor(state, label: "End of chapter")
        XCTAssertTrue(app.reveal(app.buttons["listen-stop"]))
        app.buttons["listen-stop"].tap()
    }

    /// An article from a pack: Listen reads it and the mini player pauses it.
    func testReadAloudInAnArticle() throws {
        let voice = try env("GRANGER_TEST_VOICE")
        let zim = try env("GRANGER_TEST_ZIM")
        let app = launch(["-debugVoice", voice, "-debugPack", zim, "-debugPackReader", "YES"])
        XCTAssertTrue(app.webViews.firstMatch.waitForExistence(timeout: 30), "the pack's page in the reader")
        let listen = app.buttons["reader-listen"]
        XCTAssertTrue(listen.waitForExistence(timeout: 20), "Listen in the reader's bar")
        sleep(2)
        listen.tap()
        let pause = app.buttons["mini-play-pause"]
        XCTAssertTrue(pause.waitForExistence(timeout: 30), "the mini player")
        waitFor(pause, label: "Pause", timeout: 30)
        shot(app, "readaloud-article")
        pause.tap()
        waitFor(pause, label: "Play")
        app.tabBars.buttons["Listen"].tap()
        XCTAssertTrue(app.staticTexts["listen-sentence"].waitForExistence(timeout: 10))
        // GRA-244: one tap back to the article.
        app.buttons["mini-open-page"].tap()
        XCTAssertTrue(app.buttons["reader-listen"].waitForExistence(timeout: 20) && app.webViews.firstMatch.waitForExistence(timeout: 20), "the article again")
        shot(app, "gra244-back-in-the-article")
        app.tabBars.buttons["Listen"].tap()
        if !app.buttons["listen-stop"].waitForExistence(timeout: 3) { app.tabBars.buttons["Listen"].tap() }
        app.buttons["listen-stop"].tap()
        // The voice goes from the mini player; since Plan I6 Task 7 the last song or book stays there, paused, when there
        // is one (Android's restore()), so the mini player either goes or shows that, not the voice.
        XCTAssertTrue(app.staticTexts["listen-sentence"].waitForNonExistence(timeout: 10), "the voice is stopped")
        let mini = app.otherElements["mini-player"]
        if mini.exists {
            XCTAssertEqual(app.buttons["mini-play-pause"].label, "Play", "what's left there is paused")
            XCTAssertFalse(app.staticTexts["mini-music"].exists)
            XCTAssertFalse(app.buttons["mini-secondary"].label == "Back a sentence", "not the voice")
        }
    }

    // MARK: Plan G24: the voice follows the text's language

    private let spanishText = "El sol es una estrella. La luz del sol llega a la Tierra en unos ocho minutos y es muy fuerte. Las plantas la usan para crecer."

    /// Clean data without the no-Spanish-voice note answered, for the note's own test.
    private var argsWithNote: [String] {
        var a = CleanData.args
        if let i = a.firstIndex(of: "-g24.noVoiceNoted") { a.removeSubrange(i...(i + 1)) }
        return a
    }

    private func openVoiceSettings(_ app: XCUIApplication) {
        app.tabBars.buttons["Home"].tap()
        let gear = app.navigationBars.buttons["Settings"]
        XCTAssertTrue(gear.waitForExistence(timeout: 20), "Home's Settings button")
        gear.tap()
        let row = app.descendants(matching: .any)["settings-voice"].firstMatch
        XCTAssertTrue(app.reveal(row), "Settings' Voice row")
        row.tap()
    }

    /// No Spanish voice on the phone (hidden with `-g24.noOtherVoices`): the Owl reads the Spanish text, a note says so
    /// once, and Settings' Spanish text row says there's none.
    func testASpanishTextWithNoSpanishVoiceIsReadByTheChosenVoiceWithANoteOnce() throws {
        let voice = try env("GRANGER_TEST_VOICE")
        let app = XCUIApplication()
        app.launchArguments = argsWithNote + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                                              "-voice.speed", "1.0", "-g24.noOtherVoices", "YES", "-debugVoice", voice, "-debugReadText", spanishText]
        app.launch()
        let note = app.alerts["No Spanish voice"]
        XCTAssertTrue(note.waitForExistence(timeout: 30), "the note")
        XCTAssertTrue(note.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "Owl")).firstMatch.exists, "it names the voice that reads: \(note.debugDescription)")
        XCTAssertTrue(note.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "Read & Speak")).firstMatch.exists, "it says where to add one")
        shot(app, "g24-no-voice-note")
        note.buttons["OK"].tap()
        XCTAssertTrue(note.waitForNonExistence(timeout: 5))
        let line = app.staticTexts["mini-subtitle"]
        XCTAssertTrue(line.waitForExistence(timeout: 20), "the mini player")
        XCTAssertFalse(line.label.contains("Spanish voice"), "the chosen voice reads, so nothing more is said")
        openVoiceSettings(app)
        let reads = app.staticTexts["voice-spanish-reads"]
        XCTAssertTrue(app.reveal(reads), "the Spanish text row")
        XCTAssertEqual(reads.label, "No Spanish voice on this phone")
        shot(app, "g24-settings-none")
        app.terminate()

        // Once: the next Spanish text says nothing.
        let again = XCUIApplication()
        again.launchArguments = app.launchArguments
        again.launch()
        XCTAssertTrue(again.staticTexts["mini-subtitle"].waitForExistence(timeout: 30), "reading again")
        XCTAssertFalse(again.alerts["No Spanish voice"].waitForExistence(timeout: 5), "the note was shown once")
    }

    /// With the Simulator's Spanish voices: a Spanish text is read in the best one and the mini player says so; Settings'
    /// Spanish text row says Automatic with that voice, and its list picks another. Skipped where the Simulator has none.
    func testASpanishTextIsReadInTheSpanishVoiceAndSettingsPicksIt() throws {
        let voice = try env("GRANGER_TEST_VOICE")
        let app = launch(["-debugVoice", voice, "-debugReadText", spanishText])
        let line = app.staticTexts["mini-subtitle"]
        XCTAssertTrue(line.waitForExistence(timeout: 30), "the mini player")
        sleep(2)
        let heard = line.label
        shot(app, "g24-spanish-voice-mini")
        app.buttons["mini-play-pause"].tap()
        openVoiceSettings(app)
        let reads = app.staticTexts["voice-spanish-reads"]
        XCTAssertTrue(app.reveal(reads), "the Spanish text row")
        if reads.label == "No Spanish voice on this phone" {
            XCTAssertFalse(heard.contains("Spanish voice"))
            throw XCTSkip("this Simulator has no Spanish voice: add one in its Settings, Accessibility, Read & Speak, Voices")
        }
        XCTAssertTrue(heard.contains("Spanish voice"), "the mini player names the Spanish voice: \(heard)")
        XCTAssertTrue(reads.label.hasPrefix("Automatic · "), reads.label)
        shot(app, "g24-settings-automatic")
        app.buttons["voice-spanish"].tap()
        XCTAssertTrue(app.buttons["voice-spanish-automatic"].waitForExistence(timeout: 10), "Automatic first")
        let rows = app.buttons.matching(identifier: "voice-spanish-row")
        XCTAssertGreaterThan(rows.count, 0, "the phone's Spanish voices")
        shot(app, "g24-spanish-list")
        let last = rows.element(boundBy: rows.count - 1)
        let picked = last.staticTexts.firstMatch.label
        last.tap()
        XCTAssertTrue(reads.waitForExistence(timeout: 10), "back on Voice")
        // A picked voice is named alone, without "Automatic".
        expectation(for: NSPredicate(format: "label == %@", picked), evaluatedWith: reads)
        waitForExpectations(timeout: 10)
    }
}

