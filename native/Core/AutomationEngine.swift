import Foundation
import CoreGraphics
import Darwin

public enum AutomationPhase: String, Sendable { case preparing = "准备", queue = "匹配", battle = "战斗", settlement = "结算", recovery = "恢复" }

public struct MapSearchPolicy: Sendable {
    private var step = 0
    // Search around the starting viewport, reversing with a wider sweep each time.
    // Negative means dragging left, revealing landmarks to the right.
    private let directions = [-1,1,1,-1,-1,-1,1,1,1,1]
    public init() {}
    public mutating func nextDirection() -> Int? {
        guard step < directions.count else { return nil }
        defer { step += 1 }
        return directions[step]
    }
}

public struct PlacementPlanner: Sendable {
    public init() {}
    public func targets(_ frame: Frame) -> [CGPoint] {
        // Look for large cyan friendly structures, not tiny floating health bars.
        let step = 12, columns = 90, rows = 130
        var mask = [Bool](repeating: false,count: columns*rows)
        for gy in 40..<120 {
            for gx in 8..<82 {
                let (r,g,b) = frame.rgb(gx*step,gy*step)
                mask[gy*columns+gx] = b > 140 && g > 110 && r < 140 && b > r*1.45
            }
        }
        var components: [(Int,CGPoint)] = []
        for start in mask.indices where mask[start] {
            var queue = [start], cursor = 0
            mask[start] = false
            var xSum = 0, ySum = 0, minX = 1000, maxX = 0, minY = 1000, maxY = 0
            while cursor < queue.count {
                let index = queue[cursor]; cursor += 1
                let x = index%columns, y = index/columns
                xSum += x; ySum += y; minX = min(minX,x); maxX = max(maxX,x); minY = min(minY,y); maxY = max(maxY,y)
                for neighbor in [index-1,index+1,index-columns,index+columns] where neighbor >= 0 && neighbor < mask.count {
                    if abs(neighbor%columns-x) <= 1, mask[neighbor] { mask[neighbor] = false; queue.append(neighbor) }
                }
            }
            if queue.count > 25 && maxY-minY >= 5 && maxX-minX >= 5 {
                components.append((queue.count,CGPoint(x: Double(xSum*step)/Double(queue.count),y: Double(ySum*step)/Double(queue.count))))
            }
        }
        if let own = components.filter({ abs($0.1.x-540) < 300 }).max(by: { $0.0 < $1.0 })?.1 {
            return [CGPoint(x: max(170,own.x-150),y: min(1400,own.y+140)),
                    CGPoint(x: min(910,own.x+150),y: min(1400,own.y+140))]
        }
        return [CGPoint(x: 300,y: 1200),CGPoint(x: 780,y: 1200),CGPoint(x: 540,y: 950)]
    }
}

public actor AutomationEngine {
    private let config: EngineConfig
    private let assets: URL
    private let directory: URL
    private let device: any GameDevice
    private let text = TextRecognizer()
    private let energy: EnergyRecognizer
    private let cards: CardRecognizer
    private let templates: TemplateLibrary
    private let event: @Sendable (EngineEvent) -> Void
    private var statistics = RunStatistics()
    private var phase: AutomationPhase = .preparing
    private var policy = DeploymentPolicy()
    private var previousCards: [CardReading] = []
    private var lastBattleOCR: TimeInterval = 0
    private var phaseStarted = ProcessInfo.processInfo.systemUptime
    private var lastAction = ProcessInfo.processInfo.systemUptime
    private var started = ProcessInfo.processInfo.systemUptime
    private var unknownFrames = 0, missingBattleFrames = 0, captureFailures = 0
    private var verifiedEventDifficulty = false, countedSettlement = false
    private var output: FileHandle?
    private var lockFD: Int32 = -1
    private var mapSearch = MapSearchPolicy()
    private var navigation = NavigationReconciler()
    private var normalListCandidate: CGPoint?
    public nonisolated func cancelRecognition() { text.cancel(); energy.cancel(); cards.cancel() }

    public init(config: EngineConfig, assets: URL, directory: URL, device: (any GameDevice)? = nil, event: @escaping @Sendable (EngineEvent) -> Void) {
        self.config = config; self.assets = assets; self.directory = directory; self.event = event
        self.device = device ?? GameDeviceFactory.make(config: config)
        let glyphs = EnergyRecognizer(assets: assets); energy = glyphs; cards = CardRecognizer(glyphs: glyphs)
        templates = TemplateLibrary(root: assets)
    }
    private var now: TimeInterval { ProcessInfo.processInfo.systemUptime }
    private func emit(_ level: String, _ message: String) {
        if level == "DEBUG" && config.level != "DEBUG" { return }
        event(.log(level,message))
        let entry = "\(ISO8601DateFormatter().string(from: Date())) [\(level)] \(message)\n"
        if let data = entry.data(using: .utf8) { try? output?.write(contentsOf: data) }
    }
    private func transition(_ next: AutomationPhase) {
        if next != phase {
            phase = next; phaseStarted = now
            emit("INFO","进入\(next.rawValue)阶段")
        }
        event(.status("运行中 · \(next.rawValue)"))
    }
    private func pause(_ seconds: Double) async throws {
        try await Task.sleep(for: .seconds(seconds)); try Task.checkCancellation()
    }
    public func run() async throws {
        try config.validate()
        try FileManager.default.createDirectory(at: directory.appendingPathComponent("log"),withIntermediateDirectories: true)
        let lockURL = directory.appendingPathComponent("native-engine.lock")
        lockFD = Darwin.open(lockURL.path,O_CREAT|O_RDWR,S_IRUSR|S_IWUSR)
        guard lockFD >= 0, flock(lockFD,LOCK_EX|LOCK_NB) == 0 else {
            if lockFD >= 0 { close(lockFD); lockFD = -1 }
            throw EngineError.message("另一个原生引擎已在运行")
        }
        let logURL = directory.appendingPathComponent("log/native-\(Int(Date().timeIntervalSince1970)).log")
        FileManager.default.createFile(atPath: logURL.path,contents: nil)
        output = try FileHandle(forWritingTo: logURL)
        defer {
            try? output?.close(); output = nil
            if lockFD >= 0 { flock(lockFD,LOCK_UN); close(lockFD); lockFD = -1 }
            event(.status("已停止"))
        }
        event(.status(config.controlMethod == "macos" ? "正在连接 macOS 后台控制" : "正在连接 ADB")); try await device.connect()
        try await device.openGame()
        started = now; lastAction = now
        emit("INFO","Swift 引擎已连接；Vision OCR、数字模板均在本机运行；部署按槽位顺序发送")
        while true {
            try Task.checkCancellation()
            statistics.elapsed = Int(now-started); event(.statistics(statistics))
            if !config.permitsRun() && (phase == .preparing || phase == .recovery) {
                event(.status("等待定时开始")); try await pause(1); continue
            }
            let frame: Frame
            do {
                frame = try await device.capture()
                captureFailures = 0
            }
            catch {
                try Task.checkCancellation(); captureFailures += 1
                emit("WARNING","截图失败：\(error.localizedDescription)")
                if captureFailures >= 3 { throw error }
                try await pause(1); continue
            }
            try Task.checkCancellation()
            if (phase == .battle && now-phaseStarted > 390) || (phase == .queue && now-phaseStarted > 120) {
                emit("WARNING","\(phase.rawValue)阶段超时，保存诊断后恢复游戏")
                try saveDiagnostic(frame,reason: "phase-timeout"); try await device.restartGame(); navigation.reset()
                lastAction = now; transition(.recovery); try await pause(12); continue
            }
            var handled = false
            if phase == .battle, now-lastBattleOCR < 2 {
                let reading = energy.read(frame)
                if reading.value != nil,
                   templates.match("img/pvp_emotion.png",frame: frame,region: CGRect(x: 0,y: 1750,width: 220,height: 170),threshold: 0.78) != nil {
                    missingBattleFrames = 0
                    try await battle(frame,reading)
                    handled = true
                }
            }
            if !handled {
                let snapshot = try text.recognize(frame)
                lastBattleOCR = now
                try Task.checkCancellation()
                handled = try await handle(frame,snapshot)
            }
            if handled { unknownFrames = 0 }
            else {
                unknownFrames += 1
                if unknownFrames == 6 { try saveDiagnostic(frame,reason: "unrecognized"); emit("WARNING","界面暂未识别，已保存截图与状态；不会盲点") }
            }
            if (now-lastAction > 180 || now-phaseStarted > 180) && phase != .battle && phase != .queue {
                transition(.recovery); emit("WARNING","导航超过 180 秒没有进展，重启游戏恢复")
                try saveDiagnostic(frame,reason: "navigation-timeout")
                try await device.restartGame(); navigation.reset(); lastAction = now; phaseStarted = now; try await pause(12)
            }
            try await pause(phase == .battle ? 0.15 : 0.55)
        }
    }
    private func saveDiagnostic(_ frame: Frame, reason: String) throws {
        let folder = directory.appendingPathComponent("diagnostics")
        try FileManager.default.createDirectory(at: folder,withIntermediateDirectories: true)
        let name = "\(Int(Date().timeIntervalSince1970))-\(reason)"
        try frame.save(to: folder.appendingPathComponent(name+".png"))
        let reading = energy.read(frame)
        try JSONEncoder().encode(reading).write(to: folder.appendingPathComponent(name+".json"),options: .atomic)
        // Bound diagnostic storage; retain the most recent 100 image/json files.
        let files = (try? FileManager.default.contentsOfDirectory(at: folder,includingPropertiesForKeys: nil)) ?? []
        for file in files.sorted(by: { $0.lastPathComponent < $1.lastPathComponent }).prefix(max(0,files.count-100)) { try? FileManager.default.removeItem(at: file) }
    }
    private func tap(_ token: TextToken, wait: Double = 0.8) async throws {
        try Task.checkCancellation(); try await device.tap(token.center); lastAction = now; normalListCandidate = nil
        try await pause(wait)
    }
    private func tapPoint(_ point: CGPoint, wait: Double = 0.8) async throws {
        try Task.checkCancellation(); try await device.tap(point); lastAction = now
        try await pause(wait)
    }
    private func template(_ names: [String], _ frame: Frame, region: CGRect, threshold: Double = 0.82) -> TemplateMatch? {
        for name in names { if let match = templates.match(name,frame: frame,region: region,threshold: threshold) { return match } }
        return nil
    }

    public static func eventList(_ t: TextSnapshot) -> Bool {
        t.has("挑战",y: 430...850) && t.has("任务",y: 430...850) && t.has("奖励",y: 430...850)
    }
    public static func normalDetail(_ t: TextSnapshot) -> Bool {
        !eventList(t) && t.find("普通难度合作",exact: true,y: 1050...1380) != nil &&
        t.has("开始",y: 1500...1850) && t.has("返回",y: 1500...1850)
    }
    private func handle(_ frame: Frame, _ t: TextSnapshot) async throws -> Bool {
        // A visitor's Continue button is not battle settlement or navigation.
        if NavigationPage.isAuthentication(t) {
            navigation.reset(); lastAction = now; phaseStarted = now
            event(.status("请在游戏中选择原账号或完成登录"))
            return true
        }
        if t.has("连接错误") || t.has("会话错误") || t.has("发生错误") {
            transition(.recovery)
            for key in ["重试","确定","重新连接"] {
                if let button = t.find(key,y: 700...1850) { try await tap(button,wait: 2); return true }
            }
        }
        if let skip = t.find("点击跳") { try await tap(skip); return true }
        if let done = t.find("Done",y: 0...180) { try await tap(done); return true }
        if phase == .battle || t.has("暂停") {
            if let resume = template(["img/battle_continue.png"],frame,region: CGRect(x: 100,y: 300,width: 880,height: 1300),threshold: 0.88) {
                try await tapPoint(resume.center); return true
            }
        }
        if NavigationPage.isMatching(t) {
            navigation.reset()
            transition(.queue)
            if now-phaseStarted > 100 {
                emit("WARNING","匹配超过 100 秒，取消后重新选择任务")
                try await device.back(); verifiedEventDifficulty = false; lastAction = now; transition(.preparing)
            }
            return true
        }
        let reading = energy.read(frame)
        let battleIcon = templates.match("img/pvp_emotion.png",frame: frame,region: CGRect(x: 0,y: 1750,width: 220,height: 170),threshold: 0.78)
        let timer = t.tokens.contains { token in
            token.rect.midY < 175 && (400...680).contains(token.rect.midX) && token.text.range(of: #"\d[:：]\d{2}"#,options: .regularExpression) != nil
        }
        if reading.value != nil && (battleIcon != nil || timer) {
            if let begin = t.find("开始",y: 350...1450), !Self.eventList(t) {
                try await tap(begin); return true
            }
            if phase != .battle {
                navigation.reset()
                transition(.battle); countedSettlement = false; previousCards = []; policy = DeploymentPolicy(); missingBattleFrames = 0
            }
            missingBattleFrames = 0
            try await battle(frame,reading); return true
        }
        let continueButton = t.find("继续",y: 1300...1900) ?? t.find("世界地图",y: 1300...1900)
        if let button = continueButton, !Self.eventList(t) {
            navigation.reset()
            transition(.settlement)
            if !countedSettlement {
                try saveDiagnostic(frame,reason: "settlement")
                statistics.total += 1
                if t.has("胜利") { statistics.wins += 1 }
                else if t.has("失败") || t.has("战败") { statistics.losses += 1 }
                else if t.has("平局") { statistics.draws += 1 }
                else { statistics.unknown += 1 }
                if let xp = try text.number(frame,region: CGRect(x: 300,y: 1520,width: 480,height: 110),allowed: 1...999,allowLeadingPlus: true) { statistics.experience += xp.0 }
                event(.statistics(statistics)); countedSettlement = true
                emit("INFO","结算：\(statistics.total) 场，胜 \(statistics.wins)，负 \(statistics.losses)，结果未知 \(statistics.unknown)；经验 \(statistics.experience)")
            }
            try await tap(button,wait: 1.5); verifiedEventDifficulty = false; return true
        }
        if phase == .battle {
            missingBattleFrames += 1
            // An unreadable energy numeral is not proof that battle ended.
            if battleIcon != nil || timer {
                event(.perception("等待槽位 \(policy.currentSlot+1)，能量未知，暂停出牌"))
                if missingBattleFrames == 5 { try saveDiagnostic(frame,reason: "energy-unknown") }
                return true
            }
            if missingBattleFrames < 3 { return true }
            transition(.recovery)
        }
        if let button = t.find("领取奖励",y: 1000...1850) ?? t.find("领取",y: 1400...1800) {
            try await tap(button,wait: 1.3); return true
        }
        if t.has("士兵选择") || t.has("主将选择") { try await tapPoint(CGPoint(x: 540,y: 1555)); return true }
        if t.has("等级提升") {
            try await tapPoint(CGPoint(x: 540,y: 1555)); return true
        }
        if let choice = template(["level/choose_exp.png"],frame,region: CGRect(x: 180,y: 550,width: 720,height: 1100),threshold: 0.9) {
            emit("DEBUG","识别经验选择弹窗 \(choice.score)")
            try await tapPoint(CGPoint(x: 290,y: 770)); return true
        }
        if t.has("未领取的物品"), let claim = template(["img/take_lost_button.png"],frame,region: CGRect(x: 100,y: 700,width: 880,height: 1100),threshold: 0.88) {
            try await tapPoint(claim.center); return true
        }
        if t.has("退出游戏"), let cancel = t.find("取消") { try await tap(cancel); return true }
        if t.has("重来") && t.has("投降") { try await device.back(); return true }
        return try await navigate(frame,t)
    }

    private var navigationTarget: NavigationOwner {
        NavigationOwner.target(mode: config.mode,completed: statistics.total)
    }

    func navigate(_ frame: Frame, _ t: TextSnapshot) async throws -> Bool {
        let page = NavigationPage.recognize(t)
        let fingerprint = t.tokens.filter { $0.confidence >= 0.25 }.map { TextSnapshot.cleaned($0.text) }.sorted().joined(separator: "|")
        switch navigation.decide(page,target: navigationTarget,fingerprint: fingerprint) {
        case .proceed:
            if case .seasonal = navigationTarget { return try await seasonal(frame,t) }
            return try await standard(frame,t)
        case .back:
            verifiedEventDifficulty = false; normalListCandidate = nil; mapSearch = MapSearchPolicy()
            transition(.preparing)
            emit("INFO","页面归位：\(page.title) → 返回上一级，目标\(navigationTarget.title)")
            if let back = t.find("返回",y: 1500...1900) ?? t.find("关闭",y: 0...1900) {
                try await tap(back,wait: 0.8)
            } else {
                try await device.back(); lastAction = now; try await pause(0.8)
            }
            return true
        case .wait:
            if page == .protected { return true }
            if page == .authentication {
                lastAction = now; phaseStarted = now
                event(.status("请在游戏中选择原账号或完成登录")); return true
            }
            event(.status("正在识别页面 · 目标\(navigationTarget.title)"))
            return true
        case .restart:
            emit("WARNING","页面归位连续返回 5 次仍未到达目标，保存诊断后恢复游戏")
            try saveDiagnostic(frame,reason: "navigation-return-limit")
            try await device.restartGame()
            verifiedEventDifficulty = false; normalListCandidate = nil; mapSearch = MapSearchPolicy()
            transition(.recovery); lastAction = now; phaseStarted = now
            try await pause(12)
            return true
        }
    }

    private func battle(_ frame: Frame, _ reading: EnergyReading) async throws {
        guard let e = reading.value else { return }
        let hand = try cards.read(frame,energy: e)
        let names: [CardAvailability:String] = [.ready:"可用",.unaffordable:"不足",.uncertain:"待确认",.empty:"空"]
        let waitingCost = hand.first { $0.slot == policy.currentSlot }?.cost.map(String.init) ?? "未知"
        event(.perception("顺序部署：等待槽位 \(policy.currentSlot+1)（费用 \(waitingCost)）；能量 \(e)（\(String(format: "%.2f",reading.confidence))），卡牌：" + hand.map { "\($0.slot+1):\(names[$0.availability]!)" }.joined(separator: " ")))
        let previous = previousCards
        previousCards = hand
        guard e > 0 else { return }
        let stable = hand.filter { card in previous.contains { $0.slot == card.slot && $0.cost == card.cost && $0.availability == .ready } }
        guard let card = policy.choose(stable) else { return }
        let targets = PlacementPlanner().targets(frame)
        let target = targets[0]
        let source = CGPoint(x: card.center.x,y: 1690)
        try Task.checkCancellation()
        emit("DEBUG","准备部署槽位 \(card.slot+1)，费用 \(card.cost.map(String.init) ?? "未知")，起点 \(Int(source.x)),\(Int(source.y)) → \(Int(target.x)),\(Int(target.y))；\(card.reason)")
        try await device.swipe(from: source,to: target,duration: 180)
        policy.didSendDrag(slot: card.slot)
        statistics.deployments += 1; lastAction = now
        // Only refresh the played slot's temporal evidence. Identical/repeatable
        // cards are valid: neither artwork change nor energy loss gates rotation.
        previousCards = hand.filter { $0.slot != card.slot }
        emit("INFO","已发送部署：槽位 \(card.slot+1)，下一槽位 \(policy.currentSlot+1)")
        event(.statistics(statistics))
    }

    private func seasonal(_ frame: Frame, _ t: TextSnapshot) async throws -> Bool {
        let halloween = config.mode == "halloween"
        let difficulty = config.mode == "winter" ? "英雄难度合作" : "普通难度合作"
        if Self.eventList(t) {
            mapSearch = MapSearchPolicy()
            transition(.preparing); verifiedEventDifficulty = false
            if t.has("活动挑战") || t.has("制作南瓜灯") || t.has("使用万圣节棋子") {
                if let tab = t.find("任务",exact: true,y: 430...850) { try await tap(tab); return true }
            }
            if let normal = t.find(difficulty, y: 720...1650) {
                let candidate = CGPoint(x: 650,y: normal.rect.midY-20)
                // Require the list row to settle across two distinct captures.
                if let previous = normalListCandidate, abs(previous.y-candidate.y) < 12 {
                    emit("INFO","选择\(difficulty)")
                    try await tapPoint(candidate,wait: 1.2); normalListCandidate = nil
                } else { normalListCandidate = candidate }
                return true
            }
            normalListCandidate = nil
            try await device.swipe(from: CGPoint(x: 540,y: 1470),to: CGPoint(x: 540,y: 1050),duration: 450)
            lastAction = now; try await pause(1); return true
        }
        if t.has("开始",y: 1500...1850) && t.has("返回",y: 1500...1850) {
            if t.find(difficulty,exact: true,y: 1050...1380) != nil,
               let start = t.find("开始",y: 1500...1850) {
                verifiedEventDifficulty = true
                emit("INFO","详情页已确认\(difficulty)，开始任务")
                try await tap(start,wait: 1.3); return true
            }
            if let back = t.find("返回",y: 1500...1850) {
                emit("WARNING","详情页难度不符或无法确认，返回重选")
                verifiedEventDifficulty = false; try await tap(back); return true
            }
        }
        if let queue = t.find("队列",y: 1000...1850) {
            guard verifiedEventDifficulty else { try await device.back(); lastAction = now; return true }
            try await tap(queue,wait: 2); transition(.queue); return true
        }
        if halloween {
            if let entry = template(["halloween/halloween_entry_native.png","halloween/halloween_entry.png","halloween/halloween_entry_orig.png"],frame,
                                    region: CGRect(x: 0,y: 250,width: 1080,height: 1150),threshold: 0.77) {
                emit("INFO","打开万圣节入口"); try await tapPoint(entry.center,wait: 1.5); navigation.didOpen(navigationTarget); return true
            }
            if let beacon = template(["halloween/halloween_tag.png","halloween/halloween_tag_orig.png"],frame,
                                     region: CGRect(x: 0,y: 250,width: 1080,height: 1300),threshold: 0.8) {
                try await tapPoint(beacon.center,wait: 2); return true
            }
            if t.has("竞技",y: 1500...1900) {
                guard let direction = mapSearch.nextDirection() else {
                    try saveDiagnostic(frame,reason: "event-map-search-exhausted")
                    throw EngineError.message("双向搜索后仍未找到万圣节入口，已停止拖动。请将活动入口移入屏幕后重试。")
                }
                emit("INFO","搜索万圣节入口：向\(direction < 0 ? "左" : "右")拖动地图")
                try await device.swipe(from: CGPoint(x: direction < 0 ? 800 : 300,y: 1000),to: CGPoint(x: direction < 0 ? 300 : 800,y: 1000),duration: 450)
                lastAction = now; try await pause(1.2); return true
            }
        } else if t.has("挑战") && t.has("任务"), let tab = t.find("任务",exact: true,y: 430...850) {
            try await tap(tab); return true
        }
        if let start = t.find("开始",y: 800...1850), t.has("点击") { try await tap(start); return true }
        return false
    }

    private func standard(_ frame: Frame, _ t: TextSnapshot) async throws -> Bool {
        transition(.preparing)
        if NavigationPage.recognize(t) != .map {
            if let queue = t.find("队列",y: 1000...1850) { try await tap(queue,wait: 2); transition(.queue); return true }
            if let start = t.find("开始",y: 850...1850) { try await tap(start,wait: 1.5); return true }
        }
        if navigationTarget == .arena {
            if let brawl = t.find("乱斗",y: 800...1850) { try await tap(brawl,wait: 2); return true }
            if let arena = t.find("竞技",y: 1500...1850) {
                try await tap(arena); navigation.didOpen(.arena); emit("INFO","已打开竞技界面"); return true
            }
        } else {
            if NavigationPage.recognize(t) == .map,
               let tasks = t.find("任务",y: 1450...1800) {
                try await tap(tasks); navigation.didOpen(.quests); emit("INFO","已打开任务界面"); return true
            }
            let mapRegion = CGRect(x: 0,y: 220,width: 1080,height: 1300)
            let introNames = (1...16).map { "arclight/intro\($0 == 1 ? "" : String($0)).png" }
            if let task = template(["arclight/take_award.png","arclight/take_award2.png","arclight/task_start_tag.png", "arclight/task_list_tag.png","arclight/task_list_tag2.png"],frame,region: CGRect(x: 80,y: 450,width: 920,height: 1380),threshold: 0.88) {
                try await tapPoint(task.center); navigation.didOpen(.quests); return true
            }
            if let entry = template(["arclight/map_tag.png","arclight/map_tag2.png"]+introNames,frame,region: mapRegion,threshold: 0.88) {
                try await tapPoint(entry.center); navigation.didOpen(.quests); return true
            }
            if let tasks = t.find("任务",y: 1450...1800) {
                try await tap(tasks); navigation.didOpen(.quests); emit("INFO","已打开任务界面"); return true
            }
        }
        return false
    }
}
