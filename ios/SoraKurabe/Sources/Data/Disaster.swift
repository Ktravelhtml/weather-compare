import Foundation

public struct QuakeItem: Identifiable, Sendable, Hashable {
    public let id: String
    public let timeText: String
    public let epicenter: String
    public let maxIntensity: String
    public let magnitude: String
}

public struct PrefWarning: Identifiable, Sendable, Hashable {
    public var id: String { areaName }
    public let areaName: String
    public let alerts: [WeatherAlert]
    public let maxLevel: Int
}

public struct DisasterBundle: Sendable, Hashable {
    public let quakes: [QuakeItem]
    public let warnings: [PrefWarning]
    public let fetchedAt: Date
}

actor DisasterCache {
    static let shared = DisasterCache()
    static let ttl: TimeInterval = 5 * 60

    private var cached: DisasterBundle? = nil
    private var areaJSON: [String: Any]? = nil

    func getValid() -> DisasterBundle? {
        guard let c = cached, Date().timeIntervalSince(c.fetchedAt) < Self.ttl else { return nil }
        return c
    }

    func set(_ bundle: DisasterBundle) {
        cached = bundle
    }

    func getAreaJSON() async -> [String: Any]? {
        if let a = areaJSON { return a }
        guard let url = URL(string: "https://www.jma.go.jp/bosai/common/const/area.json"),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        areaJSON = obj
        return obj
    }
}

public enum DisasterRepository {
    public static let ttlSeconds: TimeInterval = 5 * 60
    public static let yahooQuakeURL = "https://typhoon.yahoo.co.jp/weather/jp/earthquake/list/"
    public static let yahooWarnURL = "https://typhoon.yahoo.co.jp/weather/jp/warn/"

    public static func load(force: Bool = false) async -> DisasterBundle {
        if !force, let hit = await DisasterCache.shared.getValid() {
            return hit
        }
        async let q = fetchQuakes()
        async let w = fetchWarnings()
        let (quakes, warnings) = await (q, w)
        let bundle = DisasterBundle(quakes: quakes, warnings: warnings, fetchedAt: Date())
        await DisasterCache.shared.set(bundle)
        return bundle
    }

    private static func fetchQuakes() async -> [QuakeItem] {
        guard let url = URL(string: "https://www.jma.go.jp/bosai/quake/data/list.json"),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }

        let isoFmt = ISO8601DateFormatter()
        isoFmt.formatOptions = [.withInternetDateTime]

        var out: [QuakeItem] = []
        var seen = Set<String>()
        for (idx, o) in arr.prefix(40).enumerated() {
            let eid = (o["eid"] as? String)?.trimmingCharacters(in: .whitespaces) ?? ""
            let ctt = (o["ctt"] as? String) ?? ""
            let key = eid.isEmpty ? ctt : eid
            if !key.isEmpty && seen.contains(key) { continue }
            let epi = ((o["anm"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
            let maxi = ((o["maxi"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
            if epi.isEmpty && maxi.isEmpty { continue }
            if !key.isEmpty { seen.insert(key) }
            let mag = ((o["mag"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
            let atRaw = (o["at"] as? String) ?? ""
            let timeText: String
            if let dt = isoFmt.date(from: atRaw) {
                let c = JST.calendar.dateComponents([.month, .day, .hour, .minute], from: dt)
                timeText = "\(c.month ?? 0)/\(c.day ?? 0) \(c.hour ?? 0):" + String(format: "%02d", c.minute ?? 0)
            } else {
                timeText = String(atRaw.prefix(16))
            }
            out.append(QuakeItem(
                id: key.isEmpty ? "\(idx)" : key,
                timeText: timeText,
                epicenter: epi.isEmpty ? "震源調査中" : epi,
                maxIntensity: maxi.isEmpty ? "—" : maxi,
                magnitude: mag.isEmpty ? "—" : mag
            ))
            if out.count >= 12 { break }
        }
        return out
    }

    private static func fetchWarnings() async -> [PrefWarning] {
        guard let area = await DisasterCache.shared.getAreaJSON(),
              let url = URL(string: "https://www.jma.go.jp/bosai/warning/data/warning/map.json"),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }

        let c10 = area["class10s"] as? [String: [String: Any]] ?? [:]
        let offices = area["offices"] as? [String: [String: Any]] ?? [:]

        var byArea: [String: Set<WeatherAlert>] = [:]
        for o in arr {
            guard let types = o["areaTypes"] as? [[String: Any]],
                  let areas = types.first?["areas"] as? [[String: Any]] else { continue }
            for a in areas {
                guard let code = a["code"] as? String else { continue }
                let parent = c10[code]?["parent"] as? String ?? ""
                let name = (offices[parent]?["name"] as? String)
                    ?? (c10[code]?["name"] as? String)
                    ?? ""
                if name.isEmpty { continue }
                guard let ws = a["warnings"] as? [[String: Any]] else { continue }
                for w in ws {
                    let status = (w["status"] as? String) ?? ""
                    if status.isEmpty || status == "解除" || status == "発表警報・注意報はなし" { continue }
                    if let wcode = w["code"] as? String, let alert = AlertCodes.of(wcode) {
                        byArea[name, default: []].insert(alert)
                    }
                }
            }
        }

        return byArea.map { (name, set) in
            let sorted = set.sorted { $0.level > $1.level }
            return PrefWarning(areaName: name, alerts: sorted, maxLevel: sorted.first?.level ?? 2)
        }.sorted {
            if $0.maxLevel != $1.maxLevel { return $0.maxLevel > $1.maxLevel }
            return $0.alerts.count > $1.alerts.count
        }
    }
}
