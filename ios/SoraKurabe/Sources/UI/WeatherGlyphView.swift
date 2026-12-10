import SwiftUI

/// 天気文言を分類してネイティブ SF Symbols マルチカラーで描画するビュー。
/// 「晴のち雨」「曇時々晴」などの複合天気も直感的に表現する（アプリ本体・WidgetKit 共通）。
public struct WeatherGlyphView: View {
    public let text: String?
    public var size: CGFloat = 28

    public init(text: String?, size: CGFloat = 28) {
        self.text = text
        self.size = size
    }

    public var body: some View {
        let icon = WeatherClassifier.classify(text)
        Group {
            if let icon {
                switch icon.join {
                case .none:
                    singleGlyph(icon.main, size: size)
                case .sometimes:
                    ZStack(alignment: .bottomTrailing) {
                        singleGlyph(icon.main, size: size * 0.92)
                            .offset(x: -size * 0.08, y: -size * 0.06)
                        if let sub = icon.sub {
                            singleGlyph(sub, size: size * 0.56)
                                .padding(2)
                                .background(Circle().fill(.ultraThinMaterial))
                                .offset(x: size * 0.10, y: size * 0.08)
                        }
                    }
                    .frame(width: size * 1.18, height: size * 1.08)
                case .later:
                    HStack(spacing: max(1, size * 0.04)) {
                        singleGlyph(icon.main, size: size * 0.78)
                        Image(systemName: "arrow.right")
                            .font(.system(size: max(8, size * 0.30), weight: .bold))
                            .foregroundStyle(.secondary)
                        if let sub = icon.sub {
                            singleGlyph(sub, size: size * 0.78)
                        }
                    }
                }
            } else {
                Image(systemName: "thermometer.medium")
                    .symbolRenderingMode(.multicolor)
                    .font(.system(size: size * 0.8))
                    .foregroundStyle(.secondary)
            }
        }
        .accessibilityLabel(text ?? "天気")
    }

    @ViewBuilder
    private func singleGlyph(_ wx: Wx, size: CGFloat) -> some View {
        Image(systemName: symbolName(for: wx))
            .symbolRenderingMode(.multicolor)
            .font(.system(size: size * 0.85, weight: .medium))
            .foregroundStyle(fallbackColor(for: wx))
    }

    private func symbolName(for wx: Wx) -> String {
        switch wx {
        case .sun: return "sun.max.fill"
        case .hot: return "sun.max.trianglebadge.exclamationmark.fill"
        case .cloud: return "cloud.fill"
        case .fog: return "cloud.fog.fill"
        case .lightRain: return "cloud.drizzle.fill"
        case .rain: return "cloud.rain.fill"
        case .heavyRain: return "cloud.heavyrain.fill"
        case .sleet: return "cloud.sleet.fill"
        case .snow: return "cloud.snow.fill"
        case .heavySnow: return "wind.snow"
        case .thunder: return "cloud.bolt.rain.fill"
        }
    }

    private func fallbackColor(for wx: Wx) -> Color {
        switch wx {
        case .sun: return .orange
        case .hot: return .red
        case .cloud, .fog: return .secondary
        case .lightRain, .rain, .heavyRain: return .blue
        case .sleet, .snow, .heavySnow: return .cyan
        case .thunder: return .indigo
        }
    }
}

/// 風向き矢印（吹いてくる方向から進行方向へ回転）
public struct WindArrowView: View {
    public let fromDegrees: Double
    public var color: Color = .secondary
    public var size: CGFloat = 12

    public init(fromDegrees: Double, color: Color = .secondary, size: CGFloat = 12) {
        self.fromDegrees = fromDegrees
        self.color = color
        self.size = size
    }

    public var body: some View {
        Image(systemName: "location.north.fill")
            .font(.system(size: size, weight: .semibold))
            .foregroundStyle(color)
            // 北(0°)から吹く風は南(180°)へ向かう
            .rotationEffect(.degrees(fromDegrees + 180))
    }
}
