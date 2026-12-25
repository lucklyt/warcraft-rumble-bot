import Foundation

public enum SeasonalEvent: String, Sendable, CaseIterable {
    case halloween = "万圣节", winter = "冬幕节", arthas = "阿尔萨斯"
}

public enum NavigationOwner: Equatable, Sendable {
    case arena, quests, arclight, seasonal(SeasonalEvent)
    public static func target(mode: String, questsExhausted: Bool = false) -> NavigationOwner {
        switch mode {
        case "arclight": return .arclight
        case "pvp": return .arena
        case "halloween": return .seasonal(.halloween)
        case "winter": return .seasonal(.winter)
        case "arthas": return .seasonal(.arthas)
        case "": return questsExhausted ? .arena : .quests
        default: return .quests
        }
    }
    public var title: String {
        switch self {
        case .arena: return "竞技"
        case .quests: return "普通任务"
        case .arclight: return "弧光任务"
        case let .seasonal(event): return event.rawValue
        }
    }
}

public enum NavigationPage: Equatable, Sendable {
    case map, arena, quests, arclight, seasonal(SeasonalEvent?), unownedDetail, other, unknown, loading, authentication, protected

    public static func isMatching(_ t: TextSnapshot) -> Bool {
        ["正在寻找伙伴", "正在为你匹配", "匹配中", "正在匹配", "正在寻找对手"].contains { t.has($0) }
    }

    public static func isAuthentication(_ t: TextSnapshot) -> Bool {
        t.has("选择通行证") || t.has("以游客身份继续") || t.has("登录或创建") ||
        (t.has("战网通行证") && t.has("登录"))
    }

    public static func recognize(_ t: TextSnapshot, frame: Frame? = nil) -> NavigationPage {
        if isAuthentication(t) { return .authentication }
        let hasTimer = t.hasTimer
        if isMatching(t) || hasTimer || t.has("暂停") || (t.has("重来") && t.has("投降")) ||
            t.has("继续",zone: .lower) || t.find("胜利",exact: true,zone: .content) != nil || t.find("失败",exact: true,zone: .content) != nil || t.find("平局",exact: true,zone: .content) != nil {
            return .protected
        }
        // Seasonal ownership comes from the event title in the header. A task
        // card on the ordinary quest picker may also carry an event name
        // (e.g. "阿尔萨斯-米奈希尔") and must not claim the whole page.
        let event = SeasonalEvent.allCases.first { t.has($0.rawValue,zone: .header) }
        let detail = t.has("开始",zone: .lower) && t.has("返回",zone: .footer)
        let queue = t.has("队列",zone: .lower)
        let cooperative = t.has("普通难度合作") || t.has("英雄难度合作")
        if AutomationEngine.eventList(t) || cooperative ||
            (event != nil && (detail || queue || t.has("挑战",zone: .tabs) || t.has("奖励",zone: .tabs))) {
            return .seasonal(event)
        }
        if t.has("乱斗",zone: .lower) || t.has("好友决斗") ||
            (t.has("竞技",zone: .content) && (t.has("赛季") || detail || queue)) {
            return .arena
        }
        // A surge panel can leave the map navigation visible behind it.
        // Never infer ownership from the generic green Start button alone.
        if ArclightPage.matches(t, frame: frame) { return .arclight }
        if t.has("选择任务") || t.has("每日任务") ||
            (t.has("任务",zone: .content) && (t.has("经验") || t.has("开始",zone: .lower) || detail || queue)) {
            return .quests
        }
        // Foreground panels take precedence over navigation labels showing behind them.
        if ["商店", "军队", "公会", "地下城", "收藏"].contains(where: { t.find($0,exact: true,zone: .content) != nil }) {
            return .other
        }
        if t.has("地图",zone: .footer) ||
            t.has("新奖励",zone: .footer) ||
            (t.find("任务",exact: true,zone: .footer) != nil && t.has("竞技",zone: .footer)) {
            return .map
        }
        if detail || queue { return .unownedDetail }
        if t.has("返回",zone: .footer) || t.has("关闭",zone: .any) { return .other }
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
        case .quests: return "普通任务页面"
        case .arclight: return "弧光任务页面"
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
        case .arclight: return owned(.arclight,target: target)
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
