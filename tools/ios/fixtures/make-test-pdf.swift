import Foundation
import CoreGraphics
import CoreText
import PDFKit

// A small real PDF for the reader's tests: six pages of text, a title and author, and an outline of three chapters.
// Run by tools/ios/test-fixtures.sh: swift tools/ios/fixtures/make-test-pdf.swift <out.pdf>
let out = URL(fileURLWithPath: CommandLine.arguments[1])
var box = CGRect(x: 0, y: 0, width: 420, height: 595)
let info: [CFString: Any] = [kCGPDFContextTitle: "Field Notes on Knots", kCGPDFContextAuthor: "A. Rigger"]
let drawn = NSMutableData()
let ctx = CGContext(consumer: CGDataConsumer(data: drawn)!, mediaBox: &box, info as CFDictionary)!
let chapters = ["The Reef Knot", "The Bowline", "The Clove Hitch"]
for page in 1...6 {
    ctx.beginPDFPage(nil)
    let chapter = chapters[(page - 1) / 2]
    let text = "\(chapter)\n\nPage \(page). The rope is passed over and under, and drawn tight. A good knot holds when it must and comes undone when asked. Practise it with your eyes shut until your hands know it."
    let attr = NSAttributedString(string: text, attributes: [kCTFontAttributeName as NSAttributedString.Key: CTFontCreateWithName("Times-Roman" as CFString, 16, nil)])
    let frame = CTFramesetterCreateFrame(CTFramesetterCreateWithAttributedString(attr), CFRange(), CGPath(rect: box.insetBy(dx: 40, dy: 50), transform: nil), nil)
    CTFrameDraw(frame, ctx)
    ctx.endPDFPage()
}
ctx.closePDF()

// The outline is appended by hand, as a PDF incremental update: on macOS 27 both PDFDocument.write and
// CGPDFContextSetOutline leave it out of the file.
var pdf = drawn as Data
let source = String(data: pdf, encoding: .isoLatin1)!
func find(_ pattern: String) -> [String] {
    let match = try! NSRegularExpression(pattern: pattern, options: .dotMatchesLineSeparators)
        .matches(in: source, range: NSRange(source.startIndex..., in: source)).last!
    return (1..<match.numberOfRanges).map { String(source[Range(match.range(at: $0), in: source)!]) }
}
let pages = find(#"/Type /Pages\b[^>]*?/Kids \[([^\]]*)\]"#)[0].components(separatedBy: " R").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
let trailer = find(#"trailer\s*<<(.*?)/Size (\d+)(.*?)>>\s*startxref\s*(\d+)"#)
let catalog = find(#"/Root (\d+) 0 R"#)[0]
let catalogBody = find("\\n\(catalog) 0 obj\\s*<<(.*?)>>\\s*endobj")[0]
let first = Int(trailer[1])!   // the first free object number: the outline, then one object per chapter
var offsets: [(Int, Int)] = []
func object(_ number: Int, _ body: String) {
    offsets.append((number, pdf.count))
    pdf.append(Data("\(number) 0 obj\n<<\(body)>>\nendobj\n".utf8))
}
pdf.append(Data("\n".utf8))
object(Int(catalog)!, "\(catalogBody)/Outlines \(first) 0 R ")
object(first, " /Type /Outlines /First \(first + 1) 0 R /Last \(first + chapters.count) 0 R /Count \(chapters.count) ")
for (i, c) in chapters.enumerated() {
    let previous = i > 0 ? "/Prev \(first + i) 0 R " : "", next = i < chapters.count - 1 ? "/Next \(first + i + 2) 0 R " : ""
    object(first + 1 + i, " /Title (\(c)) /Parent \(first) 0 R \(previous)\(next)/Dest [\(pages[i * 2]) R /XYZ 0 595 0] ")
}
let xref = pdf.count
pdf.append(Data("xref\n".utf8))
for (number, offset) in offsets { pdf.append(Data("\(number) 1\n\(String(format: "%010d", offset)) 00000 n \n".utf8)) }
pdf.append(Data("trailer\n<<\(trailer[0])/Size \(first + 1 + chapters.count)\(trailer[2])/Prev \(trailer[3]) >>\nstartxref\n\(xref)\n%%EOF\n".utf8))

let doc = PDFDocument(data: pdf)!
let outline = doc.outlineRoot
let entries = (0..<(outline?.numberOfChildren ?? 0)).map { outline!.child(at: $0)! }
guard entries.map(\.label) == chapters, entries.map({ doc.index(for: $0.destination!.page!) }) == [0, 2, 4] else {
    fatalError("the test PDF came out without its outline")
}
try! pdf.write(to: out)
print("wrote \(out.path), \(doc.pageCount) pages, \(entries.count) chapters")
