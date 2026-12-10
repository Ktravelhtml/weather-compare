import SwiftUI

private enum NewsFilterOption: String, CaseIterable, Identifiable {
    case all
    case weathernews
    case tenki

    var id: String { rawValue }

    var label: String {
        switch self {
        case .all: return "すべて"
        case .weathernews: return "ウェザーニュース"
        case .tenki: return "tenki.jp"
        }
    }

    var sourceKey: String? {
        switch self {
        case .all: return nil
        case .weathernews: return "weathernews"
        case .tenki: return "tenki"
        }
    }
}

public struct NewsTabView: View {
    @Bindable var vm: WeatherViewModel
    @State private var filter: NewsFilterOption = .all
    @State private var selectedArticle: NewsItem? = nil

    public init(vm: WeatherViewModel) {
        self.vm = vm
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

                    if vm.news.data == nil && vm.news.loading {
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
