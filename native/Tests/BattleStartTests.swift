import XCTest
import CoreGraphics
@testable import RumbleCore

final class BattleStartTests: XCTestCase {
    private var assets: URL { URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("static") }
    private func fixture(_ name: String) throws -> Frame {
        try Frame(data: Data(contentsOf: Bundle.module.resourceURL!.appendingPathComponent("Fixtures/\(name).png")))
    }
    func testStartWithoutClockAtDifferentObjectSizesAndPadding() throws {
        let original = try fixture("battle-prestart"), templates = TemplateLibrary(root: assets)
        for scale in [0.4,0.65,1.0,1.25] {
            let w = Int(Double(original.width)*scale), h = Int(Double(original.height)*scale), padding = 30
            let c = CGContext(data: nil,width: w+padding*2,height: h+padding*2,bitsPerComponent: 8,bytesPerRow: (w+padding*2)*4,
                              space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
            c.setFillColor(CGColor(gray: 0,alpha: 1)); c.fill(CGRect(x: 0,y: 0,width: w+padding*2,height: h+padding*2))
            c.draw(original.image,in: CGRect(x: padding,y: padding,width: w,height: h))
            let f = try Frame(image: c.makeImage()!)
            let text = try TextRecognizer().recognize(f)
            let noClock = TextSnapshot(tokens: text.tokens.filter { TextSnapshot.cleaned($0.text) == "开始" },viewport: f.bounds)
            XCTAssertFalse(noClock.hasTimer)
            let result = try XCTUnwrap(BattleStartDetector().find(f,text: noClock,templates: templates),"scale \(scale)")
            XCTAssertEqual(result.center.x,907.5*scale+Double(padding),accuracy: 12*scale)
            XCTAssertEqual(result.center.y,1790*scale+Double(padding),accuracy: 12*scale)
        }
    }
    func testQuestListStartButtonsAreRejectedEvenWithoutHeading() throws {
        let f = try fixture("quest-start-list"), text = try TextRecognizer().recognize(f)
        let starts = TextSnapshot(tokens: text.tokens.filter { $0.text.contains("开始") },viewport: f.bounds)
        XCTAssertFalse(starts.tokens.isEmpty)
        XCTAssertNil(BattleStartDetector().find(f,text: starts,templates: TemplateLibrary(root: assets)))
    }
    func testTextAndClockAloneCannotConfirmBattleStart() throws {
        let f = try fixture("quest-start-list")
        let fake = TextSnapshot(tokens: [TextToken(text: "开始",confidence: 1,rect: CGRect(x: 830,y: 1716,width: 142,height: 76)),
                                        TextToken(text: "3:30",confidence: 1,rect: CGRect(x: 800,y: 50,width: 150,height: 70))],viewport: f.bounds)
        XCTAssertNil(BattleStartDetector().find(f,text: fake,templates: TemplateLibrary(root: assets)))
    }
}
