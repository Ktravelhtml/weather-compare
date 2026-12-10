package app.sorakurabe.data

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/*
 * 現在地の天気。
 *  1. 端末の位置（おおよその位置で十分）
 *  2. 国土地理院の逆ジオコーダで市区町村コードへ
 *  3. 同梱の対応表（assets/municipalities.tsv。tenki.jp の地域ページから作成）で
 *     tenki.jp・Yahoo!天気のページを決める。ウェザーニュースと雨雲は緯度経度をそのまま使う。
 */

const val HERE_ID = "here"

/** 対応表の1行。code は5桁の市区町村コード、tenki は「6/31/6310/28202」、yahoo は「28/6310」 */
data class Municipality(val code: String, val name: String, val tenki: String, val yahoo: String) {
    /** Yahoo!天気・tenki.jp のページで使う市区町村コード（先頭の0なし） */
    val pageCode: String get() = tenki.substringAfterLast('/')
}

object Municipalities {
    @Volatile private var table: Map<String, Municipality>? = null

    fun load(ctx: Context): Map<String, Municipality> = table ?: synchronized(this) {
        table ?: ctx.assets.open("municipalities.tsv").bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.mapNotNull { l ->
                val c = l.split('\t')
                if (c.size < 4) null else Municipality(c[0], c[1], c[2], c[3])
            }.associateBy { it.code }
        }.also { table = it }
    }

    /** 政令指定都市（市全体のコード）。区のコードはこれより大きく、次の市より小さい */
    private val DESIGNATED = listOf(
        1100, 4100, 11100, 12100, 14100, 14130, 14150, 15100, 22100, 22130,
        23100, 26100, 27100, 27140, 28100, 33100, 34100, 40100, 40130, 43100,
    )

    /** 政令市の区のコード → 市全体のコード（区でなければ null） */
    fun designatedCityOf(code: String): String? {
        val n = code.toIntOrNull() ?: return null
        return DESIGNATED.lastOrNull { it < n && n - it < 100 && it / 1000 == n / 1000 }?.toString()?.padStart(5, '0')
    }

    /** 市区町村コードから対応表の行を探す。表に無い政令市の区は、その市全体の行を使う */
    fun resolve(table: Map<String, Municipality>, code: String): Municipality? {
        val c = code.padStart(5, '0')
        table[c]?.let { return it }
        return designatedCityOf(c)?.let { table[it] }
    }
}

object Geo {
    private val CODE_RE = Regex("\"muniCd\"\\s*:\\s*\"(\\d+)\"")

    /** 国土地理院の逆ジオコーダ。日本の陸地以外は null */
    suspend fun muniCode(lat: Double, lon: Double): String? {
        val url = "https://mreversegeocoder.gsi.go.jp/reverse-geocoder/LonLatToAddress?lat=%.5f&lon=%.5f".format(lat, lon)
        val body = String(Http.bytes(url))
        return CODE_RE.find(body)?.groupValues?.get(1)?.ifEmpty { null }
    }

    /** 現在地を1回だけ取る（最大15秒）。取れなければ最後に分かっている位置 */
    @SuppressLint("MissingPermission")
    suspend fun currentLocation(ctx: Context): Location? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        // Android 12 以降は端末が持つ統合プロバイダ（Wi-Fi・基地局・GPS をまとめたもの）を優先
        val fused = if (android.os.Build.VERSION.SDK_INT >= 31) listOf(LocationManager.FUSED_PROVIDER) else emptyList()
        val providers = (fused + listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER))
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        val last = { providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time } }
        val provider = providers.firstOrNull { it != LocationManager.PASSIVE_PROVIDER } ?: return last()
        val fresh = withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine<Location?> { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                LocationManagerCompat.getCurrentLocation(lm, provider, signal, ContextCompat.getMainExecutor(ctx)) { loc ->
                    if (cont.isActive) cont.resume(loc)
                }
            }
        }
        return fresh ?: last()
    }

    /** 緯度経度 → 3サイトで使える City */
    suspend fun cityAt(ctx: Context, lat: Double, lon: Double): City {
        val code = muniCode(lat, lon) ?: error("この場所の市区町村が分かりませんでした")
        val table = withContext(Dispatchers.IO) { Municipalities.load(ctx) }
        val exact = table[code.padStart(5, '0')]
        val m = exact ?: Municipalities.resolve(table, code) ?: error("この地域（$code）には対応していません")
        // Yahoo!天気の1時間ごとは区のページにあるので、区のコードをそのまま使う
        val yahooCity = exact?.pageCode ?: code.trimStart('0')
        return City(HERE_ID, exact?.name ?: m.name, m.tenki, m.yahoo, yahooCity, lat, lon)
    }
}
