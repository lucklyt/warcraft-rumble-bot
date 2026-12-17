import Foundation
import CoreGraphics
import Darwin
import RumbleCore

// stdout is exclusively JSON Lines; build output and fatal diagnostics use stderr.
func emit(_ type: String, _ fields: [String: Any] = [:]) {
    var value = fields; value["type"] = type; value["schemaVersion"] = 1
    if let data = try? JSONSerialization.data(withJSONObject: value, options: [.sortedKeys]) {
        FileHandle.standardOutput.write(data); FileHandle.standardOutput.write(Data([10]))
    }
}

@main struct CLI {
    static func main() async {
        do { try await execute() }
        catch is CancellationError { emit("stopped", ["reason":"cancelled_or_timeout"]); exit(130) }
        catch { emit("error", ["message":error.localizedDescription]); exit(1) }
    }
    static func execute() async throws {
        var args = Array(CommandLine.arguments.dropFirst())
        let command = args.isEmpty ? "help" : args.removeFirst()
        if ["help", "--help", "-h"].contains(command) {
            print("""
            rumble — macOS 14+ agent runtime, JSON Lines schemaVersion=1
            doctor | observe --output /absolute/screen.png [--image existing.png]
            tap --x N --y N | swipe --x N --y N --to-x N --to-y N [--duration 300]
            back | open
            run --mode pve|arclight|pvp|halloween|winter|arthas
                [--battles 1 | --wins N] [--timeout 900]
            Common: --adb PATH --serial SERIAL --port 5555 --assets PATH --data-dir PATH
            No GUI needed. Defaults do not load or modify GUI configuration.
            run defaults to one settlement and a 900s deadline; stops BEFORE Continue.
            SIGINT/SIGTERM cancel the foreground run. Keep its process/session handle.
            observe coordinates are original screenshot pixels, origin top-left.
            """); return
        }
        let allowed = Set(["adb","serial","port","assets","data-dir","output","image","x","y","to-x","to-y","duration","mode","battles","wins","timeout"])
        var options: [String:String] = [:]
        while !args.isEmpty {
            let key = args.removeFirst()
            guard key.hasPrefix("--"), allowed.contains(String(key.dropFirst(2))), !args.isEmpty else { throw EngineError.message("无效参数：\(key)；参见 help") }
            let name = String(key.dropFirst(2))
            guard options[name] == nil else { throw EngineError.message("重复参数：\(key)") }
            options[name] = args.removeFirst()
        }
        let common: Set<String> = ["adb","serial","port","assets","data-dir"]
        let perCommand: [String:Set<String>] = [
            "doctor":[], "observe":["output","image"], "tap":["x","y"],
            "swipe":["x","y","to-x","to-y","duration"], "back":[], "open":[],
            "run":["mode","battles","wins","timeout"]
        ]
        guard let supported = perCommand[command] else { throw EngineError.message("未知命令：\(command)") }
        for key in options.keys where !common.union(supported).contains(key) {
            throw EngineError.message("\(command) 不支持 --\(key)")
        }
        func number(_ name: String, default fallback: Double? = nil) throws -> Double {
            guard let value = options[name].flatMap(Double.init) ?? fallback, value.isFinite else { throw EngineError.message("需要有效数字 --\(name)") }; return value
        }
        func positiveInt(_ name: String) throws -> Int? {
            guard let raw = options[name] else { return nil }
            guard let n = Int(raw), n > 0 else { throw EngineError.message("--\(name) 必须为正整数") }; return n
        }
        var config = EngineConfig()
        if let path = options["adb"] { config.adbPath = path }
        config.serial = options["serial"] ?? ""
        if let raw = options["port"] { guard let port = Int(raw) else { throw EngineError.message("无效端口") }; config.port = port }
        config.mode = options["mode"] ?? "pve"; config.scheduled = false
        try config.validate()
        let root = URL(fileURLWithPath: FileManager.default.currentDirectoryPath)
        let assets = URL(fileURLWithPath: options["assets"] ?? root.appendingPathComponent("static").path)
        let directory = URL(fileURLWithPath: options["data-dir"] ?? FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Library/Application Support/WarcraftRumbleBot").path)
        if command == "doctor" {
            let available = FileManager.default.isExecutableFile(atPath: config.adbPath)
            emit("doctor", ["adb":config.adbPath,"adbExecutable":available,"assets":assets.path,"assetsExist":FileManager.default.fileExists(atPath: assets.path),"dataDirectory":directory.path,"platform":"macOS", "guiRequired":false])
            if available { let result = try await CommandRunner().run(executable:config.adbPath,arguments:["devices"]); emit("devices",["listing":String(decoding:result,as:UTF8.self)]) }
            return
        }
        if command == "observe", let image = options["image"] {
            try observe(Frame(data: Data(contentsOf: URL(fileURLWithPath: image))), output: options["output"]); return
        }
        guard ["observe","tap","swipe","back","open","run"].contains(command) else { throw EngineError.message("未知命令：\(command)") }
        if command == "run" {
            guard FileManager.default.fileExists(atPath: assets.appendingPathComponent("img").path) else { throw EngineError.message("找不到 static/img；从仓库运行或指定 --assets") }
            let battles = try positiveInt("battles"), wins = try positiveInt("wins")
            let timeout = try number("timeout",default:900)
            guard timeout > 0, timeout <= 86400 else { throw EngineError.message("timeout 范围为 0 到 86400 秒（不含 0）") }
            let engine = AutomationEngine(config:config,assets:assets,directory:directory,limits:RunLimits(battles:battles ?? (wins == nil ? 1 : nil),wins:wins)) { event in
                switch event {
                case let .log(level,message): emit("log",["level":level,"message":message])
                case let .status(message): emit("status",["message":message])
                case let .perception(message): emit("perception",["message":message])
                case let .statistics(stats):
                    if let data = try? JSONEncoder().encode(stats), let object = try? JSONSerialization.jsonObject(with:data) { emit("statistics",["statistics":object]) }
                }
            }
            let task = Task {
                do { try await engine.run() }
                catch { try Task.checkCancellation(); throw error }
            }
            signal(SIGINT,SIG_IGN); signal(SIGTERM,SIG_IGN)
            let sources = [SIGINT,SIGTERM].map { sig -> DispatchSourceSignal in
                let source = DispatchSource.makeSignalSource(signal:sig,queue:.global())
                source.setEventHandler { engine.cancelRecognition(); task.cancel() }; source.resume(); return source
            }
            let deadline = Task { try await Task.sleep(for:.seconds(timeout)); engine.cancelRecognition(); task.cancel() }
            defer { deadline.cancel(); sources.forEach { $0.cancel() } }
            emit("started",["pid":ProcessInfo.processInfo.processIdentifier,"mode":config.mode,"timeout":timeout])
            try await task.value; emit("stopped",["reason":"objective_reached"]); return
        }
        // Share the engine's lock: never send manual input while GUI/CLI combat owns it.
        try FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true)
        let fd = Darwin.open(directory.appendingPathComponent("native-engine.lock").path,O_CREAT|O_RDWR,S_IRUSR|S_IWUSR)
        guard fd >= 0 else { throw EngineError.message("无法打开控制锁") }
        defer { close(fd) }
        guard flock(fd,LOCK_EX|LOCK_NB) == 0 else { throw EngineError.message("引擎运行中；先停止再手动操作") }
        defer { flock(fd,LOCK_UN) }
        let device = ADBClient(config:config); try await device.connect()
        switch command {
        case "observe": try observe(await device.capture(),output:options["output"])
        case "open": try await device.openGame(); emit("input",["action":"open"])
        case "back": try await device.back(); emit("input",["action":"back"])
        default:
            let frame = try await device.capture()
            let point = CGPoint(x:try number("x"),y:try number("y"))
            guard frame.bounds.contains(point) else { throw EngineError.message("坐标超出截图范围") }
            if command == "tap" { try await device.tap(point) }
            else {
                let end = CGPoint(x:try number("to-x"),y:try number("to-y"))
                let duration = try number("duration",default:300)
                guard frame.bounds.contains(end), duration >= 1, duration <= 10000 else { throw EngineError.message("无效拖动坐标或时长") }
                try await device.swipe(from:point,to:end,duration:Int(duration))
            }
            emit("input",["action":command])
        }
    }
    static func observe(_ frame: Frame, output: String?) throws {
        guard let output else { throw EngineError.message("observe 需要 --output 截图路径") }
        let url = URL(fileURLWithPath:output)
        try FileManager.default.createDirectory(at:url.deletingLastPathComponent(),withIntermediateDirectories:true)
        try frame.save(to:url)
        let tokens = try TextRecognizer().recognize(frame).tokens.map { token -> [String:Any] in
            ["text":token.text,"confidence":token.confidence,"x":token.rect.minX,"y":token.rect.minY,"width":token.rect.width,"height":token.rect.height,"centerX":token.center.x,"centerY":token.center.y]
        }
        emit("observation",["screenshot":url.path,"width":frame.width,"height":frame.height,"coordinateSpace":"original_pixels_top_left","tokens":tokens])
    }
}
