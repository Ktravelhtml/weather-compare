import Foundation

/// 警報・注意報。level: 2=注意報, 3=警報, 4=危険警報, 5=特別警報
public struct WeatherAlert: Identifiable, Hashable, Sendable {
    public var id: String { "\(level)_\(name)" }
    public let name: String
    public let level: Int
}

public struct LifeIndex: Identifiable, Hashable, Sendable {
    public var id: String { title }
    public let title: String
    public let value: String
    public let comment: String?
}

public struct SunTimes: Hashable, Sendable {
    public let date: SimpleDate
    public let rise: (hour: Int, minute: Int)?
    public let set: (hour: Int, minute: Int)?

    public var daylightMinutes: Int? {
        guard let r = rise, let s = set else { return nil }
        return (s.hour * 60 + s.minute) - (r.hour * 60 + r.minute)
    }

    public static func == (lhs: SunTimes, rhs: SunTimes) -> Bool {
        lhs.date == rhs.date && lhs.rise?.hour == rhs.rise?.hour && lhs.rise?.minute == rhs.rise?.minute &&
            lhs.set?.hour == rhs.set?.hour && lhs.set?.minute == rhs.set?.minute
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(date)
        hasher.combine(rise?.hour)
        hasher.combine(rise?.minute)
        hasher.combine(set?.hour)
        hasher.combine(set?.minute)
    }
}

public struct Extras: Sendable {
    public let alerts: [WeatherAlert]?
    public let alertArea: String?
    public let alertCode: String?
    public let overviewText: String?
    public let overviewOffice: String?
    public let indexes: [LifeIndex]
    public let sun: [SunTimes]
}

public enum AlertCodes {
    private static let table: [String: (String, Int)] = [
        "10": ("大雨注意報", 2), "03": ("大雨警報", 3), "43": ("大雨危険警報", 4), "33": ("大雨特別警報", 5),
        "29": ("土砂災害注意報", 2), "09": ("土砂災害警報", 3), "49": ("土砂災害危険警報", 4), "39": ("土砂災害特別警報", 5),
        "19": ("高潮注意報", 2), "08": ("高潮警報", 3), "48": ("高潮危険警報", 4), "38": ("高潮特別警報", 5),
        "15": ("強風注意報", 2), "05": ("暴風警報", 3), "35": ("暴風特別警報", 5),
        "13": ("風雪注意報", 2), "02": ("暴風雪警報", 3), "32": ("暴風雪特別警報", 5),
        "12": ("大雪注意報", 2), "06": ("大雪警報", 3), "36": ("大雪特別警報", 5),
        "16": ("波浪注意報", 2), "07": ("波浪警報", 3), "37": ("波浪特別警報", 5),
        "14": ("雷注意報", 2), "17": ("融雪注意報", 2), "20": ("濃霧注意報", 2), "21": ("乾燥注意報", 2),
        "22": ("なだれ注意報", 2), "23": ("低温注意報", 2), "24": ("霜注意報", 2), "25": ("着氷注意報", 2), "26": ("着雪注意報", 2),
    ]

    public static func of(_ code: String) -> WeatherAlert? {
        let padded = code.count < 2 ? String(repeating: "0", count: 2 - code.count) + code : code
        guard let item = table[padded] else { return nil }
        return WeatherAlert(name: item.0, level: item.1)
    }
}

public actor JmaArea {
    public static let shared = JmaArea()
    private var cachedJSON: [String: Any]?

    private func table() async throws -> [String: Any] {
        if let cachedJSON { return cachedJSON }
        let cacheURL = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
            .appendingPathComponent("jma_area.json")

        let data: Data
        if let cacheURL,
           let attrs = try? FileManager.default.attributesOfItem(atPath: cacheURL.path),
           let modDate = attrs[.modificationDate] as? Date,
           Date().timeIntervalSince(modDate) < 30 * 24 * 3600,
           let local = try? Data(contentsOf: cacheURL) {
            data = local
        } else {
            do {
                let (remote, _) = try await HTTPClient.fetchBytes(url: "https://www.jma.go.jp/bosai/common/const/area.json")
                if let cacheURL { try? remote.write(to: cacheURL) }
                data = remote
            } catch {
                if let cacheURL, let fallback = try? Data(contentsOf: cacheURL) {
                    data = fallback
                } else {
                    throw error
                }
            }
        }
        guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw NetworkError.decodingFailed
        }
        cachedJSON = obj
        return obj
    }

    /// (class20Code, officeCode, areaName)
    public func find(city: City) async throws -> (String, String, String) {
        let t = try await table()
        guard let c20 = t["class20s"] as? [String: [String: Any]],
              let c15s = t["class15s"] as? [String: [String: Any]],
              let c10s = t["class10s"] as? [String: [String: Any]] else {
            throw NetworkError.message("地域コード表の形式が不正です")
        }

        let rawCodes = [city.tenki.components(separatedBy: "/").last ?? "", city.yahooCity]
        var candidates: [String] = []
        for raw in rawCodes {
            let c5 = raw.count < 5 ? String(repeating: "0", count: 5 - raw.count) + raw : raw
            if !candidates.contains(c5) { candidates.append(c5) }
            if let desig = Municipalities.designatedCityOf(c5), !candidates.contains(desig) {
                candidates.append(desig)
            }
        }

        guard let code = candidates.map({ $0 + "00" }).first(where: { c20[$0] != nil }),
              let c20Obj = c20[code],
              let c15Key = c20Obj["parent"] as? String,
              let c10Key = c15s[c15Key]?["parent"] as? String,
              let office = c10s[c10Key]?["parent"] as? String else {
            throw NetworkError.message("地域コードが見つかりません")
        }
        let areaName = c20Obj["name"] as? String ?? ""
        return (code, office, areaName)
    }
}

public enum LifeIndexParser {
    public static func parse(_ html: String) -> [LifeIndex] {
        guard let start = html.range(of: "<div class=\"common-indexes-pickup-wrap\">") else { return [] }
        let end: String.Index
        if let tom = html.range(of: "indexes-point-tomorrow", range: start.lowerBound..<html.endIndex) {
            end = tom.lowerBound
        } else {
            end = html.index(start.lowerBound, offsetBy: 40_000, limitedBy: html.endIndex) ?? html.endIndex
        }
        let chunk = String(html[start.lowerBound..<end])
        let pattern = "<a href=\"/indexes/[^\"]+\">\\s*<div class=\"title\">([^<]+)</div>.*?<div class=\"telop\">([^<]*)</div>\\s*(?:<div class=\"telop comment\">([^<]*)</div>)?"
        var seen = Set<String>()
        return HTMLUtil.allMatches(pattern, in: chunk, dotMatchesAll: true).compactMap { m in
            let title = m[1].trimmingCharacters(in: .whitespacesAndNewlines)
            guard !title.isEmpty, seen.insert(title).inserted else { return nil }
            let val = m[2].trimmingCharacters(in: .whitespacesAndNewlines)
            let cmt = m.count > 3 ? m[3].trimmingCharacters(in: .whitespacesAndNewlines) : ""
            return LifeIndex(title: title, value: val, comment: cmt.isEmpty ? nil : cmt)
        }
    }
}

/// NOAA の近似式による日の出・日の入り（JST）
public enum SunCalculator {
    public static func times(date: SimpleDate, lat: Double, lon: Double) -> SunTimes {
        func calc(rising: Bool) -> (Int, Int)? {
            let n = Double(date.dayOfYear)
            let lngHour = lon / 15.0
            let t = n + ((rising ? 6.0 : 18.0) - lngHour) / 24.0
            let m = 0.9856 * t - 3.289
            var l = m + 1.916 * sin(m * .pi / 180.0) + 0.020 * sin(2 * m * .pi / 180.0) + 282.634
            l = fmod(fmod(l, 360.0) + 360.0, 360.0)
            var ra = atan(0.91764 * tan(l * .pi / 180.0)) * 180.0 / .pi
            ra = fmod(fmod(ra, 360.0) + 360.0, 360.0)
            ra += floor(l / 90.0) * 90.0 - floor(ra / 90.0) * 90.0
            ra /= 15.0
            let sinDec = 0.39782 * sin(l * .pi / 180.0)
            let cosDec = cos(asin(sinDec))
            let cosH = (cos(90.833 * .pi / 180.0) - sinDec * sin(lat * .pi / 180.0)) / (cosDec * cos(lat * .pi / 180.0))
            if cosH > 1.0 || cosH < -1.0 { return nil }
            var h = acos(cosH) * 180.0 / .pi
            if rising { h = 360.0 - h }
            h /= 15.0
            let localMean = h + ra - 0.06571 * t - 6.622
            let ut = fmod(fmod(localMean - lngHour, 24.0) + 24.0, 24.0)
            let jstHours = fmod(ut + 9.0, 24.0)
            let totalMinutes = Int((jstHours * 60.0).rounded())
            return ((totalMinutes / 60) % 24, totalMinutes % 60)
        }
        return SunTimes(date: date, rise: calc(rising: true), set: calc(rising: false))
    }
}

public enum ExtrasRepository {
    private static let bosai = "https://www.jma.go.jp/bosai"

    public static func load(city: City) async -> Extras {
        async let areaTask: (String, String, String)? = try? await JmaArea.shared.find(city: city)
        async let idxTask: [LifeIndex] = {
            if let page = try? await PageCache.shared.get(url: city.overviewURL(for: .tenki)) {
                return LifeIndexParser.parse(page.html)
            }
            return []
        }()

        let today = JST.today()
        let sun = [today, today.addingDays(1)].map { SunCalculator.times(date: $0, lat: city.lat, lon: city.lon) }
        let area = await areaTask

        async let alertsTask: [WeatherAlert]? = {
            guard let (code, office, _) = area else { return nil }
            return try? await fetchAlerts(office: office, class20: code)
        }()

        async let overviewTask: (String?, String?)? = {
            guard let (_, office, _) = area else { return nil }
            guard let (data, _) = try? await HTTPClient.fetchBytes(url: "\(bosai)/forecast/data/overview_forecast/\(office).json"),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
            let txt = (obj["text"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
            let pub = obj["publishingOffice"] as? String
            return (txt?.isEmpty == true ? nil : txt, pub)
        }()

        let alerts = await alertsTask
        let ov = await overviewTask
        let idx = await idxTask
        return Extras(
            alerts: alerts,
            alertArea: area?.2,
            alertCode: area?.0,
            overviewText: ov?.0,
            overviewOffice: ov?.1,
            indexes: idx,
            sun: sun
        )
    }

    private static func fetchAlerts(office: String, class20: String) async throws -> [WeatherAlert] {
        let (data, _) = try await HTTPClient.fetchBytes(url: "\(bosai)/warning/data/r8/\(office).json")
        guard let arr = try JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return []
        }
        return parseAlerts(arr, class20: class20)
    }

    public static func parseAlerts(_ arr: [[String: Any]], class20: String) -> [WeatherAlert] {
        var out: [String: WeatherAlert] = [:]
        for entry in arr {
            guard let warning = entry["warning"] as? [String: Any],
                  let items = warning["class20Items"] as? [[String: Any]] else { continue }
            for it in items {
                guard (it["areaCode"] as? String) == class20,
                      let kinds = it["kinds"] as? [[String: Any]] else { continue }
                for kind in kinds {
                    guard let code = kind["code"] as? String, !code.isEmpty else { continue }
                    let status = kind["status"] as? String ?? ""
                    if status.contains("解除") || status.contains("なし") { continue }
                    if let alert = AlertCodes.of(code) {
                        out[code] = alert
                    }
                }
            }
        }
        return out.values.sorted { $0.level > $1.level }
    }
}
