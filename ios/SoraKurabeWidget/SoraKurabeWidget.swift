import WidgetKit
import SwiftUI

struct WeatherWidgetEntry: TimelineEntry {
    let date: Date
    let cityName: String
    let isHere: Bool
    let currentTemp: Double?
    let weatherText: String?
    let highRange: String
    let lowRange: String
    let sourceSummaries: [(WeatherSource, String, String)]
}

private struct TimelineCompletionBox: @unchecked Sendable {
    let complete: (Timeline<WeatherWidgetEntry>) -> Void
}

struct WeatherWidgetProvider: TimelineProvider {
    func placeholder(in context: Context) -> WeatherWidgetEntry {
        WeatherWidgetEntry(
            date: Date(),
            cityName: "東京",
            isHere: false,
            currentTemp: 18.5,
            weatherText: "晴れ",
            highRange: "20–21°",
            lowRange: "11–12°",
            sourceSummaries: [
                (.weathernews, "晴れ", "21°/12°"),
                (.yahoo, "晴時々曇", "20°/11°"),
                (.tenki, "晴れ", "21°/11°"),
                (.ai, "晴れ", "21°/12°"),
            ]
        )
    }

    func getSnapshot(in context: Context, completion: @escaping (WeatherWidgetEntry) -> Void) {
        completion(placeholder(in: context))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<WeatherWidgetEntry>) -> Void) {
        let box = TimelineCompletionBox(complete: completion)
        Task {
            let city = CityPrefs.currentCity()
            let bundle = await WeatherRepository.overview(city: city)
            let ok = Dictionary(uniqueKeysWithValues: WeatherSource.allCases.compactMap { s -> (WeatherSource, Overview)? in
                guard let v = bundle.results[s]?.value else { return nil }
                return (s, v)
            })
            let cur = ok[.tenki]?.current?.temp != nil ? ok[.tenki]?.current : ok[.weathernews]?.current
            let weather = ok[.weathernews]?.current?.weather
                ?? ok[.tenki]?.current?.weather
                ?? WeatherSource.allCases.compactMap { ok[$0]?.days.first?.weather }.first
            let todays = WeatherSource.allCases.compactMap { ok[$0]?.days.first }
            let highs = todays.compactMap(\.high)
            let lows = todays.compactMap(\.low)
            let summaries: [(WeatherSource, String, String)] = WeatherSource.allCases.compactMap { s in
                guard let d = ok[s]?.days.first else { return nil }
                let hi = d.high.map { "\($0)°" } ?? "—"
                let lo = d.low.map { "\($0)°" } ?? "—"
                return (s, d.weather, "\(hi)/\(lo)")
            }

            let entry = WeatherWidgetEntry(
                date: Date(),
                cityName: city.name,
                isHere: city.id == HERE_ID,
                currentTemp: cur?.temp,
                weatherText: weather,
                highRange: tempRangeText(highs),
                lowRange: tempRangeText(lows),
                sourceSummaries: summaries
            )
            let nextRefresh = Date(timeIntervalSinceNow: 30 * 60)
            box.complete(Timeline(entries: [entry], policy: .after(nextRefresh)))
        }
    }
}

struct SoraKurabeWidgetEntryView: View {
    @Environment(\.widgetFamily) private var family
    var entry: WeatherWidgetEntry

    var body: some View {
        switch family {
        case .systemMedium:
            mediumBody
        default:
            smallBody
        }
    }

    private var smallBody: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 4) {
                if entry.isHere {
                    Image(systemName: "location.fill")
                        .font(.caption2)
                }
                Text(entry.cityName)
                    .font(.caption.weight(.bold))
                    .lineLimit(1)
                Spacer()
                Text(SimpleDateTime(from: entry.date).hhmm)
                    .font(.system(size: 10).monospacedDigit())
                    .foregroundStyle(.secondary)
            }

            HStack(alignment: .center) {
                Text(entry.currentTemp.map { "\(formatTemp1($0))°" } ?? "—°")
                    .font(.system(size: 32, weight: .light, design: .rounded).monospacedDigit())
                Spacer()
                WeatherGlyphView(text: entry.weatherText, size: 30)
            }

            Spacer(minLength: 0)

            HStack(spacing: 8) {
                Text("高 \(entry.highRange)")
                    .foregroundStyle(.red)
                Text("低 \(entry.lowRange)")
                    .foregroundStyle(.blue)
            }
            .font(.caption2.weight(.semibold).monospacedDigit())
        }
        .containerBackground(for: .widget) {
            LinearGradient(
                colors: [Color.blue.opacity(0.20), Color.cyan.opacity(0.08)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        }
    }

    private var mediumBody: some View {
        HStack(spacing: 14) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 4) {
                    if entry.isHere {
                        Image(systemName: "location.fill").font(.caption2)
                    }
                    Text(entry.cityName)
                        .font(.subheadline.weight(.bold))
                }
                HStack(spacing: 8) {
                    Text(entry.currentTemp.map { "\(formatTemp1($0))°" } ?? "—°")
                        .font(.system(size: 34, weight: .light, design: .rounded).monospacedDigit())
                    WeatherGlyphView(text: entry.weatherText, size: 30)
                }
                HStack(spacing: 8) {
                    Text("高 \(entry.highRange)").foregroundStyle(.red)
                    Text("低 \(entry.lowRange)").foregroundStyle(.blue)
                }
                .font(.caption2.weight(.semibold).monospacedDigit())
            }

            Divider().opacity(0.35)

            VStack(alignment: .leading, spacing: 6) {
                ForEach(entry.sourceSummaries, id: \.0) { s, wx, temps in
                    HStack(spacing: 6) {
                        Text(s.shortLabel)
                            .font(.caption2.weight(.bold))
                            .frame(width: 34, alignment: .leading)
                        WeatherGlyphView(text: wx, size: 16)
                        Spacer()
                        Text(temps)
                            .font(.caption2.weight(.semibold).monospacedDigit())
                    }
                }
                Spacer(minLength: 0)
                Text("\(SimpleDateTime(from: entry.date).hhmm) 更新")
                    .font(.system(size: 9))
                    .foregroundStyle(.secondary)
            }
        }
        .containerBackground(for: .widget) {
            LinearGradient(
                colors: [Color.blue.opacity(0.20), Color.cyan.opacity(0.08)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        }
    }
}

@main
struct SoraKurabeWidget: Widget {
    let kind: String = "SoraKurabeWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: WeatherWidgetProvider()) { entry in
            SoraKurabeWidgetEntryView(entry: entry)
        }
        .configurationDisplayName("ソラクラベ")
        .description("4社（3サイト＋ソラクラベAI）の現在気温と今日・明日の予報幅を表示します。")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
