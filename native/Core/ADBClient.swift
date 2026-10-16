import Foundation
import Darwin

public final class CommandRunner: @unchecked Sendable {
    private let lock = NSLock()
    private var current: Process?
    public init() {}
    public func cancel() {
        lock.lock(); let child = current; lock.unlock()
        if let child = child, child.isRunning {
            child.terminate()
            DispatchQueue.global().asyncAfter(deadline: .now() + 0.5) {
                if child.isRunning { kill(child.processIdentifier, SIGKILL) }
            }
        }
    }
    public func run(executable: String, arguments: [String], timeout: TimeInterval = 8) async throws -> Data {
        try Task.checkCancellation()
        return try await withTaskCancellationHandler(operation: {
            try await withCheckedThrowingContinuation { continuation in
                DispatchQueue.global(qos: .userInitiated).async {
                    let process = Process(), output = Pipe(), errors = Pipe()
                    process.executableURL = URL(fileURLWithPath: executable)
                    process.arguments = arguments
                    process.standardOutput = output; process.standardError = errors
                    let done = DispatchSemaphore(value: 0)
                    process.terminationHandler = { _ in done.signal() }
                    do {
                        self.lock.lock(); self.current = process; self.lock.unlock()
                        try process.run()
                        let errorData = LockedData()
                        let drain = DispatchGroup(); drain.enter()
                        DispatchQueue.global().async {
                            errorData.set(errors.fileHandleForReading.readDataToEndOfFile()); drain.leave()
                        }
                        let timer = DispatchWorkItem {
                            if process.isRunning {
                                process.terminate()
                                DispatchQueue.global().asyncAfter(deadline: .now() + 0.5) {
                                    if process.isRunning { kill(process.processIdentifier, SIGKILL) }
                                }
                            }
                        }
                        DispatchQueue.global().asyncAfter(deadline: .now() + timeout, execute: timer)
                        let data = output.fileHandleForReading.readDataToEndOfFile()
                        done.wait(); drain.wait(); timer.cancel()
                        self.lock.lock(); self.current = nil; self.lock.unlock()
                        guard process.terminationStatus == 0 else {
                            let description = String(decoding: errorData.get(), as: UTF8.self)
                            throw EngineError.message("ADB 操作失败（\(process.terminationStatus)）：\(description)")
                        }
                        continuation.resume(returning: data)
                    } catch {
                        self.lock.lock(); self.current = nil; self.lock.unlock()
                        continuation.resume(throwing: error)
                    }
                }
            }
        }, onCancel: { self.cancel() })
    }
}

private final class LockedData: @unchecked Sendable {
    private let lock = NSLock()
    private var data = Data()
    func set(_ value: Data) { lock.lock(); data = value; lock.unlock() }
    func get() -> Data { lock.lock(); defer { lock.unlock() }; return data }
}

public protocol GameDevice: Sendable {
    func connect() async throws
    func capture() async throws -> Frame
    func tap(_ point: CGPoint) async throws
    func swipe(from: CGPoint, to: CGPoint, duration: Int) async throws
    func back() async throws
    func openGame() async throws
    func restartGame() async throws
}

public actor ADBClient: GameDevice {
    public let runner = CommandRunner()
    private let path: String
    private var serial: String
    private let port: Int
    private var dimensions = CGSize(width: 1080, height: 1920)
    public init(config: EngineConfig) { path = config.adbPath; serial = config.serial; port = config.port }
    public func connect() async throws {
        guard FileManager.default.isExecutableFile(atPath: path) else {
            throw EngineError.message("找不到 ADB，请在设置中选择 Android platform-tools 的 adb 或 BlueStacks 的 hd-adb。")
        }
        let data = try await runner.run(executable: path, arguments: ["devices"])
        let devices = String(decoding: data, as: UTF8.self).components(separatedBy: .newlines)
            .filter { $0.hasSuffix("\tdevice") }.compactMap { $0.split(separator: "\t").first.map(String.init) }
        if !serial.isEmpty {
            if !devices.contains(serial), serial.contains(":") { _ = try await runner.run(executable: path, arguments: ["connect", serial]) }
        } else if devices.count == 1 {
            serial = devices[0]
        } else if devices.count > 1 {
            throw EngineError.message("发现多个 Android 设备，请在设置中填写设备序列号，避免控制错误设备。")
        } else {
            serial = "127.0.0.1:\(port)"
            _ = try await runner.run(executable: path, arguments: ["connect", serial])
        }
        _ = try await command(["get-state"])
    }
    public func command(_ args: [String]) async throws -> Data {
        try await runner.run(executable: path, arguments: ["-s", serial] + args)
    }
    public func capture() async throws -> Frame {
        let data = try await command(["exec-out", "screencap", "-p"])
        let frame = try Frame(data: data)
        dimensions = frame.originalSize
        return frame
    }
    private func point(_ point: CGPoint) -> [String] {
        [String(Int(point.x * dimensions.width / 1080)), String(Int(point.y * dimensions.height / 1920))]
    }
    public func tap(_ p: CGPoint) async throws {
        _ = try await command(["shell", "input", "tap"] + point(p))
    }
    public func swipe(from: CGPoint, to: CGPoint, duration: Int = 180) async throws {
        _ = try await command(["shell", "input", "swipe"] + point(from) + point(to) + [String(duration)])
    }
    public func back() async throws { _ = try await command(["shell", "input", "keyevent", "4"]) }
    public func openGame() async throws {
        if let data = try? await command(["shell", "dumpsys", "window"]) {
            let focus = String(decoding: data,as: UTF8.self).components(separatedBy: .newlines)
                .filter { $0.contains("mCurrentFocus") || $0.contains("mFocusedApp") }
            if focus.contains(where: { $0.contains("com.blizzard.arc") }) { return }
        }
        try await launchGame()
    }
    private func launchGame() async throws {
        _ = try await command(["shell", "am", "start", "-n", "com.blizzard.arc/com.blizzard.gryphon.unity.player.GryphonUnityPlayerActivity"])
    }
    public func restartGame() async throws {
        _ = try await command(["shell", "am", "force-stop", "com.blizzard.arc"])
        try await launchGame()
    }
}
