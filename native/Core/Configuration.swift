import Foundation

public struct EngineConfig: Codable, Equatable, Sendable {
    public var controlMethod = "adb"
    public var nativeBundleID = "com.now.gg.BlueStacks"
    public var nativeWindowTitle = ""
    public var nativeTop = 32.0, nativeRight = 32.0, nativeBottom = 0.0, nativeLeft = 0.0
    public var mode = "halloween"
    public var port = 5555
    public var level = "INFO"
    public var scheduled = false
    public var start = "02:00"
    public var end = "22:00"
    public var adbPath = "/Applications/BlueStacks.app/Contents/MacOS/hd-adb"
    public var serial = ""
    public init() {}
    enum CodingKeys: String, CodingKey { case controlMethod, nativeBundleID, nativeWindowTitle, nativeTop, nativeRight, nativeBottom, nativeLeft, mode, port, level, scheduled, start, end, adbPath, serial }
    public init(from decoder: Decoder) throws {
        self.init()
        let c = try decoder.container(keyedBy: CodingKeys.self)
        controlMethod = try c.decodeIfPresent(String.self, forKey: .controlMethod) ?? controlMethod
        nativeBundleID = try c.decodeIfPresent(String.self, forKey: .nativeBundleID) ?? nativeBundleID
        nativeWindowTitle = try c.decodeIfPresent(String.self, forKey: .nativeWindowTitle) ?? nativeWindowTitle
        nativeTop = try c.decodeIfPresent(Double.self, forKey: .nativeTop) ?? nativeTop
        nativeRight = try c.decodeIfPresent(Double.self, forKey: .nativeRight) ?? nativeRight
        nativeBottom = try c.decodeIfPresent(Double.self, forKey: .nativeBottom) ?? nativeBottom
        nativeLeft = try c.decodeIfPresent(Double.self, forKey: .nativeLeft) ?? nativeLeft
        mode = try c.decodeIfPresent(String.self, forKey: .mode) ?? mode
        port = try c.decodeIfPresent(Int.self, forKey: .port) ?? port
        level = try c.decodeIfPresent(String.self, forKey: .level) ?? level
        scheduled = try c.decodeIfPresent(Bool.self, forKey: .scheduled) ?? scheduled
        start = try c.decodeIfPresent(String.self, forKey: .start) ?? start
        end = try c.decodeIfPresent(String.self, forKey: .end) ?? end
        adbPath = try c.decodeIfPresent(String.self, forKey: .adbPath) ?? adbPath
        serial = try c.decodeIfPresent(String.self, forKey: .serial) ?? serial
    }
    public func validate() throws {
        guard ["", "pve", "arclight", "pvp", "halloween", "winter", "arthas"].contains(mode) else { throw EngineError.message("无效游戏模式") }
        guard ["adb", "macos"].contains(controlMethod) else { throw EngineError.message("无效控制方式") }
        if controlMethod == "macos" {
            guard !nativeBundleID.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                  [nativeTop, nativeRight, nativeBottom, nativeLeft].allSatisfy({ $0.isFinite && (0...500).contains($0) }) else {
                throw EngineError.message("目标应用或窗口裁剪配置无效")
            }
        }
        guard controlMethod != "adb" || (1...65535).contains(port) else { throw EngineError.message("ADB 端口必须在 1–65535 之间") }
        guard ["INFO", "DEBUG"].contains(level) else { throw EngineError.message("无效日志级别") }
        guard Self.minutes(start) != nil, Self.minutes(end) != nil else { throw EngineError.message("定时时间必须使用 HH:mm 格式") }
    }
    public static func minutes(_ text: String) -> Int? {
        let parts = text.split(separator: ":", omittingEmptySubsequences: false)
        guard text.count == 5, parts.count == 2, let h = Int(parts[0]), let m = Int(parts[1]),
              (0...23).contains(h), (0...59).contains(m) else { return nil }
        return h * 60 + m
    }
    public func permitsRun(at date: Date = Date(), calendar: Calendar = .current) -> Bool {
        guard scheduled else { return true }
        guard let s = Self.minutes(start), let e = Self.minutes(end) else { return false }
        let now = calendar.component(.hour, from: date) * 60 + calendar.component(.minute, from: date)
        if s == e { return true }
        return s < e ? now >= s && now < e : now >= s || now < e
    }
}

public enum EngineError: LocalizedError {
    case message(String)
    public var errorDescription: String? { if case let .message(s) = self { return s }; return nil }
}

public struct ConfigurationStore: Sendable {
    public let directory: URL
    public init(directory: URL) { self.directory = directory }
    public func load() throws -> EngineConfig {
        let path = directory.appendingPathComponent("native-config.json")
        if FileManager.default.fileExists(atPath: path.path) {
            let config = try JSONDecoder().decode(EngineConfig.self, from: Data(contentsOf: path))
            try config.validate(); return config
        }
        var config = EngineConfig()
        // One-time import of the small, known legacy config surface. No YAML runtime.
        if let yaml = try? String(contentsOf: directory.appendingPathComponent("conf/app.yaml"), encoding: .utf8) {
            var section = ""
            for line in yaml.components(separatedBy: .newlines) {
                let parts = line.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false)
                guard parts.count == 2 else { continue }
                let key = parts[0].trimmingCharacters(in: .whitespaces)
                let value = parts[1].trimmingCharacters(in: .whitespaces).trimmingCharacters(in: CharacterSet(charactersIn: "\"'"))
                if !line.hasPrefix(" ") { section = key }
                if key == "game_mode" { config.mode = value }
                if section == "adb", key == "port", let port = Int(value) { config.port = port }
                if section == "log", key == "level" { config.level = value }
                if section == "scheduled" {
                    if key == "enabled" { config.scheduled = value == "true" }
                    if key == "start_time" { config.start = value }
                    if key == "end_time" { config.end = value }
                }
            }
        }
        try config.validate(); return config
    }
    public func save(_ config: EngineConfig) throws {
        try config.validate()
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let encoder = JSONEncoder(); encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        try encoder.encode(config).write(to: directory.appendingPathComponent("native-config.json"), options: .atomic)
    }
}

public struct RunStatistics: Codable, Sendable {
    public var total = 0, wins = 0, losses = 0, draws = 0, unknown = 0, experience = 0
    public var arcEnergy = 0
    public var arcRewarded = false
    public var deployments = 0
    public var elapsed = 0
    public init() {}
    public var rewardLabel: String { arcRewarded ? "弧光" : "经验" }
    public var rewardValue: Int { arcRewarded ? arcEnergy : experience }
}

public enum EngineEvent: Sendable {
    case status(String)
    case log(String, String)
    case statistics(RunStatistics)
    case perception(String)
}
