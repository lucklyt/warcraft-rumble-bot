import XCTest
import CoreGraphics
@testable import RumbleCore

final class EnemyTargetTests: XCTestCase {
    private let hud = CombatHUD(energyBounds: CGRect(x: 30,y: 850,width: 30,height: 40),slots: [
        HandSlot(costBounds: CGRect(x: 100,y: 810,width: 25,height: 30),artwork: CGRect(x: 80,y: 740,width: 60,height: 70),base: .zero)
    ])
    private func frame(enemy: Bool) throws -> Frame {
        let c = CGContext(data: nil,width: 600,height: 900,bitsPerComponent: 8,bytesPerRow: 2400,
                          space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        c.setFillColor(CGColor(gray: 0.2,alpha: 1)); c.fill(CGRect(x: 0,y: 0,width: 600,height: 900))
        // Top HUD and broad red effect must not become enemy targets.
        c.setFillColor(CGColor(red: 0.9,green: 0.15,blue: 0.1,alpha: 1))
        c.fill(CGRect(x: 430,y: 835,width: 100,height: 12))
        c.fill(CGRect(x: 20,y: 300,width: 130,height: 130))
        if enemy {
            // Two adjacent health bars, plus one isolated enemy.
            for p in [CGPoint(x: 210,y: 430),CGPoint(x: 270,y: 390),CGPoint(x: 440,y: 220)] {
                c.fill(CGRect(x: p.x,y: p.y,width: 65,height: 10))
            }
        }
        return try Frame(image: c.makeImage()!)
    }
    func testChoosesClusterAndOffsetsBelowMarker() throws {
        let result = try XCTUnwrap(EnemyTargetPlanner().target(frame(enemy: true),hud: hud))
        XCTAssertEqual(result.neighbors,2)
        XCTAssertGreaterThan(result.point.y,400)
        XCTAssertLessThan(result.point.x,350)
    }
    func testNoEnemyRejectsHudAndLargeRedEffects() throws {
        XCTAssertNil(try EnemyTargetPlanner().target(frame(enemy: false),hud: hud))
    }
}
