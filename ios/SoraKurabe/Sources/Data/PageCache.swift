import Foundation

public enum NetworkError: LocalizedError, Sendable {
    case invalidURL(String)
    case httpStatus(Int)
    case decodingFailed
    case message(String)

    public var errorDescription: String? {
        switch self {
        case .invalidURL(let s): return "不正なURL: \(s)"
        case .httpStatus(let code): return "HTTP \(code)"
        case .decodingFailed: return "データの読み込みに失敗しました"
        case .message(let m): return m
        }
    }
}

public enum HTTPClient {
    public static let desktopUA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"
    public static let mobileUA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
    public static let appUA = "SoraKurabe/1.0 (iOS)"

    public static func fetchBytes(url urlString: String, userAgent: String = appUA, timeout: TimeInterval = 15) async throws -> (Data, HTTPURLResponse) {
        guard let url = URL(string: urlString) else {
            throw NetworkError.invalidURL(urlString)
        }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: timeout)
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue("ja,en;q=0.9", forHTTPHeaderField: "Accept-Language")

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw NetworkError.decodingFailed
        }
        guard (200...299).contains(http.statusCode) else {
            throw NetworkError.httpStatus(http.statusCode)
        }
        return (data, http)
    }

    public static func fetchText(url urlString: String, mobile: Bool = false, timeout: TimeInterval = 15) async throws -> String {
        let (data, http) = try await fetchBytes(
            url: urlString,
            userAgent: mobile ? mobileUA : desktopUA,
            timeout: timeout
        )
        if let encodingName = http.textEncodingName {
            let cfEnc = CFStringConvertIANACharSetNameToEncoding(encodingName as CFString)
            if cfEnc != kCFStringEncodingInvalidId {
                let nsEnc = CFStringConvertEncodingToNSStringEncoding(cfEnc)
                if let str = String(data: data, encoding: String.Encoding(rawValue: nsEnc)) {
                    return str
                }
            }
        }
        if let utf8 = String(data: data, encoding: .utf8) {
            return utf8
        }
        if let sjis = String(data: data, encoding: .shiftJIS) {
            return sjis
        }
        if let euc = String(data: data, encoding: .japaneseEUC) {
            return euc
        }
        throw NetworkError.decodingFailed
    }
}

/// 公開予報ページの5分キャッシュ（各ページへのアクセスは5分に1回まで）
public actor PageCache {
    public static let shared = PageCache()
    public static let ttl: TimeInterval = 5 * 60

    public struct Page: Sendable {
        public let html: String
        public let fetchedAt: Date
        public let cached: Bool
    }

    private var pages: [String: Page] = [:]
    private var inFlight: [String: Task<Page, Error>] = [:]

    public func get(url: String, mobile: Bool = false) async throws -> Page {
        let day = JST.today()
        let dayKey = "\(day.year)-\(day.month)-\(day.day)"
        let key = mobile ? "\(dayKey)|sp|\(url)" : "\(dayKey)|\(url)"
        if let existing = pages[key], Date().timeIntervalSince(existing.fetchedAt) < Self.ttl {
            return Page(html: existing.html, fetchedAt: existing.fetchedAt, cached: true)
        }
        if let task = inFlight[key] {
            return try await task.value
        }
        let task = Task<Page, Error> {
            let html = try await HTTPClient.fetchText(url: url, mobile: mobile, timeout: 15)
            return Page(html: html, fetchedAt: Date(), cached: false)
        }
        inFlight[key] = task
        do {
            let page = try await task.value
            pages[key] = page
            inFlight[key] = nil
            return page
        } catch {
            inFlight[key] = nil
            throw error
        }
    }
}
