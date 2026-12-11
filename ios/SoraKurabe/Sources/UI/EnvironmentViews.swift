import SwiftUI

public struct AirAndSkyDashboardView: View {
    let air: AirAndSky
    let tempC: Double?
    let humidityPct: Double?
    let weatherText: String?

    public var body: some View {
        let dryness = EnvironmentRepository.drynessAdvice(tempC: tempC, humidityPct: humidityPct)
        let star = EnvironmentRepository.starlightScore(weatherText: weatherText, moonAge: air.moonAge)

        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("大気質・黄砂・乾燥・星空")
                    .font(.subheadline.weight(.bold))
                Spacer()
                Text("Open-Meteo / 天文計算")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }

            HStack(spacing: 8) {
                envTile(
                    title: "PM2.5",
                    value: air.pm25.map { String(format: "%.1f", $0) } ?? "—",
                    sub: pm25Badge(air.pm25)?.0 ?? "μg/m³",
                    tint: pm25Badge(air.pm25)?.1 ?? .secondary,
                    isBadge: air.pm25 != nil
                )
                envTile(
                    title: "黄砂",
                    value: air.dust.map { "\(Int($0.rounded()))" } ?? "—",
                    sub: dustBadge(air.dust)?.0 ?? "μg/m³",
                    tint: dustBadge(air.dust)?.1 ?? .secondary,
                    isBadge: air.dust != nil
                )
                envTile(
                    title: "大気質 AQI",
                    value: air.usAqi.map(String.init) ?? "—",
                    sub: aqiBadge(air.usAqi)?.0 ?? "US AQI",
                    tint: aqiBadge(air.usAqi)?.1 ?? .secondary,
                    isBadge: air.usAqi != nil
                )
            }

            HStack(spacing: 8) {
                envTile(
                    title: "乾燥・ウイルス",
                    value: dryness?.0 ?? "—",
                    sub: dryness?.1 ?? "",
                    tint: drynessColor(dryness?.0),
                    isBadge: false,
                    highlightValue: dryness != nil
                )
                envTile(
                    title: "月齢 \(air.moonEmoji)",
                    value: String(format: "%.1f", air.moonAge),
                    sub: air.moonLabel,
                    tint: .accentColor,
                    isBadge: false
                )
                envTile(
                    title: "今夜の星空",
                    value: "\(star.0)%",
                    sub: star.1,
                    tint: star.0 >= 60 ? .indigo : .secondary,
                    isBadge: false,
                    highlightValue: star.0 >= 60
                )
            }
        }
        .padding(16)
        .liquidGlassCard(cornerRadius: 24)
    }

    @ViewBuilder
    private func envTile(
        title: String,
        value: String,
        sub: String,
        tint: Color,
        isBadge: Bool,
        highlightValue: Bool = false
    ) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(title)
                .font(.caption2)
                .foregroundStyle(.secondary)
                .lineLimit(1)
            Text(value)
                .font(.subheadline.weight(.bold).monospacedDigit())
                .foregroundStyle(highlightValue ? tint : .primary)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
            if isBadge {
                Text(sub)
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(tint)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 1.5)
                    .background(Capsule().fill(tint.opacity(0.16)))
                    .lineLimit(1)
            } else if !sub.isEmpty {
                Text(sub)
                    .font(.system(size: 10))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(9)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Color.secondary.opacity(0.10)))
    }

    private func pm25Badge(_ v: Double?) -> (String, Color)? {
        guard let v else { return nil }
        if v >= 70 { return ("多い", .red) }
        if v >= 35 { return ("やや多い", .orange) }
        return ("少ない", .green)
    }

    private func dustBadge(_ v: Double?) -> (String, Color)? {
        guard let v else { return nil }
        if v >= 100 { return ("多い", .red) }
        if v >= 40 { return ("やや多い", .orange) }
        return ("飛来なし", .green)
    }

    private func aqiBadge(_ v: Int?) -> (String, Color)? {
        guard let v else { return nil }
        if v >= 151 { return ("不良", .red) }
        if v >= 101 { return ("敏感注意", .orange) }
        if v >= 51 { return ("普通", .blue) }
        return ("良好", .green)
    }

    private func drynessColor(_ label: String?) -> Color {
        switch label {
        case "厳重警戒": return .red
        case "警戒": return .orange
        default: return .green
        }
    }
}

public struct WeatherChartAndTyphoonView: View {
    @Environment(\.openURL) private var openURL
    let env: EnvironmentBundle
    @State private var chartTab = 0
    @State private var fullScreenURL: URL? = nil

    public var body: some View {
        let tabs: [(String, String?)] = [
            ("実況", env.charts?.nowURL),
            ("24時間予想", env.charts?.ft24URL),
            ("48時間予想", env.charts?.ft48URL),
        ]
        let activeURL = (tabs.indices.contains(chartTab) ? tabs[chartTab].1 : nil).flatMap(URL.init(string:))
            ?? env.charts?.nowURL.flatMap(URL.init(string:))

        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("天気図・台風情報", systemImage: "globe.asia.australia.fill")
                    .font(.subheadline.weight(.bold))
                Spacer()
                Button("気象庁 ↗") {
                    if let u = URL(string: EnvironmentRepository.jmaWeatherMapURL) { openURL(u) }
                }
                .font(.caption.weight(.semibold))
            }

            // 台風ステータスバー
            Button {
                if let u = URL(string: EnvironmentRepository.jmaTyphoonURL) { openURL(u) }
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "hurricane")
                        .foregroundStyle(env.typhoons.isEmpty ? Color.secondary : Color.red)
                    Text(
                        env.typhoons.isEmpty
                            ? "現在、発生中の台風はありません"
                            : "発生中の台風：\(env.typhoons.map(\.name).joined(separator: "・"))"
                    )
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.primary)
                    Spacer()
                    Image(systemName: "arrow.up.right")
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(Color.accentColor)
                }
                .padding(10)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(env.typhoons.isEmpty ? Color.secondary.opacity(0.10) : Color.red.opacity(0.16))
                )
            }
            .buttonStyle(.plain)

            if let activeURL {
                Picker("天気図", selection: $chartTab) {
                    Text("実況").tag(0)
                    Text("24時間予想").tag(1)
                    Text("48時間予想").tag(2)
                }
                .pickerStyle(.segmented)

                Button {
                    fullScreenURL = activeURL
                } label: {
                    ZStack(alignment: .bottomTrailing) {
                        AsyncImage(url: activeURL) { phase in
                            switch phase {
                            case .success(let img):
                                img.resizable().aspectRatio(contentMode: .fit)
                            case .failure:
                                Text("天気図を読み込めませんでした").font(.caption).foregroundStyle(.secondary)
                                    .frame(maxWidth: .infinity, minHeight: 160)
                            default:
                                ProgressView().frame(maxWidth: .infinity, minHeight: 180)
                            }
                        }
                        .frame(maxWidth: .infinity)
                        .background(Color.white)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

                        Label("タップで拡大", systemImage: "plus.magnifyingglass")
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(Capsule().fill(.black.opacity(0.65)))
                            .padding(8)
                    }
                }
                .buttonStyle(.plain)
            }
        }
        .padding(16)
        .liquidGlassCard(cornerRadius: 24)
        .fullScreenCover(isPresented: Binding(get: { fullScreenURL != nil }, set: { if !$0 { fullScreenURL = nil } })) {
            if let u = fullScreenURL {
                WeatherChartZoomSheet(url: u) { fullScreenURL = nil }
            }
        }
    }
}

private struct WeatherChartZoomSheet: View {
    let url: URL
    let onClose: () -> Void
    @State private var scale: CGFloat = 1.0

    var body: some View {
        ZStack(alignment: .topTrailing) {
            Color.black.ignoresSafeArea()
            AsyncImage(url: url) { phase in
                if case .success(let img) = phase {
                    img.resizable()
                        .aspectRatio(contentMode: .fit)
                        .scaleEffect(scale)
                        .gesture(
                            MagnifyGesture()
                                .onChanged { val in
                                    scale = max(1.0, min(4.0, val.magnification))
                                }
                        )
                } else {
                    ProgressView().tint(.white)
                }
            }
            .padding(12)

            Button {
                onClose()
            } label: {
                Image(systemName: "xmark.circle.fill")
                    .font(.title)
                    .foregroundStyle(.white)
                    .padding(18)
            }
        }
    }
}
