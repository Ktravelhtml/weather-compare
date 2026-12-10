import SwiftUI

// MARK: - JMA Weather Alerts Strip

public struct AlertStripView: View {
    let alerts: [WeatherAlert]
    let area: String?
    let class20: String?

    public var body: some View {
        if !alerts.isEmpty {
            let maxLevel = alerts.map(\.level).max() ?? 2
            let tint = levelColor(maxLevel)

            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 6) {
                    Image(systemName: maxLevel >= 3 ? "exclamationmark.triangle.fill" : "exclamationmark.circle.fill")
                        .foregroundStyle(tint)
                    Text(area.map { "\($0)の警報・注意報" } ?? "警報・注意報")
                        .font(.subheadline.weight(.semibold))
                    Spacer()
                    if let code = class20,
                       let url = URL(string: "https://www.jma.go.jp/bosai/warning/#area_type=class20s&area_code=\(code)") {
                        Link(destination: url) {
                            Label("気象庁", systemImage: "arrow.up.right")
                                .font(.caption.weight(.medium))
                        }
                    }
                }

                FlowBadgeWrap(items: alerts) { alert in
                    Text(alert.name)
                        .font(.caption.weight(.bold))
                        .foregroundStyle(alert.level == 2 ? Color.black : Color.white)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(Capsule().fill(levelColor(alert.level)))
                }
            }
            .padding(14)
            .liquidGlassCard(cornerRadius: 20, tint: tint)
        }
    }

    private func levelColor(_ level: Int) -> Color {
        switch level {
        case 5: return Color(hex: 0x6B007B)
        case 4: return Color(hex: 0x9E0028)
        case 3: return Color(hex: 0xD92626)
        default: return Color(hex: 0xF5C400)
        }
    }
}

/// 折り返しバッジレイアウト
private struct FlowBadgeWrap<Item: Identifiable, Content: View>: View {
    let items: [Item]
    @ViewBuilder let content: (Item) -> Content

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(items) { item in
                    content(item)
                }
            }
        }
    }
}

// MARK: - Life Index Horizontal Row (tenki.jp)

public struct LifeIndexRowView: View {
    let items: [LifeIndex]
    let tenkiURL: String

    public var body: some View {
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text("生活指数")
                        .font(.headline)
                    Spacer()
                    if let url = URL(string: tenkiURL) {
                        Link("tenki.jp", destination: url)
                            .font(.caption)
                    }
                }
                .padding(.horizontal, 4)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(items) { item in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(item.title)
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Text(item.value)
                                    .font(.subheadline.weight(.bold))
                                    .lineLimit(2)
                                if let comment = item.comment {
                                    Text(comment)
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(2)
                                }
                            }
                            .frame(width: 136, alignment: .leading)
                            .padding(12)
                            .liquidGlassCard(cornerRadius: 18)
                        }
                    }
                    .padding(.vertical, 2)
                }
            }
        }
    }
}

// MARK: - Sunrise & Sunset Card

public struct SunCardView: View {
    let days: [SunTimes]

    public var body: some View {
        if let today = days.first {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Image(systemName: "sun.horizon.fill")
                        .symbolRenderingMode(.multicolor)
                    Text("日の出・日の入り")
                        .font(.headline)
                    Spacer()
                    if let mins = today.daylightMinutes {
                        Text("昼の長さ \(mins / 60)時間\(mins % 60)分")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                HStack(spacing: 12) {
                    sunStat(label: "日の出", value: formatHM(today.rise), icon: "sunrise.fill")
                    Divider().frame(height: 36).opacity(0.4)
                    sunStat(label: "日の入り", value: formatHM(today.set), icon: "sunset.fill")
                }
            }
            .padding(16)
            .liquidGlassCard(cornerRadius: 24)
        }
    }

    private func sunStat(label: String, value: String, icon: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .symbolRenderingMode(.multicolor)
                .font(.title3)
            VStack(alignment: .leading, spacing: 2) {
                Text(label)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Text(value)
                    .font(.title3.weight(.semibold).monospacedDigit())
            }
            Spacer()
        }
    }

    private func formatHM(_ hm: (hour: Int, minute: Int)?) -> String {
        guard let hm else { return "—" }
        return String(format: "%d:%02d", hm.hour, hm.minute)
    }
}

// MARK: - JMA Overview Text Card

public struct OverviewTextCardView: View {
    let text: String
    let office: String?
    @State private var expanded = false

    public var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("天気概況")
                    .font(.headline)
                Spacer()
                if let office, !office.isEmpty {
                    Text(office)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }

            Text(text)
                .font(.subheadline)
                .foregroundStyle(.primary.opacity(0.9))
                .lineLimit(expanded ? nil : 4)
                .fixedSize(horizontal: false, vertical: true)

            Button(expanded ? "折りたたむ" : "全文を読む") {
                withAnimation(.snappy) {
                    expanded.toggle()
                }
            }
            .font(.caption.weight(.semibold))
        }
        .padding(16)
        .liquidGlassCard(cornerRadius: 24)
    }
}
