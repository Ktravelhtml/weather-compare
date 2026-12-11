import Foundation

public struct WeatherCharts: Sendable, Hashable {
    public let nowURL: String?
    public let ft24URL: String?
    public let ft48URL: String?
}

public struct TyphoonInfo: Identifiable, Sendable, Hashable {
    public let id: String
    public let name: String
}

public struct RadarLayerMeta: Sendable, Hashable {
    public let lightningTileURL: String?
    public let himawariTileURL: String?
    public let landRiskTileURL: String?
    public let inundRiskTileURL: String?
}

public struct AirAndSky: Sendable, Hashable {
    public let pm25: Double?
    public let pm10: Double?
    public let dust: Double?
    public let usAqi: Int?
    public let moonAge: Double
    public let moonLabel: String
    public let moonEmoji: String
}

public struct EnvironmentBundle: Sendable, Hashable {
    public let charts: WeatherCharts?
    public let typhoons: [TyphoonInfo]
    public let air: AirAndSky?
    public let radarLayers: RadarLayerMeta?
    public let fetchedAt: Date
}

actor EnvironmentCache {
    static let shared = EnvironmentCache()
    static let ttl: TimeInterval = 10 * 60

    private var byCity: [String: EnvironmentBundle] = [:]
    private var globalCharts: WeatherCharts? = nil
    private var globalTyphoons: [TyphoonInfo]? = nil
    private var globalLayers: RadarLayerMeta? = nil
    private var globalAt: Date = .distantPast

    func getCity(_ id: String) -> EnvironmentBundle? {
        guard let b = byCity[id], Date().timeIntervalSince(b.fetchedAt) < Self.ttl else { return nil }
        return b
    }

    func setCity(_ id: String, _ b: EnvironmentBundle) {
        byCity[id] = b
    }

    func getGlobal() -> (WeatherCharts?, [TyphoonInfo]?, RadarLayerMeta?)? {
        guard Date().timeIntervalSince(globalAt) < Self.ttl, globalCharts != nil else { return nil }
        return (globalCharts, globalTyphoons, globalLayers)
    }

    func setGlobal(_ c: WeatherCharts?, _ t: [TyphoonInfo], _ l: RadarLayerMeta?) {
        globalCharts = c
        globalTyphoons = t
        globalLayers = l
        globalAt = Date()
    }
}

public enum EnvironmentRepository {
    public static let jmaTyphoonURL = "https://www.jma.go.jp/bosai/map.html#5/30.0/135.0/&elem=root&typhoon=all&contents=typhoon"
    public static let jmaWeatherMapURL = "https://www.jma.go.jp/bosai/weather_map/"

    public static func load(city: City, force: Bool = false) async -> EnvironmentBundle {
        if !force, let hit = await EnvironmentCache.shared.getCity(city.id) {
            return hit
        }

        let cachedGlobal = force ? nil : await EnvironmentCache.shared.getGlobal()

        async let chartsTask: WeatherCharts? = {
            if let g = cachedGlobal { return g.0 }
            return await fetchCharts()
        }()
        async let typhoonTask: [TyphoonInfo] = {
            if let g = cachedGlobal, let t = g.1 { return t }
            return await fetchTyphoons()
        }()
        async let layersTask: RadarLayerMeta? = {
            if let g = cachedGlobal { return g.2 }
            return await fetchRadarLayers()
        }()
        async let airTask: AirAndSky? = fetchAirAndSky(lat: city.lat, lon: city.lon)

        let (charts, typhoons, layers, air) = await (chartsTask, typhoonTask, layersTask, airTask)

        if cachedGlobal == nil {
            await EnvironmentCache.shared.setGlobal(charts, typhoons, layers)
        }

        let bundle = EnvironmentBundle(
            charts: charts,
            typhoons: typhoons,
            air: air ?? defaultMoonOnly(),
            radarLayers: layers,
            fetchedAt: Date()
        )
        await EnvironmentCache.shared.setCity(city.id, bundle)
        return bundle
    }

    private static func fetchCharts() async -> WeatherCharts? {
        guard let url = URL(string: "https://www.jma.go.jp/bosai/weather_map/data/list.json"),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let near = root["near"] as? [String: Any] else { return nil }

        func lastPNG(_ key: String) -> String? {
            guard let arr = near[key] as? [String], let last = arr.last, !last.isEmpty else { return nil }
            return "https://www.jma.go.jp/bosai/weather_map/data/png/\(last)"
        }
        return WeatherCharts(nowURL: lastPNG("now"), ft24URL: lastPNG("ft24"), ft48URL: lastPNG("ft48"))
    }

    private static func fetchTyphoons() async -> [TyphoonInfo] {
        guard let url = URL(string: "https://www.jma.go.jp/bosai/typhoon/data/targetTc.json"),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else { return [] }
        return arr.enumerated().map { (i, o) in
            let id = (o["typhoonNumber"] as? String) ?? (o["eventId"] as? String) ?? "TC\(i)"
            let name = (o["name"] as? String) ?? "台風 \(id)"
            return TyphoonInfo(id: id, name: name)
        }
    }

    private static func fetchRadarLayers() async -> RadarLayerMeta {
        async let thns: String? = {
            guard let url = URL(string: "https://www.jma.go.jp/bosai/jmatile/data/nowc/targetTimes_N3.json"),
                  let (data, _) = try? await URLSession.shared.data(from: url),
                  let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]],
                  let first = arr.first,
                  let bt = first["basetime"] as? String,
                  let vt = first["validtime"] as? String else { return nil }
            return "https://www.jma.go.jp/bosai/jmatile/data/nowc/\(bt)/none/\(vt)/surf/thns/{z}/{x}/{y}.png"
        }()

        async let him: String? = {
            guard let url = URL(string: "https://www.jma.go.jp/bosai/himawari/data/satimg/targetTimes_fd.json"),
                  let (data, _) = try? await URLSession.shared.data(from: url),
                  let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]],
                  let last = arr.last,
                  let bt = last["basetime"] as? String,
                  let vt = last["validtime"] as? String else { return nil }
            return "https://www.jma.go.jp/bosai/himawari/data/satimg/\(bt)/fd/\(vt)/B13/TBB/{z}/{x}/{y}.jpg"
        }()

        async let risk: (String, String)? = {
            guard let url = URL(string: "https://www.jma.go.jp/bosai/jmatile/data/risk/targetTimes.json"),
                  let (data, _) = try? await URLSession.shared.data(from: url),
                  let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]],
                  let first = arr.first,
                  let bt = first["basetime"] as? String,
                  let vt = first["validtime"] as? String else { return nil }
            let mem = (first["member"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "immed0"
            let land = "https://www.jma.go.jp/bosai/jmatile/data/risk/\(bt)/\(mem)/\(vt)/surf/land/{z}/{x}/{y}.png"
            let inund = "https://www.jma.go.jp/bosai/jmatile/data/risk/\(bt)/\(mem)/\(vt)/surf/inund/{z}/{x}/{y}.png"
            return (land, inund)
        }()

        let (l, h, r) = await (thns, him, risk)
        return RadarLayerMeta(
            lightningTileURL: l,
            himawariTileURL: h,
            landRiskTileURL: r?.0,
            inundRiskTileURL: r?.1
        )
    }

    private static func fetchAirAndSky(lat: Double, lon: Double) async -> AirAndSky? {
        let urlStr = String(
            format: "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=%.4f&longitude=%.4f&current=pm2_5,pm10,dust,us_aqi&timezone=Asia/Tokyo&forecast_days=1",
            lat, lon
        )
        guard let url = URL(string: urlStr),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let cur = root["current"] as? [String: Any] else { return nil }
        let moon = computeMoonPhase()
        return AirAndSky(
            pm25: cur["pm2_5"] as? Double,
            pm10: cur["pm10"] as? Double,
            dust: cur["dust"] as? Double,
            usAqi: cur["us_aqi"] as? Int,
            moonAge: moon.0,
            moonLabel: moon.1,
            moonEmoji: moon.2
        )
    }

    private static func defaultMoonOnly() -> AirAndSky {
        let moon = computeMoonPhase()
        return AirAndSky(pm25: nil, pm10: nil, dust: nil, usAqi: nil, moonAge: moon.0, moonLabel: moon.1, moonEmoji: moon.2)
    }

    public static func computeMoonPhase(date: Date = Date()) -> (Double, String, String) {
        let refEpoch: TimeInterval = 947_182_440.0
        let synodic = 29.53058867
        let days = (date.timeIntervalSince1970 - refEpoch) / 86400.0
        var age = days - floor(days / synodic) * synodic
        if age < 0 { age += synodic }
        let rounded = (age * 10.0).rounded() / 10.0
        let info: (String, String)
        if age < 1.5 || age >= 28.2 { info = ("新月", "🌑") }
        else if age < 6.0 { info = ("三日月", "🌒") }
        else if age < 8.8 { info = ("上弦の月", "🌓") }
        else if age < 13.5 { info = ("十三夜・満ちゆく月", "🌔") }
        else if age < 16.2 { info = ("満月", "🌕") }
        else if age < 21.0 { info = ("十六夜・欠けゆく月", "🌖") }
        else if age < 23.8 { info = ("下弦の月", "🌗") }
        else { info = ("有明の月", "🌘") }
        return (rounded, info.0, info.1)
    }

    public static func drynessAdvice(tempC: Double?, humidityPct: Double?) -> (String, String)? {
        guard let t = tempC, let h = humidityPct else { return nil }
        let es = 6.1078 * exp(17.27 * t / (t + 237.3))
        let ah = 216.7 * (es * (h / 100.0)) / (t + 273.15)
        let ahStr = String(format: "%.1fg/m³", ah)
        if ah < 7.0 { return ("厳重警戒", "非常に乾燥（\(ahStr)）加湿必須") }
        if ah < 11.0 { return ("警戒", "乾燥ぎみ（\(ahStr)）うがい・加湿") }
        return ("ほぼ安心", "適度な湿度（\(ahStr)）")
    }

    public static func starlightScore(weatherText: String?, moonAge: Double) -> (Int, String) {
        let w = weatherText ?? ""
        let skyBase: Int
        if w.contains("雨") || w.contains("雪") || w.contains("雷") { skyBase = 10 }
        else if w.contains("曇") && !w.contains("晴") { skyBase = 30 }
        else if w.contains("晴") && w.contains("曇") { skyBase = 65 }
        else if w.contains("晴") { skyBase = 95 }
        else { skyBase = 50 }
        let moonPenalty = Int((sin(moonAge / 29.53 * .pi) * 15.0).rounded())
        let score = min(100, max(5, skyBase - moonPenalty))
        let label: String
        if score >= 80 { label = "満天の星" }
        else if score >= 55 { label = "星が見える" }
        else if score >= 30 { label = "雲の合間" }
        else { label = "見えにくい" }
        return (score, label)
    }
}
