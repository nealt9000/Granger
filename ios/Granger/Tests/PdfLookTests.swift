import PDFKit
import XCTest
import GrangerCore
@testable import Granger

/// How a PDF looks: its cover past a blank first page (GRA-071), and the theme's sheets (GRA-171).
final class PdfLookTests: XCTestCase {
    /// A PDF whose pages are blank except those in [marked], which have a black block in the middle.
    private func pdf(pages: Int, marked: Set<Int>) -> PDFDocument {
        let bounds = CGRect(x: 0, y: 0, width: 300, height: 400)
        let data = UIGraphicsPDFRenderer(bounds: bounds).pdfData { ctx in
            for page in 0..<pages {
                ctx.beginPage()
                if marked.contains(page) {
                    UIColor.black.setFill()
                    ctx.fill(CGRect(x: 75, y: 150, width: 150, height: 100))
                }
            }
        }
        return PDFDocument(data: data)!
    }

    private func isBlankCover(pages: Int, marked: Set<Int>) throws -> Bool {
        PdfKitCovers.isBlank(try XCTUnwrap(PdfKitCovers.cover(pdf(pages: pages, marked: marked), heightPx: 200)))
    }

    func testABlankFirstPageGivesWayToTheFirstWithSomethingOnIt() throws {
        XCTAssertFalse(try isBlankCover(pages: 3, marked: [2]))
    }

    func testOnlyTheFirstFivePagesAreLookedAt() throws {
        XCTAssertFalse(try isBlankCover(pages: 8, marked: [4]))
        XCTAssertTrue(try isBlankCover(pages: 8, marked: [5]))
    }

    func testAOnePageBlankPdfKeepsItsPage() throws {
        XCTAssertTrue(try isBlankCover(pages: 1, marked: []))
    }

    func testTheThemeSheetsFollowTheReadersChoice() {
        func prefs(_ theme: ReadingTheme) -> ReadingPrefs {
            ReadingPrefs(typeface: .serif, fontScale: 1, lineHeight: 1.5, margins: 1, align: .start, theme: theme, appNight: false,
                         pdfScroll: false, pdfFitWidth: false, wikiTextZoom: 100, referenceLinks: .light, topicFirst: true, wikiOwnLook: false)
        }
        XCTAssertEqual(PdfThemeOverlay.sheets(prefs(.day)), [])
        XCTAssertEqual(PdfThemeOverlay.sheets(prefs(.sepia)), ["ink", "paper"])
        XCTAssertEqual(PdfThemeOverlay.sheets(prefs(.night)), ["night"])
    }
}
