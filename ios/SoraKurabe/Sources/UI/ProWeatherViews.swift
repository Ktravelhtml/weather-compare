import SwiftUI
import Charts

// MARK: - 1. Multi-City Quick Switcher Pill Bar

public struct PinnedCityBarView: View {
    @Bindable var vm: WeatherViewModel
    let onOpenPicker: () -> Void

    public var body: some View {
        let cities = vm.quickSwitchCities
        if cities.count > 1 {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(cities) { c in
                        let selected = c.id == vm.city.id
                        Button {
                            withAnimation(.snappy(duration: 0.25)) {
                                vm.selectCity(c.id)
                            }
                        } label: {
                            HStack(spacing: 4) {
                                if c.id == HERE_ID {
                                    Image(systemName: "location.fill")
                                        .font(.caption2)
                                }
                                Text(c.name)
                                    .font(.caption.weight(selected ? .bold : .medium))
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .foregroundStyle(selected ? .primary : .secondary)
                            .background {
                                if selected {
                                    Capsule().fill(Color.accentColor.opacity(0.22))
                                        .overlay(Capsule().strokeBorder(Color.accentColor.opacity(0.45), lineWidth: 1))
                                } else {
                                    Capsule().fill(.ultraThinMaterial)
                                }
                            }
                        }
                        .buttonStyle(.plain)
                    }

                    Button(action: onOpenPicker) {
                        Image(systemName: "plus")
                            .font(.caption.weight(.bold))
                            .padding(8)
                            .background(Circle().fill(.ultraThinMaterial))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("地点を追加")
                }
                .padding(.horizontal, 2)
            }
        }
    }
}

// MARK: - 2. 3社信頼度バッジ

public struct ConsensusBadgeView: View {
    let report: ConsensusReport

    private var tint: Color {
        if report.score >= 88 { return .green }
        if report.score >= 75 { return .blue }
        if report.score >= 55 { return .orange }
        return .red
    }

    public var body: some View {
        HStack(spacing: 8) {
            HStack(spacing: 4) {
                Image(systemName: report.isDivergent ? "exclamationmark.triangle.fill" : "checkmark.seal.fill")
                    .font(.caption2.weight(.bold))
                Text("信頼度 \(report.score)%")
                    .font(.caption.weight(.bold).monospacedDigit())
            }
            .foregroundStyle(tint)
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .background(Capsule().fill(tint.opacity(0.15)))

            Text(report.detail)
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(2)

            Spacer(minLength: 0)
        }
    }
}

// MARK: - 3. ソラAI コンシェルジュカード & チャットシート

public struct SoraAICardView: View {
    @Bindable var vm: WeatherViewModel
    @State private var showChat = false

    public var body: some View {
        if SoraAIService.isConfigured {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 8) {
                    Image(systemName: "sparkles")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.purple)
                    Text("ソラAI 今日のひとこと")
                        .font(.subheadline.weight(.bold))
                    Spacer()
                    if vm.aiBriefingLoading {
                        ProgressView()
                            .controlSize(.small)
                    } else {
                        Button {
                            vm.loadAIBriefing(force: true)
                        } label: {
                            Image(systemName: "arrow.clockwise")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }

                if let text = vm.aiBriefing {
                    Text(text)
                        .font(.subheadline)
                        .lineSpacing(3)
                        .foregroundStyle(.primary)
                } else if vm.aiBriefingLoading {
                    Text("4社の予報と気圧変化を分析しています...")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else if let err = vm.aiBriefingError {
                    Text("分析を取得できませんでした（\(err)）")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else {
                    Text("天気データの読み込み後に4社比較のAIアドバイスを生成します。")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                HStack {
                    Spacer()
                    Button {
                        showChat = true
                    } label: {
                        Label("ソラAIに質問する", systemImage: "bubble.left.and.sparkles.fill")
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(Capsule().fill(Color.purple.opacity(0.16)))
                            .foregroundStyle(.purple)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(16)
            .liquidGlassCard(cornerRadius: 24)
            .sheet(isPresented: $showChat) {
                SoraAIChatSheet(vm: vm)
            }
        }
    }
}

private struct SoraAIChatSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Bindable var vm: WeatherViewModel
    @State private var inputText = ""

    private let quickPrompts = [
        "今日傘いる？",
        "おすすめの服装は？",
        "洗濯いつ取り込むべき？",
        "気圧で頭痛になりそう？",
        "ランニングに良い時間帯は？"
    ]

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                ScrollViewReader { proxy in
                    ScrollView {
                        VStack(alignment: .leading, spacing: 12) {
                            if vm.aiChatMessages.isEmpty {
                                VStack(alignment: .leading, spacing: 10) {
                                    Text("\(vm.city.name)の4社予報・気圧・体感温度をもとに何でもお答えします。")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                    FlowChipsView(items: quickPrompts) { prompt in
                                        vm.askSoraAI(prompt)
                                    }
                                }
                                .padding(.top, 8)
                            }

                            ForEach(vm.aiChatMessages) { msg in
                                HStack {
                                    if msg.role == .user { Spacer(minLength: 36) }
                                    Text(msg.text)
                                        .font(.subheadline)
                                        .lineSpacing(3)
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 10)
                                        .background(
                                            RoundedRectangle(cornerRadius: 18, style: .continuous)
                                                .fill(msg.role == .user ? Color.accentColor : Color.secondary.opacity(0.14))
                                        )
                                        .foregroundStyle(msg.role == .user ? .white : .primary)
                                    if msg.role == .assistant { Spacer(minLength: 36) }
                                }
                                .id(msg.id)
                            }

                            if vm.aiChatLoading {
                                HStack(spacing: 8) {
                                    ProgressView().controlSize(.small)
                                    Text("ソラAIが考えています...")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                .id("loading")
                            }
                        }
                        .padding(16)
                    }
                    .onChange(of: vm.aiChatMessages.count) { _, _ in
                        if let last = vm.aiChatMessages.last {
                            withAnimation { proxy.scrollTo(last.id, anchor: .bottom) }
                        }
                    }
                }

                Divider()
                HStack(spacing: 8) {
                    TextField("天気や予定について質問...", text: $inputText)
                        .textFieldStyle(.roundedBorder)
                        .submitLabel(.send)
                        .onSubmit { send() }
                    Button(action: send) {
                        Image(systemName: "arrow.up.circle.fill")
                            .font(.title2)
                    }
                    .disabled(inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || vm.aiChatLoading)
                }
                .padding(12)
            }
            .navigationTitle("ソラAI（\(vm.city.name)）")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("閉じる") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func send() {
        let q = inputText
        inputText = ""
        vm.askSoraAI(q)
    }
}

private struct FlowChipsView: View {
    let items: [String]
    let onTap: (String) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(items, id: \.self) { item in
                Button {
                    onTap(item)
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "sparkles")
                            .font(.caption2)
                        Text(item)
                            .font(.caption.weight(.medium))
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(Capsule().fill(Color.purple.opacity(0.12)))
                    .foregroundStyle(.purple)
                }
                .buttonStyle(.plain)
            }
        }
    }
}

// MARK: - 4. 体感温度・服装・UV・熱中症 (WBGT) カード

public struct ComfortAndClothingCardView: View {
    let advice: ClothingAdvice
    let maxUV: Double?

    public var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: advice.sfSymbol)
                    .font(.headline)
                    .foregroundStyle(.teal)
                    .frame(width: 28, height: 28)
                    .background(Circle().fill(Color.teal.opacity(0.15)))
                VStack(alignment: .leading, spacing: 2) {
                    Text("服装・体感")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.secondary)
                    Text(advice.title)
                        .font(.subheadline.weight(.bold))
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 2) {
                    Text("体感 \(formatTemp1(advice.feelsLike))°")
                        .font(.subheadline.weight(.bold).monospacedDigit())
                    if let uv = maxUV {
                        Text("最大UV \(String(format: "%.1f", uv))")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(uv >= 6 ? .orange : .secondary)
                    }
                }
            }

            Text(advice.detail)
                .font(.caption)
                .foregroundStyle(.secondary)

            if let heat = advice.heatstroke {
                let tint: Color = (heat == .danger || heat == .severe) ? .red : (heat == .warning ? .orange : .green)
                HStack(spacing: 6) {
                    Image(systemName: "thermometer.sun.fill")
                        .font(.caption)
                    Text("熱中症警戒（WBGT推定）: \(heat.rawValue)")
                        .font(.caption.weight(.semibold))
                }
                .foregroundStyle(tint)
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(Capsule().fill(tint.opacity(0.14)))
            }
        }
        .padding(16)
        .liquidGlassCard(cornerRadius: 24)
    }
}

// MARK: - 5. 3社 気温・降水インタラクティブ比較グラフ (Swift Charts)

public struct HourlyComparisonChartCardView: View {
    let bundle: WeatherBundle<HourlyForecast>
    @State private var selectedHour: Date? = nil

    private struct SeriesPoint: Identifiable {
        let id: String
        let source: WeatherSource
        let date: Date
        let temp: Double
        let pop: Int?
    }

    private var allPoints: [SeriesPoint] {
        let now = Date()
        let startCutoff = now.addingTimeInterval(-3600)
        let endCutoff = now.addingTimeInterval(24 * 3600)
        var out: [SeriesPoint] = []
        for s in WeatherSource.activeCases {
            guard let pts = bundle.results[s]?.value?.points else { continue }
            for p in pts {
                guard let t = p.temp else { continue }
                let dt = p.time.toDate
                guard dt >= startCutoff && dt <= endCutoff else { continue }
                out.append(SeriesPoint(id: "\(s.rawValue)_\(p.time.date.day)_\(p.time.hour)", source: s, date: dt, temp: t, pop: p.pop))
            }
        }
        return out.sorted { $0.date < $1.date }
    }

    private func nearestTemp(source: WeatherSource, to target: Date) -> Double? {
        allPoints
            .filter { $0.source == source }
            .min(by: { abs($0.date.timeIntervalSince(target)) < abs($1.date.timeIntervalSince(target)) })?
            .temp
    }

    public var body: some View {
        let pts = allPoints
        if !pts.isEmpty {
            let minT = (pts.map(\.temp).min() ?? 0) - 2
            let maxT = (pts.map(\.temp).max() ?? 30) + 2

            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Label("4社 気温推移グラフ", systemImage: "chart.xyaxis.line")
                        .font(.subheadline.weight(.bold))
                    Spacer()
                    if let sel = selectedHour {
                        Text(SimpleDateTime(from: sel).hhmm)
                            .font(.caption.weight(.bold).monospacedDigit())
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(Capsule().fill(Color.accentColor.opacity(0.18)))
                    } else {
                        Text("指でなぞって比較")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }

                if let sel = selectedHour {
                    HStack(spacing: 8) {
                        ForEach(WeatherSource.activeCases) { s in
                            if let t = nearestTemp(source: s, to: sel) {
                                HStack(spacing: 3) {
                                    SourceDot(source: s, size: 7)
                                    Text("\(s.shortLabel) \(formatTemp1(t))°")
                                        .font(.caption2.weight(.semibold).monospacedDigit())
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.75)
                                }
                            }
                        }
                    }
                }

                Chart {
                    ForEach(pts) { p in
                        LineMark(
                            x: .value("時刻", p.date),
                            y: .value("気温", p.temp)
                        )
                        .interpolationMethod(.catmullRom)
                        .lineStyle(StrokeStyle(lineWidth: 2.4))
                        .foregroundStyle(by: .value("サイト", p.source.label))
                    }
                    if let sel = selectedHour {
                        RuleMark(x: .value("選択", sel))
                            .foregroundStyle(.secondary.opacity(0.5))
                            .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                    }
                }
                .chartForegroundStyleScale([
                    WeatherSource.weathernews.label: Color(red: 0.16, green: 0.56, blue: 0.96),
                    WeatherSource.yahoo.label: Color(red: 0.95, green: 0.28, blue: 0.28),
                    WeatherSource.tenki.label: Color(red: 0.95, green: 0.60, blue: 0.05),
                    WeatherSource.ai.label: Color(red: 0.55, green: 0.36, blue: 0.96)
                ])
                .chartYScale(domain: minT...maxT)
                .chartXAxis {
                    AxisMarks(values: .stride(by: .hour, count: 6)) { _ in
                        AxisGridLine()
                        AxisValueLabel(format: .dateTime.hour())
                    }
                }
                .chartXSelection(value: $selectedHour)
                .frame(height: 170)
            }
            .padding(16)
            .liquidGlassCard(cornerRadius: 24)
        }
    }
}

// MARK: - 6. 気圧・偏頭痛予報カード (頭痛ーるキラー / Swift Charts)

public struct PressureChartCardView: View {
    let forecast: PressureForecast
    @State private var selectedDate: Date? = nil

    private var riskColor: Color {
        switch forecast.risk {
        case .normal: return .green
        case .caution: return .yellow
        case .warning: return .orange
        case .severe: return .red
        }
    }

    private var selectedPoint: PressurePoint? {
        guard let d = selectedDate else { return nil }
        return forecast.points.min(by: { abs($0.date.timeIntervalSince(d)) < abs($1.date.timeIntervalSince(d)) })
    }

    public var body: some View {
        let pts = forecast.points
        if !pts.isEmpty {
            let minP = (pts.map(\.hpa).min() ?? 1000) - 2
            let maxP = (pts.map(\.hpa).max() ?? 1020) + 2

            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 8) {
                    Image(systemName: "barometer")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(riskColor)
                    Text("気圧・頭痛予報")
                        .font(.subheadline.weight(.bold))
                    Text(forecast.risk.rawValue)
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(riskColor)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Capsule().fill(riskColor.opacity(0.16)))
                    Spacer()
                    if let sp = selectedPoint {
                        Text("\(sp.hourLabel) \(String(format: "%.1f", sp.hpa)) hPa")
                            .font(.caption.weight(.bold).monospacedDigit())
                    } else if let cur = forecast.currentHpa {
                        Text("\(String(format: "%.1f", cur)) hPa")
                            .font(.caption.weight(.bold).monospacedDigit())
                    }
                }

                Text(forecast.risk.advice)
                    .font(.caption)
                    .foregroundStyle(.secondary)

                if forecast.maxDrop6h <= -2.0, let range = forecast.maxDropAtLabel {
                    Text("最大低下: \(String(format: "%.1f", forecast.maxDrop6h)) hPa（\(range)）")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(riskColor)
                }

                Chart {
                    ForEach(pts) { p in
                        AreaMark(
                            x: .value("時刻", p.date),
                            yStart: .value("基準", minP),
                            yEnd: .value("気圧", p.hpa)
                        )
                        .interpolationMethod(.catmullRom)
                        .foregroundStyle(
                            LinearGradient(
                                colors: [riskColor.opacity(0.28), riskColor.opacity(0.02)],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )

                        LineMark(
                            x: .value("時刻", p.date),
                            y: .value("気圧", p.hpa)
                        )
                        .interpolationMethod(.catmullRom)
                        .lineStyle(StrokeStyle(lineWidth: 2.4))
                        .foregroundStyle(riskColor)
                    }
                    if let sp = selectedPoint {
                        RuleMark(x: .value("選択", sp.date))
                            .foregroundStyle(.secondary.opacity(0.5))
                        PointMark(x: .value("選択", sp.date), y: .value("気圧", sp.hpa))
                            .foregroundStyle(riskColor)
                    }
                }
                .chartYScale(domain: minP...maxP)
                .chartXAxis {
                    AxisMarks(values: .stride(by: .hour, count: 6)) { _ in
                        AxisGridLine()
                        AxisValueLabel(format: .dateTime.hour())
                    }
                }
                .chartXSelection(value: $selectedDate)
                .frame(height: 140)
            }
            .padding(16)
            .liquidGlassCard(cornerRadius: 24)
        }
    }
}

// MARK: - 7. 詳細気象メトリクスグリッド（Apple天気風 2×3 タイル）

public struct WeatherMetricsGridView: View {
    let vm: WeatherViewModel

    private struct MetricTile: Identifiable {
        let id: String
        let icon: String
        let title: String
        let value: String
        let sub: String
        let tint: Color
    }

    private func buildTiles() -> [MetricTile] {
        let ov = vm.overview.data
        let cur = ov?.results[.tenki]?.value?.current?.temp != nil
            ? ov?.results[.tenki]?.value?.current
            : ov?.results[.weathernews]?.value?.current
        let temp = cur?.temp
        let humidity = cur?.humidity ?? ov?.results[.weathernews]?.value?.current?.humidity
        let wind = cur?.wind ?? vm.hourly.data?.results[.weathernews]?.value?.points.first?.wind
        let windDir = vm.hourly.data?.results[.weathernews]?.value?.points.first?.windDir
            ?? vm.hourly.data?.results[.tenki]?.value?.points.first?.windDir
        let hpa = vm.pressure.data?.currentHpa ?? cur?.pressure
        let uv = vm.pressure.data?.maxUVToday
        let sun = vm.extras.data?.sun.first

        // Magnus 露点温度
        let dewPoint: Double? = {
            guard let t = temp, let rh = humidity, rh > 0 else { return nil }
            let a = 17.27, b = 237.7
            let gamma = (a * t) / (b + t) + log(rh / 100.0)
            return (b * gamma) / (a - gamma)
        }()

        let uvDesc: String = {
            guard let u = uv else { return "—" }
            if u >= 8 { return "非常に強い・日焼け対策必須" }
            if u >= 6 { return "強い・日焼け止め推奨" }
            if u >= 3 { return "中程度・帽子あると安心" }
            return "弱い"
        }()

        let sunValue: String = {
            if let r = sun?.rise, let s = sun?.set {
                return String(format: "%d:%02d / %d:%02d", r.hour, r.minute, s.hour, s.minute)
            }
            return "—"
        }()

        let sunSub: String = {
            if let mins = sun?.daylightMinutes {
                return "日照 \(mins / 60)時間\(mins % 60)分"
            }
            return "日の出 / 日の入り"
        }()

        return [
            MetricTile(
                id: "hum",
                icon: "humidity.fill",
                title: "湿度",
                value: humidity.map { "\(Int($0.rounded()))%" } ?? "—",
                sub: dewPoint.map { "露点 \(formatTemp1($0))°" } ?? "—",
                tint: .cyan
            ),
            MetricTile(
                id: "wind",
                icon: "wind",
                title: "風速",
                value: wind.map { "\(formatTemp1($0)) m/s" } ?? "—",
                sub: windDir.map { "\($0)の風" } ?? "穏やか",
                tint: .teal
            ),
            MetricTile(
                id: "press",
                icon: "barometer",
                title: "気圧",
                value: hpa.map { "\(Int($0.rounded())) hPa" } ?? "—",
                sub: vm.pressure.data?.risk.rawValue ?? "—",
                tint: .indigo
            ),
            MetricTile(
                id: "uv",
                icon: "sun.max.fill",
                title: "最大UV",
                value: uv.map { String(format: "%.1f", $0) } ?? "—",
                sub: uvDesc,
                tint: .orange
            ),
            MetricTile(
                id: "feels",
                icon: "thermometer.medium",
                title: "体感温度",
                value: vm.clothingAdvice.map { "\(formatTemp1($0.feelsLike))°" } ?? "—",
                sub: vm.clothingAdvice?.title ?? "—",
                tint: .pink
            ),
            MetricTile(
                id: "sun",
                icon: "sunrise.fill",
                title: "日の出・入",
                value: sunValue,
                sub: sunSub,
                tint: .yellow
            ),
        ]
    }

    public var body: some View {
        let tiles = buildTiles()
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
            ForEach(tiles) { tile in
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 5) {
                        Image(systemName: tile.icon)
                            .font(.caption.weight(.bold))
                            .foregroundStyle(tile.tint)
                        Text(tile.title)
                            .font(.caption.weight(.bold))
                            .foregroundStyle(.secondary)
                    }
                    Text(tile.value)
                        .font(.title3.weight(.bold).monospacedDigit())
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                    Text(tile.sub)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(14)
                .liquidGlassCard(cornerRadius: 20)
            }
        }
    }
}
