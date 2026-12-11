package app.sorakurabe.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/** 気象庁 天気図（実況 / 24h予想 / 48h予想） */
data class WeatherCharts(
    val nowUrl: String?,
    val ft24Url: String?,
    val ft48Url: String?,
)

/** 気象庁 発生中の台風サマリー */
data class TyphoonInfo(
    val id: String,
    val name: String,
    val pressureHpa: Int? = null,
)

/** レーダー追加レイヤーの最新時刻メタデータ */
data class RadarLayerMeta(
    val lightningTileUrl: String? = null,   // 気象庁 雷ナウキャスト thns (z=6)
    val himawariTileUrl: String? = null,    // 気象庁 衛星ひまわり赤外 B13/TBB (z=5)
    val landRiskTileUrl: String? = null,    // 気象庁 土砂キキクル land (z=6..10)
    val inundRiskTileUrl: String? = null,   // 気象庁 浸水キキクル inund (z=6..10)
    val updatedLabel: String? = null,
)

/** 大気質・PM2.5・黄砂・乾燥/ウイルス・月齢・星空 */
data class AirAndSky(
    val pm25: Double?,
    val pm10: Double?,
    val dust: Double?,       // 黄砂 (μg/m³)
    val usAqi: Int?,
    val moonAge: Double,     // 月齢 0.0 .. 29.53
    val moonLabel: String,
    val moonEmoji: String,
)

data class EnvironmentBundle(
    val charts: WeatherCharts?,
    val typhoons: List<TyphoonInfo>,
    val air: AirAndSky?,
    val radarLayers: RadarLayerMeta?,
    val fetchedAt: Long,
)

object EnvironmentRepository {
    const val TTL_MS = 10 * 60 * 1000L
    const val JMA_TYPHOON_URL = "https://www.jma.go.jp/bosai/map.html#5/30.0/135.0/&elem=root&typhoon=all&contents=typhoon"
    const val JMA_WEATHER_MAP_URL = "https://www.jma.go.jp/bosai/weather_map/"

    private val cache = ConcurrentHashMap<String, EnvironmentBundle>()
    @Volatile private var cachedGlobalCharts: WeatherCharts? = null
    @Volatile private var cachedGlobalTyphoons: List<TyphoonInfo>? = null
    @Volatile private var cachedGlobalLayers: RadarLayerMeta? = null
    @Volatile private var globalFetchedAt: Long = 0L

    private suspend fun getText(url: String): String = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 12_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "SoraKurabe/5.0 (Android)")
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun load(city: City, force: Boolean = false): EnvironmentBundle {
        val now = System.currentTimeMillis()
        if (!force) {
            cache[city.id]?.let { hit ->
                if (now - hit.fetchedAt < TTL_MS) return hit
            }
        }

        return coroutineScope {
            val needGlobal = force || (now - globalFetchedAt > TTL_MS) || cachedGlobalCharts == null
            val chartsJob = async {
                if (!needGlobal && cachedGlobalCharts != null) cachedGlobalCharts
                else runCatching { fetchCharts() }.getOrNull()
            }
            val typhoonJob = async {
                if (!needGlobal && cachedGlobalTyphoons != null) cachedGlobalTyphoons!!
                else runCatching { fetchTyphoons() }.getOrDefault(emptyList())
            }
            val layersJob = async {
                if (!needGlobal && cachedGlobalLayers != null) cachedGlobalLayers
                else runCatching { fetchRadarLayers() }.getOrNull()
            }
            val airJob = async {
                runCatching { fetchAirAndSky(city.lat, city.lon) }.getOrNull()
            }

            val charts = chartsJob.await()
            val typhoons = typhoonJob.await()
            val layers = layersJob.await()
            val air = airJob.await()

            if (needGlobal) {
                cachedGlobalCharts = charts
                cachedGlobalTyphoons = typhoons
                cachedGlobalLayers = layers
                globalFetchedAt = System.currentTimeMillis()
            }

            EnvironmentBundle(
                charts = charts,
                typhoons = typhoons,
                air = air ?: defaultMoonOnly(),
                radarLayers = layers,
                fetchedAt = System.currentTimeMillis(),
            ).also { cache[city.id] = it }
        }
    }

    private suspend fun fetchCharts(): WeatherCharts {
        val root = JSONObject(getText("https://www.jma.go.jp/bosai/weather_map/data/list.json"))
        val near = root.optJSONObject("near") ?: JSONObject()
        fun lastPng(key: String): String? {
            val arr = near.optJSONArray(key) ?: return null
            if (arr.length() == 0) return null
            val name = arr.optString(arr.length() - 1).trim()
            return if (name.isNotEmpty()) "https://www.jma.go.jp/bosai/weather_map/data/png/$name" else null
        }
        return WeatherCharts(
            nowUrl = lastPng("now"),
            ft24Url = lastPng("ft24"),
            ft48Url = lastPng("ft48"),
        )
    }

    private suspend fun fetchTyphoons(): List<TyphoonInfo> {
        val raw = getText("https://www.jma.go.jp/bosai/typhoon/data/targetTc.json").trim()
        if (!raw.startsWith("[")) return emptyList()
        val arr = JSONArray(raw)
        val out = ArrayList<TyphoonInfo>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("typhoonNumber").ifEmpty { o.optString("eventId").ifEmpty { "TC$i" } }
            val name = o.optString("name").ifEmpty { "台風 $id" }
            out += TyphoonInfo(id = id, name = name)
        }
        return out
    }

    private suspend fun fetchRadarLayers(): RadarLayerMeta = coroutineScope {
        val n3Job = async {
            runCatching {
                val arr = JSONArray(getText("https://www.jma.go.jp/bosai/jmatile/data/nowc/targetTimes_N3.json"))
                val first = arr.optJSONObject(0) ?: return@runCatching null
                val bt = first.optString("basetime")
                val vt = first.optString("validtime")
                if (bt.isNotEmpty() && vt.isNotEmpty()) {
                    "https://www.jma.go.jp/bosai/jmatile/data/nowc/$bt/none/$vt/surf/thns/{z}/{x}/{y}.png"
                } else null
            }.getOrNull()
        }
        val himJob = async {
            runCatching {
                val arr = JSONArray(getText("https://www.jma.go.jp/bosai/himawari/data/satimg/targetTimes_fd.json"))
                if (arr.length() == 0) return@runCatching null
                val last = arr.optJSONObject(arr.length() - 1) ?: return@runCatching null
                val bt = last.optString("basetime")
                val vt = last.optString("validtime")
                if (bt.isNotEmpty() && vt.isNotEmpty()) {
                    "https://www.jma.go.jp/bosai/himawari/data/satimg/$bt/fd/$vt/B13/TBB/{z}/{x}/{y}.jpg"
                } else null
            }.getOrNull()
        }
        val riskJob = async {
            runCatching {
                val arr = JSONArray(getText("https://www.jma.go.jp/bosai/jmatile/data/risk/targetTimes.json"))
                val first = arr.optJSONObject(0) ?: return@runCatching null
                val bt = first.optString("basetime")
                val vt = first.optString("validtime")
                val mem = first.optString("member").ifEmpty { "immed0" }
                if (bt.isNotEmpty() && vt.isNotEmpty()) {
                    val land = "https://www.jma.go.jp/bosai/jmatile/data/risk/$bt/$mem/$vt/surf/land/{z}/{x}/{y}.png"
                    val inund = "https://www.jma.go.jp/bosai/jmatile/data/risk/$bt/$mem/$vt/surf/inund/{z}/{x}/{y}.png"
                    land to inund
                } else null
            }.getOrNull()
        }

        val riskPair = riskJob.await()
        RadarLayerMeta(
            lightningTileUrl = n3Job.await(),
            himawariTileUrl = himJob.await(),
            landRiskTileUrl = riskPair?.first,
            inundRiskTileUrl = riskPair?.second,
        )
    }

    private suspend fun fetchAirAndSky(lat: Double, lon: Double): AirAndSky {
        val url = "https://air-quality-api.open-meteo.com/v1/air-quality" +
            "?latitude=${"%.4f".format(java.util.Locale.US, lat)}" +
            "&longitude=${"%.4f".format(java.util.Locale.US, lon)}" +
            "&current=pm2_5,pm10,dust,us_aqi&timezone=Asia/Tokyo&forecast_days=1"
        val root = JSONObject(getText(url))
        val cur = root.optJSONObject("current")
        val pm25 = cur?.optDouble("pm2_5")?.takeIf { !it.isNaN() }
        val pm10 = cur?.optDouble("pm10")?.takeIf { !it.isNaN() }
        val dust = cur?.optDouble("dust")?.takeIf { !it.isNaN() }
        val aqi = cur?.optInt("us_aqi", -1)?.takeIf { it >= 0 }
        val (age, label, emoji) = computeMoonPhase()
        return AirAndSky(
            pm25 = pm25,
            pm10 = pm10,
            dust = dust,
            usAqi = aqi,
            moonAge = age,
            moonLabel = label,
            moonEmoji = emoji,
        )
    }

    private fun defaultMoonOnly(): AirAndSky {
        val (age, label, emoji) = computeMoonPhase()
        return AirAndSky(null, null, null, null, age, label, emoji)
    }

    /** 基準新月（2000-01-06 18:14 UTC）からの朔望月（29.53058867日）で月齢を算出 */
    fun computeMoonPhase(date: LocalDate = LocalDate.now(JST)): Triple<Double, String, String> {
        val refEpochSec = 947_182_440.0 // 2000-01-06T18:14:00Z
        val targetSec = date.atTime(12, 0).toEpochSecond(ZoneOffset.ofHours(9)).toDouble()
        val synodic = 29.53058867
        val days = (targetSec - refEpochSec) / 86400.0
        var age = days - floor(days / synodic) * synodic
        if (age < 0) age += synodic
        val (label, emoji) = when {
            age < 1.5 || age >= 28.2 -> "新月" to "🌑"
            age < 6.0 -> "三日月" to "🌒"
            age < 8.8 -> "上弦の月" to "🌓"
            age < 13.5 -> "十三夜・満ちゆく月" to "🌔"
            age < 16.2 -> "満月" to "🌕"
            age < 21.0 -> "十六夜・欠けゆく月" to "🌖"
            age < 23.8 -> "下弦の月" to "🌗"
            else -> "有明の月" to "🌘"
        }
        return Triple((age * 10.0).roundToInt() / 10.0, label, emoji)
    }

    /** 気温(℃)と相対湿度(%)から絶対湿度(g/m³)を計算し、乾燥・ウイルス警戒レベルを返す */
    fun drynessAdvice(tempC: Double?, humidityPct: Double?): Pair<String, String>? {
        if (tempC == null || humidityPct == null) return null
        val es = 6.1078 * exp(17.27 * tempC / (tempC + 237.3))
        val ah = 216.7 * (es * (humidityPct / 100.0)) / (tempC + 273.15)
        val ahStr = "${(ah * 10).roundToInt() / 10.0}g/m³"
        return when {
            ah < 7.0 -> "厳重警戒" to "非常に乾燥（$ahStr）加湿必須"
            ah < 11.0 -> "警戒" to "乾燥ぎみ（$ahStr）うがい・加湿"
            else -> "ほぼ安心" to "適度な湿度（$ahStr）"
        }
    }

    /** 天気テキスト・月齢から今夜の星空指数（0〜100）を算出 */
    fun starlightScore(weatherText: String?, moonAge: Double): Pair<Int, String> {
        val w = weatherText.orEmpty()
        val skyBase = when {
            w.contains("雨") || w.contains("雪") || w.contains("雷") -> 10
            w.contains("曇") && !w.contains("晴") -> 30
            w.contains("晴") && w.contains("曇") -> 65
            w.contains("晴") -> 95
            else -> 50
        }
        // 満月付近は月明かりで星がやや見えにくい
        val moonPenalty = (kotlin.math.sin(moonAge / 29.53 * Math.PI) * 15.0).roundToInt()
        val score = (skyBase - moonPenalty).coerceIn(5, 100)
        val label = when {
            score >= 80 -> "満天の星"
            score >= 55 -> "星が見える"
            score >= 30 -> "雲の合間"
            else -> "見えにくい"
        }
        return score to label
    }
}
