import Foundation
import CoreGraphics

public struct EnemyTarget: Sendable {
    public let point: CGPoint
    public let neighbors: Int
}

/// Uses only the already captured held-card frame. Red HUD ornaments and broad
/// effects are rejected by marker shape, measured glyph size and white digits.
public struct EnemyTargetPlanner: Sendable {
    public init() {}
    public func target(_ frame: Frame, hud: CombatHUD) -> EnemyTarget? {
        let v = frame.contentBounds
        let glyph = hud.slots.map { $0.costBounds.height }.reduce(0,+)/Double(max(1,hud.slots.count))
        guard glyph > 0 else { return nil }
        let region = CGRect(x: v.minX,y: v.minY+v.height*0.18,width: v.width,
                            height: hud.top-v.minY-v.height*0.18)
        guard region.height > 0 else { return nil }
        let step = max(1,Int(glyph/18))
        let components = PixelComponents.find(frame,region: region,step: step) { r,g,b in
            r > 140 && r > g*1.65 && r > b*1.7 && g < 130 && b < 120
        }
        var targets: [CGPoint] = []
        for component in components {
            let r = component.rect
            guard component.count > 8, r.width < glyph*8, r.height < glyph*1.3 else { continue }
            let bar = r.width > r.height*2.8 && r.height > glyph*0.12 && r.height < glyph*0.65 && r.width > glyph*1.1
            var white = 0, samples = 0
            if !bar, r.height > glyph*0.3, r.width > glyph*0.35, r.width < r.height*3 {
                for y in stride(from: Int(r.minY),to: Int(r.maxY),by: step) {
                    for x in stride(from: Int(r.minX),to: Int(r.maxX),by: step) {
                        let (red,green,blue) = frame.rgb(x,y); samples += 1
                        if min(red,green,blue) > 185 && max(red,green,blue)-min(red,green,blue) < 65 { white += 1 }
                    }
                }
            }
            let level = samples > 0 && Double(white)/Double(samples) > 0.06
            guard bar || level else { continue }
            let p = CGPoint(x: r.midX,y: r.maxY+(bar ? glyph*2.4 : r.height*2.4))
            // Never linger in camera scroll bands, even for enemies at the edge.
            let safe = region.insetBy(dx: glyph,dy: glyph)
            guard safe.contains(p), !targets.contains(where: { hypot($0.x-p.x,$0.y-p.y) < glyph*1.5 }) else { continue }
            targets.append(p)
        }
        guard !targets.isEmpty else { return nil }
        let radius = glyph*5
        var best = targets[0], bestCount = 0
        for p in targets {
            var count = 0
            for q in targets {
                if hypot(Double(q.x-p.x),Double(q.y-p.y)) < radius { count += 1 }
            }
            if count > bestCount || (count == bestCount && p.y < best.y) {
                best = p; bestCount = count
            }
        }
        return EnemyTarget(point: best,neighbors: bestCount)
    }
}
