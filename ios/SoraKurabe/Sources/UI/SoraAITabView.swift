import SwiftUI

public struct SoraAITabView: View {
    @Bindable var vm: WeatherViewModel
    @State private var inputText = ""

    private let quickPrompts = [
        "今日傘いる？",
        "おすすめの服装は？",
        "洗濯いつ取り込むべき？",
        "気圧で頭痛になりそう？",
        "お出かけに良い時間帯は？"
    ]

    public init(vm: WeatherViewModel) {
        self.vm = vm
    }

    public var body: some View {
        ZStack {
            WeatherSkyBackground(weatherText: vm.primaryWeatherText)

            if !SoraAIService.isConfigured {
                Text("ソラAIのAPIキーが設定されていません")
                    .foregroundStyle(.secondary)
                    .padding(24)
            } else {
                VStack(spacing: 0) {
                    ScrollViewReader { proxy in
                        ScrollView {
                            VStack(alignment: .leading, spacing: 14) {
                                // 今日のひとこと総評カード
                                VStack(alignment: .leading, spacing: 10) {
                                    HStack(spacing: 8) {
                                        Image(systemName: "sparkles")
                                            .font(.subheadline.weight(.bold))
                                            .foregroundStyle(.purple)
                                        Text("ソラAI 今日のひとこと（\(vm.city.name)）")
                                            .font(.subheadline.weight(.bold))
                                        Spacer()
                                        if vm.aiBriefingLoading {
                                            ProgressView().controlSize(.small)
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
                                    } else if vm.aiBriefingLoading {
                                        Text("3社の予報と気圧変化を分析しています...")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    } else if let err = vm.aiBriefingError {
                                        Text("分析を取得できませんでした（\(err)）")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    } else {
                                        Text("天気データの読み込み後に3社比較アドバイスを生成します。")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                                .padding(16)
                                .liquidGlassCard(cornerRadius: 24)

                                if vm.aiChatMessages.isEmpty {
                                    VStack(alignment: .leading, spacing: 8) {
                                        Text("よくある質問（タップで質問）")
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(.secondary)
                                            .padding(.leading, 4)

                                        ForEach(quickPrompts, id: \.self) { prompt in
                                            Button {
                                                vm.askSoraAI(prompt)
                                            } label: {
                                                HStack(spacing: 6) {
                                                    Image(systemName: "sparkles")
                                                        .font(.caption2)
                                                    Text(prompt)
                                                        .font(.caption.weight(.medium))
                                                }
                                                .padding(.horizontal, 12)
                                                .padding(.vertical, 8)
                                                .background(Capsule().fill(Color.purple.opacity(0.14)))
                                                .foregroundStyle(.purple)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                } else {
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
                                                        .fill(msg.role == .user ? Color.accentColor : Color.secondary.opacity(0.16))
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
                            }
                            .padding(.horizontal, 16)
                            .padding(.top, 8)
                            .padding(.bottom, 16)
                        }
                        .onChange(of: vm.aiChatMessages.count) { _, _ in
                            if let last = vm.aiChatMessages.last {
                                withAnimation { proxy.scrollTo(last.id, anchor: .bottom) }
                            }
                        }
                    }

                    Divider()
                    HStack(spacing: 8) {
                        TextField("ソラAIに天気や予定を質問...", text: $inputText)
                            .textFieldStyle(.roundedBorder)
                            .submitLabel(.send)
                            .onSubmit { send() }
                        Button(action: send) {
                            Image(systemName: "arrow.up.circle.fill")
                                .font(.title2)
                        }
                        .disabled(inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || vm.aiChatLoading)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(.ultraThinMaterial)
                }
            }
        }
        .navigationTitle("ソラAI")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func send() {
        let q = inputText
        inputText = ""
        vm.askSoraAI(q)
    }
}
