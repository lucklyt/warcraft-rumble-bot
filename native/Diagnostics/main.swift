import Foundation
import AppKit
import CoreGraphics
import ImageIO
import RumbleCore

@main struct Diagnostics {
    static func main() async {
        do {
            _ = NSApplication.shared
            let args = Array(CommandLine.arguments.dropFirst())
            guard let command = args.first else { throw EngineError.message("用法：RumbleDiagnostics audit <static目录> <截图...> | capture <输出目录> [数量] | run <static目录> <数据目录> [秒数]") }
            switch command {
            case "prepare-energy":
                guard args.count == 3 else { throw EngineError.message("prepare-energy static目录 输出model.json") }
                try EnergyRecognizer(assets: URL(fileURLWithPath: args[1])).export(to: URL(fileURLWithPath: args[2]))
            case "sheet":
                guard args.count >= 3 else { throw EngineError.message("sheet 输出.png 输入截图...") }
                let files = Array(args.dropFirst(2)), columns = 8
                let rows = (files.count+columns-1)/columns
                let context = CGContext(data: nil,width: columns*170,height: rows*170,bitsPerComponent: 8,bytesPerRow: columns*170*4,space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
                for (i,path) in files.enumerated() {
                    let frame = try Frame(data: Data(contentsOf: URL(fileURLWithPath: path)))
                    if let image = frame.crop(CGRect(x: 230,y: 1830,width: 85,height: 85)) {
                        context.draw(image,in: CGRect(x: (i%columns)*170,y: (rows-1-i/columns)*170,width: 170,height: 170))
                    }
                }
                let destination = CGImageDestinationCreateWithURL(URL(fileURLWithPath: args[1]) as CFURL,"public.png" as CFString,1,nil)!
                CGImageDestinationAddImage(destination,context.makeImage()!,nil); CGImageDestinationFinalize(destination)
            case "crop":
                guard args.count == 7 else { throw EngineError.message("crop 输入 输出 x y w h") }
                let frame = try Frame(data: Data(contentsOf: URL(fileURLWithPath: args[1])))
                let rect = CGRect(x: Double(args[3])!,y: Double(args[4])!,width: Double(args[5])!,height: Double(args[6])!)
                guard let image = frame.crop(rect), let destination = CGImageDestinationCreateWithURL(URL(fileURLWithPath: args[2]) as CFURL,"public.png" as CFString,1,nil) else { throw EngineError.message("crop failed") }
                CGImageDestinationAddImage(destination,image,nil); CGImageDestinationFinalize(destination)
            case "audit", "audit-tray":
                guard args.count >= 3 else { throw EngineError.message("audit 需要 static 目录和截图路径") }
                let assets = URL(fileURLWithPath: args[1]), text = TextRecognizer()
                let energy = EnergyRecognizer(assets: assets)
                let cards = CardRecognizer(text: text,glyphs: energy)
                let encoder = JSONEncoder(); encoder.outputFormatting = [.sortedKeys]
                for path in args.dropFirst(2) {
                    let frame: Frame
                    if command == "audit-tray" {
                        let source = CGImageSourceCreateWithURL(URL(fileURLWithPath: path) as CFURL,nil)!
                        let image = CGImageSourceCreateImageAtIndex(source,0,nil)!
                        let context = CGContext(data: nil,width: 1080,height: 1920,bitsPerComponent: 8,bytesPerRow: 4320,space: CGColorSpaceCreateDeviceRGB(),bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
                        context.draw(image,in: CGRect(x: 0,y: 0,width: 1080,height: 380))
                        frame = try Frame(image: context.makeImage()!)
                    } else { frame = try Frame(data: Data(contentsOf: URL(fileURLWithPath: path))) }
                    let start = ProcessInfo.processInfo.systemUptime
                    _ = energy.read(frame)
                    let glyphMicroseconds = Int((ProcessInfo.processInfo.systemUptime-start)*1_000_000)
                    let e = energy.read(frame,evaluateOCR: true)
                    let hand = try cards.read(frame,energy: e.value,evaluateOCR: true)
                    struct Record: Encodable {
                        let file: String; let energy: EnergyReading; let cards: [CardReading]; let milliseconds: Int; let glyphMicroseconds: Int
                    }
                    let record = Record(file: path,energy: e,cards: hand,milliseconds: Int((ProcessInfo.processInfo.systemUptime-start)*1000),glyphMicroseconds: glyphMicroseconds)
                    print(String(decoding: try encoder.encode(record),as: UTF8.self))
                }
            case "text":
                guard args.count == 2 else { throw EngineError.message("text 需要截图路径") }
                let frame = try Frame(data: Data(contentsOf: URL(fileURLWithPath: args[1])))
                for t in try TextRecognizer().recognize(frame).tokens {
                    print("\(t.confidence) \(Int(t.rect.minX)),\(Int(t.rect.minY)),\(Int(t.rect.width)),\(Int(t.rect.height)) \(t.text)")
                }
            case "inspect":
                guard args.count >= 3 else { throw EngineError.message("inspect static目录 截图...") }
                let library = TemplateLibrary(root: URL(fileURLWithPath: args[1]))
                for path in args.dropFirst(2) {
                    let f = try Frame(data: Data(contentsOf: URL(fileURLWithPath: path)))
                    let t = try TextRecognizer().recognize(f)
                    let icon = library.match("img/pvp_emotion.png",frame: f,region: CGRect(x: 0,y: 1750,width: 220,height: 170),threshold: 0.5)
                    print("\(path) eventList=\(AutomationEngine.eventList(t)) normalDetail=\(AutomationEngine.normalDetail(t)) battleIcon=\(icon?.score ?? 0)")
                }
            case "device-probe":
                guard args.count == 3 else { throw EngineError.message("device-probe 数据目录 截图输出目录") }
                let config = try ConfigurationStore(directory: URL(fileURLWithPath: args[1])).load()
                let folder = URL(fileURLWithPath: args[2])
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                let device = GameDeviceFactory.make(config: config)
                let front = NSWorkspace.shared.frontmostApplication?.bundleIdentifier ?? "?"
                let pointer = CGEvent(source: nil)?.location ?? .zero
                print("BEFORE front=\(front) pointer=\(pointer)"); fflush(stdout)
                defer {
                    print("AFTER front=\(NSWorkspace.shared.frontmostApplication?.bundleIdentifier ?? "?") pointer=\(CGEvent(source: nil)?.location ?? .zero)")
                }
                do { try await device.connect() }
                catch {
                    if let frame = try? await device.capture() { try? frame.save(to: folder.appendingPathComponent("failed-probe.png")) }
                    throw error
                }
                try await device.capture().save(to: folder.appendingPathComponent("connected.png"))
                print("CONNECTED \(config.controlMethod)")
            case "capture":
                guard args.count >= 2 else { throw EngineError.message("capture 需要输出目录") }
                let folder = URL(fileURLWithPath: args[1])
                try FileManager.default.createDirectory(at: folder,withIntermediateDirectories: true)
                let device = ADBClient(config: EngineConfig()); try await device.connect()
                for index in 0..<(args.count > 2 ? Int(args[2]) ?? 1 : 1) {
                    let frame = try await device.capture()
                    let path = folder.appendingPathComponent(String(format: "capture-%03d.png",index))
                    try frame.save(to: path); print(path.path)
                    try await Task.sleep(for: .seconds(1))
                }
            case "run":
                guard args.count >= 3 else { throw EngineError.message("run 需要资源和数据目录") }
                let directory = URL(fileURLWithPath: args[2])
                let config = try ConfigurationStore(directory: directory).load()
                let cancellation = DiagnosticCancellation()
                let stopAtLog = args.count > 4 ? args[4] : nil
                let engine = AutomationEngine(config: config,assets: URL(fileURLWithPath: args[1]),directory: directory) { event in
                    switch event {
                    case let .log(level,message):
                        print("[\(level)] \(message)")
                        if let stopAtLog, message.contains(stopAtLog) { cancellation.cancel() }
                    case let .status(s): print("STATUS \(s)")
                    case let .perception(s): print("PERCEPTION \(s)")
                    case let .statistics(s): print("STATS \(s.elapsed)s \(s.total)场 \(s.deployments)次部署指令")
                    }
                    fflush(stdout)
                }
                let task = Task { try await engine.run() }
                cancellation.attach(task)
                if args.count > 3, let seconds = Double(args[3]) {
                    Task { try? await Task.sleep(for: .seconds(seconds)); task.cancel() }
                }
                do { try await task.value } catch is CancellationError { print("STOPPED") }
            default: throw EngineError.message("未知命令 \(command)")
            }
        } catch {
            FileHandle.standardError.write(Data("\(error.localizedDescription)\n".utf8)); exit(1)
        }
    }
}

// Diagnostic runs can stop at a navigation landmark before its following input.
private final class DiagnosticCancellation: @unchecked Sendable {
    private let lock = NSLock()
    private var task: Task<Void,Error>?
    private var cancelled = false
    func attach(_ task: Task<Void,Error>) {
        lock.lock(); self.task = task; let shouldCancel = cancelled; lock.unlock()
        if shouldCancel { task.cancel() }
    }
    func cancel() {
        lock.lock(); cancelled = true; let running = task; lock.unlock()
        running?.cancel()
    }
}
