import Foundation

// MARK: - SoraKurabe Blend (AI) Models

public struct AiScoreRow: Identifiable, Sendable, Hashable {
    public var id: String { sourceId }
    public let sourceId: String
    public let label: String
    public let sampleDays: Int
    public let tmaxDays: Int
    public let tminDays: Int
    public let rainDays: Int
    public let maeTmax: Double?
    public let maeTmin: Double?
    public let rainHitRate: Double?
    public let brierScore: Double?
}

public struct AiScoreboard: Sendable, Hashable {
    public let cityName: String
    public let days: Int
    public let rankingMode: String
    public let liveSampleDays: Int
    public let trainSamples: Int
    public let totalObsDays: Int
    public let domesticLoggedDays: Int
    public let ranking: [AiScoreRow]
    public let liveRanking: [AiScoreRow]
    public let backtestRanking: [AiScoreRow]
}

public struct AiFullPayload: Sendable {
    public let enabled: Bool
    public let legalNotice: String
    public let generatedAt: String
    public let nearestCityName: String
    public let stationId: String
    public let distanceKm: Double
    public let stage: String
    public let confidence: String
    public let predTmaxErr: Double?
    public let predTminErr: Double?
    public let weightsTmax: [String: Double]
    public let weightsTmin: [String: Double]
    public let weightsRain: [String: Double]
    public let overview: Overview
    public let hourly: HourlyForecast
    public let weekly: [WeekDay]
    public let scoreboard: AiScoreboard
    public let fetchedAt: Date
    public let cached: Bool
}

// MARK: - Repository (Actor-based 5-min cache)

public actor SoraKurabeAIRepository {
    public static let shared = SoraKurabeAIRepository()

    private let baseURL = "https://34-104-197-20.sslip.io/weather/api/ai-full"
    private let ttl: TimeInterval = 5 * 60

    private var cache: [String: AiFullPayload] = [:]
    private var inFlight: [String: Task<AiFullPayload, Error>] = [:]

    private let session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 12
        cfg.timeoutIntervalForResource = 16
        return URLSession(configuration: cfg)
    }()

    private func cacheKey(city: City) -> String {
        let day = JST.today()
        return String(format: "%d-%02d-%02d|%.2f,%.2f", day.year, day.month, day.day, city.lat, city.lon)
    }

    public func cachedPayload(for city: City) -> AiFullPayload? {
        cache[cacheKey(city: city)]
    }

    public func load(city: City, force: Bool = false) async throws -> AiFullPayload {
        let key = cacheKey(city: city)
        if !force, let hit = cache[key], Date().timeIntervalSince(hit.fetchedAt) < ttl {
            return AiFullPayload(
                enabled: hit.enabled,
                legalNotice: hit.legalNotice,
                generatedAt: hit.generatedAt,
                nearestCityName: hit.nearestCityName,
                stationId: hit.stationId,
                distanceKm: hit.distanceKm,
                stage: hit.stage,
                confidence: hit.confidence,
                predTmaxErr: hit.predTmaxErr,
                predTminErr: hit.predTminErr,
                weightsTmax: hit.weightsTmax,
                weightsTmin: hit.weightsTmin,
                weightsRain: hit.weightsRain,
                overview: hit.overview,
                hourly: hit.hourly,
                weekly: hit.weekly,
                scoreboard: hit.scoreboard,
                fetchedAt: hit.fetchedAt,
                cached: true
            )
        }

        if let task = inFlight[key] {
            return try await task.value
        }

        let latStr = String(format: "%.4f", city.lat)
        let lonStr = String(format: "%.4f", city.lon)
        let urlStr = "\(baseURL)?lat=\(latStr)&lon=\(lonStr)"
        let sessionRef = self.session

        let task = Task<AiFullPayload, Error> {
            guard let url = URL(string: urlStr) else { throw URLError(.badURL) }
            var req = URLRequest(url: url)
            req.setValue("application/json", forHTTPHeaderField: "Accept")
            let (data, resp) = try await sessionRef.data(for: req)
            if let http = resp as? HTTPURLResponse, !(200...299).contains(http.statusCode) {
                throw NSError(domain: "SoraKurabeAI", code: http.statusCode, userInfo: [NSLocalizedDescriptionKey: "AI HTTP \(http.statusCode)"])
            }
            let payload = try Self.parse(data: data)
            return payload
        }
        inFlight[key] = task
        defer { inFlight[key] = nil }

        let result = try await task.value
        cache[key] = result
        return result
    }

    // MARK: - JSON Parsing

    private static func parse(data: Data) throws -> AiFullPayload {
        let dec = try JSONDecoder().decode(RawAiFull.self, from: data)
        if !dec.enabled {
            return AiFullPayload(
                enabled: false,
                legalNotice: "",
                generatedAt: "",
                nearestCityName: "",
                stationId: "",
                distanceKm: 0,
                stage: "v1",
                confidence: "medium",
                predTmaxErr: nil,
                predTminErr: nil,
                weightsTmax: [:],
                weightsTmin: [:],
                weightsRain: [:],
                overview: Overview(location: nil, current: nil, days: []),
                hourly: HourlyForecast(location: nil, points: [], stepHours: 1),
                weekly: [],
                scoreboard: AiScoreboard(cityName: "", days: 30, rankingMode: "backtest", liveSampleDays: 0, trainSamples: 0, totalObsDays: 0, domesticLoggedDays: 0, ranking: [], liveRanking: [], backtestRanking: []),
                fetchedAt: Date(),
                cached: false
            )
        }

        let current = dec.overview?.current.map {
            CurrentObservation(
                temp: $0.temp,
                humidity: $0.humidity,
                pressure: $0.pressure,
                wind: $0.wind,
                weather: $0.weather
            )
        }

        let days: [DayForecast] = (dec.overview?.days ?? []).enumerated().map { idx, d in
            DayForecast(
                label: d.label ?? (idx == 0 ? "今日" : "明日"),
                date: parseSimpleDate(d.date),
                weather: d.weather ?? "",
                high: d.high,
                low: d.low,
                precip: d.precip ?? [],
                precipLabels: d.precipLabels ?? ["00-06", "06-12", "12-18", "18-24"],
                wind: d.wind
            )
        }
        let overview = Overview(location: dec.overview?.location, current: current, days: days)

        let points: [HourPoint] = (dec.hourly?.points ?? []).compactMap { p in
            guard let dt = parseSimpleDateTime(p.time) else { return nil }
            return HourPoint(
                time: dt,
                weather: p.weather ?? "",
                temp: p.temp,
                rainMm: p.rainMm,
                pop: p.pop,
                wind: p.wind,
                windDir: p.windDir,
                humidity: p.humidity
            )
        }
        let hourly = HourlyForecast(
            location: dec.hourly?.location,
            points: points,
            stepHours: dec.hourly?.stepHours ?? 1
        )

        let weekly: [WeekDay] = (dec.weekly ?? []).compactMap { w in
            guard let d = parseSimpleDate(w.date) else { return nil }
            return WeekDay(date: d, weather: w.weather ?? "", high: w.high, low: w.low, pop: w.pop)
        }

        func mapRows(_ raw: [RawScoreRow]?) -> [AiScoreRow] {
            (raw ?? []).map { r in
                AiScoreRow(
                    sourceId: r.sourceId,
                    label: r.label,
                    sampleDays: r.sampleDays ?? 0,
                    tmaxDays: r.tmaxDays ?? r.sampleDays ?? 0,
                    tminDays: r.tminDays ?? r.sampleDays ?? 0,
                    rainDays: r.rainDays ?? r.sampleDays ?? 0,
                    maeTmax: r.maeTmax,
                    maeTmin: r.maeTmin,
                    rainHitRate: r.rainHitRate,
                    brierScore: r.brierScore
                )
            }
        }
        let ranking = mapRows(dec.scoreboard?.ranking)
        let liveRanking = mapRows(dec.scoreboard?.liveRanking)
        let backtestRanking = mapRows(dec.scoreboard?.backtestRanking)
        let scoreboard = AiScoreboard(
            cityName: dec.scoreboard?.cityName ?? "",
            days: dec.scoreboard?.days ?? 30,
            rankingMode: dec.scoreboard?.rankingMode ?? "backtest",
            liveSampleDays: dec.scoreboard?.liveSampleDays ?? 0,
            trainSamples: dec.scoreboard?.trainSamples ?? dec.trainSamples ?? 0,
            totalObsDays: dec.scoreboard?.totalObsDays ?? 0,
            domesticLoggedDays: dec.scoreboard?.domesticLoggedDays ?? 0,
            ranking: ranking,
            liveRanking: liveRanking,
            backtestRanking: backtestRanking
        )

        return AiFullPayload(
            enabled: true,
            legalNotice: dec.legalNotice ?? "",
            generatedAt: dec.generatedAt ?? "",
            nearestCityName: dec.nearestCity?.name ?? "",
            stationId: dec.nearestCity?.stationId ?? "",
            distanceKm: dec.nearestCity?.distanceKm ?? 0,
            stage: dec.stage ?? "v1",
            confidence: dec.confidence ?? "medium",
            predTmaxErr: dec.predTmaxErr,
            predTminErr: dec.predTminErr,
            weightsTmax: dec.weights?.tmax ?? [:],
            weightsTmin: dec.weights?.tmin ?? [:],
            weightsRain: dec.weights?.rain ?? [:],
            overview: overview,
            hourly: hourly,
            weekly: weekly,
            scoreboard: scoreboard,
            fetchedAt: Date(),
            cached: false
        )
    }

    private static func parseSimpleDate(_ str: String?) -> SimpleDate? {
        guard let str else { return nil }
        let parts = str.split(separator: "-")
        guard parts.count == 3,
              let y = Int(parts[0]),
              let m = Int(parts[1]),
              let d = Int(parts[2]) else { return nil }
        return SimpleDate(year: y, month: m, day: d)
    }

    private static func parseSimpleDateTime(_ str: String?) -> SimpleDateTime? {
        guard let str else { return nil }
        let halves = str.split(separator: "T")
        guard halves.count == 2,
              let date = parseSimpleDate(String(halves[0])) else { return nil }
        let tParts = halves[1].split(separator: ":")
        guard let h = Int(tParts[0]) else { return nil }
        let m = tParts.count > 1 ? (Int(tParts[1]) ?? 0) : 0
        return SimpleDateTime(date: date, hour: h, minute: m)
    }

    // MARK: - Raw Decodables

    private struct RawAiFull: Decodable {
        let enabled: Bool
        let legalNotice: String?
        let generatedAt: String?
        let nearestCity: RawNearest?
        let stage: String?
        let confidence: String?
        let predTmaxErr: Double?
        let predTminErr: Double?
        let trainSamples: Int?
        let weights: RawWeights?
        let overview: RawOverview?
        let hourly: RawHourly?
        let weekly: [RawWeekDay]?
        let scoreboard: RawScoreboard?
    }

    private struct RawNearest: Decodable {
        let id: String?
        let name: String?
        let stationId: String?
        let distanceKm: Double?
    }

    private struct RawWeights: Decodable {
        let tmax: [String: Double]?
        let tmin: [String: Double]?
        let rain: [String: Double]?
    }

    private struct RawOverview: Decodable {
        let location: String?
        let current: RawCurrent?
        let days: [RawDay]?
    }

    private struct RawCurrent: Decodable {
        let temp: Double?
        let humidity: Double?
        let pressure: Double?
        let wind: Double?
        let weather: String?
    }

    private struct RawDay: Decodable {
        let label: String?
        let date: String?
        let weather: String?
        let high: Int?
        let low: Int?
        let precip: [Int?]?
        let precipLabels: [String]?
        let wind: String?
    }

    private struct RawHourly: Decodable {
        let location: String?
        let stepHours: Int?
        let points: [RawHourPoint]?
    }

    private struct RawHourPoint: Decodable {
        let time: String?
        let weather: String?
        let temp: Double?
        let rainMm: Double?
        let pop: Int?
        let wind: Double?
        let windDir: String?
        let humidity: Int?
    }

    private struct RawWeekDay: Decodable {
        let date: String?
        let weather: String?
        let high: Int?
        let low: Int?
        let pop: Int?
    }

    private struct RawScoreboard: Decodable {
        let cityName: String?
        let days: Int?
        let rankingMode: String?
        let liveSampleDays: Int?
        let trainSamples: Int?
        let totalObsDays: Int?
        let domesticLoggedDays: Int?
        let ranking: [RawScoreRow]?
        let liveRanking: [RawScoreRow]?
        let backtestRanking: [RawScoreRow]?
    }

    private struct RawScoreRow: Decodable {
        let sourceId: String
        let label: String
        let sampleDays: Int?
        let tmaxDays: Int?
        let tminDays: Int?
        let rainDays: Int?
        let maeTmax: Double?
        let maeTmin: Double?
        let rainHitRate: Double?
        let brierScore: Double?
    }
}
