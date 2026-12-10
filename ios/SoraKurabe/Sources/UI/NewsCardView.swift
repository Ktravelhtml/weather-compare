import SwiftUI

public struct NewsCardView: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.openURL) private var openURL
    @Bindable var vm: WeatherViewModel

    public init(vm: WeatherViewModel) {
        self.vm = vm
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline) {
                Label("気象ニュース", systemImage: "newspaper.fill")
                    .font(.headline)
                Spacer()
                if let fetchedAt = vm.news.data?.fetchedAt {
                    Text("\(SimpleDateTime(from: fetchedAt).hhmm) 更新")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }

            if vm.news.data == nil && vm.news.loading {
                ProgressView("ニュースを取得中...")
                    .frame(maxWidth: .infinity, minHeight: 80)
            } else if vm.news.data == nil, let err = vm.news.error {
                VStack(alignment: .leading, spacing: 8) {
                    Text("取得できませんでした（\(err)）")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Button("再試行") { vm.loadNews(force: true) }
                        .font(.caption.weight(.semibold))
                        .liquidGlassButton(prominent: false)
                }
            } else if let bundle = vm.news.data {
                ForEach(Array(bundle.sources.enumerated()), id: \.element.id) { idx, src in
                    if idx > 0 {
                        Divider().opacity(0.35)
                    }
                    sourceSection(src)
                }
            }
        }
        .padding(16)
        .liquidGlassCard(cornerRadius: 24)
    }

    @ViewBuilder
    private func sourceSection(_ src: NewsSourceGroup) -> some View {
        let dotSource: WeatherSource = src.key == "weathernews" ? .weathernews : .tenki
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                SourceDot(source: dotSource, size: 8)
                Text(src.label)
                    .font(.subheadline.weight(.bold))
            }

            if !src.ok {
                HStack(spacing: 8) {
                    Text("取得できませんでした（\(src.error ?? "不明なエラー")）")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Spacer()
                    Button("再試行") { vm.loadNews(force: true) }
                        .font(.caption.weight(.semibold))
                }
            } else {
                ForEach(Array(src.items.prefix(6).enumerated()), id: \.element.id) { idx, item in
                    if idx > 0 {
                        Divider().opacity(0.25)
                    }
                    Button {
                        if let u = URL(string: item.url) {
                            openURL(u)
                        }
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            HStack(spacing: 6) {
                                Text(item.kind.label)
                                    .font(.caption2.weight(.bold))
                                    .foregroundStyle(badgeColor(item.kind))
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 2)
                                    .background(Capsule().fill(badgeColor(item.kind).opacity(0.15)))

                                Text(newsDateText(item))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.secondary)

                                if let cat = item.category {
                                    Text(cat)
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer(minLength: 0)
                            }
                            Text(item.title)
                                .font(.subheadline)
                                .foregroundStyle(.primary)
                                .multilineTextAlignment(.leading)
                                .lineLimit(2)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.vertical, 2)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private func badgeColor(_ kind: NewsKind) -> Color {
        switch kind {
        case .news: return .accentColor
        case .forecaster: return .orange
        case .column: return .purple
        }
    }
}
