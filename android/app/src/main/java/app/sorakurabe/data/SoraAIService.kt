package app.sorakurabe.data

import app.sorakurabe.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class SoraAIMessage(
    val isUser: Boolean,
    val text: String,
)

/**
 * NVIDIA NIM API (nvidia/nemotron-3.5-lightning-30b-a3b) を使った「ソラAI」
 * APIキーは BuildConfig.SORA_AI_API_KEY（local.properties / CI Secrets からのみ注入）
 */
object SoraAIService {
    private const val ENDPOINT = "https://integrate.api.nvidia.com/v1/chat/completions"
    private const val MODEL = "nvidia/nemotron-3.5-lightning-30b-a3b"
    private val briefingCache = ConcurrentHashMap<String, Pair<Long, String>>()

    val isConfigured: Boolean
        get() = BuildConfig.SORA_AI_API_KEY.isNotBlank()

    suspend fun generateBriefing(cityId: String, context: String, force: Boolean = false): String {
        if (!force) {
            briefingCache[cityId]?.let { (ts, text) ->
                if (System.currentTimeMillis() - ts < 30 * 60_000L) return text
            }
        }
        val system = """
            あなたは日本の高精度天気比較アプリ「ソラクラベ」専属の気象予報AI『ソラAI』です。
            Weathernews・Yahoo!天気・tenki.jp・独自機械学習モデル「ソラクラベAI」の4社比較データ、気圧変化、体感温度をもとに、
            今日の行動にすぐ役立つアドバイスを【日本語で3行以内・合計110文字前後】で簡潔にまとめてください。
            ・4社で予報が割れている場合はその点に触れてリスク管理を提案
            ・傘・服装・洗濯・気圧（頭痛注意）のうち今日最も重要なポイントを優先
            ・マークダウン記号（**や#）は使わず、自然な会話文で
        """.trimIndent()

        val text = chat(
            messages = listOf(
                "system" to system,
                "user" to context,
            ),
            maxTokens = 260,
        )
        briefingCache[cityId] = System.currentTimeMillis() to text
        return text
    }

    suspend fun ask(question: String, context: String, history: List<SoraAIMessage>): String {
        val system = """
            あなたは日本の天気比較アプリ「ソラクラベ」専属の気象AI『ソラAI』です。
            以下の最新データ（Weathernews / Yahoo!天気 / tenki.jp / ソラクラベAI 4社比較・気圧・体感温度）を根拠に、
            ユーザーの質問に親しみやすく的確に【日本語で2〜4行程度】で答えてください。
            マークダウン記号（**や#）は使わないでください。

            【現在の気象データ】
            $context
        """.trimIndent()

        val msgs = mutableListOf("system" to system)
        history.takeLast(6).forEach { m ->
            msgs += (if (m.isUser) "user" else "assistant") to m.text
        }
        msgs += "user" to question
        return chat(msgs, maxTokens = 320)
    }

    private suspend fun chat(messages: List<Pair<String, String>>, maxTokens: Int): String =
        withContext(Dispatchers.IO) {
            val key = BuildConfig.SORA_AI_API_KEY
            require(key.isNotBlank()) { "APIキーが未設定です" }

            val msgArr = JSONArray().apply {
                messages.forEach { (role, content) ->
                    put(JSONObject().put("role", role).put("content", content))
                }
            }
            val payload = JSONObject()
                .put("model", MODEL)
                .put("messages", msgArr)
                .put("max_tokens", maxTokens)
                .put("temperature", 0.4)
                .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))

            val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $key")
                setRequestProperty("Content-Type", "application/json")
            }

            try {
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) error("ソラAI応答エラー (HTTP $code)")
                val content = JSONObject(body)
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .optString("content", "")
                    .trim()
                if (content.isEmpty()) error("空の応答が返りました")
                content
            } finally {
                conn.disconnect()
            }
        }
}
