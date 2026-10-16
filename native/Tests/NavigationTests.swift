import XCTest
import CoreGraphics
@testable import RumbleCore

final class NavigationTests: XCTestCase {
    private func token(_ text: String, _ y: Double = 600, x: Double = 350) -> TextToken {
        TextToken(text: text,confidence: 1,rect: CGRect(x: x,y: y,width: 200,height: 40))
    }
    private var owners: [NavigationOwner] { [.arena,.quests] + SeasonalEvent.allCases.map { .seasonal($0) } }
    private var map: TextSnapshot { TextSnapshot(tokens: [token("任务",1600),token("竞技",1600),token("地图",1800)]) }
    private var eventList: TextSnapshot { TextSnapshot(tokens: [token("万圣节",350),token("挑战",550),token("任务",550),token("奖励",550)]) }
    private var arena: TextSnapshot { TextSnapshot(tokens: [token("竞技第26赛季",350),token("好友决斗",1000),token("乱斗!",1720)]) }
    private var quests: TextSnapshot { TextSnapshot(tokens: [token("任务",450),token("开始",1720,x: 700),token("返回",1720,x: 100)]) }
    private var assets: URL { URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("static") }
    private func frame() throws -> Frame {
        let c = CGContext(data: nil,width: 1080,height: 1920,bitsPerComponent: 8,bytesPerRow: 4320,space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        return try Frame(image: c.makeImage()!)
    }
    private func engine(_ mode: String,_ device: NavigationTestDevice) -> AutomationEngine {
        var config = EngineConfig(); config.mode = mode
        return AutomationEngine(config: config,assets: assets,directory: FileManager.default.temporaryDirectory,device: device,event: { _ in })
    }

    func testPageRecognitionUsesForegroundContextAndScopedLandmarks() {
        XCTAssertEqual(NavigationPage.recognize(map),.map)
        XCTAssertEqual(NavigationPage.recognize(TextSnapshot(tokens: map.tokens + [token("万圣节",500)])),.map)
        XCTAssertEqual(NavigationPage.recognize(eventList),.seasonal(.halloween))
        XCTAssertEqual(NavigationPage.recognize(arena),.arena)
        XCTAssertEqual(NavigationPage.recognize(quests),.quests)
        let daily = TextSnapshot(tokens: [token("5倍奖励任务",400),token("奖励：",570),token("+5400",570),token("开始",1480,x: 100),token("开始",1480,x: 450),token("开始",1480,x: 800)])
        XCTAssertEqual(NavigationPage.recognize(daily),.quests)
        XCTAssertEqual(NavigationPage.recognize(TextSnapshot(tokens: [token("冬幕节",350),token("英雄难度合作",1200),token("加入队列",1720)])),.seasonal(.winter))
        XCTAssertEqual(NavigationPage.recognize(TextSnapshot(tokens: [token("阿尔萨斯",350),token("挑战",550),token("任务",550),token("奖励",550)])),.seasonal(.arthas))
        XCTAssertEqual(NavigationPage.recognize(TextSnapshot(tokens: [token("商店",350)] + map.tokens)),.other)
        XCTAssertEqual(NavigationPage.recognize(TextSnapshot(tokens: [])),.loading)
        XCTAssertEqual(NavigationPage.recognize(TextSnapshot(tokens: [token("BLIZZARD"),token("ENTERTAINMENT")])),.loading)
        XCTAssertEqual(NavigationPage.recognize(TextSnapshot(tokens: [token("WARCRAFT"),token("RUMBLE"),token("16.1")])),.loading)
    }

    func testEveryModeKeepsOwnPagesAndReturnsFromForeignModes() {
        let pages: [(NavigationOwner,NavigationPage)] = [(.arena,.arena),(.quests,.quests)] + SeasonalEvent.allCases.map { (.seasonal($0),.seasonal($0)) }
        for target in owners {
            for (owner,page) in pages {
                var navigation = NavigationReconciler()
                XCTAssertEqual(navigation.decide(page,target: target,fingerprint: ""),owner == target ? .proceed : .back,"\(target) from \(page)")
            }
        }
        XCTAssertEqual(NavigationOwner.target(mode: "",completed: 19),.quests)
        XCTAssertEqual(NavigationOwner.target(mode: "",completed: 20),.arena)
    }

    func testMatchingBattleAndSettlementAreProtectedForEveryTarget() {
        let screens = [
            TextSnapshot(tokens: [token("正在寻找伙伴")]),
            TextSnapshot(tokens: [token("正在寻找对手")]),
            TextSnapshot(tokens: [token("匹配中")]),
            TextSnapshot(tokens: [token("2:59",80,x: 440)]),
            TextSnapshot(tokens: [token("暂停")]),
            TextSnapshot(tokens: [token("胜利",350)]),
            TextSnapshot(tokens: [token("失败",350),token("继续",1720)])
        ]
        for screen in screens {
            XCTAssertEqual(NavigationPage.recognize(screen),.protected)
            for owner in owners {
                var navigation = NavigationReconciler()
                XCTAssertEqual(navigation.decide(.protected,target: owner,fingerprint: ""),.wait)
            }
        }
    }

    func testAnonymousDetailsRequireObservedNavigationContext() {
        for target in owners {
            var navigation = NavigationReconciler()
            XCTAssertEqual(navigation.decide(.unownedDetail,target: target,fingerprint: ""),.back)
            navigation.didOpen(target)
            XCTAssertEqual(navigation.decide(.unownedDetail,target: target,fingerprint: ""),.proceed)
            _ = navigation.decide(.map,target: target,fingerprint: "")
            XCTAssertEqual(navigation.decide(.unownedDetail,target: target,fingerprint: ""),.back)
        }
        var navigation = NavigationReconciler()
        XCTAssertEqual(navigation.decide(.seasonal(nil),target: .seasonal(.halloween),fingerprint: ""),.back)
        navigation.didOpen(.seasonal(.halloween))
        XCTAssertEqual(navigation.decide(.seasonal(nil),target: .seasonal(.halloween),fingerprint: ""),.proceed)
        XCTAssertEqual(navigation.decide(.seasonal(.winter),target: .seasonal(.halloween),fingerprint: ""),.back)
    }

    func testAccountSelectionNeverCountsAsSettlementOrNavigatesBack() {
        let login = TextSnapshot(tokens: [token("选择通行证",650),token("以游客身份继续",1400),token("登录或创建一个战网通行证",1700)])
        XCTAssertEqual(NavigationPage.recognize(login),.authentication)
        for target in owners {
            var navigation = NavigationReconciler()
            for _ in 0..<10 {
                XCTAssertEqual(navigation.decide(.authentication,target: target,fingerprint: "same"),.wait)
            }
        }
    }
    func testUnknownScreenWaitsForStableEvidenceAndLoadingNeverBacksOut() {
        var navigation = NavigationReconciler()
        XCTAssertEqual(navigation.decide(.unknown,target: .arena,fingerprint: "a"),.wait)
        XCTAssertEqual(navigation.decide(.unknown,target: .arena,fingerprint: "b"),.wait)
        XCTAssertEqual(navigation.decide(.unknown,target: .arena,fingerprint: "b"),.wait)
        XCTAssertEqual(navigation.decide(.unknown,target: .arena,fingerprint: "b"),.back)
        for _ in 0..<10 { XCTAssertEqual(navigation.decide(.loading,target: .arena,fingerprint: ""),.wait) }
    }

    func testReturnBudgetCannotLoopThroughMapOrDifferentForeignPages() {
        var navigation = NavigationReconciler()
        for _ in 0..<5 {
            XCTAssertEqual(navigation.decide(.arena,target: .seasonal(.halloween),fingerprint: ""),.back)
            XCTAssertEqual(navigation.decide(.map,target: .seasonal(.halloween),fingerprint: ""),.proceed)
        }
        XCTAssertEqual(navigation.decide(.quests,target: .seasonal(.halloween),fingerprint: ""),.restart)
        XCTAssertEqual(navigation.decide(.seasonal(.halloween),target: .seasonal(.halloween),fingerprint: ""),.proceed)
        XCTAssertEqual(navigation.decide(.arena,target: .seasonal(.halloween),fingerprint: ""),.back)
    }

    func testArenaNavigationExitsEventListThenEntersArenaWithoutRestart() async throws {
        let device = NavigationTestDevice(), engine = engine("pvp",device), f = try frame()
        let exited = try await engine.navigate(f,eventList)
        XCTAssertTrue(exited)
        let afterExit = await device.actions
        XCTAssertEqual(afterExit,["back"])
        let entered = try await engine.navigate(f,map)
        XCTAssertTrue(entered)
        let actions = await device.actions
        XCTAssertEqual(actions,["back","tap"])
    }

    func testQuestEntryAcceptsTheVisibleTaskButtonExclamation() async throws {
        let device = NavigationTestDevice(), engine = engine("pve",device)
        let screen = TextSnapshot(tokens: [token("任务!",1600),token("竞技",1600),token("地图",1800)])
        _ = try await engine.navigate(try frame(),screen)
        let actions = await device.actions
        XCTAssertEqual(actions,["tap"])
    }

    func testSeasonalNavigationLeavesArenaWithoutClickingBrawl() async throws {
        let device = NavigationTestDevice(), engine = engine("halloween",device), f = try frame()
        let exited = try await engine.navigate(f,arena)
        XCTAssertTrue(exited)
        let afterExit = await device.actions
        XCTAssertEqual(afterExit,["back"])
        let searched = try await engine.navigate(f,map)
        XCTAssertTrue(searched)
        let actions = await device.actions
        XCTAssertEqual(actions,["back","swipe"])
    }

    func testMultipleForeignLayersReturnBeforeAnyStartOrQueueInput() async throws {
        let device = NavigationTestDevice(), engine = engine("pvp",device), f = try frame()
        let detail = TextSnapshot(tokens: [token("万圣节坚守",600),token("普通难度合作",1220),token("开始!",1720,x: 700),token("返回",1720,x: 100)])
        _ = try await engine.navigate(f,detail)
        _ = try await engine.navigate(f,eventList)
        _ = try await engine.navigate(f,map)
        let actions = await device.actions, taps = await device.taps
        XCTAssertEqual(actions,["tap","back","tap"])
        XCTAssertEqual(taps.first?.x,200,"必须点击返回，不能点击旧活动的开始")
    }

    func testArenaAndQuestSwitchingAreSymmetric() async throws {
        let f = try frame()
        let arenaDevice = NavigationTestDevice(), questDevice = NavigationTestDevice()
        _ = try await engine("pvp",arenaDevice).navigate(f,quests)
        _ = try await engine("pve",questDevice).navigate(f,arena)
        let arenaActions = await arenaDevice.actions, questActions = await questDevice.actions
        XCTAssertEqual(arenaActions,["tap"])
        XCTAssertEqual(questActions,["back"])
    }
}

private actor NavigationTestDevice: GameDevice {
    var actions: [String] = []
    var taps: [CGPoint] = []
    func connect() async throws {}
    func capture() async throws -> Frame { throw CancellationError() }
    func tap(_ point: CGPoint) async throws { actions.append("tap"); taps.append(point) }
    func swipe(from: CGPoint,to: CGPoint,duration: Int) async throws { actions.append("swipe") }
    func back() async throws { actions.append("back") }
    func openGame() async throws {}
    func restartGame() async throws { actions.append("restart") }
}
