import SwiftUI

public struct AiScoreboardSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    let meta: AiFullPayload

    private var aiColor: Color {
        SoraColors.source(.ai, scheme: scheme)
    }

    private func modelLabel(_ key: String) -> String {
        switch key {
        case "weathernews": return "ウェザーニュース"
        case "yahoo": return "Yahoo!天気"
        case "tenki": return "tenki.jp"
        case "jma_seamless": return "JMA (気象庁)"
        case "ecmwf_ifs025": return "ECMWF (欧州)"
        case "gfs_seamless": return "GFS (米国)"
        case "icon_seamless": return "ICON (独)"
        case "ai_blend": return "ソラクラベAI"
        default: return key
        }
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    // ヘッダカード
                    HStack(spacing: 12) {
                        Image(systemName: "sparkles")
                            .font(.title3.weight(.bold))
                            .foregroundStyle(aiColor)
                            .frame(width: 40, height: 40)
                            .background(Circle().fill(aiColor.opacity(0.16)))

                        VStack(alignment: .leading, spacing: 2) {
                            Text("ソラクラベAI 根拠＆30日成績表")
                                .font(.headline)
                            let dist = meta.distanceKm > 0.5 ? "（約\(Int(meta.distanceKm.rounded()))km）" : ""
                            Text("学習基準: \(meta.nearestCityName)モデル\(dist) · \(meta.stage.uppercased())")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Text(meta.confidence == "high" ? "高信頼" : (meta.confidence == "low" ? "要注意" : "標準"))
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(aiColor)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(Capsule().fill(aiColor.opacity(0.16)))
                    }

                    // 4指標サマリー
                    HStack(spacing: 8) {
                        statTile("最高幅", meta.predTmaxErr.map { String(format: "±%.1f℃", $0) } ?? "—", tint: aiColor)
                        statTile("最低幅", meta.predTminErr.map { String(format: "±%.1f℃", $0) } ?? "—", tint: aiColor)
                        statTile("学習件数", "\(meta.scoreboard.trainSamples)日", tint: .primary)
                        statTile("実運用採点", "\(meta.scoreboard.liveSampleDays)日", tint: .primary)
                    }
                    .padding(12)
                    .liquidGlassCard(cornerRadius: 18)

                    // AI重み内訳
                    if !meta.weightsTmax.isEmpty {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("今回のAI根拠（最高気温の信頼重み）")
                                .font(.subheadline.weight(.bold))

                            ForEach(meta.weightsTmax.sorted(by: { $0.value > $1.value }), id: \.key) { key, w in
                                let pct = max(0.0, min(100.0, w * 100.0))
                                HStack(spacing: 8) {
                                    Text(modelLabel(key))
                                        .font(.caption.weight(.medium))
                                        .lineLimit(1)
                                        .frame(width: 108, alignment: .leading)
                                    GeometryReader { geo in
                                        ZStack(alignment: .leading) {
                                            Capsule().fill(Color.primary.opacity(0.08))
                                            Capsule()
                                                .fill(aiColor)
                                                .frame(width: max(4, geo.size.width * CGFloat(pct / 100.0)))
                                        }
                                    }
                                    .frame(height: 8)
                                    Text("\(Int(pct.rounded()))%")
                                        .font(.caption.weight(.bold).monospacedDigit())
                                        .frame(width: 36, alignment: .trailing)
                                }
                            }
                        }
                        .padding(14)
                        .liquidGlassCard(cornerRadius: 20)
                    }

                    // 実運用成績 vs 過去検証（完全分離表示）
                    let isLiveMode = meta.scoreboard.rankingMode == "live"
                    let rowsToShow = isLiveMode ? meta.scoreboard.liveRanking : (meta.scoreboard.backtestRanking.isEmpty ? meta.scoreboard.ranking : meta.scoreboard.backtestRanking)
                    if !rowsToShow.isEmpty {
                        VStack(alignment: .leading, spacing: 8) {
                            HStack(spacing: 6) {
                                Image(systemName: "trophy.fill")
                                    .foregroundStyle(.orange)
                                    .font(.subheadline)
                                Text(isLiveMode
                                     ? "実運用ガチ成績表（直近\(meta.scoreboard.days)日・\(meta.scoreboard.cityName)）"
                                     : "過去検証 成績表（30日ホールドアウト・\(meta.scoreboard.cityName)）")
                                    .font(.subheadline.weight(.bold))
                            }
                            if !isLiveMode {
                                Text("※ 実運用での事前封印採点は現在 \(meta.scoreboard.liveSampleDays)日分蓄積中（7日到達で自動で実運用成績へ切替）。以下は未見の過去30日データによる参考検証です。")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }

                            HStack {
                                Text("モデル").frame(maxWidth: .infinity, alignment: .leading)
                                Text("最高誤差").frame(width: 58, alignment: .trailing)
                                Text("最低誤差").frame(width: 58, alignment: .trailing)
                                Text("雨的中").frame(width: 48, alignment: .trailing)
                            }
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 8)

                            ForEach(Array(rowsToShow.enumerated()), id: \.element.id) { idx, row in
                                let isAi = row.sourceId == "ai_blend"
                                HStack {
                                    Text("\(idx + 1). \(row.label)")
                                        .font(.caption.weight(isAi ? .bold : .medium))
                                        .foregroundStyle(isAi ? aiColor : .primary)
                                        .lineLimit(1)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                    Text(row.maeTmax.map { String(format: "%.2f°", $0) } ?? "—")
                                        .font(.caption.weight(isAi ? .bold : .regular).monospacedDigit())
                                        .frame(width: 58, alignment: .trailing)
                                    Text(row.maeTmin.map { String(format: "%.2f°", $0) } ?? "—")
                                        .font(.caption.monospacedDigit())
                                        .frame(width: 58, alignment: .trailing)
                                    Text(row.rainHitRate.map { String(format: "%.0f%%", $0) } ?? "—")
                                        .font(.caption.monospacedDigit())
                                        .frame(width: 48, alignment: .trailing)
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 8)
                                .background(
                                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                                        .fill(isAi ? aiColor.opacity(0.14) : Color.primary.opacity(0.05))
                                )
                            }
                        }
                        .padding(14)
                        .liquidGlassCard(cornerRadius: 20)
                    }

                    Text("気象庁アメダス公式実測（観測所 \(meta.stationId)）を唯一の正解として毎日答え合わせ＆毎週Shadow検証し、精度改善時のみ自動昇格します。\(meta.legalNotice)")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                .padding(16)
            }
            .navigationTitle("ソラクラベAI")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("閉じる") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func statTile(_ title: String, _ value: String, tint: Color) -> some View {
        VStack(spacing: 3) {
            Text(title)
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.subheadline.weight(.bold).monospacedDigit())
                .foregroundStyle(tint)
        }
        .frame(maxWidth: .infinity)
    }
}
