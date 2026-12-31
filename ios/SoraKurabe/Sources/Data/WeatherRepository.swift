import Foundation

public enum WeatherRepository {
    public static func overview(city: City) async -> WeatherBundle<Overview> {
        await load(city: city, urlOf: { city.overviewURL(for: $0) }, aiExtract: { $0.overview }) { source, html, today in
            switch source {
            case .weathernews: return try WeathernewsParser.overview(html: html, today: today)
            case .yahoo: return try YahooParser.overview(html: html, today: today)
            case .tenki: return try TenkiParser.overview(html: html, today: today)
            case .ai: throw URLError(.unknown)
            }
        }
    }

    public static func hourly(city: City) async -> WeatherBundle<HourlyForecast> {
        await load(city: city, urlOf: { city.hourlyURL(for: $0) }, mobile: { $0 == .yahoo }, aiExtract: { $0.hourly }) { source, html, today in
            switch source {
            case .weathernews: return try WeathernewsParser.hourly(html: html, today: today)
            case .yahoo: return try YahooParser.hourly(html: html, today: today)
            case .tenki: return try TenkiParser.hourly(html: html)
            case .ai: throw URLError(.unknown)
            }
        }
    }

    public static func weekly(city: City) async -> WeatherBundle<[WeekDay]> {
        await load(city: city, urlOf: { city.weeklyURL(for: $0) }, aiExtract: { $0.weekly }) { source, html, today in
            switch source {
            case .weathernews: return try WeathernewsParser.weekly(html: html, today: today)
            case .yahoo: return try YahooParser.weekly(html: html, today: today)
            case .tenki: return try TenkiParser.weekly(html: html, today: today)
            case .ai: throw URLError(.unknown)
            }
        }
    }

    private static func load<T: Sendable>(
        city: City,
        urlOf: @escaping @Sendable (WeatherSource) -> String,
        mobile: @escaping @Sendable (WeatherSource) -> Bool = { _ in false },
        aiExtract: @escaping @Sendable (AiFullPayload) -> T,
        parse: @escaping @Sendable (WeatherSource, String, SimpleDate) throws -> T
    ) async -> WeatherBundle<T> {
        let today = JST.today()
        return await withTaskGroup(of: (WeatherSource, PageCache.Page?, SourceResult<T>?).self) { group in
            for source in WeatherSource.activeCases {
                group.addTask {
                    do {
                        if source == .ai {
                            let payload = try await SoraKurabeAIRepository.shared.load(city: city)
                            if !payload.enabled {
                                // サーバー側で一般公開モード（enabled=false）の場合は取得失敗扱いせず静かに除外
                                return (source, nil, nil)
                            }
                            let meta = PageCache.Page(html: "", fetchedAt: payload.fetchedAt, cached: payload.cached)
                            return (source, meta, .ok(aiExtract(payload)))
                        }
                        let page = try await PageCache.shared.get(url: urlOf(source), mobile: mobile(source))
                        let parsed = try parse(source, page.html, today)
                        return (source, page, .ok(parsed))
                    } catch {
                        return (source, nil, .failed(friendlyError(error)))
                    }
                }
            }

            var results: [WeatherSource: SourceResult<T>] = [:]
            var pages: [PageCache.Page] = []
            for await (source, page, result) in group {
                if let result { results[source] = result }
                if let page { pages.append(page) }
            }

            let oldest = pages.map(\.fetchedAt).min() ?? Date()
            let allCached = !pages.isEmpty && pages.allSatisfy(\.cached)
            return WeatherBundle(results: results, fetchedAt: oldest, cached: allCached)
        }
    }

    public static func friendlyError(_ error: Error) -> String {
        if let urlError = error as? URLError {
            switch urlError.code {
            case .notConnectedToInternet, .cannotFindHost, .cannotConnectToHost, .networkConnectionLost:
                return "ネットワークに接続できません"
            case .timedOut:
                return "タイムアウト"
            default:
                break
            }
        }
        return error.localizedDescription
    }
}
