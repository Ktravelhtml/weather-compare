import SwiftUI

public struct TodayView: View {
    @Environment(\.colorScheme) private var scheme
    @Bindable var vm: WeatherViewModel
    let onOpenCityPicker: () -> Void
    let onOpenRadar: () -> Void

    public var body: some View {
        ZStack {
            WeatherSkyBackground(weatherText: vm.primaryWeatherText)

            ScrollView {
                VStack(spacing: 14) {
                // ピン留め地点のクイック切替バー
                PinnedCityBarView(vm: vm, onOpenPicker: onOpenCityPicker)

                // 現在の天気ヒーローカード（3社信頼度バッジ付き）
                NowHeroCard(vm: vm)

                // 気象庁 警報・注意報（発令時のみ）
                if let ex = vm.extras.data, let alerts = ex.alerts, !alerts.isEmpty {
                    AlertStripView(alerts: alerts, area: ex.alertArea, class20: ex.alertCode)
                }

                // 今の天気のすぐ下に各社の比較カード（5分 / 1時間 / 今日明日 / 週間）
                ForecastComparisonCard(vm: vm, onOpenRadar: onOpenRadar)

                // 各社比較の下に傘判定・洗濯指数カード
                if let hourly = vm.hourly.data {
                    UmbrellaCard(results: hourly.results)
                    LaundryCard(
                        results: hourly.results,
                        city: vm.city,
                        obsHumidity: currentHumidity()
                    )
                }

                // 3社 気温推移インタラクティブグラフ (Swift Charts)
                if let hourly = vm.hourly.data {
                    HourlyComparisonChartCardView(bundle: hourly)
                }

                // 服装・体感温度・UV・熱中症 (WBGT)
                if let clothing = vm.clothingAdvice {
                    ComfortAndClothingCardView(advice: clothing, maxUV: vm.pressure.data?.maxUVToday)
                }

                // 気圧・偏頭痛予報グラフ（頭痛ーるキラー）
                if let press = vm.pressure.data {
                    PressureChartCardView(forecast: press)
                }

                // 詳細気象メトリクスグリッド（湿度・露点・風・気圧・UV・体感・日の出入）
                WeatherMetricsGridView(vm: vm)

                // 全国の地震・警報サマリー
                if let dis = vm.disaster.data {
                    DisasterSummaryCardView(bundle: dis) {
                        vm.selectTab(.news)
                    }
                }

                // 生活指数・日の出入り・天気概況
                if let ex = vm.extras.data {
                    LifeIndexRowView(items: ex.indexes, tenkiURL: vm.city.overviewURL(for: .tenki))
                    SunCardView(days: ex.sun)
                    if let text = ex.overviewText {
                        OverviewTextCardView(text: text, office: ex.overviewOffice)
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
            .simultaneousGesture(
                DragGesture(minimumDistance: 55)
                    .onEnded { val in
                        guard abs(val.translation.width) > abs(val.translation.height) * 1.6 else { return }
                        if val.translation.width < -55 {
                            withAnimation(.snappy(duration: 0.25)) { vm.switchCityByOffset(1) }
                        } else if val.translation.width > 55 {
                            withAnimation(.snappy(duration: 0.25)) { vm.switchCityByOffset(-1) }
                        }
                    }
            )
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                Button(action: onOpenCityPicker) {
                    HStack(spacing: 5) {
                        if vm.isHere {
                            Image(systemName: "location.fill")
                                .font(.caption)
                        }
                        Text(vm.city.name)
                            .font(.headline)
                        Image(systemName: "chevron.down")
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(.secondary)
                    }
                }
            }
            ToolbarItem(placement: .principal) {
                Text(vm.subtitleText)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            ToolbarItem(placement: .topBarTrailing) {
                ShareLink(item: vm.shareText()) {
                    Image(systemName: "square.and.arrow.up")
                }
            }
        }
    }

    private func currentHumidity() -> Double? {
        guard let ov = vm.overview.data else { return nil }
        return ov.results[.weathernews]?.value?.current?.humidity
            ?? ov.results[.tenki]?.value?.current?.humidity
    }
}

// MARK: - Current Weather Hero Card (Liquid Glass)

private struct NowHeroCard: View {
    @Environment(\.colorScheme) private var scheme
    let vm: WeatherViewModel

    var body: some View {
        let ov = vm.overview.data
        let cur = ov?.results[.tenki]?.value?.current?.temp != nil
            ? ov?.results[.tenki]?.value?.current
            : ov?.results[.weathernews]?.value?.current
        let weatherText = vm.primaryWeatherText
        let todays = WeatherSource.allCases.compactMap { ov?.results[$0]?.value?.days.first }
        let highs = todays.compactMap(\.high)
        let lows = todays.compactMap(\.low)

        VStack(spacing: 12) {
            HStack(alignment: .center, spacing: 14) {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(alignment: .firstTextBaseline, spacing: 4) {
                        Text(cur?.temp.map { "\(formatTemp1($0))°" } ?? "—°")
                            .font(.system(size: 54, weight: .light, design: .rounded).monospacedDigit())
                        if let diff = cur?.tempDiff {
                            Text("前日比 \(signedDouble(diff))°")
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.secondary)
                        }
                    }

                    Text(weatherText ?? (vm.overview.loading ? "読み込み中..." : "—"))
                        .font(.title3.weight(.semibold))

                    HStack(spacing: 12) {
                        Label("最高 \(tempRangeText(highs))", systemImage: "arrow.up")
                            .foregroundStyle(SoraColors.high(scheme: scheme))
                        Label("最低 \(tempRangeText(lows))", systemImage: "arrow.down")
                            .foregroundStyle(SoraColors.low(scheme: scheme))
                    }
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                }

                Spacer()

                WeatherGlyphView(text: weatherText, size: 58)
            }

            // 3社信頼度・予報ズレ診断バッジ
            if let report = vm.consensusReport {
                ConsensusBadgeView(report: report)
            }

            // 3サイトの今日の一覧ミニサマリー
            if !todays.isEmpty {
                Divider().opacity(0.35)
                HStack(spacing: 8) {
                    ForEach(WeatherSource.allCases) { s in
                        if let d = ov?.results[s]?.value?.days.first {
                            VStack(spacing: 3) {
                                HStack(spacing: 4) {
                                    SourceDot(source: s, size: 6)
                                    Text(s.shortLabel)
                                        .font(.caption2.weight(.bold))
                                        .foregroundStyle(.secondary)
                                }
                                WeatherGlyphView(text: d.weather, size: 20)
                                Text("\(d.high.map { "\($0)°" } ?? "—") / \(d.low.map { "\($0)°" } ?? "—")")
                                    .font(.caption2.weight(.semibold).monospacedDigit())
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }
                }
            }
        }
        .padding(18)
        .liquidGlassCard(cornerRadius: 28)
    }
}
