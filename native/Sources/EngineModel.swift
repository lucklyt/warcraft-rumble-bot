import SwiftUI
import AppKit
import RumbleCore

@MainActor final class EngineModel: ObservableObject {
    @Published var config = EngineConfig()
    @Published var running = false
    @Published var stopping = false
    @Published var busy = false
    @Published var status = "就绪"
    @Published var error: String?
    @Published var logs: [LogLine] = []
    @Published var total = 0
    @Published var wins = 0
    @Published var losses = 0
    @Published var experience = 0
    @Published var arcEnergy = 0
    @Published var arcRewarded = false
    @Published var elapsed = 0
    @Published var deployments = 0
    @Published var perception = ""
    @Published var logSearch = ""
    @Published var selection: String? = "run"
    private var task: Task<Void,Never>?
    private var engine: AutomationEngine?
    private var loaded = false
    var dataDirectory: URL {
        FileManager.default.urls(for: .applicationSupportDirectory,in: .userDomainMask)[0].appendingPathComponent("WarcraftRumbleBot")
    }
    private var store: ConfigurationStore { ConfigurationStore(directory: dataDirectory) }
    func load() {
        guard !loaded else { return }; loaded = true; reload()
    }
    func reload() {
        do { config = try store.load() } catch { self.error = error.localizedDescription }
    }
    func save() {
        guard !running else { return }
        do { try store.save(config); status = "配置已保存" }
        catch { self.error = error.localizedDescription }
    }
    func start() {
        guard !running else { return }
        do {
            try store.save(config); error = nil; running = true; stopping = false; status = "启动中"
            total = 0; wins = 0; losses = 0; experience = 0; arcEnergy = 0; arcRewarded = false; elapsed = 0; deployments = 0
            let engine = AutomationEngine(config: config,
                assets: Bundle.main.resourceURL!.appendingPathComponent("static"),directory: dataDirectory) { [weak self] event in
                    Task { @MainActor in self?.receive(event) }
                }
            self.engine = engine
            task = Task { [weak self] in
                do { try await engine.run() }
                catch is CancellationError {}
                catch {
                    if !Task.isCancelled { self?.error = error.localizedDescription; self?.append("ERROR",error.localizedDescription) }
                }
                self?.running = false; self?.stopping = false; self?.status = "已停止"; self?.task = nil; self?.engine = nil
            }
        } catch { self.error = error.localizedDescription }
    }
    func stop() {
        guard running, !stopping else { return }
        stopping = true; status = "停止中"; task?.cancel(); engine?.cancelRecognition()
    }
    func shutdown() { task?.cancel(); engine?.cancelRecognition() }
    private func receive(_ event: EngineEvent) {
        switch event {
        case let .status(message): if !stopping { status = message }
        case let .log(level,message): append(level,message)
        case let .perception(message): perception = message
        case let .statistics(s):
            total = s.total; wins = s.wins; losses = s.losses; experience = s.experience
            arcEnergy = s.arcEnergy; arcRewarded = s.arcRewarded
            elapsed = s.elapsed; deployments = s.deployments
        }
    }
    func append(_ level: String, _ message: String) {
        let formatter = DateFormatter(); formatter.dateFormat = "HH:mm:ss"
        logs.append(LogLine(time: formatter.string(from: Date()),level: level,message: message))
        if logs.count > 2000 { logs.removeFirst(logs.count-2000) }
    }
    func chooseADB() {
        let panel = NSOpenPanel(); panel.title = "选择 adb 或 hd-adb"
        panel.canChooseDirectories = false; panel.showsHiddenFiles = true
        if panel.runModal() == .OK, let url = panel.url { config.adbPath = url.path }
    }
    func revealLogs() {
        let path = dataDirectory.appendingPathComponent("log")
        try? FileManager.default.createDirectory(at: path,withIntermediateDirectories: true)
        NSWorkspace.shared.open(path)
    }
    func copyLogs() {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(logs.map { "\($0.time) [\($0.level)] \($0.message)" }.joined(separator: "\n"),forType: .string)
    }
}
