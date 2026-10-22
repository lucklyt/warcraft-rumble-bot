import XCTest
import CoreGraphics
@testable import RumbleCore

final class VisualLayoutTests: XCTestCase {
    private var assets: URL { URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("static") }
    private func reference(_ value: Int) throws -> Frame {
        try Frame(data: Data(contentsOf: assets.appendingPathComponent("energy/energy_\(value).png")))
    }
    // Resample image content once to construct test inputs, not inside the engine.
    private func render(_ frame: Frame, width: Int, height: Int, padding: Int = 0, handShift: Int = 0) throws -> Frame {
        let c = CGContext(data: nil,width: width+padding*2,height: height+padding*2,bitsPerComponent: 8,bytesPerRow: (width+padding*2)*4,
            space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        c.setFillColor(CGColor(gray: 0,alpha: 1)); c.fill(CGRect(x: 0,y: 0,width: width+padding*2,height: height+padding*2))
        c.interpolationQuality = .high
        c.draw(frame.image,in: CGRect(x: padding,y: padding,width: width,height: height))
        if handShift != 0 {
            // Move only the hand/energy HUD; the battlefield stays where it was.
            let cut = frame.crop(CGRect(x: 0,y: 1550,width: frame.width,height: frame.height-1550))!
            let h = Double(cut.height)*Double(height)/Double(frame.height)
            c.setFillColor(CGColor(gray: 0.15,alpha: 1))
            c.fill(CGRect(x: padding,y: padding,width: width,height: Int(h)+abs(handShift)))
            c.draw(cut,in: CGRect(x: padding,y: padding+handShift,width: width,height: Int(h)))
        }
        return try Frame(image: c.makeImage()!)
    }
    func testNativeFramesKeepPixelsAndBounds() throws {
        let f = try render(reference(5),width: 720,height: 1440,padding: 40)
        XCTAssertEqual(f.width,800); XCTAssertEqual(f.height,1520)
        XCTAssertEqual(f.image.width,800)
        XCTAssertEqual(f.contentBounds,CGRect(x: 40,y: 40,width: 720,height: 1440))
    }
    func testEnergyAndFourCardsAtDifferentSizesAndLetterboxing() throws {
        let energy = EnergyRecognizer(assets: assets), cards = CardRecognizer(glyphs: energy)
        for value in 0...10 {
            let ref = try reference(value)
            for size in [(540,960,0),(720,1280,0),(720,1440,32),(1440,2560,0)] {
                let f = try render(ref,width: size.0,height: size.1,padding: size.2)
                let label = "energy=\(value) size=\(size)"
                let hud = try XCTUnwrap(f.combatHUD,label)
                XCTAssertEqual(hud.slots.count,4,label)
                XCTAssertEqual(energy.read(f).value,value,label)
                let hand = try cards.read(f,energy: value)
                XCTAssertEqual(hand.count,4,label)
                XCTAssertEqual(hand.compactMap(\.cost).count,value == 1 ? 3 : 4,label)
                XCTAssertTrue(zip(hand,hand.dropFirst()).allSatisfy { $0.center.x < $1.center.x },label)
                if value == 0 { XCTAssertTrue(hand.allSatisfy { $0.availability != .ready },label) }
            }
        }
    }
    func testHandCanMoveIndependentlyOfBattlefield() throws {
        let energy = EnergyRecognizer(assets: assets)
        let a = try render(reference(5),width: 720,height: 1440)
        let b = try render(reference(5),width: 720,height: 1440,handShift: 75)
        let ah = try XCTUnwrap(a.combatHUD), bh = try XCTUnwrap(b.combatHUD)
        XCTAssertEqual(energy.read(b).value,5)
        XCTAssertEqual(ah.slots[0].center.y-bh.slots[0].center.y,75,accuracy: 3)
    }
    func testMissingHUDAndMissingFriendlyEvidenceNeverInventCoordinates() throws {
        let c = CGContext(data: nil,width: 720,height: 1440,bitsPerComponent: 8,bytesPerRow: 720*4,
            space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        let f = try Frame(image: c.makeImage()!)
        XCTAssertNil(f.combatHUD)
        XCTAssertNil(EnergyRecognizer(assets: assets).read(f).value)
        XCTAssertTrue(PlacementPlanner().targets(f).isEmpty)
    }
    func testPurpleBasedPumpkinCardIsReadyWhenAffordable() throws {
        let tray = try Frame(data: Data(contentsOf: Bundle.module.resourceURL!.appendingPathComponent("Fixtures/pumpkin-tray.png")))
        let c = CGContext(data: nil,width: tray.width,height: tray.width*2,bitsPerComponent: 8,bytesPerRow: tray.width*4,
            space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        c.setFillColor(CGColor(gray: 0.15,alpha: 1)); c.fill(CGRect(x: 0,y: 0,width: tray.width,height: tray.width*2))
        c.draw(tray.image,in: tray.bounds)
        let f = try Frame(image: c.makeImage()!), energy = EnergyRecognizer(assets: assets)
        XCTAssertEqual(energy.read(f).value,2)
        let hand = try CardRecognizer(glyphs: energy).read(f,energy: 2)
        XCTAssertEqual(hand[2].cost,1); XCTAssertEqual(hand[2].availability,.ready)
        XCTAssertEqual(hand[1].cost,4); XCTAssertEqual(hand[1].availability,.unaffordable)
    }
    func testFriendlyAnchorAndMissingTerrainEvidence() throws {
        for size in [(540,960),(720,1440)] {
            let f = try render(reference(7),width: size.0,height: size.1)
            let targets = PlacementPlanner().targets(f)
            XCTAssertFalse(targets.isEmpty)
            XCTAssertTrue(targets.allSatisfy { f.bounds.contains($0) && $0.y < f.combatHUD!.top })
        }
        let source = try reference(5)
        let c = CGContext(data: nil,width: source.width,height: source.height,bitsPerComponent: 8,bytesPerRow: source.width*4,
            space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        c.setFillColor(CGColor(gray: 0.15,alpha: 1)); c.fill(source.bounds)
        let tray = source.crop(CGRect(x: 0,y: 1550,width: source.width,height: source.height-1550))!
        c.draw(tray,in: CGRect(x: 0,y: 0,width: tray.width,height: tray.height))
        let f = try Frame(image: c.makeImage()!)
        XCTAssertNotNil(f.combatHUD)
        XCTAssertTrue(PlacementPlanner().targets(f).isEmpty,"有手牌但无友方结构证据也不能使用固定落点")
    }
    func testTemplateFindsActualObjectScaleAtImageEdges() throws {
        let icon = try Frame(data: Data(contentsOf: assets.appendingPathComponent("img/pvp_emotion.png")))
        let library = TemplateLibrary(root: assets)
        for scale in [0.35,0.72,1.3] {
            let c = CGContext(data: nil,width: 260,height: 330,bitsPerComponent: 8,bytesPerRow: 260*4,
                space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
            c.setFillColor(CGColor(gray: 0.1,alpha: 1)); c.fill(CGRect(x: 0,y: 0,width: 260,height: 330))
            let w = ceil(Double(icon.width)*scale), h = ceil(Double(icon.height)*scale)
            c.interpolationQuality = .none
            c.draw(icon.image,in: CGRect(x: 260-w,y: 0,width: w,height: h))
            let f = try Frame(image: c.makeImage()!)
            let match = try XCTUnwrap(library.match("img/pvp_emotion.png",frame: f,threshold: 0.78),"scale=\(scale)")
            XCTAssertEqual(match.center.x,260-w/2,accuracy: 3)
            XCTAssertEqual(match.center.y,330-h/2,accuracy: 3)
        }
    }
    func testOpeningFullHealthBaseProvidesAnchorWithoutDamageOrHealthBar() throws {
        let fixture = try Frame(data: Data(contentsOf: Bundle.module.resourceURL!.appendingPathComponent("Fixtures/full-health-opening.png")))
        let energy = EnergyRecognizer(assets: assets)
        for f in [fixture,try render(fixture,width: 906,height: 1088)] {
            XCTAssertEqual(energy.read(f).value,10)
            XCTAssertTrue(try CardRecognizer(glyphs: energy).read(f,energy: 10).allSatisfy { $0.availability == .ready })
            let point = try XCTUnwrap(PlacementPlanner().targets(f).first,"满血、未受攻击的基地不能一直等待血条")
            XCTAssertLessThan(point.y,f.combatHUD!.top)
            XCTAssertGreaterThan(point.y,Double(f.height)*0.4)
        }
        let c = CGContext(data: nil,width: fixture.width,height: fixture.height,bitsPerComponent: 8,bytesPerRow: fixture.width*4,
            space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        c.draw(fixture.image,in: fixture.bounds)
        // Fixture annotation: erase only the winged level marker, retaining the blue castle.
        c.setFillColor(CGColor(gray: 40.0/255,alpha: 1))
        c.fill(CGRect(x: 850,y: fixture.height-925,width: 130,height: 90))
        let noMarker = try Frame(image: c.makeImage()!)
        XCTAssertTrue(PlacementPlanner().targets(noMarker).isEmpty,"蓝色屋顶不能把自己当成血条")
    }
    func testTrackingExpiresAndResetsWhenLayoutChanges() throws {
        let original = try reference(5), smaller = try render(original,width: 720,height: 1440)
        var tracker = PlacementTracker()
        let target = CGPoint(x: 410,y: 1200)
        XCTAssertEqual(tracker.update([target],frame: original,now: 0),target)
        XCTAssertEqual(tracker.update([],frame: original,now: 2),target)
        XCTAssertNil(tracker.update([],frame: original,now: 3.1))
        XCTAssertEqual(tracker.update([target],frame: original,now: 4),target)
        XCTAssertNil(tracker.update([],frame: smaller,now: 4.1),"不得把旧截图的落点用于新布局")
    }
    func testADBUsesDetectedScreenshotPixelsWithoutReferenceScaling() async throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir,withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let image = dir.appendingPathComponent("frame.png"), log = dir.appendingPathComponent("input.log"), executable = dir.appendingPathComponent("adb")
        try render(reference(5),width: 720,height: 1440).save(to: image)
        let script = """
        #!/bin/sh
        if [ "$1" = devices ]; then
          printf 'List of devices attached\\nfixture\\tdevice\\n'
        elif [ "$3" = get-state ]; then
          echo device
        elif [ "$3" = exec-out ]; then
          cat '\(image.path)'
        else
          printf '%s\\n' "$*" >> '\(log.path)'
        fi
        """
        try script.write(to: executable,atomically: true,encoding: .utf8)
        try FileManager.default.setAttributes([.posixPermissions: 0o755],ofItemAtPath: executable.path)
        var config = EngineConfig(); config.adbPath = executable.path; config.serial = "fixture"
        let device = ADBClient(config: config)
        try await device.connect()
        _ = try await device.capture()
        try await device.tap(CGPoint(x: 356.9,y: 1200.8))
        try await device.swipe(from: CGPoint(x: 500,y: 1300),to: CGPoint(x: 300,y: 800),duration: 180)
        let commands = try String(contentsOf: log)
        XCTAssertTrue(commands.contains("shell input tap 356 1200"))
        XCTAssertTrue(commands.contains("shell input swipe 500 1300 300 800 180"))
        do { try await device.tap(CGPoint(x: 720,y: 1440)); XCTFail("超出截图坐标必须拒绝") } catch {}
    }
    func testNavigationUsesTokenPositionsInActualViewport() {
        for rect in [CGRect(x: 0,y: 0,width: 540,height: 960),CGRect(x: 25,y: 70,width: 720,height: 1440)] {
            func token(_ text: String,_ x: Double,_ y: Double) -> TextToken {
                TextToken(text: text,confidence: 1,rect: CGRect(x: rect.minX+x*rect.width,y: rect.minY+y*rect.height,width: rect.width*0.1,height: rect.height*0.025))
            }
            let list = TextSnapshot(tokens: [token("万圣节",0.4,0.2),token("挑战",0.2,0.3),token("任务",0.5,0.3),token("奖励",0.8,0.3)],viewport: rect)
            XCTAssertTrue(AutomationEngine.eventList(list)); XCTAssertEqual(NavigationPage.recognize(list),.seasonal(.halloween))
            let detail = TextSnapshot(tokens: [token("普通难度合作",0.4,0.63),token("开始",0.7,0.88),token("返回",0.1,0.88)],viewport: rect)
            XCTAssertTrue(AutomationEngine.normalDetail(detail))
            let heroic = TextSnapshot(tokens: [token("英雄难度合作",0.4,0.63),token("解锁要求：普通难度合作",0.2,0.74),token("开始",0.7,0.88),token("返回",0.1,0.88)],viewport: rect)
            XCTAssertFalse(AutomationEngine.normalDetail(heroic))
            let splitRequirement = TextSnapshot(tokens: [token("英雄难度合作",0.4,0.63),token("解锁要求",0.1,0.72),token("普通难度合作",0.4,0.74),token("开始",0.7,0.88),token("返回",0.1,0.88)],viewport: rect)
            XCTAssertFalse(AutomationEngine.normalDetail(splitRequirement),"普通合作解锁要求不能覆盖英雄难度标题")
        }
    }
}
