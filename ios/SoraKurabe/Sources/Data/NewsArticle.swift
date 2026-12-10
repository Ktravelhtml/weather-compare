import Foundation

public struct NewsArticle: Sendable, Hashable {
    public let title: String
    public let baseUrl: String
    public let html: String
}

actor NewsArticleCache {
    static let shared = NewsArticleCache()
    static let ttl: TimeInterval = 10 * 60

    private struct Entry {
        let article: NewsArticle
        let fetchedAt: Date
    }

    private var store: [String: Entry] = [:]

    func get(_ url: String) -> NewsArticle? {
        guard let hit = store[url], Date().timeIntervalSince(hit.fetchedAt) < Self.ttl else { return nil }
        return hit.article
    }

    func set(_ url: String, article: NewsArticle) {
        store[url] = Entry(article: article, fetchedAt: Date())
    }
}

public enum NewsArticleRepository {
    public static func load(item: NewsItem, force: Bool = false) async throws -> NewsArticle {
        if !force, let hit = await NewsArticleCache.shared.get(item.url) {
            return hit
        }
        let page = try await PageCache.shared.get(url: item.url)
        let article = NewsArticleCleaner.clean(rawHtml: page.html, item: item)
        await NewsArticleCache.shared.set(item.url, article: article)
        return article
    }
}

public enum NewsArticleCleaner {
    private static let adHideCSS = """
    header, footer, nav, aside,
    .globalHeader, .footer, .breadcrumb, .main-menu, .main-link,
    .ads-atf, .ad, [class*="ad-"], [class*="ads"],
    [id^="topics_"], [id^="taboola"],
    [class*="share"], [class*="sns"], [class*="ranking"], [class*="recommend"],
    [class*="related"], [class*="banner"], [class*="pickup"], [class*="profile"],
    [class*="author-box"], [class*="link-entries"], [class*="sub-column"],
    [class*="newslist"], [class*="previous-article"], [class*="next-article"],
    [data-component="a-share"], [data-content="tag"],
    .forecaster-author-box, .forecaster-preferred-source,
    .forecaster-article-link-entries-wrap, .forecaster-article-profile-wrap,
    .suppl-article-link-entries, .suppl-article-profile-wrap,
    .suppl-author-article-list-wrap, .common-sub-column-entries-square,
    .related-photos {
      display: none !important;
    }
    """

    private static func escapeAttr(_ s: String) -> String {
        s.replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "\"", with: "&quot;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
    }

    private static func resolveURL(_ src: String, base: String) -> String {
        guard let b = URL(string: base), let u = URL(string: src, relativeTo: b) else { return src }
        return u.absoluteString
    }

    private static func replaceRegex(_ pattern: String, in text: String, with template: String, dotMatchesAll: Bool = true) -> String {
        var opts: NSRegularExpression.Options = [.caseInsensitive]
        if dotMatchesAll { opts.insert(.dotMatchesLineSeparators) }
        guard let re = try? NSRegularExpression(pattern: pattern, options: opts) else { return text }
        let range = NSRange(location: 0, length: (text as NSString).length)
        return re.stringByReplacingMatches(in: text, options: [], range: range, withTemplate: template)
    }

    private static func replaceRegexCallback(_ pattern: String, in text: String, dotMatchesAll: Bool = true, transform: ([String]) -> String) -> String {
        var opts: NSRegularExpression.Options = [.caseInsensitive]
        if dotMatchesAll { opts.insert(.dotMatchesLineSeparators) }
        guard let re = try? NSRegularExpression(pattern: pattern, options: opts) else { return text }
        let ns = text as NSString
        let matches = re.matches(in: text, options: [], range: NSRange(location: 0, length: ns.length))
        if matches.isEmpty { return text }
        let out = NSMutableString(string: text)
        for m in matches.reversed() {
            let groups = (0..<m.numberOfRanges).map { idx -> String in
                let r = m.range(at: idx)
                return r.location == NSNotFound ? "" : ns.substring(with: r)
            }
            out.replaceCharacters(in: m.range, with: transform(groups))
        }
        return out as String
    }

    private static func removeFirstMatch(_ pattern: String, in text: String) -> String {
        guard let re = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive, .dotMatchesLineSeparators]) else {
            return text
        }
        let ns = text as NSString
        guard let m = re.firstMatch(in: text, options: [], range: NSRange(location: 0, length: ns.length)) else {
            return text
        }
        let out = NSMutableString(string: text)
        out.replaceCharacters(in: m.range, with: "")
        return out as String
    }

    public static func clean(rawHtml: String, item: NewsItem) -> NewsArticle {
        // 1. YouTube ID 配列を先に抽出（tenki コラム用）
        let ytIds: [String] = {
            guard let arr = HTMLUtil.firstGroup(#"youtube_watch_id_entries\s*=\s*\[([^\]]*)\]"#, in: rawHtml, dotMatchesAll: true) else {
                return []
            }
            return HTMLUtil.allMatches(#"['"]([^'"]*)['"]"#, in: arr).compactMap { $0.count > 1 ? $0[1].trimmingCharacters(in: .whitespaces) : nil }
        }()

        // 2. 開始・終了マーカーで本文を切り出し
        let startMarkers: [String]
        let endMarkers: [String]
        if item.source == "weathernews" {
            startMarkers = ["<h1"]
            endMarkers = ["<section class=\"newslist"]
        } else if item.kind == .forecaster {
            startMarkers = ["<h2 class=\"forecaster-article-h2\""]
            endMarkers = ["<section class=\"forecaster-article-link-entries-wrap\"", "<div class=\"forecaster-article-profile-wrap\""]
        } else if item.kind == .column {
            startMarkers = ["<h2 class=\"suppl-article-h2\""]
            endMarkers = ["<div class=\"previous-article", "<section class=\"suppl-article-link-entries\"", "<div class=\"suppl-article-profile-wrap\""]
        } else {
            startMarkers = ["<div class=\"news-article-body\""]
            endMarkers = ["<div class=\"previous-article", "<div class=\"news-profile"]
        }

        var startIdx: String.Index? = nil
        for m in startMarkers {
            if let r = rawHtml.range(of: m) { startIdx = r.lowerBound; break }
        }
        if startIdx == nil {
            if let r = rawHtml.range(of: "<body[^>]*>", options: [.regularExpression, .caseInsensitive]) {
                startIdx = r.upperBound
            } else {
                startIdx = rawHtml.startIndex
            }
        }
        let sIdx = startIdx ?? rawHtml.startIndex
        let searchFrom = sIdx < rawHtml.endIndex ? rawHtml.index(after: sIdx) : sIdx

        var endIdx: String.Index? = nil
        for m in endMarkers {
            if let r = rawHtml.range(of: m, range: searchFrom..<rawHtml.endIndex) {
                if endIdx == nil || r.lowerBound < endIdx! {
                    endIdx = r.lowerBound
                }
            }
        }
        var body: String
        if let eIdx = endIdx {
            body = String(rawHtml[sIdx..<eIdx])
        } else {
            body = String(rawHtml[sIdx...].prefix(60_000))
        }

        // 3. タイトル抽出 & 本文先頭見出しの除去
        let rawTitle: String?
        if item.source == "weathernews" {
            rawTitle = HTMLUtil.firstGroup("<h1[^>]*>(.*?)</h1>", in: body, dotMatchesAll: true)
            body = removeFirstMatch("<h1[^>]*>.*?</h1>", in: body)
        } else {
            rawTitle = HTMLUtil.firstGroup("<h2[^>]*>(.*?)</h2>", in: body, dotMatchesAll: true)
                ?? HTMLUtil.firstGroup("<h1[^>]*>(.*?)</h1>", in: rawHtml, dotMatchesAll: true)
            if item.kind == .forecaster || item.kind == .column {
                body = removeFirstMatch("<h2[^>]*>.*?</h2>", in: body)
            }
        }
        let cleanedTitle = HTMLUtil.clean(rawTitle)
        let title = cleanedTitle.isEmpty ? item.title : cleanedTitle

        // 4. tenki コラムの player_N を YouTube iframe へ置換
        if !ytIds.isEmpty {
            body = replaceRegexCallback(#"<div[^>]*\bid=["']player_(\d+)["'][^>]*>\s*</div>"#, in: body) { groups in
                guard groups.count > 1, let num = Int(groups[1]), num >= 1, num <= ytIds.count else { return "" }
                let vid = ytIds[num - 1]
                guard vid.range(of: #"^[A-Za-z0-9_-]{6,20}$"#, options: .regularExpression) != nil else { return "" }
                return """
                <iframe src="https://www.youtube-nocookie.com/embed/\(vid)" width="100%" height="220" frameborder="0" allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share" allowfullscreen></iframe>
                """
            }
        }

        // 5. タグごと削除
        body = replaceRegex("<!--.*?-->", in: body, with: "")
        body = replaceRegex("<script.*?</script>", in: body, with: "")
        body = replaceRegex("<style.*?</style>", in: body, with: "")
        body = replaceRegex("<noscript.*?</noscript>", in: body, with: "")
        body = replaceRegex("<link\\b[^>]*>", in: body, with: "", dotMatchesAll: false)
        body = replaceRegex("<svg.*?</svg>", in: body, with: "")
        body = replaceRegex("<form.*?</form>", in: body, with: "")
        body = replaceRegex("<button.*?</button>", in: body, with: "")
        body = replaceRegex("<(?:input|select|textarea)\\b[^>]*>(?:.*?</(?:select|textarea)>)?", in: body, with: "")

        // 6. iframe の整形（広告削除、YouTube 等は nocookie + allowfullscreen）
        body = replaceRegexCallback("<iframe\\b([^>]*)>(.*?)</iframe>", in: body) { groups in
            guard groups.count >= 3 else { return "" }
            let attrs = groups[1]
            let inner = groups[2]
            guard let src = HTMLUtil.firstGroup(#"\bsrc=["']([^"']+)["']"#, in: attrs), !src.isEmpty else { return "" }
            let lower = src.lowercased()
            if lower.contains("googletagmanager") || lower.contains("doubleclick") ||
                lower.range(of: #"(^|[/?._-])ads?([/?._-]|$)"#, options: .regularExpression) != nil {
                return ""
            }
            let isMedia = lower.contains("youtube.com") || lower.contains("youtube-nocookie.com") ||
                lower.contains("vimeo.com") || lower.contains("twitter.com") || lower.contains("x.com")
            guard isMedia else { return "" }
            var nextAttrs = replaceRegex("youtube\\.com/embed/", in: attrs, with: "youtube-nocookie.com/embed/", dotMatchesAll: false)
            if nextAttrs.range(of: "allowfullscreen", options: .caseInsensitive) == nil {
                nextAttrs += " allowfullscreen"
            }
            return "<iframe\(nextAttrs)>\(inner)</iframe>"
        }

        // 7. <video> に controls playsinline
        body = replaceRegexCallback("<video\\b([^>]*)>", in: body, dotMatchesAll: false) { groups in
            var next = groups.count > 1 ? groups[1] : ""
            if next.range(of: "controls", options: .caseInsensitive) == nil { next += " controls" }
            if next.range(of: "playsinline", options: .caseInsensitive) == nil { next += " playsinline" }
            return "<video\(next)>"
        }

        // 8. <a href="..."><img ...></a> -> <img ...>
        body = replaceRegex("<a\\b[^>]*>\\s*(<img\\b[^>]*>)\\s*</a>", in: body, with: "$1")

        // 9. <img> の整形
        body = replaceRegexCallback("<img\\b([^>]*)>", in: body, dotMatchesAll: false) { groups in
            var next = groups.count > 1 ? groups[1] : ""
            if let ds = HTMLUtil.firstGroup(#"\b(?:data-src|data-original)=["']([^"']+)["']"#, in: next), !ds.isEmpty {
                let abs = escapeAttr(resolveURL(ds, base: item.url))
                if HTMLUtil.firstGroup(#"\bsrc=["']([^"']*)["']"#, in: next) != nil {
                    next = replaceRegex(#"\bsrc=["'][^"']*["']"#, in: next, with: "src=\"\(abs)\"", dotMatchesAll: false)
                } else {
                    next += " src=\"\(abs)\""
                }
            }
            if let dss = HTMLUtil.firstGroup(#"\bdata-srcset=["']([^"']+)["']"#, in: next), !dss.isEmpty,
               next.range(of: "srcset=", options: .caseInsensitive) == nil {
                next += " srcset=\"\(escapeAttr(dss))\""
            }
            let curSrc = HTMLUtil.firstGroup(#"\bsrc=["']([^"']*)["']"#, in: next)
            if curSrc == nil || curSrc!.isEmpty || curSrc!.hasPrefix("data:") {
                if let ss = HTMLUtil.firstGroup(#"\bsrcset=["']([^"']+)["']"#, in: next),
                   let first = ss.split(separator: ",").first?.trimmingCharacters(in: .whitespaces).split(whereSeparator: \.isWhitespace).first {
                    let abs = escapeAttr(resolveURL(String(first), base: item.url))
                    if curSrc != nil {
                        next = replaceRegex(#"\bsrc=["'][^"']*["']"#, in: next, with: "src=\"\(abs)\"", dotMatchesAll: false)
                    } else {
                        next += " src=\"\(abs)\""
                    }
                }
            } else if let s = curSrc, !s.hasPrefix("http://"), !s.hasPrefix("https://") {
                let abs = escapeAttr(resolveURL(s, base: item.url))
                next = replaceRegex(#"\bsrc=["'][^"']*["']"#, in: next, with: "src=\"\(abs)\"", dotMatchesAll: false)
            }
            if next.range(of: "loading=", options: .caseInsensitive) == nil { next += " loading=\"lazy\"" }
            if next.range(of: "decoding=", options: .caseInsensitive) == nil { next += " decoding=\"async\"" }
            return "<img\(next)>"
        }

        let html = """
        <!doctype html>
        <html lang="ja">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <base href="\(escapeAttr(item.url))">
          <style>
            :root { color-scheme: light dark; }
            body {
              margin: 0; padding: 16px 16px 40px;
              font-family: -apple-system, BlinkMacSystemFont, "Hiragino Sans",
                           "Noto Sans JP", "Yu Gothic", sans-serif;
              font-size: 16px; line-height: 1.9;
              color: #1a1a1a; background: #fff;
              word-break: break-word; overflow-wrap: anywhere;
            }
            h1 { font-size: 22px; line-height: 1.45; margin: 0 0 8px; }
            h2 { font-size: 19px; line-height: 1.5; margin: 28px 0 8px; }
            h3 { font-size: 17px; line-height: 1.5; margin: 22px 0 6px; }
            p { margin: 0 0 14px; }
            a { color: #0b74d1; }
            img { max-width: 100%; height: auto; border-radius: 8px; }
            figure { margin: 16px 0; }
            figcaption { font-size: 12px; opacity: .7; }
            video, iframe { max-width: 100%; }
            iframe { width: 100%; aspect-ratio: 16 / 9; height: auto; border: 0; }
            table { width: 100%; border-collapse: collapse; }
            th, td { border: 1px solid #ddd; padding: 6px; }
            blockquote { margin: 16px 0; padding: 8px 14px; border-left: 3px solid #ccc; }
            \(adHideCSS)
            @media (prefers-color-scheme: dark) {
              body { color: #e8e8e8; background: #121212; }
              a { color: #6cb6ff; }
              th, td { border-color: #444; }
              blockquote { border-left-color: #555; }
            }
          </style>
        </head>
        <body>
        \(body)
        </body>
        </html>
        """

        return NewsArticle(title: title, baseUrl: item.url, html: html)
    }
}
