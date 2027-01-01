import UIKit
import GrangerCore

/// Draws a PDF in the reader's theme without laying it out again, so the place and the zoom stay (Android's
/// `showPdfTheme`, GRA-171): PDFKit has no Night or Sepia of its own, so sheets over the page blend with it.
final class PdfThemeOverlay {
    /// Night inverts the page; Sepia lifts black to the e-books' ink, then brings white down to their paper.
    private let night = PdfThemeOverlay.sheet(.white, blend: "differenceBlendMode")
    private let ink = PdfThemeOverlay.sheet(PdfThemeOverlay.sepiaInk, blend: "screenBlendMode")
    private let paper = PdfThemeOverlay.sheet(PdfThemeOverlay.sepiaPaper, blend: "multiplyBlendMode")

    static let sepiaPaper = UIColor(red: 0xFA / 255, green: 0xF4 / 255, blue: 0xE8 / 255, alpha: 1)
    static let sepiaInk = UIColor(red: 0x12 / 255, green: 0x12 / 255, blue: 0x12 / 255, alpha: 1)

    /// Which sheets [prefs] asks for, lowest first.
    static func sheets(_ prefs: ReadingPrefs) -> [String] {
        if prefs.pdfNight { return ["night"] }
        if prefs.pdfSepia { return ["ink", "paper"] }
        return []
    }

    /// The colour around the pages, as the theme leaves it: black, sepia paper, or white.
    static func surround(_ prefs: ReadingPrefs) -> UIColor {
        if prefs.pdfNight { return .black }
        return prefs.pdfSepia ? sepiaPaper : .white
    }

    /// Lays the sheets over [host]'s page; they take no touches.
    func add(to host: UIView) {
        for view in [night, ink, paper] {
            view.frame = host.bounds
            host.addSubview(view)
        }
    }

    func show(_ prefs: ReadingPrefs) {
        let on = Self.sheets(prefs)
        night.isHidden = !on.contains("night")
        ink.isHidden = !on.contains("ink")
        paper.isHidden = !on.contains("paper")
    }

    private static func sheet(_ color: UIColor, blend: String) -> UIView {
        let view = UIView()
        view.backgroundColor = color
        view.layer.compositingFilter = blend
        view.isUserInteractionEnabled = false
        view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.isHidden = true
        return view
    }
}
