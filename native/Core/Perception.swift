import Foundation
import CoreGraphics
import ImageIO
import Vision

public final class Frame: @unchecked Sendable {
    public let image: CGImage
    public let pixels: [UInt8]
    public let originalSize: CGSize
    public let capturedAt = Date()
    public let width: Int, height: Int
    public var bounds: CGRect { CGRect(x: 0,y: 0,width: width,height: height) }
    public lazy var contentBounds: CGRect = visibleContent()
    public lazy var combatHUD: CombatHUD? = HUDLocator().locate(self)
    public convenience init(data: Data) throws {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
            throw EngineError.message("截图不是有效图像")
        }
        try self.init(image: image)
    }
    public init(image source: CGImage) throws {
        let width = source.width, height = source.height
        self.width = width; self.height = height
        originalSize = CGSize(width: width,height: height)
        var bytes = [UInt8](repeating: 0,count: width*height*4)
        let rendered = bytes.withUnsafeMutableBytes { raw -> CGImage? in
            guard let context = CGContext(data: raw.baseAddress,width: width,height: height,
                bitsPerComponent: 8,bytesPerRow: width*4,space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue) else { return nil }
            context.draw(source,in: CGRect(x: 0,y: 0,width: width,height: height))
            return context.makeImage()
        }
        guard let rendered else { throw EngineError.message("无法读取截图") }
        pixels = bytes; image = rendered
    }
    public func rgb(_ x: Int, _ y: Int) -> (Double, Double, Double) {
        guard x >= 0, y >= 0, x < width, y < height else { return (0,0,0) }
        let i = (y*width+x)*4
        return (Double(pixels[i]),Double(pixels[i+1]),Double(pixels[i+2]))
    }
    public func crop(_ rect: CGRect) -> CGImage? {
        let clipped = rect.intersection(bounds)
        return clipped.isEmpty || clipped.isNull ? nil : image.cropping(to: clipped)
    }
    // Remove only continuous, almost-black edge bands. Keep screenshot coordinates.
    private func visibleContent() -> CGRect {
        func darkRow(_ y: Int) -> Bool {
            let samples = Array(stride(from: 0,to: width,by: max(1,width/160)))
            return samples.filter { let c = rgb($0,y); return max(c.0,c.1,c.2) < 12 }.count > Int(Double(samples.count)*0.985)
        }
        func darkColumn(_ x: Int) -> Bool {
            let samples = Array(stride(from: 0,to: height,by: max(1,height/160)))
            return samples.filter { let c = rgb(x,$0); return max(c.0,c.1,c.2) < 12 }.count > Int(Double(samples.count)*0.985)
        }
        var top = 0, bottom = height, left = 0, right = width
        while top < height/4 && darkRow(top) { top += 1 }
        while bottom > height*3/4 && darkRow(bottom-1) { bottom -= 1 }
        while left < width/4 && darkColumn(left) { left += 1 }
        while right > width*3/4 && darkColumn(right-1) { right -= 1 }
        // A blank/loading image supplies no layout evidence.
        if top == height/4 || left == width/4 { return bounds }
        return CGRect(x: left,y: top,width: right-left,height: bottom-top)
    }
    public func save(to url: URL) throws {
        guard let destination = CGImageDestinationCreateWithURL(url as CFURL, "public.png" as CFString, 1, nil) else {
            throw EngineError.message("无法保存截图")
        }
        CGImageDestinationAddImage(destination, image, nil)
        guard CGImageDestinationFinalize(destination) else { throw EngineError.message("截图保存失败") }
    }
    public func signature(_ rect: CGRect, step: Int = 8) -> [Double] {
        var result: [Double] = []
        for y in stride(from: Int(rect.minY), to: Int(rect.maxY), by: step) {
            for x in stride(from: Int(rect.minX), to: Int(rect.maxX), by: step) {
                let (r,g,b) = rgb(x,y); result += [r/255,g/255,b/255]
            }
        }
        return result
    }
    public func distance(in rect: CGRect, from other: Frame) -> Double {
        let a = signature(rect), b = other.signature(rect)
        return zip(a,b).reduce(0) { $0 + abs($1.0-$1.1) } / Double(max(1,a.count))
    }
}

public struct TextToken: Sendable {
    public let text: String
    public let confidence: Float
    public let rect: CGRect
    public var center: CGPoint { CGPoint(x: rect.midX, y: rect.midY) }
    public init(text: String, confidence: Float, rect: CGRect) {
        self.text = text; self.confidence = confidence; self.rect = rect
    }
}

/// Broad search hints only; actions always use detected element bounds.
public enum TextZone: Sendable {
    case any, header, content, lower, footer, tabs
    public func contains(_ y: Double,in rect: CGRect) -> Bool {
        let fraction = (y-rect.minY)/max(1,rect.height)
        switch self {
        case .any: return true
        case .header: return fraction < 0.22
        case .content: return fraction >= 0.1 && fraction < 0.85
        case .lower: return fraction >= 0.4
        case .footer: return fraction >= 0.7
        case .tabs: return fraction >= 0.15 && fraction < 0.55
        }
    }
}

public struct TextSnapshot: Sendable {
    public let tokens: [TextToken]
    public let viewport: CGRect
    public init(tokens: [TextToken], viewport: CGRect) {
        self.tokens = tokens; self.viewport = viewport
    }
    public var hasTimer: Bool {
        tokens.contains { zoneToken in
            TextZone.header.contains(zoneToken.rect.midY,in: viewport) &&
            // Vision may merge the adjacent pause icon into the clock token.
            // Accept a valid clock substring, but not a longer number/version.
            Self.cleaned(zoneToken.text).range(of: #"(?<![0-9])[0-9][:：][0-5][0-9](?![0-9])"#,options: .regularExpression) != nil
        }
    }
    public func find(_ target: String, exact: Bool = false, zone: TextZone = .any) -> TextToken? {
        tokens.filter { $0.confidence >= 0.25 && zone.contains($0.rect.midY,in: viewport) &&
            (exact ? Self.cleaned($0.text) == Self.cleaned(target) : Self.cleaned($0.text).contains(Self.cleaned(target))) }
            .max { $0.confidence < $1.confidence }
    }
    public func has(_ target: String, zone: TextZone = .any) -> Bool { find(target, zone: zone) != nil }
    public static func cleaned(_ text: String) -> String {
        text.replacingOccurrences(of: " ", with: "").replacingOccurrences(of: "！", with: "!")
            .replacingOccurrences(of: "晋通难度合作", with: "普通难度合作")
    }
}

public final class TextRecognizer: @unchecked Sendable {
    private let lock = NSLock()
    private var current: VNRecognizeTextRequest?
    public init() {}
    public func cancel() { lock.lock(); let request = current; lock.unlock(); request?.cancel() }
    public func recognize(_ frame: Frame, region: CGRect? = nil, numeric: Bool = false) throws -> TextSnapshot {
        let rect = (region ?? frame.contentBounds).intersection(frame.bounds)
        guard let image = frame.crop(rect) else { return TextSnapshot(tokens: [],viewport: frame.contentBounds) }
        let request = VNRecognizeTextRequest()
        lock.lock(); current = request; lock.unlock()
        defer { lock.lock(); current = nil; lock.unlock() }
        request.recognitionLevel = .accurate
        request.recognitionLanguages = numeric ? ["en-US"] : ["zh-Hans", "en-US"]
        request.usesLanguageCorrection = false
        request.minimumTextHeight = numeric ? 0.1 : 0.008
        request.customWords = numeric ? [] : ["弧光涌动", "弧光", "万圣节", "冬幕节", "普通难度合作", "英雄难度合作", "万圣节坚守", "加入队列", "夜色镇", "火箭树"]
        try VNImageRequestHandler(cgImage: image).perform([request])
        let tokens = (request.results ?? []).compactMap { observation -> TextToken? in
            guard let best = observation.topCandidates(1).first else { return nil }
            let b = observation.boundingBox
            let r = CGRect(x: rect.minX + b.minX * rect.width, y: rect.minY + (1-b.maxY) * rect.height,
                           width: b.width * rect.width, height: b.height * rect.height)
            return TextToken(text: best.string, confidence: best.confidence, rect: r)
        }
        return TextSnapshot(tokens: tokens,viewport: frame.contentBounds)
    }
    public func number(_ frame: Frame, region: CGRect, allowed: ClosedRange<Int>, allowLeadingPlus: Bool = false) throws -> (Int, Float)? {
        let snapshot = try recognize(frame, region: region, numeric: true)
        return snapshot.tokens.compactMap { token -> (Int, Float)? in
            var raw = token.text.trimmingCharacters(in: .whitespacesAndNewlines)
            if allowLeadingPlus && (raw.hasPrefix("+") || raw.hasPrefix("＋")) { raw.removeFirst() }
            guard raw.allSatisfy({ $0.isASCII && $0.isNumber }), let n = Int(raw), allowed.contains(n) else { return nil }
            return (n, token.confidence)
        }.max { $0.1 < $1.1 }
    }
}

public struct TemplateMatch: Sendable {
    public let score: Double
    public let center: CGPoint
}

public final class TemplateLibrary: @unchecked Sendable {
    private struct Pattern {
        let width: Int, height: Int
        let samples: [(Int, Int, Double)]
        let mean: Double, norm: Double
    }
    public let root: URL
    private var patterns: [String: Pattern] = [:]
    public init(root: URL) { self.root = root }
    private func pattern(_ name: String) -> Pattern? {
        if let p = patterns[name] { return p }
        guard let data = try? Data(contentsOf: root.appendingPathComponent(name)),
              let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else { return nil }
        let w = image.width, h = image.height
        var bytes = [UInt8](repeating: 0, count: w*h*4)
        bytes.withUnsafeMutableBytes { raw in
            let c = CGContext(data: raw.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w*4,
                              space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue)!
            c.draw(image, in: CGRect(x: 0,y: 0,width: w,height: h))
        }
        var samples: [(Int,Int,Double)] = []
        let step = max(3, Int(sqrt(Double(w*h)/128)))
        for y in stride(from: step/2, to: h, by: step) {
            for x in stride(from: step/2, to: w, by: step) {
                let i = (y*w+x)*4
                samples.append((x,y,Double(bytes[i])*0.299+Double(bytes[i+1])*0.587+Double(bytes[i+2])*0.114))
            }
        }
        let mean = samples.reduce(0) { $0+$1.2 } / Double(samples.count)
        let norm = sqrt(samples.reduce(0) { $0+pow($1.2-mean,2) })
        let result = Pattern(width: w,height: h,samples: samples,mean: mean,norm: norm)
        patterns[name] = result; return result
    }
    public func match(_ name: String, frame: Frame, region: CGRect? = nil, threshold: Double = 0.82,
                      objectWidth: ClosedRange<Double>? = nil) -> TemplateMatch? {
        guard let p = pattern(name), p.norm > 1 else { return nil }
        let region = (region ?? frame.contentBounds).intersection(frame.bounds)
        guard !region.isEmpty, !region.isNull else { return nil }
        // Search object scale, never resize the screenshot or transform input coordinates.
        var best: (Double,Int,Int,Double) = (0,0,0,1)
        let maximumScale = min(region.width/Double(p.width),region.height/Double(p.height),
                               (objectWidth?.upperBound ?? .infinity)/Double(p.width))
        let minimumScale = objectWidth.map { $0.lowerBound/Double(p.width) } ?? max(0.1,12.0/Double(min(p.width,p.height)))
        guard maximumScale >= minimumScale else { return nil }
        var scales: [Double] = []
        var scale = minimumScale
        while scale <= maximumScale {
            scales.append(scale); scale *= 1.10
        }
        // Include the source template exactly, independent of screenshot dimensions.
        if minimumScale <= 1 && maximumScale >= 1 { scales.append(1) }
        for pass in 0...1 {
            let anchor = best
            let radius = max(Double(p.width),Double(p.height))*anchor.3*0.15+4
            let searchRegion = pass == 0 ? region : region.intersection(CGRect(x: Double(anchor.1)-radius,y: Double(anchor.2)-radius,width: radius*2+Double(p.width)*anchor.3*1.1,height: radius*2+Double(p.height)*anchor.3*1.1))
            let passScales = pass == 0 ? scales : stride(from: 0.9,through: 1.1,by: 0.02).map { anchor.3*$0 }.filter { $0 >= minimumScale && $0 <= maximumScale }
            for scale in passScales {
                let w = Int(ceil(Double(p.width)*scale)), h = Int(ceil(Double(p.height)*scale))
                let minX = max(0,Int(searchRegion.minX)), minY = max(0,Int(searchRegion.minY))
                let maxX = min(frame.width-w,Int(searchRegion.maxX)-w), maxY = min(frame.height-h,Int(searchRegion.maxY)-h)
                guard w > 3, h > 3, maxX >= minX, maxY >= minY else { continue }
                func score(_ x: Int,_ y: Int) -> Double {
                    var sum = 0.0, square = 0.0, dot = 0.0
                    for s in p.samples {
                        let i = ((y+Int(Double(s.1)*scale))*frame.width+x+Int(Double(s.0)*scale))*4
                        let v = Double(frame.pixels[i])*0.299+Double(frame.pixels[i+1])*0.587+Double(frame.pixels[i+2])*0.114
                        sum += v; square += v*v; dot += v*(s.2-p.mean)
                    }
                    let variance = square-sum*sum/Double(p.samples.count)
                    return variance > 1 ? dot/(sqrt(variance)*p.norm) : 0
                }
                let step = max(2,Int(min(w,h)/12))
                var local = (0.0,minX,minY)
                for y in stride(from: minY,through: maxY,by: step) {
                    if Task.isCancelled { return nil }
                    for x in stride(from: minX,through: maxX,by: step) {
                        let s = score(x,y); if s > local.0 { local = (s,x,y) }
                    }
                }
                let coarse = local
                for y in max(minY,coarse.2-step)...min(maxY,coarse.2+step) {
                    for x in max(minX,coarse.1-step)...min(maxX,coarse.1+step) {
                        let s = score(x,y); if s > local.0 { local = (s,x,y) }
                    }
                }
                if local.0 > best.0 { best = (local.0,local.1,local.2,scale) }
            }
        }
        guard best.0 >= threshold else { return nil }
        return TemplateMatch(score: best.0,center: CGPoint(x: Double(best.1)+Double(p.width)*best.3/2,y: Double(best.2)+Double(p.height)*best.3/2))
    }
}
