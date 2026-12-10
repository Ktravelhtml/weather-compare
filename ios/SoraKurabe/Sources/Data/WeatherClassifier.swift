import Foundation

public enum Wx: String, CaseIterable, Sendable, Hashable {
    case sun, hot, cloud, fog
    case lightRain, rain, heavyRain
    case sleet, snow, heavySnow
    case thunder

    public var isWet: Bool {
        switch self {
        case .lightRain, .rain, .heavyRain, .sleet, .snow, .heavySnow, .thunder:
            return true
        case .sun, .hot, .cloud, .fog:
            return false
        }
    }
}

public enum WxJoin: Sendable, Hashable {
    case none
    case sometimes
    case later
}

public struct WxIcon: Sendable, Hashable {
    public let main: Wx
    public let sub: Wx?
    public let join: WxJoin

    public init(main: Wx, sub: Wx? = nil, join: WxJoin = .none) {
        self.main = main
        self.sub = sub
        self.join = join
    }

    public var isWet: Bool {
        main.isWet || (sub?.isWet == true)
    }
}

/// 各サイトの天気文言を区分に分ける（Android 版 WeatherClassifier と同一ロジック）
public enum WeatherClassifier {
    private static let sometimesSeparators = ["時々", "一時", "朝夕", "朝晩", "夕方", "夜は", "昼頃"]

    public static func classify(_ raw: String?) -> WxIcon? {
        guard let raw, !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "曇り", with: "くもり")
            .replacingOccurrences(of: "曇", with: "くもり")
            .replacingOccurrences(of: "晴れ", with: "晴")
            .replacingOccurrences(of: "快晴", with: "晴")
            .replacingOccurrences(of: "後", with: "のち")
            .replacingOccurrences(of: "止む", with: "止")
            .replacingOccurrences(of: "やむ", with: "止")

        if let s = single(t) {
            return WxIcon(main: s)
        }

        let later = t.components(separatedBy: "のち")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        if later.count >= 2 {
            let firstHead = splitSometimes(later.first!).first ?? ""
            guard let a = word(firstHead) else { return fallback(t) }
            let lastTail = splitSometimes(later.last!).last ?? ""
            guard let b = word(lastTail) else { return WxIcon(main: a) }
            return a == b ? WxIcon(main: a) : WxIcon(main: a, sub: b, join: .later)
        }

        let parts = splitSometimes(t)
        if parts.count >= 2 {
            guard let a = word(parts[0]) else { return fallback(t) }
            let b: Wx? = parts[1].hasPrefix("止") ? .cloud : word(parts[1])
            guard let b else { return WxIcon(main: a) }
            return a == b ? WxIcon(main: a) : WxIcon(main: a, sub: b, join: .sometimes)
        }

        return fallback(t)
    }

    private static func splitSometimes(_ s: String) -> [String] {
        var result = [s]
        for sep in sometimesSeparators {
            result = result.flatMap { $0.components(separatedBy: sep) }
        }
        return result.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
    }

    private static func single(_ t: String) -> Wx? {
        if t.contains("猛暑") { return .hot }
        if t.contains("大雨") || t.contains("嵐") || t.contains("豪雨") || t.contains("強雨") { return .heavyRain }
        if t.contains("大雪") || t.contains("吹雪") { return .heavySnow }
        if t.contains("みぞれ") || t.contains("雨か雪") || t.contains("雪か雨") || t.contains("雨または雪") { return .sleet }
        return nil
    }

    private static func word(_ w: String) -> Wx? {
        let s = w.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.isEmpty { return nil }
        if s.contains("雷") { return .thunder }
        if s.contains("雪") { return .snow }
        if s.contains("小雨") || s.contains("弱雨") || s.contains("弱い雨") || s.contains("霧雨") || s.contains("にわか雨") { return .lightRain }
        if s.contains("雨") { return .rain }
        if s.contains("霧") { return .fog }
        if s.contains("くもり") || s.contains("ぐもり") { return .cloud }
        if s.contains("晴") || s.contains("日差し") { return .sun }
        if s.contains("止") { return .cloud }
        return nil
    }

    private static func fallback(_ t: String) -> WxIcon? {
        word(t).map { WxIcon(main: $0) }
    }
}
