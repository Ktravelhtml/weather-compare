import Foundation

// MARK: - Regex & HTML Helpers

public enum HTMLUtil {
    public static func firstGroup(_ pattern: String, in text: String, dotMatchesAll: Bool = false) -> String? {
        var opts: NSRegularExpression.Options = []
        if dotMatchesAll { opts.insert(.dotMatchesLineSeparators) }
        guard let re = try? NSRegularExpression(pattern: pattern, options: opts) else { return nil }
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        guard let m = re.firstMatch(in: text, options: [], range: range), m.numberOfRanges > 1 else { return nil }
        let r = m.range(at: 1)
        guard r.location != NSNotFound else { return nil }
        return ns.substring(with: r)
    }

    public static func allMatches(_ pattern: String, in text: String, dotMatchesAll: Bool = false) -> [[String]] {
        var opts: NSRegularExpression.Options = []
        if dotMatchesAll { opts.insert(.dotMatchesLineSeparators) }
        guard let re = try? NSRegularExpression(pattern: pattern, options: opts) else { return [] }
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        return re.matches(in: text, options: [], range: range).map { m in
            (0..<m.numberOfRanges).map { idx in
                let r = m.range(at: idx)
                return r.location == NSNotFound ? "" : ns.substring(with: r)
            }
        }
    }

    public static func allMatchRanges(_ pattern: String, in text: String, dotMatchesAll: Bool = false) -> [(Range<String.Index>, [String])] {
        var opts: NSRegularExpression.Options = []
        if dotMatchesAll { opts.insert(.dotMatchesLineSeparators) }
        guard let re = try? NSRegularExpression(pattern: pattern, options: opts) else { return [] }
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        return re.matches(in: text, options: [], range: range).compactMap { m in
            guard let swiftRange = Range(m.range, in: text) else { return nil }
            let groups = (0..<m.numberOfRanges).map { idx in
                let r = m.range(at: idx)
                return r.location == NSNotFound ? "" : ns.substring(with: r)
            }
            return (swiftRange, groups)
        }
    }

    public static func replace(_ pattern: String, in text: String, with template: String, dotMatchesAll: Bool = false) -> String {
        var opts: NSRegularExpression.Options = []
        if dotMatchesAll { opts.insert(.dotMatchesLineSeparators) }
        guard let re = try? NSRegularExpression(pattern: pattern, options: opts) else { return text }
        let range = NSRange(location: 0, length: (text as NSString).length)
        return re.stringByReplacingMatches(in: text, options: [], range: range, withTemplate: template)
    }

    public static func clean(_ s: String?) -> String {
        guard let s, !s.isEmpty else { return "" }
        var t = replace("<script.*?</script>", in: s, with: " ", dotMatchesAll: true)
        t = replace("<style.*?</style>", in: t, with: " ", dotMatchesAll: true)
        t = replace("<[^>]*>", in: t, with: " ")
        t = t.replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")

        // Numeric HTML entities &#123;
        if let re = try? NSRegularExpression(pattern: "&#(\\d+);") {
            let ns = t as NSString
            let matches = re.matches(in: t, range: NSRange(location: 0, length: ns.length)).reversed()
            var mutable = t as NSString
            for m in matches {
                let codeStr = mutable.substring(with: m.range(at: 1))
                let replacement: String
                if let code = UInt32(codeStr), let scalar = UnicodeScalar(code) {
                    replacement = String(Character(scalar))
                } else {
                    replacement = ""
                }
                mutable = mutable.replacingCharacters(in: m.range, with: replacement) as NSString
            }
            t = mutable as String
        }
        t = replace("\\s+", in: t, with: " ")
        return t.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    public static func num(_ s: String?) -> Double? {
        guard let s, let m = firstGroup("(-?\\d+(?:\\.\\d+)?)", in: s) else { return nil }
        return Double(m)
    }

    public static func int(_ s: String?) -> Int? {
        num(s).map { Int($0) }
    }

    public static func percent(_ html: String?) -> Int? {
        let t = clean(html)
        if t.isEmpty || t.contains("--") { return nil }
        return int(t)
    }

    public static func title(_ html: String) -> String {
        clean(firstGroup("<title>([^<]*)</title>", in: html, dotMatchesAll: true))
    }

    public static func monthDay(_ text: String) -> (Int, Int)? {
        let matches = allMatches("(\\d{1,2})月(\\d{1,2})日", in: text)
        guard let first = matches.first, let m = Int(first[1]), let d = Int(first[2]) else { return nil }
        return (m, d)
    }

    public static func lastMonthDay(_ text: String) -> (Int, Int)? {
        let matches = allMatches("(\\d{1,2})月(\\d{1,2})日", in: text)
        guard let last = matches.last, let m = Int(last[1]), let d = Int(last[2]) else { return nil }
        return (m, d)
    }

    public static func tableCells(in html: String) -> [String] {
        allMatches("<td[^>]*>(.*?)</td>", in: html, dotMatchesAll: true).map { $0[1] }
    }

    public static func substring(of text: String, from start: String.Index, maxLength: Int) -> String {
        let end = text.index(start, offsetBy: maxLength, limitedBy: text.endIndex) ?? text.endIndex
        return String(text[start..<end])
    }
}

public func resolveMonthDay(month: Int, day: Int, today: SimpleDate) -> SimpleDate? {
    guard (1...12).contains(month), (1...31).contains(day) else { return nil }
    var d = SimpleDate(year: today.year, month: month, day: day)
    if d < today.addingMonths(-6) { d = d.addingYears(1) }
    if d > today.addingMonths(6) { d = d.addingYears(-1) }
    return d
}

public func resolveDay(day: Int, today: SimpleDate) -> SimpleDate? {
    for offset in -7...20 {
        let cand = today.addingDays(offset)
        if cand.day == day { return cand }
    }
    return nil
}

private func maxPop(_ p: [Int?]) -> Int? {
    p.compactMap { $0 }.max()
}

// MARK: - tenki.jp Parser

public enum TenkiParser {
    private static let time4 = ["00-06", "06-12", "12-18", "18-24"]

    public static func overview(html: String, today: SimpleDate) throws -> Overview {
        func pick(_ pattern: String) -> String? {
            HTMLUtil.firstGroup(pattern, in: html)
        }
        let current = CurrentObservation(
            temp: HTMLUtil.num(pick("amedas_temp\"?\\s*:\\s*\"(-?[\\d.]+)\"")),
            humidity: HTMLUtil.num(pick("live_humidity\"?\\s*:\\s*\"(\\d+)\"")),
            pressure: HTMLUtil.num(pick("live_pressure\"?\\s*:\\s*\"([\\d.]+)\"")),
            wind: HTMLUtil.num(pick("amedas_wind_speed\"?\\s*:\\s*\"([\\d.]+)\"")),
            weather: pick("live_weather_telop\"?\\s*:\\s*\"([^\"]+)\""),
            tempDiff: HTMLUtil.num(pick("<span class=\"diff\">\\(前日差:([+-]?[\\d.]+)℃"))
        )

        var days: [DayForecast] = []
        for (cls, label) in [("today-weather", "今日"), ("tomorrow-weather", "明日")] {
            guard let startRange = html.range(of: "<section class=\"\(cls)\"") else { continue }
            let sec: String
            if let endRange = html.range(of: "</section>", range: startRange.lowerBound..<html.endIndex) {
                sec = String(html[startRange.lowerBound..<endRange.lowerBound])
            } else {
                sec = HTMLUtil.substring(of: html, from: startRange.lowerBound, maxLength: 9000)
            }

            let dateText = HTMLUtil.clean(HTMLUtil.firstGroup("class=\"date-box\">(.*?)</div>", in: sec, dotMatchesAll: true))
            let dm = HTMLUtil.monthDay(dateText)
            let weather = HTMLUtil.clean(HTMLUtil.firstGroup("class=\"weather-telop\">(.*?)</p>", in: sec, dotMatchesAll: true))
            let high = HTMLUtil.int(HTMLUtil.firstGroup("class=\"high-temp temp\">\\s*<span class=\"value\">(-?\\d+)", in: sec))
            let low = HTMLUtil.int(HTMLUtil.firstGroup("class=\"low-temp temp\">\\s*<span class=\"value\">(-?\\d+)", in: sec))
            let precip: [Int?]
            if let row = HTMLUtil.firstGroup("<tr class=\"rain-probability\">(.*?)</tr>", in: sec, dotMatchesAll: true) {
                precip = HTMLUtil.allMatches("<td>(.*?)</td>", in: row, dotMatchesAll: true).map { HTMLUtil.percent($0[1]) }
            } else {
                precip = []
            }

            days.append(DayForecast(
                label: label,
                date: dm.flatMap { resolveMonthDay(month: $0.0, day: $0.1, today: today) },
                weather: weather,
                high: high,
                low: low,
                precip: precip,
                precipLabels: time4,
                highDiff: HTMLUtil.int(HTMLUtil.firstGroup("class=\"high-temp tempdiff\">\\s*\\[([+-]?\\d+)\\]", in: sec, dotMatchesAll: true)),
                lowDiff: HTMLUtil.int(HTMLUtil.firstGroup("class=\"low-temp tempdiff\">\\s*\\[([+-]?\\d+)\\]", in: sec, dotMatchesAll: true))
            ))
        }

        if days.isEmpty {
            throw NetworkError.message("予報データを抽出できませんでした")
        }
        let titleBefore = HTMLUtil.title(html).components(separatedBy: "の今日明日の天気").first
        let location = (titleBefore?.isEmpty == false) ? titleBefore : nil
        return Overview(location: location, current: current, days: days)
    }

    public static func hourly(html: String) throws -> HourlyForecast {
        var points: [HourPoint] = []
        for id in ["today", "tomorrow", "dayaftertomorrow"] {
            guard let i = html.range(of: "id=\"forecast-point-1h-\(id)\"") else { continue }
            let endIdx = html.range(of: "</table>", range: i.lowerBound..<html.endIndex)?.lowerBound ?? html.endIndex
            let t = String(html[i.lowerBound..<endIdx])

            let headClean = HTMLUtil.clean(HTMLUtil.firstGroup("<tr class=\"head\"[^>]*>(.*?)</tr>", in: t, dotMatchesAll: true))
            let dmMatches = HTMLUtil.allMatches("(\\d{4})年(\\d{1,2})月(\\d{1,2})日", in: headClean)
            guard let dm = dmMatches.first, let y = Int(dm[1]), let m = Int(dm[2]), let d = Int(dm[3]) else { continue }
            let date = SimpleDate(year: y, month: m, day: d)

            func cells(_ cls: String) -> [String] {
                guard let row = HTMLUtil.firstGroup("<tr class=\"\(cls)\"[^>]*>(.*?)</tr>", in: t, dotMatchesAll: true) else { return [] }
                return HTMLUtil.tableCells(in: row)
            }

            let hours = cells("hour").map { HTMLUtil.int(HTMLUtil.clean($0)) }
            let weather = cells("weather").map { c -> String in
                let cleaned = HTMLUtil.clean(c)
                if !cleaned.isEmpty { return cleaned }
                return HTMLUtil.firstGroup("alt=\"([^\"]*)\"", in: c) ?? ""
            }
            let temp = cells("temperature").map { HTMLUtil.num(HTMLUtil.clean($0)) }
            let pop = cells("prob-precip").map { HTMLUtil.percent($0) }
            let rain = cells("precipitation").map { HTMLUtil.num(HTMLUtil.clean($0)) }
            let wind = cells("wind-speed").map { HTMLUtil.num(HTMLUtil.clean($0)) }
            let humidity = cells("humidity").map { HTMLUtil.int(HTMLUtil.clean($0)) }
            let dirCells = cells("wind-blow").isEmpty ? cells("wind-direction") : cells("wind-blow")
            let dir = dirCells.map { c -> String? in
                let raw = (HTMLUtil.firstGroup("alt=\"([^\"]*)\"", in: c) ?? HTMLUtil.clean(c)).trimmingCharacters(in: .whitespacesAndNewlines)
                return DIRS16.contains(raw) ? raw : nil
            }

            for (k, hOpt) in hours.enumerated() {
                guard let h = hOpt else { continue }
                points.append(HourPoint(
                    time: date.atStartOfDay().addingHours(h),
                    weather: k < weather.count ? weather[k] : "",
                    temp: k < temp.count ? temp[k] : nil,
                    rainMm: k < rain.count ? rain[k] : nil,
                    pop: k < pop.count ? pop[k] : nil,
                    wind: k < wind.count ? wind[k] : nil,
                    windDir: k < dir.count ? dir[k] : nil,
                    humidity: k < humidity.count ? humidity[k] : nil
                ))
            }
        }
        if points.isEmpty {
            throw NetworkError.message("1時間天気を抽出できませんでした")
        }
        var seen = Set<SimpleDateTime>()
        let unique = points.filter { seen.insert($0.time).inserted }
        let titleBefore = HTMLUtil.title(html).components(separatedBy: "の今日明日の天気").first
        let location = (titleBefore?.isEmpty == false) ? titleBefore : nil
        return HourlyForecast(location: location, points: unique, stepHours: 1)
    }

    public static func weekly(html: String, today: SimpleDate) throws -> [WeekDay] {
        let items = html.components(separatedBy: "<dd class=\"forecast10days-actab\">").dropFirst()
        let out: [WeekDay] = items.compactMap { item in
            let dayText = HTMLUtil.clean(HTMLUtil.firstGroup("<div class=\"days\">(.*?)</div>", in: item, dotMatchesAll: true))
            guard let dm = HTMLUtil.monthDay(dayText),
                  let date = resolveMonthDay(month: dm.0, day: dm.1, today: today) else { return nil }
            return WeekDay(
                date: date,
                weather: HTMLUtil.clean(HTMLUtil.firstGroup("<span class=\"forecast-telop\">(.*?)</span>", in: item, dotMatchesAll: true)),
                high: HTMLUtil.int(HTMLUtil.clean(HTMLUtil.firstGroup("<span class=\"high-temp\">(.*?)</span>", in: item, dotMatchesAll: true))),
                low: HTMLUtil.int(HTMLUtil.clean(HTMLUtil.firstGroup("<span class=\"low-temp\">(.*?)</span>", in: item, dotMatchesAll: true))),
                pop: HTMLUtil.percent(HTMLUtil.firstGroup("<div class=\"prob-precip\">(.*?)</div>", in: item, dotMatchesAll: true))
            )
        }
        if out.isEmpty {
            throw NetworkError.message("10日間天気を抽出できませんでした")
        }
        return out
    }
}

// MARK: - Yahoo!天気 Parser

public enum YahooParser {
    private static let time4 = ["00-06", "06-12", "12-18", "18-24"]

    public static func overview(html: String, today: SimpleDate) throws -> Overview {
        let titleBefore = HTMLUtil.title(html).components(separatedBy: "の天気").first
        let location = (titleBefore?.isEmpty == false) ? titleBefore : nil
        let block = HTMLUtil.firstGroup("<div class=\"forecastCity\">(.*?)<!--\\s*/forecastToday", in: html, dotMatchesAll: true) ?? html

        let anchors = HTMLUtil.allMatchRanges("<p class=\"date\">(.*?)</p>", in: block, dotMatchesAll: true)
        if anchors.isEmpty {
            throw NetworkError.message("予報データを抽出できませんでした")
        }

        let days: [DayForecast] = anchors.enumerated().map { i, anchor in
            let endIdx = (i + 1 < anchors.count) ? anchors[i + 1].0.lowerBound : block.endIndex
            let chunk = String(block[anchor.0.lowerBound..<endIdx])
            let dm = HTMLUtil.monthDay(HTMLUtil.clean(anchor.1[1]))
            let weather = HTMLUtil.firstGroup("<p class=\"pict\">.*?alt=\"([^\"]*)\"", in: chunk, dotMatchesAll: true)
                ?? HTMLUtil.clean(HTMLUtil.firstGroup("<p class=\"pict\">(.*?)</p>", in: chunk, dotMatchesAll: true))
            let precip: [Int?]
            if let row = HTMLUtil.firstGroup("<tr class=\"precip\">(.*?)</tr>", in: chunk, dotMatchesAll: true) {
                precip = HTMLUtil.allMatches("<td>(.*?)</td>", in: row, dotMatchesAll: true).map { HTMLUtil.percent($0[1]) }
            } else {
                precip = []
            }
            let windClean = HTMLUtil.clean(HTMLUtil.firstGroup("<dt>風：</dt>\\s*<dd>([^<]*)</dd>", in: chunk))
            let waveClean = HTMLUtil.clean(HTMLUtil.firstGroup("<dt>波：</dt>\\s*<dd>([^<]*)</dd>", in: chunk))
            return DayForecast(
                label: i == 0 ? "今日" : (i == 1 ? "明日" : "明後日"),
                date: dm.flatMap { resolveMonthDay(month: $0.0, day: $0.1, today: today) },
                weather: weather,
                high: HTMLUtil.int(HTMLUtil.firstGroup("class=\"high\"><em>(-?\\d+)</em>", in: chunk)),
                low: HTMLUtil.int(HTMLUtil.firstGroup("class=\"low\"><em>(-?\\d+)</em>", in: chunk)),
                precip: precip,
                precipLabels: time4,
                wind: windClean.isEmpty ? nil : windClean,
                wave: waveClean.isEmpty ? nil : waveClean
            )
        }
        return Overview(location: location, current: nil, days: days)
    }

    public static func weekly(html: String, today: SimpleDate) throws -> [WeekDay] {
        let head: [WeekDay] = ((try? overview(html: html, today: today))?.days ?? []).compactMap { d in
            guard let date = d.date else { return nil }
            return WeekDay(date: date, weather: d.weather, high: d.high, low: d.low, pop: maxPop(d.precip))
        }

        let table: String
        if let start = html.range(of: "class=\"yjw_table\"") {
            let end = html.range(of: "</table>", range: start.lowerBound..<html.endIndex)?.lowerBound ?? html.endIndex
            table = String(html[start.lowerBound..<end])
        } else {
            table = ""
        }

        let rows: [[String]] = HTMLUtil.allMatches("<tr[^>]*>(.*?)</tr>", in: table, dotMatchesAll: true).map { m in
            Array(HTMLUtil.tableCells(in: m[1]).dropFirst())
        }

        var week: [WeekDay] = []
        if rows.count >= 4 {
            let dates = rows[0].map { c -> SimpleDate? in
                guard let dm = HTMLUtil.monthDay(HTMLUtil.clean(c)) else { return nil }
                return resolveMonthDay(month: dm.0, day: dm.1, today: today)
            }
            for (k, dateOpt) in dates.enumerated() {
                guard let date = dateOpt else { continue }
                let wcell = k < rows[1].count ? rows[1][k] : ""
                let tcell = k < rows[2].count ? rows[2][k] : ""
                week.append(WeekDay(
                    date: date,
                    weather: HTMLUtil.firstGroup("alt=\"([^\"]*)\"", in: wcell) ?? HTMLUtil.clean(wcell),
                    high: HTMLUtil.int(HTMLUtil.firstGroup("#ff3300\">(-?\\d+)", in: tcell)),
                    low: HTMLUtil.int(HTMLUtil.firstGroup("#0066ff\">(-?\\d+)", in: tcell)),
                    pop: k < rows[3].count ? HTMLUtil.percent(rows[3][k]) : nil
                ))
            }
        }

        var seen = Set<SimpleDate>()
        let out = (head + week).filter { seen.insert($0.date).inserted }.sorted { $0.date < $1.date }
        if out.isEmpty {
            throw NetworkError.message("週間天気を抽出できませんでした")
        }
        return out
    }

    public static func hourly(html: String, today: SimpleDate) throws -> HourlyForecast {
        guard let start = html.range(of: "<table class=\"pptWeather_hourList\">") else {
            return try hourly3h(html: html, today: today)
        }
        let end = html.range(of: "</table>", range: start.lowerBound..<html.endIndex)?.lowerBound ?? html.endIndex
        let table = String(html[start.lowerBound..<end])

        let rows: [(String, String, [String])] = HTMLUtil.allMatches(
            "<tr class=\"([^\"]*)\">\\s*<th>([^<]*)</th>(.*?)</tr>",
            in: table,
            dotMatchesAll: true
        ).map { m in
            (m[1], HTMLUtil.clean(m[2]), HTMLUtil.tableCells(in: m[3]))
        }

        guard let timeRow = rows.first(where: { $0.0 == "time" })?.2 else {
            return try hourly3h(html: html, today: today)
        }

        var date = today
        var times: [SimpleDateTime] = []
        for c in timeRow {
            let t = HTMLUtil.clean(c)
            if t.contains("明日") {
                date = today.addingDays(1)
                continue
            }
            guard let h = HTMLUtil.int(t) else { continue }
            times.append(date.atStartOfDay().addingHours(h))
        }

        func row(_ cls: String) -> [String] {
            rows.first(where: { $0.0 == cls })?.2 ?? []
        }

        let icon = row("icon").map { HTMLUtil.firstGroup("alt=\"([^\"]*)\"", in: $0) ?? HTMLUtil.clean($0) }
        let temp = row("temperature").map { HTMLUtil.num(HTMLUtil.clean($0)) }
        let precips = rows.filter { $0.0 == "precipitation" }.map { $0.2 }
        let pop = (precips.first(where: { r in r.contains { HTMLUtil.clean($0).hasSuffix("%") } }) ?? []).map { HTMLUtil.percent($0) }
        let mm = (precips.first(where: { r in r.contains { HTMLUtil.clean($0).hasSuffix("mm") } }) ?? []).map { HTMLUtil.num(HTMLUtil.clean($0)) }

        let windCells = row("wind").map { HTMLUtil.clean($0) }
        let wind = windCells.map { HTMLUtil.firstGroup("([\\d.]+)\\s*m/s", in: $0).flatMap(Double.init) }
        let dir = windCells.map { c -> String? in
            let head = c.components(separatedBy: " ").first?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return DIRS16.contains(head) ? head : nil
        }
        let humidity = row("humidity").map { HTMLUtil.int(HTMLUtil.clean($0)) }

        let points = times.enumerated().map { k, t in
            HourPoint(
                time: t,
                weather: k < icon.count ? icon[k] : "",
                temp: k < temp.count ? temp[k] : nil,
                rainMm: k < mm.count ? mm[k] : nil,
                pop: k < pop.count ? pop[k] : nil,
                wind: k < wind.count ? wind[k] : nil,
                windDir: k < dir.count ? dir[k] : nil,
                humidity: k < humidity.count ? humidity[k] : nil
            )
        }
        if points.isEmpty {
            throw NetworkError.message("1時間ごとの天気を抽出できませんでした")
        }
        let title1 = HTMLUtil.title(html).components(separatedBy: "の天気").first ?? ""
        let title2 = title1.components(separatedBy: "の1時間").first ?? ""
        return HourlyForecast(location: title2.isEmpty ? nil : title2, points: points, stepHours: 1)
    }

    public static func hourly3h(html: String, today: SimpleDate) throws -> HourlyForecast {
        var points: [HourPoint] = []
        let starts = HTMLUtil.allMatchRanges("<table[^>]*class=\"yjw_table2\"", in: html)
        for (range, _) in starts {
            let beforeStart = html.index(range.lowerBound, offsetBy: -800, limitedBy: html.startIndex) ?? html.startIndex
            let before = String(html[beforeStart..<range.lowerBound])
            guard let dm = HTMLUtil.lastMonthDay(before),
                  let date = resolveMonthDay(month: dm.0, day: dm.1, today: today) else { continue }
            let endIdx = html.range(of: "</table>", range: range.lowerBound..<html.endIndex)?.lowerBound ?? html.endIndex
            let table = String(html[range.lowerBound..<endIdx])

            var rowsMap: [(String, [String])] = []
            for m in HTMLUtil.allMatches("<tr[^>]*>(.*?)</tr>", in: table, dotMatchesAll: true) {
                let cells = HTMLUtil.tableCells(in: m[1])
                rowsMap.append((HTMLUtil.clean(cells.first), Array(cells.dropFirst())))
            }
            func row(_ prefix: String) -> [String] {
                rowsMap.first(where: { $0.0.hasPrefix(prefix) })?.1 ?? []
            }

            let hours = row("時刻").map { HTMLUtil.int(HTMLUtil.clean($0)) }
            let weather = row("天気").map { HTMLUtil.firstGroup("alt=\"([^\"]*)\"", in: $0) ?? HTMLUtil.clean($0) }
            let temp = row("気温").map { HTMLUtil.num(HTMLUtil.clean($0)) }
            let rain = row("降水量").map { HTMLUtil.num(HTMLUtil.clean($0)) }
            let humidity = row("湿度").map { HTMLUtil.int(HTMLUtil.clean($0)) }
            let windCells = row("風向").map { HTMLUtil.clean($0) }

            for (k, hOpt) in hours.enumerated() {
                guard let h = hOpt else { continue }
                let w = k < windCells.count ? windCells[k] : ""
                let dirCandidate = w.components(separatedBy: " ").first?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                points.append(HourPoint(
                    time: date.atStartOfDay().addingHours(h),
                    weather: k < weather.count ? weather[k] : "",
                    temp: k < temp.count ? temp[k] : nil,
                    rainMm: k < rain.count ? rain[k] : nil,
                    wind: HTMLUtil.firstGroup("(\\d+(?:\\.\\d+)?)", in: w).flatMap(Double.init),
                    windDir: DIRS16.contains(dirCandidate) ? dirCandidate : nil,
                    humidity: k < humidity.count ? humidity[k] : nil
                ))
            }
        }
        if points.isEmpty {
            throw NetworkError.message("3時間ごとの天気を抽出できませんでした")
        }
        var seen = Set<SimpleDateTime>()
        let unique = points.filter { seen.insert($0.time).inserted }.sorted { $0.time < $1.time }
        let titleBefore = HTMLUtil.title(html).components(separatedBy: "の天気").first
        let location = (titleBefore?.isEmpty == false) ? titleBefore : nil
        return HourlyForecast(location: location, points: unique, stepHours: 3)
    }
}

// MARK: - Weathernews Parser

public enum WeathernewsParser {
    private static let wnCodes: [Int: String] = [
        100: "晴れ", 101: "晴時々曇", 102: "晴一時雨", 103: "晴時々雨", 104: "晴一時雪",
        110: "晴後時々曇", 111: "晴後曇", 112: "晴後一時雨", 113: "晴後時々雨", 114: "晴後雨", 115: "晴後雪",
        200: "くもり", 201: "曇時々晴", 202: "曇一時雨", 203: "曇時々雨", 204: "曇一時雪",
        210: "曇後時々晴", 211: "曇後晴", 212: "曇後一時雨", 213: "曇後時々雨", 214: "曇後雨", 215: "曇後雪",
        300: "雨", 301: "雨時々晴", 302: "雨時々止む", 303: "雨時々雪", 311: "雨後晴", 313: "雨後曇", 314: "雨後雪",
        400: "雪", 401: "雪時々晴", 402: "雪時々止む", 403: "雪時々雨", 411: "雪後晴", 413: "雪後曇", 414: "雪後雨",
        550: "猛暑", 600: "うすぐもり", 650: "小雨", 800: "雷", 850: "大雨",
    ]

    public static func weatherOf(code: Int?) -> String {
        guard let code else { return "" }
        if let mapped = wnCodes[code] { return mapped }
        switch code / 100 {
        case 1, 5: return "晴れ"
        case 2: return "くもり"
        case 3: return "雨"
        case 4: return "雪"
        case 6: return code >= 650 ? "小雨" : "くもり"
        case 8: return "雷雨"
        default: return ""
        }
    }

    private static func windDir(from text: String) -> String? {
        let matches = HTMLUtil.allMatches("wind/png/wind_(\\d+)_(\\d+)\\.png", in: text)
        guard let m = matches.first, m.count > 2 else { return nil }
        if m[1] == "0" { return nil }
        guard let n = Int(m[2]), (1...16).contains(n) else { return nil }
        return DIRS16[n % 16]
    }

    public static func overview(html: String, today: SimpleDate) throws -> Overview {
        let titleBefore = HTMLUtil.title(html).components(separatedBy: "の天気予報").first
        let location = (titleBefore?.isEmpty == false) ? titleBefore : nil

        var obs: [String: Double] = [:]
        for m in HTMLUtil.allMatches("<li class=\"obs_block\">\\s*<p class=\"title\">([^<]+)</p>.*?<p class=\"value\">([^<]+)</p>", in: html, dotMatchesAll: true) {
            if let v = HTMLUtil.num(HTMLUtil.clean(m[2])) {
                obs[HTMLUtil.clean(m[1])] = v
            }
        }

        var currentWeather = ""
        if let firstObs = html.range(of: "<li class=\"obs_block\">") {
            let prefix = String(html[..<firstObs.lowerBound])
            if let fig = prefix.range(of: "<figcaption", options: .backwards) {
                let tail = String(html[fig.lowerBound...])
                currentWeather = HTMLUtil.clean(HTMLUtil.firstGroup("<figcaption[^>]*>(.*?)</figcaption>", in: tail, dotMatchesAll: true))
            }
        }

        let current = CurrentObservation(
            temp: obs["気温"],
            humidity: obs["湿度"],
            pressure: obs["気圧"],
            wind: obs["風"],
            weather: currentWeather.isEmpty ? nil : currentWeather
        )

        let heads = HTMLUtil.allMatchRanges("<h3[^>]*>(.*?)</h3>", in: html, dotMatchesAll: true)
            .filter { HTMLUtil.monthDay($0.1[1]) != nil }
            .map { ($0.0.lowerBound, HTMLUtil.clean($0.1[1])) }
        let startIdx = heads.firstIndex(where: { $0.1.contains("今日") }) ?? 0

        var days: [DayForecast] = []
        var i = startIdx
        while i < heads.count && days.count < 3 {
            let (pos, text) = heads[i]
            let chunk: String
            if i + 1 < heads.count {
                chunk = String(html[pos..<heads[i + 1].0])
            } else {
                chunk = HTMLUtil.substring(of: html, from: pos, maxLength: 9000)
            }
            i += 1
            guard let dm = HTMLUtil.monthDay(text) else { continue }
            var weather = HTMLUtil.clean(HTMLUtil.firstGroup("<p class=\"status pc\">([^<]*)</p>", in: chunk))
            if weather.isEmpty {
                weather = HTMLUtil.clean(HTMLUtil.firstGroup("<figcaption[^>]*>(.*?)</figcaption>", in: chunk, dotMatchesAll: true))
            }
            guard let high = HTMLUtil.int(HTMLUtil.firstGroup("<div class=\"high\">\\s*<dt>最高</dt>\\s*<dd>(-?\\d+)℃", in: chunk)) else { continue }
            let low = HTMLUtil.int(HTMLUtil.firstGroup("<div class=\"low\">\\s*<dt>最低</dt>\\s*<dd>(-?\\d+)℃", in: chunk))
            let precip: [Int?]
            if let table = HTMLUtil.firstGroup("<table class=\"precipitation\">(.*?)</table>", in: chunk, dotMatchesAll: true) {
                precip = HTMLUtil.allMatches("<span>(\\d+)<span class=\"unit\">%</span></span>", in: table).map { Int($0[1]) }
            } else {
                precip = []
            }
            days.append(DayForecast(
                label: days.isEmpty ? "今日" : (days.count == 1 ? "明日" : "明後日"),
                date: resolveMonthDay(month: dm.0, day: dm.1, today: today),
                weather: weather,
                high: high,
                low: low,
                precip: precip,
                precipLabels: precip.count == 2 ? ["午前", "午後"] : ["00-06", "06-12", "12-18", "18-24"]
            ))
        }

        if days.isEmpty {
            throw NetworkError.message("予報データを抽出できませんでした")
        }
        return Overview(location: location, current: current, days: days)
    }

    public static func hourly(html: String, today: SimpleDate) throws -> HourlyForecast {
        let groups = HTMLUtil.allMatchRanges(
            "<div class=\"date\">\\s*<p>([^<]*)</p>\\s*</div>\\s*<div class=\"wx1h_content\">",
            in: html,
            dotMatchesAll: true
        )
        var points: [HourPoint] = []
        for (gi, g) in groups.enumerated() {
            guard let dayStr = HTMLUtil.firstGroup("(\\d{1,2})日", in: g.1[1]),
                  let day = Int(dayStr),
                  let date = resolveDay(day: day, today: today) else { continue }
            let from = g.0.upperBound
            let chunk: String
            if gi + 1 < groups.count {
                chunk = String(html[from..<groups[gi + 1].0.lowerBound])
            } else if let wxTable = html.range(of: "class=\"wx__table\"", range: from..<html.endIndex) {
                chunk = String(html[from..<wxTable.lowerBound])
            } else {
                chunk = HTMLUtil.substring(of: html, from: from, maxLength: 80_000)
            }

            for m in HTMLUtil.allMatches("<ul (?:id=\"[^\"]*\" )?class=\"list(?: past)?\">(.*?)</ul>", in: chunk, dotMatchesAll: true) {
                let it = m[1]
                guard let h = HTMLUtil.int(HTMLUtil.firstGroup("class=\"time\">\\s*<p>(\\d+)", in: it)) else { continue }
                let icon = HTMLUtil.firstGroup("wxicon/(\\d+)", in: it).flatMap(Int.init)
                points.append(HourPoint(
                    time: date.atStartOfDay().addingHours(h),
                    weather: weatherOf(code: icon),
                    temp: HTMLUtil.num(HTMLUtil.firstGroup("class=\"temp\">\\s*<p>(-?[\\d.]+)", in: it)),
                    rainMm: HTMLUtil.num(HTMLUtil.firstGroup("class=\"rain\">\\s*<p>([\\d.]+)", in: it)),
                    wind: HTMLUtil.num(HTMLUtil.firstGroup("class=\"wind\">.*?<p>([\\d.]+)<span>m/s", in: it, dotMatchesAll: true)),
                    windDir: windDir(from: it)
                ))
            }
        }
        if points.isEmpty {
            throw NetworkError.message("1時間ごとの天気を抽出できませんでした")
        }
        var seen = Set<SimpleDateTime>()
        let unique = points.filter { seen.insert($0.time).inserted }.sorted { $0.time < $1.time }
        let titleBefore = HTMLUtil.title(html).components(separatedBy: "の天気予報").first
        let location = (titleBefore?.isEmpty == false) ? titleBefore : nil
        return HourlyForecast(location: location, points: unique, stepHours: 1)
    }

    public static func weekly(html: String, today: SimpleDate) throws -> [WeekDay] {
        var seen = Set<SimpleDate>()
        let out: [WeekDay] = HTMLUtil.allMatches("<ul (?:id=\"[^\"]*\" )?class=\"wxweek_content( past)?\">(.*?)</ul>", in: html, dotMatchesAll: true)
            .filter { $0[1].isEmpty }
            .compactMap { m in
                let it = m[2]
                guard let day = HTMLUtil.int(HTMLUtil.firstGroup("<p class=\"day\">(\\d+)", in: it)),
                      let date = resolveDay(day: day, today: today) else { return nil }
                guard seen.insert(date).inserted else { return nil }
                let icon = HTMLUtil.firstGroup("wxicon/(\\d+)", in: it).flatMap(Int.init)
                return WeekDay(
                    date: date,
                    weather: weatherOf(code: icon),
                    high: HTMLUtil.int(HTMLUtil.firstGroup("class=\"high\">\\s*<p>(-?\\d+)", in: it)),
                    low: HTMLUtil.int(HTMLUtil.firstGroup("class=\"low\">\\s*<p>(-?\\d+)", in: it)),
                    pop: HTMLUtil.firstGroup("class=\"rain\">\\s*<p>(\\d+)<span>%", in: it).flatMap(Int.init)
                )
            }
        if out.isEmpty {
            throw NetworkError.message("週間天気を抽出できませんでした")
        }
        return out
    }
}
