import XCTest
import CoreGraphics
@testable import RumbleCore

private actor SettlementDevice: GameDevice {
    var taps = 0
    func connect() async throws {}
    func capture() async throws -> Frame { fatalError("unused") }
    func tap(_ point: CGPoint) async throws { taps += 1 }
    func swipe(from: CGPoint,to: CGPoint,duration: Int) async throws {}
    func back() async throws {}
    func openGame() async throws {}
    func restartGame() async throws {}
}
final class RunLimitsTests: XCTestCase {
    func testStartupSettlementIsRecognizedWithoutCountingIt() {
        let button = TextToken(text:"继续",confidence:1,rect:CGRect(x:100,y:650,width:100,height:40))
        let result = TextSnapshot(tokens:[button],viewport:CGRect(x:0,y:0,width:400,height:800))
        XCTAssertEqual(AutomationEngine.startupSettlementButton(result)?.text,"继续")
        let map = TextSnapshot(tokens:[],viewport:result.viewport)
        XCTAssertNil(AutomationEngine.startupSettlementButton(map))
    }
    func testWinGoalDoesNotCountLossOrUnknown() {
        var stats = RunStatistics(); stats.total = 4; stats.losses = 3; stats.unknown = 1
        XCTAssertFalse(RunLimits(wins:1).reached(stats))
        stats.wins = 1
        XCTAssertTrue(RunLimits(wins:1).reached(stats))
        XCTAssertTrue(RunLimits(battles:4).reached(stats))
        XCTAssertFalse(RunLimits().reached(stats))
    }
    func testSettlementLimitStopsBeforeContinueInput() async throws {
        let device = SettlementDevice()
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at:directory) }
        let engine = AutomationEngine(config:EngineConfig(),assets:URL(fileURLWithPath:"/nonexistent"),directory:directory,device:device,limits:RunLimits(battles:1)) { _ in }
        let context = CGContext(data:nil,width:400,height:800,bitsPerComponent:8,bytesPerRow:1600,space:CGColorSpaceCreateDeviceRGB(),bitmapInfo:CGImageAlphaInfo.premultipliedLast.rawValue)!
        let frame = try Frame(image:context.makeImage()!)
        let snapshot = TextSnapshot(tokens:[TextToken(text:"胜利",confidence:1,rect:CGRect(x:100,y:200,width:100,height:40)),TextToken(text:"继续",confidence:1,rect:CGRect(x:100,y:650,width:100,height:40))],viewport:frame.bounds)
        let handled = try await engine.handle(frame,snapshot)
        XCTAssertTrue(handled)
        let completed = await engine.objectiveCompleted
        let taps = await device.taps
        XCTAssertTrue(completed); XCTAssertEqual(taps,0)
    }
}
