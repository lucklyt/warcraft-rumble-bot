import Foundation
import CoreGraphics
import ImageIO
import Vision

public final class Frame: @unchecked Sendable {
    public let image: CGImage
    public let pixels: [UInt8]
    public let originalSize: CGSize
    public let capturedAt = Date()
    public let width = 1080, height = 1920
    public convenience init(data: Data) throws {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
            throw EngineError.message("截图不是有效图像")
        }
        try self.init(image: image)
    }
    public init(image source: CGImage) throws {
        originalSize = CGSize(width: source.width, height: source.height)
        var bytes = [UInt8](repeating: 0, count: 1080 * 1920 * 4)
        var normalized: CGImage?
        bytes.withUnsafeMutableBytes { raw in
            let context = CGContext(data: raw.baseAddress, width: 1080, height: 1920,
                                    bitsPerComponent: 8, bytesPerRow: 4320,
                                    space: CGColorSpaceCreateDeviceRGB(),
                                    bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue)!
            context.interpolationQuality = .high
            context.draw(source, in: CGRect(x: 0, y: 0, width: 1080, height: 1920))
            normalized = context.makeImage()
        }
        guard let normalized = normalized else { throw EngineError.message("无法转换截图") }
        pixels = bytes; image = normalized
    }
    public func rgb(_ x: Int, _ y: Int) -> (Double, Double, Double) {
        let i = (max(0, min(1919, y)) * 1080 + max(0, min(1079, x))) * 4
        return (Double(pixels[i]), Double(pixels[i+1]), Double(pixels[i+2]))
    }
    public func crop(_ rect: CGRect) -> CGImage? {
        image.cropping(to: rect.intersection(CGRect(x: 0, y: 0, width: 1080, height: 1920)))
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

public struct TextSnapshot: Sendable {
    public let tokens: [TextToken]
    public init(tokens: [TextToken]) { self.tokens = tokens }
    public func find(_ target: String, exact: Bool = false, y: ClosedRange<Double> = 0...1920) -> TextToken? {
        tokens.filter { $0.confidence >= 0.25 && y.contains($0.rect.midY) &&
            (exact ? Self.cleaned($0.text) == Self.cleaned(target) : Self.cleaned($0.text).contains(Self.cleaned(target))) }
            .max { $0.confidence < $1.confidence }
    }
    public func has(_ target: String, y: ClosedRange<Double> = 0...1920) -> Bool { find(target, y: y) != nil }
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
        let rect = region ?? CGRect(x: 0, y: 0, width: 1080, height: 1920)
        guard let image = frame.crop(rect) else { return TextSnapshot(tokens: []) }
        let request = VNRecognizeTextRequest()
        lock.lock(); current = request; lock.unlock()
        defer { lock.lock(); current = nil; lock.unlock() }
        request.recognitionLevel = .accurate
        request.recognitionLanguages = numeric ? ["en-US"] : ["zh-Hans", "en-US"]
        request.usesLanguageCorrection = false
        request.minimumTextHeight = numeric ? 0.1 : 0.008
        request.customWords = numeric ? [] : ["万圣节", "普通难度合作", "英雄难度合作", "万圣节坚守", "加入队列", "夜色镇", "火箭树"]
        try VNImageRequestHandler(cgImage: image).perform([request])
        let tokens = (request.results ?? []).compactMap { observation -> TextToken? in
            guard let best = observation.topCandidates(1).first else { return nil }
            let b = observation.boundingBox
            let r = CGRect(x: rect.minX + b.minX * rect.width, y: rect.minY + (1-b.maxY) * rect.height,
                           width: b.width * rect.width, height: b.height * rect.height)
            return TextToken(text: best.string, confidence: best.confidence, rect: r)
        }
        return TextSnapshot(tokens: tokens)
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
    public func match(_ name: String, frame: Frame, region: CGRect, threshold: Double = 0.82) -> TemplateMatch? {
        guard let p = pattern(name), p.norm > 1 else { return nil }
        let minX = max(0,Int(region.minX)), minY = max(0,Int(region.minY))
        let maxX = min(1080-p.width,Int(region.maxX)-p.width)
        let maxY = min(1920-p.height,Int(region.maxY)-p.height)
        guard maxX >= minX, maxY >= minY else { return nil }
        func score(_ x: Int, _ y: Int) -> Double {
            var sum = 0.0, square = 0.0, dot = 0.0
            for s in p.samples {
                let i = ((y+s.1)*1080+x+s.0)*4
                let v = Double(frame.pixels[i])*0.299+Double(frame.pixels[i+1])*0.587+Double(frame.pixels[i+2])*0.114
                sum += v; square += v*v; dot += v*(s.2-p.mean)
            }
            let variance = square - sum*sum/Double(p.samples.count)
            return variance > 1 ? dot/(sqrt(variance)*p.norm) : 0
        }
        var best = (0.0,minX,minY)
        for y in stride(from: minY, through: maxY, by: 5) {
            for x in stride(from: minX, through: maxX, by: 5) {
                let s = score(x,y); if s > best.0 { best = (s,x,y) }
            }
        }
        let coarse = best
        for y in max(minY,coarse.2-4)...min(maxY,coarse.2+4) {
            for x in max(minX,coarse.1-4)...min(maxX,coarse.1+4) {
                let s = score(x,y); if s > best.0 { best = (s,x,y) }
            }
        }
        return best.0 >= threshold ? TemplateMatch(score: best.0, center: CGPoint(x: best.1+p.width/2,y: best.2+p.height/2)) : nil
    }
}
