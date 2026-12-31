import SwiftUI

// MARK: - Umbrella Card (12-hour consensus)

public struct UmbrellaCard: View {
    @Environment(\.colorScheme) private var scheme
    let results: [WeatherSource: SourceResult<HourlyForecast>]

    public var body: some View {
        let verdicts = computeVerdicts()
        let consensus = UmbrellaLogic.consensus(Array(verdicts.values))

        if let consensus {
            let tint: Color? = switch consensus {
            case .need: SoraColors.rain(scheme: scheme)
            case .fold: Color.orange
            case .none: nil
            }

            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 10) {
                    Image(systemName: consensus == .none ? "umbrella" : "umbrella.fill")
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(tint ?? .secondary)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(consensus.label)
                            .font(.headline)
                        Text("これから12時間の\(verdicts.count)社判定")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                }

                Divider().opacity(0.4)

                VStack(spacing: 8) {
                    ForEach(WeatherSource.activeCases) { s in
                        if let v = verdicts[s] {
                            HStack(spacing: 8) {
                                SourceDot(source: s, size: 8)
                                Text(s.label)
                                    .font(.caption.weight(.semibold))
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.85)
                                    .frame(width: 98, alignment: .leading)
                                Text(v.level.label)
                                    .font(.subheadline.weight(.medium))
                                Spacer()
                                Text(detailText(v))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
            .padding(16)
            .liquidGlassCard(cornerRadius: 24, tint: tint)
        }
    }

    private func computeVerdicts() -> [WeatherSource: UmbrellaVerdict] {
        let now = JST.now()
        var verdicts: [WeatherSource: UmbrellaVerdict] = [:]
        for s in WeatherSource.activeCases {
            if let pts = results[s]?.value?.points,
               let v = UmbrellaLogic.judge(points: pts, now: now) {
                verdicts[s] = v
            }
        }
        return verdicts
    }

    private func detailText(_ v: UmbrellaVerdict) -> String {
        var parts: [String] = []
        if let from = v.from {
            parts.append("\(from.hour)時ごろ〜")
        }
        if let pop = v.maxPop, pop > 0 {
            parts.append("最大\(pop)%")
        }
        if let mm = v.maxMm, mm > 0 {
            parts.append(String(format: "%.1fmm", mm))
        }
        return parts.isEmpty ? "雨の予報なし" : parts.joined(separator: "・")
    }
}

// MARK: - Laundry Card (Official WN Wash API + VPD Model for Yahoo/tenki)

public struct LaundryCard: View {
    @Environment(\.colorScheme) private var scheme
    let results: [WeatherSource: SourceResult<HourlyForecast>]
    let city: City
    let obsHumidity: Double?

    @State private var kind: WashKind = .normal
    @State private var offsetHours: Int = 0
    @State private var wnPlan: WashPlan? = nil

    public var body: some View {
        let now = JST.now()
        let start = now.truncatedToHour().addingHours(offsetHours)
        let sunOf: (SimpleDate) -> SunTimes = { d in
            SunCalculator.times(date: d, lat: city.lat, lon: city.lon)
        }
        let limit = LaundryLogic.limitOf(start: start, sunOf: sunOf)
        let dryResults = computeResults(start: start, limit: limit, sunOf: sunOf)
        let headline = summarize(dryResults)

        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top) {
                Image(systemName: "tshirt.fill")
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(headline.isGood ? .teal : .orange)
                VStack(alignment: .leading, spacing: 2) {
                    Text(headline.title)
                        .font(.headline)
                    Text(headline.subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
            }

            // 薄手 / 普通 / 厚手 切替 + 干す時刻
            HStack(spacing: 8) {
                Picker("洗濯物", selection: $kind) {
                    ForEach(WashKind.allCases) { k in
                        Text(k.label).tag(k)
                    }
                }
                .pickerStyle(.segmented)

                HStack(spacing: 4) {
                    Button {
                        if offsetHours > 0 { offsetHours -= 1 }
                    } label: {
                        Image(systemName: "minus.circle.fill")
                    }
                    .disabled(offsetHours <= 0)

                    Text(offsetHours == 0 ? "今干す" : "\(start.hour)時")
                        .font(.caption.weight(.semibold))
                        .frame(minWidth: 42)

                    Button {
                        if offsetHours < 18 { offsetHours += 1 }
                    } label: {
                        Image(systemName: "plus.circle.fill")
                    }
                    .disabled(offsetHours >= 18)
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 5)
                .liquidGlassCapsule(interactive: true)
            }

            if !dryResults.isEmpty {
                Divider().opacity(0.4)
                VStack(spacing: 7) {
                    ForEach(WeatherSource.activeCases) { s in
                        if let res = dryResults[s] {
                            HStack(spacing: 8) {
                                SourceDot(source: s, size: 8)
                                Text(s.label)
                                    .font(.caption.weight(.semibold))
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.85)
                                    .frame(width: 98, alignment: .leading)
                                Text(resultText(res))
                                    .font(.subheadline)
                                Spacer()
                            }
                        }
                    }
                }
            }
        }
        .padding(16)
        .liquidGlassCard(cornerRadius: 24)
        .task(id: "\(city.id)_\(kind.rawValue)") {
            wnPlan = try? await WashRepository.shared.load(lat: city.lat, lon: city.lon, kind: kind)
        }
    }

    private func computeResults(
        start: SimpleDateTime,
        limit: SimpleDateTime,
        sunOf: (SimpleDate) -> SunTimes
    ) -> [WeatherSource: DryResult] {
        var out: [WeatherSource: DryResult] = [:]

        // 湿度補完マップ（WN公式 + tenki + Yahoo + ソラクラベAI）
        let fallbackHumidity: (SimpleDateTime) -> Int? = { t in
            if let h = wnPlan?.humidity[t] { return h }
            for s in [WeatherSource.tenki, .yahoo, .ai] {
                if let h = results[s]?.value?.points.first(where: { $0.time == t })?.humidity {
                    return h
                }
            }
            return obsHumidity.map { Int($0.rounded()) }
        }

        if let plan = wnPlan, let official = plan.resultAt(start: start, limit: limit) {
            out[.weathernews] = official
        } else if let pts = results[.weathernews]?.value?.points,
                  let sim = LaundryLogic.simulate(points: pts, start: start, sunOf: sunOf, kind: kind, humidityAt: fallbackHumidity) {
            out[.weathernews] = sim
        }

        for s in [WeatherSource.yahoo, .tenki, .ai] {
            if let pts = results[s]?.value?.points,
               let sim = LaundryLogic.simulate(points: pts, start: start, sunOf: sunOf, kind: kind, humidityAt: fallbackHumidity) {
                out[s] = sim
            }
        }
        return out
    }

    private func resultText(_ r: DryResult) -> String {
        switch r {
        case .dry(let at, let risk):
            return "\(at.hhmm)ごろ乾く" + (risk ? "（雨注意）" : "")
        case .rain(let at, let pct):
            return "\(at.hour)時ごろ雨（\(pct)%まで）"
        case .notDry(let pct, let until, let laterDry, _, let risk):
            let base = "\(until.hour)時までに\(pct)%"
            if let laterDry {
                return "\(base)（干したままなら\(laterDry.hhmm)）" + (risk ? "・雨注意" : "")
            }
            return base
        }
    }

    private func summarize(_ res: [WeatherSource: DryResult]) -> (title: String, subtitle: String, isGood: Bool) {
        if res.isEmpty {
            return ("洗濯物の乾き予想", "1時間ごとの予報を取得中...", true)
        }
        let dryCount = res.values.filter {
            if case .dry = $0 { return true }
            return false
        }.count
        let rainCount = res.values.filter {
            if case .rain = $0 { return true }
            return false
        }.count
        if rainCount >= 2 {
            return ("外干しは雨に注意", "乾く前に雨が降りそうです", false)
        }
        if dryCount == res.count {
            return ("よく乾きそうです", "\(res.count)社とも取り込みまでに乾く予想", true)
        }
        if dryCount > 0 {
            return ("乾き予想が分かれています", "サイトによって乾き具合が異なります", false)
        }
        return ("乾きにくそうです", "部屋干しや乾燥機の併用がおすすめ", false)
    }
}
