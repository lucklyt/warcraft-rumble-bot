import Foundation
import CoreGraphics

/// The clock is optional: verify the full battle-start button around OCR text.
/// Object sizes and search windows follow the measured text, not screen scaling.
public struct BattleStartDetector: Sendable {
    public init() {}
    public func find(_ frame: Frame, text: TextSnapshot, templates: TemplateLibrary) -> TemplateMatch? {
        guard !AutomationEngine.eventList(text),
              !text.has("返回",zone: .footer), !text.has("奖励任务"), !text.has("选择任务") else { return nil }
        let candidates = text.tokens.filter {
            $0.confidence >= 0.25 && TextSnapshot.cleaned($0.text).trimmingCharacters(in: CharacterSet(charactersIn: "!")) == "开始" &&
            TextZone.lower.contains($0.rect.midY,in: text.viewport)
        }
        for token in candidates {
            let r = token.rect
            guard r.width > 0, r.height > 0 else { continue }
            let region = CGRect(x: r.midX-r.width*2,y: r.midY-r.height*3,
                                width: r.width*4,height: r.height*6).intersection(frame.contentBounds)
            if let match = templates.match("combat/battle-start.png",frame: frame,region: region,threshold: 0.9,
                                           objectWidth: r.width*1.9...r.width*3.1),
               abs(match.center.x-r.midX) < r.width*0.6,
               abs(match.center.y-r.midY) < r.height*1.2 {
                return match
            }
        }
        return nil
    }
}
