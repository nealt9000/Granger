import WebKit
import XCTest
@testable import Granger

/// The web host's routing without the Kotlin core: a fake URL parser and a fake page source.
final class ReaderHostTests: XCTestCase {
    override func setUp() {
        GrangerCoreBridge.parser = { url in
            guard url.hasPrefix("granger-zim://zim/") else { return nil }
            let rest = String(url.dropFirst("granger-zim://zim/".count))
            let noFrag = rest.split(separator: "#", maxSplits: 1).map(String.init)
            let parts = noFrag[0].split(separator: "/", maxSplits: 1).map(String.init)
            guard parts.count == 2 else { return nil }
            return (parts[0], parts[1].removingPercentEncoding ?? parts[1], noFrag.count > 1 ? noFrag[1] : nil)
        }
    }

    private func action(_ s: String) -> LinkAction {
        LinkAction.of(URL(string: s)!, currentPack: "wikipedia_en_online", currentPath: "Moon")
    }

    func testLinks() {
        XCTAssertEqual(action("granger-zim://zim/wikipedia_en_online/Earth"), .article(pack: "wikipedia_en_online", path: "Earth", fragment: nil))
        XCTAssertEqual(action("granger-zim://zim/wikipedia_en_online/Earth#Orbit"), .article(pack: "wikipedia_en_online", path: "Earth", fragment: "Orbit"))
        XCTAssertEqual(action("granger-zim://zim/wikipedia_en_online/Moon#Orbit"), .load)
        XCTAssertEqual(action("granger-zim://zim/wikipedia_es_online/Luna"), .ignore)
        XCTAssertEqual(action("granger-zim://zim/_granger/online.css"), .ignore)
        XCTAssertEqual(action("https://example.org/"), .external(URL(string: "https://example.org/")!))
        XCTAssertEqual(action("mailto:a@b.c"), .system(URL(string: "mailto:a@b.c")!))
        XCTAssertEqual(action("javascript:alert(1)"), .ignore)
        XCTAssertEqual(action("file:///etc/passwd"), .ignore)
    }

    func testMimeSplit() {
        XCTAssertEqual(ZimSchemeHandler.split("text/html; charset=utf-8").0, "text/html")
        XCTAssertEqual(ZimSchemeHandler.split("text/html; charset=utf-8").1, "utf-8")
        XCTAssertEqual(ZimSchemeHandler.split("image/png").1, nil)
        XCTAssertEqual(ZimSchemeHandler.split("text/css").1, "utf-8")
    }

    private final class Loaded: NSObject, WKNavigationDelegate {
        var done = false
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { done = true }
    }

    /// GRA-198: a pronunciation in phonetic letters, in Wikipedia's own HTML (Island, Paris, Madrid), has words for
    /// VoiceOver, as one element, and its text and link stay as they were. `AccessibilityTests` audits the reader, but on
    /// whichever article the day brings.
    @MainActor
    func testAPronunciationHasWordsForVoiceOver() async throws {
        let island = """
        <span class="IPA nopopups noexcerpt" lang="en-fonipa"><a href="./Help:IPA/English" title="Help:IPA/English">/<span style="border-bottom:1px dotted">\
        <span title="/ˈ/: primary stress follows">ˈ</span><span title="/aɪ/: 'i' in 'tide'">aɪ</span><span title="/./: syllable break">.</span>\
        <span title="'l' in 'lie'">l</span><span title="/ə/: 'a' in 'about'">ə</span><span title="'n' in 'nigh'">n</span><span title="'d' in 'dye'">d</span></span>/</a></span>
        """
        let paris = #"<span class="IPA nowrap" lang="fr-Latn-fonipa"><a href="./Help:IPA/French" title="Help:IPA/French"><span>[</span>paʁi<span>]</span></a></span>"#
        let madrid = #"<span title="Representación en el Alfabeto Fonético Internacional (IPA o AFI)" class="IPA">maˈðɾið</span>"#
        let either = """
        <span class="IPA" lang="en-fonipa"><a href="./Help:IPA/English">/<span><span title="'n' in 'nigh'">n</span><span title="/iː/: 'ee' in 'fleece'">iː</span></span>, \
        <span><span title="'n' in 'nigh'">n</span><span title="/aɪ/: 'i' in 'tide'">aɪ</span></span>/</a></span>
        """
        for (lang, html, label, text) in [
            ("en", either, "Pronunciation: n in nigh, ee in fleece; or n in nigh, i in tide", "/niː, naɪ/"),
            ("en", island, "Pronunciation: i in tide, l in lie, a in about, n in nigh, d in dye", "/ˈaɪ.lənd/"),
            ("en", paris, "Pronunciation: [paʁi]", "[paʁi]"),
            ("es", madrid, "Pronunciación: maˈðɾið", "maˈðɾið"),
        ] {
            let config = WKWebViewConfiguration()
            PageBridge.userScripts().forEach(config.userContentController.addUserScript)
            let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 320, height: 480), configuration: config)
            let loaded = Loaded()
            web.navigationDelegate = loaded
            web.loadHTMLString("<html><body lang=\"\(lang)\"><p>A word (\(html)) here.</p></body></html>", baseURL: nil)
            for _ in 0..<100 where !loaded.done { try await Task.sleep(for: .milliseconds(50)) }
            XCTAssertTrue(loaded.done, "the page loaded")
            let said = try await web.evaluateJavaScript("[...document.querySelectorAll('[role=text]')].map(e => e.getAttribute('aria-label') + '|' + e.textContent)") as? [String]
            XCTAssertEqual(said, [label + "|" + text])
            let links = try await web.evaluateJavaScript("[...document.querySelectorAll('a')].map(a => a.textContent)") as? [String]
            XCTAssertEqual(links, html.contains("<a ") ? [text] : [], "the link to the key stays")
        }
    }
}
