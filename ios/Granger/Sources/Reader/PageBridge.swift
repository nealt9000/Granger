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
            WKUserScript(source: spokenIPA, injectionTime: .atDocumentEnd, forMainFrameOnly: true),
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

    /// What VoiceOver says for a pronunciation in phonetic letters (GRA-198). "/ˈaɪ.lənd/" on Island is letters VoiceOver
    /// can't read, broken into pieces. English Wikipedia says each sound in its tooltip ("'i' in 'tide'"), so the label
    /// says those, one after another ("; or" before a second way to say it); a pronunciation without them (another
    /// language's) keeps its letters, named for what they are in the page's language. `role="text"` makes it one element;
    /// inside its link, so the link still opens the key. Only what's spoken changes: the page's look and text stay.
    static let spokenIPA = """
    (function () {
      var es = /^es/i.test(document.documentElement.lang || (document.body && document.body.lang) || '');
      document.querySelectorAll('.IPA').forEach(function (ipa) {
        if (!ipa.textContent.trim()) return;
        var sounds = '', group = null;
        ipa.querySelectorAll('[title]').forEach(function (e) {
          var m = e.title.match(/'([^']+)' in '([^']+)'/);
          if (!m) return;
          sounds += (!sounds ? '' : e.parentNode === group ? ', ' : '; or ') + m[1] + ' in ' + m[2];
          group = e.parentNode;
        });
        var spoken = ipa, link = ipa.querySelector('a[href]');
        if (link) {
          spoken = document.createElement('span');
          while (link.firstChild) spoken.appendChild(link.firstChild);
          link.appendChild(spoken);
        }
        spoken.setAttribute('role', 'text');
        spoken.lang = es ? 'es' : 'en';
        spoken.setAttribute('aria-label', (es ? 'Pronunciación: ' : 'Pronunciation: ') + (sounds || ipa.textContent.trim()));
      });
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
