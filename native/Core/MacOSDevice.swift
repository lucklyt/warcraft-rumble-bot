import AppKit
import ApplicationServices
import ScreenCaptureKit

/// Insets are screen points, never Retina pixels. One geometry drives capture and input.
public struct GameViewport: Equatable, Sendable {
    public let window: CGRect
    public let content: CGRect
    public init(window: CGRect, top: Double, right: Double, bottom: Double, left: Double) throws {
        let values = [top, right, bottom, left]
        guard values.allSatisfy({ $0.isFinite && $0 >= 0 }), window.width.isFinite, window.height.isFinite,
              window.width > left + right, window.height > top + bottom else {
            throw EngineError.message("窗口裁剪范围无效")
        }
        self.window = window
        content = CGRect(x: left, y: top, width: window.width-left-right, height: window.height-top-bottom)
    }
    public func screenPoint(_ point: CGPoint, imageSize: CGSize) throws -> CGPoint {
        guard point.x.isFinite, point.y.isFinite, imageSize.width > 0, imageSize.height > 0,
              point.x >= 0, point.y >= 0, point.x < imageSize.width, point.y < imageSize.height else {
            throw EngineError.message("操作坐标超出最近截图")
        }
        return CGPoint(x: window.minX+content.minX+point.x/imageSize.width*content.width,
                       y: window.minY+content.minY+point.y/imageSize.height*content.height)
    }
    public func imageCrop(width: Int, height: Int) -> CGRect {
        let sx = Double(width)/window.width, sy = Double(height)/window.height
        return CGRect(x: content.minX*sx, y: content.minY*sy, width: content.width*sx, height: content.height*sy).integral
    }
}

public enum MacOSControlPermissions {
    public static var accessibility: Bool { AXIsProcessTrusted() }
    public static var screenCapture: Bool { CGPreflightScreenCaptureAccess() }
    public static func requestAccessibility() {
        _ = AXIsProcessTrustedWithOptions([kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: true] as CFDictionary)
    }
    public static func requestScreenCapture() { _ = CGRequestScreenCaptureAccess() }
}

public enum GameDeviceFactory {
    public static func make(config: EngineConfig) -> any GameDevice {
        config.controlMethod == "macos" ? MacOSDevice(config: config) : ADBClient(config: config)
    }
}

/// No global event posting, cursor warping, app activation, or ADB fallback.
public actor MacOSDevice: GameDevice {
    private let config: EngineConfig
    private var windowID: CGWindowID?
    private var capturedViewport: GameViewport?
    private var capturedSize = CGSize.zero
    public init(config: EngineConfig) { self.config = config }

    public func connect() async throws {
        guard MacOSControlPermissions.accessibility else {
            throw EngineError.message("macOS 后台控制需要辅助功能权限，请在设置中授权小助手后重试")
        }
        guard MacOSControlPermissions.screenCapture else {
            throw EngineError.message("macOS 后台控制需要屏幕录制权限，请在设置中授权小助手并重新打开应用")
        }
        _ = try await target()
        try await verifyBackgroundInput()
    }
    /// A reversible menu-only probe; never queues a battle or confirms deployment.
    private func verifyBackgroundInput() async throws {
        let frame = try await capture(), text = try TextRecognizer().recognize(frame)
        let page = NavigationPage.recognize(text)
        let point: CGPoint, expected: NavigationPage
        if page == .map, let arena = text.find("竞技", zone: .footer) {
            point = arena.center; expected = .arena
        } else if page == .arena, let back = text.find("返回", zone: .footer) {
            point = back.center; expected = .map
        } else {
            throw EngineError.message("原生后台输入测试需要游戏地图或竞技菜单，请先手动返回地图再启动")
        }
        try await tap(point)
        for _ in 0..<4 {
            try await Task.sleep(for: .milliseconds(400))
            let next = try await capture()
            if NavigationPage.recognize(try TextRecognizer().recognize(next)) == expected { return }
        }
        throw EngineError.message("当前模拟器未响应 macOS 后台输入，兼容性测试未通过。请选择 ADB；程序没有移动鼠标或切换前台窗口")
    }
    private func target() async throws -> (SCWindow, GameViewport) {
        try Task.checkCancellation()
        let content = try await SCShareableContent.excludingDesktopWindows(true, onScreenWindowsOnly: false)
        let windows = content.windows.filter {
            $0.owningApplication?.bundleIdentifier == config.nativeBundleID && $0.windowLayer == 0 &&
            $0.frame.width > 200 && $0.frame.height > 400 &&
            (config.nativeWindowTitle.isEmpty || $0.title?.contains(config.nativeWindowTitle) == true)
        }
        let window: SCWindow
        if let windowID {
            guard let existing = windows.first(where: { $0.windowID == windowID }) else {
                throw EngineError.message("目标模拟器窗口已关闭；请停止后重新连接")
            }
            window = existing
        } else {
            guard windows.count == 1, let only = windows.first else {
                throw EngineError.message(windows.isEmpty ? "未找到模拟器窗口，请先打开模拟器和游戏" : "找到多个模拟器窗口，请在设置中填写唯一窗口标题")
            }
            window = only; windowID = only.windowID
        }
        // ScreenCaptureKit may return stale images for minimized windows. Never send input then.
        guard window.isOnScreen else { throw EngineError.message("模拟器窗口已最小化或不在当前桌面，请恢复窗口；可以被其他窗口遮挡") }
        let ax = AXUIElementCreateApplication(window.owningApplication!.processID)
        var axWindows: CFTypeRef?
        guard AXUIElementCopyAttributeValue(ax, kAXWindowsAttribute as CFString, &axWindows) == .success,
              let list = axWindows as? [AXUIElement], !list.isEmpty else {
            throw EngineError.message("无法通过辅助功能访问模拟器窗口，请检查权限")
        }
        let viewport = try GameViewport(window: window.frame, top: config.nativeTop, right: config.nativeRight,
                                        bottom: config.nativeBottom, left: config.nativeLeft)
        return (window, viewport)
    }
    public func capture() async throws -> Frame {
        let (window, viewport) = try await target()
        let filter = SCContentFilter(desktopIndependentWindow: window)
        let settings = SCStreamConfiguration()
        settings.width = Int(window.frame.width*Double(filter.pointPixelScale))
        settings.height = Int(window.frame.height*Double(filter.pointPixelScale))
        settings.showsCursor = false; settings.ignoreShadowsSingleWindow = true
        let image = try await SCScreenshotManager.captureImage(contentFilter: filter, configuration: settings)
        try Task.checkCancellation()
        guard let cropped = image.cropping(to: viewport.imageCrop(width: image.width, height: image.height)) else {
            throw EngineError.message("无法裁剪游戏窗口截图")
        }
        capturedViewport = viewport
        capturedSize = CGSize(width: cropped.width,height: cropped.height)
        return try Frame(image: cropped)
    }
    private func inputTarget() async throws -> (pid_t, CGWindowID, GameViewport) {
        let (window, viewport) = try await target()
        guard capturedViewport == viewport else {
            throw EngineError.message("模拟器窗口位置或大小已变化，请重新启动任务以刷新坐标")
        }
        return (window.owningApplication!.processID, window.windowID, viewport)
    }
    private func mouse(_ type: CGEventType, at point: CGPoint, pid: pid_t, window: CGWindowID) throws {
        let eventType: NSEvent.EventType
        switch type {
        case .leftMouseDown: eventType = .leftMouseDown
        case .leftMouseUp: eventType = .leftMouseUp
        default: eventType = .leftMouseDragged
        }
        guard let event = NSEvent.mouseEvent(with: eventType, location: .zero, modifierFlags: [],
            timestamp: ProcessInfo.processInfo.systemUptime, windowNumber: Int(window), context: nil,
            eventNumber: 0, clickCount: 1, pressure: type == .leftMouseUp ? 0 : 1)?.cgEvent else {
            throw EngineError.message("无法创建后台鼠标事件")
        }
        event.location = point
        event.setIntegerValueField(.mouseEventWindowUnderMousePointer, value: Int64(window))
        event.setIntegerValueField(.mouseEventWindowUnderMousePointerThatCanHandleThisEvent, value: Int64(window))
        event.setIntegerValueField(.mouseEventClickState, value: 1)
        event.postToPid(pid)
    }
    public func tap(_ point: CGPoint) async throws {
        let (pid, id, viewport) = try await inputTarget(), p = try viewport.screenPoint(point,imageSize: capturedSize)
        try mouse(.leftMouseDown, at: p, pid: pid, window: id)
        defer { try? mouse(.leftMouseUp, at: p, pid: pid, window: id) }
        try await Task.sleep(for: .milliseconds(40))
    }
    public func swipe(from: CGPoint, to: CGPoint, duration: Int) async throws {
        let (pid, id, viewport) = try await inputTarget()
        let start = try viewport.screenPoint(from,imageSize: capturedSize), end = try viewport.screenPoint(to,imageSize: capturedSize)
        var last = start
        try mouse(.leftMouseDown, at: start, pid: pid, window: id)
        // Always release even when cancellation interrupts a drag.
        defer { try? mouse(.leftMouseUp, at: last, pid: pid, window: id) }
        let milliseconds = max(50, min(3000, duration)), steps = max(2, milliseconds/16)
        for i in 1...steps {
            try await Task.sleep(for: .milliseconds(milliseconds/steps))
            let t = Double(i)/Double(steps)
            last = CGPoint(x: start.x+(end.x-start.x)*t, y: start.y+(end.y-start.y)*t)
            try mouse(.leftMouseDragged, at: last, pid: pid, window: id)
        }
    }
    public func back() async throws {
        let (pid, _, _) = try await inputTarget()
        guard let down = CGEvent(keyboardEventSource: nil, virtualKey: 53, keyDown: true),
              let up = CGEvent(keyboardEventSource: nil, virtualKey: 53, keyDown: false) else {
            throw EngineError.message("无法创建后台返回按键")
        }
        down.postToPid(pid); up.postToPid(pid)
    }
    public func openGame() async throws {
        let frame = try await capture()
        let text = try TextRecognizer().recognize(frame)
        if text.has("My games") || text.has("Recommended for you") || text.has("System apps") {
            throw EngineError.message("请先在模拟器中打开魔兽大作战，再启动 macOS 后台控制")
        }
    }
    public func restartGame() async throws {
        throw EngineError.message("macOS 后台方式无法强制重启 Android 游戏，请手动重新打开游戏后启动；需要自动重启时可选择 ADB")
    }
}
