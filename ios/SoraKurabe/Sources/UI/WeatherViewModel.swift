import Foundation
import Observation
import WidgetKit

public enum Feed: CaseIterable, Hashable, Sendable {
    case overview
    case hourly
    case weekly
    case radar
    case extras

    public var staleSeconds: TimeInterval {
        switch self {
        case .radar: return 5 * 60
        default: return 10 * 60
        }
    }
}

public enum AppTab: String, CaseIterable, Identifiable, Hashable {
    case today
    case radar

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .today: return "天気"
        case .radar: return "レーダー"
        }
    }

    public var systemImage: String {
        switch self {
        case .today: return "cloud.sun.fill"
        case .radar: return "dot.radiowaves.left.and.right"
        }
    }

    public var baseFeeds: [Feed] {
        switch self {
        case .today: return [.overview, .hourly, .extras]
        case .radar: return [.radar]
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

    public var places: [City] = []
    public var locating: Bool = false
    public var addingPlace: Bool = false
    public var locError: String? = nil
    public var rainNotifyOn: Bool = CityPrefs.isRainNotifyEnabled

    private var tasks: [Feed: Task<Void, Never>] = [:]
    private var locatedAt: Date? = nil

    public init() {
        self.city = CityPrefs.currentCity()
        self.places = CityPrefs.savedCities()
        if CityPrefs.selectedCityID() == HERE_ID && LocationService.shared.hasPermission {
            if city.id == HERE_ID {
                loadActiveFeeds(force: true)
            }
            refreshLocation()
        } else {
            loadActiveFeeds(force: true)
        }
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
        activeFeeds.contains { feed in
            switch feed {
            case .overview: return overview.loading
            case .hourly: return hourly.loading
            case .weekly: return weekly.loading
            case .radar: return radar.loading
            case .extras: return extras.loading
            }
        }
    }

    /// 現在の代表天気テキスト（背景の空グラデーション用）
    public var primaryWeatherText: String? {
        guard let b = overview.data else { return nil }
        if let wn = b.results[.weathernews]?.value?.current?.weather { return wn }
        if let tk = b.results[.tenki]?.value?.current?.weather { return tk }
        for s in WeatherSource.allCases {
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
        }
        guard let fetchedAt else { return "3サイト比較" }
        let t = SimpleDateTime(from: fetchedAt).hhmm
        return "\(t) 更新"
    }

    public func selectTab(_ newTab: AppTab) {
        tab = newTab
        loadActiveFeeds(force: false)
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
        cancelAllTasks()
        loadActiveFeeds(force: true)
    }

    public func useLocation() {
        CityPrefs.setSelectedCityID(HERE_ID)
        refreshLocation()
    }

    public func refreshLocation() {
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
                    loadActiveFeeds(force: true)
                }
            } catch {
                locating = false
                locError = WeatherRepository.friendlyError(error)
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
        if isHere && LocationService.shared.hasPermission {
            refreshLocation()
        }
        loadActiveFeeds(force: true)
        // 主要フィードの完了を待つ（Pull-to-refresh のインジケータ用）
        for feed in activeFeeds {
            await tasks[feed]?.value
        }
    }

    public func refreshIfStale() {
        if isHere && LocationService.shared.hasPermission {
            if let last = locatedAt, Date().timeIntervalSince(last) >= 15 * 60 {
                refreshLocation()
            }
        }
        loadActiveFeeds(force: false)
    }

    public func shareText() -> String {
        var lines: [String] = ["\(city.name)の天気（ソラクラベ）"]
        if let ov = overview.data {
            for s in WeatherSource.allCases {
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
                guard !Task.isCancelled, city.id == targetCity.id else { return }
                overview = FeedState(data: b, loading: false, error: nil, loadedAt: Date(), cityId: targetCity.id)
                WidgetCenter.shared.reloadAllTimelines()

            case .hourly:
                let b = await WeatherRepository.hourly(city: targetCity)
                guard !Task.isCancelled, city.id == targetCity.id else { return }
                hourly = FeedState(data: b, loading: false, error: nil, loadedAt: Date(), cityId: targetCity.id)

            case .weekly:
                let b = await WeatherRepository.weekly(city: targetCity)
                guard !Task.isCancelled, city.id == targetCity.id else { return }
                weekly = FeedState(data: b, loading: false, error: nil, loadedAt: Date(), cityId: targetCity.id)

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
        }
    }
}
