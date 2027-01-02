import Foundation

public struct QuakeItem: Identifiable, Sendable, Hashable {
    public let id: String
    public let timeText: String
    public let epicenter: String
    public let maxIntensity: String
    public let magnitude: String
    public let lat: Double?
    public let lon: Double?
    public let depthKm: Int?
    public let jsonFile: String?
}

public struct QuakeCityIntensity: Identifiable, Sendable, Hashable {
    public var id: String { "\(name)_\(maxInt)" }
    public let name: String
    public let maxInt: String
}

public struct QuakePrefIntensity: Identifiable, Sendable, Hashable {
    public var id: String { prefName }
    public let prefName: String
    public let maxInt: String
    public let cities: [QuakeCityIntensity]
}

public struct QuakeDetail: Sendable, Hashable {
    public let tsunamiText: String?
    public let areaIntensities: [String: String] // class10s code -> maxInt
    public let prefIntensities: [QuakePrefIntensity]
}

public struct Class10Warning: Sendable, Hashable {
    public let code: String
    public let areaName: String
    public let prefName: String
    public let alerts: [WeatherAlert]
    public let maxLevel: Int
}

public struct PrefWarning: Identifiable, Sendable, Hashable {
    public var id: String { areaName }
    public let areaName: String
    public let alerts: [WeatherAlert]
    public let maxLevel: Int
    public let lat: Double?
    public let lon: Double?
    public let class10Codes: [String]
}

public struct GeoPoint: Sendable, Hashable {
    public let lon: Double
    public let lat: Double
}

public struct JmaRegionPoly: Identifiable, Sendable, Hashable {
    public var id: String { code }
    public let code: String
    public let name: String
    public let rings: [[GeoPoint]]
    public let centerLat: Double
    public let centerLon: Double
}

public struct TsunamiItem: Identifiable, Sendable, Hashable {
    public let id: String
    public let title: String       // 大津波警報 / 津波警報 / 津波注意報 / 津波予報
    public let status: String      // 発表 / 解除
    public let epicenter: String
    public let magnitude: String
    public let timeText: String
    public let kinds: [String]
    public let level: Int          // 4=大津波警報, 3=津波警報, 2=津波注意報, 1=津波予報, 0=解除
    public let isActive: Bool
}

public struct DisasterBundle: Sendable, Hashable {
    public let quakes: [QuakeItem]
    public let warnings: [PrefWarning]
    public let warningsByClass10: [String: Class10Warning]
    public let tsunamis: [TsunamiItem]
    public let fetchedAt: Date

    public init(
        quakes: [QuakeItem],
        warnings: [PrefWarning],
        warningsByClass10: [String: Class10Warning],
        tsunamis: [TsunamiItem] = [],
        fetchedAt: Date
    ) {
        self.quakes = quakes
        self.warnings = warnings
        self.warningsByClass10 = warningsByClass10
        self.tsunamis = tsunamis
        self.fetchedAt = fetchedAt
    }
}

actor DisasterCache {
    static let shared = DisasterCache()
    static let ttl: TimeInterval = 5 * 60

    private var cached: DisasterBundle? = nil
    private var areaData: Data? = nil
    private var geoPolys: [JmaRegionPoly]? = nil
    private var quakeDetails: [String: QuakeDetail] = [:]

    func getValid() -> DisasterBundle? {
        guard let c = cached, Date().timeIntervalSince(c.fetchedAt) < Self.ttl else { return nil }
        return c
    }

    func set(_ bundle: DisasterBundle) {
        cached = bundle
    }

    func getAreaData() async -> Data? {
        if let d = areaData { return d }
        guard let url = URL(string: "https://www.jma.go.jp/bosai/common/const/area.json"),
              let (data, _) = try? await URLSession.shared.data(from: url) else { return nil }
        areaData = data
        return data
    }

    func getPolys() -> [JmaRegionPoly]? { geoPolys }
    func setPolys(_ p: [JmaRegionPoly]) { geoPolys = p }

    func getQuakeDetail(_ key: String) -> QuakeDetail? { quakeDetails[key] }
    func setQuakeDetail(_ key: String, _ d: QuakeDetail) { quakeDetails[key] = d }
}

public enum DisasterRepository {
    public static let ttlSeconds: TimeInterval = 5 * 60
    public static let yahooQuakeURL = "https://typhoon.yahoo.co.jp/weather/jp/earthquake/list/"
    public static let yahooWarnURL = "https://typhoon.yahoo.co.jp/weather/jp/warn/"
    public static let jmaWarnMapURL = "https://www.jma.go.jp/bosai/map.html#5/36.0/137.5/&elem=all&contents=warning"

    public static func load(force: Bool = false) async -> DisasterBundle {
        if !force, let hit = await DisasterCache.shared.getValid() {
            return hit
        }
        async let q = fetchQuakes()
        async let w = fetchWarnings()
        async let t = fetchTsunamis()
        let (quakes, warnPair, tsunamis) = await (q, w, t)
        let bundle = DisasterBundle(
            quakes: quakes,
            warnings: warnPair.0,
            warningsByClass10: warnPair.1,
            tsunamis: tsunamis,
            fetchedAt: Date()
        )
        await DisasterCache.shared.set(bundle)
        return bundle
    }

    public static func distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double) -> Int {
        let r = 6371.0
        let dLat = (lat2 - lat1) * .pi / 180.0
        let dLon = (lon2 - lon1) * .pi / 180.0
        let a = sin(dLat / 2) * sin(dLat / 2)
            + cos(lat1 * .pi / 180.0) * cos(lat2 * .pi / 180.0) * sin(dLon / 2) * sin(dLon / 2)
        return Int((r * 2.0 * atan2(sqrt(a), sqrt(max(0, 1.0 - a)))).rounded())
    }

    public static func loadRegionPolygons() async -> [JmaRegionPoly] {
        if let hit = await DisasterCache.shared.getPolys() { return hit }
        guard let url = URL(string: "https://www.jma.go.jp/bosai/common/const/geojson/class10s.json"),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let features = root["features"] as? [[String: Any]] else { return [] }

        var out: [JmaRegionPoly] = []
        out.reserveCapacity(features.count)

        for f in features {
            guard let props = f["properties"] as? [String: Any],
                  let code = props["code"] as? String,
                  let name = props["name"] as? String,
                  let geom = f["geometry"] as? [String: Any],
                  let gtype = geom["type"] as? String else { continue }

            var rings: [[GeoPoint]] = []
            var minLat = Double.greatestFiniteMagnitude
            var maxLat = -Double.greatestFiniteMagnitude
            var minLon = Double.greatestFiniteMagnitude
            var maxLon = -Double.greatestFiniteMagnitude

            func addRing(_ arr: [[Double]]) {
                var pts: [GeoPoint] = []
                pts.reserveCapacity(arr.count)
                for p in arr {
                    guard p.count >= 2 else { continue }
                    let lon = p[0], lat = p[1]
                    pts.append(GeoPoint(lon: lon, lat: lat))
                    if lat < minLat { minLat = lat }
                    if lat > maxLat { maxLat = lat }
                    if lon < minLon { minLon = lon }
                    if lon > maxLon { maxLon = lon }
                }
                if pts.count >= 3 { rings.append(pts) }
            }

            if gtype == "MultiPolygon", let coords = geom["coordinates"] as? [[[[Double]]]] {
                for poly in coords {
                    if let outer = poly.first { addRing(outer) }
                }
            } else if gtype == "Polygon", let coords = geom["coordinates"] as? [[[Double]]] {
                if let outer = coords.first { addRing(outer) }
            }

            if !rings.isEmpty && minLat < maxLat {
                out.append(JmaRegionPoly(
                    code: code,
                    name: name,
                    rings: rings,
                    centerLat: (minLat + maxLat) / 2.0,
                    centerLon: (minLon + maxLon) / 2.0
                ))
            }
        }
        await DisasterCache.shared.setPolys(out)
        return out
    }

    public static func loadQuakeDetail(jsonFile: String) async -> QuakeDetail? {
        if let hit = await DisasterCache.shared.getQuakeDetail(jsonFile) { return hit }
        guard let areaBytes = await DisasterCache.shared.getAreaData(),
              let area = try? JSONSerialization.jsonObject(with: areaBytes) as? [String: Any],
              let url = URL(string: "https://www.jma.go.jp/bosai/quake/data/\(jsonFile)"),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let body = root["Body"] as? [String: Any] else { return nil }

        let c20 = area["class20s"] as? [String: [String: Any]] ?? [:]
        let c15 = area["class15s"] as? [String: [String: Any]] ?? [:]
        let c10 = area["class10s"] as? [String: [String: Any]] ?? [:]

        let tsunami = ((body["Comments"] as? [String: Any])?["ForecastComment"] as? [String: Any])?["Text"] as? String
        let tsunamiClean = tsunami?.trimmingCharacters(in: .whitespacesAndNewlines)

        let obs = (body["Intensity"] as? [String: Any])?["Observation"] as? [String: Any]
        let prefs = obs?["Pref"] as? [[String: Any]] ?? []

        var areaMax: [String: String] = [:]
        var prefList: [QuakePrefIntensity] = []

        func updateMax(_ code: String, _ intensity: String) {
            if let prev = areaMax[code], intensityRank(prev) >= intensityRank(intensity) { return }
            areaMax[code] = intensity
        }

        var nameToC10: [String: String] = [:]
        for (k, v) in c10 {
            if let n = v["name"] as? String, !n.isEmpty { nameToC10[n] = k }
        }

        for pObj in prefs {
            let prefName = (pObj["Name"] as? String) ?? ""
            let prefMax = (pObj["MaxInt"] as? String) ?? ""
            let areasArr = pObj["Area"] as? [[String: Any]] ?? []
            var citiesOut: [QuakeCityIntensity] = []

            for aObj in areasArr {
                let areaName = (aObj["Name"] as? String) ?? ""
                let areaInt = (aObj["MaxInt"] as? String) ?? ""
                let citiesArr = aObj["City"] as? [[String: Any]] ?? []
                var matched = false

                for ciObj in citiesArr {
                    let ciName = (ciObj["Name"] as? String) ?? ""
                    let ciCode = (ciObj["Code"] as? String) ?? ""
                    let ciInt = ((ciObj["MaxInt"] as? String) ?? "").isEmpty ? areaInt : ((ciObj["MaxInt"] as? String) ?? areaInt)
                    if !ciName.isEmpty {
                        citiesOut.append(QuakeCityIntensity(name: ciName, maxInt: ciInt))
                    }
                    if let p15 = c20[ciCode]?["parent"] as? String,
                       let p10 = c15[p15]?["parent"] as? String,
                       !p10.isEmpty {
                        updateMax(p10, ciInt)
                        matched = true
                    }
                }

                if !matched && !areaName.isEmpty {
                    if let hit = nameToC10.first(where: { (kName, _) in
                        let stripped = kName.replacingOccurrences(of: "地方", with: "")
                        return areaName.contains(stripped) || kName.contains(areaName)
                    }) {
                        updateMax(hit.value, areaInt)
                    }
                }
            }

            if !prefName.isEmpty {
                prefList.append(QuakePrefIntensity(
                    prefName: prefName,
                    maxInt: prefMax,
                    cities: citiesOut.sorted { intensityRank($0.maxInt) > intensityRank($1.maxInt) }
                ))
            }
        }

        let detail = QuakeDetail(
            tsunamiText: tsunamiClean?.isEmpty == true ? nil : tsunamiClean,
            areaIntensities: areaMax,
            prefIntensities: prefList.sorted { intensityRank($0.maxInt) > intensityRank($1.maxInt) }
        )
        await DisasterCache.shared.setQuakeDetail(jsonFile, detail)
        return detail
    }

    public static func intensityRank(_ s: String) -> Int {
        switch s {
        case "7": return 9
        case "6+", "6強": return 8
        case "6-", "6弱": return 7
        case "5+", "5強": return 6
        case "5-", "5弱": return 5
        case "4": return 4
        case "3": return 3
        case "2": return 2
        case "1": return 1
        default: return 0
        }
    }

    public static func formatIntensityLabel(_ s: String) -> String {
        switch s {
        case "5-": return "5弱"
        case "5+": return "5強"
        case "6-": return "6弱"
        case "6+": return "6強"
        default: return s
        }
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
            let cod = (o["cod"] as? String) ?? ""
            let parsedCod = parseIso6709(cod)
            let jf = ((o["json"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
            out.append(QuakeItem(
                id: key.isEmpty ? "\(idx)" : key,
                timeText: timeText,
                epicenter: epi.isEmpty ? "震源調査中" : epi,
                maxIntensity: formatIntensityLabel(maxi.isEmpty ? "—" : maxi),
                magnitude: mag.isEmpty ? "—" : mag,
                lat: parsedCod.lat,
                lon: parsedCod.lon,
                depthKm: parsedCod.depthKm,
                jsonFile: jf.isEmpty ? nil : jf
            ))
            if out.count >= 15 { break }
        }
        return out
    }

    private static func parseIso6709(_ cod: String) -> (lat: Double?, lon: Double?, depthKm: Int?) {
        let pattern = #"^([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)(?:([+-]\d+))?"#
        guard let re = try? NSRegularExpression(pattern: pattern),
              let m = re.firstMatch(in: cod, range: NSRange(cod.startIndex..., in: cod)) else {
            return (nil, nil, nil)
        }
        func group(_ i: Int) -> String? {
            let r = m.range(at: i)
            guard r.location != NSNotFound, let sr = Range(r, in: cod) else { return nil }
            return String(cod[sr])
        }
        let lat = group(1).flatMap(Double.init)
        let lon = group(2).flatMap(Double.init)
        let depthM = group(3).flatMap(Int.init)
        let depthKm = depthM.map { abs($0) / 1000 }
        return (lat, lon, depthKm)
    }

    private static func fetchWarnings() async -> ([PrefWarning], [String: Class10Warning]) {
        guard let areaBytes = await DisasterCache.shared.getAreaData(),
              let area = try? JSONSerialization.jsonObject(with: areaBytes) as? [String: Any],
              let url = URL(string: "https://www.jma.go.jp/bosai/warning/data/warning/map.json"),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return ([], [:]) }

        let c10 = area["class10s"] as? [String: [String: Any]] ?? [:]
        let offices = area["offices"] as? [String: [String: Any]] ?? [:]

        var byPref: [String: Set<WeatherAlert>] = [:]
        var prefCodes: [String: Set<String>] = [:]
        var byC10Alerts: [String: Set<WeatherAlert>] = [:]
        var byC10Names: [String: (String, String)] = [:]

        for o in arr {
            guard let types = o["areaTypes"] as? [[String: Any]],
                  let areas = types.first?["areas"] as? [[String: Any]] else { continue }
            for a in areas {
                guard let code = a["code"] as? String else { continue }
                let areaName = (c10[code]?["name"] as? String) ?? ""
                let parent = c10[code]?["parent"] as? String ?? ""
                let prefName = (offices[parent]?["name"] as? String) ?? areaName
                if prefName.isEmpty { continue }
                guard let ws = a["warnings"] as? [[String: Any]] else { continue }
                for w in ws {
                    let status = (w["status"] as? String) ?? ""
                    if status.isEmpty || status == "解除" || status == "発表警報・注意報はなし" { continue }
                    if let wcode = w["code"] as? String, let alert = AlertCodes.of(wcode) {
                        byPref[prefName, default: []].insert(alert)
                        prefCodes[prefName, default: []].insert(code)
                        byC10Alerts[code, default: []].insert(alert)
                        byC10Names[code] = (areaName.isEmpty ? prefName : areaName, prefName)
                    }
                }
            }
        }

        var c10Map: [String: Class10Warning] = [:]
        for (code, set) in byC10Alerts {
            let sorted = set.sorted { $0.level > $1.level }
            let names = byC10Names[code] ?? ("", "")
            c10Map[code] = Class10Warning(
                code: code,
                areaName: names.0,
                prefName: names.1,
                alerts: sorted,
                maxLevel: sorted.first?.level ?? 2
            )
        }

        let prefList = byPref.map { (name, set) in
            let sorted = set.sorted { $0.level > $1.level }
            let coord = regionCoord(for: name)
            return PrefWarning(
                areaName: name,
                alerts: sorted,
                maxLevel: sorted.first?.level ?? 2,
                lat: coord?.0,
                lon: coord?.1,
                class10Codes: Array(prefCodes[name] ?? [])
            )
        }.sorted {
            if $0.maxLevel != $1.maxLevel { return $0.maxLevel > $1.maxLevel }
            return $0.alerts.count > $1.alerts.count
        }
        return (prefList, c10Map)
    }

    private static func fetchTsunamis() async -> [TsunamiItem] {
        guard let url = URL(string: "https://www.jma.go.jp/bosai/tsunami/data/list.json"),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }

        let iso = ISO8601DateFormatter()
        let df = DateFormatter()
        df.locale = Locale(identifier: "ja_JP")
        df.timeZone = TimeZone(identifier: "Asia/Tokyo")
        df.dateFormat = "M/d HH:mm"

        let now = Date()
        var out: [TsunamiItem] = []
        var seen = Set<String>()

        for o in arr.prefix(10) {
            let eid = (o["eid"] as? String) ?? (o["ctt"] as? String) ?? UUID().uuidString
            if seen.contains(eid) { continue }
            seen.insert(eid)

            let title = (o["ttl"] as? String) ?? "津波情報"
            let status = (o["ift"] as? String) ?? ""
            let anm = (o["anm"] as? String) ?? ""
            let mag = (o["mag"] as? String) ?? ""
            let rdt = (o["rdt"] as? String) ?? (o["at"] as? String) ?? ""
            let date = iso.date(from: rdt)
            let timeText = date.map { df.string(from: $0) } ?? rdt

            let kindObjs = o["kind"] as? [[String: Any]] ?? []
            var kinds: [String] = []
            for k in kindObjs {
                if let ks = k["kind"] as? String, !ks.isEmpty, !kinds.contains(ks) {
                    kinds.append(ks)
                }
            }

            let joined = ([title] + kinds).joined(separator: " ")
            let level: Int
            if status.contains("解除") || joined.contains("解除") {
                level = 0
            } else if joined.contains("大津波警報") {
                level = 4
            } else if joined.contains("津波警報") {
                level = 3
            } else if joined.contains("津波注意報") {
                level = 2
            } else {
                level = 1
            }

            let recent24h = date.map { now.timeIntervalSince($0) < 24 * 3600 } ?? false
            let isActive = recent24h && level >= 2

            out.append(TsunamiItem(
                id: eid,
                title: title,
                status: status,
                epicenter: anm,
                magnitude: mag,
                timeText: timeText,
                kinds: kinds,
                level: level,
                isActive: isActive
            ))
        }
        return out
    }

    private static func regionCoord(for name: String) -> (Double, Double)? {
        let table: [(String, Double, Double)] = [
            ("宗谷", 45.41, 141.67), ("上川", 43.77, 142.36), ("留萌", 43.94, 141.64),
            ("石狩", 43.06, 141.35), ("空知", 43.20, 141.77), ("後志", 42.90, 140.75),
            ("網走", 44.02, 144.27), ("北見", 43.80, 143.89), ("紋別", 44.35, 143.35),
            ("根室", 43.33, 145.58), ("釧路", 42.98, 144.38), ("十勝", 42.92, 143.20),
            ("胆振", 42.32, 140.97), ("日高", 42.17, 142.77), ("渡島", 41.77, 140.73),
            ("檜山", 41.87, 140.13), ("北海道", 43.06, 141.35),
            ("青森", 40.82, 140.74), ("岩手", 39.70, 141.15), ("宮城", 38.27, 140.87),
            ("秋田", 39.72, 140.10), ("山形", 38.24, 140.36), ("福島", 37.75, 140.47),
            ("茨城", 36.34, 140.45), ("栃木", 36.57, 139.88), ("群馬", 36.39, 139.06),
            ("埼玉", 35.86, 139.65), ("千葉", 35.61, 140.12), ("東京", 35.69, 139.69),
            ("神奈川", 35.45, 139.64), ("新潟", 37.90, 139.02), ("富山", 36.70, 137.21),
            ("石川", 36.59, 136.63), ("福井", 36.07, 136.22), ("山梨", 35.66, 138.57),
            ("長野", 36.65, 138.18), ("岐阜", 35.39, 136.72), ("静岡", 34.98, 138.38),
            ("愛知", 35.18, 136.91), ("三重", 34.73, 136.51), ("滋賀", 35.00, 135.87),
            ("京都", 35.02, 135.76), ("大阪", 34.69, 135.50), ("兵庫", 34.69, 135.18),
            ("奈良", 34.69, 135.83), ("和歌山", 34.23, 135.17), ("鳥取", 35.50, 134.24),
            ("島根", 35.47, 133.05), ("岡山", 34.66, 133.93), ("広島", 34.40, 132.46),
            ("山口", 34.19, 131.47), ("徳島", 34.07, 134.56), ("香川", 34.34, 134.04),
            ("愛媛", 33.84, 132.77), ("高知", 33.56, 133.53), ("福岡", 33.61, 130.42),
            ("佐賀", 33.25, 130.30), ("長崎", 32.74, 129.87), ("熊本", 32.79, 130.74),
            ("大分", 33.24, 131.61), ("宮崎", 31.91, 131.42), ("鹿児島", 31.56, 130.56),
            ("奄美", 28.38, 129.49), ("沖縄本島", 26.21, 127.68), ("大東島", 25.83, 131.23),
            ("宮古島", 24.81, 125.28), ("八重山", 24.34, 124.16), ("沖縄", 26.21, 127.68),
        ]
        for (key, lat, lon) in table {
            if name.contains(key) { return (lat, lon) }
        }
        return nil
    }
}
