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
                    Text("3社の予報と気圧変化を分析しています...")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else if let err = vm.aiBriefingError {
                    Text("分析を取得できませんでした（\(err)）")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else {
                    Text("天気データの読み込み後に3社比較のAIアドバイスを生成します。")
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
                                    Text("\(vm.city.name)の3社予報・気圧・体感温度をもとに何でもお答えします。")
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
        var out: [SeriesPoint] = []
        for s in WeatherSource.allCases {
            guard let pts = bundle.results[s]?.value?.points else { continue }
            for p in pts.prefix(24) {
                guard let t = p.temp else { continue }
                let dt = p.time.toDate
                out.append(SeriesPoint(id: "\(s.rawValue)_\(p.time.date.day)_\(p.time.hour)", source: s, date: dt, temp: t, pop: p.pop))
            }
        }
        return out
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
                    Label("3社 気温推移グラフ", systemImage: "chart.xyaxis.line")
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
                    HStack(spacing: 12) {
                        ForEach(WeatherSource.allCases) { s in
                            if let t = nearestTemp(source: s, to: sel) {
                                HStack(spacing: 4) {
                                    SourceDot(source: s, size: 7)
                                    Text("\(s.shortLabel) \(formatTemp1(t))°")
                                        .font(.caption.weight(.semibold).monospacedDigit())
                                }
                            }
                        }
                    }
                }

                Chart {
                    ForEach(pts) { p in
                        LineMark(
                            x: .value("時刻", p.date),
                            y: .value("気温", p.temp),
                            series: .value("サイト", p.source.shortLabel)
                        )
                        .interpolationMethod(.catmullRom)
                        .lineStyle(StrokeStyle(lineWidth: 2.4))
                        .foregroundStyle(by: .value("サイト", p.source.shortLabel))
                    }
                    if let sel = selectedHour {
                        RuleMark(x: .value("選択", sel))
                            .foregroundStyle(.secondary.opacity(0.5))
                            .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                    }
                }
                .chartForegroundStyleScale([
                    WeatherSource.weathernews.shortLabel: Color(red: 0.16, green: 0.56, blue: 0.96),
                    WeatherSource.yahoo.shortLabel: Color(red: 0.95, green: 0.28, blue: 0.28),
                    WeatherSource.tenki.shortLabel: Color(red: 0.18, green: 0.72, blue: 0.42)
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
