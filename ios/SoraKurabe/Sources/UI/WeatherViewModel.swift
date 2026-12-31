import Foundation
import Observation
import WidgetKit

public enum Feed: CaseIterable, Hashable, Sendable {
    case overview
    case hourly
    case weekly
    case radar
    case extras
    case pressure
    case env

    public var staleSeconds: TimeInterval {
        switch self {
        case .radar: return 5 * 60
        case .pressure: return 15 * 60
        default: return 10 * 60
        }
    }
}

public enum AppTab: String, CaseIterable, Identifiable, Hashable {
    case today
    case radar
    case disaster
    case news
    case ai

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .today: return "天気"
        case .radar: return "レーダー"
        case .disaster: return "防災"
        case .news: return "ニュース"
        case .ai: return "ソラAI"
        }
    }

    public var systemImage: String {
        switch self {
        case .today: return "cloud.sun.fill"
        case .radar: return "dot.radiowaves.left.and.right"
        case .disaster: return "exclamationmark.shield.fill"
        case .news: return "newspaper.fill"
        case .ai: return "sparkles"
        }
    }

    public var baseFeeds: [Feed] {
        switch self {
        case .today: return [.overview, .hourly, .extras, .pressure, .env]
        case .radar: return [.radar, .env]
        case .disaster: return [.extras, .env]
        case .news: return []
        case .ai: return []
        }
    }
}

public enum ForecastSeg: String, CaseIterable, Identifiable, Hashable {
    case fiveMin
    case hourly
    case days
    case week

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .fiveMin: return "5分ごと"
        case .hourly: return "1時間ごと"
        case .days: return "今日明日"
        case .week: return "週間"
        }
    }

    public var feed: Feed {
        switch self {
        case .fiveMin: return .radar
        case .hourly: return .hourly
        case .days: return .overview
        case .week: return .weekly
        }
    }
}

public struct FeedState<D: Sendable>: Sendable {
    public var data: D? = nil
    public var loading: Bool = false
    public var error: String? = nil
    public var loadedAt: Date? = nil
    public var cityId: String? = nil
}

@MainActor
@Observable
public final class WeatherViewModel {
    public var city: City
    public var tab: AppTab = .today
    public var seg: ForecastSeg = .hourly

    public var overview = FeedState<WeatherBundle<Overview>>()
    public var hourly = FeedState<WeatherBundle<HourlyForecast>>()
    public var weekly = FeedState<WeatherBundle<[WeekDay]>>()
    public var radar = FeedState<Nowcast>()
    public var extras = FeedState<Extras>()
    public var pressure = FeedState<PressureForecast>()
    public var env = FeedState<EnvironmentBundle>()
    public var news = FeedState<NewsBundle>()
    public var disaster = FeedState<DisasterBundle>()

    public var aiBriefing: String? = nil
    public var aiBriefingCityId: String? = nil
    public var aiBriefingLoading: Bool = false
    public var aiBriefingError: String? = nil
    public var aiChatMessages: [SoraAIMessage] = []
    public var aiChatLoading: Bool = false
    public var aiMeta: AiFullPayload? = nil
    private var aiBriefingTask: Task<Void, Never>? = nil

    public var places: [City] = []
    public var locating: Bool = false
    public var addingPlace: Bool = false
    public var locError: String? = nil
    public var rainNotifyOn: Bool = CityPrefs.isRainNotifyEnabled

    private var tasks: [Feed: Task<Void, Never>] = [:]
    private var newsTask: Task<Void, Never>? = nil
    private var disasterTask: Task<Void, Never>? = nil
    private var locatedAt: Date? = nil

    public init() {
        self.city = CityPrefs.currentCity()
        self.places = CityPrefs.savedCities()
        let savedId = CityPrefs.selectedCityID()
        if savedId == nil {
            // 初回起動はデフォルトで現在地の位置情報を要求して天気を表示
            loadActiveFeeds(force: true)
            useLocation()
        } else if savedId == HERE_ID && LocationService.shared.hasPermission {
            if city.id == HERE_ID {
                loadActiveFeeds(force: true)
            }
            refreshLocation(silent: CityPrefs.cachedHere() != nil)
        } else {
            loadActiveFeeds(force: true)
        }
        loadNews(force: true)
        loadDisaster(force: true)
    }

    public var isHere: Bool { city.id == HERE_ID }

    public var activeFeeds: [Feed] {
        if tab == .today {
            var list = tab.baseFeeds
            if !list.contains(seg.feed) { list.append(seg.feed) }
            return list
        }
        return tab.baseFeeds
    }

    public var anyLoading: Bool {
        if tab == .disaster && disaster.loading { return true }
        if tab == .news && (news.loading || disaster.loading) { return true }
        if tab == .ai && aiBriefingLoading { return true }
        return activeFeeds.contains { feed in
            switch feed {
            case .overview: return overview.loading
            case .hourly: return hourly.loading
            case .weekly: return weekly.loading
            case .radar: return radar.loading
            case .extras: return extras.loading
            case .pressure: return pressure.loading
            case .env: return env.loading
            }
        }
    }

    /// 現在の代表天気テキスト（背景の空グラデーション用）
    public var primaryWeatherText: String? {
        guard let b = overview.data else { return nil }
        if let wn = b.results[.weathernews]?.value?.current?.weather { return wn }
        if let tk = b.results[.tenki]?.value?.current?.weather { return tk }
        for s in WeatherSource.activeCases {
            if let d = b.results[s]?.value?.days.first?.weather, !d.isEmpty { return d }
        }
        return nil
    }

    public var subtitleText: String {
        if locating { return "現在地を取得中..." }
        if anyLoading { return "更新中..." }
        let fetchedAt: Date?
        switch tab {
        case .today: fetchedAt = overview.data?.fetchedAt ?? hourly.data?.fetchedAt
        case .radar: fetchedAt = radar.data?.fetchedAt
        case .disaster: fetchedAt = disaster.data?.fetchedAt
        case .news: fetchedAt = news.data?.fetchedAt
        case .ai: return "\(city.name)のAI分析"
        }
        guard let fetchedAt else { return tab == .disaster ? "気象庁 防災情報" : (tab == .news ? "気象ニュース・防災" : "4社比較") }
        let t = SimpleDateTime(from: fetchedAt).hhmm
        return "\(t) 更新"
    }

    public var consensusReport: ConsensusReport? {
        ConsensusAnalyzer.analyze(overview: overview.data, hourly: hourly.data)
    }

    public var clothingAdvice: ClothingAdvice? {
        let ov = overview.data
        let cur = ov?.results[.tenki]?.value?.current?.temp != nil
            ? ov?.results[.tenki]?.value?.current
            : ov?.results[.weathernews]?.value?.current
        let todays = WeatherSource.activeCases.compactMap { ov?.results[$0]?.value?.days.first }
        let avgHigh = todays.compactMap(\.high).isEmpty ? nil : todays.compactMap(\.high).reduce(0, +) / todays.compactMap(\.high).count
        let avgLow = todays.compactMap(\.low).isEmpty ? nil : todays.compactMap(\.low).reduce(0, +) / todays.compactMap(\.low).count
        let windMs = cur?.wind
            ?? hourly.data?.results[.weathernews]?.value?.points.first?.wind
            ?? hourly.data?.results[.tenki]?.value?.points.first?.wind
        return ComfortCalculator.evaluate(
            temp: cur?.temp,
            humidity: cur?.humidity,
            windMs: windMs,
            openMeteoApparent: pressure.data?.currentApparentTemp,
            dailyHigh: avgHigh,
            dailyLow: avgLow
        )
    }

    /// クイック切替・スワイプ用のピン留め地点一覧
    public var quickSwitchCities: [City] {
        var list: [City] = []
        if let here = CityPrefs.cachedHere() {
            list.append(here)
        }
        for p in places where !list.contains(where: { $0.id == p.id }) {
            list.append(p)
        }
        if !list.contains(where: { $0.id == city.id }) {
            list.append(city)
        }
        return list
    }

    public func switchCityByOffset(_ delta: Int) {
        let list = quickSwitchCities
        guard list.count > 1, let idx = list.firstIndex(where: { $0.id == city.id }) else { return }
        let nextIdx = (idx + delta + list.count) % list.count
        selectCity(list[nextIdx].id)
    }

    public func buildAIContext() -> String {
        var lines: [String] = ["地点: \(city.name)"]
        if let ov = overview.data {
            for s in WeatherSource.activeCases {
                if let val = ov.results[s]?.value {
                    if let cur = val.current, let t = cur.temp {
                        lines.append("\(s.shortLabel)現在: \(cur.weather ?? "") \(formatTemp1(t))℃ 湿度\(cur.humidity.map { "\(Int($0))%" } ?? "不明")")
                    }
                    if let d0 = val.days.first {
                        let maxPop = d0.precip.compactMap { $0 }.max()
                        lines.append("\(s.shortLabel)今日: \(d0.weather) 最高\(d0.high.map { "\($0)℃" } ?? "—") 最低\(d0.low.map { "\($0)℃" } ?? "—") 最大降水確率\(maxPop.map { "\($0)%" } ?? "—")")
                    }
                    if val.days.count > 1 {
                        let d1 = val.days[1]
                        lines.append("\(s.shortLabel)明日: \(d1.weather) 最高\(d1.high.map { "\($0)℃" } ?? "—") 最低\(d1.low.map { "\($0)℃" } ?? "—")")
                    }
                }
            }
        }
        if let c = consensusReport {
            lines.append("4社一致度: \(c.score)% (\(c.headline): \(c.detail))")
        }
        if let m = aiMeta {
            let top = m.scoreboard.ranking.first?.label ?? "—"
            let errPart: String
            if let hiE = m.predTmaxErr, let loE = m.predTminErr {
                errPart = "予測幅 最高±\(String(format: "%.1f", hiE))℃ / 最低±\(String(format: "%.1f", loE))℃ "
            } else {
                errPart = ""
            }
            lines.append("独自AI(ソラクラベAI \(m.stage)): \(errPart)信頼度:\(m.confidence)")
            if let aiRow = m.scoreboard.ranking.first(where: { $0.sourceId == "ai_blend" }), let mae = aiRow.maeTmax {
                let modeTag = m.scoreboard.rankingMode == "live" ? "実運用30日成績" : "過去30日検証参考"
                lines.append("\(modeTag)(\(m.scoreboard.cityName)): ソラクラベAI 最高MAE \(String(format: "%.2f", mae))℃ (1位:\(top))")
            }
        }
        if let cloth = clothingAdvice {
            lines.append("体感温度: \(formatTemp1(cloth.feelsLike))℃ おすすめ服装: \(cloth.title)")
            if let heat = cloth.heatstroke {
                lines.append("熱中症警戒: \(heat.rawValue)")
            }
        }
        if let p = pressure.data {
            let hpaStr = p.currentHpa.map { String(format: "%.1fhPa", $0) } ?? "不明"
            let dropStr = String(format: "%.1fhPa", p.maxDrop6h)
            lines.append("気圧: 現在\(hpaStr) 6時間最大変化\(dropStr) リスク:\(p.risk.rawValue)")
            if let uv = p.maxUVToday {
                lines.append("最大UV指数: \(String(format: "%.1f", uv))")
            }
        }
        if let alerts = extras.data?.alerts, !alerts.isEmpty {
            lines.append("気象庁警報注意報: \(alerts.map(\.name).joined(separator: "・"))")
        }
        return lines.joined(separator: "\n")
    }

    public func loadAIBriefing(force: Bool = false) {
        guard SoraAIService.isConfigured else { return }
        guard overview.data != nil else { return }
        if !force && aiBriefingCityId == city.id && aiBriefing != nil { return }
        aiBriefingTask?.cancel()
        let targetCityId = city.id
        let ctx = buildAIContext()
        aiBriefingLoading = true
        aiBriefingError = nil
        aiBriefingTask = Task {
            do {
                let text = try await SoraAIService.shared.generateBriefing(cityId: targetCityId, context: ctx, force: force)
                guard !Task.isCancelled, city.id == targetCityId else { return }
                aiBriefing = text
                aiBriefingCityId = targetCityId
                aiBriefingLoading = false
            } catch {
                guard !Task.isCancelled else { return }
                aiBriefingLoading = false
                aiBriefingError = error.localizedDescription
            }
        }
    }

    public func askSoraAI(_ question: String) {
        let q = question.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty, !aiChatLoading else { return }
        let history = aiChatMessages
        aiChatMessages.append(SoraAIMessage(role: .user, text: q))
        aiChatLoading = true
        let ctx = buildAIContext()
        Task {
            do {
                let ans = try await SoraAIService.shared.ask(question: q, context: ctx, history: history)
                aiChatMessages.append(SoraAIMessage(role: .assistant, text: ans))
                aiChatLoading = false
            } catch {
                aiChatMessages.append(SoraAIMessage(role: .assistant, text: "ごめんなさい、うまく取得できませんでした（\(error.localizedDescription)）"))
                aiChatLoading = false
            }
        }
    }

    public func selectTab(_ newTab: AppTab) {
        tab = newTab
        switch newTab {
        case .disaster:
            loadDisaster(force: false)
            loadActiveFeeds(force: false)
        case .news:
            loadNews(force: false)
            loadDisaster(force: false)
        case .ai:
            loadAIBriefing(force: false)
        default:
            loadActiveFeeds(force: false)
        }
    }

    public func selectSeg(_ newSeg: ForecastSeg) {
        seg = newSeg
        loadActiveFeeds(force: false)
    }

    public func selectCity(_ id: String) {
        if id == HERE_ID {
            useLocation()
            return
        }
        if id == city.id { return }
        CityPrefs.setSelectedCityID(id)
        let target = places.first(where: { $0.id == id }) ?? defaultCity(id: id)
        city = target
        aiBriefing = nil
        aiBriefingCityId = nil
        aiChatMessages = []
        aiMeta = nil
        cancelAllTasks()
        loadActiveFeeds(force: true)
    }

    public func useLocation() {
        CityPrefs.setSelectedCityID(HERE_ID)
        if let cached = CityPrefs.cachedHere(), city.id != HERE_ID {
            city = cached
            aiBriefing = nil
            aiBriefingCityId = nil
            aiChatMessages = []
            aiMeta = nil
            cancelAllTasks()
            loadActiveFeeds(force: false)
        }
        // 直近5分以内に位置取得済みなら不要なGPS再取得をスキップしてガクガクを防止
        if let last = locatedAt, Date().timeIntervalSince(last) < 300, city.id == HERE_ID {
            return
        }
        refreshLocation(silent: CityPrefs.cachedHere() != nil)
    }

    public func refreshLocation(silent: Bool = false) {
        if locating { return }
        locating = true
        locError = nil
        Task {
            do {
                let c = try await LocationService.shared.cityAtCurrentLocation()
                locatedAt = Date()
                CityPrefs.saveHere(c)
                guard CityPrefs.selectedCityID() == HERE_ID else {
                    locating = false
                    return
                }
                let same = city.id == HERE_ID && city.tenki == c.tenki && city.yahooCity == c.yahooCity
                city = c
                locating = false
                if !same {
                    cancelAllTasks()
                    overview = FeedState()
                    hourly = FeedState()
                    weekly = FeedState()
                    radar = FeedState()
                    extras = FeedState()
                    pressure = FeedState()
                    aiBriefing = nil
                    aiBriefingCityId = nil
                    loadActiveFeeds(force: true)
                }
            } catch {
                locating = false
                // バックグラウンド更新やキャッシュ済み現在地がある場合は邪魔なエラーダイアログを出さない
                if !silent {
                    locError = WeatherRepository.friendlyError(error)
                }
                if !isHere && overview.data == nil {
                    loadActiveFeeds(force: true)
                }
            }
        }
    }

    public func addPlace(_ m: Municipality) {
        if addingPlace { return }
        addingPlace = true
        locError = nil
        Task {
            do {
                let (lat, lon) = try await Municipalities.locate(m)
                CityPrefs.addPlace(SavedPlace(code: m.code, lat: lat, lon: lon))
                places = CityPrefs.savedCities()
                addingPlace = false
                selectCity(PLACE_PREFIX + m.code)
            } catch {
                addingPlace = false
                locError = WeatherRepository.friendlyError(error)
            }
        }
    }

    public func removePlace(id: String) {
        let code = id.hasPrefix(PLACE_PREFIX) ? String(id.dropFirst(PLACE_PREFIX.count)) : id
        CityPrefs.removePlace(code: code)
        places = CityPrefs.savedCities()
    }

    public func setRainNotify(_ on: Bool) {
        Task {
            let granted = on ? await RainAlertManager.shared.requestPermission() : true
            let finalState = on && granted
            CityPrefs.isRainNotifyEnabled = finalState
            rainNotifyOn = finalState
            RainAlertManager.shared.updateSchedule()
            if on && !granted {
                locError = "通知の許可が必要です。設定アプリから通知をオンにしてください。"
            }
        }
    }

    public func refresh() async {
        if tab == .disaster {
            loadDisaster(force: true)
            await disasterTask?.value
            return
        }
        if tab == .news {
            loadNews(force: true)
            loadDisaster(force: true)
            await newsTask?.value
            await disasterTask?.value
            return
        }
        if tab == .ai {
            loadAIBriefing(force: true)
            return
        }
        if isHere && LocationService.shared.hasPermission {
            refreshLocation(silent: CityPrefs.cachedHere() != nil)
        }
        loadActiveFeeds(force: true)
        loadDisaster(force: false)
        // 主要フィードの完了を待つ（Pull-to-refresh のインジケータ用）
        for feed in activeFeeds {
            await tasks[feed]?.value
        }
    }

    public func refreshIfStale() {
        if isHere && LocationService.shared.hasPermission {
            if let last = locatedAt, Date().timeIntervalSince(last) >= 15 * 60 {
                refreshLocation(silent: CityPrefs.cachedHere() != nil)
            }
        }
        loadActiveFeeds(force: false)
        loadNews(force: false)
        loadDisaster(force: false)
    }

    public func loadDisaster(force: Bool = false) {
        if let existing = disasterTask, !existing.isCancelled { return }
        if !force, let loaded = disaster.loadedAt, disaster.data != nil,
           Date().timeIntervalSince(loaded) < DisasterRepository.ttlSeconds {
            return
        }
        disaster.loading = true
        disaster.error = nil
        disasterTask = Task {
            defer { disasterTask = nil }
            let bundle = await DisasterRepository.load(force: force)
            guard !Task.isCancelled else { return }
            disaster = FeedState(data: bundle, loading: false, error: nil, loadedAt: Date(), cityId: nil)
        }
    }

    public func loadNews(force: Bool = false) {
        if let existing = newsTask, !existing.isCancelled { return }
        if !force, let loaded = news.loadedAt, news.data != nil,
           Date().timeIntervalSince(loaded) < NewsRepository.ttlSeconds {
            return
        }
        news.loading = true
        news.error = nil
        newsTask = Task {
            defer { newsTask = nil }
            let bundle = await NewsRepository.load(force: force)
            guard !Task.isCancelled else { return }
            news = FeedState(data: bundle, loading: false, error: nil, loadedAt: Date(), cityId: nil)
        }
    }

    public func shareText() -> String {
        var lines: [String] = ["\(city.name)の天気（ソラクラベ）"]
        if let ov = overview.data {
            for s in WeatherSource.activeCases {
                if let data = ov.results[s]?.value, let today = data.days.first {
                    let hi = today.high.map { "\($0)°" } ?? "—"
                    let lo = today.low.map { "\($0)°" } ?? "—"
                    lines.append("・\(s.shortLabel): \(today.weather) \(hi)/\(lo)")
                }
            }
        }
        return lines.joined(separator: "\n")
    }

    // MARK: - Internal Loading

    private func cancelAllTasks() {
        for (_, t) in tasks { t.cancel() }
        tasks.removeAll()
        aiBriefingTask?.cancel()
        aiBriefingTask = nil
    }

    private func needsLoad(_ feed: Feed) -> Bool {
        let cid: String?
        let loadedAt: Date?
        switch feed {
        case .overview: (cid, loadedAt) = (overview.cityId, overview.loadedAt)
        case .hourly: (cid, loadedAt) = (hourly.cityId, hourly.loadedAt)
        case .weekly: (cid, loadedAt) = (weekly.cityId, weekly.loadedAt)
        case .radar: (cid, loadedAt) = (radar.cityId, radar.loadedAt)
        case .extras: (cid, loadedAt) = (extras.cityId, extras.loadedAt)
        case .pressure: (cid, loadedAt) = (pressure.cityId, pressure.loadedAt)
        case .env: (cid, loadedAt) = (env.cityId, env.loadedAt)
        }
        if cid != city.id { return true }
        guard let loadedAt else { return true }
        return Date().timeIntervalSince(loadedAt) >= feed.staleSeconds
    }

    private func loadActiveFeeds(force: Bool) {
        for feed in activeFeeds {
            if force || needsLoad(feed) {
                load(feed)
            }
        }
    }

    private func load(_ feed: Feed) {
        if let existing = tasks[feed], !existing.isCancelled {
            return
        }
        let targetCity = city
        setLoading(feed, true)
        tasks[feed] = Task {
            defer { tasks[feed] = nil }
            switch feed {
            case .overview:
                let b = await WeatherRepository.overview(city: targetCity)
                let meta = await SoraKurabeAIRepository.shared.cachedPayload(for: targetCity)
                guard !Task.isCancelled, city.id == targetCity.id else { return }
                overview = FeedState(data: b, loading: false, error: nil, loadedAt: Date(), cityId: targetCity.id)
                if let meta { aiMeta = meta }
                WidgetCenter.shared.reloadAllTimelines()
                loadAIBriefing(force: false)

            case .hourly:
                let b = await WeatherRepository.hourly(city: targetCity)
                let meta = await SoraKurabeAIRepository.shared.cachedPayload(for: targetCity)
                guard !Task.isCancelled, city.id == targetCity.id else { return }
                hourly = FeedState(data: b, loading: false, error: nil, loadedAt: Date(), cityId: targetCity.id)
                if let meta { aiMeta = meta }

            case .weekly:
                let b = await WeatherRepository.weekly(city: targetCity)
                let meta = await SoraKurabeAIRepository.shared.cachedPayload(for: targetCity)
                guard !Task.isCancelled, city.id == targetCity.id else { return }
                weekly = FeedState(data: b, loading: false, error: nil, loadedAt: Date(), cityId: targetCity.id)
                if let meta { aiMeta = meta }

            case .radar:
                do {
                    let n = try await NowcastRepository.load(city: targetCity)
                    guard !Task.isCancelled, city.id == targetCity.id else { return }
                    radar = FeedState(data: n, loading: false, error: nil, loadedAt: Date(), cityId: targetCity.id)
                } catch {
                    guard !Task.isCancelled else { return }
                    radar.loading = false
                    radar.error = WeatherRepository.friendlyError(error)
                    radar.loadedAt = Date()
                }

            case .extras:
                let ex = await ExtrasRepository.load(city: targetCity)
                guard !Task.isCancelled, city.id == targetCity.id else { return }
                extras = FeedState(data: ex, loading: false, error: nil, loadedAt: Date(), cityId: targetCity.id)

            case .pressure:
                do {
                    let p = try await PressureRepository.fetch(city: targetCity)
                    guard !Task.isCancelled, city.id == targetCity.id else { return }
                    pressure = FeedState(data: p, loading: false, error: nil, loadedAt: Date(), cityId: targetCity.id)
                } catch {
                    guard !Task.isCancelled else { return }
                    pressure.loading = false
                    pressure.error = WeatherRepository.friendlyError(error)
                    pressure.loadedAt = Date()
                }

            case .env:
                let b = await EnvironmentRepository.load(city: targetCity)
                guard !Task.isCancelled, city.id == targetCity.id else { return }
                env = FeedState(data: b, loading: false, error: nil, loadedAt: Date(), cityId: targetCity.id)
            }
        }
    }

    private func setLoading(_ feed: Feed, _ flag: Bool) {
        switch feed {
        case .overview: overview.loading = flag; if flag { overview.error = nil }
        case .hourly: hourly.loading = flag; if flag { hourly.error = nil }
        case .weekly: weekly.loading = flag; if flag { weekly.error = nil }
        case .radar: radar.loading = flag; if flag { radar.error = nil }
        case .extras: extras.loading = flag; if flag { extras.error = nil }
        case .pressure: pressure.loading = flag; if flag { pressure.error = nil }
        case .env: env.loading = flag; if flag { env.error = nil }
        }
    }
}
