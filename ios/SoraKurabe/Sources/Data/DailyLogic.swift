import Foundation

// MARK: - Umbrella Verdict (12 hours)

public enum UmbrellaLevel: Int, CaseIterable, Sendable {
    case need = 0
    case fold = 1
    case none = 2

    public var label: String {
        switch self {
        case .need: return "傘が必要"
        case .fold: return "折りたたみ傘"
        case .none: return "傘なしでOK"
        }
    }
}

public struct UmbrellaVerdict: Sendable {
    public let level: UmbrellaLevel
    public let from: SimpleDateTime?
    public let maxMm: Double?
    public let maxPop: Int?
}

public enum UmbrellaLogic {
    public static let hours = 12

    public static func judge(points: [HourPoint], now: SimpleDateTime, hours: Int = hours) -> UmbrellaVerdict? {
        let from = now.truncatedToHour()
        let end = from.addingHours(hours)
        let window = points.filter { $0.time >= from && $0.time < end }
        if window.isEmpty { return nil }

        func need(_ p: HourPoint) -> Bool {
            (p.rainMm ?? 0) >= 1.0 || (p.pop ?? 0) >= 50
        }
        func fold(_ p: HourPoint) -> Bool {
            (p.rainMm ?? 0) >= 0.3 || (p.pop ?? 0) >= 30 ||
                (p.rainMm == nil && (p.weather.contains("雨") || p.weather.contains("雪")))
        }

        let level: UmbrellaLevel
        if window.contains(where: need) {
            level = .need
        } else if window.contains(where: fold) {
            level = .fold
        } else {
            level = .none
        }
        let start = window.first(where: { need($0) || fold($0) })?.time
        return UmbrellaVerdict(
            level: level,
            from: start,
            maxMm: window.compactMap(\.rainMm).max(),
            maxPop: window.compactMap(\.pop).max()
        )
    }

    public static func consensus(_ verdicts: [UmbrellaVerdict]) -> UmbrellaLevel? {
        if verdicts.isEmpty { return nil }
        var counts: [UmbrellaLevel: Int] = [:]
        for v in verdicts { counts[v.level, default: 0] += 1 }
        // 多い判定を優先。同数なら慎重な方（need < fold < none → rawValue が小さい方）
        return UmbrellaLevel.allCases
            .filter { (counts[$0] ?? 0) > 0 }
            .max { a, b in
                let ca = counts[a] ?? 0
                let cb = counts[b] ?? 0
                if ca != cb { return ca < cb }
                return a.rawValue > b.rawValue
            }
    }
}

// MARK: - Laundry Simulation & Weathernews Official Wash API

public enum WashKind: String, CaseIterable, Identifiable, Sendable {
    case thin
    case normal
    case thick

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .thin: return "薄手"
        case .normal: return "普通"
        case .thick: return "厚手"
        }
    }

    public var wnType: String {
        switch self {
        case .thin: return "a"
        case .normal: return "b"
        case .thick: return "c"
        }
    }

    public var demand: Double {
        switch self {
        case .thin: return 0.25
        case .normal: return 0.5
        case .thick: return 1.0
        }
    }
}

public enum DryResult: Sendable {
    case dry(at: SimpleDateTime, rainRisk: Bool = false)
    case rain(at: SimpleDateTime, percent: Int)
    case notDry(percent: Int, until: SimpleDateTime, laterDry: SimpleDateTime? = nil, laterRain: SimpleDateTime? = nil, rainRisk: Bool = false)
}

public enum LaundryLogic {
    public static let keepHours = 36
    private static let k = 2.5

    public static func vpd(temp: Double, humidity: Int) -> Double {
        let es = 6.112 * exp(17.67 * temp / (temp + 243.5))
        let h = max(0, min(100, humidity))
        return max(0.0, es * (1.0 - Double(h) / 100.0))
    }

    public static func rate(of point: HourPoint, humidity: Int, kind: WashKind = .normal) -> Double {
        guard let t = point.temp else { return 0.0 }
        return k * vpd(temp: t, humidity: humidity) / kind.demand
    }

    public static func isRain(_ point: HourPoint) -> Bool {
        if let mm = point.rainMm { return mm >= 0.5 }
        return point.weather.contains("雨") || point.weather.contains("雪")
    }

    public static func limitOf(start: SimpleDateTime, sunOf: (SimpleDate) -> SunTimes) -> SimpleDateTime {
        let s0 = start.truncatedToHour()
        let fallback = s0.addingHours(12)
        if let set = sunOf(s0.date).set {
            let setAt = SimpleDateTime(date: s0.date, hour: set.hour, minute: set.minute)
            if setAt > s0.addingHours(1) {
                return min(fallback, setAt.addingHours(1))
            }
        }
        return fallback
    }

    public static func simulate(
        points: [HourPoint],
        start: SimpleDateTime,
        sunOf: (SimpleDate) -> SunTimes,
        kind: WashKind = .normal,
        humidityAt: (SimpleDateTime) -> Int? = { _ in nil }
    ) -> DryResult? {
        let byTime = Dictionary(uniqueKeysWithValues: points.map { ($0.time, $0) })
        let s0 = start.truncatedToHour()
        let limit = limitOf(start: s0, sunOf: sunOf)

        var progress = 0.0
        var t = s0
        var used = 0
        var atLimit: (Int, SimpleDateTime)? = nil
        let hardEnd = s0.addingHours(keepHours)

        while t < hardEnd {
            if atLimit == nil && t >= limit {
                atLimit = (max(0, min(99, Int(progress.rounded()))), t)
            }
            guard let p = byTime[t] else { break }
            if isRain(p) {
                if let (pct, until) = atLimit {
                    return .notDry(percent: pct, until: until, laterRain: t)
                }
                return .rain(at: t, percent: max(0, min(99, Int(progress.rounded()))))
            }
            guard let hum = p.humidity ?? humidityAt(t) else { return nil }
            let r = rate(of: p, humidity: hum, kind: kind)
            if r > 0 && progress + r >= 100.0 {
                let mins = max(0, min(60, Int(((100.0 - progress) / r * 60.0).rounded())))
                let at = t.addingMinutes(mins)
                if let (pct, until) = atLimit {
                    return .notDry(percent: pct, until: until, laterDry: at)
                }
                return .dry(at: at)
            }
            progress += r
            used += 1
            t = t.addingHours(1)
        }
        if used == 0 { return nil }
        let (pct, until) = atLimit ?? (max(0, min(99, Int(progress.rounded()))), t)
        return .notDry(percent: pct, until: until)
    }
}

public struct WashPlan: Sendable {
    public struct Slot: Sendable {
        public let dryAt: SimpleDateTime?
        public let status: String
    }

    public let kind: WashKind
    public let slots: [SimpleDateTime: Slot]
    public let humidity: [SimpleDateTime: Int]
    public let fetchedAt: Date

    public func resultAt(start: SimpleDateTime, limit: SimpleDateTime) -> DryResult? {
        let slot: Slot?
        if let exact = slots[start] {
            slot = exact
        } else {
            let upper = start.addingHours(1)
            slot = slots
                .filter { $0.key >= start && $0.key < upper }
                .min(by: { $0.key < $1.key })?.value
        }
        guard let slot else { return nil }
        if slot.status == "rain_danger" || slot.dryAt == nil {
            return .rain(at: start, percent: 0)
        }
        let dryAt = slot.dryAt!
        let risk = slot.status != "dry"
        if dryAt <= limit {
            return .dry(at: dryAt, rainRisk: risk)
        }
        let total = max(1, start.minutesUntil(dryAt))
        let done = max(0, start.minutesUntil(limit))
        let pct = max(0, min(99, done * 100 / total))
        return .notDry(percent: pct, until: limit, laterDry: dryAt, rainRisk: risk)
    }
}

public actor WashRepository {
    public static let shared = WashRepository()
    private static let ttl: TimeInterval = 15 * 60
    private var cache: [String: WashPlan] = [:]

    public func load(lat: Double, lon: Double, kind: WashKind) async throws -> WashPlan {
        let url = String(
            format: "https://aplapi.weathernews.jp/lba/washing/pinpoint/?wash_type=%@&lat=%.2f&lon=%.2f&menu_type=all",
            kind.wnType, lat, lon
        )
        if let existing = cache[url], Date().timeIntervalSince(existing.fetchedAt) < Self.ttl {
            return existing
        }
        let (data, _) = try await HTTPClient.fetchBytes(url: url)
        let plan = try Self.parse(data: data, kind: kind)
        cache[url] = plan
        return plan
    }

    public static func parse(data: Data, kind: WashKind) throws -> WashPlan {
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let r = root["result"] as? [String: Any] else {
            throw NetworkError.message("洗濯データがありません")
        }

        var humidity: [SimpleDateTime: Int] = [:]
        if let hourly = r["hourly"] as? [[String: Any]] {
            for o in hourly {
                if let t = o["time"] as? Double, let h = o["rhum"] as? Int {
                    humidity[SimpleDateTime(from: Date(timeIntervalSince1970: t))] = h
                }
            }
        }

        var slots: [SimpleDateTime: WashPlan.Slot] = [:]
        if let planner = r["planner"] as? [String: Any],
           let d = planner["data"] as? [String: Any],
           let ts = d["time_series"] as? [[String: Any]] {
            for o in ts {
                guard let t = o["time"] as? Double else { continue }
                let dry: SimpleDateTime? = (o["drying_time"] as? Double).map { SimpleDateTime(from: Date(timeIntervalSince1970: $0)) }
                let status = o["status"] as? String ?? ""
                slots[SimpleDateTime(from: Date(timeIntervalSince1970: t))] = WashPlan.Slot(dryAt: dry, status: status)
            }
        }

        if slots.isEmpty {
            throw NetworkError.message("洗濯データがありません")
        }
        return WashPlan(kind: kind, slots: slots, humidity: humidity, fetchedAt: Date())
    }
}
