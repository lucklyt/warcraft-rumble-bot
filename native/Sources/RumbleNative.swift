import SwiftUI
import AppKit
import RumbleCore

struct LogLine: Identifiable {
    let id = UUID()
    let time: String
    let level: String
    let message: String
}

struct ControlView: View {
    @ObservedObject var model: EngineModel
    var body: some View {
        ScrollView {
            VStack(spacing: 22) {
                VStack(alignment: .leading, spacing: 18) {
                    HStack(spacing: 12) {
                        ZStack(alignment: .bottomTrailing) {
                            if let emblem = WarcraftTheme.asset("AppEmblem") {
                                Image(nsImage: emblem).resizable().scaledToFit().frame(width: 64,height: 64)
                            }
                            Circle().fill(model.running ? Color.green : WarcraftTheme.brass)
                                .frame(width: 10,height: 10).overlay(Circle().stroke(.black,lineWidth: 2))
                        }.accessibilityHidden(true)
                        Text(model.status).font(.custom("Songti SC",size: 18).weight(.bold))
                        Spacer()
                        VStack(alignment: .trailing, spacing: 4) {
                            Text("运行时间").font(.custom("Songti SC",size: 13)).foregroundStyle(WarcraftTheme.muted)
                            Text(String(format: "%02d:%02d:%02d", model.elapsed / 3600, model.elapsed / 60 % 60, model.elapsed % 60))
                                .font(.system(.title3, design: .monospaced)).monospacedDigit()
                        }
                    }
                    ForgedDivider()
                    HStack(spacing: 12) {
                        metric("场次", model.total); metric("胜利", model.wins)
                        metric("失败", model.losses)
                        if model.arcRewarded { metric("弧光", model.arcEnergy) }
                        else { metric("经验", model.experience) }
                    }.padding(.vertical, 4)
                    ForgedDivider()
                    LabeledContent("部署次数", value: "\(model.deployments)")
                        .font(.custom("Songti SC",size: 15)).foregroundStyle(WarcraftTheme.muted).monospacedDigit()
                    if !model.perception.isEmpty {
                        Text(model.perception).font(.custom("Songti SC",size: 14)).foregroundStyle(WarcraftTheme.muted)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }.warcraftPanel()
                VStack(alignment: .leading, spacing: 16) {
                    Label("任务配置", systemImage: "shield.lefthalf.filled")
                        .font(.custom("Songti SC",size: 17).weight(.bold)).foregroundStyle(WarcraftTheme.brass)
                    ForgedDivider()
                    HStack {
                        Text("游戏模式")
                        Spacer()
                        ForgedModePicker(selection: $model.config.mode)
                    }
                    HStack {
                        Text("控制方式")
                        Spacer()
                        ForgedModePicker(selection: $model.config.controlMethod, label: "控制方式",
                            modes: [("adb", "ADB"), ("macos", "macOS 后台 · 实验")])
                    }
                    if model.config.controlMethod == "adb" {
                    LabeledContent("ADB 端口") {
                        TextField("ADB 端口", value: $model.config.port, format: .number.grouping(.never))
                            .labelsHidden().textFieldStyle(.plain).frame(width: 85)
                            .modifier(ForgedControlSurface())
                    }
                    } else {
                        Text("需先打开游戏。启动时测试后台输入兼容性；当前 BlueStacks Air 实测尚未响应。")
                            .font(.custom("Songti SC", size: 13)).foregroundStyle(WarcraftTheme.muted)
                        NativePermissionControls()
                    }
                    Toggle("定时运行", isOn: $model.config.scheduled).toggleStyle(ForgedToggleStyle())
                    if model.config.scheduled {
                        LabeledContent("开始时间") {
                            TextField("HH:mm", text: $model.config.start).textFieldStyle(.plain).frame(width: 85)
                                .modifier(ForgedControlSurface())
                        }
                        LabeledContent("结束时间") {
                            TextField("HH:mm", text: $model.config.end).textFieldStyle(.plain).frame(width: 85)
                                .modifier(ForgedControlSurface())
                        }
                    }
                }
                .font(.custom("Songti SC",size: 15).weight(.semibold))
                .foregroundStyle(WarcraftTheme.parchment)
                .disabled(model.running || model.busy)
                .warcraftPanel()
            }.padding(24).frame(maxWidth: 960).frame(maxWidth: .infinity)
        }
        .foregroundStyle(WarcraftTheme.parchment)
        .background { StoneBackdrop() }
    }
    func metric(_ title: String, _ value: Int) -> some View {
        VStack(spacing: 6) {
            Text(value.formatted()).font(.system(size: 30, weight: .bold, design: .serif)).monospacedDigit()
                .foregroundStyle(WarcraftTheme.parchment)
            Text(title).font(.custom("Songti SC",size: 15).weight(.semibold)).foregroundStyle(WarcraftTheme.muted)
        }
        .frame(maxWidth: .infinity).padding(.vertical, 14)
        .background(WarcraftTheme.inset.opacity(0.8))
        .overlay(ForgedOutline().strokeBorder(WarcraftTheme.brass.opacity(0.45),lineWidth: 1))
        .accessibilityElement(children: .combine)
    }
}

struct LogsView: View {
    @ObservedObject var model: EngineModel
    var body: some View {
        VStack(spacing: 0) {
            HStack {
                TextField("筛选日志", text: $model.logSearch).textFieldStyle(.roundedBorder)
                Button("复制", action: model.copyLogs)
                Button("清空") { model.logs.removeAll() }
                Button("打开文件夹", action: model.revealLogs)
            }.padding()
            Divider()
            List(model.logs.filter { model.logSearch.isEmpty || $0.message.localizedCaseInsensitiveContains(model.logSearch) }) { line in
                HStack(alignment: .top, spacing: 10) {
                    Text(line.time).foregroundStyle(.secondary).frame(width: 62, alignment: .leading)
                    Text(line.level).foregroundStyle(line.level == "ERROR" ? Color.red : Color.secondary)
                        .frame(width: 65, alignment: .leading)
                    Text(line.message).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
                }.font(.system(.body, design: .monospaced))
                    .listRowBackground(Color.clear)
            }.scrollContentBackground(.hidden).overlay { if model.logs.isEmpty { ContentUnavailableView("暂无日志", systemImage: "text.alignleft", description: Text("启动任务后，这里显示引擎日志。")) } }
        }.background(WarcraftTheme.background)
    }
}

struct MainView: View {
    @ObservedObject var model: EngineModel
    var body: some View {
        NavigationSplitView {
            List(selection: $model.selection) {
                Label("运行", systemImage: "play.circle").tag("run")
                Label("日志", systemImage: "text.alignleft").tag("logs")
            }
            .scrollContentBackground(.hidden)
            .background(WarcraftTheme.inset)
            .navigationSplitViewColumnWidth(min: 150, ideal: 170, max: 230)
        } detail: {
            Group {
                if model.selection == "logs" { LogsView(model: model) }
                else { ControlView(model: model) }
            }.navigationTitle(model.selection == "logs" ? "运行日志" : "魔兽大作战小助手")
                .toolbar {
                    ToolbarItem {
                        Button(action: { model.running ? model.stop() : model.start() }) {
                            Label(model.stopping ? "结束中…" : (model.running ? "结束" : "开始"), systemImage: model.running ? "stop.fill" : "play.fill")
                                .labelStyle(.iconOnly)
                        }
                        .buttonStyle(ForgedActionStyle(running: model.running))
                        .help(model.running ? "结束任务" : "开始任务")
                        .disabled(model.busy || model.stopping)
                    }
                }
        }
        .tint(WarcraftTheme.brass)
        .preferredColorScheme(.dark)
        .toolbarBackground(WarcraftTheme.inset, for: .windowToolbar)
        .toolbarBackground(.visible, for: .windowToolbar)
        .frame(minWidth: 720, minHeight: 520)
        .task { model.load() }
        .alert("无法完成操作", isPresented: Binding(get: { model.error != nil }, set: { if !$0 { model.error = nil } })) {
            Button("好") { model.error = nil }
        } message: { Text(model.error ?? "") }
    }
}

struct PreferencesView: View {
    @ObservedObject var model: EngineModel
    var body: some View {
        Form {
            Section("后台引擎") {
                Picker("控制方式", selection: $model.config.controlMethod) {
                    Text("ADB").tag("adb")
                    Text("macOS 后台（实验）").tag("macos")
                }
                Text("两种方式共用 Swift 识别与部署引擎。")
                    .foregroundStyle(.secondary)
                if model.config.controlMethod == "adb" {
                TextField("ADB 程序路径", text: $model.config.adbPath)
                TextField("设备序列号（可选）", text: $model.config.serial)
                Button("选择 ADB…", action: model.chooseADB)
                } else {
                    TextField("目标应用 Bundle ID", text: $model.config.nativeBundleID)
                    TextField("窗口标题（可选）", text: $model.config.nativeWindowTitle)
                    Text("裁剪模拟器工具栏，单位为屏幕点，默认适配 BlueStacks Air。")
                        .font(.caption).foregroundStyle(.secondary)
                    HStack {
                        TextField("上", value: $model.config.nativeTop, format: .number)
                        TextField("右", value: $model.config.nativeRight, format: .number)
                        TextField("下", value: $model.config.nativeBottom, format: .number)
                        TextField("左", value: $model.config.nativeLeft, format: .number)
                    }
                    NativePermissionControls()
                    Text("窗口可被遮挡，请勿最小化。需手动打开游戏；此方式不能强制重启 Android 游戏。后台输入未通过测试时不会启动自动任务。")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Picker("日志级别", selection: $model.config.level) {
                    Text("信息").tag("INFO"); Text("调试").tag("DEBUG")
                }
            }.disabled(model.running || model.busy)
            Section("数据") {
                Text(model.dataDirectory.path).font(.caption).textSelection(.enabled)
                Button("打开日志文件夹", action: model.revealLogs)
            }
        }.formStyle(.grouped).frame(width: 640, height: 540)
    }
}

@main struct RumbleNativeApp: App {
    @StateObject private var model = EngineModel()
    var body: some Scene {
        Window("魔兽大作战小助手", id: "main") {
            MainView(model: model)
                .onReceive(NotificationCenter.default.publisher(for: NSApplication.willTerminateNotification)) { _ in model.shutdown() }
        }.defaultSize(width: 860, height: 620)
        .commands {
            CommandMenu("任务") {
                Button("启动任务", action: model.start).keyboardShortcut("r").disabled(model.running || model.busy)
                Button("停止任务", action: model.stop).keyboardShortcut(".").disabled(!model.running || model.stopping)
                Divider()
                Button("打开日志文件夹", action: model.revealLogs)
            }
        }
        Settings { PreferencesView(model: model) }
        MenuBarExtra("魔兽大作战小助手", systemImage: model.running ? "play.circle.fill" : "shield.lefthalf.filled") {
            Text(model.status)
            Button(model.running ? "停止任务" : "启动任务") { model.running ? model.stop() : model.start() }
                .disabled(model.stopping || model.busy)
            Divider()
            OpenWindowButton()
            Button("退出") { model.shutdown(); NSApplication.shared.terminate(nil) }
        }
    }
}

struct OpenWindowButton: View {
    @Environment(\.openWindow) private var openWindow
    var body: some View {
        Button("显示主窗口") { openWindow(id: "main"); NSApplication.shared.activate(ignoringOtherApps: true) }
    }
}

struct NativePermissionControls: View {
    @State private var refreshed = false
    var body: some View {
        HStack {
            Button(MacOSControlPermissions.accessibility ? "辅助功能已授权" : "授权辅助功能") {
                MacOSControlPermissions.requestAccessibility(); refreshed.toggle()
            }
            Button(MacOSControlPermissions.screenCapture ? "屏幕录制已授权" : "授权屏幕录制") {
                MacOSControlPermissions.requestScreenCapture(); refreshed.toggle()
            }
        }.buttonStyle(.plain).modifier(ForgedControlSurface())
            .onReceive(NotificationCenter.default.publisher(for: NSApplication.didBecomeActiveNotification)) { _ in refreshed.toggle() }
            .accessibilityValue(refreshed ? "已刷新" : "权限状态")
    }
}
