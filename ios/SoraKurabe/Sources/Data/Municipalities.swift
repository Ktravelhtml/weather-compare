import Foundation

public let HERE_ID = "here"
public let PLACE_PREFIX = "m:"

public let PREFECTURES: [String] = [
    "北海道", "青森県", "岩手県", "宮城県", "秋田県", "山形県", "福島県", "茨城県", "栃木県", "群馬県",
    "埼玉県", "千葉県", "東京都", "神奈川県", "新潟県", "富山県", "石川県", "福井県", "山梨県", "長野県",
    "岐阜県", "静岡県", "愛知県", "三重県", "滋賀県", "京都府", "大阪府", "兵庫県", "奈良県", "和歌山県",
    "鳥取県", "島根県", "岡山県", "広島県", "山口県", "徳島県", "香川県", "愛媛県", "高知県", "福岡県",
    "佐賀県", "長崎県", "熊本県", "大分県", "宮崎県", "鹿児島県", "沖縄県"
]

public struct Municipality: Identifiable, Hashable, Sendable {
    public var id: String { code }
    public let code: String
    public let name: String
    public let tenki: String
    public let yahoo: String

    public var pageCode: String {
        tenki.components(separatedBy: "/").last ?? code
    }

    public var prefName: String {
        let prefix = Int(code.prefix(2)) ?? 0
        let idx = prefix - 1
        guard idx >= 0 && idx < PREFECTURES.count else { return "" }
        return PREFECTURES[idx]
    }

    public func toCity(lat: Double, lon: Double) -> City {
        City(id: PLACE_PREFIX + code, name: name, tenki: tenki, yahoo: yahoo, yahooCity: pageCode, lat: lat, lon: lon)
    }
}

public final class Municipalities: @unchecked Sendable {
    public static let shared = Municipalities()

    private let lock = NSLock()
    private var cachedTable: [String: Municipality]?

    private static let designatedCities: [Int] = [
        1100, 4100, 11100, 12100, 14100, 14130, 14150, 15100, 22100, 22130,
        23100, 26100, 27100, 27140, 28100, 33100, 34100, 40100, 40130, 43100
    ]

    public func load() -> [String: Municipality] {
        lock.lock()
        defer { lock.unlock() }
        if let cachedTable { return cachedTable }

        var dict: [String: Municipality] = [:]
        if let url = Bundle.main.url(forResource: "municipalities", withExtension: "tsv"),
           let text = try? String(contentsOf: url, encoding: .utf8) {
            for line in text.split(whereSeparator: \.isNewline) {
                let cols = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
                if cols.count >= 4 {
                    let m = Municipality(code: cols[0], name: cols[1], tenki: cols[2], yahoo: cols[3])
                    dict[m.code] = m
                }
            }
        }
        cachedTable = dict
        return dict
    }

    public static func designatedCityOf(_ code: String) -> String? {
        guard let n = Int(code) else { return nil }
        guard let match = designatedCities.last(where: { $0 < n && (n - $0) < 100 && ($0 / 1000) == (n / 1000) }) else {
            return nil
        }
        return String(format: "%05d", match)
    }

    public static func resolve(table: [String: Municipality], code: String) -> Municipality? {
        let c = code.count < 5 ? String(repeating: "0", count: 5 - code.count) + code : code
        if let exact = table[c] { return exact }
        if let cityCode = designatedCityOf(c) { return table[cityCode] }
        return nil
    }

    public static func search(table: [String: Municipality], query: String, limit: Int = 60) -> [Municipality] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "　", with: " ")
        if q.isEmpty { return [] }
        let words = q.split(separator: " ").map(String.init).filter { !$0.isEmpty }
        guard let firstWord = words.first else { return [] }

        let filtered = table.values.filter { m in
            words.allSatisfy { w in m.name.contains(w) || m.prefName.contains(w) }
        }
        let sorted = filtered.sorted { a, b in
            let aStarts = a.name.hasPrefix(firstWord)
            let bStarts = b.name.hasPrefix(firstWord)
            if aStarts != bStarts { return aStarts }
            return a.code < b.code
        }
        return Array(sorted.prefix(limit))
    }

    public static func locate(_ m: Municipality) async throws -> (Double, Double) {
        let rawQuery = m.prefName + m.name
        let encoded = rawQuery.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? rawQuery
        let (data, _) = try await HTTPClient.fetchBytes(url: "https://msearch.gsi.go.jp/address-search/AddressSearch?q=\(encoded)")
        guard let arr = try JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            throw NetworkError.message("\(m.name)の位置が見つかりませんでした")
        }
        for feature in arr {
            let props = feature["properties"] as? [String: Any]
            let title = props?["title"] as? String ?? ""
            if !title.contains(m.name) { continue }
            if let geom = feature["geometry"] as? [String: Any],
               let coords = geom["coordinates"] as? [Double], coords.count >= 2 {
                return (coords[1], coords[0])
            }
        }
        throw NetworkError.message("\(m.name)の位置が見つかりませんでした")
    }
}
