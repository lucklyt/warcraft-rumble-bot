import Foundation
import CoreGraphics

struct PixelComponent {
    let rect: CGRect
    let count: Int
}

enum PixelComponents {
    static func find(_ frame: Frame, region: CGRect, step: Int = 1,
                     matches: (Double,Double,Double) -> Bool) -> [PixelComponent] {
        let r = region.intersection(frame.bounds).integral
        guard !r.isEmpty, !r.isNull else { return [] }
        let columns = max(1,Int(r.width)/step), rows = max(1,Int(r.height)/step)
        var mask = [UInt8](repeating: 0,count: columns*rows)
        for y in 0..<rows {
            for x in 0..<columns {
                let c = frame.rgb(Int(r.minX)+x*step,Int(r.minY)+y*step)
                if matches(c.0,c.1,c.2) { mask[y*columns+x] = 1 }
            }
        }
        var result: [PixelComponent] = []
        for start in mask.indices where mask[start] == 1 {
            var queue = [start], cursor = 0, minX = columns, maxX = 0, minY = rows, maxY = 0
            mask[start] = 0
            while cursor < queue.count {
                let i = queue[cursor]; cursor += 1
                let x = i%columns, y = i/columns
                minX = min(minX,x); maxX = max(maxX,x); minY = min(minY,y); maxY = max(maxY,y)
                for dy in -1...1 {
                    for dx in -1...1 where dx != 0 || dy != 0 {
                        let nx = x+dx, ny = y+dy
                        if nx >= 0, nx < columns, ny >= 0, ny < rows, mask[ny*columns+nx] == 1 {
                            mask[ny*columns+nx] = 0; queue.append(ny*columns+nx)
                        }
                    }
                }
            }
            result.append(PixelComponent(rect: CGRect(x: Int(r.minX)+minX*step,y: Int(r.minY)+minY*step,
                width: (maxX-minX+1)*step,height: (maxY-minY+1)*step),count: queue.count))
        }
        return result
    }
}

public struct HandSlot: Sendable {
    public let costBounds: CGRect
    public let artwork: CGRect
    public let base: CGRect
    public var center: CGPoint { CGPoint(x: artwork.midX,y: artwork.midY) }
}

public struct CombatHUD: Sendable {
    public let energyBounds: CGRect
    public let slots: [HandSlot]
    public var top: Double { slots.map { $0.artwork.minY }.min() ?? energyBounds.minY }
}

/// Finds the repeated numeral row on the actual hand, then the energy badge below it.
/// The row's spacing/size is measured from the image, not inferred from screen width.
public struct HUDLocator: Sendable {
    public init() {}
    public func numeralCandidates(_ frame: Frame) -> [CGRect] {
        let viewport = frame.contentBounds
        let region = CGRect(x: viewport.minX,y: viewport.midY,width: viewport.width,height: viewport.height/2)
        let step = max(1,Int(viewport.width/900))
        let components = PixelComponents.find(frame,region: region,step: step) { r,g,b in
            min(r,g,b) > 175 && max(r,g,b)-min(r,g,b) < 70
        }
        var rects = components.filter {
            $0.rect.height > viewport.width*0.014 && $0.rect.height < viewport.width*0.09 &&
            $0.rect.width > $0.rect.height*0.12 && $0.rect.width < $0.rect.height*1.7 && $0.count > 10
        }.map(\.rect)
        // '10' consists of two disconnected glyphs; combine only aligned close neighbors.
        var merged = true
        while merged {
            merged = false
            outer: for i in rects.indices {
                for j in rects.indices where j > i {
                    let a = rects[i], b = rects[j], h = max(a.height,b.height)
                    let gap = max(a.minX,b.minX)-min(a.maxX,b.maxX)
                    if abs(a.midY-b.midY) < h*0.2, gap >= 0, gap < h*0.3,
                       a.union(b).width < h*1.6, min(a.height,b.height) > h*0.65 {
                        rects[i] = a.union(b); rects.remove(at: j); merged = true; break outer
                    }
                }
            }
        }
        return rects
    }
    public func locate(_ frame: Frame) -> CombatHUD? {
        let candidates = numeralCandidates(frame)
        var best: (Double,[CGRect],CGRect)?
        for seed in candidates {
            let row = candidates.filter {
                abs($0.midY-seed.midY) < seed.height*0.35 &&
                $0.height/seed.height > 0.65 && $0.height/seed.height < 1.5
            }.sorted { $0.midX < $1.midX }
            guard row.count >= 3 else { continue }
            var groups: [(costs: [CGRect], support: Int)] = []
            for i in row.indices {
                for j in row.indices where j > i {
                    for gap in 1...3 {
                        let spacing = (row[j].midX-row[i].midX)/Double(gap)
                        guard spacing > seed.height*2.5, spacing < seed.height*8 else { continue }
                        for offset in 0...3 {
                            let firstX = row[i].midX-spacing*Double(offset)
                            let centers = (0..<4).map { firstX+Double($0)*spacing }
                            let observed = centers.map { x in row.min(by: { abs($0.midX-x) < abs($1.midX-x) }) }.enumerated().map { k,r in
                                r.flatMap { abs($0.midX-centers[k]) < spacing*0.13 ? $0 : nil }
                            }
                            // One slot may be empty while a new mini is being drawn.
                            guard observed.compactMap({ $0 }).count >= 3 else { continue }
                            let four = centers.enumerated().map { k,x in
                                observed[k] ?? CGRect(x: x-seed.width/2,y: seed.minY,width: seed.width,height: seed.height)
                            }
                            groups.append((four,observed.compactMap({ $0 }).count))
                        }
                    }
                }
            }
            for group in groups {
                let four = group.costs
                let gaps = (0..<3).map { four[$0+1].midX-four[$0].midX }
                let spacing = gaps.reduce(0,+)/3
                let h = four.map(\.height).reduce(0,+)/4
                let below = candidates.filter {
                    $0.minY > four.map(\.maxY).max()!+h*0.3 &&
                    $0.midY < seed.midY+h*4 && $0.midX < four[0].midX-h*0.6 &&
                    $0.height/h > 0.65 && $0.height/h < 1.8 &&
                    four[0].midX-$0.midX < spacing*0.75
                }
                guard let energy = below.filter({ rect in
                    let ring = rect.insetBy(dx: -rect.height*0.4,dy: -rect.height*0.3).intersection(frame.bounds)
                    var gold = 0, samples = 0
                    for y in stride(from: Int(ring.minY),to: Int(ring.maxY),by: max(1,Int(rect.height/12))) {
                        for x in stride(from: Int(ring.minX),to: Int(ring.maxX),by: max(1,Int(rect.height/12))) {
                            let (r,g,b) = frame.rgb(x,y)
                            if r > 130 && g > 85 && r > b*1.5 && g > b*1.1 { gold += 1 }
                            samples += 1
                        }
                    }
                    return Double(gold)/Double(max(1,samples)) > 0.08
                }).max(by: { $0.midY < $1.midY }) else { continue }
                let quality = Double(group.support)*10+four.map(\.midY).reduce(0,+)/4/frame.contentBounds.height-gaps.map { abs($0-spacing)/spacing }.reduce(0,+)
                if best == nil || quality > best!.0 { best = (quality,four,energy) }
            }
        }
        guard let (_,costs,energy) = best else { return nil }
        let spacing = (costs[3].midX-costs[0].midX)/3
        let slots = costs.map { cost -> HandSlot in
            let h = cost.height
            return HandSlot(costBounds: cost.insetBy(dx: -h*0.08,dy: -h*0.08),
                artwork: CGRect(x: cost.midX-spacing*0.35,y: cost.minY-h*3.4,width: spacing*0.7,height: h*2.8).intersection(frame.bounds),
                base: CGRect(x: cost.midX-spacing*0.43,y: cost.minY-h*0.6,width: spacing*0.86,height: h*1.2).intersection(frame.bounds))
        }
        return CombatHUD(energyBounds: energy.insetBy(dx: -energy.height*0.08,dy: -energy.height*0.08),slots: slots)
    }
}

/// Uses visible friendly structure evidence. No hard-coded map position fallback.
public struct PlacementPlanner: Sendable {
    public init() {}
    public func targets(_ frame: Frame) -> [CGPoint] {
        guard let hud = frame.combatHUD else { return [] }
        let v = frame.contentBounds
        let battlefield = CGRect(x: v.minX,y: v.minY+v.height*0.15,width: v.width,height: hud.top-v.minY-v.height*0.15)
        let glyphHeight = hud.slots.map { $0.costBounds.height }.reduce(0,+)/Double(hud.slots.count)
        let step = max(1,Int(glyphHeight/8))
        let minimumStructureExtent = glyphHeight*0.8
        let components = PixelComponents.find(frame,region: battlefield,step: step) { r,g,b in
            b > 140 && g > 65 && r < 150 && b > r*1.45 && b > g*1.05
        }.filter {
            $0.rect.width > minimumStructureExtent && $0.rect.height > minimumStructureExtent &&
            $0.count > 18 && $0.rect.width < v.width*0.5 && $0.rect.height < v.width*0.5
        }
        // Health bars are transient: full-health bases can show only a tiny blue
        // level badge with gold wings. Detect that independently at finer sampling.
        let badges = friendlyBadges(frame,battlefield: battlefield,hud: hud)
        let bars = PixelComponents.find(frame,region: battlefield,step: step) { r,g,b in
            b > 160 && g > 85 && g < 205 && r < 100 && b > g*1.15
        }.filter { $0.rect.width > v.width*0.02 && $0.rect.height < v.width*0.08 && $0.rect.width > $0.rect.height*2 }
        let markers = bars.map(\.rect)+badges
        let structures = components.filter { structure in
            markers.contains { marker in
                abs(marker.midX-structure.rect.midX) < max(structure.rect.width,marker.width)*1.5 &&
                marker.midY < structure.rect.midY && structure.rect.midY-marker.midY < structure.rect.height*3.5
            }
        }
        guard let own = structures.max(by: { $0.rect.midY < $1.rect.midY }) else { return [] }
        // A point just behind the observed friendly structure is a conservative
        // deployment candidate. This is an anchor heuristic, not a terrain model.
        let p = CGPoint(x: own.rect.midX,y: own.rect.maxY+own.rect.height*0.25)
        return battlefield.contains(p) ? [p] : []
    }
    private func friendlyBadges(_ frame: Frame,battlefield: CGRect,hud: CombatHUD) -> [CGRect] {
        let step = max(1,Int(hud.energyBounds.height/25))
        let digitHeight = hud.slots.map { $0.costBounds.height }.reduce(0,+)/Double(hud.slots.count)
        let digits = PixelComponents.find(frame,region: battlefield,step: step) { r,g,b in
            min(r,g,b) > 175 && max(r,g,b)-min(r,g,b) < 70
        }.filter {
            $0.rect.height >= digitHeight*0.35 && $0.rect.height <= digitHeight*1.4 &&
            $0.rect.width > $0.rect.height*0.12 && $0.rect.width < $0.rect.height*1.8
        }
        return digits.compactMap { digit in
            let r = digit.rect
            let ring = r.insetBy(dx: -r.height*1.4,dy: -r.height*0.3).intersection(battlefield)
            var blue = 0, gold = 0, samples = 0
            for y in stride(from: Int(ring.minY),to: Int(ring.maxY),by: step) {
                for x in stride(from: Int(ring.minX),to: Int(ring.maxX),by: step) {
                    let (r,g,b) = frame.rgb(x,y)
                    if b > 140 && g > 55 && g < 210 && r < 120 && b > g*1.15 { blue += 1 }
                    if r > 130 && g > 85 && r > b*1.5 && g > b*1.1 { gold += 1 }
                    samples += 1
                }
            }
            guard Double(blue)/Double(max(1,samples)) >= 0.04,
                  Double(gold)/Double(max(1,samples)) >= 0.08 else { return nil }
            return ring
        }
    }

}

/// Short-lived tracking bridges animation/occlusion, but never survives a layout change.
public struct PlacementTracker: Sendable {
    private var target: CGPoint?
    private var imageSize: CGSize = .zero
    private var handCenters: [CGPoint] = []
    private var lastSeen: TimeInterval = -.infinity
    public init() {}
    public mutating func update(_ observed: [CGPoint], frame: Frame, now: TimeInterval) -> CGPoint? {
        let centers = frame.combatHUD?.slots.map(\.center) ?? []
        if imageSize != frame.originalSize || centers.count != handCenters.count ||
            zip(centers,handCenters).contains(where: { hypot($0.x-$1.x,$0.y-$1.y) > (frame.combatHUD?.slots.first?.artwork.width ?? 1)*0.2 }) {
            target = nil; lastSeen = -.infinity
        }
        imageSize = frame.originalSize; handCenters = centers
        if let first = observed.first { target = first; lastSeen = now }
        return now-lastSeen <= 3 ? target : nil
    }
}
