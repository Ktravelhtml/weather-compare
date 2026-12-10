import SwiftUI

/// 天気と時間帯に応じた大気グラデーション背景。
/// iOS 26 の Liquid Glass カードや浮遊タブバーが背後の空の色を自然に屈折させる。
public struct WeatherSkyBackground: View {
    @Environment(\.colorScheme) private var scheme
    let weatherText: String?
    let hour: Int

    public init(weatherText: String?, hour: Int = JST.now().hour) {
        self.weatherText = weatherText
        self.hour = hour
    }

    public var body: some View {
        let palette = skyPalette()
        ZStack {
            LinearGradient(
                colors: palette.gradient,
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )

            // 柔らかい大気の光（Liquid Glass の屈折感を高める）
            RadialGradient(
                colors: [palette.glow.opacity(0.45), .clear],
                center: .topTrailing,
                startRadius: 20,
                endRadius: 360
            )
            .offset(x: 40, y: -60)

            RadialGradient(
                colors: [palette.accent.opacity(0.28), .clear],
                center: .bottomLeading,
                startRadius: 10,
                endRadius: 320
            )
            .offset(x: -40, y: 80)
        }
        .ignoresSafeArea()
        .animation(.easeInOut(duration: 0.7), value: weatherText)
    }

    private struct SkyPalette {
        let gradient: [Color]
        let glow: Color
        let accent: Color
    }

    private func skyPalette() -> SkyPalette {
        let wx = WeatherClassifier.classify(weatherText)?.main
        let isNight = hour < 5 || hour >= 19
        let isDusk = (hour >= 16 && hour < 19) || (hour >= 5 && hour < 7)

        if scheme == .dark || isNight {
            switch wx {
            case .rain, .heavyRain, .lightRain, .thunder:
                return SkyPalette(
                    gradient: [Color(hex: 0x0B1526), Color(hex: 0x16243D), Color(hex: 0x0E1A2D)],
                    glow: Color(hex: 0x3A6EA5),
                    accent: Color(hex: 0x1E3A5F)
                )
            case .snow, .heavySnow, .sleet:
                return SkyPalette(
                    gradient: [Color(hex: 0x142033), Color(hex: 0x24344D), Color(hex: 0x152236)],
                    glow: Color(hex: 0x8EC5FC),
                    accent: Color(hex: 0x4A6FA5)
                )
            case .cloud, .fog:
                return SkyPalette(
                    gradient: [Color(hex: 0x111927), Color(hex: 0x1E293B), Color(hex: 0x131B29)],
                    glow: Color(hex: 0x475569),
                    accent: Color(hex: 0x334155)
                )
            default:
                return SkyPalette(
                    gradient: [Color(hex: 0x09142B), Color(hex: 0x132A52), Color(hex: 0x0C1C38)],
                    glow: Color(hex: 0x3B82F6),
                    accent: Color(hex: 0x6366F1)
                )
            }
        }

        // Light mode daytime / dusk
        switch wx {
        case .rain, .heavyRain, .lightRain, .thunder:
            return SkyPalette(
                gradient: [Color(hex: 0x8DA4BD), Color(hex: 0xB8C9DB), Color(hex: 0xDCE5F0)],
                glow: Color(hex: 0x5B86B8),
                accent: Color(hex: 0x7A9CC6)
            )
        case .snow, .heavySnow, .sleet:
            return SkyPalette(
                gradient: [Color(hex: 0xB9D2E8), Color(hex: 0xD7E6F5), Color(hex: 0xEEF5FC)],
                glow: Color(hex: 0xFFFFFF),
                accent: Color(hex: 0x9BC4E2)
            )
        case .cloud, .fog:
            return SkyPalette(
                gradient: [Color(hex: 0xA8BED4), Color(hex: 0xCDDCEB), Color(hex: 0xE6EEF6)],
                glow: Color(hex: 0xE2ECF5),
                accent: Color(hex: 0x90AFCB)
            )
        case .hot:
            return SkyPalette(
                gradient: [Color(hex: 0x58A6F2), Color(hex: 0x96CAFA), Color(hex: 0xFBE4C8)],
                glow: Color(hex: 0xFFB347),
                accent: Color(hex: 0xFF8C42)
            )
        default:
            if isDusk {
                return SkyPalette(
                    gradient: [Color(hex: 0x5E88C7), Color(hex: 0xC6A2B5), Color(hex: 0xF5D0B5)],
                    glow: Color(hex: 0xFFA463),
                    accent: Color(hex: 0x7DA2D9)
                )
            }
            return SkyPalette(
                gradient: [Color(hex: 0x4E9CE6), Color(hex: 0x8CC4F5), Color(hex: 0xD8ECFD)],
                glow: Color(hex: 0xFFE699),
                accent: Color(hex: 0x5FB2F7)
            )
        }
    }
}
