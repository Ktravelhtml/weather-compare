package app.sorakurabe.data

import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.tan

/*
 * 雨雲レーダーと5分ごとの雨は、気象庁「高解像度降水ナウキャスト」の公開タイルから作る。
 *  - 実況：5分ごと（過去分）  targetTimes_N1.json
 *  - 予報：5分ごと・60分先まで targetTimes_N2.json
 * タイルは降水強度ごとの固定色で塗られた PNG なので、地点のピクセル色から mm/h を読み取れる。
 */

/** レーダー1コマ */
data class RadarFrame(
    val basetime: String,
    val validtime: String,
    /** 日本時間 */
    val time: LocalDateTime,
    val forecast: Boolean,
) {
    fun tileUrl(z: Int, x: Int, y: Int) =
        "https://www.jma.go.jp/bosai/jmatile/data/nowc/$basetime/none/$validtime/surf/hrpns/$z/$x/$y.png"
}

/** 地点の降水強度。mmh は読めなかったとき null */
data class RainPoint(val time: LocalDateTime, val mmh: Double?, val forecast: Boolean)

data class Nowcast(
    val frames: List<RadarFrame>,
    /** 最新の実況コマ */
    val nowIndex: Int,
    /** frames と同じ並び */
    val points: List<RainPoint>,
    val fetchedAt: Long,
)

/** 降水強度の段階（気象庁の配色）。lower 以上 */
enum class RainLevel(val lower: Double, val rgb: Int, val label: String) {
    L0(0.0, 0xF2F2FF, "1未満"),
    L1(1.0, 0xA0D2FF, "1"),
    L5(5.0, 0x218CFF, "5"),
    L10(10.0, 0x0041FF, "10"),
    L20(20.0, 0xFAF500, "20"),
    L30(30.0, 0xFF9900, "30"),
    L50(50.0, 0xFF2800, "50"),
    L80(80.0, 0xB40068, "80");

    companion object {
        /** タイルの色 → 代表値（mm/h） */
        fun mmhOf(rgb: Int): Double? = when (rgb and 0xFFFFFF) {
            0xF2F2FF -> 0.5
            0xA0D2FF -> 3.0
            0x218CFF -> 7.5
            0x0041FF -> 15.0
            0xFAF500 -> 25.0
            0xFF9900 -> 40.0
            0xFF2800 -> 65.0
            0xB40068 -> 90.0
            else -> null
        }

        fun of(mmh: Double): RainLevel? = if (mmh <= 0.0) null else entries.last { mmh >= it.lower }
    }
}

/** Web メルカトルのタイル座標 */
object TileMath {
    fun x(lon: Double, z: Int): Double = (lon + 180.0) / 360.0 * (1 shl z)
    fun y(lat: Double, z: Int): Double {
        val r = Math.toRadians(lat)
        return (1.0 - asinh(tan(r)) / PI) / 2.0 * (1 shl z)
    }
}

/** タイル画像（PNG のバイト列）の取得とメモリキャッシュ */
object TileCache {
    private val cache = object : LruCache<String, ByteArray>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    private val locks = ConcurrentHashMap<String, Mutex>()

    fun peek(url: String): ByteArray? = cache.get(url)

    suspend fun get(url: String): ByteArray {
        cache.get(url)?.let { return it }
        return locks.getOrPut(url) { Mutex() }.withLock {
            cache.get(url) ?: Http.bytes(url).also { cache.put(url, it) }
        }.also { locks.remove(url) }
    }
}

internal object Http {
    suspend fun bytes(url: String): ByteArray = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("User-Agent", "SoraKurabe/3 (Android)")
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}

object NowcastRepository {
    private const val BASE = "https://www.jma.go.jp/bosai/jmatile/data/nowc"
    /** 地点の雨を読むズーム（1ピクセル約150m） */
    private const val POINT_Z = 10
    private val UTC_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    private val TIME_RE = Regex("\"basetime\"\\s*:\\s*\"(\\d{14})\"\\s*,\\s*\"validtime\"\\s*:\\s*\"(\\d{14})\"")

    fun parseTimes(json: String, forecast: Boolean): List<RadarFrame> = TIME_RE.findAll(json).map {
        val (b, v) = it.destructured
        val t = LocalDateTime.parse(v, UTC_FMT).atOffset(ZoneOffset.UTC).atZoneSameInstant(JST).toLocalDateTime()
        RadarFrame(b, v, t, forecast)
    }.toList()

    /** 過去 pastFrames コマ＋最新の実況＋60分先までの予報 */
    fun frames(n1: String, n2: String, pastFrames: Int = 12): Pair<List<RadarFrame>, Int> {
        val obs = parseTimes(n1, false).distinctBy { it.validtime }.sortedBy { it.validtime }.takeLast(pastFrames + 1)
        val last = obs.lastOrNull()?.validtime ?: ""
        val fc = parseTimes(n2, true).filter { it.validtime > last }.distinctBy { it.validtime }.sortedBy { it.validtime }
        return (obs + fc) to (obs.size - 1).coerceAtLeast(0)
    }

    suspend fun load(city: City): Nowcast = coroutineScope {
        val n1 = async { String(Http.bytes("$BASE/targetTimes_N1.json")) }
        val n2 = async { String(Http.bytes("$BASE/targetTimes_N2.json")) }
        val (frames, nowIndex) = frames(n1.await(), n2.await())
        if (frames.isEmpty()) error("レーダーの時刻を取得できませんでした")

        val fx = TileMath.x(city.lon, POINT_Z)
        val fy = TileMath.y(city.lat, POINT_Z)
        val tx = floor(fx).toInt()
        val ty = floor(fy).toInt()
        val px = ((fx - tx) * 256).toInt().coerceIn(0, 255)
        val py = ((fy - ty) * 256).toInt().coerceIn(0, 255)

        val points = frames.map { f ->
            async {
                val mmh = runCatching { sample(TileCache.get(f.tileUrl(POINT_Z, tx, ty)), px, py) }.getOrNull()
                RainPoint(f.time, mmh, f.forecast)
            }
        }.awaitAll()
        Nowcast(frames, nowIndex, points, System.currentTimeMillis())
    }

    /** 地点まわり 3×3 ピクセルのいちばん強い雨（mm/h）。透明（雨なし）は 0 */
    private suspend fun sample(png: ByteArray, px: Int, py: Int): Double = withContext(Dispatchers.Default) {
        val bmp = BitmapFactory.decodeByteArray(png, 0, png.size) ?: error("decode")
        try {
            var best = 0.0
            for (dx in -1..1) for (dy in -1..1) {
                val c = bmp.getPixel((px + dx).coerceIn(0, bmp.width - 1), (py + dy).coerceIn(0, bmp.height - 1))
                if ((c ushr 24) < 128) continue
                RainLevel.mmhOf(c)?.let { if (it > best) best = it }
            }
            best
        } finally {
            bmp.recycle()
        }
    }
}
