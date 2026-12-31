import Foundation

// MARK: - JST Calendar & Date Helpers

public enum JST {
    public static let timeZone = TimeZone(identifier: "Asia/Tokyo")!

    public static var calendar: Calendar {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        cal.locale = Locale(identifier: "ja_JP")
        return cal
    }

    public static func today() -> SimpleDate {
        SimpleDate(from: Date())
    }

    public static func now() -> SimpleDateTime {
        SimpleDateTime(from: Date())
    }
}

/// 日付のみ（JST の年月日）
public struct SimpleDate: Hashable, Comparable, Codable, Sendable {
    public let year: Int
    public let month: Int
    public let day: Int

    public init(year: Int, month: Int, day: Int) {
        self.year = year
        self.month = month
        self.day = day
    }

    public init(from date: Date) {
        let comps = JST.calendar.dateComponents([.year, .month, .day], from: date)
        self.year = comps.year ?? 2026
        self.month = comps.month ?? 1
        self.day = comps.day ?? 1
    }

    public var toDate: Date {
        var c = DateComponents()
        c.timeZone = JST.timeZone
        c.year = year
        c.month = month
        c.day = day
        c.hour = 0
        c.minute = 0
        c.second = 0
        return JST.calendar.date(from: c) ?? Date()
    }

    public func addingDays(_ days: Int) -> SimpleDate {
        let d = JST.calendar.date(byAdding: .day, value: days, to: toDate) ?? toDate
        return SimpleDate(from: d)
    }

    public func addingMonths(_ months: Int) -> SimpleDate {
        let d = JST.calendar.date(byAdding: .month, value: months, to: toDate) ?? toDate
        return SimpleDate(from: d)
    }

    public func addingYears(_ years: Int) -> SimpleDate {
        let d = JST.calendar.date(byAdding: .year, value: years, to: toDate) ?? toDate
        return SimpleDate(from: d)
    }

    public func atStartOfDay() -> SimpleDateTime {
        SimpleDateTime(date: self, hour: 0, minute: 0)
    }

    public var dayOfYear: Int {
        JST.calendar.ordinality(of: .day, in: .year, for: toDate) ?? 1
    }

    /// 1=日, 2=月 ... 7=土
    public var weekday: Int {
        JST.calendar.component(.weekday, from: toDate)
    }

    public var dowKanji: String {
        let arr = ["日", "月", "火", "水", "木", "金", "土"]
        let idx = max(0, min(6, weekday - 1))
        return arr[idx]
    }

    public var mdText: String {
        "\(month)/\(day)"
    }

    public static func < (lhs: SimpleDate, rhs: SimpleDate) -> Bool {
        if lhs.year != rhs.year { return lhs.year < rhs.year }
        if lhs.month != rhs.month { return lhs.month < rhs.month }
        return lhs.day < rhs.day
    }
}

/// 日時（JST の年月日時分）
public struct SimpleDateTime: Hashable, Comparable, Codable, Sendable {
    public let date: SimpleDate
    public let hour: Int
    public let minute: Int

    public init(date: SimpleDate, hour: Int, minute: Int = 0) {
        self.date = date
        self.hour = hour
        self.minute = minute
    }

    public init(from raw: Date) {
        let comps = JST.calendar.dateComponents([.year, .month, .day, .hour, .minute], from: raw)
        self.date = SimpleDate(
            year: comps.year ?? 2026,
            month: comps.month ?? 1,
            day: comps.day ?? 1
        )
        self.hour = comps.hour ?? 0
        self.minute = comps.minute ?? 0
    }

    public var toDate: Date {
        var c = DateComponents()
        c.timeZone = JST.timeZone
        c.year = date.year
        c.month = date.month
        c.day = date.day
        c.hour = hour
        c.minute = minute
        c.second = 0
        return JST.calendar.date(from: c) ?? Date()
    }

    public func truncatedToHour() -> SimpleDateTime {
        SimpleDateTime(date: date, hour: hour, minute: 0)
    }

    public func addingHours(_ hours: Int) -> SimpleDateTime {
        let d = JST.calendar.date(byAdding: .hour, value: hours, to: toDate) ?? toDate
        return SimpleDateTime(from: d)
    }

    public func addingMinutes(_ minutes: Int) -> SimpleDateTime {
        let d = JST.calendar.date(byAdding: .minute, value: minutes, to: toDate) ?? toDate
        return SimpleDateTime(from: d)
    }

    public func minutesUntil(_ other: SimpleDateTime) -> Int {
        Int(other.toDate.timeIntervalSince(toDate) / 60.0)
    }

    public var hhmm: String {
        String(format: "%d:%02d", hour, minute)
    }

    public static func < (lhs: SimpleDateTime, rhs: SimpleDateTime) -> Bool {
        if lhs.date != rhs.date { return lhs.date < rhs.date }
        if lhs.hour != rhs.hour { return lhs.hour < rhs.hour }
        return lhs.minute < rhs.minute
    }
}

// MARK: - Sources & Cities

/// 個人利用版／一般公開版の独自AI予報切替設定（Android BuildConfig.PRIVATE_AI_FORECAST_ENABLED と統一）
public enum SoraKurabeAIConfig {
    public static var isPrivateAIEnabled: Bool {
        if let raw = Bundle.main.object(forInfoDictionaryKey: "PrivateAIForecastEnabled") as? String {
            let v = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            return v != "false" && v != "0" && v != "no"
        }
        if let b = Bundle.main.object(forInfoDictionaryKey: "PrivateAIForecastEnabled") as? Bool {
            return b
        }
        return true
    }
}

/// 比較する4ソース。並び順は固定（WN → Yahoo → tenki → ソラクラベAI）
public enum WeatherSource: String, CaseIterable, Identifiable, Codable, Sendable {
    case weathernews
    case yahoo
    case tenki
    case ai

    /// 一般公開版（PrivateAIForecastEnabled=false）では独自AIを完全に除外した3社構成を返す
    public static var activeCases: [WeatherSource] {
        SoraKurabeAIConfig.isPrivateAIEnabled ? [.weathernews, .yahoo, .tenki, .ai] : [.weathernews, .yahoo, .tenki]
    }

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .weathernews: return "ウェザーニュース"
        case .yahoo: return "Yahoo!天気"
        case .tenki: return "tenki.jp"
        case .ai: return "ソラクラベAI"
        }
    }

    public var shortLabel: String {
        switch self {
        case .weathernews: return "WN"
        case .yahoo: return "Yahoo"
        case .tenki: return "tenki"
        case .ai: return "ソラクラベAI"
        }
    }
}

public struct City: Identifiable, Hashable, Codable, Sendable {
    public let id: String
    public let name: String
    /// tenki.jp の /forecast/{tenki}/
    public let tenki: String
    /// Yahoo!天気 の /weather/jp/{yahoo}.html
    public let yahoo: String
    /// Yahoo!天気 の市区町村ページ /weather/jp/{yahoo}/{yahooCity}.html
    public let yahooCity: String
    public let lat: Double
    public let lon: Double

    public init(id: String, name: String, tenki: String, yahoo: String, yahooCity: String, lat: Double, lon: Double) {
        self.id = id
        self.name = name
        self.tenki = tenki
        self.yahoo = yahoo
        self.yahooCity = yahooCity
        self.lat = lat
        self.lon = lon
    }

    public func overviewURL(for source: WeatherSource) -> String {
        switch source {
        case .weathernews:
            return "https://weathernews.jp/onebox/\(lat)/\(lon)/"
        case .yahoo:
            return "https://weather.yahoo.co.jp/weather/jp/\(yahoo).html"
        case .tenki:
            return "https://tenki.jp/forecast/\(tenki)/"
        case .ai:
            return "https://34-104-197-20.sslip.io/weather/"
        }
    }

    public func hourlyURL(for source: WeatherSource) -> String {
        switch source {
        case .weathernews:
            return overviewURL(for: source)
        case .yahoo:
            return "https://weather.yahoo.co.jp/weather/jp/\(yahoo)/\(yahooCity).html"
        case .tenki:
            return overviewURL(for: source)
        case .ai:
            return overviewURL(for: source)
        }
    }

    public func weeklyURL(for source: WeatherSource) -> String {
        switch source {
        case .weathernews:
            return overviewURL(for: source)
        case .yahoo:
            return overviewURL(for: source)
        case .tenki:
            return "https://tenki.jp/forecast/\(tenki)/10days.html"
        case .ai:
            return overviewURL(for: source)
        }
    }
}

public let DEFAULT_CITIES: [City] = [
    City(id: "amagasaki", name: "尼崎", tenki: "6/31/6310/28202", yahoo: "28/6310", yahooCity: "28202", lat: 34.7336, lon: 135.4064),
    City(id: "sapporo", name: "札幌", tenki: "1/2/1400/1100", yahoo: "1b/1400", yahooCity: "1101", lat: 43.0618, lon: 141.3545),
    City(id: "sendai", name: "仙台", tenki: "2/7/3410/4100", yahoo: "4/3410", yahooCity: "4101", lat: 38.2682, lon: 140.8694),
    City(id: "tokyo", name: "東京", tenki: "3/16/4410/13101", yahoo: "13/4410", yahooCity: "13101", lat: 35.6895, lon: 139.6917),
    City(id: "yokohama", name: "横浜", tenki: "3/17/4610/14100", yahoo: "14/4610", yahooCity: "14104", lat: 35.4437, lon: 139.6380),
    City(id: "nagoya", name: "名古屋", tenki: "5/26/5110/23100", yahoo: "23/5110", yahooCity: "23106", lat: 35.1815, lon: 136.9066),
    City(id: "kyoto", name: "京都", tenki: "6/29/6110/26100", yahoo: "26/6110", yahooCity: "26104", lat: 35.0116, lon: 135.7681),
    City(id: "osaka", name: "大阪", tenki: "6/30/6200/27100", yahoo: "27/6200", yahooCity: "27127", lat: 34.6937, lon: 135.5023),
    City(id: "kobe", name: "神戸", tenki: "6/31/6310/28100", yahoo: "28/6310", yahooCity: "28110", lat: 34.6901, lon: 135.1955),
    City(id: "hiroshima", name: "広島", tenki: "7/37/6710/34100", yahoo: "34/6710", yahooCity: "34101", lat: 34.3853, lon: 132.4553),
    City(id: "fukuoka", name: "福岡", tenki: "9/43/8210/40130", yahoo: "40/8210", yahooCity: "40133", lat: 33.5904, lon: 130.4017),
]

public func defaultCity(id: String?) -> City {
    DEFAULT_CITIES.first(where: { $0.id == id }) ?? DEFAULT_CITIES.first(where: { $0.id == "tokyo" })!
}

// MARK: - Forecast Models

public struct CurrentObservation: Sendable, Hashable {
    public let temp: Double?
    public let humidity: Double?
    public let pressure: Double?
    public let wind: Double?
    public let weather: String?
    public let tempDiff: Double?

    public init(temp: Double?, humidity: Double?, pressure: Double?, wind: Double?, weather: String?, tempDiff: Double? = nil) {
        self.temp = temp
        self.humidity = humidity
        self.pressure = pressure
        self.wind = wind
        self.weather = weather
        self.tempDiff = tempDiff
    }
}

public struct DayForecast: Sendable, Hashable {
    public let label: String
    public let date: SimpleDate?
    public let weather: String
    public let high: Int?
    public let low: Int?
    /// nil は「発表なし（---）」。0 とは区別する
    public let precip: [Int?]
    public let precipLabels: [String]
    public let wind: String?
    public let wave: String?
    public let highDiff: Int?
    public let lowDiff: Int?

    public init(
        label: String,
        date: SimpleDate?,
        weather: String,
        high: Int?,
        low: Int?,
        precip: [Int?],
        precipLabels: [String],
        wind: String? = nil,
        wave: String? = nil,
        highDiff: Int? = nil,
        lowDiff: Int? = nil
    ) {
        self.label = label
        self.date = date
        self.weather = weather
        self.high = high
        self.low = low
        self.precip = precip
        self.precipLabels = precipLabels
        self.wind = wind
        self.wave = wave
        self.highDiff = highDiff
        self.lowDiff = lowDiff
    }
}

public struct Overview: Sendable, Hashable {
    public let location: String?
    public let current: CurrentObservation?
    public let days: [DayForecast]
}

public struct HourPoint: Sendable, Hashable, Identifiable {
    public var id: SimpleDateTime { time }
    public let time: SimpleDateTime
    public let weather: String
    public let temp: Double?
    public let rainMm: Double?
    public let pop: Int?
    public let wind: Double?
    public let windDir: String?
    public let humidity: Int?

    public init(
        time: SimpleDateTime,
        weather: String,
        temp: Double?,
        rainMm: Double?,
        pop: Int? = nil,
        wind: Double? = nil,
        windDir: String? = nil,
        humidity: Int? = nil
    ) {
        self.time = time
        self.weather = weather
        self.temp = temp
        self.rainMm = rainMm
        self.pop = pop
        self.wind = wind
        self.windDir = windDir
        self.humidity = humidity
    }
}

public struct HourlyForecast: Sendable, Hashable {
    public let location: String?
    public let points: [HourPoint]
    public let stepHours: Int
}

public struct WeekDay: Sendable, Hashable, Identifiable {
    public var id: SimpleDate { date }
    public let date: SimpleDate
    public let weather: String
    public let high: Int?
    public let low: Int?
    public let pop: Int?
}

public enum SourceResult<T: Sendable>: Sendable {
    case ok(T)
    case failed(String)

    public var value: T? {
        if case .ok(let v) = self { return v }
        return nil
    }

    public var errorMessage: String? {
        if case .failed(let e) = self { return e }
        return nil
    }
}

public struct WeatherBundle<T: Sendable>: Sendable {
    public let results: [WeatherSource: SourceResult<T>]
    public let fetchedAt: Date
    public let cached: Bool
}

// MARK: - Directions & Formatting

public let DIRS16: [String] = [
    "北", "北北東", "北東", "東北東", "東", "東南東", "南東", "南南東",
    "南", "南南西", "南西", "西南西", "西", "西北西", "北西", "北北西"
]

public func dirDegrees(_ dir: String?) -> Double? {
    guard let trimmed = dir?.trimmingCharacters(in: .whitespacesAndNewlines),
          let idx = DIRS16.firstIndex(of: trimmed) else { return nil }
    return Double(idx) * 22.5
}

public func formatTemp1(_ value: Double) -> String {
    let rounded = value.rounded()
    if abs(value - rounded) < 0.05 {
        return "\(Int(rounded))"
    }
    return String(format: "%.1f", value)
}

public func signedInt(_ v: Int) -> String {
    if v > 0 { return "+\(v)" }
    if v < 0 { return "−\(-v)" }
    return "±0"
}

public func signedDouble(_ v: Double) -> String {
    if v > 0 { return "+\(formatTemp1(v))" }
    if v < 0 { return "−\(formatTemp1(-v))" }
    return "±0"
}

public func tempRangeText(_ values: [Int]) -> String {
    guard let lo = values.min(), let hi = values.max() else { return "—" }
    return lo == hi ? "\(lo)°" : "\(lo)–\(hi)°"
}
