package app.sorakurabe.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class AiScoreRow(
    val sourceId: String,
    val label: String,
    val sampleDays: Int,
    val tmaxDays: Int = 0,
    val tminDays: Int = 0,
    val rainDays: Int = 0,
    val maeTmax: Double?,
    val maeTmin: Double?,
    val rainHitRate: Double?,
    val brierScore: Double?,
)

data class AiScoreboard(
    val cityName: String,
    val days: Int,
    val rankingMode: String,
    val liveSampleDays: Int,
    val trainSamples: Int,
    val totalObsDays: Int,
    val domesticLoggedDays: Int,
    val ranking: List<AiScoreRow>,
    val liveRanking: List<AiScoreRow>,
    val backtestRanking: List<AiScoreRow>,
)

data class AiFullPayload(
    val enabled: Boolean,
    val legalNotice: String,
    val generatedAt: String,
    val nearestCityName: String,
    val stationId: String,
    val distanceKm: Double,
    val stage: String,
    val confidence: String,
    val predTmaxErr: Double?,
    val predTminErr: Double?,
    val weightsTmax: Map<String, Double>,
    val weightsTmin: Map<String, Double>,
    val weightsRain: Map<String, Double>,
    val overview: Overview,
    val hourly: Hourly,
    val weekly: List<WeekDay>,
    val scoreboard: AiScoreboard,
    val fetchedAt: Long,
    val cached: Boolean,
)

/**
 * 独自アンサンブル予報エンジン（GCP sorakurabe-ai /api/ai-full）の取得・キャッシュ。
 * overview / hourly / weekly / AI根拠・30日成績表を 1 リクエストで一括取得し、5分間キャッシュする。
 */
object SoraKurabeAIRepository {
    private const val BASE_URL = "https://34-104-197-20.sslip.io/weather/api/ai-full"
    private const val TTL_MS = 5 * 60 * 1000L

    private val cache = ConcurrentHashMap<String, AiFullPayload>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    fun cachedFor(city: City): AiFullPayload? = cache[cacheKey(city)]

    private fun cacheKey(city: City): String =
        String.format(Locale.US, "%s|%.2f,%.2f", LocalDate.now(JST).toString(), city.lat, city.lon)

    suspend fun load(city: City, force: Boolean = false): AiFullPayload {
        val key = cacheKey(city)
        return locks.getOrPut(key) { Mutex() }.withLock {
            if (!force) {
                cache[key]?.let {
                    if (System.currentTimeMillis() - it.fetchedAt < TTL_MS) {
                        return@withLock it.copy(cached = true)
                    }
                }
            }
            val url = String.format(Locale.US, "%s?lat=%.4f&lon=%.4f", BASE_URL, city.lat, city.lon)
            val jsonStr = download(url)
            val parsed = parse(jsonStr)
            cache[key] = parsed
            parsed
        }
    }

    private suspend fun download(url: String): String = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("AI HTTP $code")
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(raw: String): AiFullPayload {
        val root = JSONObject(raw)
        val enabled = root.optBoolean("enabled", false)
        if (!enabled) {
            return AiFullPayload(
                enabled = false,
                legalNotice = "",
                generatedAt = "",
                nearestCityName = "",
                stationId = "",
                distanceKm = 0.0,
                stage = "v1",
                confidence = "medium",
                predTmaxErr = null,
                predTminErr = null,
                weightsTmax = emptyMap(),
                weightsTmin = emptyMap(),
                weightsRain = emptyMap(),
                overview = Overview(null, null, emptyList()),
                hourly = Hourly(null, emptyList(), 1),
                weekly = emptyList(),
                scoreboard = AiScoreboard("", 30, "backtest", 0, 0, 0, 0, emptyList(), emptyList(), emptyList()),
                fetchedAt = System.currentTimeMillis(),
                cached = false,
            )
        }

        val nearest = root.optJSONObject("nearestCity")
        val weights = root.optJSONObject("weights")

        // Overview
        val ovObj = root.optJSONObject("overview")
        val curObj = ovObj?.optJSONObject("current")
        val current = curObj?.let {
            Current(
                temp = it.optDoubleOrNull("temp"),
                humidity = it.optDoubleOrNull("humidity"),
                pressure = it.optDoubleOrNull("pressure"),
                wind = it.optDoubleOrNull("wind"),
                weather = it.optString("weather").ifEmpty { null },
            )
        }
        val daysArr = ovObj?.optJSONArray("days") ?: JSONArray()
        val days = buildList {
            for (i in 0 until daysArr.length()) {
                val d = daysArr.getJSONObject(i)
                val pArr = d.optJSONArray("precip") ?: JSONArray()
                val precip = buildList {
                    for (j in 0 until pArr.length()) {
                        add(if (pArr.isNull(j)) null else pArr.optInt(j))
                    }
                }
                val lArr = d.optJSONArray("precipLabels") ?: JSONArray()
                val labels = buildList {
                    for (j in 0 until lArr.length()) add(lArr.optString(j))
                }
                val wx = if (d.isNull("weather")) "" else d.optString("weather", "")
                add(
                    DayForecast(
                        label = d.optString("label", if (i == 0) "今日" else "明日"),
                        date = runCatching { LocalDate.parse(d.optString("date")) }.getOrNull(),
                        weather = wx,
                        high = d.optIntOrNull("high"),
                        low = d.optIntOrNull("low"),
                        precip = precip,
                        precipLabels = labels,
                        wind = if (d.isNull("wind")) null else d.optString("wind").ifEmpty { null },
                    )
                )
            }
        }
        val overview = Overview(
            location = ovObj?.optString("location")?.ifEmpty { null },
            current = current,
            days = days,
        )

        // Hourly
        val hrObj = root.optJSONObject("hourly")
        val ptsArr = hrObj?.optJSONArray("points") ?: JSONArray()
        val points = buildList {
            for (i in 0 until ptsArr.length()) {
                val p = ptsArr.getJSONObject(i)
                val dt = runCatching { LocalDateTime.parse(p.optString("time")) }.getOrNull() ?: continue
                val wx = if (p.isNull("weather")) "" else p.optString("weather", "")
                add(
                    HourPoint(
                        time = dt,
                        weather = wx,
                        temp = p.optDoubleOrNull("temp"),
                        rainMm = p.optDoubleOrNull("rainMm"),
                        pop = p.optIntOrNull("pop"),
                        wind = p.optDoubleOrNull("wind"),
                        windDir = if (p.isNull("windDir")) null else p.optString("windDir").ifEmpty { null },
                        humidity = p.optIntOrNull("humidity"),
                    )
                )
            }
        }
        val hourly = Hourly(
            location = hrObj?.optString("location")?.ifEmpty { null },
            points = points,
            stepHours = hrObj?.optInt("stepHours", 1) ?: 1,
        )

        // Weekly
        val wkArr = root.optJSONArray("weekly") ?: JSONArray()
        val weekly = buildList {
            for (i in 0 until wkArr.length()) {
                val w = wkArr.getJSONObject(i)
                val dt = runCatching { LocalDate.parse(w.optString("date")) }.getOrNull() ?: continue
                val wx = if (w.isNull("weather")) "" else w.optString("weather", "")
                add(
                    WeekDay(
                        date = dt,
                        weather = wx,
                        high = w.optIntOrNull("high"),
                        low = w.optIntOrNull("low"),
                        pop = w.optIntOrNull("pop"),
                    )
                )
            }
        }

        // Scoreboard
        val sbObj = root.optJSONObject("scoreboard")
        fun parseRows(arr: JSONArray?): List<AiScoreRow> = buildList {
            if (arr == null) return@buildList
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                add(
                    AiScoreRow(
                        sourceId = r.optString("sourceId"),
                        label = r.optString("label"),
                        sampleDays = r.optInt("sampleDays"),
                        tmaxDays = r.optInt("tmaxDays", r.optInt("sampleDays")),
                        tminDays = r.optInt("tminDays", r.optInt("sampleDays")),
                        rainDays = r.optInt("rainDays", r.optInt("sampleDays")),
                        maeTmax = r.optDoubleOrNull("maeTmax"),
                        maeTmin = r.optDoubleOrNull("maeTmin"),
                        rainHitRate = r.optDoubleOrNull("rainHitRate"),
                        brierScore = r.optDoubleOrNull("brierScore"),
                    )
                )
            }
        }
        val ranking = parseRows(sbObj?.optJSONArray("ranking"))
        val liveRanking = parseRows(sbObj?.optJSONArray("liveRanking"))
        val backtestRanking = parseRows(sbObj?.optJSONArray("backtestRanking"))
        val scoreboard = AiScoreboard(
            cityName = sbObj?.optString("cityName").orEmpty(),
            days = sbObj?.optInt("days", 30) ?: 30,
            rankingMode = sbObj?.optString("rankingMode", "backtest") ?: "backtest",
            liveSampleDays = sbObj?.optInt("liveSampleDays", 0) ?: 0,
            trainSamples = sbObj?.optInt("trainSamples", root.optInt("trainSamples", 0)) ?: 0,
            totalObsDays = sbObj?.optInt("totalObsDays", 0) ?: 0,
            domesticLoggedDays = sbObj?.optInt("domesticLoggedDays", 0) ?: 0,
            ranking = ranking,
            liveRanking = liveRanking,
            backtestRanking = backtestRanking,
        )

        return AiFullPayload(
            enabled = true,
            legalNotice = root.optString("legalNotice"),
            generatedAt = root.optString("generatedAt"),
            nearestCityName = nearest?.optString("name").orEmpty(),
            stationId = nearest?.optString("stationId").orEmpty(),
            distanceKm = nearest?.optDouble("distanceKm", 0.0) ?: 0.0,
            stage = root.optString("stage", "v1"),
            confidence = root.optString("confidence", "medium"),
            predTmaxErr = root.optDoubleOrNull("predTmaxErr"),
            predTminErr = root.optDoubleOrNull("predTminErr"),
            weightsTmax = weights?.optJSONObject("tmax")?.toDoubleMap().orEmpty(),
            weightsTmin = weights?.optJSONObject("tmin")?.toDoubleMap().orEmpty(),
            weightsRain = weights?.optJSONObject("rain")?.toDoubleMap().orEmpty(),
            overview = overview,
            hourly = hourly,
            weekly = weekly,
            scoreboard = scoreboard,
            fetchedAt = System.currentTimeMillis(),
            cached = false,
        )
    }

    private fun JSONObject.optDoubleOrNull(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val v = optDouble(key, Double.NaN)
        return if (v.isNaN()) null else v
    }

    private fun JSONObject.optIntOrNull(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        val v = optDouble(key, Double.NaN)
        return if (v.isNaN()) null else kotlin.math.round(v).toInt()
    }

    private fun JSONObject.toDoubleMap(): Map<String, Double> = buildMap {
        val it = keys()
        while (it.hasNext()) {
            val k = it.next()
            val v = optDouble(k, Double.NaN)
            if (!v.isNaN()) put(k, v)
        }
    }
}
