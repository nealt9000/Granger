import Foundation
import GrangerCoreKit

/// The few core calls the web host needs, kept in one place so the host's tests needn't load the Kotlin core.
enum GrangerCoreBridge {
    /// Overridden by tests; the real one asks the core's ZimUrls.
    nonisolated(unsafe) static var parser: (String) -> (pack: String, path: String, fragment: String?)? = { url in
        guard let z = GrangerCoreEntry.shared.parseZimUrl(url: url) else { return nil }
        return (z.packId, z.path, z.fragment)
    }

    static func parse(_ url: String) -> (pack: String, path: String, fragment: String?)? { parser(url) }

    static func url(pack: String, path: String, fragment: String? = nil) -> String {
        GrangerCoreEntry.shared.zimUrl(packId: pack, path: path, fragment: fragment)
    }
}

/// Static page pieces from the core.
enum GrangerCoreEntryAccess {
    static var onlineCss: String { GrangerCoreEntry.shared.onlineCss }

    /// The marker of a page that links to the online stylesheet, looked for in its bytes before any decoding.
    static let stylesheetMarker = Data("_granger/online.css".utf8)

    /// An online page with the stylesheet inside it rather than linked (Plan I8 G10, G11), as Android serves it; any
    /// other page as it was.
    static func inlineStylesheet(_ data: Data) -> Data {
        guard data.range(of: stylesheetMarker) != nil, let html = String(data: data, encoding: .utf8) else { return data }
        return Data(GrangerCoreEntry.shared.inlineStylesheet(html: html).utf8)
    }
}
