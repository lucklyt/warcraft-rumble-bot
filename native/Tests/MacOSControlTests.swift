import XCTest
import CoreGraphics
@testable import RumbleCore

final class MacOSControlTests: XCTestCase {
    func testLegacyConfigKeepsADBAndIgnoresNativeGeometry() throws {
        let config = try JSONDecoder().decode(EngineConfig.self, from: Data(#"{"mode":"pvp","port":5555}"#.utf8))
        XCTAssertEqual(config.controlMethod, "adb")
        XCTAssertTrue(GameDeviceFactory.make(config: config) is ADBClient)
        var native = config; native.controlMethod = "macos"; native.port = 0
        try native.validate()
        XCTAssertTrue(GameDeviceFactory.make(config: native) is MacOSDevice)
        let roundtrip = try JSONDecoder().decode(EngineConfig.self, from: JSONEncoder().encode(native))
        XCTAssertEqual(roundtrip, native)
    }
    func testRetinaCropAndInputUseSameGameCanvas() throws {
        let viewport = try GameViewport(window: CGRect(x: 146, y: 50, width: 487, height: 841), top: 32, right: 32, bottom: 0, left: 0)
        XCTAssertEqual(viewport.imageCrop(width: 974, height: 1682), CGRect(x: 0, y: 64, width: 910, height: 1618))
        let center = try viewport.screenPoint(CGPoint(x: 540, y: 960),imageSize: CGSize(width: 1080,height: 1920))
        XCTAssertEqual(center.x, 373.5, accuracy: 0.001)
        XCTAssertEqual(center.y, 486.5, accuracy: 0.001)
        let edge = try viewport.screenPoint(CGPoint(x: 1079, y: 1919),imageSize: CGSize(width: 1080,height: 1920))
        XCTAssertLessThan(edge.x, 601); XCTAssertLessThan(edge.y, 891)
        XCTAssertThrowsError(try viewport.screenPoint(CGPoint(x: -1, y: 200),imageSize: CGSize(width: 1080,height: 1920)))
        XCTAssertThrowsError(try viewport.screenPoint(CGPoint(x: CGFloat.nan, y: 200),imageSize: CGSize(width: 1080,height: 1920)))
    }
    func testGeometryWorksOnExternalDisplayAndRejectsWrongAspect() throws {
        let viewport = try GameViewport(window: CGRect(x: -1500, y: -400, width: 572, height: 992), top: 32, right: 32, bottom: 0, left: 0)
        XCTAssertEqual(try viewport.screenPoint(CGPoint(x: 540, y: 960),imageSize: CGSize(width: 1080,height: 1920)), CGPoint(x: -1230, y: 112))
        XCTAssertEqual(viewport.imageCrop(width: 572, height: 992), CGRect(x: 0, y: 32, width: 540, height: 960))
        XCTAssertNoThrow(try GameViewport(window: CGRect(x: 0, y: 0, width: 1200, height: 800), top: 32, right: 32, bottom: 0, left: 0))
        XCTAssertThrowsError(try GameViewport(window: CGRect(x: 0, y: 0, width: 487, height: 841), top: .infinity, right: 32, bottom: 0, left: 0))
        var config = EngineConfig(); config.controlMethod = "invalid"
        XCTAssertThrowsError(try config.validate())
        config.controlMethod = "macos"; config.nativeTop = -1
        XCTAssertThrowsError(try config.validate())
    }
}
