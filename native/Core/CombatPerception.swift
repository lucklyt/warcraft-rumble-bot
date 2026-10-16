import Foundation
import CoreGraphics
import Vision

public struct EnergyReading: Codable, Sendable {
    public let value: Int?
    public let confidence: Double
    public let method: String
    public let candidate: Int?
    public let margin: Double
    public let bar: Int
    public let ocr: Int?
    public let legacy: Int?
    public var processedOCR: Int? = nil
}

public final class EnergyRecognizer: @unchecked Sendable {
    private let text: TextRecognizer
    private let templates: [(Int,[UInt8],[UInt8])]
    private struct StoredTemplate: Codable { let value: Int; let digit: Data; let legacy: Data }
    public static let digitRect = CGRect(x: 239,y: 1839,width: 65,height: 66)
    public func cancel() { text.cancel() }
    public init(assets: URL, text: TextRecognizer = TextRecognizer()) {
        self.text = text
        if let data = try? Data(contentsOf: assets.appendingPathComponent("energy/model.json")),
           let stored = try? JSONDecoder().decode([StoredTemplate].self,from: data) {
            templates = stored.filter { $0.digit.count == 4096 && $0.legacy.count == 5476 }.map { ($0.value,Array($0.digit),Array($0.legacy)) }
        } else {
        templates = (0...10).compactMap { n in
            guard let data = try? Data(contentsOf: assets.appendingPathComponent("energy/energy_\(n).png")),
                  let frame = try? Frame(data: data) else { return nil }
            return (n,Self.mask(frame),Self.legacyMask(frame))
        }
        }
    }
    public func export(to url: URL) throws {
        guard templates.count == 11 else { throw EngineError.message("能量模板不完整") }
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(),withIntermediateDirectories: true)
        let stored = templates.map { StoredTemplate(value: $0.0,digit: Data($0.1),legacy: Data($0.2)) }
        try JSONEncoder().encode(stored).write(to: url,options: .atomic)
    }
    private static func mask(_ frame: Frame, dx: Int = 0, dy: Int = 0) -> [UInt8] {
        glyph(frame,rect: digitRect.offsetBy(dx: CGFloat(dx),dy: CGFloat(dy)))
    }
    private static func glyph(_ frame: Frame, rect: CGRect) -> [UInt8] {
        var points: [(Int,Int)] = []
        for y in Int(rect.minY)..<Int(rect.maxY) {
            for x in Int(rect.minX)..<Int(rect.maxX) {
                let (r,g,b) = frame.rgb(x,y)
                // Isolate the white numeral fill; the gold badge and its outline
                // must not dominate the similarity score as in the old matcher.
                if min(r,g,b) > 175 && max(r,g,b)-min(r,g,b) < 70 { points.append((x,y)) }
            }
        }
        var result = [UInt8](repeating: 0,count: 64*64)
        guard points.count > 25 else { return result }
        let minX = points.map(\.0).min()!, maxX = points.map(\.0).max()!
        let minY = points.map(\.1).min()!, maxY = points.map(\.1).max()!
        let scale = min(52.0/Double(maxX-minX+1),56.0/Double(maxY-minY+1))
        let ox = (64-Double(maxX-minX+1)*scale)/2, oy = (64-Double(maxY-minY+1)*scale)/2
        let original = Set(points.map { $0.1*1080+$0.0 })
        for y in 0..<64 {
            for x in 0..<64 {
                let sx = minX+Int(floor((Double(x)-ox)/scale)), sy = minY+Int(floor((Double(y)-oy)/scale))
                if original.contains(sy*1080+sx) { result[y*64+x] = 1 }
            }
        }
        return result
    }
    private static func legacyMask(_ frame: Frame) -> [UInt8] {
        var result: [UInt8] = []
        for y in 1835..<1909 {
            for x in 233..<307 {
                let (r,g,b) = frame.rgb(x,y); result.append(max(r,g,b) >= 230 ? 1 : 0)
            }
        }
        return result
    }
    private static func dice(_ a: [UInt8], _ b: [UInt8]) -> Double {
        var intersection = 0, count = 0
        for i in a.indices { intersection += Int(a[i]&b[i]); count += Int(a[i])+Int(b[i]) }
        return count > 20 ? 2*Double(intersection)/Double(count) : 0
    }
    public func read(_ frame: Frame, evaluateOCR: Bool = false) -> EnergyReading {
        var scores = [Int:Double]()
        for dy in [0] {
            for dx in [0] {
                let observed = Self.mask(frame,dx: dx,dy: dy)
                for t in templates { scores[t.0] = max(scores[t.0] ?? 0,Self.dice(observed,t.1)) }
            }
        }
        let ranked = scores.sorted { $0.value > $1.value }
        let best = ranked.first
        let margin = (best?.value ?? 0) - (ranked.dropFirst().first?.value ?? 0)
        let accepted = (best?.value ?? 0) >= 0.88 && margin >= 0.035
        var ocr: Int?
        if evaluateOCR {
            if let result = try? text.number(frame, region: Self.digitRect, allowed: 0...10), result.1 >= 0.5 { ocr = result.0 }
        }
        let value = accepted ? best?.key : nil
        let legacyMask = Self.legacyMask(frame)
        let count = legacyMask.reduce(0) { $0+Int($1) }
        var legacy: Int?
        for t in templates {
            let other = t.2.reduce(0) { $0+Int($1) }
            let dot = zip(legacyMask,t.2).reduce(0) { $0+Int($1.0 & $1.1) }
            let cosine = count*other > 0 ? Double(dot)/sqrt(Double(count*other)) : 0
            if cosine >= 0.99 { legacy = t.0; break }
        }
        return EnergyReading(value: value, confidence: best?.value ?? 0,
                             method: accepted ? "white-glyph" : "unknown",
                             candidate: best?.key, margin: margin, bar: barCount(frame), ocr: ocr, legacy: legacy,
                             processedOCR: evaluateOCR ? processedOCR(frame) : nil)
    }
    private func processedOCR(_ frame: Frame) -> Int? {
        let mask = Self.mask(frame)
        let bytes = (0..<(256*256)).map { i in UInt8(mask[(i/256/4)*64+(i%256/4)] == 1 ? 0 : 255) }
        let provider = CGDataProvider(data: Data(bytes) as CFData)!
        guard let image = CGImage(width: 256,height: 256,bitsPerComponent: 8,bitsPerPixel: 8,bytesPerRow: 256,
                                  space: CGColorSpaceCreateDeviceGray(),bitmapInfo: CGBitmapInfo(rawValue: 0),
                                  provider: provider,decode: nil,shouldInterpolate: false,intent: .defaultIntent) else { return nil }
        let request = VNRecognizeTextRequest(); request.recognitionLanguages = ["en-US"]
        request.recognitionLevel = .accurate; request.usesLanguageCorrection = false
        guard (try? VNImageRequestHandler(cgImage: image).perform([request])) != nil else { return nil }
        for observation in request.results ?? [] {
            if let candidate = observation.topCandidates(1).first, candidate.confidence >= 0.5,
               let value = Int(candidate.string), (0...10).contains(value) { return value }
        }
        return nil
    }
    public func cost(_ frame: Frame, rect: CGRect) -> (Int,Double)? {
        let observed = Self.glyph(frame,rect: rect)
        let ranked = templates.filter { $0.0 > 0 }.map { ($0.0,Self.dice(observed,$0.1)) }.sorted { $0.1 > $1.1 }
        guard let best = ranked.first, best.1 >= 0.84,
              best.1-(ranked.dropFirst().first?.1 ?? 0) > 0.06 else { return nil }
        return best
    }
    public func barCount(_ frame: Frame) -> Int {
        var count = 0
        for i in 0..<10 {
            var filled = 0, total = 0
            for y in stride(from: 1861, through: 1879, by: 3) {
                for x in stride(from: 346+i*72, through: 366+i*72, by: 3) {
                    let (r,g,b) = frame.rgb(x,y)
                    if r > 130 && g > 75 && b < 200 && r > g*1.05 && r > b*1.4 { filled += 1 }
                    total += 1
                }
            }
            if Double(filled)/Double(total) > 0.95 { count += 1 } else { break }
        }
        return count
    }
}

public enum CardAvailability: String, Codable, Sendable { case ready, unaffordable, uncertain, empty }
public struct CardReading: Codable, Sendable {
    public let slot: Int
    public let cost: Int?
    public let availability: CardAvailability
    public let saturation: Double
    public let goldenBase: Double
    public let reason: String
    public var costSource = "unknown"
    public var center: CGPoint { CGPoint(x: 350+slot*200,y: 1690) }
    public var artwork: CGRect { CGRect(x: 280+slot*200,y: 1610,width: 140,height: 135) }
}

public final class CardRecognizer: @unchecked Sendable {
    private let text: TextRecognizer
    private let glyphs: EnergyRecognizer?
    public func cancel() { text.cancel() }
    public init(text: TextRecognizer = TextRecognizer(), glyphs: EnergyRecognizer? = nil) { self.text = text; self.glyphs = glyphs }
    public func read(_ frame: Frame, energy: Int?, evaluateOCR: Bool = false) throws -> [CardReading] {
        let glyphCosts = (0..<4).map { slot in
            glyphs?.cost(frame,rect: CGRect(x: 314+slot*200,y: 1760,width: 72,height: 65))?.0
        }
        let tokens = !evaluateOCR || glyphCosts.allSatisfy { $0 != nil } ? TextSnapshot(tokens: []) :
            try text.recognize(frame,region: CGRect(x: 270,y: 1755,width: 780,height: 75),numeric: true)
        return (0..<4).map { slot in
            let center = 350+slot*200
            let ocrCost = tokens.tokens.filter { abs($0.rect.midX-Double(center)) < 58 && $0.confidence >= 0.45 }
                .compactMap { token -> Int? in
                    let s = token.text.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard s.allSatisfy({ $0.isASCII && $0.isNumber }), let n = Int(s), (1...10).contains(n) else { return nil }
                    return n
                }.first
            let glyphCost = glyphCosts[slot]
            let cost = glyphCost ?? ocrCost
            var saturated = 0, bright = 0, samples = 0, gold = 0, baseSamples = 0
            for y in stride(from: 1610, to: 1745, by: 5) {
                for x in stride(from: center-70, to: center+70, by: 5) {
                    let (r,g,b) = frame.rgb(x,y), maxV = max(r,g,b), minV = min(r,g,b)
                    if maxV > 70 && (maxV-minV)/max(1,maxV) > 0.27 { saturated += 1 }
                    if maxV > 80 { bright += 1 }; samples += 1
                }
            }
            for y in stride(from: 1742, to: 1783, by: 3) {
                for x in stride(from: center-85, to: center+85, by: 3) where abs(x-center) > 42 {
                    let (r,g,b) = frame.rgb(x,y)
                    if r > 115 && g > 60 && r > b*1.55 && g > b*1.12 { gold += 1 }; baseSamples += 1
                }
            }
            let saturation = Double(saturated)/Double(samples), golden = Double(gold)/Double(baseSamples)
            let availability: CardAvailability
            let reason: String
            if cost == nil && Double(bright)/Double(samples) < 0.10 {
                availability = .empty; reason = "槽位为空或抽牌动画中"
            } else if let e = energy, let c = cost, e < c {
                availability = .unaffordable; reason = "能量 \(e) < 费用 \(c)"
            } else if let e = energy, e > 0, golden > 0.18 || saturation > 0.20 {
                availability = .ready; reason = cost == nil ? "底座/模型着色确认可用，费用未读出" : "能量与卡牌着色一致"
            } else {
                availability = .uncertain; reason = "缺少能量或可用状态证据"
            }
            return CardReading(slot: slot,cost: cost,availability: availability,saturation: saturation,goldenBase: golden,reason: reason,costSource: glyphCost != nil ? "glyph" : (ocrCost != nil ? "Vision" : "unknown"))
        }
    }
}

public struct DeploymentPolicy: Sendable {
    public private(set) var currentSlot = 0
    public init() {}
    public func choose(_ readings: [CardReading]) -> CardReading? {
        readings.first { $0.slot == currentSlot && $0.availability == .ready }
    }
    public mutating func didSendDrag(slot: Int) {
        guard slot == currentSlot else { return }
        currentSlot = (currentSlot+1)%4
    }
}
