import AppKit

// Hand-drawn vector geometry: a compact rook inside a brass shield.
let destination = CommandLine.arguments[1]
let size = 1024
let image = NSImage(size: NSSize(width: size, height: size))
image.lockFocus()
func color(_ hex: UInt32) -> NSColor {
    NSColor(srgbRed: CGFloat((hex >> 16) & 255)/255, green: CGFloat((hex >> 8) & 255)/255, blue: CGFloat(hex & 255)/255, alpha: 1)
}
func fill(_ path: NSBezierPath, _ hex: UInt32) { color(hex).setFill(); path.fill() }
fill(NSBezierPath(roundedRect: NSRect(x: 32,y: 32,width: 960,height: 960),xRadius: 214,yRadius: 214),0x20343D)
let shield = NSBezierPath()
shield.move(to: NSPoint(x: 216,y: 794))
shield.line(to: NSPoint(x: 512,y: 858))
shield.line(to: NSPoint(x: 808,y: 794))
shield.line(to: NSPoint(x: 784,y: 448))
shield.curve(to: NSPoint(x: 512,y: 176),controlPoint1: NSPoint(x: 772,y: 322),controlPoint2: NSPoint(x: 626,y: 218))
shield.curve(to: NSPoint(x: 240,y: 448),controlPoint1: NSPoint(x: 398,y: 218),controlPoint2: NSPoint(x: 252,y: 322))
shield.close()
fill(shield,0xC7A260)
let inner = NSBezierPath()
inner.move(to: NSPoint(x: 262,y: 758)); inner.line(to: NSPoint(x: 512,y: 812)); inner.line(to: NSPoint(x: 762,y: 758)); inner.line(to: NSPoint(x: 740,y: 452))
inner.curve(to: NSPoint(x: 512,y: 226),controlPoint1: NSPoint(x: 730,y: 348),controlPoint2: NSPoint(x: 604,y: 264))
inner.curve(to: NSPoint(x: 284,y: 452),controlPoint1: NSPoint(x: 420,y: 264),controlPoint2: NSPoint(x: 294,y: 348)); inner.close()
fill(inner,0x20343D)
let rook = NSBezierPath()
let points: [(CGFloat,CGFloat)] = [(348,704),(422,704),(422,642),(475,642),(475,720),(549,720),(549,642),(602,642),(602,704),(676,704),(676,566),(620,530),(640,380),(672,352),(672,308),(352,308),(352,352),(384,380),(404,530),(348,566)]
rook.move(to: NSPoint(x: points[0].0,y: points[0].1))
for point in points.dropFirst() { rook.line(to: NSPoint(x: point.0,y: point.1)) }
rook.close(); fill(rook,0xEFE4CB)
fill(NSBezierPath(roundedRect: NSRect(x: 480,y: 414,width: 64,height: 112),xRadius: 32,yRadius: 32),0x20343D)
image.unlockFocus()
let bitmap = NSBitmapImageRep(data: image.tiffRepresentation!)!
try bitmap.representation(using: .png,properties: [:])!.write(to: URL(fileURLWithPath: destination))
