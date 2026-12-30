package app.sorakurabe.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

data class PressurePoint(
    val hourLabel: String,
    val hpa: Double,
    val apparentTemp: Double?,
    val uvIndex: Double?,
)

enum class PressureRisk(val label: String, val advice: String) {
    NORMAL("安定", "気圧変化は穏やかです。過ごしやすい1日になりそうです。"),
    CAUTION("やや注意", "気圧がやや下がる時間帯があります。こまめな休憩と水分補給を。"),
    WARNING("警戒", "6時間で4hPa以上の低下を予測。偏頭痛やだるさに注意し、早めの対策を。"),
    SEVERE("厳重警戒", "急激な気圧低下を予測。薬の準備や無理のない予定を。"),
}

data class PressureForecast(
    val points: List<PressurePoint>,
    val currentHpa: Double?,
    val maxDrop6h: Double,
    val maxDropAtLabel: String?,
    val risk: PressureRisk,
    val currentApparentTemp: Double?,
    val maxUVToday: Double?,
)

object PressureRepository {
    suspend fun fetch(city: City): PressureForecast = withContext(Dispatchers.IO) {
        val lat = String.format(Locale.US, "%.4f", city.lat)
        val lon = String.format(Locale.US, "%.4f", city.lon)
        val url = URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&hourly=pressure_msl,apparent_temperature,uv_index&timezone=Asia%2FTokyo&forecast_days=2")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            requestMethod = "GET"
        }
        val body = try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }

        val hourly = JSONObject(body).getJSONObject("hourly")
        val times = hourly.getJSONArray("time")
        val pressures = hourly.getJSONArray("pressure_msl")
        val apparents = hourly.optJSONArray("apparent_temperature")
        val uvs = hourly.optJSONArray("uv_index")

        val cutoff = ZonedDateTime.now(JST).toLocalDateTime().minusHours(1)
        val pts = mutableListOf<PressurePoint>()

        val n = min(times.length(), pressures.length())
        for (i in 0 until n) {
            val dt = runCatching { LocalDateTime.parse(times.getString(i)) }.getOrNull() ?: continue
            if (dt.isBefore(cutoff)) continue
            if (pts.size >= 25) break
            val hpa = pressures.optDouble(i, Double.NaN)
            if (hpa.isNaN()) continue
            val app = apparents?.optDouble(i, Double.NaN)?.takeIf { !it.isNaN() }
            val uv = uvs?.optDouble(i, Double.NaN)?.takeIf { !it.isNaN() }
            pts += PressurePoint("${dt.hour}時", hpa, app, uv)
        }

        var maxDrop = 0.0
        var dropLabel: String? = null
        if (pts.size > 6) {
            for (i in 0 until pts.size - 6) {
                val delta = pts[i + 6].hpa - pts[i].hpa
                if (delta < maxDrop) {
                    maxDrop = delta
                    dropLabel = "${pts[i].hourLabel}〜${pts[i + 6].hourLabel}"
                }
            }
        }

        val risk = when {
            maxDrop <= -6.0 -> PressureRisk.SEVERE
            maxDrop <= -4.0 -> PressureRisk.WARNING
            maxDrop <= -2.0 -> PressureRisk.CAUTION
            else -> PressureRisk.NORMAL
        }

        val maxUv = pts.take(18).mapNotNull { it.uvIndex }.maxOrNull()
        PressureForecast(
            points = pts,
            currentHpa = pts.firstOrNull()?.hpa,
            maxDrop6h = maxDrop,
            maxDropAtLabel = dropLabel,
            risk = risk,
            currentApparentTemp = pts.firstOrNull()?.apparentTemp,
            maxUVToday = maxUv,
        )
    }
}

/* ---------------- 4社信頼度スコア ---------------- */

data class ConsensusReport(
    val score: Int,
    val headline: String,
    val detail: String,
    val isDivergent: Boolean,
)

object ConsensusAnalyzer {
    fun analyze(overview: Bundle<Overview>?, hourly: Bundle<Hourly>?): ConsensusReport? {
        if (overview == null) return null
        val kinds = mutableListOf<Pair<Source, Wx>>()
        val highs = mutableListOf<Int>()
        val lows = mutableListOf<Int>()

        for (s in Source.entries) {
            val d = (overview.results[s] as? SourceResult.Ok)?.data?.days?.firstOrNull() ?: continue
            WeatherClassifier.classify(d.weather)?.let { kinds += s to it.main }
            d.high?.let { highs += it }
            d.low?.let { lows += it }
        }
        if (kinds.size < 2) return null

        val grouped = kinds.map { it.first to bucket(it.second) }
        val unique = grouped.map { it.second }.toSet()
        var score = 100
        if (unique.size == 2) {
            score -= if ("雨" in unique && "晴れ" in unique) 35 else 18
        } else if (unique.size >= 3) {
            score -= 45
        }

        val highSpread = (highs.maxOrNull() ?: 0) - (highs.minOrNull() ?: 0)
        val lowSpread = (lows.maxOrNull() ?: 0) - (lows.minOrNull() ?: 0)
        score -= min(15, max(0, highSpread - 1) * 4)
        score -= min(10, max(0, lowSpread - 1) * 3)

        if (hourly != null) {
            val rainFlags = Source.entries.mapNotNull { s ->
                val pts = (hourly.results[s] as? SourceResult.Ok)?.data?.points?.take(12)
                if (pts.isNullOrEmpty()) null
                else pts.any { (it.rainMm ?: 0.0) >= 0.5 || (it.pop ?: 0) >= 50 }
            }
            if (rainFlags.size >= 2 && rainFlags.toSet().size > 1) score -= 15
        }

        score = score.coerceIn(25, 100)
        val nSources = kinds.size
        val headline = when {
            score >= 88 -> "${nSources}社一致・高信頼"
            score >= 75 -> "おおむね一致"
            score >= 55 -> "予報がやや割れています"
            else -> "予報が大きく割れています"
        }
        val parts = mutableListOf<String>()
        if (unique.size > 1) {
            parts += grouped.joinToString(" / ") { "${it.first.short}:${it.second}" }
        } else {
            parts += "${nSources}社とも「${unique.first()}」で一致"
        }
        if (highSpread >= 3) parts += "最高気温に${highSpread}℃差"

        return ConsensusReport(score, headline, parts.joinToString("・"), score < 75)
    }

    private fun bucket(wx: Wx): String = when (wx) {
        Wx.SUN, Wx.HOT -> "晴れ"
        Wx.CLOUD, Wx.FOG -> "くもり"
        Wx.SNOW, Wx.HEAVY_SNOW, Wx.SLEET -> "雪"
        else -> "雨"
    }
}

/* ---------------- 体感温度・服装・熱中症 (WBGT) ---------------- */

enum class HeatstrokeLevel(val label: String) {
    SAFE("ほぼ安全"),
    CAUTION("注意"),
    WARNING("警戒"),
    SEVERE("厳重警戒"),
    DANGER("危険"),
}

data class ClothingAdvice(
    val feelsLike: Double,
    val title: String,
    val detail: String,
    val heatstroke: HeatstrokeLevel?,
)

object ComfortCalculator {
    fun evaluate(
        temp: Double?,
        humidity: Double?,
        windMs: Double?,
        openMeteoApparent: Double?,
        dailyHigh: Int?,
        dailyLow: Int?,
    ): ClothingAdvice? {
        val t = temp ?: dailyHigh?.toDouble() ?: return null
        val rh = humidity ?: 55.0
        val v = windMs ?: 2.0

        val feels = openMeteoApparent ?: run {
            val e = (rh / 100.0) * 6.105 * exp((17.27 * t) / (237.7 + t))
            t + 0.33 * e - 0.70 * v - 4.0
        }

        val (title, baseDetail) = when {
            feels >= 28.0 -> "半袖・通気性重視" to "蒸し暑さ対策に冷感素材や帽子を"
            feels >= 23.0 -> "半袖＋薄手の羽織り" to "日中は半袖で快適、冷房対策があると安心"
            feels >= 18.0 -> "長袖シャツ・薄手カーデ" to "過ごしやすい体感。朝晩は羽織りがあると快適"
            feels >= 13.0 -> "長袖＋ジャケット" to "パーカーやライトアウターがちょうど良い"
            feels >= 8.0 -> "ニット＋トレンチ・ブルゾン" to "風を通しにくい上着でしっかり防寒を"
            else -> "冬コート・マフラー必須" to "手袋や暖かいインナーで万全の防寒を"
        }

        val rangeNote = if (dailyHigh != null && dailyLow != null && dailyHigh - dailyLow >= 9) {
            "（寒暖差${dailyHigh - dailyLow}℃・脱ぎ着できる服装が◎）"
        } else ""

        val refTemp = max(t, (dailyHigh ?: t.toInt()).toDouble())
        val heat = if (refTemp >= 24.0) {
            val wbgt = 0.735 * refTemp + 0.0374 * rh + 0.00292 * refTemp * rh - 4.064
            when {
                wbgt >= 31 -> HeatstrokeLevel.DANGER
                wbgt >= 28 -> HeatstrokeLevel.SEVERE
                wbgt >= 25 -> HeatstrokeLevel.WARNING
                wbgt >= 21 -> HeatstrokeLevel.CAUTION
                else -> HeatstrokeLevel.SAFE
            }
        } else null

        return ClothingAdvice(feels, title, baseDetail + rangeNote, heat)
    }
}
