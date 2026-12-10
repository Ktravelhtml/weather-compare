package app.sorakurabe.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/*
 * 天気アプリの「その他」の情報。
 *  - 警報・注意報、天気概況：気象庁（bosai の JSON）
 *  - 生活指数（洗濯・服装・紫外線など）：tenki.jp の予報ページ
 *  - 日の出・日の入り：計算（通信なし）
 */

/** 警報・注意報。level は 2=注意報 3=警報 4=危険警報 5=特別警報 */
data class Alert(val name: String, val level: Int)

data class LifeIndex(val title: String, val value: String, val comment: String?)

data class SunTimes(val date: LocalDate, val rise: LocalTime?, val set: LocalTime?) {
    val daylightMinutes: Long? get() = if (rise != null && set != null) java.time.Duration.between(rise, set).toMinutes() else null
}

data class Extras(
    /** null は取得できなかった */
    val alerts: List<Alert>?,
    val alertArea: String?,
    /** 気象庁の市区町村コード（7桁） */
    val alertCode: String?,
    val overviewText: String?,
    val overviewOffice: String?,
    val indexes: List<LifeIndex>,
    val sun: List<SunTimes>,
)

object ExtrasRepository {
    private const val BOSAI = "https://www.jma.go.jp/bosai"

    suspend fun load(ctx: Context, city: City): Extras = coroutineScope {
        val area = async { runCatching { JmaArea.find(ctx, city) }.getOrNull() }
        val idx = async {
            runCatching {
                val page = PageCache.get(city.overviewUrl(Source.TENKI))
                withContext(Dispatchers.Default) { LifeIndexParser.parse(page.html) }
            }.getOrDefault(emptyList())
        }
        val today = LocalDate.now(JST)
        val sun = listOf(today, today.plusDays(1)).map { Sun.times(it, city.lat, city.lon) }

        val a = area.await()
        val alerts = async {
            a?.let { (code, office, _) -> runCatching { alerts(office, code) }.getOrNull() }
        }
        val overview = async {
            a?.let { (_, office, _) ->
                runCatching {
                    val o = JSONObject(String(Http.bytes("$BOSAI/forecast/data/overview_forecast/$office.json")))
                    o.optString("text").trim().ifEmpty { null } to o.optString("publishingOffice")
                }.getOrNull()
            }
        }
        val ov = overview.await()
        Extras(alerts.await(), a?.third, a?.first, ov?.first, ov?.second, idx.await(), sun)
    }

    /** 気象庁の警報 JSON（r8）。報告ごとに分かれているので、地域の「発表・継続」中のものを集める */
    private suspend fun alerts(office: String, class20: String): List<Alert> {
        val arr = JSONArray(String(Http.bytes("$BOSAI/warning/data/r8/$office.json")))
        return parseAlerts(arr, class20)
    }

    fun parseAlerts(arr: JSONArray, class20: String): List<Alert> {
        val out = linkedMapOf<String, Alert>()
        for (i in 0 until arr.length()) {
            val items = arr.optJSONObject(i)?.optJSONObject("warning")?.optJSONArray("class20Items") ?: continue
            for (j in 0 until items.length()) {
                val it = items.getJSONObject(j)
                if (it.optString("areaCode") != class20) continue
                val kinds = it.optJSONArray("kinds") ?: continue
                for (k in 0 until kinds.length()) {
                    val kind = kinds.getJSONObject(k)
                    val code = kind.optString("code").ifEmpty { null } ?: continue
                    val status = kind.optString("status")
                    if (status.contains("解除") || status.contains("なし")) continue
                    AlertCodes.of(code)?.let { out[code] = it }
                }
            }
        }
        return out.values.sortedByDescending { it.level }
    }
}

/** 警報コード → 名前・レベル（気象庁の警報ページの定義に合わせる。2026年からの新しい区分） */
object AlertCodes {
    private val kinds = mapOf(
        "rain" to listOf("大雨注意報", "大雨警報", "大雨危険警報", "大雨特別警報"),
        "landslide" to listOf("土砂災害注意報", "土砂災害警報", "土砂災害危険警報", "土砂災害特別警報"),
        "tide" to listOf("高潮注意報", "高潮警報", "高潮危険警報", "高潮特別警報"),
        "wind" to listOf("強風注意報", "暴風警報", null, "暴風特別警報"),
        "wind_snow" to listOf("風雪注意報", "暴風雪警報", null, "暴風雪特別警報"),
        "snow" to listOf("大雪注意報", "大雪警報", null, "大雪特別警報"),
        "wave" to listOf("波浪注意報", "波浪警報", null, "波浪特別警報"),
    )
    private val table: Map<String, Pair<String, Int>> = buildMap {
        fun put(code: String, elem: String, level: Int) {
            kinds[elem]?.getOrNull(level - 2)?.let { put(code, it to level) }
        }
        put("10", "rain", 2); put("03", "rain", 3); put("43", "rain", 4); put("33", "rain", 5)
        put("29", "landslide", 2); put("09", "landslide", 3); put("49", "landslide", 4); put("39", "landslide", 5)
        put("19", "tide", 2); put("08", "tide", 3); put("48", "tide", 4); put("38", "tide", 5)
        put("15", "wind", 2); put("05", "wind", 3); put("35", "wind", 5)
        put("13", "wind_snow", 2); put("02", "wind_snow", 3); put("32", "wind_snow", 5)
        put("12", "snow", 2); put("06", "snow", 3); put("36", "snow", 5)
        put("16", "wave", 2); put("07", "wave", 3); put("37", "wave", 5)
        mapOf(
            "14" to "雷注意報", "17" to "融雪注意報", "20" to "濃霧注意報", "21" to "乾燥注意報", "22" to "なだれ注意報",
            "23" to "低温注意報", "24" to "霜注意報", "25" to "着氷注意報", "26" to "着雪注意報",
        ).forEach { (c, n) -> put(c, n to 2) }
    }

    fun of(code: String): Alert? = table[code.padStart(2, '0')]?.let { Alert(it.first, it.second) }
}

/** 気象庁の地域コード表（area.json）。30日ごとに取り直し、端末に保存しておく */
object JmaArea {
    private val lock = Mutex()
    @Volatile private var json: JSONObject? = null

    private suspend fun table(ctx: Context): JSONObject = json ?: lock.withLock {
        json ?: withContext(Dispatchers.IO) {
            val f = File(ctx.filesDir, "jma_area.json")
            val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 30L * 24 * 3600 * 1000
            val text = if (fresh) f.readText() else runCatching {
                String(Http.bytes("https://www.jma.go.jp/bosai/common/const/area.json")).also { f.writeText(it) }
            }.getOrElse { if (f.exists()) f.readText() else throw it }
            JSONObject(text)
        }.also { json = it }
    }

    /** City → (市区町村の class20 コード, 府県予報区のコード, 市区町村名) */
    suspend fun find(ctx: Context, city: City): Triple<String, String, String> {
        val t = table(ctx)
        val c20 = t.getJSONObject("class20s")
        val candidates = listOf(city.tenki.substringAfterLast('/'), city.yahooCity).flatMap { code ->
            val c5 = code.padStart(5, '0')
            listOfNotNull(c5, Municipalities.designatedCityOf(c5))
        }.distinct()
        val code = candidates.map { it + "00" }.firstOrNull { c20.has(it) } ?: error("地域コードが見つかりません")
        val c15 = c20.getJSONObject(code).getString("parent")
        val c10 = t.getJSONObject("class15s").getJSONObject(c15).getString("parent")
        val office = t.getJSONObject("class10s").getJSONObject(c10).getString("parent")
        return Triple(code, office, c20.getJSONObject(code).optString("name"))
    }
}

object LifeIndexParser {
    private val ITEM = Regex(
        "<a href=\"/indexes/[^\"]+\">\\s*<div class=\"title\">([^<]+)</div>.*?<div class=\"telop\">([^<]*)</div>\\s*(?:<div class=\"telop comment\">([^<]*)</div>)?",
        RegexOption.DOT_MATCHES_ALL,
    )

    /** 予報ページの「指数情報」（今日の分。最初に出てくる各指数） */
    fun parse(html: String): List<LifeIndex> {
        val start = html.indexOf("<div class=\"common-indexes-pickup-wrap\">").takeIf { it >= 0 } ?: return emptyList()
        val end = html.indexOf("indexes-point-tomorrow", start).let { if (it < 0) minOf(html.length, start + 40_000) else it }
        return ITEM.findAll(html.substring(start, end)).map {
            LifeIndex(it.groupValues[1].trim(), it.groupValues[2].trim(), it.groupValues[3].trim().ifEmpty { null })
        }.distinctBy { it.title }.toList()
    }
}

/** 日の出・日の入り（NOAA の近似式。誤差は1〜2分程度） */
object Sun {
    fun times(date: LocalDate, lat: Double, lon: Double): SunTimes {
        fun calc(rising: Boolean): LocalTime? {
            val n = date.dayOfYear
            val lngHour = lon / 15.0
            val t = n + ((if (rising) 6.0 else 18.0) - lngHour) / 24.0
            val m = 0.9856 * t - 3.289
            var l = m + 1.916 * sin(Math.toRadians(m)) + 0.020 * sin(Math.toRadians(2 * m)) + 282.634
            l = (l % 360 + 360) % 360
            var ra = Math.toDegrees(kotlin.math.atan(0.91764 * tan(Math.toRadians(l))))
            ra = (ra % 360 + 360) % 360
            ra += floor(l / 90) * 90 - floor(ra / 90) * 90
            ra /= 15.0
            val sinDec = 0.39782 * sin(Math.toRadians(l))
            val cosDec = cos(asin(sinDec))
            val cosH = (cos(Math.toRadians(90.833)) - sinDec * sin(Math.toRadians(lat))) / (cosDec * cos(Math.toRadians(lat)))
            if (cosH > 1 || cosH < -1) return null
            var h = Math.toDegrees(acos(cosH))
            if (rising) h = 360 - h
            h /= 15.0
            val localMean = h + ra - 0.06571 * t - 6.622
            val ut = ((localMean - lngHour) % 24 + 24) % 24
            val sec = (ut * 3600).toLong()
            return date.atStartOfDay().toLocalDate().atTime(LocalTime.ofSecondOfDay(sec % 86400))
                .atOffset(ZoneOffset.UTC).atZoneSameInstant(JST).toLocalTime()
        }
        return SunTimes(date, calc(true), calc(false))
    }
}
