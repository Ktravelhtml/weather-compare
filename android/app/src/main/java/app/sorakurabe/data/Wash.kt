package app.sorakurabe.data

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * ウェザーニュース公式の「お洗濯情報」（weathernews.jp のページが使っている API）。
 *   planner：今から24時間、10分ごとに「その時刻に干したら何時に乾くか」と雨の状態
 *   hourly ：1時間ごとの気温・湿度・風
 */
data class WashPlan(
    val kind: WashKind,
    val slots: Map<LocalDateTime, Slot>,
    /** 1時間ごとの湿度（%） */
    val humidity: Map<LocalDateTime, Int>,
    val fetchedAt: Long,
) {
    /** [dryAt] は乾く時刻。status は dry（雨の心配なし）/ rain_warn（雨の可能性）/ rain_danger（雨で干せない） */
    data class Slot(val dryAt: LocalDateTime?, val status: String)

    /** [start] に干したときの公式の結果。範囲外は null */
    fun resultAt(start: LocalDateTime, limit: LocalDateTime): DryResult? {
        // 「今」は公式の計算が始まる時刻（数十分後）に寄せる
        val slot = slots[start]
            ?: slots.entries.filter { !it.key.isBefore(start) && it.key.isBefore(start.plusHours(1)) }.minByOrNull { it.key }?.value
            ?: return null
        if (slot.status == "rain_danger" || slot.dryAt == null) return DryResult.Rain(start, 0)
        val risk = slot.status != "dry"
        if (!slot.dryAt.isAfter(limit)) return DryResult.Dry(slot.dryAt, rainRisk = risk)
        // 取り込む頃の乾き具合は、干してからの時間の割合で見積もる
        val total = java.time.Duration.between(start, slot.dryAt).toMinutes().coerceAtLeast(1)
        val done = java.time.Duration.between(start, limit).toMinutes().coerceAtLeast(0)
        val pct = (done * 100 / total).toInt().coerceIn(0, 99)
        return DryResult.NotDry(pct, limit, laterDry = slot.dryAt, rainRisk = risk)
    }
}

object WashRepository {
    private const val TTL_MS = 15 * 60 * 1000L
    private val cache = ConcurrentHashMap<String, WashPlan>()

    suspend fun load(lat: Double, lon: Double, kind: WashKind): WashPlan {
        val url = "https://aplapi.weathernews.jp/lba/washing/pinpoint/?wash_type=${kind.wnType}" +
            "&lat=${"%.2f".format(lat)}&lon=${"%.2f".format(lon)}&menu_type=all"
        cache[url]?.let { if (System.currentTimeMillis() - it.fetchedAt < TTL_MS) return it }
        return parse(String(Http.bytes(url)), kind).also { cache[url] = it }
    }

    private fun time(sec: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochSecond(sec), JST)

    fun parse(json: String, kind: WashKind): WashPlan {
        val r = JSONObject(json).getJSONObject("result")
        val humidity = buildMap {
            val h = r.optJSONArray("hourly")
            for (i in 0 until (h?.length() ?: 0)) {
                val o = h!!.getJSONObject(i)
                if (o.has("rhum")) put(time(o.getLong("time")), o.getInt("rhum"))
            }
        }
        val slots = buildMap {
            val ts = r.optJSONObject("planner")?.optJSONObject("data")?.optJSONArray("time_series")
            for (i in 0 until (ts?.length() ?: 0)) {
                val o = ts!!.getJSONObject(i)
                val dry = if (o.has("drying_time")) time(o.getLong("drying_time")) else null
                put(time(o.getLong("time")), WashPlan.Slot(dry, o.optString("status")))
            }
        }
        if (slots.isEmpty()) error("洗濯データがありません")
        return WashPlan(kind, slots, humidity, System.currentTimeMillis())
    }
}
