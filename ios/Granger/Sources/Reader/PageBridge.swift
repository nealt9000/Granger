import Foundation
import GrangerCoreKit
import WebKit

/// The scripts every reader page gets: a shim giving the shared tap/link script the `GrangerBridge` object Android's
/// WebView provides (posting to `webkit.messageHandlers.granger`), then the script itself (from the core).
enum PageBridge {
    static let handlerName = "granger"

    static var shim: String {
        """
        window.GrangerBridge = {
          noteLink: function (href, text) { window.webkit.messageHandlers.\(handlerName).postMessage({ op: 'noteLink', href: href, text: text }); },
          toggleChrome: function () { window.webkit.messageHandlers.\(handlerName).postMessage({ op: 'toggleChrome' }); },
          onUserScroll: function (dy, byHand) { window.webkit.messageHandlers.\(handlerName).postMessage({ op: 'userScroll', dy: dy, byHand: byHand }); },
          onBoxScroll: function (fraction) {}
        };
        """
    }

    static func userScripts() -> [WKUserScript] {
        [
            WKUserScript(source: shim, injectionTime: .atDocumentStart, forMainFrameOnly: true),
            WKUserScript(source: GrangerCoreEntry.shared.tapScript, injectionTime: .atDocumentEnd, forMainFrameOnly: true),
            // Read aloud's side of the page (Plan I5 Task 8): Android's script, marks by the CSS Custom Highlight API.
            WKUserScript(source: GrangerCoreEntry.shared.readAloudScript, injectionTime: .atDocumentEnd, forMainFrameOnly: true),
            WKUserScript(source: paperGround, injectionTime: .atDocumentEnd, forMainFrameOnly: true),
        ]
    }

    /// Night's ground under a page that has none of its own (Plan I8 F7). The web view is clear over the app's Night
    /// green, so a pack's page that sets dark text and no background (a Project Gutenberg book's HTML) read black on dark
    /// green. Such a page gets a paper ground in Night, keeping its own colours, as a PDF's page keeps its paper; a page
    /// with a background, or light text of its own (Granger's online pages in Night), is left alone. Android darkens such
    /// pages instead (the WebView's algorithmic darkening), which WebKit doesn't have.
    static let paperGround = """
    (function () {
      var root = document.documentElement;
      function clear(c) { return !c || c === 'transparent' || /rgba\\([^)]*,\\s*0\\)$/.test(c); }
      function dark(c) {
        var m = (c || '').match(/[\\d.]+/g);
        if (!m || m.length < 3) return false;
        return (0.2126 * m[0] + 0.7152 * m[1] + 0.0722 * m[2]) / 255 < 0.5;
      }
      function fit() {
        var night = window.matchMedia('(prefers-color-scheme: dark)').matches;
        if (root.dataset.grangerPaper) {
          if (!night) { root.style.removeProperty('background-color'); delete root.dataset.grangerPaper; }
          return;
        }
        var body = document.body;
        if (!night || !body) return;
        if (!clear(getComputedStyle(root).backgroundColor) || !clear(getComputedStyle(body).backgroundColor)) return;
        if (!dark(getComputedStyle(body).color)) return;
        root.style.setProperty('background-color', '#ffffff');
        root.dataset.grangerPaper = '1';
      }
      fit();
      window.matchMedia('(prefers-color-scheme: dark)').addEventListener('change', fit);
    })();
    """

    /// Text size as Android's Aa sets it: the page's text scaled, its layout kept.
    static func textScaleScript(_ scale: Double) -> String {
        "document.documentElement.style.webkitTextSizeAdjust = '\(Int((scale * 100).rounded()))%';"
    }

    /// Scrolls to a section's anchor.
    static func scrollScript(anchor: String) -> String {
        let escaped = anchor.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "'", with: "\\'")
        return "var e = document.getElementById('\(escaped)'); if (e) { e.scrollIntoView({ block: 'start' }); }"
    }
}

/// What a tapped link in a reader page should do (Android's `linkAction`, same outcomes).
enum LinkAction: Equatable {
    /// Let the web view follow it (a fragment in the same page).
    case load
    /// Another article in the same source: open its topic page.
    case article(pack: String, path: String, fragment: String?)
    /// Outside Granger: the in-app browser.
    case external(URL)
    /// mail, phone: the system.
    case system(URL)
    case ignore

    static func of(_ url: URL, currentPack: String, currentPath: String) -> LinkAction {
        switch url.scheme?.lowercased() {
        case ZimSchemeHandler.scheme:
            guard let p = GrangerCoreBridge.parse(url.absoluteString) else { return .ignore }
            if p.pack == ZimSchemeHandler.appPack { return .ignore }
            if p.pack == currentPack && p.path == currentPath { return .load }
            if p.pack != currentPack { return .ignore }
            if p.path.hasPrefix("_img/") || p.path.hasPrefix("_assets_/") { return .ignore }
            return .article(pack: p.pack, path: p.path, fragment: p.fragment)
        case "http", "https":
            return .external(url)
        case "mailto", "tel", "sms":
            return .system(url)
        default:
            return .ignore
        }
    }
}
