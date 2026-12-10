package app.sorakurabe.data

import android.content.SharedPreferences
import org.json.JSONArray
import java.net.URLEncoder

/*
 * 地点検索と登録地点。全国の市区町村（assets/municipalities.tsv）から選べる。
 * 緯度経度（ウェザーニュース・雨雲で使う）は国土地理院の住所検索で市区町村の代表点を取る。
 */

const val PLACE_PREFIX = "m:"

val PREFS = listOf(
    "北海道", "青森県", "岩手県", "宮城県", "秋田県", "山形県", "福島県", "茨城県", "栃木県", "群馬県",
    "埼玉県", "千葉県", "東京都", "神奈川県", "新潟県", "富山県", "石川県", "福井県", "山梨県", "長野県",
    "岐阜県", "静岡県", "愛知県", "三重県", "滋賀県", "京都府", "大阪府", "兵庫県", "奈良県", "和歌山県",
    "鳥取県", "島根県", "岡山県", "広島県", "山口県", "徳島県", "香川県", "愛媛県", "高知県", "福岡県",
    "佐賀県", "長崎県", "熊本県", "大分県", "宮崎県", "鹿児島県", "沖縄県",
)

fun Municipality.prefName(): String = PREFS.getOrElse((code.take(2).toIntOrNull() ?: 0) - 1) { "" }

fun Municipality.toCity(lat: Double, lon: Double) = City(PLACE_PREFIX + code, name, tenki, yahoo, pageCode, lat, lon)

/** 登録地点（SharedPreferences に「コード,緯度,経度」を並べて保存） */
class PlaceStore(private val prefs: SharedPreferences) {
    data class Saved(val code: String, val lat: Double, val lon: Double)

    fun all(): List<Saved> = prefs.getString(KEY, "").orEmpty().split('|').mapNotNull { e ->
        val c = e.split(',')
        if (c.size != 3) null else Saved(c[0], c[1].toDoubleOrNull() ?: return@mapNotNull null, c[2].toDoubleOrNull() ?: return@mapNotNull null)
    }

    fun add(s: Saved) = save(all().filter { it.code != s.code } + s)
    fun remove(code: String) = save(all().filter { it.code != code })
    fun find(code: String) = all().firstOrNull { it.code == code }

    private fun save(list: List<Saved>) =
        prefs.edit().putString(KEY, list.joinToString("|") { "${it.code},${it.lat},${it.lon}" }).apply()

    companion object { private const val KEY = "places" }
}

object Places {
    /** 名前（「尼崎」「あまがさき」は不可、漢字の一部一致）で探す。都道府県名でも絞れる */
    fun search(table: Map<String, Municipality>, query: String, limit: Int = 60): List<Municipality> {
        val q = query.trim().replace("　", " ")
        if (q.isEmpty()) return emptyList()
        val words = q.split(' ').filter { it.isNotEmpty() }
        return table.values.asSequence()
            .filter { m -> words.all { w -> m.name.contains(w) || m.prefName().contains(w) } }
            .sortedWith(compareBy({ !it.name.startsWith(words.first()) }, { it.code }))
            .take(limit).toList()
    }

    /** 市区町村の代表点（国土地理院の住所検索。最初の候補＝市区町村そのもの） */
    suspend fun locate(m: Municipality): Pair<Double, Double> {
        val q = URLEncoder.encode(m.prefName() + m.name, "UTF-8")
        val arr = JSONArray(String(Http.bytes("https://msearch.gsi.go.jp/address-search/AddressSearch?q=$q")))
        for (i in 0 until arr.length()) {
            val f = arr.getJSONObject(i)
            val title = f.optJSONObject("properties")?.optString("title").orEmpty()
            if (!title.contains(m.name)) continue
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            return c.getDouble(1) to c.getDouble(0)
        }
        error("${m.name}の位置が見つかりませんでした")
    }
}
