import XCTest
import CoreGraphics
@testable import RumbleCore

final class NavigationTests: XCTestCase {
    private func token(_ text: String, _ y: Double = 600, x: Double = 350) -> TextToken {
        TextToken(text: text,confidence: 1,rect: CGRect(x: x,y: y,width: 200,height: 40))
    }
    private var owners: [NavigationOwner] { [.arena,.quests,.arclight] + SeasonalEvent.allCases.map { .seasonal($0) } }
    private var map: TextSnapshot { snapshot(tokens: [token("任务",1600),token("竞技",1600),token("地图",1800)]) }
    private var eventList: TextSnapshot { snapshot(tokens: [token("万圣节",350),token("挑战",550),token("任务",550),token("奖励",550)]) }
    private var arena: TextSnapshot { snapshot(tokens: [token("竞技第26赛季",350),token("好友决斗",1000),token("乱斗!",1720)]) }
    private var quests: TextSnapshot { snapshot(tokens: [token("任务",450),token("开始",1720,x: 700),token("返回",1720,x: 100)]) }
    private var assets: URL { URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("static") }
    private func frame() throws -> Frame {
        let c = CGContext(data: nil,width: 1080,height: 1920,bitsPerComponent: 8,bytesPerRow: 4320,space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        return try Frame(image: c.makeImage()!)
    }
    private func engine(_ mode: String,_ device: NavigationTestDevice) -> AutomationEngine {
        var config = EngineConfig(); config.mode = mode
        return AutomationEngine(config: config,assets: assets,directory: FileManager.default.temporaryDirectory,device: device,event: { _ in })
    }

    func testQuestPickerWithArthasCardNameStaysQuests() async throws {
        // Captured from the ordinary task picker: one of the three cards is
        // named "阿尔萨斯-米奈希尔" and the reward row uses the "奖励：" label.
        // The event name on a card must not turn the page into an event page.
        let picker = snapshot(tokens: [token("任务",438,x: 774),token("时间剩余：27分14秒",609,x: 700),
                                       token("奖励：",715,x: 665),token("+1080",713,x: 939),
                                       token("炎术士",1507,x: 398),token("暗矛巨魔",1507,x: 804),
                                       token("阿尔萨斯-",1471,x: 1205),token("米奈希尔",1545,x: 1205),
                                       token("开始",1703,x: 395),token("开始",1703,x: 803),token("开始",1703,x: 1208)])
        XCTAssertEqual(NavigationPage.recognize(picker),.quests)
        let device = NavigationTestDevice(), engine = engine("pve",device), f = try frame()
        _ = try await engine.navigate(f,picker)
        let actions = await device.actions
        XCTAssertFalse(actions.contains("back"),"普通任务选择页不得当作阿尔萨斯活动返回")
    }
    func testPageRecognitionUsesForegroundContextAndScopedLandmarks() {
        XCTAssertEqual(NavigationPage.recognize(map),.map)
        XCTAssertEqual(NavigationPage.recognize(snapshot(tokens: map.tokens + [token("万圣节",500)])),.map)
        XCTAssertEqual(NavigationPage.recognize(eventList),.seasonal(.halloween))
        XCTAssertEqual(NavigationPage.recognize(arena),.arena)
        XCTAssertEqual(NavigationPage.recognize(quests),.quests)
        let daily = snapshot(tokens: [token("5倍奖励任务",400),token("奖励：",570),token("+5400",570),token("开始",1480,x: 100),token("开始",1480,x: 450),token("开始",1480,x: 800)])
        XCTAssertEqual(NavigationPage.recognize(daily),.quests)
        XCTAssertEqual(NavigationPage.recognize(snapshot(tokens: [token("冬幕节",350),token("英雄难度合作",1200),token("加入队列",1720)])),.seasonal(.winter))
        XCTAssertEqual(NavigationPage.recognize(snapshot(tokens: [token("阿尔萨斯",350),token("挑战",550),token("任务",550),token("奖励",550)])),.seasonal(.arthas))
        XCTAssertEqual(NavigationPage.recognize(snapshot(tokens: [token("商店",350)] + map.tokens)),.other)
        XCTAssertEqual(NavigationPage.recognize(snapshot(tokens: [])),.loading)
        XCTAssertEqual(NavigationPage.recognize(snapshot(tokens: [token("BLIZZARD"),token("ENTERTAINMENT")])),.loading)
        XCTAssertEqual(NavigationPage.recognize(snapshot(tokens: [token("WARCRAFT"),token("RUMBLE"),token("16.1")])),.loading)
    }

    func testEveryModeKeepsOwnPagesAndReturnsFromForeignModes() {
        let pages: [(NavigationOwner,NavigationPage)] = [(.arena,.arena),(.quests,.quests),(.arclight,.arclight)] + SeasonalEvent.allCases.map { (.seasonal($0),.seasonal($0)) }
        for target in owners {
            for (owner,page) in pages {
                var navigation = NavigationReconciler()
                XCTAssertEqual(navigation.decide(page,target: target,fingerprint: ""),owner == target ? .proceed : .back,"\(target) from \(page)")
            }
        }
        XCTAssertEqual(NavigationOwner.target(mode: "", questsExhausted: false), .quests)
        XCTAssertEqual(NavigationOwner.target(mode: "", questsExhausted: true), .arena)
        let noQuestsMap = snapshot(tokens: [
            token("新奖励: 5小时38分", 1420, x: 200),
            token("5小时38分", 1560, x: 200),
            token("竞技", 1560, x: 760),
            token("地图", 1800, x: 540)
        ])
        XCTAssertEqual(NavigationPage.recognize(noQuestsMap), .map)
        XCTAssertTrue(AutomationEngine.hasNoQuestsAvailable(noQuestsMap))
        let countdownOnlyMap = snapshot(tokens: [
            token("5小时38分", 1560, x: 200),
            token("竞技", 1560, x: 760)
        ])
        XCTAssertTrue(AutomationEngine.hasNoQuestsAvailable(countdownOnlyMap))
        let normalMap = snapshot(tokens: [
            token("任务", 1560, x: 200),
            token("竞技", 1560, x: 760)
        ])
        XCTAssertFalse(AutomationEngine.hasNoQuestsAvailable(normalMap))
    }

    func testMatchingBattleAndSettlementAreProtectedForEveryTarget() {
        let screens = [
            snapshot(tokens: [token("正在寻找伙伴")]),
            snapshot(tokens: [token("正在寻找对手")]),
            snapshot(tokens: [token("匹配中")]),
            snapshot(tokens: [token("2:59",80,x: 440)]),
            snapshot(tokens: [token("暂停")]),
            snapshot(tokens: [token("胜利",350)]),
            snapshot(tokens: [token("失败",350),token("继续",1720)])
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
        let login = snapshot(tokens: [token("选择通行证",650),token("以游客身份继续",1400),token("登录或创建一个战网通行证",1700)])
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

    func testMatchIntroWithMapLabelsCannotTriggerSeasonalMapSearch() async throws {
        let device = NavigationTestDevice(), bot = engine("halloween",device), f = try frame()
        _ = try await bot.handle(f,snapshot(tokens: [token("正在寻找伙伴")]))
        _ = try await bot.handle(f,map)
        _ = try await bot.handle(f,snapshot(tokens: [token("合作",500),token("夜色镇",700),token("等待其他玩家",1200)]))
        let actions = await device.actions
        XCTAssertTrue(actions.isEmpty,"入场动画不得触发地图模板搜索、拖图、返回或点击旧地图按钮")
    }
    func testBattleStartIsTappedEvenWhenEnergyAndHandAreUnreadable() async throws {
        let device = NavigationTestDevice(), bot = engine("pve",device)
        let f = try Frame(data: Data(contentsOf: Bundle.module.resourceURL!.appendingPathComponent("Fixtures/battle-prestart.png")))
        let screen = TextSnapshot(tokens: [TextToken(text: "开始",confidence: 1,rect: CGRect(x: 830,y: 1716,width: 142,height: 76))],viewport: f.bounds)
        XCTAssertFalse(screen.hasTimer)
        _ = try await bot.handle(f,screen)
        let actions = await device.actions
        XCTAssertEqual(actions,["tap"])
    }
    func testBattleStartAcceptsClockMergedWithPauseIcon() async throws {
        let device = NavigationTestDevice(), bot = engine("pve",device)
        let f = try Frame(data: Data(contentsOf: Bundle.module.resourceURL!.appendingPathComponent("Fixtures/battle-prestart.png")))
        let screen = TextSnapshot(tokens: [token("3:30 （山",80),TextToken(text: "开始",confidence: 1,rect: CGRect(x: 830,y: 1716,width: 142,height: 76))],viewport: f.bounds)
        XCTAssertTrue(screen.hasTimer)
        _ = try await bot.handle(f,screen)
        let actions = await device.actions
        XCTAssertEqual(actions,["tap"])
        XCTAssertFalse(snapshot(tokens: [token("13:300",80)]).hasTimer)
        XCTAssertFalse(snapshot(tokens: [token("3:90",80)]).hasTimer)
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
        let screen = snapshot(tokens: [token("任务!",1600),token("竞技",1600),token("地图",1800)])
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

    func testWinterOpensEntranceFromMapThenSwitchesToTaskTab() async throws {
        let device = NavigationTestDevice(), engine = engine("winter",device), f = try frame()
        let screen = snapshot(tokens: map.tokens + [token("冬幕节",500)])
        XCTAssertEqual(NavigationPage.recognize(screen),.map)
        _ = try await engine.navigate(f,screen)
        let tabs = snapshot(tokens: [token("冬幕节",350),token("挑战",550),token("任务",550),
                                     token("奖励",550),token("普通难度合作",1220)])
        _ = try await engine.navigate(f,tabs)
        let actions = await device.actions, taps = await device.taps
        XCTAssertEqual(actions,["tap","tap"],"先打开冬幕节入口，再切换到任务标签")
        XCTAssertEqual(taps.count,2)
        XCTAssertEqual(taps[0].y,520,"入口点击使用检测到的文字坐标")
        XCTAssertEqual(taps[1].y,570,"任务标签点击使用检测到的标签坐标")
        // A further list frame must not keep re-tapping the tab: the difficulty
        // row is only recorded as a candidate on its first sighting.
        _ = try await engine.navigate(f,tabs)
        let repeated = await device.actions
        XCTAssertEqual(repeated,["tap","tap"])
    }
    func testWinterChallengeStepsPopupIsClosedWithoutRestart() async throws {
        let device = NavigationTestDevice(), engine = engine("winter",device), f = try frame()
        let popup = snapshot(tokens: [token("挑战步骤",476),token("领取每日好物（包括免费赠礼）",666),
                                      token("已获取",881,x: 1197)])
        XCTAssertEqual(NavigationPage.recognize(popup),.unknown)
        _ = try await engine.handle(f,popup)
        let actions = await device.actions, taps = await device.taps
        XCTAssertEqual(actions,["tap"],"弹窗应直接关闭，不触发返回或重启")
        XCTAssertEqual(taps.count,1)
        XCTAssertEqual(taps[0].x,540,accuracy: 1)
        XCTAssertTrue(taps[0].y > 1750,"关闭按钮位于弹窗底部中央")
    }
    func testExperienceTomeChoiceTapsLeftCandidateUntilDone() async throws {
        let device = NavigationTestDevice(), engine = engine("winter",device), f = try frame()
        // Uncapped candidates have no "最大" plate at all: only the bottom row
        // (gained XP left of the paw, page counter right) identifies the screen.
        let tome = snapshot(tokens: [token("+1200",1509,x: 550),token("1/3",1512,x: 1037)])
        XCTAssertNotEqual(NavigationPage.recognize(tome),.map)
        let choice = try XCTUnwrap(AutomationEngine.experienceTomeChoice(tome,contentBounds: f.contentBounds))
        XCTAssertEqual(choice.page,"1/3")
        XCTAssertEqual(choice.target.x,650,accuracy: 1)
        XCTAssertEqual(choice.target.y,1529-1080*0.21,accuracy: 1)
        _ = try await engine.handle(f,tome)
        let actions = await device.actions, taps = await device.taps
        XCTAssertEqual(actions,["tap"],"应直接选择候选而不是返回/重启")
        XCTAssertEqual(taps.count,1)
        XCTAssertEqual(taps[0].x,650,accuracy: 1)
        // A maxed candidate still resolves to the same left card.
        let capped = snapshot(tokens: [token("最大",1319,x: 537),token("最大",1319,x: 1133),
                                       token("+1200",1509,x: 550),token("1/3",1512,x: 1037)])
        XCTAssertEqual(try XCTUnwrap(AutomationEngine.experienceTomeChoice(capped,contentBounds: f.contentBounds)),choice)
        // Soldier-choice and battle-result screens share page counters or "+N"
        // rewards but must not be mistaken for a tome choice.
        let soldiers = snapshot(tokens: [token("士兵选择!",449),token("7/25",1425,x: 484),token("+1★",1771,x: 500)])
        XCTAssertNil(AutomationEngine.experienceTomeChoice(soldiers,contentBounds: f.contentBounds),
                     "士兵选择界面不得误判为经验书")
        XCTAssertNil(AutomationEngine.experienceTomeChoice(map,contentBounds: f.contentBounds),
                     "地图不得误判为经验书界面")
    }
    func testCollectionChoiceTapsStarButtonInsteadOfWaiting() async throws {
        let device = NavigationTestDevice(), engine = engine("winter",device), f = try frame()
        let leaders = snapshot(tokens: [
            token("主将选择！", 650, x: 540),
            token("9/25", 1230, x: 195), token("4/25", 1230, x: 540), token("3/25", 1230, x: 885),
            token("+3★", 1510, x: 195), token("+10", 1510, x: 540), token("+1", 1510, x: 885)
        ])
        _ = try await engine.handle(f, leaders)
        let actions = await device.actions, taps = await device.taps
        XCTAssertEqual(actions, ["tap"], "主将选择无“选择”按钮时应点击 +N 候选")
        XCTAssertEqual(taps.count, 1)
        XCTAssertEqual(taps[0].x, 295, accuracy: 1)
        XCTAssertEqual(taps[0].y, 1530, accuracy: 1)

        // When OCR drops "+1", fall back to offsetting below the leftmost N/25 pill.
        let progressOnly = snapshot(tokens: [
            token("士兵选择！", 449, x: 540),
            token("7/25", 1425, x: 484)
        ])
        let fallbackTarget = AutomationEngine.collectionChoiceTarget(progressOnly, contentBounds: f.contentBounds)
        XCTAssertEqual(fallbackTarget.x, 584, accuracy: 1)
        XCTAssertEqual(fallbackTarget.y, 1445 + 1080 * 0.29, accuracy: 1)

        // When OCR only sees the title, tap the center card's +1 button position.
        let titleOnly = snapshot(tokens: [token("主将选择！", 650, x: 540)])
        let centerFallback = AutomationEngine.collectionChoiceTarget(titleOnly, contentBounds: f.contentBounds)
        XCTAssertEqual(centerFallback.x, f.contentBounds.midX, accuracy: 1)
        XCTAssertEqual(centerFallback.y, f.contentBounds.minY + f.contentBounds.height * 0.776, accuracy: 1)
    }
    func testSettlementCountsArcEnergyEachBattle() throws {
        // Captured settlement layout: maxed unit shows "最大" and the reward
        // bolt makes OCR read "+6X" / "+6~"; XP rewards are plain "+1200".
        let arcOCR = snapshot(tokens: [token("胜利",350,x: 800),token("最大",1300,x: 700),
                                       token("战斗奖励",1460,x: 800),token("+6X",1520,x: 800),
                                       token("继续",1720,x: 800)])
        XCTAssertEqual(AutomationEngine.settlementReward(arcOCR),.init(amount: 6,isArcEnergy: true))
        var stats = RunStatistics()
        AutomationEngine.record(AutomationEngine.settlementReward(arcOCR)!,into: &stats)
        let arcTilde = snapshot(tokens: [token("最大",1300,x: 700),token("+6~",1520,x: 800)])
        AutomationEngine.record(AutomationEngine.settlementReward(arcTilde)!,into: &stats)
        let arcClean = snapshot(tokens: [token("最大",1300,x: 700),token("+6",1520,x: 800)])
        AutomationEngine.record(AutomationEngine.settlementReward(arcClean)!,into: &stats)
        XCTAssertEqual(stats.arcEnergy,18,"每次结算的弧光都要累加")
        XCTAssertTrue(stats.arcRewarded)
        XCTAssertEqual(stats.rewardLabel,"弧光")
        XCTAssertEqual(stats.rewardValue,18)
        let xp = snapshot(tokens: [token("战斗奖励",1460,x: 800),token("+1200",1520,x: 800)])
        XCTAssertEqual(AutomationEngine.settlementReward(xp),.init(amount: 1200,isArcEnergy: false))
        var xpStats = RunStatistics()
        AutomationEngine.record(AutomationEngine.settlementReward(xp)!,into: &xpStats)
        XCTAssertEqual(xpStats.experience,1200)
        XCTAssertFalse(xpStats.arcRewarded)
        XCTAssertEqual(xpStats.rewardLabel,"经验")
        XCTAssertEqual(xpStats.rewardValue,1200)
        XCTAssertNil(AutomationEngine.settlementReward(map))
        // Post-quest reward card: "任务" header, "+54" bolt near the bottom and
        // footer "领取"; claim adds its arc energy on top of battle rewards.
        let claim = snapshot(tokens: [token("任务",463,x: 779),token("奖励：",652,x: 664),
                                      token("+1080",649,x: 939),token("+54~",1488,x: 798),
                                      token("领取",1686,x: 803)])
        XCTAssertEqual(AutomationEngine.taskRewardClaim(claim),.init(amount: 54,isArcEnergy: true))
        var claimStats = stats
        AutomationEngine.record(AutomationEngine.taskRewardClaim(claim)!,into: &claimStats)
        XCTAssertEqual(claimStats.arcEnergy,72)
        XCTAssertEqual(claimStats.rewardLabel,"弧光")
        // OCR often drops the bolt glyph on the quest card ("+54" instead of
        // "+54~"); once this run saw arc-energy settlement, count it as arc.
        let cleanClaim = snapshot(tokens: [token("任务",463,x: 779),token("奖励：",652,x: 664),
                                           token("+1080",649,x: 939),token("+54",1488,x: 798),
                                           token("领取",1686,x: 803)])
        XCTAssertEqual(AutomationEngine.taskRewardClaim(cleanClaim,arcEnergyKnown: true),.init(amount: 54,isArcEnergy: true))
        XCTAssertEqual(AutomationEngine.taskRewardClaim(cleanClaim),.init(amount: 54,isArcEnergy: false))
        XCTAssertNil(AutomationEngine.taskRewardClaim(arcOCR),"战斗结算页不是任务领奖页")
    }
    func testWinterEntranceSearchIsBoundedWithoutOrdinaryTaskFallback() async throws {
        let device = NavigationTestDevice(), engine = engine("winter",device), f = try frame()
        for _ in 0..<10 { _ = try await engine.navigate(f,map) }
        do {
            _ = try await engine.navigate(f,map)
            XCTFail("冬幕节入口搜索耗尽应停止")
        } catch { XCTAssertTrue(error.localizedDescription.contains("冬幕节")) }
        let actions = await device.actions
        XCTAssertEqual(actions,Array(repeating: "swipe",count: 10))
    }

    func testMultipleForeignLayersReturnBeforeAnyStartOrQueueInput() async throws {
        let device = NavigationTestDevice(), engine = engine("pvp",device), f = try frame()
        let detail = snapshot(tokens: [token("万圣节坚守",600),token("普通难度合作",1220),token("开始!",1720,x: 700),token("返回",1720,x: 100)])
        _ = try await engine.navigate(f,detail)
        _ = try await engine.navigate(f,eventList)
        _ = try await engine.navigate(f,map)
        let actions = await device.actions, taps = await device.taps
        XCTAssertEqual(actions,["tap","back","tap"])
        XCTAssertEqual(taps.first?.x,200,"必须点击返回，不能点击旧活动的开始")
    }

    private var surgeList: TextSnapshot {
        snapshot(tokens: map.tokens + [token("弧光涌动",400),token("奖励：",600),token("+60",650),token("0/5",1500),token("返回",1500,x: 100)])
    }
    private var surgeDetail: TextSnapshot {
        snapshot(tokens: [token("你的战队成员会替换成野兽和塞纳里奥势力的士兵",1000),token("开始",1720,x: 700),token("返回",1720,x: 100)])
    }
    func testSurgePanelsTakePrecedenceOverMapAndGenericStart() {
        XCTAssertEqual(NavigationPage.recognize(surgeList),.arclight)
        XCTAssertEqual(NavigationPage.recognize(surgeDetail),.arclight)
        XCTAssertEqual(NavigationOwner.target(mode: "arclight",completed: 0),.arclight)
        var config = EngineConfig(); config.mode = "arclight"
        XCTAssertNoThrow(try config.validate())
        XCTAssertEqual(try JSONDecoder().decode(EngineConfig.self,from: JSONEncoder().encode(config)).mode,"arclight")
    }
    func testQuestAndSurgeNeverStartEachOthersDetails() async throws {
        let f = try frame()
        for (mode,screen) in [("pve",surgeDetail),("arclight",quests),("pve",surgeList)] {
            let d = NavigationTestDevice()
            _ = try await engine(mode,d).navigate(f,screen)
            let taps = await d.taps
            XCTAssertEqual(taps.count,1)
            XCTAssertEqual(taps.first?.x,200,"只能返回，不能点击异类任务的开始或奖励")
        }
    }
    func testSurgeNavigatesOwnListAndDetail() async throws {
        let d = NavigationTestDevice(), e = engine("arclight",d), f = try frame()
        _ = try await e.navigate(f,surgeList)
        _ = try await e.navigate(f,surgeDetail)
        let taps = await d.taps
        XCTAssertEqual(taps.count,2)
        XCTAssertEqual(taps[0].y,620)
        XCTAssertEqual(taps[1].x,800)
    }
    func testSurgeSearchNeverFallsBackToOrdinaryTasksAndIsBounded() async throws {
        let d = NavigationTestDevice(), e = engine("arclight",d), f = try frame()
        for _ in 0..<10 { _ = try await e.navigate(f,map) }
        do {
            _ = try await e.navigate(f,map)
            XCTFail("入口搜索耗尽应停止")
        } catch { XCTAssertTrue(error.localizedDescription.contains("弧光")) }
        let actions = await d.actions
        XCTAssertEqual(actions,Array(repeating: "swipe",count: 10))
    }
    func testCompletedSurgeRegionStopsWithoutStartingOrdinaryQuests() async throws {
        let d = NavigationTestDevice(), e = engine("arclight",d)
        let complete = snapshot(tokens: [token("弧光涌动",400),token("5/5",1500),token("返回",1500)])
        _ = try await e.navigate(try frame(),complete)
        let completed = await e.objectiveCompleted
        XCTAssertTrue(completed)
        let actions = await d.actions
        XCTAssertTrue(actions.isEmpty)
    }
    func testActualSurgeScreensRecognizeWithoutNavigationHistory() throws {
        let images = Bundle.module.resourceURL!.appendingPathComponent("Fixtures")
        for name in ["arclight-list.png","arclight-detail.png"] {
            let frame = try Frame(data: Data(contentsOf: images.appendingPathComponent(name)))
            let text = try TextRecognizer().recognize(frame)
            XCTAssertEqual(NavigationPage.recognize(text,frame: frame),.arclight,name)
            // Other modifiers do not contain the army replacement sentence.
            let noArmyHint = TextSnapshot(tokens: text.tokens.filter { !$0.text.contains("替换") },viewport: text.viewport)
            XCTAssertEqual(NavigationPage.recognize(noArmyHint,frame: frame),.arclight,name)
        }
    }

    func testFullPerceptionDoesNotStartSurgeInOrdinaryMode() async throws {
        let f = try Frame(data: Data(contentsOf: Bundle.module.resourceURL!.appendingPathComponent("Fixtures/arclight-detail.png")))
        let t = try TextRecognizer().recognize(f)
        let d = NavigationTestDevice()
        _ = try await engine("pve",d).handle(f,t)
        let taps = await d.taps
        XCTAssertEqual(taps.count,1)
        XCTAssertEqual(taps.first?.x,t.find("返回",zone: .footer)?.center.x)
    }
    func testProgressAndCoinRewardAloneDoNotIdentifySurge() throws {
        let campaign = snapshot(tokens: [token("奖励",600),token("+60",650),token("0/5",1500),token("返回",1500)])
        XCTAssertNotEqual(NavigationPage.recognize(campaign,frame: try frame()),.arclight)
    }

    func testActualMapOpensSurgeMarkerInsteadOfOrdinaryTaskButton() async throws {
        let f = try Frame(data: Data(contentsOf: Bundle.module.resourceURL!.appendingPathComponent("Fixtures/arclight-map.png")))
        let t = try TextRecognizer().recognize(f)
        let d = NavigationTestDevice()
        _ = try await engine("arclight",d).navigate(f,t)
        let taps = await d.taps
        XCTAssertEqual(taps.count,1,"应找到截图左侧的弧光入口")
        if let point = taps.first {
            XCTAssertLessThan(point.x,f.contentBounds.minX+f.contentBounds.width*0.25)
            XCTAssertLessThan(point.y,f.contentBounds.minY+f.contentBounds.height*0.55)
        }
    }
    func testOrdinaryQuestScreenshotIsNotSurge() throws {
        let f = try Frame(data: Data(contentsOf: Bundle.module.resourceURL!.appendingPathComponent("Fixtures/quest-start-list.png")))
        XCTAssertEqual(NavigationPage.recognize(try TextRecognizer().recognize(f),frame: f),.quests)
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
