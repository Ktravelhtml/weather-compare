import Foundation

public struct SavedPlace: Codable, Hashable, Sendable {
    public let code: String
    public let lat: Double
    public let lon: Double
}

/// アプリ本体・ウィジェット・バックグラウンド通知で共通の設定ストア
public enum CityPrefs {
    public static let appGroupSuite = "group.app.sorakurabe.shared"
    public static let keyCity = "city"
    public static let keyPlaces = "places_v1"
    public static let keyRainNotify = "rain_notify"
    public static let keyRainLastNotified = "rain_notified_at"

    public static var defaults: UserDefaults {
        UserDefaults(suiteName: appGroupSuite) ?? UserDefaults.standard
    }

    public static func selectedCityID() -> String? {
        defaults.string(forKey: keyCity)
    }

    public static func setSelectedCityID(_ id: String) {
        defaults.set(id, forKey: keyCity)
    }

    public static func currentCity() -> City {
        let id = selectedCityID()
        if id == HERE_ID, let here = cachedHere() {
            return here
        }
        if let id, id.hasPrefix(PLACE_PREFIX) {
            let code = String(id.dropFirst(PLACE_PREFIX.count))
            if let saved = savedPlaces().first(where: { $0.code == code }),
               let m = Municipalities.shared.load()[code] {
                return m.toCity(lat: saved.lat, lon: saved.lon)
            }
        }
        return defaultCity(id: id)
    }

    public static func cachedHere() -> City? {
        let d = defaults
        guard let name = d.string(forKey: "here_name"),
              let tenki = d.string(forKey: "here_tenki"),
              let yahoo = d.string(forKey: "here_yahoo"),
              let ycity = d.string(forKey: "here_ycity"),
              let latStr = d.string(forKey: "here_lat"), let lat = Double(latStr),
              let lonStr = d.string(forKey: "here_lon"), let lon = Double(lonStr)
        else { return nil }
        return City(id: HERE_ID, name: name, tenki: tenki, yahoo: yahoo, yahooCity: ycity, lat: lat, lon: lon)
    }

    public static func saveHere(_ city: City) {
        let d = defaults
        d.set(city.name, forKey: "here_name")
        d.set(city.tenki, forKey: "here_tenki")
        d.set(city.yahoo, forKey: "here_yahoo")
        d.set(city.yahooCity, forKey: "here_ycity")
        d.set(String(city.lat), forKey: "here_lat")
        d.set(String(city.lon), forKey: "here_lon")
    }

    public static func savedPlaces() -> [SavedPlace] {
        guard let data = defaults.data(forKey: keyPlaces),
              let decoded = try? JSONDecoder().decode([SavedPlace].self, from: data) else {
            return []
        }
        return decoded
    }

    public static func addPlace(_ place: SavedPlace) {
        let next = savedPlaces().filter { $0.code != place.code } + [place]
        if let data = try? JSONEncoder().encode(next) {
            defaults.set(data, forKey: keyPlaces)
        }
    }

    public static func removePlace(code: String) {
        let next = savedPlaces().filter { $0.code != code }
        if let data = try? JSONEncoder().encode(next) {
            defaults.set(data, forKey: keyPlaces)
        }
    }

    public static func savedCities() -> [City] {
        let table = Municipalities.shared.load()
        return savedPlaces().compactMap { sv in
            table[sv.code]?.toCity(lat: sv.lat, lon: sv.lon)
        }
    }

    public static var isRainNotifyEnabled: Bool {
        get { defaults.bool(forKey: keyRainNotify) }
        set { defaults.set(newValue, forKey: keyRainNotify) }
    }

    public static var lastRainNotifiedAt: Date? {
        get {
            let ts = defaults.double(forKey: keyRainLastNotified)
            return ts > 0 ? Date(timeIntervalSince1970: ts) : nil
        }
        set {
            defaults.set(newValue?.timeIntervalSince1970 ?? 0, forKey: keyRainLastNotified)
        }
    }
}
