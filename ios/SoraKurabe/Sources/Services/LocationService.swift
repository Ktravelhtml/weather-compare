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
        let (data, _) = try await HTTPClient.fetchBytes(url: url)
        let body = String(data: data, encoding: .utf8) ?? ""
        return HTMLUtil.firstGroup("\"muniCd\"\\s*:\\s*\"(\\d+)\"", in: body)
    }

    public static func cityAt(lat: Double, lon: Double) async throws -> City {
        guard let code = try await muniCode(lat: lat, lon: lon), !code.isEmpty else {
            throw NetworkError.message("この場所の市区町村が分かりませんでした")
        }
        let table = Municipalities.shared.load()
        let padded = code.count < 5 ? String(repeating: "0", count: 5 - code.count) + code : code
        let exact = table[padded]
        guard let m = exact ?? Municipalities.resolve(table: table, code: padded) else {
            throw NetworkError.message("この地域（\(code)）には対応していません")
        }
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
