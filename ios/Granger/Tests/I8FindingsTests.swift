import CryptoKit
import GrangerCoreKit
import WebKit
import XCTest
@testable import Granger

/// Plan I8 Task 1, Neal's Simulator findings, round 1: the pieces that hold each fix without a UI.
final class I8FindingsTests: XCTestCase {
    /// F5: a download is checked in the algorithm its record names: archive.org's sha1 and md5 as well as sha256.
    func testDownloadsCheckSha1AndMd5() throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("i8-hash-\(UUID().uuidString).bin")
        let bytes = Data((0..<(3 << 20)).map { UInt8(truncatingIfNeeded: $0 &* 31) })   // three 1 MB pieces
        try bytes.write(to: file)
        defer { try? FileManager.default.removeItem(at: file) }
        func hex<D: Sequence>(_ d: D) -> String where D.Element == UInt8 { d.map { String(format: "%02x", $0) }.joined() }
        XCTAssertEqual(UrlSessionTransferKt.fileHash(path: file.path, algorithm: .sha256), hex(SHA256.hash(data: bytes)))
        XCTAssertEqual(UrlSessionTransferKt.fileHash(path: file.path, algorithm: .sha1), hex(Insecure.SHA1.hash(data: bytes)))
        XCTAssertEqual(UrlSessionTransferKt.fileHash(path: file.path, algorithm: .md5), hex(Insecure.MD5.hash(data: bytes)))
        XCTAssertNil(UrlSessionTransferKt.fileHash(path: file.path + ".gone", algorithm: .md5))
    }

    /// F6: a trail's step goes back to its place on the stack, or opens it there; Explore is the tab's start.
    func testTrailSteps() {
        let topic = Route.topic(lang: "en", path: "Jaws")
        let subject = Route.subject(id: "film")
        let room = Route.room(subject: "film", facet: "films")
        XCTAssertEqual(TrailPlace.path([subject, room, topic], to: .subject("film")), [subject])
        XCTAssertEqual(TrailPlace.path([subject, room, topic], to: .room(subject: "film", facet: "films")), [subject, room])
        XCTAssertEqual(TrailPlace.path([topic], to: .subject("film")), [topic, subject])
        XCTAssertEqual(TrailPlace.path([subject, room], to: .explore), [])
    }

    /// F8: a tab tapped in the tab bar shows its start, and only that tab's stack is emptied.
    func testTabTapClearsOnlyThatTab() {
        var home: [Route] = [.games], search: [Route] = [.archive], explore: [Route] = [.subject(id: "film")]
        var library: [Route] = [.collection(id: "c:books")], listen: [Route] = [.librivox]
        RootView.clear(.library, home: &home, search: &search, explore: &explore, library: &library, listen: &listen)
        XCTAssertEqual(library, [])
        XCTAssertEqual(home, [.games])
        XCTAssertEqual(explore, [.subject(id: "film")])
        RootView.clear(.explore, home: &home, search: &search, explore: &explore, library: &library, listen: &listen)
        XCTAssertEqual(explore, [])
    }

    /// F12: the language row names the language iOS stored for Granger, mapped to the two the app has words for.
    func testAppLanguageChoice() {
        XCTAssertEqual(AppLanguage.chosen(["es-US", "en-US"]), "es")
        XCTAssertEqual(AppLanguage.chosen(["es-MX"]), "es")
        XCTAssertEqual(AppLanguage.chosen(["en-GB", "es"]), "en")
        XCTAssertEqual(AppLanguage.chosen(["fr-FR", "es-ES"]), "es")
        XCTAssertEqual(AppLanguage.chosen([]), AppLanguage.code)
    }

    /// F7: in Night a page with dark text and no ground of its own (a Gutenberg book's HTML) gets a paper ground; a
    /// page with its own background or light text is left as it is; by day nothing changes.
    @MainActor
    func testNightPaperGround() async throws {
        let plain = "<html><body style='color:#000'><p>Chapter I</p></body></html>"
        let night = try await ground(plain, dark: true)
        XCTAssertEqual(night, "rgb(255, 255, 255)")
        let day = try await ground(plain, dark: false)
        XCTAssertEqual(day, "rgba(0, 0, 0, 0)")
        let own = try await ground("<html><body style='background:#123456;color:#000'><p>x</p></body></html>", dark: true)
        XCTAssertEqual(own, "rgba(0, 0, 0, 0)")
        let light = try await ground("<html><body style='color:#eee'><p>x</p></body></html>", dark: true)
        XCTAssertEqual(light, "rgba(0, 0, 0, 0)")
    }

    /// The root element's computed background after [html] loads with the reader's scripts.
    @MainActor
    private func ground(_ html: String, dark: Bool) async throws -> String {
        let config = WKWebViewConfiguration()
        config.userContentController.addUserScript(WKUserScript(source: PageBridge.paperGround, injectionTime: .atDocumentEnd, forMainFrameOnly: true))
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 320, height: 480), configuration: config)
        web.isOpaque = false
        web.overrideUserInterfaceStyle = dark ? .dark : .light
        let window = UIWindow(frame: web.frame)
        window.addSubview(web)
        window.isHidden = false
        let loaded = Loaded()
        web.navigationDelegate = loaded
        web.loadHTMLString(html, baseURL: nil)
        for _ in 0..<100 where !loaded.done { try await Task.sleep(for: .milliseconds(50)) }
        XCTAssertTrue(loaded.done, "the page loaded")
        let value = try await web.evaluateJavaScript("getComputedStyle(document.documentElement).backgroundColor")
        return value as? String ?? ""
    }

    private final class Loaded: NSObject, WKNavigationDelegate {
        var done = false
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { done = true }
    }
}
