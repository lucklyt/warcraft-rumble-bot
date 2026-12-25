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

public actor AutomationEngine {
    private let limits: RunLimits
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
    private var placement = PlacementTracker()
    private var previousCards: [CardReading] = []
    private var lastBattleOCR: TimeInterval = 0
    private var phaseStarted = ProcessInfo.processInfo.systemUptime
    private var lastAction = ProcessInfo.processInfo.systemUptime
    private var started = ProcessInfo.processInfo.systemUptime
    private var unknownFrames = 0, missingBattleFrames = 0, captureFailures = 0
    private var verifiedEventDifficulty = false, countedSettlement = false, countedTaskClaim = false
    private var firstDeploymentSent = false
    private var output: FileHandle?
    private var lockFD: Int32 = -1
    private var mapSearch = MapSearchPolicy()
    private(set) var objectiveCompleted = false
    private var navigation = NavigationReconciler()
    private var normalListCandidate: CGPoint?
    private var winterTaskTabRequested = false
    private var autoQuestsExhausted = false
    public nonisolated func cancelRecognition() { text.cancel(); energy.cancel(); cards.cancel() }

    public init(config: EngineConfig, assets: URL, directory: URL, device: (any GameDevice)? = nil, limits: RunLimits = RunLimits(), event: @escaping @Sendable (EngineEvent) -> Void) {
        self.limits = limits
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
            if next == .battle { firstDeploymentSent = false }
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
        // A fresh bounded CLI invocation must not recount the settlement left by
        // the preceding invocation. Clear that page before starting this run.
        if limits.battles != nil || limits.wins != nil {
            let initial = try await device.capture()
            let snapshot = try text.recognize(initial)
            if let button = Self.startupSettlementButton(snapshot) {
                emit("INFO","离开启动前已有的结算页，不计入本次场数")
                try await tap(button,wait: 1.5)
            }
        }
        started = now; lastAction = now
        emit("INFO","Swift 引擎已连接；Vision OCR、数字模板均在本机运行；部署按槽位顺序发送")
        while true {
            try Task.checkCancellation()
            statistics.elapsed = Int(now-started); event(.statistics(statistics))
            if !config.permitsRun() && (phase == .preparing || phase == .recovery) {
                event(.status("等待定时开始")); try await pause(1); continue
            }
            let frame: Frame
            let captureStarted = now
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
            if phase == .queue {
                let perceptionStarted = now
                let reading = energy.read(frame)
                emit("DEBUG","入场采样：截图 \(String(format: "%.2f",perceptionStarted-captureStarted))s，HUD \(String(format: "%.2f",now-perceptionStarted))s，能量 \(reading.value.map(String.init) ?? "未知")，方式 \(reading.method)")
                if reading.value != nil, frame.combatHUD != nil {
                    // A PVE battlefield may still require its central Start button.
                    // Resolve it before enabling the OCR-skipping deployment path.
                    let snapshot = try text.recognize(frame)
                    lastBattleOCR = now
                    handled = try await handle(frame,snapshot)
                }
            }
            if !handled, phase == .battle, now-lastBattleOCR < 2 {
                let reading = energy.read(frame)
                if reading.value != nil,
                   frame.combatHUD != nil {
                    missingBattleFrames = 0
                    try await battle(frame,reading)
                    handled = true
                }
            }
            if !handled {
                let recognitionStarted = now
                let snapshot = try text.recognize(frame)
                if phase == .queue { emit("DEBUG","入场 OCR：\(String(format: "%.2f",now-recognitionStarted))s") }
                lastBattleOCR = now
                try Task.checkCancellation()
                handled = try await handle(frame,snapshot)
            }
            if objectiveCompleted { return }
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
    private func template(_ names: [String], _ frame: Frame, region: CGRect, threshold: Double = 0.82,
                          objectWidth: ClosedRange<Double>? = nil) -> TemplateMatch? {
        for name in names { if let match = templates.match(name,frame: frame,region: region,threshold: threshold,
                                                           objectWidth: objectWidth) { return match } }
        return nil
    }

    static func startupSettlementButton(_ snapshot: TextSnapshot) -> TextToken? {
        guard !eventList(snapshot), !NavigationPage.isAuthentication(snapshot) else { return nil }
        return snapshot.find("继续",zone: .lower) ?? snapshot.find("世界地图",zone: .lower)
    }

    public static func eventList(_ t: TextSnapshot) -> Bool {
        { () -> Bool in
            guard let a = t.find("挑战",exact: true), let b = t.find("任务",exact: true), let c = t.find("奖励",exact: true) else { return false }
            return max(abs(a.center.y-b.center.y),abs(c.center.y-b.center.y)) < max(a.rect.height,b.rect.height,c.rect.height)
        }()
    }
    public static func detailDifficulty(_ t: TextSnapshot) -> String? {
        guard !eventList(t), let start = t.find("开始",zone: .footer) else { return nil }
        return t.tokens.filter {
            $0.confidence >= 0.25 && $0.center.y < start.center.y &&
            ["普通难度合作","英雄难度合作"].contains(TextSnapshot.cleaned($0.text))
        }.min(by: { $0.center.y < $1.center.y }).map { TextSnapshot.cleaned($0.text) }
    }
    public static func seasonalDetailMatches(_ t: TextSnapshot, difficulty: String, selectedCooperativeRow: Bool) -> Bool {
        if let detected = detailDifficulty(t) { return detected == difficulty }
        guard selectedCooperativeRow, !eventList(t), t.has("开始",zone: .footer),
              t.has("返回",zone: .footer) else { return false }
        // Winter details omit the cooperative label: the heroic stage title
        // carries a "(英雄)" suffix while the normal one does not. Only infer
        // the difficulty from that title after selecting the labelled row.
        let heroicTitle = t.tokens.contains {
            let text = TextSnapshot.cleaned($0.text)
            return $0.confidence >= 0.25 && $0.center.y < t.viewport.midY * 1.2 &&
                (text.hasSuffix("（英雄）") || text.hasSuffix("(英雄)"))
        }
        return heroicTitle ? difficulty == "英雄难度合作" : difficulty == "普通难度合作"
    }
    public static func normalDetail(_ t: TextSnapshot) -> Bool {
        detailDifficulty(t) == "普通难度合作" && t.has("返回",zone: .footer)
    }
    public struct SettlementReward: Equatable, Sendable {
        public let amount: Int
        public let isArcEnergy: Bool
    }
    /// Settlement "战斗奖励" shows "+1200" for unit XP, or "+6" followed by
    /// the arc-energy bolt glyph (OCR often reads it as a trailing symbol
    /// such as "X"/"~") once the unit is maxed ("最大"). Parse the number and
    /// classify the reward so arc energy is counted instead of lost.
    public static func settlementReward(_ t: TextSnapshot) -> SettlementReward? {
        for token in t.tokens where TextZone.lower.contains(token.rect.midY,in: t.viewport) {
            let raw = token.text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard raw.hasPrefix("+") || raw.hasPrefix("＋") else { continue }
            let body = raw.dropFirst()
            let digits = body.prefix { ($0.isASCII && $0.isNumber) || $0 == "," || $0 == "，" }
            let number = digits.filter { $0 != "," && $0 != "，" }
            guard let amount = Int(number), amount > 0 else { continue }
            let suffix = body.dropFirst(digits.count).trimmingCharacters(in: .whitespacesAndNewlines)
            let isArcEnergy = !suffix.isEmpty || t.has("最大")
            return SettlementReward(amount: amount, isArcEnergy: isArcEnergy)
        }
        return nil
    }
    public static func record(_ reward: SettlementReward, into statistics: inout RunStatistics) {
        if reward.isArcEnergy {
            statistics.arcEnergy += reward.amount
            statistics.arcRewarded = true
        } else {
            statistics.experience += reward.amount
        }
    }
    /// The post-quest "任务" reward card shows "+54" plus the arc-energy bolt
    /// and a footer "领取" button. It appears after a battle settlement and
    /// must be claimed before returning to the map. OCR frequently drops the
    /// tiny bolt after the number and the card has no "最大" plate, so when
    /// this run has already observed arc-energy settlement rewards (maxed
    /// roster), the quest reward is arc energy too.
    public static func taskRewardClaim(_ t: TextSnapshot, arcEnergyKnown: Bool = false) -> SettlementReward? {
        guard t.has("领取",zone: .footer), t.has("任务",zone: .content),
              let reward = settlementReward(t) else { return nil }
        if arcEnergyKnown || t.has("弧光") {
            return SettlementReward(amount: reward.amount, isArcEnergy: true)
        }
        return reward
    }
    public struct ExperienceTomeChoice: Equatable, Sendable {
        public let target: CGPoint
        public let page: String
    }
    /// Level-up tomes ("经验书") present two candidate cards over the blurred
    /// map with a bottom row: gained XP ("+1200") left of the paw button and
    /// an "N/M" page counter to its right. A "最大" plate only marks an
    /// already-maxed candidate, so it must never be required. Tap the left
    /// candidate: the game applies it and advances to the next tome, or
    /// returns to the map once the counter is gone.
    public static func experienceTomeChoice(_ t: TextSnapshot, contentBounds: CGRect) -> ExperienceTomeChoice? {
        let lower = t.tokens.filter {
            $0.confidence >= 0.25 && TextZone.lower.contains($0.rect.midY,in: t.viewport)
        }
        let page = lower.first {
            TextSnapshot.cleaned($0.text).range(of: #"^[0-9]+\s*[/／]\s*[0-9]+$"#,options: .regularExpression) != nil
        }
        guard let page else { return nil }
        let rowTolerance = max(30, contentBounds.height * 0.03)
        let gain = lower.filter {
            let text = TextSnapshot.cleaned($0.text)
            return text.range(of: #"^[+＋][0-9][0-9,]*$"#,options: .regularExpression) != nil &&
                abs($0.center.y - page.center.y) <= rowTolerance && $0.center.x < page.center.x
        }.max { $0.center.x < $1.center.x }
        guard let gain else { return nil }
        // The gained-XP label sits under the left candidate card at the card's
        // centre x, ~0.21 of the content width below the card's centre.
        let target = CGPoint(x: gain.center.x, y: gain.center.y - contentBounds.width * 0.21)
        return ExperienceTomeChoice(target: target, page: TextSnapshot.cleaned(page.text))
    }
    /// Locate the golden "+N★" button directly by pixel colour across card
    /// columns so resolution and aspect-ratio changes do not miss the button.
    public static func findGoldChoiceButton(_ frame: Frame) -> CGPoint? {
        let b = frame.contentBounds
        let y0 = Int(b.minY + b.height * 0.60)
        let y1 = Int(b.minY + b.height * 0.97)
        guard y1 > y0, b.width > 0 else { return nil }
        let step = max(2, Int(b.width / 180.0))
        let minBandHeight = max(step * 2, Int(b.height * 0.02))
        let columns: [(CGFloat, CGFloat)] = [(0.04, 0.34), (0.35, 0.65), (0.66, 0.96)]
        func isGold(_ x: Int, _ y: Int) -> Bool {
            let (r, g, bl) = frame.rgb(x, y)
            return r > 150 && g > 110 && r > bl * 2.0 && g > bl * 1.5 && r >= g
        }
        for (leftFrac, rightFrac) in columns {
            let cx0 = Int(b.minX + b.width * leftFrac)
            let cx1 = Int(b.minX + b.width * rightFrac)
            guard cx1 > cx0 else { continue }
            var inBand = false, bandStart = 0, bestStart = -1, bestEnd = -1
            var y = y0
            while y < y1 {
                var hit = 0, total = 0, x = cx0
                while x < cx1 {
                    if isGold(x, y) { hit += 1 }
                    total += 1
                    x += step
                }
                let isGoldRow = total > 0 && Double(hit) / Double(total) >= 0.45
                if isGoldRow && !inBand {
                    inBand = true; bandStart = y
                } else if !isGoldRow && inBand {
                    let bandEnd = y - step
                    if bandEnd - bandStart >= minBandHeight && bandEnd - bandStart > bestEnd - bestStart {
                        bestStart = bandStart; bestEnd = bandEnd
                    }
                    inBand = false
                }
                y += step
            }
            if inBand && y1 - bandStart >= minBandHeight && y1 - bandStart > bestEnd - bestStart {
                bestStart = bandStart; bestEnd = y1
            }
            if bestStart >= 0 {
                var minX = cx1, maxX = cx0, by = bestStart
                while by <= bestEnd {
                    var x = cx0
                    while x < cx1 {
                        if isGold(x, by) {
                            if x < minX { minX = x }
                            if x > maxX { maxX = x }
                        }
                        x += step
                    }
                    by += step
                }
                if maxX >= minX {
                    return CGPoint(x: Double(minX + maxX) / 2.0, y: Double(bestStart + bestEnd) / 2.0)
                }
            }
        }
        return nil
    }
    /// Leader/soldier collection choice ("主将选择!" / "士兵选择!") shows up to
    /// three cards with "N/25" star progress and yellow "+N★" buttons instead of
    /// a "选择" text button. Resolve the tap target with OCR + pixel fallbacks
    /// so the engine never stalls across different screen resolutions.
    public static func collectionChoiceTarget(_ t: TextSnapshot, contentBounds: CGRect, frame: Frame? = nil) -> CGPoint {
        if let button = t.find("选择", exact: true, zone: .lower) {
            return button.center
        }
        let lower = t.tokens.filter {
            $0.confidence >= 0.25 && TextZone.lower.contains($0.rect.midY, in: t.viewport)
        }
        let buttonMinY = contentBounds.minY + contentBounds.height * 0.65
        if let starButton = lower.filter({
            $0.center.y >= buttonMinY &&
                TextSnapshot.cleaned($0.text).range(of: #"^[+＋][1-9][0-9]*"#, options: .regularExpression) != nil
        }).min(by: { $0.center.x < $1.center.x }) {
            return starButton.center
        }
        if let frame, let goldButton = findGoldChoiceButton(frame) {
            return goldButton
        }
        if let progress = lower.filter({
            TextSnapshot.cleaned($0.text).range(of: #"[0-9]+\s*[/／]\s*[0-9]+"#, options: .regularExpression) != nil
        }).min(by: { $0.center.x < $1.center.x }) {
            let y = min(contentBounds.maxY - 1, progress.center.y + contentBounds.width * 0.29)
            return CGPoint(x: progress.center.x, y: y)
        }
        return CGPoint(x: contentBounds.midX, y: contentBounds.minY + contentBounds.height * 0.776)
    }
    func handle(_ frame: Frame, _ t: TextSnapshot) async throws -> Bool {
        // The event "挑战步骤" reward popup covers the modal tabs. OCR then sees
        // only reward rows, page recognition returns .unknown, and the
        // reconciler bounces back until it restarts the game. Close its red X.
        if t.has("挑战步骤") || (t.has("领取每日好物") && t.has("已获取")) {
            let area = frame.contentBounds
            let close = template(["winter/challenge_steps_close.png"],frame,region: area,threshold: 0.82,
                                 objectWidth: area.width*0.07...area.width*0.11)?.center
                ?? CGPoint(x: area.midX,y: area.minY+area.height*0.95)
            emit("INFO","关闭活动挑战步骤弹窗")
            try await tapPoint(close,wait: 1.0); return true
        }
        // Level-up tomes are also .unknown to page recognition, so the
        // reconciler would bounce back and restart the game instead of
        // choosing a candidate. Do it explicitly until the counter is gone.
        if let tome = Self.experienceTomeChoice(t,contentBounds: frame.contentBounds) {
            emit("INFO","领取任务经验书：选择候选（\(tome.page)）")
            try await tapPoint(tome.target,wait: 2.2); return true
        }
        // A visitor's Continue button is not battle settlement or navigation.
        if NavigationPage.isAuthentication(t) {
            navigation.reset(); lastAction = now; phaseStarted = now
            event(.status("请在游戏中选择原账号或完成登录"))
            return true
        }
        if t.has("连接错误") || t.has("会话错误") || t.has("发生错误") {
            transition(.recovery)
            for key in ["重试","确定","重新连接"] {
                if let button = t.find(key,zone: .lower) { try await tap(button,wait: 2); return true }
            }
        }
        if let skip = t.find("点击跳") { try await tap(skip); return true }
        if let done = t.find("Done",zone: .header) { try await tap(done); return true }
        if t.has("暂停"), let resume = t.find("继续",zone: .content) ?? t.find("返回战斗",zone: .content) {
            try await tap(resume); return true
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
        let hasHUD = frame.combatHUD != nil
        let timer = t.hasTimer
        if let begin = BattleStartDetector().find(frame,text: t,templates: templates) {
            emit("INFO","图片特征确认战场开战按钮（\(String(format: "%.2f",begin.score))），点击开始")
            try await tapPoint(begin.center); return true
        }
        if reading.value != nil && (hasHUD || timer) {
            if phase != .battle { beginBattle(); recordBattleClock(t) }
            missingBattleFrames = 0
            try await battle(frame,reading); return true
        }
        let continueButton = t.find("继续",zone: .lower) ?? t.find("世界地图",zone: .lower)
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
                if let reward = Self.settlementReward(t) {
                    Self.record(reward, into: &statistics)
                }
                event(.statistics(statistics)); countedSettlement = true
                emit("INFO","结算：\(statistics.total) 场，胜 \(statistics.wins)，负 \(statistics.losses)，结果未知 \(statistics.unknown)；\(statistics.rewardLabel) \(statistics.rewardValue)")
            }
            if limits.reached(statistics) {
                objectiveCompleted = true
                emit("INFO","达到运行上限，停留结算页供 agent 核验")
                return true
            }
            try await tap(button,wait: 1.5); verifiedEventDifficulty = false; return true
        }
        if phase == .battle {
            missingBattleFrames += 1
            // An unreadable energy numeral is not proof that battle ended.
            if hasHUD || timer {
                event(.perception("等待槽位 \(policy.currentSlot+1)，能量未知，暂停出牌"))
                if missingBattleFrames == 5 { try saveDiagnostic(frame,reason: "energy-unknown") }
                return true
            }
            if missingBattleFrames < 3 { return true }
            transition(.recovery)
        }
        if let claim = Self.taskRewardClaim(t, arcEnergyKnown: statistics.arcRewarded), let button = t.find("领取",zone: .footer) {
            if !countedTaskClaim {
                Self.record(claim, into: &statistics)
                event(.statistics(statistics)); countedTaskClaim = true
                let label = claim.isArcEnergy ? "弧光" : "经验"
                let total = claim.isArcEnergy ? statistics.arcEnergy : statistics.experience
                emit("INFO","领取任务奖励：\(label) \(claim.amount)（累计 \(total)）")
            }
            try await tap(button,wait: 1.3); return true
        }
        if let button = t.find("领取奖励",zone: .lower) ?? t.find("领取",zone: .footer) {
            try await tap(button,wait: 1.3); return true
        }
        if t.has("士兵选择") || t.has("主将选择") {
            let target = Self.collectionChoiceTarget(t, contentBounds: frame.contentBounds, frame: frame)
            emit("INFO", "主将/士兵选择：自动选择候选")
            try await tapPoint(target, wait: 2.0)
            return true
        }
        if t.has("等级提升") {
            if let button = t.find("继续",zone: .lower) ?? t.find("确定",zone: .lower) {
                emit("INFO", "等级提升：点击按钮继续")
                try await tap(button, wait: 1.5)
            } else {
                let area = frame.contentBounds
                emit("INFO", "等级提升：点击屏幕跳过")
                try await tapPoint(CGPoint(x: area.midX, y: area.minY + area.height * 0.50), wait: 1.5)
            }
            return true
        }
        if t.has("选择经验") || t.has("经验选择"), let button = t.find("选择",exact: true) {
            try await tap(button); return true
        }
        if t.has("未领取的物品"), let claim = template(["img/take_lost_button.png"],frame,region: frame.contentBounds,threshold: 0.88) {
            try await tapPoint(claim.center); return true
        }
        if t.has("退出游戏"), let cancel = t.find("取消") { try await tap(cancel); return true }
        if t.has("重来") && t.has("投降") { try await device.back(); return true }
        // Loading/intro frames can still contain map labels from the previous
        // scene. Never run map/template navigation while a match is in flight.
        if phase == .queue {
            event(.status("等待战斗画面载入")); return true
        }
        return try await navigate(frame,t)
    }

    private var navigationTarget: NavigationOwner {
        NavigationOwner.target(mode: config.mode, questsExhausted: autoQuestsExhausted)
    }

    func navigate(_ frame: Frame, _ t: TextSnapshot) async throws -> Bool {
        let page = NavigationPage.recognize(t,frame: frame)
        let fingerprint = t.tokens.filter { $0.confidence >= 0.25 }.map { TextSnapshot.cleaned($0.text) }.sorted().joined(separator: "|")
        switch navigation.decide(page,target: navigationTarget,fingerprint: fingerprint) {
        case .proceed:
            if case .seasonal = navigationTarget { return try await seasonal(frame,t) }
            if navigationTarget == .arclight { return try await arclight(frame,t,page: page) }
            return try await standard(frame,t)
        case .back:
            verifiedEventDifficulty = false; normalListCandidate = nil; mapSearch = MapSearchPolicy()
            winterTaskTabRequested = false
            transition(.preparing)
            emit("INFO","页面归位：\(page.title) → 返回上一级，目标\(navigationTarget.title)")
            if let back = t.find("返回",zone: .footer) ?? t.find("关闭",zone: .any) {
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

    private func beginBattle() {
        navigation.reset()
        transition(.battle); countedSettlement = false; countedTaskClaim = false; previousCards = []
        policy = DeploymentPolicy(); placement = PlacementTracker(); missingBattleFrames = 0
    }
    private func recordBattleClock(_ t: TextSnapshot) {
        if let clock = t.tokens.first(where: { TextZone.header.contains($0.rect.midY,in: t.viewport) && $0.text.range(of: #"^\d[:：]\d{2}$"#,options: .regularExpression) != nil }) {
            emit("INFO","识别到战斗计时：\(clock.text)")
        }
    }

    private func battle(_ frame: Frame, _ reading: EnergyReading) async throws {
        guard let e = reading.value else { return }
        let hand = try cards.read(frame,energy: e)
        let usesOverlay = device is ADBClient
        let deploymentTarget: CGPoint?
        if usesOverlay, let hud = frame.combatHUD {
            // No overlay: deploy directly in the central battlefield, without
            // classifying spells/unbound units or waiting for a structure badge.
            deploymentTarget = CGPoint(x: frame.contentBounds.midX,
                                       y: frame.contentBounds.minY+(hud.top-frame.contentBounds.minY)*0.6)
        } else {
            deploymentTarget = placement.update(PlacementPlanner().targets(frame),frame: frame,now: now)
        }
        let names: [CardAvailability:String] = [.ready:"可用",.unaffordable:"不足",.uncertain:"待确认",.empty:"空"]
        let waitingCost = hand.first { $0.slot == policy.currentSlot }?.cost.map(String.init) ?? "未知"
        event(.perception("顺序部署：等待槽位 \(policy.currentSlot+1)（费用 \(waitingCost)）；能量 \(e)（\(String(format: "%.2f",reading.confidence))），卡牌：" + hand.map { "\($0.slot+1):\(names[$0.availability]!)" }.joined(separator: " ")))
        let previous = previousCards
        previousCards = hand
        guard e > 0 else { return }
        let stable = hand.filter { card in previous.contains {
            $0.slot == card.slot && $0.cost == card.cost && $0.availability == .ready &&
            hypot($0.center.x-card.center.x,$0.center.y-card.center.y) < card.artwork.width*0.15
        } }
        guard let card = policy.choose(stable) else { return }
        guard let target = deploymentTarget else {
            event(.perception("等待识别友方部署锚点，保留当前槽位 \(policy.currentSlot+1)")); return
        }
        let source = card.center
        try Task.checkCancellation()
        emit("DEBUG","准备部署槽位 \(card.slot+1)，费用 \(card.cost.map(String.init) ?? "未知")，起点 \(Int(source.x)),\(Int(source.y)) → \(Int(target.x)),\(Int(target.y))；\(card.reason)")
        if let adb = device as? ADBClient, let hud = frame.combatHUD {
            let result = try await adb.deployUsingOverlay(from: source,before: frame,hud: hud,fallback: target)
            emit("DEBUG","部署选点：\(result.1)，\(Int(result.0.x)),\(Int(result.0.y))")
        } else {
            try await device.swipe(from: source,to: target,duration: 180)
        }
        policy.didSendDrag(slot: card.slot)
        statistics.deployments += 1; lastAction = now
        if !firstDeploymentSent {
            firstDeploymentSent = true
            emit("INFO","首次部署耗时：进入战斗阶段后 \(String(format: "%.2f",now-phaseStarted)) 秒，槽位 \(card.slot+1)")
        }
        // Only refresh the played slot's temporal evidence. Identical/repeatable
        // cards are valid: neither artwork change nor energy loss gates rotation.
        previousCards = hand.filter { $0.slot != card.slot }
        emit("INFO","已发送部署：槽位 \(card.slot+1)，下一槽位 \(policy.currentSlot+1)")
        event(.statistics(statistics))
    }

    private func seasonal(_ frame: Frame, _ t: TextSnapshot) async throws -> Bool {
        let halloween = config.mode == "halloween"
        let winter = config.mode == "winter"
        let difficulty = "普通难度合作"
        if Self.eventList(t) {
            mapSearch = MapSearchPolicy()
            transition(.preparing); verifiedEventDifficulty = false
            // The winter entrance opens on the challenge tab. Switch once to the
            // task tab before looking for the cooperative difficulty row.
            if winter && !winterTaskTabRequested {
                winterTaskTabRequested = true
                if let tab = t.find("任务",exact: true,zone: .tabs) {
                    emit("INFO","切换到冬幕节任务标签")
                    try await tap(tab); return true
                }
            }
            if t.has("活动挑战") || t.has("制作南瓜灯") || t.has("使用万圣节棋子") {
                if let tab = t.find("任务",exact: true,zone: .tabs) { try await tap(tab); return true }
            }
            if let normal = t.find(difficulty, zone: .lower) {
                let candidate = normal.center
                // Require the list row to settle across two distinct captures.
                if let previous = normalListCandidate, abs(previous.y-candidate.y) < normal.rect.height*0.3 {
                    emit("INFO","选择\(difficulty)")
                    try await tapPoint(candidate,wait: 1.2); normalListCandidate = nil
                    verifiedEventDifficulty = true
                } else { normalListCandidate = candidate }
                return true
            }
            normalListCandidate = nil
            let area = frame.contentBounds
            try await device.swipe(from: CGPoint(x: area.midX,y: area.minY+area.height*0.76),
                                   to: CGPoint(x: area.midX,y: area.midY),duration: 450)
            lastAction = now; try await pause(1); return true
        }
        if t.has("开始",zone: .footer) && t.has("返回",zone: .footer) {
            if Self.seasonalDetailMatches(t,difficulty: difficulty,selectedCooperativeRow: verifiedEventDifficulty),
               let start = t.find("开始",zone: .footer) {
                verifiedEventDifficulty = true
                emit("INFO","详情页已确认\(difficulty)，开始任务")
                try await tap(start,wait: 1.3); return true
            }
            if let back = t.find("返回",zone: .footer) {
                emit("WARNING","详情页难度不符或无法确认，返回重选")
                verifiedEventDifficulty = false; try await tap(back); return true
            }
        }
        if let queue = t.find("队列",zone: .lower) {
            guard verifiedEventDifficulty else { try await device.back(); lastAction = now; return true }
            try await tap(queue,wait: 2); transition(.queue); return true
        }
        if halloween {
            if let entry = template(["halloween/halloween_entry_native.png","halloween/halloween_entry.png","halloween/halloween_entry_orig.png"],frame,
                                    region: frame.contentBounds,threshold: 0.77) {
                emit("INFO","打开万圣节入口"); try await tapPoint(entry.center,wait: 1.5); navigation.didOpen(navigationTarget); return true
            }
            if let beacon = template(["halloween/halloween_tag.png","halloween/halloween_tag_orig.png"],frame,
                                     region: frame.contentBounds,threshold: 0.8) {
                try await tapPoint(beacon.center,wait: 2); return true
            }
            if t.has("竞技",zone: .footer) {
                guard let direction = mapSearch.nextDirection() else {
                    try saveDiagnostic(frame,reason: "event-map-search-exhausted")
                    throw EngineError.message("双向搜索后仍未找到万圣节入口，已停止拖动。请将活动入口移入屏幕后重试。")
                }
                emit("INFO","搜索万圣节入口：向\(direction < 0 ? "左" : "右")拖动地图")
                let area = frame.contentBounds, dx = area.width*0.23*Double(direction)
                try await device.swipe(from: CGPoint(x: area.midX-dx,y: area.midY),
                                       to: CGPoint(x: area.midX+dx,y: area.midY),duration: 450)
                lastAction = now; try await pause(1.2); return true
            }
        } else if winter {
            if t.has("竞技",zone: .footer) {
                if let label = t.find("冬幕节",zone: .content) {
                    emit("INFO","打开冬幕节入口"); try await tapPoint(label.center,wait: 1.5)
                    navigation.didOpen(navigationTarget); winterTaskTabRequested = false; return true
                }
                // The snow-globe icon is a fixed share of the map width at this emulator
                // resolution; bounding the scale keeps a single match under ~2s.
                if let entry = template(["winter/winter_entry_native.png","winter/winter_entry.png","winter/winter_entry_orig.png"],frame,
                                        region: frame.contentBounds,threshold: 0.77,
                                        objectWidth: frame.contentBounds.width*0.15...frame.contentBounds.width*0.35) {
                    emit("INFO","打开冬幕节入口")
                    // The globe itself is decorative. Its countdown plate is the hit target,
                    // so prefer that OCR token and fall back to a measured offset below the globe.
                    let plate = t.tokens.filter { token in
                        let text = TextSnapshot.cleaned(token.text)
                        return token.confidence >= 0.25 && text.contains("小时") &&
                            abs(token.center.x-entry.center.x) < frame.contentBounds.width*0.16 &&
                            token.center.y > entry.center.y &&
                            token.center.y < entry.center.y+frame.contentBounds.height*0.2
                    }.min { abs($0.center.x-entry.center.x) < abs($1.center.x-entry.center.x) }
                    let target = plate?.center ?? CGPoint(x: entry.center.x,
                                                          y: entry.center.y+frame.contentBounds.height*0.106)
                    try await tapPoint(target,wait: 1.5)
                    navigation.didOpen(navigationTarget); winterTaskTabRequested = false; return true
                }
                guard let direction = mapSearch.nextDirection() else {
                    try saveDiagnostic(frame,reason: "event-map-search-exhausted")
                    throw EngineError.message("双向搜索后仍未找到冬幕节入口，已停止拖动。请将活动入口移入屏幕后重试。")
                }
                emit("INFO","搜索冬幕节入口：向\(direction < 0 ? "左" : "右")拖动地图")
                let area = frame.contentBounds, dx = area.width*0.23*Double(direction)
                try await device.swipe(from: CGPoint(x: area.midX-dx,y: area.midY),
                                       to: CGPoint(x: area.midX+dx,y: area.midY),duration: 450)
                lastAction = now; try await pause(1.2); return true
            }
        } else if t.has("挑战") && t.has("任务"), let tab = t.find("任务",exact: true,zone: .tabs) {
            try await tap(tab); return true
        }
        if let start = t.find("开始",zone: .lower), t.has("点击") { try await tap(start); return true }
        return false
    }

    private func arclight(_ frame: Frame, _ t: TextSnapshot, page: NavigationPage) async throws -> Bool {
        transition(.preparing)
        if page == .arclight || page == .unownedDetail {
            if ArclightPage.isComplete(t) {
                objectiveCompleted = true
                emit("INFO","当前区域弧光任务已全部完成，已停止。其他区域请重新定位后启动。")
                return true
            }
            if let start = t.find("开始",zone: .lower) {
                try await tap(start,wait: 1.5); return true
            }
            if let reward = t.find("领取奖励",zone: .content) {
                try await tap(reward); return true
            }
            // Reward labels belong to unfinished surge rows. Avoid completed rows.
            if let row = t.tokens.filter({ $0.confidence >= 0.25 &&
                TextZone.content.contains($0.rect.midY,in: t.viewport) &&
                TextSnapshot.cleaned($0.text).contains("奖励") }).sorted(by: { $0.rect.midY < $1.rect.midY }).first {
                try await tap(row); navigation.didOpen(.arclight); return true
            }
            if let row = template(["arclight/task_list_tag.png","arclight/task_list_tag2.png"],frame,region: frame.contentBounds,threshold: 0.88) {
                try await tapPoint(row.center); navigation.didOpen(.arclight); return true
            }
            return false
        }
        guard page == .map else { return false }
        let intros = (1...16).map { "arclight/intro\($0 == 1 ? "" : String($0)).png" }
        if ArclightPage.hasMapMarkerColors(frame) {
            let area = frame.contentBounds
            let mapArea = CGRect(x: area.minX,y: area.minY+area.height*0.1,width: area.width,height: area.height*0.59)
            for name in ["arclight/map_tag.png"] + intros {
                if let entry = templates.match(name,frame: frame,region: mapArea,threshold: 0.88,
                                               objectWidth: area.width*0.025...area.width*0.20) {
                    try await tapPoint(entry.center); navigation.didOpen(.arclight); return true
                }
            }
        }
        guard let direction = mapSearch.nextDirection() else {
            try saveDiagnostic(frame,reason: "arclight-map-search-exhausted")
            throw EngineError.message("未找到可用弧光入口，已停止。请打开弧光区域后重试。")
        }
        let area = frame.contentBounds, dx = area.width*0.23*Double(direction)
        emit("INFO","搜索弧光入口：向\(direction < 0 ? "左" : "右")拖动地图")
        try await device.swipe(from: CGPoint(x: area.midX-dx,y: area.midY),to: CGPoint(x: area.midX+dx,y: area.midY),duration: 450)
        lastAction = now; try await pause(1.2); return true
    }

    public static func hasNoQuestsAvailable(_ t: TextSnapshot) -> Bool {
        guard t.find("任务", zone: .footer) == nil, t.find("竞技", zone: .footer) != nil else { return false }
        if t.has("新奖励", zone: .footer) { return true }
        return t.tokens.contains { token in
            token.confidence >= 0.25 &&
                TextZone.footer.contains(token.rect.midY, in: t.viewport) &&
                TextSnapshot.cleaned(token.text).range(of: #"[0-9]+\s*(小时|分钟|分|秒)"#, options: .regularExpression) != nil
        }
    }

    private func standard(_ frame: Frame, _ t: TextSnapshot) async throws -> Bool {
        transition(.preparing)
        let isMap = NavigationPage.recognize(t) == .map
        if !isMap {
            if let queue = t.find("队列",zone: .lower) { try await tap(queue,wait: 2); transition(.queue); return true }
            if let start = t.find("开始",zone: .lower) { try await tap(start,wait: 1.5); return true }
        }
        if config.mode == "", isMap {
            let tasksBtn = t.find("任务", zone: .footer)
            if tasksBtn != nil, autoQuestsExhausted {
                autoQuestsExhausted = false
                emit("INFO", "自动模式：检测到新任务已刷新，切回普通任务")
            } else if tasksBtn == nil, !autoQuestsExhausted, Self.hasNoQuestsAvailable(t) {
                autoQuestsExhausted = true
                emit("INFO", "自动模式：当前无可用任务，切换为竞技")
            }
        }
        if navigationTarget == .arena {
            if let brawl = t.find("乱斗",zone: .lower) { try await tap(brawl,wait: 2); return true }
            if let arena = t.find("竞技",zone: .footer) {
                try await tap(arena); navigation.didOpen(.arena); emit("INFO","已打开竞技界面"); return true
            }
        } else {
            if isMap,
               let tasks = t.find("任务",zone: .footer) {
                try await tap(tasks); navigation.didOpen(.quests); emit("INFO","已打开任务界面"); return true
            }

        }
        return false
    }
}
