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
import kotlin.math.abs

data class QuakeItem(
    val id: String,
    val timeText: String,
    val epicenter: String,
    val maxIntensity: String,
    val magnitude: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val depthKm: Int? = null,
    val jsonFile: String? = null,
)

data class QuakeCityIntensity(
    val name: String,
    val maxInt: String,
)

data class QuakePrefIntensity(
    val prefName: String,
    val maxInt: String,
    val cities: List<QuakeCityIntensity>,
)

data class QuakeDetail(
    val tsunamiText: String?,
    val areaIntensities: Map<String, String>, // class10s code -> maxInt ("1".."7")
    val prefIntensities: List<QuakePrefIntensity>,
)

data class Class10Warning(
    val code: String,
    val areaName: String,
    val prefName: String,
    val alerts: List<Alert>,
    val maxLevel: Int,
)

data class PrefWarning(
    val areaName: String,
    val alerts: List<Alert>,
    val maxLevel: Int,
    val lat: Double? = null,
    val lon: Double? = null,
    val class10Codes: List<String> = emptyList(),
)

/** 気象庁公式 class10s GeoJSON の1区域（全国153区域・簡略化済み） */
data class JmaRegionPoly(
    val code: String,
    val name: String,
    /** 各ポリゴンの外周リング。頂点は (lat, lon) */
    val rings: List<List<Pair<Double, Double>>>,
    val centerLat: Double,
    val centerLon: Double,
)

data class TsunamiItem(
    val id: String,
    val title: String,
    val status: String,
    val epicenter: String,
    val magnitude: String,
    val timeText: String,
    val kinds: List<String>,
    val level: Int,       // 4=大津波警報, 3=津波警報, 2=津波注意報, 1=津波予報, 0=解除
    val isActive: Boolean,
)

data class DisasterBundle(
    val quakes: List<QuakeItem>,
    val warnings: List<PrefWarning>,
    val warningsByClass10: Map<String, Class10Warning> = emptyMap(),
    val tsunamis: List<TsunamiItem> = emptyList(),
    val fetchedAt: Long,
)

object DisasterRepository {
    const val TTL_MS = 5 * 60 * 1000L
    const val YAHOO_QUAKE_URL = "https://typhoon.yahoo.co.jp/weather/jp/earthquake/list/"
    const val YAHOO_WARN_URL = "https://typhoon.yahoo.co.jp/weather/jp/warn/"
    const val JMA_WARN_MAP_URL = "https://www.jma.go.jp/bosai/map.html#5/36.0/137.5/&elem=all&contents=warning"

    private val mutex = Mutex()
    private var cached: DisasterBundle? = null
    private var areaJsonCache: JSONObject? = null
    private var geoJsonCache: List<JmaRegionPoly>? = null
    private val quakeDetailCache = HashMap<String, QuakeDetail>()

    private suspend fun getText(url: String): String = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "SoraKurabe/4.9 (Android)")
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun getAreaJson(): JSONObject {
        areaJsonCache?.let { return it }
        return JSONObject(getText("https://www.jma.go.jp/bosai/common/const/area.json")).also {
            areaJsonCache = it
        }
    }

    /** 気象庁公式 class10s.json（289KB・全国153区域のポリゴン）を取得してキャッシュ */
    suspend fun loadRegionPolygons(): List<JmaRegionPoly> {
        geoJsonCache?.let { return it }
        return withContext(Dispatchers.Default) {
            val raw = getText("https://www.jma.go.jp/bosai/common/const/geojson/class10s.json")
            val root = JSONObject(raw)
            val features = root.optJSONArray("features") ?: JSONArray()
            val result = ArrayList<JmaRegionPoly>(features.length())
            for (i in 0 until features.length()) {
                val f = features.optJSONObject(i) ?: continue
                val props = f.optJSONObject("properties") ?: continue
                val code = props.optString("code")
                val name = props.optString("name")
                val geom = f.optJSONObject("geometry") ?: continue
                val type = geom.optString("type")
                val coords = geom.optJSONArray("coordinates") ?: continue

                val rings = ArrayList<List<Pair<Double, Double>>>()
                var minLat = Double.MAX_VALUE
                var maxLat = -Double.MAX_VALUE
                var minLon = Double.MAX_VALUE
                var maxLon = -Double.MAX_VALUE

                fun toMx(lon: Double): Float = ((lon + 180.0) / 360.0).toFloat()
                fun toMy(lat: Double): Float {
                    val rad = Math.toRadians(lat.coerceIn(-85.0, 85.0))
                    return ((1.0 - kotlin.math.ln(kotlin.math.tan(rad) + 1.0 / kotlin.math.cos(rad)) / Math.PI) / 2.0).toFloat()
                }

                fun parseRing(ringArr: JSONArray) {
                    val pts = ArrayList<Pair<Double, Double>>(ringArr.length())
                    var prevMx = Float.NaN
                    var prevMy = Float.NaN
                    // 描画負荷を下げるため、0.00018（約7km未満の微小頂点）を間引きつつ輪郭精度を保持
                    val minDistSq = 0.00018f * 0.00018f
                    for (k in 0 until ringArr.length()) {
                        val pt = ringArr.optJSONArray(k) ?: continue
                        val lon = pt.optDouble(0, Double.NaN)
                        val lat = pt.optDouble(1, Double.NaN)
                        if (lon.isNaN() || lat.isNaN()) continue
                        if (lat < minLat) minLat = lat
                        if (lat > maxLat) maxLat = lat
                        if (lon < minLon) minLon = lon
                        if (lon > maxLon) maxLon = lon
                        val mx = toMx(lon)
                        val my = toMy(lat)
                        if (!prevMx.isNaN() && k < ringArr.length() - 1) {
                            val dx = mx - prevMx
                            val dy = my - prevMy
                            if (dx * dx + dy * dy < minDistSq) continue
                        }
                        pts.add(lat to lon)
                        prevMx = mx
                        prevMy = my
                    }
                    if (pts.size >= 3) rings.add(pts)
                }

                if (type == "MultiPolygon") {
                    for (p in 0 until coords.length()) {
                        val poly = coords.optJSONArray(p) ?: continue
                        val outer = poly.optJSONArray(0) ?: continue
                        parseRing(outer)
                    }
                } else if (type == "Polygon") {
                    val outer = coords.optJSONArray(0)
                    if (outer != null) parseRing(outer)
                }

                if (rings.isNotEmpty() && minLat < maxLat) {
                    val cLat = (minLat + maxLat) / 2.0
                    val cLon = (minLon + maxLon) / 2.0
                    result.add(
                        JmaRegionPoly(
                            code = code,
                            name = name,
                            rings = rings,
                            centerLat = cLat,
                            centerLon = cLon,
                        )
                    )
                }
            }
            geoJsonCache = result
            result
        }
    }

    suspend fun load(force: Boolean = false): DisasterBundle = mutex.withLock {
        val now = System.currentTimeMillis()
        cached?.let { hit ->
            if (!force && now - hit.fetchedAt < TTL_MS) return@withLock hit
        }

        val (quakes, warnPair, tsunamis) = coroutineScope {
            val qJob = async { runCatching { fetchQuakes() }.getOrDefault(emptyList()) }
            val wJob = async { runCatching { fetchWarnings() }.getOrDefault(emptyList<PrefWarning>() to emptyMap<String, Class10Warning>()) }
            val tJob = async { runCatching { fetchTsunamis() }.getOrDefault(emptyList()) }
            Triple(qJob.await(), wJob.await(), tJob.await())
        }

        val bundle = DisasterBundle(
            quakes = quakes,
            warnings = warnPair.first,
            warningsByClass10 = warnPair.second,
            tsunamis = tsunamis,
            fetchedAt = System.currentTimeMillis(),
        )
        cached = bundle
        bundle
    }

    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val sinLat = kotlin.math.sin(dLat / 2.0)
        val sinLon = kotlin.math.sin(dLon / 2.0)
        val a = sinLat * sinLat + kotlin.math.cos(Math.toRadians(lat1)) * kotlin.math.cos(Math.toRadians(lat2)) * sinLon * sinLon
        return kotlin.math.round(r * 2.0 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt((1.0 - a).coerceAtLeast(0.0)))).toInt()
    }

    /** 気象庁の個別地震詳細JSONを取得し、class10s単位の震度マップと市区町村別震度を生成 */
    suspend fun loadQuakeDetail(jsonFile: String): QuakeDetail? {
        quakeDetailCache[jsonFile]?.let { return it }
        return runCatching {
            val area = getAreaJson()
            val c20 = area.optJSONObject("class20s") ?: JSONObject()
            val c15 = area.optJSONObject("class15s") ?: JSONObject()
            val c10 = area.optJSONObject("class10s") ?: JSONObject()

            val root = JSONObject(getText("https://www.jma.go.jp/bosai/quake/data/$jsonFile"))
            val body = root.optJSONObject("Body") ?: return null
            val tsunami = body.optJSONObject("Comments")
                ?.optJSONObject("ForecastComment")
                ?.optString("Text")
                ?.trim()
                ?.ifEmpty { null }

            val obs = body.optJSONObject("Intensity")?.optJSONObject("Observation")
            val prefsArr = obs?.optJSONArray("Pref") ?: JSONArray()

            val areaMax = HashMap<String, String>()
            val prefList = ArrayList<QuakePrefIntensity>()

            fun updateMax(code: String, intensity: String) {
                val prev = areaMax[code]
                if (prev == null || intensityRank(intensity) > intensityRank(prev)) {
                    areaMax[code] = intensity
                }
            }

            // class10s の名前→コード引き（フォールバック用）
            val nameToC10 = HashMap<String, String>()
            val c10Keys = c10.keys()
            while (c10Keys.hasNext()) {
                val k = c10Keys.next()
                val n = c10.optJSONObject(k)?.optString("name").orEmpty()
                if (n.isNotEmpty()) nameToC10[n] = k
            }

            for (i in 0 until prefsArr.length()) {
                val pObj = prefsArr.optJSONObject(i) ?: continue
                val prefName = pObj.optString("Name")
                val prefMax = pObj.optString("MaxInt")
                val areasArr = pObj.optJSONArray("Area") ?: JSONArray()
                val citiesOut = ArrayList<QuakeCityIntensity>()

                for (j in 0 until areasArr.length()) {
                    val aObj = areasArr.optJSONObject(j) ?: continue
                    val areaName = aObj.optString("Name")
                    val areaInt = aObj.optString("MaxInt")
                    val citiesArr = aObj.optJSONArray("City") ?: JSONArray()
                    var matchedAnyC10 = false

                    for (k in 0 until citiesArr.length()) {
                        val ciObj = citiesArr.optJSONObject(k) ?: continue
                        val ciName = ciObj.optString("Name")
                        val ciCode = ciObj.optString("Code")
                        val ciInt = ciObj.optString("MaxInt").ifEmpty { areaInt }
                        if (ciName.isNotEmpty()) {
                            citiesOut.add(QuakeCityIntensity(ciName, ciInt))
                        }
                        // class20s -> class15s -> class10s
                        val p15 = c20.optJSONObject(ciCode)?.optString("parent").orEmpty()
                        val p10 = c15.optJSONObject(p15)?.optString("parent").orEmpty()
                        if (p10.isNotEmpty()) {
                            updateMax(p10, ciInt)
                            matchedAnyC10 = true
                        }
                    }

                    if (!matchedAnyC10 && areaName.isNotEmpty()) {
                        nameToC10.entries.firstOrNull { (kName, _) ->
                            areaName.contains(kName.removeSuffix("地方")) || kName.contains(areaName)
                        }?.let { (_, code) -> updateMax(code, areaInt) }
                    }
                }

                if (prefName.isNotEmpty()) {
                    prefList.add(
                        QuakePrefIntensity(
                            prefName = prefName,
                            maxInt = prefMax,
                            cities = citiesOut.sortedByDescending { intensityRank(it.maxInt) },
                        )
                    )
                }
            }

            QuakeDetail(
                tsunamiText = tsunami,
                areaIntensities = areaMax,
                prefIntensities = prefList.sortedByDescending { intensityRank(it.maxInt) },
            ).also { quakeDetailCache[jsonFile] = it }
        }.getOrNull()
    }

    fun intensityRank(s: String): Int = when (s) {
        "7" -> 9
        "6+", "6強" -> 8
        "6-", "6弱" -> 7
        "5+", "5強" -> 6
        "5-", "5弱" -> 5
        "4" -> 4
        "3" -> 3
        "2" -> 2
        "1" -> 1
        else -> 0
    }

    fun formatIntensityLabel(s: String): String = when (s) {
        "5-" -> "5弱"
        "5+" -> "5強"
        "6-" -> "6弱"
        "6+" -> "6強"
        else -> s
    }

    private val codRx = Regex("""([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)(?:([+-]\d+))?""")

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
            val depthKm = cm?.groupValues?.get(3)?.toIntOrNull()?.let { abs(it) / 1000 }
            val jsonFile = o.optString("json").trim().ifEmpty { null }
            out += QuakeItem(
                id = eid.ifEmpty { "$i" },
                timeText = timeText,
                epicenter = epi.ifEmpty { "震源調査中" },
                maxIntensity = formatIntensityLabel(maxi.ifEmpty { "—" }),
                magnitude = mag,
                lat = lat,
                lon = lon,
                depthKm = depthKm,
                jsonFile = jsonFile,
            )
            if (out.size >= 15) break
        }
        return out
    }

    private suspend fun fetchWarnings(): Pair<List<PrefWarning>, Map<String, Class10Warning>> {
        val area = getAreaJson()
        val c10 = area.optJSONObject("class10s") ?: JSONObject()
        val offices = area.optJSONObject("offices") ?: JSONObject()
        val arr = JSONArray(getText("https://www.jma.go.jp/bosai/warning/data/warning/map.json"))

        val byPref = LinkedHashMap<String, LinkedHashSet<Alert>>()
        val prefCodes = LinkedHashMap<String, LinkedHashSet<String>>()
        val byC10 = LinkedHashMap<String, Pair<Pair<String, String>, LinkedHashSet<Alert>>>()

        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val types = o.optJSONArray("areaTypes") ?: continue
            val areas = types.optJSONObject(0)?.optJSONArray("areas") ?: continue
            for (j in 0 until areas.length()) {
                val a = areas.optJSONObject(j) ?: continue
                val areaCode = a.optString("code")
                val c10Obj = c10.optJSONObject(areaCode)
                val areaName = c10Obj?.optString("name").orEmpty()
                val parent = c10Obj?.optString("parent").orEmpty()
                val prefName = offices.optJSONObject(parent)?.optString("name").orEmpty()
                    .ifEmpty { areaName }
                    .ifEmpty { continue }
                val ws = a.optJSONArray("warnings") ?: continue
                for (k in 0 until ws.length()) {
                    val w = ws.optJSONObject(k) ?: continue
                    val status = w.optString("status")
                    if (status.isEmpty() || status == "解除" || status == "発表警報・注意報はなし") continue
                    val alert = AlertCodes.of(w.optString("code")) ?: continue
                    byPref.getOrPut(prefName) { LinkedHashSet() }.add(alert)
                    prefCodes.getOrPut(prefName) { LinkedHashSet() }.add(areaCode)
                    byC10.getOrPut(areaCode) { (areaName.ifEmpty { prefName } to prefName) to LinkedHashSet() }.second.add(alert)
                }
            }
        }

        val c10Map = byC10.mapValues { (code, pair) ->
            val sorted = pair.second.sortedByDescending { it.level }
            Class10Warning(
                code = code,
                areaName = pair.first.first,
                prefName = pair.first.second,
                alerts = sorted,
                maxLevel = sorted.firstOrNull()?.level ?: 2,
            )
        }

        val prefList = byPref.entries.map { (name, set) ->
            val sorted = set.sortedByDescending { it.level }
            val coord = coordForArea(name)
            PrefWarning(
                areaName = name,
                alerts = sorted,
                maxLevel = sorted.firstOrNull()?.level ?: 2,
                lat = coord?.first,
                lon = coord?.second,
                class10Codes = prefCodes[name]?.toList().orEmpty(),
            )
        }.sortedWith(compareByDescending<PrefWarning> { it.maxLevel }.thenByDescending { it.alerts.size })

        return prefList to c10Map
    }

    private suspend fun fetchTsunamis(): List<TsunamiItem> {
        val arr = JSONArray(getText("https://www.jma.go.jp/bosai/tsunami/data/list.json"))
        val out = ArrayList<TsunamiItem>()
        val seen = HashSet<String>()
        val nowMs = System.currentTimeMillis()
        val limit = minOf(arr.length(), 10)
        for (i in 0 until limit) {
            val o = arr.optJSONObject(i) ?: continue
            val eid = o.optString("eid").ifEmpty { o.optString("ctt") }.ifEmpty { "t_$i" }
            if (!seen.add(eid)) continue

            val title = o.optString("ttl").ifEmpty { "津波情報" }
            val status = o.optString("ift")
            val anm = o.optString("anm")
            val mag = o.optString("mag")
            val rdt = o.optString("rdt").ifEmpty { o.optString("at") }
            var timeText = rdt
            var recent24h = false
            runCatching {
                val odt = OffsetDateTime.parse(rdt).atZoneSameInstant(JST)
                timeText = "${odt.monthValue}/${odt.dayOfMonth} %02d:%02d".format(odt.hour, odt.minute)
                recent24h = (nowMs - odt.toInstant().toEpochMilli()) < 24L * 3600L * 1000L
            }

            val kinds = ArrayList<String>()
            val kArr = o.optJSONArray("kind") ?: JSONArray()
            for (j in 0 until kArr.length()) {
                val ks = kArr.optJSONObject(j)?.optString("kind").orEmpty()
                if (ks.isNotEmpty() && ks !in kinds) kinds.add(ks)
            }

            val joined = (listOf(title) + kinds).joinToString(" ")
            val level = when {
                status.contains("解除") || joined.contains("解除") -> 0
                joined.contains("大津波警報") -> 4
                joined.contains("津波警報") -> 3
                joined.contains("津波注意報") -> 2
                else -> 1
            }

            out.add(
                TsunamiItem(
                    id = eid,
                    title = title,
                    status = status,
                    epicenter = anm,
                    magnitude = mag,
                    timeText = timeText,
                    kinds = kinds,
                    level = level,
                    isActive = recent24h && level >= 2,
                )
            )
        }
        return out
    }
}
