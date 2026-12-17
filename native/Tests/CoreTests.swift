import XCTest
import CoreGraphics
import ImageIO
@testable import RumbleCore

final class CoreTests: XCTestCase {
    private var assets: URL { URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("static") }
    func testADBCommandCancellationAndTimeoutAreBounded() async throws {
        let runner = CommandRunner()
        let start = ProcessInfo.processInfo.systemUptime
        let task = Task { try await runner.run(executable: "/bin/sleep",arguments: ["10"],timeout: 5) }
        try await Task.sleep(for: .milliseconds(100)); task.cancel()
        do { _ = try await task.value; XCTFail("已取消命令不应完成") } catch {}
        XCTAssertLessThan(ProcessInfo.processInfo.systemUptime-start,2)
        let timeoutStart = ProcessInfo.processInfo.systemUptime
        do { _ = try await runner.run(executable: "/bin/sleep",arguments: ["10"],timeout: 0.1); XCTFail("命令应超时") } catch {}
        XCTAssertLessThan(ProcessInfo.processInfo.systemUptime-timeoutStart,2)
    }
    func testLiveNumeralRegressionIncludingZeroEnergy() throws {
        let values = [3,3,3,4,3,5,7,8,3,3,3,4,5,6,6,6,6,6,5,5]
        let energy = EnergyRecognizer(assets: assets)
        let cases = values.enumerated().map { (String(format: "capture-%03d.png",$0.offset),$0.element) } + [("zero-000.png",0),("zero-001.png",0)]
        for (filename,value) in cases {
            let file = Bundle.module.resourceURL!.appendingPathComponent("Fixtures/"+filename)
            let source = CGImageSourceCreateWithURL(file as CFURL,nil)!
            let glyph = CGImageSourceCreateImageAtIndex(source,0,nil)!
            let frame = try Frame(image: glyph)
            let reading = energy.classify(frame,rect: frame.bounds)
            XCTAssertEqual(reading.value,value,"live frame \(filename)")
            XCTAssertGreaterThan(reading.margin,0.1)
        }
    }
    func testGrayButAffordableCardAndZeroEnergyHand() throws {
        let energy = EnergyRecognizer(assets: assets)
        let cards = CardRecognizer(glyphs: energy)
        let five = try Frame(data: Data(contentsOf: assets.appendingPathComponent("energy/energy_5.png")))
        let hand = try cards.read(five,energy: 5)
        XCTAssertEqual(hand[1].availability,.ready,"灰色模型的金色底座仍可证明可部署")
        let zero = try Frame(data: Data(contentsOf: assets.appendingPathComponent("energy/energy_0.png")))
        XCTAssertTrue(try cards.read(zero,energy: 0).allSatisfy { $0.availability != .ready })
    }
    func testCompactModelMatchesReferenceAndRejectsBlankFrames() throws {
        let energy = EnergyRecognizer(assets: assets)
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: dir) }
        try energy.export(to: dir.appendingPathComponent("energy/model.json"))
        let compact = EnergyRecognizer(assets: dir)
        for value in 0...10 {
            let frame = try Frame(data: Data(contentsOf: assets.appendingPathComponent("energy/energy_\(value).png")))
            XCTAssertEqual(compact.read(frame).value,value)
        }
        let context = CGContext(data: nil,width: 1080,height: 1920,bitsPerComponent: 8,bytesPerRow: 4320,space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        let blank = try Frame(image: context.makeImage()!)
        XCTAssertNil(compact.read(blank).value)
    }
    func testOvernightScheduleAndMalformedTimes() throws {
        var c = EngineConfig(); c.scheduled = true; c.start = "23:00"; c.end = "03:00"
        var calendar = Calendar(identifier: .gregorian); calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        func date(_ hour: Int) -> Date { calendar.date(from: DateComponents(year: 2026,month: 10,day: 15,hour: hour))! }
        XCTAssertTrue(c.permitsRun(at: date(23),calendar: calendar))
        XCTAssertTrue(c.permitsRun(at: date(2),calendar: calendar))
        XCTAssertFalse(c.permitsRun(at: date(3),calendar: calendar))
        XCTAssertFalse(c.permitsRun(at: date(12),calendar: calendar))
        XCTAssertNil(EngineConfig.minutes("25:00")); XCTAssertNil(EngineConfig.minutes("3:10"))
    }
    func testConfigDefaultsAtomicPersistenceAndValidation() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: dir) }
        let store = ConfigurationStore(directory: dir)
        var c = EngineConfig(); c.port = 5556; c.serial = "emulator-5554"
        try store.save(c); XCTAssertEqual(try store.load(),c)
        c.port = 0; XCTAssertThrowsError(try store.save(c)); XCTAssertEqual(try store.load().port,5556)
        let old = try JSONDecoder().decode(EngineConfig.self,from: Data("{\"mode\":\"pvp\"}".utf8))
        XCTAssertEqual(old.port,5555); XCTAssertEqual(old.mode,"pvp")
    }
    func testListCannotBeMistakenForNormalTaskDetail() {
        func token(_ text: String,_ y: Double) -> TextToken {
            TextToken(text: text,confidence: 1,rect: CGRect(x: 350,y: y,width: 200,height: 40))
        }
        let list = snapshot(tokens: [token("挑战",550),token("任务",550),token("奖励",550),token("普通难度合作",1220),token("英雄难度合作",1440),token("开始",1720),token("返回",1720)])
        XCTAssertTrue(AutomationEngine.eventList(list)); XCTAssertFalse(AutomationEngine.normalDetail(list))
        let detail = snapshot(tokens: [token("普通难度合作",1220),token("开始!",1720),token("返回",1720)])
        XCTAssertTrue(AutomationEngine.normalDetail(detail))
        let heroic = snapshot(tokens: [token("英雄难度合作",1220),token("解锁要求：普通难度合作",1420),token("开始!",1720),token("返回",1720)])
        XCTAssertFalse(AutomationEngine.normalDetail(heroic))
        let winter = snapshot(tokens: [token("里维加兹的火箭树（英雄）",1100),token("开始！",1720),token("返回",1720)])
        XCTAssertTrue(AutomationEngine.seasonalDetailMatches(winter,difficulty: "英雄难度合作",selectedCooperativeRow: true))
        XCTAssertFalse(AutomationEngine.seasonalDetailMatches(winter,difficulty: "英雄难度合作",selectedCooperativeRow: false))
        XCTAssertFalse(AutomationEngine.seasonalDetailMatches(winter,difficulty: "普通难度合作",selectedCooperativeRow: true))
        XCTAssertFalse(AutomationEngine.seasonalDetailMatches(heroic,difficulty: "普通难度合作",selectedCooperativeRow: true))
    }
    func testWinterNormalDetailIsAcceptedWithoutHeroicTitle() {
        func token(_ text: String,_ y: Double) -> TextToken {
            TextToken(text: text,confidence: 1,rect: CGRect(x: 350,y: y,width: 200,height: 40))
        }
        let normal = snapshot(tokens: [token("里维加兹的火箭树",1100),token("开始！",1720),token("返回",1720)])
        XCTAssertTrue(AutomationEngine.seasonalDetailMatches(normal,difficulty: "普通难度合作",selectedCooperativeRow: true))
        XCTAssertFalse(AutomationEngine.seasonalDetailMatches(normal,difficulty: "英雄难度合作",selectedCooperativeRow: true))
        XCTAssertFalse(AutomationEngine.seasonalDetailMatches(normal,difficulty: "普通难度合作",selectedCooperativeRow: false))
        let heroic = snapshot(tokens: [token("里维加兹的火箭树（英雄）",1100),token("开始！",1720),token("返回",1720)])
        XCTAssertFalse(AutomationEngine.seasonalDetailMatches(heroic,difficulty: "普通难度合作",selectedCooperativeRow: true))
    }
    func testMapSearchReversesAndStopsInsteadOfDraggingForever() {
        var search = MapSearchPolicy()
        var directions = [Int]()
        while let direction = search.nextDirection() { directions.append(direction) }
        XCTAssertEqual(directions,[-1,1,1,-1,-1,-1,1,1,1,1])
        XCTAssertNil(search.nextDirection())
        XCTAssertNil(search.nextDirection())
    }
    func testSequentialDeploymentWaitsForEnergyThenAdvancesAfterEachDrag() {
        func card(_ slot: Int, _ ready: Bool) -> CardReading {
            CardReading(slot: slot,cost: slot == 0 ? 6 : 2,availability: ready ? .ready : .unaffordable,saturation: 0.5,goldenBase: 0.5,reason: "")
        }
        var policy = DeploymentPolicy()
        let waiting = [card(0,false),card(1,true),card(2,true),card(3,true)]
        XCTAssertNil(policy.choose(waiting), "必须等待当前高费用牌")
        XCTAssertNil(policy.choose(Array(waiting.dropFirst())))
        policy.didSendDrag(slot: 1)
        XCTAssertEqual(policy.currentSlot,0)
        // The exact same readings across multiple cycles model repeatable cards:
        // no energy decrease, cost change or card-art replacement is required.
        let unchangedHand = (0..<4).map { card($0,true) }
        for _ in 0..<3 {
            for slot in 0..<4 {
                XCTAssertEqual(policy.choose(unchangedHand)?.slot,slot)
                policy.didSendDrag(slot: slot)
                XCTAssertEqual(policy.currentSlot,(slot+1)%4)
            }
        }
    }
}

func snapshot(tokens: [TextToken], viewport: CGRect = CGRect(x: 0,y: 0,width: 1080,height: 1920)) -> TextSnapshot {
    TextSnapshot(tokens: tokens,viewport: viewport)
}
