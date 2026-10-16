import AppKit

let root = URL(fileURLWithPath: CommandLine.arguments[1])
let target = URL(fileURLWithPath: CommandLine.arguments[2])
let width: CGFloat = 760, height: CGFloat = 480
let image = NSImage(size: NSSize(width: width,height: height))
image.lockFocus()
func color(_ hex: UInt32) -> NSColor {
    NSColor(srgbRed: CGFloat((hex>>16)&255)/255,green: CGFloat((hex>>8)&255)/255,blue: CGFloat(hex&255)/255,alpha: 1)
}
func rect(_ rect: NSRect, _ hex: UInt32) { color(hex).setFill(); NSBezierPath(rect: rect).fill() }
func text(_ value: String, y: CGFloat, size: CGFloat, hex: UInt32) {
    let paragraph = NSMutableParagraphStyle(); paragraph.alignment = .center
    (value as NSString).draw(in: NSRect(x: 40,y: y,width: width-80,height: size*1.7),withAttributes: [
        .font: NSFont(name: "Songti SC Bold",size: size) ?? NSFont.systemFont(ofSize: size,weight: .semibold),
        .foregroundColor: color(hex), .paragraphStyle: paragraph])
}
rect(NSRect(x: 0,y: 0,width: width,height: height),0x101315)
if let stone = NSImage(contentsOf: root.appendingPathComponent("native/Assets/WarcraftStone.png")) {
    stone.draw(in: NSRect(x: 0,y: 0,width: width,height: height),from: .zero,operation: .sourceOver,fraction: 0.52)
}
rect(NSRect(x: 22,y: 20,width: 716,height: 438),0x10171C)
let border = NSBezierPath(roundedRect: NSRect(x: 22,y: 20,width: 716,height: 438),xRadius: 8,yRadius: 8)
color(0xB49352).setStroke(); border.lineWidth = 3; border.stroke()
let inner = NSBezierPath(roundedRect: NSRect(x: 29,y: 27,width: 702,height: 424),xRadius: 4,yRadius: 4)
color(0x55472F).setStroke(); inner.lineWidth = 1; inner.stroke()
for x in [CGFloat(35),725] { for y in [CGFloat(33),445] {
    color(0xC2A568).setFill(); NSBezierPath(ovalIn: NSRect(x: x-3,y: y-3,width: 6,height: 6)).fill()
}}
text("魔兽大作战小助手",y: 367,size: 30,hex: 0xF0DCAF)
text("将小助手拖入 Applications 文件夹",y: 324,size: 15,hex: 0xB6AF9D)
// Recessed sockets leave the Finder's real, draggable file icons unobstructed.
for x in [CGFloat(145),485] {
    color(0x0A0E11).setFill(); NSBezierPath(roundedRect: NSRect(x: x,y: 149,width: 130,height: 140),xRadius: 9,yRadius: 9).fill()
    rect(NSRect(x: x+1,y: 150,width: 128,height: 33),0xC9B88D)
    let rim = NSBezierPath(roundedRect: NSRect(x: x,y: 149,width: 130,height: 140),xRadius: 9,yRadius: 9)
    color(0x5C4C30).setStroke(); rim.lineWidth = 1; rim.stroke()
}
let arrow = NSBezierPath(); arrow.move(to: NSPoint(x: 337,y: 222)); arrow.line(to: NSPoint(x: 415,y: 222))
arrow.move(to: NSPoint(x: 399,y: 236)); arrow.line(to: NSPoint(x: 415,y: 222)); arrow.line(to: NSPoint(x: 399,y: 208))
color(0xC5A567).setStroke(); arrow.lineWidth = 4; arrow.lineCapStyle = .round; arrow.lineJoinStyle = .round; arrow.stroke()
text("安装后，从“应用程序”打开小助手",y: 65,size: 14,hex: 0xB6AF9D)
image.unlockFocus()
let bitmap = NSBitmapImageRep(data: image.tiffRepresentation!)!
try bitmap.representation(using: .png,properties: [:])!.write(to: target)
