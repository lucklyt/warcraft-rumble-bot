import Foundation

public enum SeasonalEvent: String, Sendable, CaseIterable {
    case halloween = "万圣节", winter = "冬幕节", arthas = "阿尔萨斯"
}

public enum NavigationOwner: Equatable, Sendable {
    case arena, quests, seasonal(SeasonalEvent)
    public static func target(mode: String, completed: Int) -> NavigationOwner {
        switch mode {
        case "pvp": return .arena
        case "halloween": return .seasonal(.halloween)
        case "winter": return .seasonal(.winter)
        case "arthas": return .seasonal(.arthas)
        case "": return completed >= 20 ? .arena : .quests
        default: return .quests
        }
    }
    public var title: String {
        switch self {
        case .arena: return "竞技"
        case .quests: return "任务"
        case let .seasonal(event): return event.rawValue
        }
    }
}

public enum NavigationPage: Equatable, Sendable {
    case map, arena, quests, seasonal(SeasonalEvent?), unownedDetail, other, unknown, loading, authentication, protected

    public static func isMatching(_ t: TextSnapshot) -> Bool {
        ["正在寻找伙伴", "正在为你匹配", "匹配中", "正在匹配", "正在寻找对手"].contains { t.has($0) }
    }

    public static func isAuthentication(_ t: TextSnapshot) -> Bool {
        t.has("选择通行证") || t.has("以游客身份继续") || t.has("登录或创建") ||
        (t.has("战网通行证") && t.has("登录"))
    }

    public static func recognize(_ t: TextSnapshot) -> NavigationPage {
        if isAuthentication(t) { return .authentication }
        let hasTimer = t.tokens.contains {
            $0.rect.midY < 175 && (400...680).contains($0.rect.midX) &&
            $0.text.range(of: #"\d[:：]\d{2}"#,options: .regularExpression) != nil
        }
        if isMatching(t) || hasTimer || t.has("暂停") || (t.has("重来") && t.has("投降")) ||
            t.has("继续",y: 1300...1900) || t.find("胜利",exact: true,y: 0...700) != nil || t.find("失败",exact: true,y: 0...700) != nil || t.find("平局",exact: true,y: 0...700) != nil {
            return .protected
        }
        let event = SeasonalEvent.allCases.first { t.has($0.rawValue,y: 200...1500) }
        let detail = t.has("开始",y: 850...1850) && t.has("返回",y: 1500...1850)
        let queue = t.has("队列",y: 1000...1850)
        let cooperative = t.has("普通难度合作") || t.has("英雄难度合作")
        if AutomationEngine.eventList(t) || cooperative ||
            (event != nil && (detail || queue || t.has("挑战",y: 400...900) || t.has("奖励",y: 400...900))) {
            return .seasonal(event)
        }
        if t.has("乱斗",y: 800...1900) || t.has("好友决斗") ||
            (t.has("竞技",y: 0...1450) && (t.has("赛季") || detail || queue)) {
            return .arena
        }
        if t.has("选择任务") || t.has("每日任务") ||
            (t.has("任务",y: 0...1400) && (t.has("经验") || t.has("开始",y: 1000...1850) || detail || queue)) {
            return .quests
        }
        // Foreground panels take precedence over navigation labels showing behind them.
        if ["商店", "军队", "公会", "地下城", "收藏"].contains(where: { t.find($0,exact: true,y: 0...1200) != nil }) {
            return .other
        }
        if t.has("地图",y: 1450...1920) ||
            (t.find("任务",exact: true,y: 1450...1800) != nil && t.has("竞技",y: 1500...1900)) {
            return .map
        }
        if detail || queue { return .unownedDetail }
        if t.has("返回",y: 1500...1900) || t.has("关闭",y: 0...1900) { return .other }
        let words = t.tokens.filter { $0.confidence >= 0.25 }.map { $0.text.uppercased() }
        let splash = words.contains { $0.contains("BLIZZARD") || $0.contains("ENTERTAINMENT") } ||
            (words.contains { $0.contains("WARCRAFT") } && words.contains { $0.contains("RUMBLE") })
        if t.has("加载") || t.has("连接中") || words.count < 3 || (words.count < 8 && splash) { return .loading }
        return .unknown
    }

    public var title: String {
        switch self {
        case .map: return "地图"
        case .arena: return "竞技页面"
        case .quests: return "任务页面"
        case let .seasonal(event): return (event?.rawValue ?? "季节活动") + "页面"
        case .unownedDetail: return "归属待确认的详情页面"
        case .other: return "其他页面"
        case .unknown: return "未识别页面"
        case .loading: return "加载页面"
        case .authentication: return "账号选择或登录页面"
        case .protected: return "匹配、战斗或结算页面"
        }
    }
}

public enum NavigationAction: Equatable, Sendable { case proceed, back, wait, restart }

public struct NavigationReconciler: Sendable {
    private var context: NavigationOwner?
    private var returns = 0
    private var unknownFingerprint: String?
    private var unknownFrames = 0
    public init() {}
    public mutating func reset() { self = NavigationReconciler() }
    public mutating func didOpen(_ owner: NavigationOwner) { context = owner }
    public mutating func decide(_ page: NavigationPage, target: NavigationOwner, fingerprint: String) -> NavigationAction {
        switch page {
        case .protected, .authentication:
            reset(); return .wait
        case .loading:
            unknownFrames = 0; unknownFingerprint = nil; return .wait
        case .map:
            context = nil; unknownFrames = 0; unknownFingerprint = nil
            // Returning to a map is not sufficient progress to reset the budget:
            // a wrong entrance could otherwise loop between the same two pages.
            return .proceed
        case .arena: return owned(.arena,target: target)
        case .quests: return owned(.quests,target: target)
        case let .seasonal(event):
            if let event { return owned(.seasonal(event),target: target) }
            if case .seasonal = context, context == target { return owned(target,target: target) }
            return returnOneLevel()
        case .unownedDetail:
            if context == target { return owned(target,target: target) }
            return returnOneLevel()
        case .other: return returnOneLevel()
        case .unknown:
            if unknownFingerprint == fingerprint { unknownFrames += 1 }
            else { unknownFingerprint = fingerprint; unknownFrames = 1 }
            guard unknownFrames >= 3 else { return .wait }
            unknownFrames = 0
            return returnOneLevel()
        }
    }
    private mutating func owned(_ owner: NavigationOwner, target: NavigationOwner) -> NavigationAction {
        guard owner == target else { context = nil; return returnOneLevel() }
        returns = 0; unknownFrames = 0; unknownFingerprint = nil; context = owner
        return .proceed
    }
    private mutating func returnOneLevel() -> NavigationAction {
        guard returns < 5 else { reset(); return .restart }
        returns += 1; context = nil
        return .back
    }
}
