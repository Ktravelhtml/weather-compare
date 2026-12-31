import SwiftUI

// MARK: - 4-Segment Liquid Glass Switcher + Comparison Card

public struct ForecastComparisonCard: View {
    @Bindable var vm: WeatherViewModel
    let onOpenRadar: () -> Void
    let onOpenAiScoreboard: () -> Void
    @Namespace private var segNamespace

    public var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            // iOS 26 Liquid Glass モーフィング・セグメントコントロール
            LiquidGlassGroup(spacing: 6) {
                HStack(spacing: 4) {
                    ForEach(ForecastSeg.allCases) { seg in
                        let selected = vm.seg == seg
                        Button {
                            withAnimation(.spring(response: 0.35, dampingFraction: 0.82)) {
                                vm.selectSeg(seg)
                            }
                        } label: {
                            Text(seg.label)
                                .font(.caption.weight(selected ? .bold : .medium))
                                .foregroundStyle(selected ? .primary : .secondary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 8)
                                .background {
                                    if selected {
                                        Capsule()
                                            .fill(Color.primary.opacity(0.08))
                                            .liquidGlassCapsule(interactive: true)
                                            .matchedGeometryEffect(id: "activeSeg", in: segNamespace)
                                            .liquidGlassMorph(id: "activeSeg", in: segNamespace)
                                    }
                                }
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(4)
                .liquidGlassCapsule(interactive: true)
            }

            switch vm.seg {
            case .fiveMin:
                FiveMinSegmentView(state: vm.radar, onOpenRadar: onOpenRadar) {
                    Task { await vm.refresh() }
                }
            case .hourly:
                HourlySegmentView(state: vm.hourly) {
                    Task { await vm.refresh() }
                }
            case .days:
                DaysSegmentView(state: vm.overview, city: vm.city, aiMeta: vm.aiMeta, onOpenAiScoreboard: onOpenAiScoreboard) {
                    Task { await vm.refresh() }
                }
            case .week:
                WeeklySegmentView(state: vm.weekly) {
                    Task { await vm.refresh() }
                }
            }
        }
        .padding(16)
        .liquidGlassCard(cornerRadius: 26)
    }
}

// MARK: - 5分ごと (JMA Nowcast)

private struct FiveMinSegmentView: View {
    @Environment(\.colorScheme) private var scheme
    let state: FeedState<Nowcast>
    let onOpenRadar: () -> Void
    let onRetry: () -> Void

    var body: some View {
        if let n = state.data {
            let summary = NowcastSummaryLogic.headline(n)
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(summary.title)
                            .font(.subheadline.weight(.bold))
                        Text(summary.subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button("レーダーを見る", systemImage: "map.fill") {
                        onOpenRadar()
                    }
                    .font(.caption.weight(.semibold))
                    .liquidGlassButton(prominent: false)
                }

                NowcastMiniBarChart(points: n.points, nowIndex: n.nowIndex)
            }
        } else if state.loading {
            ProgressView("5分ごとの雨を取得中...")
                .frame(maxWidth: .infinity, minHeight: 120)
        } else {
            VStack(spacing: 8) {
                Text(state.error ?? "ナウキャストを取得できませんでした")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Button("再試行", action: onRetry)
                    .liquidGlassButton()
            }
            .frame(maxWidth: .infinity, minHeight: 100)
        }
    }
}

public struct NowcastMiniBarChart: View {
    @Environment(\.colorScheme) private var scheme
    let points: [RainPoint]
    let nowIndex: Int

    public var body: some View {
        let futureSlice = Array(points.dropFirst(max(0, nowIndex)))
        let maxVal = max(5.0, futureSlice.compactMap(\.mmh).max() ?? 0)

        VStack(spacing: 4) {
            HStack(alignment: .bottom, spacing: 4) {
                ForEach(Array(futureSlice.enumerated()), id: \.offset) { idx, pt in
                    let mmh = pt.mmh ?? 0
                    let ratio = min(1.0, mmh / maxVal)
                    let levelColor = RainLevel.of(mmh).map { SoraColors.rainLevel($0) } ?? Color.secondary.opacity(0.18)
                    RoundedRectangle(cornerRadius: 4, style: .continuous)
                        .fill(levelColor)
                        .frame(height: max(4, CGFloat(ratio) * 64))
                        .frame(maxWidth: .infinity)
                }
            }
            .frame(height: 66, alignment: .bottom)

            // 15分ごとの時刻ラベル（横幅に余裕を持って折り返し・切れを防止）
            HStack(spacing: 0) {
                ForEach(Array(futureSlice.enumerated()), id: \.offset) { idx, pt in
                    if idx % 3 == 0 {
                        let isLast = idx >= futureSlice.count - 2
                        Text(idx == 0 ? "今" : pt.time.hhmm)
                            .font(.system(size: 10).monospacedDigit())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                            .frame(maxWidth: .infinity, alignment: idx == 0 ? .leading : (isLast ? .trailing : .center))
                    }
                }
            }
        }
    }
}

// MARK: - 1時間ごと (3サイト横スクロール比較 + 気温グラフ)

private struct HourlySegmentView: View {
    @Environment(\.colorScheme) private var scheme
    let state: FeedState<WeatherBundle<HourlyForecast>>
    let onRetry: () -> Void

    private let colWidth: CGFloat = 48
    private let headWidth: CGFloat = 76
    private let srcHeaderH: CGFloat = 24
    private let iconRowH: CGFloat = 34
    private let valueRowH: CGFloat = 22
    private let chartH: CGFloat = 92
    @State private var scrollOffsetX: CGFloat = 0

    var body: some View {
        if let bundle = state.data {
            let nowFloor = JST.now().truncatedToHour()
            let bySource = buildLookup(bundle)
            let times = buildTimes(bySource: bySource, from: nowFloor)
            let allTemps = times.flatMap { t in
                WeatherSource.activeCases.compactMap { bySource[$0]?[t]?.temp }
            }
            let tMin = floor(allTemps.min() ?? 0) - 1
            let tMax = ceil(allTemps.max() ?? 30) + 1

            if times.isEmpty {
                VStack(spacing: 8) {
                    Text("1時間ごとの予報を取得できませんでした")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Button("再試行", action: onRetry).liquidGlassButton()
                }
                .frame(maxWidth: .infinity, minHeight: 100)
            } else {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .top, spacing: 0) {
                        // 左固定ラベル列（Android版と完全統一：サイトごとに 天気・降水・気温・(確率・湿度・)風）
                        VStack(alignment: .leading, spacing: 0) {
                            labelCell("日", height: 18)
                            labelCell("時", height: 24)

                            ForEach(WeatherSource.activeCases) { s in
                                HStack(spacing: 4) {
                                    SourceDot(source: s, size: 7)
                                    Text(s.shortLabel)
                                        .font(.system(size: 10, weight: .bold))
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.8)
                                }
                                .frame(width: headWidth, height: srcHeaderH, alignment: .leading)

                                labelCell("天気", height: iconRowH)
                                labelCell("降水", height: valueRowH)
                                labelCell("気温", height: valueRowH)
                                if s != .weathernews {
                                    labelCell("確率", height: valueRowH)
                                    labelCell("湿度", height: valueRowH)
                                }
                                labelCell("風", height: valueRowH)
                            }

                            VStack(alignment: .leading) {
                                Text("\(Int(tMax))°")
                                    .font(.system(size: 10).monospacedDigit())
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text("気温")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text("\(Int(tMin))°")
                                    .font(.system(size: 10).monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                            .frame(width: headWidth, height: chartH, alignment: .leading)
                            .padding(.top, 6)
                        }

                        // 横スクロールする時間軸（4社共通・スティッキー日付ヘッダ付き）
                        ScrollView(.horizontal, showsIndicators: false) {
                            let daySpans = buildDaySpans(times)
                            let totalW = colWidth * CGFloat(times.count)
                            VStack(alignment: .leading, spacing: 0) {
                                // スティッキー日付行（左端に追従し、次の日付が来たら押し出す）
                                ZStack(alignment: .leading) {
                                    Color.clear.frame(width: totalW, height: 18)
                                    ForEach(daySpans, id: \.startIdx) { span in
                                        let startX = CGFloat(span.startIdx) * colWidth
                                        let maxX = max(startX, CGFloat(span.endIdx) * colWidth - 50)
                                        let stickyX = min(max(scrollOffsetX, startX), maxX)
                                        Text("\(span.date.day)(\(span.date.dowKanji))")
                                            .font(.system(size: 10, weight: .bold))
                                            .lineLimit(1)
                                            .frame(width: 50, height: 18, alignment: .leading)
                                            .offset(x: stickyX)
                                    }
                                }
                                .frame(width: totalW, height: 18, alignment: .leading)

                                // 時行
                                HStack(spacing: 0) {
                                    ForEach(Array(times.enumerated()), id: \.element) { idx, t in
                                        Text("\(t.hour)")
                                            .font(.caption.weight(.bold).monospacedDigit())
                                            .foregroundStyle(idx == 0 ? Color.accentColor : .primary)
                                            .frame(width: colWidth, height: 24)
                                    }
                                }

                                // サイトごとのブロック（Android版と統一）
                                ForEach(WeatherSource.activeCases) { s in
                                    let srcPts = bySource[s] ?? [:]

                                    // サイト色の細線帯
                                    Rectangle()
                                        .fill(SoraColors.source(s, scheme: scheme).opacity(0.4))
                                        .frame(width: colWidth * CGFloat(times.count), height: 1)
                                        .frame(height: srcHeaderH, alignment: .center)

                                    // 天気アイコン行
                                    HStack(spacing: 0) {
                                        ForEach(times, id: \.self) { t in
                                            Group {
                                                if let pt = srcPts[t], !pt.weather.isEmpty {
                                                    WeatherGlyphView(text: pt.weather, size: 24)
                                                } else {
                                                    Text("—").font(.caption2).foregroundStyle(.tertiary)
                                                }
                                            }
                                            .frame(width: colWidth, height: iconRowH)
                                        }
                                    }

                                    // 降水行
                                    HStack(spacing: 0) {
                                        ForEach(times, id: \.self) { t in
                                            rainCell(srcPts[t])
                                                .frame(width: colWidth, height: valueRowH)
                                        }
                                    }

                                    // 気温行
                                    HStack(spacing: 0) {
                                        ForEach(times, id: \.self) { t in
                                            Group {
                                                if let temp = srcPts[t]?.temp {
                                                    Text("\(Int(temp.rounded()))°")
                                                        .font(.caption.weight(.semibold).monospacedDigit())
                                                } else {
                                                    Text("")
                                                }
                                            }
                                            .frame(width: colWidth, height: valueRowH)
                                        }
                                    }

                                    // 確率・湿度行（Yahoo / tenki.jp）
                                    if s != .weathernews {
                                        HStack(spacing: 0) {
                                            ForEach(times, id: \.self) { t in
                                                Group {
                                                    if let pt = srcPts[t] {
                                                        let p = pt.pop
                                                        Text(p.map { "\($0)%" } ?? "—")
                                                            .font(.caption2.monospacedDigit())
                                                            .foregroundStyle((p ?? 0) >= 50 ? SoraColors.rain(scheme: scheme) : .secondary)
                                                    } else {
                                                        Text("")
                                                    }
                                                }
                                                .frame(width: colWidth, height: valueRowH)
                                            }
                                        }
                                        HStack(spacing: 0) {
                                            ForEach(times, id: \.self) { t in
                                                Group {
                                                    if let h = srcPts[t]?.humidity {
                                                        Text("\(h)%")
                                                            .font(.caption2.monospacedDigit())
                                                            .foregroundStyle(.secondary)
                                                    } else {
                                                        Text("")
                                                    }
                                                }
                                                .frame(width: colWidth, height: valueRowH)
                                            }
                                        }
                                    }

                                    // 風行
                                    HStack(spacing: 0) {
                                        ForEach(times, id: \.self) { t in
                                            windCell(srcPts[t])
                                                .frame(width: colWidth, height: valueRowH)
                                        }
                                    }
                                }

                                // 3サイト気温折れ線グラフ (SwiftUI Canvas)
                                HourlyTempChartCanvas(
                                    times: times,
                                    bySource: bySource,
                                    tMin: tMin,
                                    tMax: tMax,
                                    colWidth: colWidth,
                                    scheme: scheme
                                )
                                .frame(width: colWidth * CGFloat(times.count), height: chartH)
                                .padding(.top, 6)
                            }
                        }
                        .onScrollGeometryChange(for: CGFloat.self) { geo in
                            max(0, geo.contentOffset.x)
                        } action: { _, newVal in
                            scrollOffsetX = newVal
                        }
                    }

                    // 取得失敗サイトがあれば通知
                    let failed = WeatherSource.activeCases.compactMap { s -> (WeatherSource, String)? in
                        if let e = bundle.results[s]?.errorMessage { return (s, e) }
                        return nil
                    }
                    if !failed.isEmpty {
                        ForEach(failed, id: \.0) { s, msg in
                            Text("\(s.label): \(msg)")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
        } else if state.loading {
            ProgressView("1時間ごとの予報を取得中...")
                .frame(maxWidth: .infinity, minHeight: 160)
        } else {
            Button("再試行", action: onRetry)
                .liquidGlassButton()
                .frame(maxWidth: .infinity, minHeight: 120)
        }
    }

    private func labelCell(_ text: String, height: CGFloat) -> some View {
        Text(text)
            .font(.caption2.weight(.medium))
            .foregroundStyle(.secondary)
            .frame(width: headWidth, height: height, alignment: .leading)
    }

    @ViewBuilder
    private func rainCell(_ pt: HourPoint?) -> some View {
        if let pt {
            if let mm = pt.rainMm, mm > 0 {
                Text(String(format: "%.1f", mm))
                    .font(.caption2.weight(.semibold).monospacedDigit())
                    .foregroundStyle(SoraColors.rain(scheme: scheme))
            } else if let pop = pt.pop {
                Text("\(pop)%")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(pop >= 50 ? SoraColors.rain(scheme: scheme) : .secondary)
            } else {
                Text("0")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.tertiary)
            }
        } else {
            Text("—").font(.caption2).foregroundStyle(.tertiary)
        }
    }

    @ViewBuilder
    private func windCell(_ pt: HourPoint?) -> some View {
        if let pt, let w = pt.wind {
            HStack(spacing: 2) {
                if let deg = dirDegrees(pt.windDir) {
                    WindArrowView(fromDegrees: deg, color: .secondary, size: 9)
                }
                Text("\(Int(w.rounded()))")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
        } else {
            Text("—").font(.caption2).foregroundStyle(.tertiary)
        }
    }

    private func buildLookup(_ bundle: WeatherBundle<HourlyForecast>) -> [WeatherSource: [SimpleDateTime: HourPoint]] {
        var out: [WeatherSource: [SimpleDateTime: HourPoint]] = [:]
        for s in WeatherSource.activeCases {
            if let pts = bundle.results[s]?.value?.points {
                out[s] = Dictionary(pts.map { ($0.time, $0) }, uniquingKeysWith: { a, _ in a })
            }
        }
        return out
    }

    private struct DaySpan {
        let date: SimpleDate
        let startIdx: Int
        let endIdx: Int
    }

    private func buildDaySpans(_ times: [SimpleDateTime]) -> [DaySpan] {
        var spans: [DaySpan] = []
        var i = 0
        while i < times.count {
            let d = times[i].date
            var j = i + 1
            while j < times.count && times[j].date == d { j += 1 }
            spans.append(DaySpan(date: d, startIdx: i, endIdx: j))
            i = j
        }
        return spans
    }

    private func buildTimes(bySource: [WeatherSource: [SimpleDateTime: HourPoint]], from: SimpleDateTime) -> [SimpleDateTime] {
        var set = Set<SimpleDateTime>()
        for dict in bySource.values {
            for t in dict.keys where t >= from {
                set.insert(t)
            }
        }
        return Array(set.sorted().prefix(48))
    }
}

private struct HourlyTempChartCanvas: View {
    let times: [SimpleDateTime]
    let bySource: [WeatherSource: [SimpleDateTime: HourPoint]]
    let tMin: Double
    let tMax: Double
    let colWidth: CGFloat
    let scheme: ColorScheme

    var body: some View {
        Canvas { ctx, size in
            let span = max(1.0, tMax - tMin)
            let topPad: CGFloat = 14
            let botPad: CGFloat = 14
            let plotH = size.height - topPad - botPad

            func yOf(_ temp: Double) -> CGFloat {
                let norm = (temp - tMin) / span
                return topPad + plotH * CGFloat(1.0 - norm)
            }

            for source in WeatherSource.activeCases {
                let color = SoraColors.source(source, scheme: scheme)
                var path = Path()
                var started = false
                for (i, t) in times.enumerated() {
                    guard let temp = bySource[source]?[t]?.temp else {
                        started = false
                        continue
                    }
                    let pt = CGPoint(x: (CGFloat(i) + 0.5) * colWidth, y: yOf(temp))
                    if !started {
                        path.move(to: pt)
                        started = true
                    } else {
                        path.addLine(to: pt)
                    }
                }
                ctx.stroke(path, with: .color(color), style: StrokeStyle(lineWidth: 2.2, lineCap: .round, lineJoin: .round))

                // 3時間おきに温度ラベル
                for (i, t) in times.enumerated() where i % 3 == 0 {
                    guard let temp = bySource[source]?[t]?.temp else { continue }
                    let pt = CGPoint(x: (CGFloat(i) + 0.5) * colWidth, y: yOf(temp))
                    ctx.fill(Path(ellipseIn: CGRect(x: pt.x - 2.5, y: pt.y - 2.5, width: 5, height: 5)), with: .color(color))
                    if source == .weathernews || (bySource[.weathernews]?[t]?.temp == nil && source == .tenki) {
                        let text = Text("\(Int(temp.rounded()))°")
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(.primary)
                        ctx.draw(text, at: CGPoint(x: pt.x, y: max(8, pt.y - 10)))
                    }
                }
            }
        }
    }
}

// MARK: - 今日・明日 (3サイト詳細比較 + 現在観測値)

private struct DaysSegmentView: View {
    @Environment(\.colorScheme) private var scheme
    let state: FeedState<WeatherBundle<Overview>>
    let city: City
    let aiMeta: AiFullPayload?
    let onOpenAiScoreboard: () -> Void
    let onRetry: () -> Void

    var body: some View {
        if let bundle = state.data {
            VStack(alignment: .leading, spacing: 14) {
                // 今日・明日セクション
                ForEach(0..<2, id: \.self) { dayIdx in
                    let dayLabel = dayIdx == 0 ? "今日" : "明日"
                    VStack(alignment: .leading, spacing: 8) {
                        Text(dayLabel)
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(.secondary)

                        ForEach(WeatherSource.activeCases) { s in
                            if let ov = bundle.results[s]?.value, dayIdx < ov.days.count {
                                dayRow(source: s, day: ov.days[dayIdx])
                            } else if let err = bundle.results[s]?.errorMessage {
                                HStack {
                                    SourcePill(source: s, compact: true)
                                    Text(err).font(.caption).foregroundStyle(.secondary)
                                    Spacer()
                                }
                            }
                        }
                    }
                    if dayIdx == 0 {
                        Divider().opacity(0.35)
                    }
                }

                Divider().opacity(0.35)

                // 現在の観測値比較
                VStack(alignment: .leading, spacing: 6) {
                    Text("現在の観測値")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.secondary)
                    ForEach(WeatherSource.activeCases) { s in
                        let cur = bundle.results[s]?.value?.current
                        HStack(spacing: 8) {
                            SourceDot(source: s, size: 7)
                            Text(s.shortLabel)
                                .font(.caption.weight(.semibold))
                                .lineLimit(1)
                                .frame(width: 46, alignment: .leading)
                            if let cur, cur.temp != nil || cur.humidity != nil {
                                Text(obsText(cur))
                                    .font(.caption.monospacedDigit())
                            } else {
                                Text("現在値なし")
                                    .font(.caption)
                                    .foregroundStyle(.tertiary)
                            }
                            Spacer()
                            if s == .ai && aiMeta != nil {
                                Button(action: onOpenAiScoreboard) {
                                    Text("成績表 〉")
                                        .font(.caption2.weight(.bold))
                                        .foregroundStyle(SoraColors.source(.ai, scheme: scheme))
                                }
                                .buttonStyle(.plain)
                            } else if let url = URL(string: city.overviewURL(for: s)) {
                                Link(destination: url) {
                                    Image(systemName: "arrow.up.right.square")
                                        .font(.caption)
                                }
                            }
                        }
                    }
                }
            }
        } else if state.loading {
            ProgressView("今日・明日の予報を取得中...")
                .frame(maxWidth: .infinity, minHeight: 160)
        } else {
            Button("再試行", action: onRetry).liquidGlassButton()
                .frame(maxWidth: .infinity, minHeight: 120)
        }
    }

    private func dayRow(source: WeatherSource, day: DayForecast) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                RoundedRectangle(cornerRadius: 2)
                    .fill(SoraColors.source(source, scheme: scheme))
                    .frame(width: 3.5, height: 34)

                WeatherGlyphView(text: day.weather, size: 26)
                    .frame(width: 44)

                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(source.label)
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(SoraColors.source(source, scheme: scheme))
                        if source == .ai, let meta = aiMeta {
                            Button(action: onOpenAiScoreboard) {
                                let errStr = meta.predTmaxErr.map { "±\(formatTemp1($0))° · " } ?? ""
                                Text("\(errStr)根拠 〉")
                                    .font(.system(size: 10, weight: .bold))
                                    .foregroundStyle(SoraColors.source(.ai, scheme: scheme))
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 1)
                                    .background(Capsule().fill(SoraColors.source(.ai, scheme: scheme).opacity(0.15)))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    Text(day.weather)
                        .font(.subheadline.weight(.medium))
                        .lineLimit(1)
                }

                Spacer()

                HStack(spacing: 8) {
                    VStack(alignment: .trailing, spacing: 0) {
                        Text(day.high.map { "\($0)°" } ?? "—")
                            .font(.subheadline.weight(.bold).monospacedDigit())
                            .foregroundStyle(SoraColors.high(scheme: scheme))
                        if let hd = day.highDiff {
                            Text(signedInt(hd))
                                .font(.system(size: 9).monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                    VStack(alignment: .trailing, spacing: 0) {
                        Text(day.low.map { "\($0)°" } ?? "—")
                            .font(.subheadline.weight(.bold).monospacedDigit())
                            .foregroundStyle(SoraColors.low(scheme: scheme))
                        if let ld = day.lowDiff {
                            Text(signedInt(ld))
                                .font(.system(size: 9).monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }

            if !day.precip.isEmpty {
                HStack(spacing: 6) {
                    ForEach(Array(day.precip.enumerated()), id: \.offset) { idx, pop in
                        let label = idx < day.precipLabels.count ? day.precipLabels[idx] : ""
                        VStack(spacing: 1) {
                            Text(label)
                                .font(.system(size: 9))
                                .foregroundStyle(.secondary)
                            Text(pop.map { "\($0)%" } ?? "---")
                                .font(.caption2.weight(.semibold).monospacedDigit())
                                .foregroundStyle((pop ?? 0) >= 50 ? SoraColors.rain(scheme: scheme) : .primary)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 4)
                        .background(
                            RoundedRectangle(cornerRadius: 8, style: .continuous)
                                .fill(Color.primary.opacity(0.05))
                        )
                    }
                }
                .padding(.leading, 12)
            }
        }
    }

    private func obsText(_ c: CurrentObservation) -> String {
        var parts: [String] = []
        if let t = c.temp { parts.append("\(formatTemp1(t))℃") }
        if let h = c.humidity { parts.append("湿度\(Int(h.rounded()))%") }
        if let w = c.wind { parts.append("風\(formatTemp1(w))m/s") }
        if let p = c.pressure { parts.append("\(Int(p.rounded()))hPa") }
        return parts.joined(separator: " / ")
    }
}

// MARK: - 週間 (Android版と完全統一：横スクロール4社比較表 + 最高/最低気温グラフ)

private struct WeeklySegmentView: View {
    @Environment(\.colorScheme) private var scheme
    let state: FeedState<WeatherBundle<[WeekDay]>>
    let onRetry: () -> Void

    private let colWidth: CGFloat = 54
    private let headWidth: CGFloat = 76
    private let srcHeaderH: CGFloat = 24
    private let iconRowH: CGFloat = 34
    private let valueRowH: CGFloat = 22
    private let chartH: CGFloat = 96

    var body: some View {
        if let bundle = state.data {
            let today = JST.today()
            let bySource = buildMap(bundle)
            let dates = Array(Set(bySource.values.flatMap(\.keys)).filter { $0 >= today }.sorted().prefix(14))
            let allTemps = dates.flatMap { d in
                WeatherSource.activeCases.flatMap { s -> [Double] in
                    guard let wd = bySource[s]?[d] else { return [] }
                    return [wd.high.map(Double.init), wd.low.map(Double.init)].compactMap { $0 }
                }
            }
            let tMin = floor(allTemps.min() ?? 0) - 1
            let tMax = ceil(allTemps.max() ?? 30) + 1

            if dates.isEmpty {
                Button("再試行", action: onRetry).liquidGlassButton()
                    .frame(maxWidth: .infinity, minHeight: 120)
            } else {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .top, spacing: 0) {
                        // 左固定ラベル列（Android版と統一）
                        VStack(alignment: .leading, spacing: 0) {
                            labelCell("日", height: 20)
                            labelCell("曜", height: 22)

                            ForEach(WeatherSource.activeCases) { s in
                                HStack(spacing: 4) {
                                    SourceDot(source: s, size: 7)
                                    Text(s.shortLabel)
                                        .font(.system(size: 10, weight: .bold))
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.8)
                                }
                                .frame(width: headWidth, height: srcHeaderH, alignment: .leading)

                                labelCell("天気", height: iconRowH)
                                labelCell("最高", height: valueRowH)
                                labelCell("最低", height: valueRowH)
                                labelCell("降水", height: valueRowH)
                            }

                            labelCell("差", height: valueRowH)

                            VStack(alignment: .leading) {
                                Text("\(Int(tMax))°")
                                    .font(.system(size: 10).monospacedDigit())
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text("気温")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text("\(Int(tMin))°")
                                    .font(.system(size: 10).monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                            .frame(width: headWidth, height: chartH, alignment: .leading)
                            .padding(.top, 6)
                        }

                        // 横スクロールする日付軸（4社共通）
                        ScrollView(.horizontal, showsIndicators: false) {
                            let totalW = colWidth * CGFloat(dates.count)
                            VStack(alignment: .leading, spacing: 0) {
                                // 日行
                                HStack(spacing: 0) {
                                    ForEach(Array(dates.enumerated()), id: \.element) { idx, d in
                                        let label: String = {
                                            if d == today { return "今日" }
                                            if d == today.addingDays(1) { return "明日" }
                                            if idx == 0 || d.day == 1 { return "\(d.month)/\(d.day)" }
                                            return "\(d.day)"
                                        }()
                                        Text(label)
                                            .font(.caption.weight(.bold).monospacedDigit())
                                            .foregroundStyle(d == today ? Color.accentColor : .primary)
                                            .lineLimit(1)
                                            .frame(width: colWidth, height: 20)
                                    }
                                }

                                // 曜行
                                HStack(spacing: 0) {
                                    ForEach(dates, id: \.self) { d in
                                        let dowText = (d == today || d == today.addingDays(1)) ? "\(d.day)(\(d.dowKanji))" : "(\(d.dowKanji))"
                                        Text(dowText)
                                            .font(.caption2.monospacedDigit())
                                            .foregroundStyle(dayColor(d))
                                            .frame(width: colWidth, height: 22)
                                    }
                                }

                                // 4ソースごとの横スクロールブロック
                                ForEach(WeatherSource.activeCases) { s in
                                    let srcMap = bySource[s] ?? [:]

                                    Rectangle()
                                        .fill(SoraColors.source(s, scheme: scheme).opacity(0.4))
                                        .frame(width: totalW, height: 1)
                                        .frame(height: srcHeaderH, alignment: .center)

                                    // 天気アイコン行
                                    HStack(spacing: 0) {
                                        ForEach(dates, id: \.self) { d in
                                            Group {
                                                if let wd = srcMap[d], !wd.weather.isEmpty {
                                                    WeatherGlyphView(text: wd.weather, size: 24)
                                                } else {
                                                    Text("—").font(.caption2).foregroundStyle(.tertiary)
                                                }
                                            }
                                            .frame(width: colWidth, height: iconRowH)
                                        }
                                    }

                                    // 最高気温行
                                    HStack(spacing: 0) {
                                        ForEach(dates, id: \.self) { d in
                                            Text(srcMap[d]?.high.map { "\($0)°" } ?? "—")
                                                .font(.caption.weight(.semibold).monospacedDigit())
                                                .foregroundStyle(srcMap[d]?.high != nil ? SoraColors.high(scheme: scheme) : .secondary)
                                                .frame(width: colWidth, height: valueRowH)
                                        }
                                    }

                                    // 最低気温行
                                    HStack(spacing: 0) {
                                        ForEach(dates, id: \.self) { d in
                                            Text(srcMap[d]?.low.map { "\($0)°" } ?? "—")
                                                .font(.caption.weight(.semibold).monospacedDigit())
                                                .foregroundStyle(srcMap[d]?.low != nil ? SoraColors.low(scheme: scheme) : .secondary)
                                                .frame(width: colWidth, height: valueRowH)
                                        }
                                    }

                                    // 降水確率行
                                    HStack(spacing: 0) {
                                        ForEach(dates, id: \.self) { d in
                                            let p = srcMap[d]?.pop
                                            Text(p.map { "\($0)%" } ?? "—")
                                                .font(.caption2.monospacedDigit())
                                                .foregroundStyle((p ?? 0) >= 50 ? SoraColors.rain(scheme: scheme) : .secondary)
                                                .frame(width: colWidth, height: valueRowH)
                                        }
                                    }
                                }

                                // 4社の最高気温の差（3°以上を強調）
                                HStack(spacing: 0) {
                                    ForEach(dates, id: \.self) { d in
                                        let highs = WeatherSource.activeCases.compactMap { bySource[$0]?[d]?.high }
                                        Group {
                                            if highs.count >= 2 {
                                                let spread = (highs.max() ?? 0) - (highs.min() ?? 0)
                                                if spread >= 3 {
                                                    Text("\(spread)°")
                                                        .font(.caption2.weight(.bold).monospacedDigit())
                                                        .foregroundStyle(.white)
                                                        .padding(.horizontal, 6)
                                                        .padding(.vertical, 1)
                                                        .background(Capsule().fill(Color.orange))
                                                } else {
                                                    Text("\(spread)°")
                                                        .font(.caption2.monospacedDigit())
                                                        .foregroundStyle(.secondary)
                                                }
                                            } else {
                                                Text("")
                                            }
                                        }
                                        .frame(width: colWidth, height: valueRowH)
                                    }
                                }

                                // 週間 最高(実線) / 最低(点線) 折れ線グラフ
                                WeeklyTempChartCanvas(
                                    dates: dates,
                                    bySource: bySource,
                                    tMin: tMin,
                                    tMax: tMax,
                                    colWidth: colWidth,
                                    scheme: scheme
                                )
                                .frame(width: totalW, height: chartH)
                                .padding(.top, 6)
                            }
                        }
                    }

                    Text("差＝4社の最高気温の差（3°以上を強調）。グラフは実線が最高、点線が最低。Yahoo!天気は8日分、ソラクラベAIは10日分です。")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }
        } else if state.loading {
            ProgressView("週間予報を取得中...")
                .frame(maxWidth: .infinity, minHeight: 160)
        } else {
            Button("再試行", action: onRetry).liquidGlassButton()
                .frame(maxWidth: .infinity, minHeight: 120)
        }
    }

    private func labelCell(_ text: String, height: CGFloat) -> some View {
        Text(text)
            .font(.caption2.weight(.medium))
            .foregroundStyle(.secondary)
            .frame(width: headWidth, height: height, alignment: .leading)
    }

    private func dayColor(_ date: SimpleDate) -> Color {
        if date.weekday == 1 { return SoraColors.sunday(scheme: scheme) }
        if date.weekday == 7 { return SoraColors.saturday(scheme: scheme) }
        return .primary
    }

    private func buildMap(_ bundle: WeatherBundle<[WeekDay]>) -> [WeatherSource: [SimpleDate: WeekDay]] {
        var out: [WeatherSource: [SimpleDate: WeekDay]] = [:]
        for s in WeatherSource.activeCases {
            if let list = bundle.results[s]?.value {
                out[s] = Dictionary(list.map { ($0.date, $0) }, uniquingKeysWith: { a, _ in a })
            }
        }
        return out
    }
}

private struct WeeklyTempChartCanvas: View {
    let dates: [SimpleDate]
    let bySource: [WeatherSource: [SimpleDate: WeekDay]]
    let tMin: Double
    let tMax: Double
    let colWidth: CGFloat
    let scheme: ColorScheme

    var body: some View {
        Canvas { ctx, size in
            let span = max(1.0, tMax - tMin)
            let topPad: CGFloat = 10
            let botPad: CGFloat = 10
            let plotH = size.height - topPad - botPad

            func yOf(_ temp: Double) -> CGFloat {
                let norm = (temp - tMin) / span
                return topPad + plotH * CGFloat(1.0 - norm)
            }

            // 横グリッド線
            for gy in [topPad, (topPad + size.height - botPad) / 2, size.height - botPad] {
                var gp = Path()
                gp.move(to: CGPoint(x: 0, y: gy))
                gp.addLine(to: CGPoint(x: size.width, y: gy))
                ctx.stroke(gp, with: .color(.secondary.opacity(0.22)), style: StrokeStyle(lineWidth: 0.8, dash: [4, 4]))
            }

            for source in WeatherSource.activeCases {
                let color = SoraColors.source(source, scheme: scheme)
                for isHigh in [true, false] {
                    var path = Path()
                    var started = false
                    for (i, d) in dates.enumerated() {
                        guard let val = (isHigh ? bySource[source]?[d]?.high : bySource[source]?[d]?.low) else {
                            started = false
                            continue
                        }
                        let pt = CGPoint(x: (CGFloat(i) + 0.5) * colWidth, y: yOf(Double(val)))
                        if !started {
                            path.move(to: pt)
                            started = true
                        } else {
                            path.addLine(to: pt)
                        }
                        let r: CGFloat = isHigh ? 2.5 : 2.0
                        ctx.fill(Path(ellipseIn: CGRect(x: pt.x - r, y: pt.y - r, width: r * 2, height: r * 2)), with: .color(color))
                    }
                    let style = isHigh
                        ? StrokeStyle(lineWidth: 2.2, lineCap: .round, lineJoin: .round)
                        : StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round, dash: [6, 5])
                    ctx.stroke(path, with: .color(color), style: style)
                }
            }
        }
    }
}
