import Foundation

public enum NewsKind: String, Sendable, Hashable {
    case news, forecaster, column

    public var label: String {
        switch self {
        case .news: return "ニュース"
        case .forecaster: return "解説"
        case .column: return "コラム"
        }
    }
}

public struct NewsItem: Identifiable, Sendable, Hashable {
    public var id: String { url }
    public let source: String        // "weathernews" / "tenki"
    public let kind: NewsKind
    public let title: String
    public let url: String
    public let date: Date?
    public let category: String?
    public let image: String?

    public init(source: String, kind: NewsKind, title: String, url: String, date: Date?, category: String?, image: String? = nil) {
        self.source = source
        self.kind = kind
        self.title = title
        self.url = url
        self.date = date
        self.category = category
        self.image = image
    }
}

public struct NewsSourceGroup: Identifiable, Sendable, Hashable {
    public var id: String { key }
    public let key: String
    public let label: String
    public let ok: Bool
    public let items: [NewsItem]
    public let error: String?

    public init(key: String, label: String, ok: Bool, items: [NewsItem], error: String?) {
        self.key = key
        self.label = label
        self.ok = ok
        self.items = items
        self.error = error
    }
}

public struct NewsBundle: Sendable, Hashable {
    public let fetchedAt: Date
    public let cached: Bool
    public let sources: [NewsSourceGroup]

    public init(fetchedAt: Date, cached: Bool, sources: [NewsSourceGroup]) {
        self.fetchedAt = fetchedAt
        self.cached = cached
        self.sources = sources
    }
}

public func newsDateText(_ item: NewsItem) -> String {
    guard let d = item.date else { return "—" }
    let c = JST.calendar.dateComponents([.month, .day, .hour, .minute], from: d)
    let md = "\(c.month ?? 0)/\(c.day ?? 0)"
    if item.kind == .column { return md }
    return "\(md) \(c.hour ?? 0):" + String(format: "%02d", c.minute ?? 0)
}

// MARK: - Parser (lib/news.js 準拠)

public enum NewsParser {
    private static func cleanTitle(_ raw: String?) -> String {
        let cleaned = HTMLUtil.clean(raw)
        if let re = try? NSRegularExpression(pattern: "\\s*NEW!?\\s*$", options: [.caseInsensitive]) {
            let range = NSRange(location: 0, length: (cleaned as NSString).length)
            return re.stringByReplacingMatches(in: cleaned, options: [], range: range, withTemplate: "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return cleaned
    }

    private static func absoluteURL(_ href: String, base: String) -> String {
        guard let baseURL = URL(string: base), let resolved = URL(string: href, relativeTo: baseURL) else {
            return href
        }
        return resolved.absoluteString
    }

    private static func extractImage(_ body: String, base: String) -> String? {
        let raw = HTMLUtil.firstGroup("<img[^>]+(?:data-src|data-original|src)=\"([^\"]+)\"", in: body, dotMatchesAll: true)
            ?? HTMLUtil.firstGroup("<img[^>]+src='([^']+)'", in: body, dotMatchesAll: true)
        guard let raw, !raw.isEmpty, !raw.hasPrefix("data:") else { return nil }
        return absoluteURL(raw, base: base)
    }

    public static func inferYear(month: Int, now: Date = Date()) -> Int {
        let c = JST.calendar.dateComponents([.year, .month], from: now)
        let y = c.year ?? 2026
        let m = c.month ?? 1
        if m == 12 && month <= 2 { return y + 1 }
        if m == 1 && month >= 11 { return y - 1 }
        return y
    }

    private static func parseISO(_ iso: String) -> Date? {
        let fmt = ISO8601DateFormatter()
        fmt.formatOptions = [.withInternetDateTime]
        return fmt.date(from: iso)
    }

    public static func parseWnDate(_ text: String) -> Date? {
        let matches = HTMLUtil.allMatches("(\\d{4})\\.(\\d{1,2})\\.(\\d{1,2})\\s+(\\d{1,2}):(\\d{2})", in: text)
        guard let m = matches.first, m.count >= 6,
              let y = Int(m[1]), let mo = Int(m[2]), let d = Int(m[3]),
              let h = Int(m[4]), let min = Int(m[5]) else { return nil }
        let iso = String(format: "%04d-%02d-%02dT%02d:%02d:00+09:00", y, mo, d, h, min)
        return parseISO(iso)
    }

    public static func parseTenkiDate(_ text: String, now: Date = Date()) -> Date? {
        let full = HTMLUtil.allMatches("(\\d{4})/(\\d{1,2})/(\\d{1,2})", in: text)
        if let m = full.first, m.count >= 4,
           let y = Int(m[1]), let mo = Int(m[2]), let d = Int(m[3]) {
            let iso = String(format: "%04d-%02d-%02dT00:00:00+09:00", y, mo, d)
            return parseISO(iso)
        }
        let short = HTMLUtil.allMatches("(\\d{1,2})/(\\d{1,2})(?:\\([^)]*\\))?\\s*(\\d{1,2}):(\\d{2})", in: text)
        guard let m = short.first, m.count >= 5,
              let mo = Int(m[1]), let d = Int(m[2]),
              let h = Int(m[3]), let min = Int(m[4]) else { return nil }
        let y = inferYear(month: mo, now: now)
        let iso = String(format: "%04d-%02d-%02dT%02d:%02d:00+09:00", y, mo, d, h, min)
        return parseISO(iso)
    }

    public static func weathernews(_ html: String) throws -> [NewsItem] {
        let matches = HTMLUtil.allMatches("<a href=\"(/news/\\d{6}/\\d+/)\"[^>]*>(.*?)</a>", in: html, dotMatchesAll: true)
        var items: [NewsItem] = []
        var seen = Set<String>()

        for m in matches where m.count >= 3 {
            let href = m[1]
            if seen.contains(href) { continue }
            let body = m[2]
            let title = cleanTitle(HTMLUtil.firstGroup("<p data-text=\"title\">(.*?)</p>", in: body, dotMatchesAll: true))
            if title.isEmpty { continue }
            seen.insert(href)
            let dateRaw = HTMLUtil.clean(HTMLUtil.firstGroup("<p data-text=\"date\">(.*?)</p>", in: body, dotMatchesAll: true))
            let cat = HTMLUtil.clean(HTMLUtil.firstGroup("<p data-tag=\"[^\"]*\">(.*?)</p>", in: body, dotMatchesAll: true))
            items.append(NewsItem(
                source: "weathernews",
                kind: .news,
                title: title,
                url: absoluteURL(href, base: "https://weathernews.jp"),
                date: parseWnDate(dateRaw),
                category: cat.isEmpty ? nil : cat,
                image: extractImage(body, base: "https://weathernews.jp")
            ))
        }
        if items.isEmpty {
            throw NetworkError.message("ニュースを抽出できませんでした")
        }
        return items
    }

    public static func tenkiList(_ html: String, marker: String, kind: NewsKind) throws -> [NewsItem] {
        guard let startRange = html.range(of: marker) else {
            throw NetworkError.message("一覧が見つかりませんでした")
        }
        let tail = html[startRange.lowerBound...]
        let block: String
        if let endRange = tail.range(of: "</ul>") {
            block = String(tail[..<endRange.lowerBound])
        } else {
            block = String(tail.prefix(20_000))
        }

        let matches = HTMLUtil.allMatches("<a href=\"([^\"]+)\"[^>]*>(.*?)</a>", in: block, dotMatchesAll: true)
        var items: [NewsItem] = []
        var seen = Set<String>()

        for m in matches where m.count >= 3 {
            let href = m[1]
            let body = m[2]
            let title = cleanTitle(HTMLUtil.firstGroup("<p class=\"title\">(.*?)</p>", in: body, dotMatchesAll: true))
            if title.isEmpty || seen.contains(href) { continue }
            seen.insert(href)
            let dateRaw = HTMLUtil.clean(HTMLUtil.firstGroup("<span class=\"date-time\">(.*?)</span>", in: body, dotMatchesAll: true))
            let catRaw = HTMLUtil.firstGroup("<span class=\"label\">(.*?)</span>", in: body, dotMatchesAll: true)
                ?? HTMLUtil.firstGroup("<span class=\"type\">(.*?)</span>", in: body, dotMatchesAll: true)
            let cat = HTMLUtil.clean(catRaw)
            items.append(NewsItem(
                source: "tenki",
                kind: kind,
                title: title,
                url: absoluteURL(href, base: "https://tenki.jp"),
                date: parseTenkiDate(dateRaw),
                category: cat.isEmpty ? nil : cat,
                image: extractImage(body, base: "https://tenki.jp")
            ))
        }
        if items.isEmpty {
            throw NetworkError.message("記事を抽出できませんでした")
        }
        return items
    }

    public static func capAndSort(_ items: [NewsItem]) -> [NewsItem] {
        let sorted = items.sorted { ($0.date ?? .distantPast) > ($1.date ?? .distantPast) }
        var byKind: [NewsKind: [NewsItem]] = [:]
        for item in sorted {
            var arr = byKind[item.kind] ?? []
            if arr.count < 3 {
                arr.append(item)
                byKind[item.kind] = arr
            }
        }
        return byKind.values.flatMap { $0 }.sorted { ($0.date ?? .distantPast) > ($1.date ?? .distantPast) }
    }
}

// MARK: - Cache & Repository (10分キャッシュ・4フィード並列・失敗隔離)

actor NewsCache {
    static let shared = NewsCache()
    static let ttl: TimeInterval = 10 * 60

    private var cached: NewsBundle? = nil

    func getValid() -> NewsBundle? {
        guard let c = cached, Date().timeIntervalSince(c.fetchedAt) < Self.ttl else { return nil }
        return NewsBundle(fetchedAt: c.fetchedAt, cached: true, sources: c.sources)
    }

    func set(_ bundle: NewsBundle) {
        cached = bundle
    }
}

public enum NewsRepository {
    public static let ttlSeconds: TimeInterval = 10 * 60

    private struct FeedOutcome: Sendable {
        let items: [NewsItem]
        let error: String?
    }

    private static func fetchFeed(url: String, parse: @Sendable (String) throws -> [NewsItem]) async -> FeedOutcome {
        do {
            let page = try await PageCache.shared.get(url: url)
            let parsed = try parse(page.html)
            return FeedOutcome(items: Array(parsed.prefix(5)), error: nil)
        } catch {
            return FeedOutcome(items: [], error: WeatherRepository.friendlyError(error))
        }
    }

    public static func load(force: Bool = false) async -> NewsBundle {
        if !force, let hit = await NewsCache.shared.getValid() {
            return hit
        }

        async let wn = fetchFeed(url: "https://weathernews.jp/news/") {
            try NewsParser.weathernews($0)
        }
        async let tkNews = fetchFeed(url: "https://tenki.jp/news/") {
            try NewsParser.tenkiList($0, marker: "news-entries-list", kind: .news)
        }
        async let tkFore = fetchFeed(url: "https://tenki.jp/forecaster/") {
            try NewsParser.tenkiList($0, marker: "forecaster-diary-entries-list", kind: .forecaster)
        }
        async let tkSuppl = fetchFeed(url: "https://tenki.jp/suppl/entries/") {
            try NewsParser.tenkiList($0, marker: "suppl-entries-list", kind: .column)
        }

        let (rWn, rTkNews, rTkFore, rTkSuppl) = await (wn, tkNews, tkFore, tkSuppl)

        let wnItems = NewsParser.capAndSort(rWn.items)
        let tkRaw = rTkNews.items + rTkFore.items + rTkSuppl.items
        let tkItems = NewsParser.capAndSort(tkRaw)
        let tkErr = [rTkNews.error, rTkFore.error, rTkSuppl.error].compactMap { $0 }.first

        let sources: [NewsSourceGroup] = [
            NewsSourceGroup(
                key: "weathernews",
                label: "ウェザーニュース",
                ok: !wnItems.isEmpty,
                items: wnItems,
                error: wnItems.isEmpty ? (rWn.error ?? "取得できませんでした") : nil
            ),
            NewsSourceGroup(
                key: "tenki",
                label: "tenki.jp",
                ok: !tkItems.isEmpty,
                items: tkItems,
                error: tkItems.isEmpty ? (tkErr ?? "取得できませんでした") : nil
            ),
        ]

        let bundle = NewsBundle(fetchedAt: Date(), cached: false, sources: sources)
        await NewsCache.shared.set(bundle)
        return bundle
    }
}
