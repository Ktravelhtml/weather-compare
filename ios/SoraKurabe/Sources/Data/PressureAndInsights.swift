import Foundation

// MARK: - Open-Meteo Pressure / UV / Feels-Like Feed

public struct PressurePoint: Identifiable, Hashable, Sendable {
    public let id: Int
    public let date: Date
    public let hourLabel: String
    public let hpa: Double
    public let apparentTemp: Double?
    public let uvIndex: Double?
}

public enum PressureRisk: String, Sendable {
    case normal = "安定"
    case caution = "やや注意"
    case warning = "警戒"
    case severe = "厳重警戒"

    public var advice: String {
        switch self {
        case .normal: return "気圧変化は穏やかです。過ごしやすい1日になりそうです。"
        case .caution: return "気圧がやや下がる時間帯があります。こまめな休憩と水分補給を。"
        case .warning: return "6時間で4hPa以上の低下を予測。偏頭痛やだるさに注意し、早めの対策を。"
        case .severe: return "急激な気圧低下（爆弾低気圧級）を予測。薬の準備や無理のない予定を。"
        }
    }
}

public struct PressureForecast: Sendable {
    public let points: [PressurePoint]
    public let currentHpa: Double?
    public let maxDrop6h: Double        // 最も大きい6時間降下量（負の値、例: -4.5）
    public let maxDropAtLabel: String?
    public let risk: PressureRisk
    public let currentApparentTemp: Double?
    public let maxUVToday: Double?
    public let fetchedAt: Date
}

public enum PressureRepository {
    private static let session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 10
        cfg.timeoutIntervalForResource = 15
        return URLSession(configuration: cfg)
    }()

    public static func fetch(city: City) async throws -> PressureForecast {
        let lat = String(format: "%.4f", city.lat)
        let lon = String(format: "%.4f", city.lon)
        let urlStr = "https://api.open-meteo.com/v1/forecast?latitude=\(lat)&longitude=\(lon)&hourly=pressure_msl,apparent_temperature,uv_index&timezone=Asia%2FTokyo&forecast_days=2"
        guard let url = URL(string: urlStr) else { throw URLError(.badURL) }

        let (data, _) = try await session.data(from: url)
        let decoded = try JSONDecoder().decode(OMResponse.self, from: data)

        let times = decoded.hourly.time
        let pressures = decoded.hourly.pressure_msl
        let apparents = decoded.hourly.apparent_temperature
        let uvs = decoded.hourly.uv_index

        let parser = DateFormatter()
        parser.locale = Locale(identifier: "en_US_POSIX")
        parser.timeZone = TimeZone(identifier: "Asia/Tokyo")
        parser.dateFormat = "yyyy-MM-dd'T'HH:mm"

        let now = Date()
        let startCutoff = now.addingTimeInterval(-3600)
        var points: [PressurePoint] = []

        for i in 0..<min(times.count, pressures.count) {
            guard let dt = parser.date(from: times[i]), dt >= startCutoff else { continue }
            if points.count >= 25 { break }
            let h = Calendar(identifier: .gregorian).component(.hour, from: dt)
            let app = i < apparents.count ? apparents[i] : nil
            let uv = i < uvs.count ? uvs[i] : nil
            points.append(PressurePoint(
                id: points.count,
                date: dt,
                hourLabel: "\(h)時",
                hpa: pressures[i],
                apparentTemp: app,
                uvIndex: uv
            ))
        }

        var maxDrop6h: Double = 0
        var maxDropLabel: String? = nil
        if points.count > 6 {
            for i in 0..<(points.count - 6) {
                let delta = points[i + 6].hpa - points[i].hpa
                if delta < maxDrop6h {
                    maxDrop6h = delta
                    maxDropLabel = "\(points[i].hourLabel)〜\(points[i + 6].hourLabel)"
                }
            }
        }

        let risk: PressureRisk
        if maxDrop6h <= -6.0 {
            risk = .severe
        } else if maxDrop6h <= -4.0 {
            risk = .warning
        } else if maxDrop6h <= -2.0 {
            risk = .caution
        } else {
            risk = .normal
        }

        let todayUVs = points.prefix(18).compactMap(\.uvIndex)
        return PressureForecast(
            points: points,
            currentHpa: points.first?.hpa,
            maxDrop6h: maxDrop6h,
            maxDropAtLabel: maxDropLabel,
            risk: risk,
            currentApparentTemp: points.first?.apparentTemp,
            maxUVToday: todayUVs.max(),
            fetchedAt: Date()
        )
    }

    private struct OMResponse: Decodable {
        let hourly: OMHourly
    }
    private struct OMHourly: Decodable {
        let time: [String]
        let pressure_msl: [Double]
        let apparent_temperature: [Double]
        let uv_index: [Double]
    }
}

// MARK: - 3社信頼度スコア＆予報ズレ診断

public struct ConsensusReport: Sendable {
    public let score: Int           // 0...100
    public let headline: String     // 例: "3社一致・高信頼"
    public let detail: String       // 例: "天気・気温とも3社ほぼ同じ見解"
    public let isDivergent: Bool
}

public enum ConsensusAnalyzer {
    public static func analyze(overview: WeatherBundle<Overview>?, hourly: WeatherBundle<HourlyForecast>?) -> ConsensusReport? {
        guard let ov = overview else { return nil }
        var primaryKinds: [(WeatherSource, WxKind)] = []
        var highs: [Int] = []
        var lows: [Int] = []

        for s in WeatherSource.allCases {
            if let d = ov.results[s]?.value?.days.first {
                if let c = WeatherClassifier.classify(d.weather) {
                    primaryKinds.append((s, c.main))
                }
                if let h = d.high { highs.append(h) }
                if let l = d.low { lows.append(l) }
            }
        }
        guard primaryKinds.count >= 2 else { return nil }

        // 天気一致スコア (最大 60点)
        let kinds = primaryKinds.map(\.1)
        let uniqueCount = Set(kinds).count
        let hasRainOrSnow = kinds.contains { $0 == .rain || $0 == .heavyRain || $0 == .snow || $0 == .storm }
        let hasClear = kinds.contains(.clear)

        var score = 100
        if uniqueCount == 2 {
            score -= (hasRainOrSnow && hasClear) ? 35 : 18
        } else if uniqueCount >= 3 {
            score -= 45
        }

        // 最高/最低気温のブレ (最大 25点減点)
        let highSpread = (highs.max() ?? 0) - (highs.min() ?? 0)
        let lowSpread = (lows.max() ?? 0) - (lows.min() ?? 0)
        score -= min(15, max(0, highSpread - 1) * 4)
        score -= min(10, max(0, lowSpread - 1) * 3)

        // 1時間予報の降水有無のズレ (最大 15点減点)
        if let hr = hourly {
            let rainCounts = WeatherSource.allCases.compactMap { s -> Bool? in
                guard let pts = hr.results[s]?.value?.points, !pts.isEmpty else { return nil }
                return pts.prefix(12).contains { ($0.rainMm ?? 0) >= 0.5 || ($0.pop ?? 0) >= 50 }
            }
            if rainCounts.count >= 2 && Set(rainCounts).count > 1 {
                score -= 15
            }
        }

        score = max(25, min(100, score))
        let isDivergent = score < 75

        let headline: String
        if score >= 88 {
            headline = "3社一致・高信頼"
        } else if score >= 75 {
            headline = "おおむね一致"
        } else if score >= 55 {
            headline = "予報がやや割れています"
        } else {
            headline = "予報が大きく割れています"
        }

        var parts: [String] = []
        if uniqueCount > 1 {
            let summary = primaryKinds.map { "\($0.0.shortLabel):\($0.1.jaShort)" }.joined(separator: " / ")
            parts.append(summary)
        } else {
            parts.append("3社とも「\(kinds[0].jaShort)」で一致")
        }
        if highSpread >= 3 {
            parts.append("最高気温に\(highSpread)℃差")
        }

        return ConsensusReport(
            score: score,
            headline: headline,
            detail: parts.joined(separator: "・"),
            isDivergent: isDivergent
        )
    }
}

private extension WxKind {
    var jaShort: String {
        switch self {
        case .clear: return "晴れ"
        case .cloud: return "くもり"
        case .rain: return "雨"
        case .heavyRain: return "大雨"
        case .snow: return "雪"
        case .storm: return "嵐"
        }
    }
}

// MARK: - 体感温度・服装指数・熱中症 (WBGT簡易)

public enum HeatstrokeLevel: String, Sendable {
    case safe = "ほぼ安全"
    case caution = "注意"
    case warning = "警戒"
    case severe = "厳重警戒"
    case danger = "危険"
}

public struct ClothingAdvice: Sendable {
    public let feelsLike: Double
    public let title: String
    public let detail: String
    public let sfSymbol: String
    public let heatstroke: HeatstrokeLevel?
}

public enum ComfortCalculator {
    /// Steadman簡易体感温度＋服装＋WBGT簡易熱中症リスク
    public static func evaluate(
        temp: Double?,
        humidity: Double?,
        windMs: Double?,
        openMeteoApparent: Double?,
        dailyHigh: Int?,
        dailyLow: Int?
    ) -> ClothingAdvice? {
        guard let t = temp ?? dailyHigh.map(Double.init) else { return nil }
        let rh = humidity ?? 55.0
        let v = windMs ?? 2.0

        let feels: Double
        if let om = openMeteoApparent {
            feels = om
        } else {
            // Missenard / Steadman approximation
            let e = (rh / 100.0) * 6.105 * exp((17.27 * t) / (237.7 + t))
            feels = t + 0.33 * e - 0.70 * v - 4.0
        }

        let rangeNote: String
        if let h = dailyHigh, let l = dailyLow, h - l >= 9 {
            rangeNote = "寒暖差\(h - l)℃・脱ぎ着できる服装が◎"
        } else {
            rangeNote = ""
        }

        let (title, baseDetail, symbol): (String, String, String)
        switch feels {
        case 28...:
            (title, baseDetail, symbol) = ("半袖・通気性重視", "蒸し暑さ対策に冷感素材や帽子を", "tshirt.fill")
        case 23..<28:
            (title, baseDetail, symbol) = ("半袖＋薄手の羽織り", "日中は半袖で快適、冷房対策があると安心", "tshirt")
        case 18..<23:
            (title, baseDetail, symbol) = ("長袖シャツ・薄手カーデ", "過ごしやすい体感。朝晩は羽織りがあると快適", "figure.walk")
        case 13..<18:
            (title, baseDetail, symbol) = ("長袖＋ジャケット", "パーカーやライトアウターがちょうど良い", "jacket.fill")
        case 8..<13:
            (title, baseDetail, symbol) = ("ニット＋トレンチ・ブルゾン", "風を通しにくい上着でしっかり防寒を", "jacket.fill")
        default:
            (title, baseDetail, symbol) = ("冬コート・マフラー必須", "手袋や暖かいインナーで万全の防寒を", "snowflake")
        }

        // WBGT 簡易推定 (気温24℃以上のみ表示)
        var heat: HeatstrokeLevel? = nil
        let refTemp = max(t, Double(dailyHigh ?? Int(t)))
        if refTemp >= 24 {
            let wbgt = 0.735 * refTemp + 0.0374 * rh + 0.00292 * refTemp * rh - 4.064
            if wbgt >= 31 { heat = .danger }
            else if wbgt >= 28 { heat = .severe }
            else if wbgt >= 25 { heat = .warning }
            else if wbgt >= 21 { heat = .caution }
            else { heat = .safe }
        }

        let finalDetail = rangeNote.isEmpty ? baseDetail : "\(baseDetail)（\(rangeNote)）"
        return ClothingAdvice(
            feelsLike: feels,
            title: title,
            detail: finalDetail,
            sfSymbol: symbol,
            heatstroke: heat
        )
    }
}
