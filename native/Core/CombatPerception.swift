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
    private let templates: [(Int,[UInt8])]
    private struct StoredTemplate: Codable { let value: Int; let digit: Data }
    public func cancel() { text.cancel() }
    public init(assets: URL, text: TextRecognizer = TextRecognizer()) {
        self.text = text
        if let data = try? Data(contentsOf: assets.appendingPathComponent("energy/model.json")),
           let stored = try? JSONDecoder().decode([StoredTemplate].self,from: data) {
            templates = stored.filter { $0.digit.count == 4096 }.map { ($0.value,Array($0.digit)) }
        } else {
            templates = (0...10).compactMap { n in
                guard let data = try? Data(contentsOf: assets.appendingPathComponent("energy/digits/\(n).png")),
                      let frame = try? Frame(data: data) else { return nil }
                return (n,Self.glyph(frame,rect: frame.bounds))
            }
        }
    }
    public func export(to url: URL) throws {
        guard templates.count == 11 else { throw EngineError.message("能量模板不完整") }
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(),withIntermediateDirectories: true)
        try JSONEncoder().encode(templates.map { StoredTemplate(value: $0.0,digit: Data($0.1)) }).write(to: url,options: .atomic)
    }
    private static func glyph(_ frame: Frame, rect: CGRect) -> [UInt8] {
        let rect = rect.intersection(frame.bounds).integral
        var points: [(Int,Int)] = []
        if !rect.isNull && !rect.isEmpty {
            for y in max(0,Int(rect.minY))..<min(frame.height,Int(rect.maxY)) {
                for x in max(0,Int(rect.minX))..<min(frame.width,Int(rect.maxX)) {
                    let (r,g,b) = frame.rgb(x,y)
                    if min(r,g,b) > 175 && max(r,g,b)-min(r,g,b) < 70 { points.append((x,y)) }
                }
            }
        }
        var result = [UInt8](repeating: 0,count: 64*64)
        guard points.count > 10 else { return result }
        let minX = points.map(\.0).min()!, maxX = points.map(\.0).max()!
        let minY = points.map(\.1).min()!, maxY = points.map(\.1).max()!
        let scale = min(52.0/Double(maxX-minX+1),56.0/Double(maxY-minY+1))
        let ox = (64-Double(maxX-minX+1)*scale)/2, oy = (64-Double(maxY-minY+1)*scale)/2
        let original = Set(points.map { $0.1*frame.width+$0.0 })
        for y in 0..<64 {
            for x in 0..<64 {
                let sx = minX+Int(floor((Double(x)-ox)/scale)), sy = minY+Int(floor((Double(y)-oy)/scale))
                if sx >= minX, sx <= maxX, sy >= minY, sy <= maxY,
                   original.contains(sy*frame.width+sx) { result[y*64+x] = 1 }
            }
        }
        return result
    }
    private static func dice(_ a: [UInt8], _ b: [UInt8]) -> Double {
        var intersection = 0, count = 0
        for i in a.indices { intersection += Int(a[i]&b[i]); count += Int(a[i])+Int(b[i]) }
        return count > 20 ? 2*Double(intersection)/Double(count) : 0
    }
    public func classify(_ frame: Frame, rect: CGRect) -> (value: Int?, confidence: Double, margin: Double) {
        let observed = Self.glyph(frame,rect: rect)
        let ranked = templates.map { ($0.0,Self.dice(observed,$0.1)) }.sorted { $0.1 > $1.1 }
        let best = ranked.first, score = best?.1 ?? 0
        let margin = score-(ranked.dropFirst().first?.1 ?? 0)
        return (score >= 0.85 && margin >= 0.035 ? best?.0 : nil,score,margin)
    }
    public func read(_ frame: Frame, evaluateOCR: Bool = false) -> EnergyReading {
        guard let hud = frame.combatHUD else {
            return EnergyReading(value: nil,confidence: 0,method: "hud-not-found",candidate: nil,margin: 0,bar: 0,ocr: nil,legacy: nil)
        }
        let result = classify(frame,rect: hud.energyBounds)
        let ocr = evaluateOCR ? try? text.number(frame,region: hud.energyBounds,allowed: 0...10)?.0 : nil
        return EnergyReading(value: result.value,confidence: result.confidence,
            method: result.value == nil ? "unknown" : "located-glyph",candidate: result.value,
            margin: result.margin,bar: barCount(frame),ocr: ocr,legacy: nil)
    }
    public func cost(_ frame: Frame, rect: CGRect) -> (Int,Double)? {
        let reading = classify(frame,rect: rect)
        guard let value = reading.value, value > 0 else { return nil }
        return (value,reading.confidence)
    }
    public func barCount(_ frame: Frame) -> Int {
        guard let hud = frame.combatHUD else { return 0 }
        let e = hud.energyBounds
        let region = CGRect(x: e.maxX,y: e.minY,width: frame.contentBounds.maxX-e.maxX,height: e.height)
        return min(10,PixelComponents.find(frame,region: region,step: max(1,Int(e.height/25))) { r,g,b in
            r > 130 && g > 75 && b < 200 && r > g*1.05 && r > b*1.4
        }.filter { $0.rect.width > e.height*0.25 && $0.rect.height > e.height*0.25 }.count)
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
    public var center: CGPoint = .zero
    public var artwork: CGRect = .zero
}

public final class CardRecognizer: @unchecked Sendable {
    private let text: TextRecognizer
    private let glyphs: EnergyRecognizer?
    public func cancel() { text.cancel() }
    public init(text: TextRecognizer = TextRecognizer(), glyphs: EnergyRecognizer? = nil) { self.text = text; self.glyphs = glyphs }
    public func read(_ frame: Frame, energy: Int?, evaluateOCR: Bool = false) throws -> [CardReading] {
        guard let hud = frame.combatHUD else { return [] }
        return try hud.slots.enumerated().map { slot,geometry in
            let glyph = glyphs?.cost(frame,rect: geometry.costBounds)
            let ocr = evaluateOCR && glyph == nil ? try text.number(frame,region: geometry.costBounds,allowed: 1...10)?.0 : nil
            let cost = glyph?.0 ?? ocr
            var saturated = 0, bright = 0, samples = 0, gold = 0, baseSamples = 0
            let art = geometry.artwork, base = geometry.base
            for y in stride(from: Int(art.minY),to: Int(art.maxY),by: max(1,Int(art.height/25))) {
                for x in stride(from: Int(art.minX),to: Int(art.maxX),by: max(1,Int(art.width/25))) {
                    let (r,g,b) = frame.rgb(x,y), maxV = max(r,g,b), minV = min(r,g,b)
                    if maxV > 70 && (maxV-minV)/max(1,maxV) > 0.27 { saturated += 1 }
                    if maxV > 80 { bright += 1 }; samples += 1
                }
            }
            for y in stride(from: Int(base.minY),to: Int(base.maxY),by: max(1,Int(base.height/12))) {
                for x in stride(from: Int(base.minX),to: Int(base.maxX),by: max(1,Int(base.width/30))) where abs(Double(x)-base.midX) > base.width*0.25 {
                    let (r,g,b) = frame.rgb(x,y)
                    if r > 115 && g > 60 && r > b*1.55 && g > b*1.12 { gold += 1 }; baseSamples += 1
                }
            }
            let saturation = Double(saturated)/Double(max(1,samples)), golden = Double(gold)/Double(max(1,baseSamples))
            let availability: CardAvailability, reason: String
            if cost == nil && Double(bright)/Double(max(1,samples)) < 0.10 {
                availability = .empty; reason = "槽位为空或抽牌动画中"
            } else if let e = energy, let c = cost, e < c {
                availability = .unaffordable; reason = "能量 \(e) < 费用 \(c)"
            } else if let e = energy, e > 0, cost != nil, golden > 0.12 || saturation > 0.10 {
                availability = .ready; reason = "能量与实际卡牌着色一致"
            } else {
                availability = .uncertain; reason = "缺少费用、能量或可用状态证据"
            }
            return CardReading(slot: slot,cost: cost,availability: availability,saturation: saturation,goldenBase: golden,
                reason: reason,costSource: glyph != nil ? "glyph" : (ocr != nil ? "Vision" : "unknown"),center: geometry.center,artwork: art)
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
