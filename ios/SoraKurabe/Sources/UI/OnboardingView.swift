import SwiftUI

private struct OnboardingSlide: Identifiable {
    let id: Int
    let badge: String
    let title: String
    let description: String
    let bullets: [String]
    let systemImage: String
    let colors: [Color]
}

private let onboardingSlides: [OnboardingSlide] = [
    OnboardingSlide(
        id: 0,
        badge: "4社予報を一目で比較",
        title: "ソラクラベへようこそ",
        description: "ウェザーニュース・Yahoo!天気・tenki.jpに加え、アメダス実測で学習する独自AI「ソラクラベAI」の予報を1画面に比較できます。",
        bullets: [
            "4社の予報一致度（信頼度スコア）を自動診断",
            "5分ごと・1時間ごと・今日明日・週間をワンタップ切替",
            "傘の要否と洗濯物の乾き予想をまとめて確認",
        ],
        systemImage: "cloud.sun.rain.fill",
        colors: [Color(red: 0.12, green: 0.46, blue: 0.95), Color(red: 0.06, green: 0.68, blue: 0.88)]
    ),
    OnboardingSlide(
        id: 1,
        badge: "雨雲レーダー & 防災マップ",
        title: "雨雲も地震・警報も\nアプリ内の地図で",
        description: "気象庁ナウキャストの高解像度雨雲レーダーに加え、直近の地震震源や全国の警報もAppleマップ上で確認できます。",
        bullets: [
            "現在地で発表中の警報・注意報をトップに常時表示",
            "直近の地震は震源地と震度円を地図にプロット",
            "5分刻みの雨雲タイムライン再生に対応",
        ],
        systemImage: "map.fill",
        colors: [Color(red: 0.08, green: 0.62, blue: 0.56), Color(red: 0.15, green: 0.45, blue: 0.88)]
    ),
    OnboardingSlide(
        id: 2,
        badge: "暮らしと体調を守る",
        title: "気圧・洗濯・服装を\nまるごとサポート",
        description: "気圧低下による頭痛リスクや、今から1時間ごとの洗濯物乾き予想、体感温度・UV指数まで広告なしで確認できます。",
        bullets: [
            "気圧グラフ＆頭痛リスク予報（24時間推移）",
            "今干す〜24時間先まで1時間刻みの洗濯シミュレーション",
            "気温差・湿度を踏まえた服装＆熱中症アドバイス",
        ],
        systemImage: "tshirt.fill",
        colors: [Color(red: 0.93, green: 0.48, blue: 0.14), Color(red: 0.88, green: 0.25, blue: 0.42)]
    ),
    OnboardingSlide(
        id: 3,
        badge: "AI & 気象ニュース",
        title: "ソラAIと広告なしの\nニュースリーダー",
        description: "4社の予報を読み解く専属AI「ソラAI」に質問したり、ウェザーニュースやtenki.jpの記事をアプリ内で快適に読めます。",
        bullets: [
            "ソラAIタブで「今日の傘・服装・洗濯」を自在に質問",
            "ニュースタブで記事を広告なしのリーダー表示",
            "このチュートリアルは右上の「？」からいつでも再表示可能",
        ],
        systemImage: "sparkles",
        colors: [Color(red: 0.45, green: 0.24, blue: 0.92), Color(red: 0.18, green: 0.48, blue: 0.96)]
    ),
]

public struct OnboardingView: View {
    let onFinish: () -> Void
    @State private var page = 0

    public init(onFinish: @escaping () -> Void) {
        self.onFinish = onFinish
    }

    public var body: some View {
        let slide = onboardingSlides[page]
        ZStack {
            LinearGradient(
                colors: [slide.colors[0].opacity(0.18), Color(.systemBackground)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            .ignoresSafeArea()
            .animation(.easeInOut(duration: 0.35), value: page)

            VStack(spacing: 0) {
                HStack {
                    Spacer()
                    if page < onboardingSlides.count - 1 {
                        Button("スキップ", action: onFinish)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 14)

                TabView(selection: $page) {
                    ForEach(onboardingSlides) { item in
                        slideView(item)
                            .tag(item.id)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .never))

                // ページインジケーター
                HStack(spacing: 7) {
                    ForEach(onboardingSlides) { item in
                        Capsule()
                            .fill(item.id == page ? slide.colors[0] : Color.secondary.opacity(0.3))
                            .frame(width: item.id == page ? 26 : 8, height: 8)
                            .animation(.spring(duration: 0.28), value: page)
                    }
                }
                .padding(.bottom, 18)

                Button {
                    if page < onboardingSlides.count - 1 {
                        withAnimation(.snappy(duration: 0.3)) { page += 1 }
                    } else {
                        onFinish()
                    }
                } label: {
                    Text(page < onboardingSlides.count - 1 ? "次へ" : "ソラクラベをはじめる")
                        .font(.headline)
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 15)
                        .background(
                            LinearGradient(colors: slide.colors, startPoint: .leading, endPoint: .trailing),
                            in: RoundedRectangle(cornerRadius: 18, style: .continuous)
                        )
                        .shadow(color: slide.colors[0].opacity(0.3), radius: 10, y: 4)
                }
                .buttonStyle(.plain)
                .padding(.horizontal, 24)
                .padding(.bottom, 28)
            }
        }
    }

    @ViewBuilder
    private func slideView(_ item: OnboardingSlide) -> some View {
        VStack(spacing: 20) {
            Spacer(minLength: 10)

            ZStack {
                RoundedRectangle(cornerRadius: 32, style: .continuous)
                    .fill(LinearGradient(colors: item.colors, startPoint: .topLeading, endPoint: .bottomTrailing))
                    .frame(width: 116, height: 116)
                    .shadow(color: item.colors[0].opacity(0.35), radius: 18, y: 8)

                Image(systemName: item.systemImage)
                    .font(.system(size: 50, weight: .semibold))
                    .foregroundStyle(.white)
            }

            Text(item.badge)
                .font(.caption.weight(.bold))
                .foregroundStyle(item.colors[0])
                .padding(.horizontal, 12)
                .padding(.vertical, 5)
                .background(Capsule().fill(item.colors[0].opacity(0.14)))

            Text(item.title)
                .font(.title2.weight(.bold))
                .multilineTextAlignment(.center)
                .padding(.horizontal, 24)

            Text(item.description)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 28)

            VStack(alignment: .leading, spacing: 10) {
                ForEach(item.bullets, id: \.self) { b in
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: "checkmark.circle.fill")
                            .foregroundStyle(item.colors[0])
                            .font(.subheadline)
                        Text(b)
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(.primary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .liquidGlassCard(cornerRadius: 20)
            .padding(.horizontal, 24)

            Spacer(minLength: 10)
        }
    }
}
