import Foundation
import CoreLocation

@MainActor
public final class LocationService: NSObject, CLLocationManagerDelegate {
    public static let shared = LocationService()

    private let manager = CLLocationManager()
    private var locationContinuation: CheckedContinuation<CLLocation, Error>?
    private var authContinuation: CheckedContinuation<CLAuthorizationStatus, Never>?

    public override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyKilometer
    }

    public var hasPermission: Bool {
        let st = manager.authorizationStatus
        return st == .authorizedWhenInUse || st == .authorizedAlways
    }

    public func requestPermissionIfNeeded() async -> Bool {
        let st = manager.authorizationStatus
        if st == .authorizedWhenInUse || st == .authorizedAlways { return true }
        if st == .denied || st == .restricted { return false }

        let nextStatus = await withCheckedContinuation { (cont: CheckedContinuation<CLAuthorizationStatus, Never>) in
            self.authContinuation = cont
            self.manager.requestWhenInUseAuthorization()
        }
        return nextStatus == .authorizedWhenInUse || nextStatus == .authorizedAlways
    }

    public func currentCoordinate() async throws -> CLLocationCoordinate2D {
        guard await requestPermissionIfNeeded() else {
            throw NetworkError.message("位置情報の利用が許可されていません。設定アプリから許可してください。")
        }

        let loc: CLLocation = try await withCheckedThrowingContinuation { cont in
            self.locationContinuation = cont
            self.manager.requestLocation()
        }
        return loc.coordinate
    }

    public func cityAtCurrentLocation() async throws -> City {
        let coord = try await currentCoordinate()
        return try await Self.cityAt(lat: coord.latitude, lon: coord.longitude)
    }

    public static func muniCode(lat: Double, lon: Double) async throws -> String? {
        let url = String(format: "https://mreversegeocoder.gsi.go.jp/reverse-geocoder/LonLatToAddress?lat=%.5f&lon=%.5f", lat, lon)
        let (data, _) = try await HTTPClient.fetchBytes(url: url, timeout: 6)
        let body = String(data: data, encoding: .utf8) ?? ""
        return HTMLUtil.firstGroup("\"muniCd\"\\s*:\\s*\"(\\d+)\"", in: body)
    }

    /// 国土地理院(GSI)逆ジオコーダが 502/タイムアウト等で不調な場合、iOS標準の CLGeocoder で市区町村を特定するフォールバック
    private static func fallbackCityViaAppleGeocoder(lat: Double, lon: Double, table: [String: Municipality]) async -> City? {
        let geocoder = CLGeocoder()
        let loc = CLLocation(latitude: lat, longitude: lon)
        guard let placemarks = try? await geocoder.reverseGeocodeLocation(loc, preferredLocale: Locale(identifier: "ja_JP")),
              let pm = placemarks.first else {
            return nil
        }
        let pref = pm.administrativeArea ?? ""
        let candidates = [
            pm.locality,
            pm.subAdministrativeArea,
            pm.subLocality
        ].compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }

        let all = Array(table.values)
        for cand in candidates {
            if let hit = all.first(where: { ($0.name == cand) && (pref.isEmpty || $0.prefName == pref) }) {
                return City(id: HERE_ID, name: hit.name, tenki: hit.tenki, yahoo: hit.yahoo, yahooCity: hit.pageCode, lat: lat, lon: lon)
            }
            // 政令市（例: 大阪市 + 北区）などの部分一致
            if let hit = all.first(where: { ($0.name.hasPrefix(cand) || cand.hasPrefix($0.name)) && (pref.isEmpty || $0.prefName == pref) }) {
                return City(id: HERE_ID, name: hit.name, tenki: hit.tenki, yahoo: hit.yahoo, yahooCity: hit.pageCode, lat: lat, lon: lon)
            }
        }
        return nil
    }

    public static func cityAt(lat: Double, lon: Double) async throws -> City {
        let table = Municipalities.shared.load()
        if let code = try? await muniCode(lat: lat, lon: lon), !code.isEmpty {
            let padded = code.count < 5 ? String(repeating: "0", count: 5 - code.count) + code : code
            let exact = table[padded]
            if let m = exact ?? Municipalities.resolve(table: table, code: padded) {
                let yahooCity = exact?.pageCode ?? String(code.drop(while: { $0 == "0" }))
                return City(
                    id: HERE_ID,
                    name: exact?.name ?? m.name,
                    tenki: m.tenki,
                    yahoo: m.yahoo,
                    yahooCity: yahooCity,
                    lat: lat,
                    lon: lon
                )
            }
        }
        // GSI 502/タイムアウト時は Apple CLGeocoder に自動フォールバック
        if let fallback = await fallbackCityViaAppleGeocoder(lat: lat, lon: lon, table: table) {
            return fallback
        }
        throw NetworkError.message("この場所の市区町村を特定できませんでした")
    }

    // MARK: - CLLocationManagerDelegate

    public nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        Task { @MainActor in
            if status != .notDetermined, let cont = self.authContinuation {
                self.authContinuation = nil
                cont.resume(returning: status)
            }
        }
    }

    public nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last else { return }
        Task { @MainActor in
            if let cont = self.locationContinuation {
                self.locationContinuation = nil
                cont.resume(returning: loc)
            }
        }
    }

    public nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        Task { @MainActor in
            if let cont = self.locationContinuation {
                self.locationContinuation = nil
                cont.resume(throwing: NetworkError.message("現在地を取得できませんでした"))
            }
        }
    }
}
