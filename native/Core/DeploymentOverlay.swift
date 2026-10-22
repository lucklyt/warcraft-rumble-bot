import Foundation
import CoreGraphics

/// Experimental: only accepts a broad, newly visible blue placement overlay.
/// A missing overlay is unknown, never evidence of unrestricted deployment.
public struct DeploymentOverlay: Sendable {
    public let point: CGPoint
    public let clearance: Double
    public let area: Double

    public static func detect(before: Frame, held: Frame, hud: CombatHUD) -> Self? {
        guard before.width == held.width, before.height == held.height else { return nil }
        let bounds = held.contentBounds
        let region = CGRect(x: bounds.minX,y: bounds.minY+bounds.height*0.18,
                            width: bounds.width,height: hud.top-bounds.minY-bounds.height*0.18)
        guard region.height > 0 else { return nil }
        let step = max(1,Int(hud.energyBounds.height/12))
        let cols = Int(region.width)/step, rows = Int(region.height)/step
        guard cols > 2, rows > 2 else { return nil }
        let infinity = cols+rows
        var distances = [Int](repeating: 0,count: cols*rows)
        var area = 0, changed = 0
        for y in 1..<(rows-1) {
            for x in 1..<(cols-1) {
                let px = Int(region.minX)+x*step, py = Int(region.minY)+y*step
                let (r,g,b) = held.rgb(px,py)
                // The filled region, rather than narrow cyan health bars or outlines.
                if b > 155 && g > 95 && g < 205 && b-g > 40 && g-r > 45 {
                    distances[y*cols+x] = infinity; area += 1
                    let (pr,pg,pb) = before.rgb(px,py)
                    if abs(r-pr)+abs(g-pg)+abs(b-pb) > 55 { changed += 1 }
                }
            }
        }
        guard area > cols*rows/35, changed > area/3 else { return nil }
        // Chebyshev distance to the mask boundary: the selected point must sit
        // well inside actual blue pixels, never at the center of a bounding box.
        for y in 1..<(rows-1) {
            for x in 1..<(cols-1) {
                let i = y*cols+x
                if distances[i] > 0 {
                    distances[i] = min(distances[i],1+min(distances[i-1],distances[i-cols],distances[i-cols-1],distances[i-cols+1]))
                }
            }
        }
        var best = 0
        for y in stride(from: rows-2,through: 1,by: -1) {
            for x in stride(from: cols-2,through: 1,by: -1) {
                let i = y*cols+x
                if distances[i] > 0 {
                    distances[i] = min(distances[i],1+min(distances[i+1],distances[i+cols],distances[i+cols-1],distances[i+cols+1]))
                    if distances[i] > distances[best] { best = i }
                }
            }
        }
        let clearance = Double(distances[best]*step)
        guard clearance > hud.energyBounds.height*0.65 else { return nil }
        return Self(point: CGPoint(x: Int(region.minX)+(best%cols)*step,y: Int(region.minY)+(best/cols)*step),
                    clearance: clearance,area: Double(area*step*step))
    }
}
