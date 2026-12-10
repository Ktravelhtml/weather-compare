package app.sorakurabe.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime

data class QuakeItem(
    val id: String,
    val timeText: String,
    val epicenter: String,
    val maxIntensity: String,
    val magnitude: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val depthKm: Int? = null,
)

data class PrefWarning(
    val areaName: String,
    val alerts: List<Alert>,
    val maxLevel: Int,
    val lat: Double? = null,
    val lon: Double? = null,
)

data class DisasterBundle(
    val quakes: List<QuakeItem>,
    val warnings: List<PrefWarning>,
    val fetchedAt: Long,
)

object DisasterRepository {
    const val TTL_MS = 5 * 60 * 1000L
    const val YAHOO_QUAKE_URL = "https://typhoon.yahoo.co.jp/weather/jp/earthquake/list/"
    const val YAHOO_WARN_URL = "https://typhoon.yahoo.co.jp/weather/jp/warn/"

    private val mutex = Mutex()
    private var cached: DisasterBundle? = null
    private var areaJsonCache: JSONObject? = null

    private suspend fun getText(url: String): String = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "SoraKurabe/4.7 (Android)")
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun load(force: Boolean = false): DisasterBundle = mutex.withLock {
        val now = System.currentTimeMillis()
        cached?.let { hit ->
            if (!force && now - hit.fetchedAt < TTL_MS) return@withLock hit
        }

        val (quakes, warnings) = coroutineScope {
            val qJob = async { runCatching { fetchQuakes() }.getOrDefault(emptyList()) }
            val wJob = async { runCatching { fetchWarnings() }.getOrDefault(emptyList()) }
            qJob.await() to wJob.await()
        }

        val bundle = DisasterBundle(quakes = quakes, warnings = warnings, fetchedAt = System.currentTimeMillis())
        cached = bundle
        bundle
    }

    private val codRx = Regex("""([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)(?:-(\d+))?""")

    private val regionCoords: List<Pair<String, Pair<Double, Double>>> = listOf(
        "宗谷" to (45.41 to 141.67), "上川" to (43.77 to 142.36), "網走" to (44.02 to 144.27),
        "十勝" to (42.92 to 143.20), "釧路" to (42.98 to 144.38), "胆振" to (42.32 to 140.97),
        "石狩" to (43.06 to 141.35), "渡島" to (41.77 to 140.73), "北海道" to (43.06 to 141.35),
        "青森" to (40.82 to 140.74), "岩手" to (39.70 to 141.15), "宮城" to (38.27 to 140.87),
        "秋田" to (39.72 to 140.10), "山形" to (38.24 to 140.36), "福島" to (37.75 to 140.47),
        "茨城" to (36.34 to 140.45), "栃木" to (36.57 to 139.88), "群馬" to (36.39 to 139.06),
        "埼玉" to (35.86 to 139.65), "千葉" to (35.61 to 140.12), "東京" to (35.69 to 139.69),
        "神奈川" to (35.45 to 139.64), "新潟" to (37.90 to 139.02), "富山" to (36.70 to 137.21),
        "石川" to (36.59 to 136.63), "福井" to (36.07 to 136.22), "山梨" to (35.66 to 138.57),
        "長野" to (36.65 to 138.18), "岐阜" to (35.39 to 136.72), "静岡" to (34.98 to 138.38),
        "愛知" to (35.18 to 136.91), "三重" to (34.73 to 136.51), "滋賀" to (35.00 to 135.87),
        "京都" to (35.02 to 135.76), "大阪" to (34.69 to 135.52), "兵庫" to (34.69 to 135.18),
        "奈良" to (34.69 to 135.83), "和歌山" to (34.23 to 135.17), "鳥取" to (35.50 to 134.24),
        "島根" to (35.47 to 133.05), "岡山" to (34.66 to 133.93), "広島" to (34.40 to 132.46),
        "山口" to (34.19 to 131.47), "徳島" to (34.07 to 134.56), "香川" to (34.34 to 134.04),
        "愛媛" to (33.84 to 132.77), "高知" to (33.56 to 133.53), "福岡" to (33.61 to 130.42),
        "佐賀" to (33.25 to 130.30), "長崎" to (32.74 to 129.87), "熊本" to (32.79 to 130.74),
        "大分" to (33.24 to 131.61), "宮崎" to (31.91 to 131.42), "鹿児島" to (31.56 to 130.56),
        "奄美" to (28.38 to 129.49), "沖縄" to (26.21 to 127.68), "大東島" to (25.83 to 131.23),
        "宮古" to (24.81 to 125.28), "八重山" to (24.34 to 124.16),
    )

    private fun coordForArea(name: String): Pair<Double, Double>? =
        regionCoords.firstOrNull { name.contains(it.first) }?.second

    private suspend fun fetchQuakes(): List<QuakeItem> {
        val arr = JSONArray(getText("https://www.jma.go.jp/bosai/quake/data/list.json"))
        val out = mutableListOf<QuakeItem>()
        val seen = HashSet<String>()
        for (i in 0 until minOf(arr.length(), 40)) {
            val o = arr.optJSONObject(i) ?: continue
            val eid = o.optString("eid").ifEmpty { o.optString("ctt") }
            if (eid.isNotEmpty() && !seen.add(eid)) continue
            val epi = o.optString("anm").trim()
            val maxi = o.optString("maxi").trim()
            if (epi.isEmpty() && maxi.isEmpty()) continue
            val mag = o.optString("mag").trim().ifEmpty { "—" }
            val atRaw = o.optString("at")
            val timeText = runCatching {
                val d = OffsetDateTime.parse(atRaw)
                "${d.monthValue}/${d.dayOfMonth} ${d.hour}:${d.minute.toString().padStart(2, '0')}"
            }.getOrDefault(atRaw.take(16))
            val cod = o.optString("cod")
            val cm = codRx.find(cod)
            val lat = cm?.groupValues?.get(1)?.toDoubleOrNull()
            val lon = cm?.groupValues?.get(2)?.toDoubleOrNull()
            val depthKm = cm?.groupValues?.get(3)?.toIntOrNull()?.let { it / 1000 }
            out += QuakeItem(
                id = eid.ifEmpty { "$i" },
                timeText = timeText,
                epicenter = epi.ifEmpty { "震源調査中" },
                maxIntensity = maxi.ifEmpty { "—" },
                magnitude = mag,
                lat = lat,
                lon = lon,
                depthKm = depthKm,
            )
            if (out.size >= 12) break
        }
        return out
    }

    private suspend fun fetchWarnings(): List<PrefWarning> {
        val area = areaJsonCache ?: JSONObject(getText("https://www.jma.go.jp/bosai/common/const/area.json")).also {
            areaJsonCache = it
        }
        val c10 = area.optJSONObject("class10s") ?: JSONObject()
        val offices = area.optJSONObject("offices") ?: JSONObject()
        val arr = JSONArray(getText("https://www.jma.go.jp/bosai/warning/data/warning/map.json"))

        val byArea = LinkedHashMap<String, LinkedHashSet<Alert>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val types = o.optJSONArray("areaTypes") ?: continue
            val areas = types.optJSONObject(0)?.optJSONArray("areas") ?: continue
            for (j in 0 until areas.length()) {
                val a = areas.optJSONObject(j) ?: continue
                val areaCode = a.optString("code")
                val parent = c10.optJSONObject(areaCode)?.optString("parent").orEmpty()
                val name = offices.optJSONObject(parent)?.optString("name").orEmpty()
                    .ifEmpty { c10.optJSONObject(areaCode)?.optString("name").orEmpty() }
                    .ifEmpty { continue }
                val ws = a.optJSONArray("warnings") ?: continue
                for (k in 0 until ws.length()) {
                    val w = ws.optJSONObject(k) ?: continue
                    val status = w.optString("status")
                    if (status.isEmpty() || status == "解除" || status == "発表警報・注意報はなし") continue
                    val alert = AlertCodes.of(w.optString("code")) ?: continue
                    byArea.getOrPut(name) { LinkedHashSet() }.add(alert)
                }
            }
        }

        return byArea.entries.map { (name, set) ->
            val sorted = set.sortedByDescending { it.level }
            val coord = coordForArea(name)
            PrefWarning(
                areaName = name,
                alerts = sorted,
                maxLevel = sorted.firstOrNull()?.level ?: 2,
                lat = coord?.first,
                lon = coord?.second,
            )
        }.sortedWith(compareByDescending<PrefWarning> { it.maxLevel }.thenByDescending { it.alerts.size })
    }
}
