import Foundation

/// Limits count only settlements observed during this engine instance.
public struct RunLimits: Sendable {
    public let battles: Int?
    public let wins: Int?
    public init(battles: Int? = nil, wins: Int? = nil) {
        self.battles = battles; self.wins = wins
    }
    public func reached(_ statistics: RunStatistics) -> Bool {
        (battles.map { statistics.total >= $0 } ?? false) ||
        (wins.map { statistics.wins >= $0 } ?? false)
    }
}
