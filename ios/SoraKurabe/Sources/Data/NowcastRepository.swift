import Foundation
import CoreGraphics
import ImageIO

public struct RadarFrame: Hashable, Sendable, Identifiable {
    public var id: String { "\(basetime)_\(validtime)" }
    public let basetime: String
    public let validtime: String
    public let time: SimpleDateTime
    public let isForecast: Bool

    public func tileURL(z: Int, x: Int, y: Int) -> String {
        "https://www.jma.go.jp/bosai/jmatile/data/nowc/\(basetime)/none/\(validtime)/surf/hrpns/\(z)/\(x)/\(y).png"
    }
}

public struct RainPoint: Hashable, Sendable, Identifiable {
    public var id: SimpleDateTime { time }
    public let time: SimpleDateTime
    public let mmh: Double?
    public let isForecast: Bool
}

public struct Nowcast: Sendable {
    public let frames: [RadarFrame]
    public let nowIndex: Int
    public let points: [RainPoint]
    public let fetchedAt: Date
}

public enum RainLevel: CaseIterable, Sendable {
    case l0, l1, l5, l10, l20, l30, l50, l80

    public var lower: Double {
        switch self {
        case .l0: return 0.0
        case .l1: return 1.0
        case .l5: return 5.0
        case .l10: return 10.0
        case .l20: return 20.0
        case .l30: return 30.0
        case .l50: return 50.0
        case .l80: return 80.0
        }
    }

    public var rgb: UInt32 {
        switch self {
        case .l0: return 0xF2F2FF
        case .l1: return 0xA0D2FF
        case .l5: return 0x218CFF
        case .l10: return 0x0041FF
        case .l20: return 0xFAF500
        case .l30: return 0xFF9900
        case .l50: return 0xFF2800
        case .l80: return 0xB40068
        }
    }

    public var label: String {
        switch self {
        case .l0: return "1未満"
        case .l1: return "1"
        case .l5: return "5"
        case .l10: return "10"
        case .l20: return "20"
        case .l30: return "30"
        case .l50: return "50"
        case .l80: return "80"
        }
    }

    public static func mmh(forRGB rgb: UInt32) -> Double? {
        switch rgb & 0xFFFFFF {
        case 0xF2F2FF: return 0.5
        case 0xA0D2FF: return 3.0
        case 0x218CFF: return 7.5
        case 0x0041FF: return 15.0
        case 0xFAF500: return 25.0
        case 0xFF9900: return 40.0
        case 0xFF2800: return 65.0
        case 0xB40068: return 90.0
        default: return nil
        }
    }

    public static func of(_ mmh: Double) -> RainLevel? {
        if mmh <= 0.0 { return nil }
        return allCases.last { mmh >= $0.lower }
    }
}

public enum TileMath {
    public static func x(lon: Double, z: Int) -> Double {
        (lon + 180.0) / 360.0 * Double(1 << z)
    }

    public static func y(lat: Double, z: Int) -> Double {
        let r = lat * .pi / 180.0
        return (1.0 - asinh(tan(r)) / .pi) / 2.0 * Double(1 << z)
    }
}

public actor TileCache {
    public static let shared = TileCache()

    private var cache: [String: Data] = [:]
    private var order: [String] = []
    private let maxEntries = 300
    private var inFlight: [String: Task<Data, Error>] = [:]

    public func peek(_ url: String) -> Data? {
        cache[url]
    }

    public func get(_ url: String) async throws -> Data {
        if let existing = cache[url] { return existing }
        if let task = inFlight[url] { return try await task.value }

        let task = Task<Data, Error> {
            let (data, _) = try await HTTPClient.fetchBytes(url: url, timeout: 10)
            return data
        }
        inFlight[url] = task
        do {
            let data = try await task.value
            inFlight[url] = nil
            cache[url] = data
            order.append(url)
            if order.count > maxEntries {
                let evicted = order.removeFirst()
                cache.removeValue(forKey: evicted)
            }
            return data
        } catch {
            inFlight[url] = nil
            throw error
        }
    }
}

public enum NowcastRepository {
    private static let base = "https://www.jma.go.jp/bosai/jmatile/data/nowc"
    private static let pointZ = 10

    public static func parseTimes(_ json: String, isForecast: Bool) -> [RadarFrame] {
        let matches = HTMLUtil.allMatches(
            "\"basetime\"\\s*:\\s*\"(\\d{14})\"\\s*,\\s*\"validtime\"\\s*:\\s*\"(\\d{14})\"",
            in: json
        )
        let df = DateFormatter()
        df.dateFormat = "yyyyMMddHHmmss"
        df.timeZone = TimeZone(secondsFromGMT: 0)
        df.locale = Locale(identifier: "en_US_POSIX")

        return matches.compactMap { m in
            guard m.count > 2, let date = df.date(from: m[2]) else { return nil }
            return RadarFrame(basetime: m[1], validtime: m[2], time: SimpleDateTime(from: date), isForecast: isForecast)
        }
    }

    public static func buildFrames(n1: String, n2: String, pastFrames: Int = 12) -> ([RadarFrame], Int) {
        var seenObs = Set<String>()
        let obsAll = parseTimes(n1, isForecast: false)
            .filter { seenObs.insert($0.validtime).inserted }
            .sorted { $0.validtime < $1.validtime }
        let obs = Array(obsAll.suffix(pastFrames + 1))
        let lastValid = obs.last?.validtime ?? ""

        var seenFc = Set<String>()
        let fc = parseTimes(n2, isForecast: true)
            .filter { $0.validtime > lastValid }
            .filter { seenFc.insert($0.validtime).inserted }
            .sorted { $0.validtime < $1.validtime }

        return (obs + fc, max(0, obs.count - 1))
    }

    public static func load(city: City) async throws -> Nowcast {
        async let n1Task = HTTPClient.fetchBytes(url: "\(base)/targetTimes_N1.json")
        async let n2Task = HTTPClient.fetchBytes(url: "\(base)/targetTimes_N2.json")
        let (n1Data, _) = try await n1Task
        let (n2Data, _) = try await n2Task
        let n1 = String(data: n1Data, encoding: .utf8) ?? ""
        let n2 = String(data: n2Data, encoding: .utf8) ?? ""

        let (frames, nowIndex) = buildFrames(n1: n1, n2: n2)
        if frames.isEmpty {
            throw NetworkError.message("レーダーの時刻を取得できませんでした")
        }

        let fx = TileMath.x(lon: city.lon, z: pointZ)
        let fy = TileMath.y(lat: city.lat, z: pointZ)
        let tx = Int(floor(fx))
        let ty = Int(floor(fy))
        let px = max(0, min(255, Int((fx - Double(tx)) * 256.0)))
        let py = max(0, min(255, Int((fy - Double(ty)) * 256.0)))

        let points: [RainPoint] = await withTaskGroup(of: (Int, RainPoint).self) { group in
            for (idx, frame) in frames.enumerated() {
                group.addTask {
                    let mmh: Double?
                    if let png = try? await TileCache.shared.get(frame.tileURL(z: pointZ, x: tx, y: ty)) {
                        mmh = samplePNG(png, px: px, py: py)
                    } else {
                        mmh = nil
                    }
                    return (idx, RainPoint(time: frame.time, mmh: mmh, isForecast: frame.isForecast))
                }
            }
            var collected: [(Int, RainPoint)] = []
            for await item in group {
                collected.append(item)
            }
            return collected.sorted { $0.0 < $1.0 }.map(\.1)
        }

        return Nowcast(frames: frames, nowIndex: nowIndex, points: points, fetchedAt: Date())
    }

    /// 地点まわり 3×3 ピクセルのいちばん強い雨（mm/h）。透明は 0
    private static func samplePNG(_ pngData: Data, px: Int, py: Int) -> Double? {
        guard let source = CGImageSourceCreateWithData(pngData as CFData, nil),
              let cgImage = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
            return nil
        }
        let width = cgImage.width
        let height = cgImage.height
        guard width > 0, height > 0 else { return nil }

        var raw = [UInt8](repeating: 0, count: width * height * 4)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(
            data: &raw,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else {
            return nil
        }
        ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))

        var best = 0.0
        for dx in -1...1 {
            for dy in -1...1 {
                let x = max(0, min(width - 1, px + dx))
                let y = max(0, min(height - 1, py + dy))
                let offset = (y * width + x) * 4
                let a = raw[offset + 3]
                if a < 128 { continue }
                // premultiplied を元に戻す（不透明ならそのまま）
                let r = a == 255 ? UInt32(raw[offset]) : min(255, UInt32(raw[offset]) * 255 / UInt32(a))
                let g = a == 255 ? UInt32(raw[offset + 1]) : min(255, UInt32(raw[offset + 1]) * 255 / UInt32(a))
                let b = a == 255 ? UInt32(raw[offset + 2]) : min(255, UInt32(raw[offset + 2]) * 255 / UInt32(a))
                let rgb = (r << 16) | (g << 8) | b
                if let mmh = RainLevel.mmh(forRGB: rgb), mmh > best {
                    best = mmh
                }
            }
        }
        return best
    }
}
