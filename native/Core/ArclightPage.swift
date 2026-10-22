import Foundation

/// Surge ownership requires panel evidence, never the map's blue icons alone.
public enum ArclightPage {
    private static func progress(_ t: TextSnapshot) -> String? {
        t.tokens.first { $0.confidence >= 0.25 && TextZone.lower.contains($0.rect.midY,in: t.viewport) &&
            TextSnapshot.cleaned($0.text).range(of: #"^[0-5]/5$"#,options: .regularExpression) != nil
        }.map { TextSnapshot.cleaned($0.text) }
    }
    public static func hasMapMarkerColors(_ frame: Frame) -> Bool {
        let a = frame.contentBounds
        for y in stride(from: 12,through: 68,by: 3) {
            for x in stride(from: 2,through: 98,by: 3) {
                let (r,g,b) = frame.rgb(Int(a.minX+a.width*Double(x)/100),Int(a.minY+a.height*Double(y)/100))
                if b > 95 && b > r*1.3 && g > r*1.2 { return true }
            }
        }
        return false
    }
    public static func isComplete(_ t: TextSnapshot) -> Bool { progress(t) == "5/5" }
    public static func matches(_ t: TextSnapshot, frame: Frame?) -> Bool {
        guard t.has("返回",zone: .footer) else { return false }
        if t.has("弧光",zone: .content) || t.has("战队成员会替换") { return true }
        let surgeList = progress(t) != nil && (t.has("奖励",zone: .content) || isComplete(t))
        // Non-army surge modifiers have different descriptions. Combine the coin
        // bonus with the blue panel; ordinary quest XP and campaign panels differ.
        // Vision can append the adjacent coin glyph as a digit (e.g. +605).
        let coinBonus = t.tokens.contains { $0.confidence >= 0.25 &&
            TextZone.content.contains($0.rect.midY,in: t.viewport) &&
            TextSnapshot.cleaned($0.text).range(of: #"^\+[46]0[0-9A-Za-z金币]?$"#,options: .regularExpression) != nil }
        guard surgeList || coinBonus, let frame else { return false }
        let area = frame.contentBounds
        var blue = 0, samples = 0
        for y in stride(from: 25,through: 80,by: 2) {
            for x in stride(from: 20,through: 80,by: 2) {
                let (r,g,b) = frame.rgb(Int(area.minX+area.width*Double(x)/100),Int(area.minY+area.height*Double(y)/100))
                samples += 1
                if b > 70 && b > r*1.35 && b > g*1.08 { blue += 1 }
            }
        }
        return Double(blue)/Double(samples) > 0.16
    }
}
