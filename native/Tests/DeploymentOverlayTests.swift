import XCTest
import CoreGraphics
@testable import RumbleCore

final class DeploymentOverlayTests: XCTestCase {
    private func frame(blue: Bool) throws -> Frame {
        let c = CGContext(data: nil,width: 600,height: 900,bitsPerComponent: 8,bytesPerRow: 2400,
                          space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        c.setFillColor(CGColor(gray: 0.2,alpha: 1)); c.fill(CGRect(x: 0,y: 0,width: 600,height: 900))
        if blue {
            c.setFillColor(CGColor(red: 0.15,green: 0.52,blue: 0.82,alpha: 1))
            c.fill(CGRect(x: 160,y: 220,width: 280,height: 220))
        }
        return try Frame(image: c.makeImage()!)
    }
    private var hud: CombatHUD {
        CombatHUD(energyBounds: CGRect(x: 100,y: 830,width: 20,height: 30),slots: [
            HandSlot(costBounds: CGRect(x: 200,y: 800,width: 20,height: 30),
                     artwork: CGRect(x: 170,y: 720,width: 60,height: 70),base: .zero)
        ])
    }
    func testSelectsInteriorOfNewOverlay() throws {
        let result = try XCTUnwrap(DeploymentOverlay.detect(before: frame(blue: false),held: frame(blue: true),hud: hud))
        XCTAssertTrue(CGRect(x: 180,y: 480,width: 240,height: 180).contains(result.point))
        XCTAssertGreaterThan(result.clearance,80)
    }
    func testExistingBlueAndMissingOverlayAreNotDeploymentEvidence() throws {
        let blue = try frame(blue: true), blank = try frame(blue: false)
        XCTAssertNil(DeploymentOverlay.detect(before: blue,held: blue,hud: hud))
        XCTAssertNil(DeploymentOverlay.detect(before: blank,held: blank,hud: hud))
    }
}
