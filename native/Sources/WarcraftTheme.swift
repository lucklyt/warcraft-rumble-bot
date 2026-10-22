import SwiftUI
import AppKit

enum WarcraftTheme {
    static let background = Color(red: 0.045, green: 0.047, blue: 0.05)
    static let stone = Color(red: 0.12, green: 0.14, blue: 0.16)
    static let inset = Color(red: 0.065, green: 0.075, blue: 0.085)
    static let brass = Color(red: 0.77, green: 0.59, blue: 0.30)
    static let parchment = Color(red: 0.95, green: 0.87, blue: 0.69)
    static let muted = Color(red: 0.72, green: 0.71, blue: 0.66)
    static let ink = Color(red: 0.22, green: 0.15, blue: 0.09)
    static func asset(_ name: String) -> NSImage? {
        guard let url = Bundle.main.url(forResource: name,withExtension: "png") else { return nil }
        return NSImage(contentsOf: url)
    }
}

struct ForgedOutline: InsettableShape {
    var inset: CGFloat = 0
    func inset(by amount: CGFloat) -> ForgedOutline { ForgedOutline(inset: inset+amount) }
    func path(in rect: CGRect) -> Path {
        let r = rect.insetBy(dx: inset,dy: inset), c: CGFloat = 10
        return Path { p in
            p.move(to: CGPoint(x: r.minX+c,y: r.minY))
            p.addLine(to: CGPoint(x: r.maxX-c,y: r.minY)); p.addLine(to: CGPoint(x: r.maxX,y: r.minY+c))
            p.addLine(to: CGPoint(x: r.maxX,y: r.maxY-c)); p.addLine(to: CGPoint(x: r.maxX-c,y: r.maxY))
            p.addLine(to: CGPoint(x: r.minX+c,y: r.maxY)); p.addLine(to: CGPoint(x: r.minX,y: r.maxY-c))
            p.addLine(to: CGPoint(x: r.minX,y: r.minY+c)); p.closeSubpath()
        }
    }
}

struct MetalRivet: View {
    var body: some View {
        Circle().fill(LinearGradient(colors: [Color(red: 0.91,green: 0.75,blue: 0.43),WarcraftTheme.brass,Color(red: 0.29,green: 0.19,blue: 0.10)],startPoint: .topLeading,endPoint: .bottomTrailing))
            .overlay(Circle().stroke(.black.opacity(0.8),lineWidth: 1.5))
            .shadow(color: .black.opacity(0.8),radius: 1,y: 1)
            .frame(width: 9,height: 9)
    }
}

struct StoneBackdrop: View {
    var body: some View {
        GeometryReader { proxy in
            ZStack {
                WarcraftTheme.background
                if let texture = WarcraftTheme.asset("WarcraftStone") {
                    Image(nsImage: texture).resizable().scaledToFill()
                        .frame(width: proxy.size.width,height: proxy.size.height).clipped().opacity(0.48)
                }
                Color.black.opacity(0.22)
            }
        }.accessibilityHidden(true)
    }
}

struct WarcraftPanel: ViewModifier {
    var parchment: Bool
    func body(content: Content) -> some View {
        content.padding(26)
            .background {
                ZStack {
                    ForgedOutline().fill(LinearGradient(colors: parchment
                        ? [Color(red: 0.83,green: 0.72,blue: 0.52),Color(red: 0.70,green: 0.57,blue: 0.37)]
                        : [WarcraftTheme.stone,WarcraftTheme.inset],startPoint: .topLeading,endPoint: .bottomTrailing))
                    if parchment {
                        Canvas { context, size in
                            for i in 0..<600 {
                                let x = CGFloat((i*83+17)%997)/997*size.width
                                let y = CGFloat((i*197+53)%991)/991*size.height
                                context.fill(Path(ellipseIn: CGRect(x: x,y: y,width: CGFloat(i%3+1),height: 1)),with: .color(.brown.opacity(0.12)))
                            }
                        }.clipShape(ForgedOutline())
                    } else if let texture = WarcraftTheme.asset("WarcraftStone") {
                        Image(nsImage: texture).resizable().opacity(0.16).clipShape(ForgedOutline())
                    }
                    ForgedOutline().strokeBorder(.black,lineWidth: 7)
                    ForgedOutline().inset(by: 2).strokeBorder(LinearGradient(colors: [Color(red: 0.85,green: 0.71,blue: 0.44),Color(red: 0.35,green: 0.25,blue: 0.14),WarcraftTheme.brass],startPoint: .topLeading,endPoint: .bottomTrailing),lineWidth: 3)
                    ForgedOutline().inset(by: 7).strokeBorder(.black.opacity(0.65),lineWidth: 2)
                    VStack {
                        HStack { MetalRivet(); Spacer(); MetalRivet() }
                        Spacer()
                        HStack { MetalRivet(); Spacer(); MetalRivet() }
                    }.padding(11).accessibilityHidden(true)
                }.shadow(color: .black.opacity(0.65),radius: 5,y: 4)
            }
    }
}

struct ForgedDivider: View {
    var body: some View {
        HStack(spacing: 8) {
            Rectangle().fill(WarcraftTheme.brass.opacity(0.45)).frame(height: 1)
            Rectangle().fill(WarcraftTheme.brass).frame(width: 5,height: 5).rotationEffect(.degrees(45))
            Rectangle().fill(WarcraftTheme.brass.opacity(0.45)).frame(height: 1)
        }.accessibilityHidden(true)
    }
}

extension View {
    func warcraftPanel(parchment: Bool = false) -> some View { modifier(WarcraftPanel(parchment: parchment)) }
}

struct ForgedControlSurface: ViewModifier {
    @Environment(\.isEnabled) private var enabled
    func body(content: Content) -> some View {
        content.padding(.horizontal, 12).padding(.vertical, 8)
            .foregroundStyle(WarcraftTheme.parchment)
            .background(ForgedOutline().fill(LinearGradient(colors: [.black.opacity(0.65),WarcraftTheme.inset],startPoint: .top,endPoint: .bottom)))
            .overlay(ForgedOutline().strokeBorder(WarcraftTheme.brass.opacity(0.65),lineWidth: 1))
            .overlay(ForgedOutline().inset(by: 2).strokeBorder(.black.opacity(0.8),lineWidth: 1))
            .opacity(enabled ? 1 : 0.65)
    }
}

struct ForgedToggleStyle: ToggleStyle {
    func makeBody(configuration: Configuration) -> some View {
        Button { configuration.isOn.toggle() } label: {
            HStack {
                configuration.label
                Spacer()
                Image(systemName: configuration.isOn ? "checkmark" : "minus")
                    .font(.system(size: 12,weight: .bold))
                    .foregroundStyle(configuration.isOn ? WarcraftTheme.parchment : WarcraftTheme.muted.opacity(0.4))
                    .frame(width: 18,height: 18)
                    .modifier(ForgedControlSurface())
            }.contentShape(Rectangle())
        }.buttonStyle(.plain)
            .accessibilityValue(configuration.isOn ? "已开启" : "已关闭")
    }
}

struct ForgedActionStyle: ButtonStyle {
    var running: Bool
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 17,weight: .bold))
            .foregroundStyle(WarcraftTheme.parchment)
            .frame(width: 48,height: 34)
            .background {
                ZStack {
                    ForgedOutline().fill(LinearGradient(colors: running
                        ? [Color(red: 0.59,green: 0.16,blue: 0.10),Color(red: 0.25,green: 0.055,blue: 0.04)]
                        : [Color(red: 0.18,green: 0.43,blue: 0.18),Color(red: 0.055,green: 0.19,blue: 0.08)],startPoint: .top,endPoint: .bottom))
                    ForgedOutline().strokeBorder(.black,lineWidth: 5)
                    ForgedOutline().inset(by: 1).strokeBorder(LinearGradient(colors: [WarcraftTheme.parchment,WarcraftTheme.brass,Color.brown],startPoint: .topLeading,endPoint: .bottomTrailing),lineWidth: 2)
                    ForgedOutline().inset(by: 4).strokeBorder(.black.opacity(0.6),lineWidth: 1)
                }.shadow(color: .black.opacity(0.65),radius: 2,y: 2)
            }
            .brightness(configuration.isPressed ? -0.12 : 0)
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .opacity(enabled ? 1 : 0.5)
    }
}

struct ForgedModePicker: View {
    @Binding var selection: String
    @State private var expanded = false
    var label = "游戏模式"
    var modes = [("halloween", "万圣节 · 普通合作"), ("pve", "普通任务"), ("arclight", "弧光任务"), ("pvp", "竞技"), ("winter", "冬幕节"), ("arthas", "阿尔萨斯"), ("", "自动")]
    var body: some View {
        Button { expanded.toggle() } label: {
            HStack(spacing: 14) {
                Text(modes.first { $0.0 == selection }?.1 ?? selection)
                Image(systemName: "chevron.down").font(.system(size: 10,weight: .bold))
            }.modifier(ForgedControlSurface())
        }.buttonStyle(.plain)
            .accessibilityLabel(label)
            .popover(isPresented: $expanded,arrowEdge: .bottom) {
                VStack(alignment: .leading,spacing: 4) {
                    ForEach(modes,id: \.0) { mode, title in
                        Button {
                            selection = mode; expanded = false
                        } label: {
                            HStack {
                                Text(title)
                                Spacer()
                                if selection == mode { Image(systemName: "checkmark") }
                            }.padding(8).frame(width: 200).contentShape(Rectangle())
                        }.buttonStyle(.plain)
                    }
                }.font(.custom("Songti SC",size: 15).weight(.semibold))
                    .foregroundStyle(WarcraftTheme.parchment)
                    .padding(10).background(WarcraftTheme.inset)
            }
    }
}
