import Foundation

public struct SoraAIMessage: Identifiable, Hashable, Sendable {
    public let id = UUID()
    public let role: Role
    public let text: String
    public let createdAt = Date()

    public enum Role: String, Sendable {
        case user
        case assistant
    }
}

/// NVIDIA NIM API (nvidia/nemotron-3.5-lightning-30b-a3b) を使った「ソラAI」天気コンシェルジュ
/// APIキーは CI ビルド時に GitHub Secrets から Info.plist へ安全に注入（ソースコードへは一切記載しない）
public actor SoraAIService {
    public static let shared = SoraAIService()

    private static let endpoint = URL(string: "https://integrate.api.nvidia.com/v1/chat/completions")!
    private static let model = "nvidia/nemotron-3.5-lightning-30b-a3b"
    private static let customKeyDefaults = "sora_ai_custom_api_key"

    private var briefingCache: [String: (date: Date, text: String)] = [:]

    private let session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 20
        cfg.timeoutIntervalForResource = 30
        return URLSession(configuration: cfg)
    }()

    public nonisolated static func resolvedAPIKey() -> String {
        if let custom = UserDefaults.standard.string(forKey: customKeyDefaults),
           !custom.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return custom.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if let bundled = Bundle.main.object(forInfoDictionaryKey: "SoraAIAPIKey") as? String,
           !bundled.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
           !bundled.contains("$(") {
            return bundled.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return ""
    }

    public nonisolated static var isConfigured: Bool {
        !resolvedAPIKey().isEmpty
    }

    public func generateBriefing(cityId: String, context: String, force: Bool = false) async throws -> String {
        if !force, let cached = briefingCache[cityId], Date().timeIntervalSince(cached.date) < 30 * 60 {
            return cached.text
        }
        let system = """
        あなたは日本の高精度天気比較アプリ「ソラクラベ」専属の気象予報AI『ソラAI』です。
        Weathernews・Yahoo!天気・tenki.jp・独自機械学習モデル「ソラクラベAI」の4社比較データ、気圧変化、体感温度をもとに、
        今日の行動にすぐ役立つアドバイスを【日本語で3行以内・合計110文字前後】で簡潔にまとめてください。
        ・4社で予報が割れている場合はその点に触れてリスク管理を提案
        ・傘・服装・洗濯・気圧（頭痛注意）のうち今日最も重要なポイントを優先
        ・マークダウン記号（**や#）は使わず、自然な会話文で
        """
        let reply = try await chat(messages: [
            ["role": "system", "content": system],
            ["role": "user", "content": context]
        ], maxTokens: 260)
        briefingCache[cityId] = (Date(), reply)
        return reply
    }

    public func ask(question: String, context: String, history: [SoraAIMessage]) async throws -> String {
        let system = """
        あなたは日本の天気比較アプリ「ソラクラベ」専属の気象AI『ソラAI』です。
        以下の最新データ（Weathernews / Yahoo!天気 / tenki.jp / ソラクラベAI 4社比較・気圧・体感温度）を根拠に、
        ユーザーの質問に親しみやすく的確に【日本語で2〜4行程度】で答えてください。
        マークダウン記号（**や#）は使わないでください。

        【現在の気象データ】
        \(context)
        """
        var msgs: [[String: String]] = [["role": "system", "content": system]]
        for h in history.suffix(6) {
            msgs.append(["role": h.role.rawValue, "content": h.text])
        }
        msgs.append(["role": "user", "content": question])
        return try await chat(messages: msgs, maxTokens: 320)
    }

    private func chat(messages: [[String: String]], maxTokens: Int) async throws -> String {
        let key = Self.resolvedAPIKey()
        guard !key.isEmpty else {
            throw NSError(domain: "SoraAI", code: 401, userInfo: [NSLocalizedDescriptionKey: "APIキーが未設定です"])
        }

        let payload: [String: Any] = [
            "model": Self.model,
            "messages": messages,
            "max_tokens": maxTokens,
            "temperature": 0.4,
            "chat_template_kwargs": ["enable_thinking": false]
        ]

        var req = URLRequest(url: Self.endpoint)
        req.httpMethod = "POST"
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: payload)

        let (data, response) = try await session.data(for: req)
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            throw NSError(domain: "SoraAI", code: http.statusCode, userInfo: [
                NSLocalizedDescriptionKey: "ソラAI応答エラー (HTTP \(http.statusCode))"
            ])
        }

        let decoded = try JSONDecoder().decode(ChatResponse.self, from: data)
        let text = decoded.choices.first?.message.content?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !text.isEmpty else {
            throw NSError(domain: "SoraAI", code: 500, userInfo: [NSLocalizedDescriptionKey: "空の応答が返りました"])
        }
        return text
    }

    private struct ChatResponse: Decodable {
        let choices: [Choice]
        struct Choice: Decodable {
            let message: Msg
            struct Msg: Decodable {
                let content: String?
            }
        }
    }
}
