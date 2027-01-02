import SwiftUI

private enum NewsFilterOption: String, CaseIterable, Identifiable {
    case all
    case weathernews
    case tenki
    case disaster

    var id: String { rawValue }

    var label: String {
        switch self {
        case .all: return "すべて"
        case .weathernews: return "ウェザーニュース"
        case .tenki: return "tenki.jp"
        case .disaster: return "地震・警報"
        }
    }

    var sourceKey: String? {
        switch self {
        case .all, .disaster: return nil
        case .weathernews: return "weathernews"
        case .tenki: return "tenki"
        }
    }
}

public struct NewsTabView: View {
    @Bindable var vm: WeatherViewModel
    let onOpenDisasterMap: (DisasterMapMode) -> Void
    @State private var filter: NewsFilterOption = .all
    @State private var selectedArticle: NewsItem? = nil

    public init(vm: WeatherViewModel, onOpenDisasterMap: @escaping (DisasterMapMode) -> Void = { _ in }) {
        self.vm = vm
        self.onOpenDisasterMap = onOpenDisasterMap
    }

    public var body: some View {
        ZStack {
            WeatherSkyBackground(weatherText: vm.primaryWeatherText)

            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    // フィルタチップ
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(NewsFilterOption.allCases) { opt in
                                let on = filter == opt
                                Button {
                                    withAnimation(.snappy(duration: 0.2)) { filter = opt }
                                } label: {
                                    Text(opt.label)
                                        .font(.caption.weight(on ? .bold : .medium))
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 8)
                                        .foregroundStyle(on ? .white : .primary)
                                        .background(
                                            Capsule().fill(on ? Color.accentColor : Color.secondary.opacity(0.16))
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    if filter == .disaster {
                        if let dis = vm.disaster.data {
                            DisasterFullSectionView(bundle: dis, onOpenDisasterMap: onOpenDisasterMap)
                        } else if vm.disaster.loading {
                            ProgressView("地震・警報を取得中...")
                                .frame(maxWidth: .infinity, minHeight: 200)
                        } else {
                            Button("地震・警報を再取得") { vm.loadDisaster(force: true) }
                                .liquidGlassButton()
                                .frame(maxWidth: .infinity, minHeight: 160)
                        }
                    } else if vm.news.data == nil && vm.news.loading {
                        ProgressView("気象ニュースを取得中...")
                            .frame(maxWidth: .infinity, minHeight: 200)
                    } else if vm.news.data == nil, let err = vm.news.error {
                        VStack(spacing: 10) {
                            Text("気象ニュースを取得できませんでした")
                                .font(.headline)
                            Text(err)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Button("再試行") { vm.loadNews(force: true) }
                                .liquidGlassButton()
                        }
                        .frame(maxWidth: .infinity, minHeight: 200)
                    } else if let bundle = vm.news.data {
                        let failed = bundle.sources.filter { !$0.ok }
                        ForEach(failed) { src in
                            HStack(spacing: 8) {
                                Image(systemName: "exclamationmark.triangle.fill")
                                    .foregroundStyle(.orange)
                                Text("\(src.label): 取得できませんでした（\(src.error ?? "不明なエラー")）")
                                    .font(.caption)
                                Spacer()
                                Button("再試行") { vm.loadNews(force: true) }
                                    .font(.caption.weight(.bold))
                            }
                            .padding(12)
                            .liquidGlassCard(cornerRadius: 16)
                        }

                        let merged = bundle.sources
                            .filter { $0.ok && (filter.sourceKey == nil || $0.key == filter.sourceKey) }
                            .flatMap(\.items)
                            .sorted { ($0.date ?? .distantPast) > ($1.date ?? .distantPast) }

                        if merged.isEmpty {
                            Text("表示できる記事がありません")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity, minHeight: 160)
                        } else {
                            ForEach(merged) { item in
                                Button {
                                    selectedArticle = item
                                } label: {
                                    newsRow(item)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 32)
            }
            .refreshable {
                await vm.refresh()
            }
        }
        .navigationTitle("気象ニュース")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                VStack(spacing: 1) {
                    Text("気象ニュース").font(.headline)
                    Text(vm.subtitleText).font(.caption2).foregroundStyle(.secondary)
                }
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    vm.loadNews(force: true)
                } label: {
                    if vm.news.loading {
                        ProgressView().controlSize(.small)
                    } else {
                        Image(systemName: "arrow.clockwise")
                    }
                }
            }
        }
        .fullScreenCover(item: $selectedArticle) { item in
            NewsArticleView(item: item)
        }
    }

    @ViewBuilder
    private func newsRow(_ item: NewsItem) -> some View {
        let isWn = item.source == "weathernews"
        let dotSrc: WeatherSource = isWn ? .weathernews : .tenki
        let srcLabel = isWn ? "ウェザーニュース" : "tenki.jp"
        let badgeTint: Color = {
            switch item.kind {
            case .news: return .accentColor
            case .forecaster: return .orange
            case .column: return .purple
            }
        }()

        HStack(alignment: .top, spacing: 12) {
            VStack(alignment: .leading, spacing: 5) {
                HStack(spacing: 6) {
                    SourceDot(source: dotSrc, size: 7)
                    Text(srcLabel)
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(.secondary)
                    Text(item.kind.label)
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(badgeTint)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(Capsule().fill(badgeTint.opacity(0.15)))
                    Text(newsDateText(item))
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                    Spacer(minLength: 0)
                }

                Text(item.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .multilineTextAlignment(.leading)
                    .lineLimit(3)

                if let cat = item.category {
                    Text(cat)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            if let imgStr = item.image, let url = URL(string: imgStr) {
                AsyncImage(url: url) { phase in
                    switch phase {
                    case .success(let image):
                        image
                            .resizable()
                            .aspectRatio(contentMode: .fill)
                    default:
                        Color.secondary.opacity(0.15)
                    }
                }
                .frame(width: 92, height: 68)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            }
        }
        .padding(14)
        .liquidGlassCard(cornerRadius: 20)
    }
}

// MARK: - 全国の地震・警報ビュー（Yahoo!災害リンク付き）

public struct DisasterSummaryCardView: View {
    let bundle: DisasterBundle
    let onOpenDisasterMap: (DisasterMapMode) -> Void

    public var body: some View {
        let severeCount = bundle.warnings.filter { $0.maxLevel >= 3 }.count
        let advisoryCount = bundle.warnings.filter { $0.maxLevel == 2 }.count
        let activeTsunami = bundle.tsunamis.first { $0.isActive }

        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("防災・地震サマリー", systemImage: "exclamationmark.shield.fill")
                    .font(.subheadline.weight(.bold))
                Spacer()
                Button {
                    onOpenDisasterMap(.quake)
                } label: {
                    HStack(spacing: 3) {
                        Text("防災マップ")
                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.bold))
                    }
                    .font(.caption.weight(.bold))
                }
            }

            if let ts = activeTsunami {
                Button {
                    onOpenDisasterMap(.quake)
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "water.waves")
                            .foregroundStyle(.white)
                        Text("\(ts.title) 発表中（\(ts.epicenter)）")
                            .font(.caption.weight(.heavy))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                        Spacer()
                    }
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Color.red))
                }
                .buttonStyle(.plain)
            }

            if let q = bundle.quakes.first {
                Button {
                    onOpenDisasterMap(.quake)
                } label: {
                    HStack(spacing: 10) {
                        QuakeIntensityPill(intensity: q.maxIntensity)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(q.epicenter)
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            HStack(spacing: 6) {
                                Text(q.timeText)
                                Text("M\(q.magnitude)").foregroundStyle(Color.accentColor).fontWeight(.bold)
                                if let d = q.depthKm {
                                    Text("深さ\(d)km")
                                }
                            }
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.secondary.opacity(0.10)))
                }
                .buttonStyle(.plain)
            }

            Button {
                onOpenDisasterMap(.warning)
            } label: {
                HStack(spacing: 8) {
                    if bundle.warnings.isEmpty {
                        Image(systemName: "checkmark.shield.fill")
                            .foregroundStyle(.green)
                        Text("現在、全国に発表中の警報・注意報はありません")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.primary)
                    } else {
                        if severeCount > 0 {
                            Text("警報 \(severeCount)")
                                .font(.caption2.weight(.heavy).monospacedDigit())
                                .foregroundStyle(.white)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(Capsule().fill(Color(hex: 0xEF4444)))
                        }
                        if advisoryCount > 0 {
                            Text("注意報 \(advisoryCount)")
                                .font(.caption2.weight(.heavy).monospacedDigit())
                                .foregroundStyle(.black)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(Capsule().fill(Color(hex: 0xF2E700)))
                        }
                        Text("全国 \(bundle.warnings.count)地域")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Text("詳細 〉")
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(Color.accentColor)
                }
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.secondary.opacity(0.10)))
            }
            .buttonStyle(.plain)
        }
        .padding(16)
        .liquidGlassCard(cornerRadius: 24)
    }
}

private struct DisasterFullSectionView: View {
    @Environment(\.openURL) private var openURL
    let bundle: DisasterBundle
    let onOpenDisasterMap: (DisasterMapMode) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text("最新の地震情報").font(.subheadline.weight(.bold))
                    Spacer()
                    Button("地図で見る") { onOpenDisasterMap(.quake) }
                        .font(.caption.weight(.semibold))
                    Button("Yahoo! ↗") {
                        if let u = URL(string: DisasterRepository.yahooQuakeURL) { openURL(u) }
                    }
                    .font(.caption.weight(.semibold))
                }
                if bundle.quakes.isEmpty {
                    Text("最近の地震情報はありません").font(.caption).foregroundStyle(.secondary)
                } else {
                    ForEach(bundle.quakes) { q in
                        Button {
                            onOpenDisasterMap(.quake)
                        } label: {
                            HStack(spacing: 10) {
                                QuakeIntensityPill(intensity: q.maxIntensity)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(q.epicenter).font(.subheadline.weight(.semibold)).foregroundStyle(.primary)
                                    Text("\(q.timeText) · マグニチュード \(q.magnitude)").font(.caption2).foregroundStyle(.secondary)
                                }
                                Spacer()
                            }
                            .padding(.vertical, 3)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(16)
            .liquidGlassCard(cornerRadius: 22)

            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text("各地の警報・注意報（\(bundle.warnings.count)地域）").font(.subheadline.weight(.bold))
                    Spacer()
                    Button("地図で見る") { onOpenDisasterMap(.warning) }
                        .font(.caption.weight(.semibold))
                    Button("Yahoo! ↗") {
                        if let u = URL(string: DisasterRepository.yahooWarnURL) { openURL(u) }
                    }
                    .font(.caption.weight(.semibold))
                }
                if bundle.warnings.isEmpty {
                    Text("現在、発表中の警報・注意報はありません").font(.caption).foregroundStyle(.secondary)
                } else {
                    ForEach(bundle.warnings.prefix(25)) { pref in
                        let col: Color = pref.maxLevel >= 5 ? .purple : (pref.maxLevel >= 3 ? .red : .orange)
                        Button {
                            onOpenDisasterMap(.warning)
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(pref.areaName).font(.caption.weight(.bold)).foregroundStyle(.primary)
                                Text(pref.alerts.map(\.name).joined(separator: "・"))
                                    .font(.caption2)
                                    .foregroundStyle(col)
                                    .multilineTextAlignment(.leading)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.vertical, 3)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(16)
            .liquidGlassCard(cornerRadius: 22)
        }
    }
}

private struct QuakeIntensityPill: View {
    let intensity: String

    private var bg: Color {
        if intensity.hasPrefix("6") || intensity.hasPrefix("7") { return Color(red: 0.72, green: 0.11, blue: 0.11) }
        if intensity.hasPrefix("5") { return Color(red: 0.85, green: 0.26, blue: 0.08) }
        if intensity.hasPrefix("4") { return .orange }
        if intensity.hasPrefix("3") { return Color(red: 0.85, green: 0.65, blue: 0.05) }
        return .blue
    }

    var body: some View {
        Text("震度\(intensity)")
            .font(.caption2.weight(.bold))
            .foregroundStyle(.white)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(bg))
    }
}
