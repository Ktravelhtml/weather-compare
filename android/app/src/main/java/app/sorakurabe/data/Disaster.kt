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
)

data class PrefWarning(
    val areaName: String,
    val alerts: List<Alert>,
    val maxLevel: Int,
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
            out += QuakeItem(
                id = eid.ifEmpty { "$i" },
                timeText = timeText,
                epicenter = epi.ifEmpty { "震源調査中" },
                maxIntensity = maxi.ifEmpty { "—" },
                magnitude = mag,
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
            PrefWarning(areaName = name, alerts = sorted, maxLevel = sorted.firstOrNull()?.level ?: 2)
        }.sortedWith(compareByDescending<PrefWarning> { it.maxLevel }.thenByDescending { it.alerts.size })
    }
}
