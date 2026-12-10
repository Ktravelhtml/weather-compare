package app.sorakurabe.data

/** アイコンの基本の天気 */
enum class Wx {
    SUN, HOT, CLOUD, FOG,
    LIGHT_RAIN, RAIN, HEAVY_RAIN,
    SLEET, SNOW, HEAVY_SNOW,
    THUNDER,
}

/** 区分の組み立て: 主天気だけ / 主天気＋時々・一時（sub が右下に入る）/ 主天気のち sub（左右に分かれる） */
enum class Join { NONE, SOMETIMES, LATER }

data class WxIcon(val main: Wx, val sub: Wx? = null, val join: Join = Join.NONE) {
    /** 比較・集計用のおおまかな雨っぽさ */
    val wet: Boolean get() = main.isWet || (sub?.isWet == true)
}

private val Wx.isWet get() = this in setOf(Wx.LIGHT_RAIN, Wx.RAIN, Wx.HEAVY_RAIN, Wx.SLEET, Wx.SNOW, Wx.HEAVY_SNOW, Wx.THUNDER)

/**
 * 各サイトの天気文言を区分に分ける。
 * 例: 「くもりのち時々雨」→ くもり のち 雨、「晴れ一時雨」→ 晴れ 時々 雨、「大雨・嵐」→ 大雨
 */
object WeatherClassifier {

    fun classify(raw: String?): WxIcon? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim()
            .replace("曇り", "くもり").replace("曇", "くもり")
            .replace("晴れ", "晴").replace("快晴", "晴")
            .replace("後", "のち")
            .replace("止む", "止").replace("やむ", "止")

        // 1語でまとまるもの（「大雨・嵐」「大雪・吹雪」「雨か雪」など）
        single(t)?.let { return WxIcon(it) }

        val later = t.split("のち").map { it.trim() }.filter { it.isNotEmpty() }
        if (later.size >= 2) {
            val a = word(later.first().split(SOMETIMES).first()) ?: return fallback(t)
            // 「晴のち時々雨」の後半は、時々の後ろ（雨）を採る
            val b = later.last().split(SOMETIMES).last().let(::word) ?: return WxIcon(a)
            return if (a == b) WxIcon(a) else WxIcon(a, b, Join.LATER)
        }

        val parts = t.split(SOMETIMES).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size >= 2) {
            val a = word(parts[0]) ?: return fallback(t)
            val b = if (parts[1].startsWith("止")) Wx.CLOUD else word(parts[1]) ?: return WxIcon(a)
            return if (a == b) WxIcon(a) else WxIcon(a, b, Join.SOMETIMES)
        }
        return fallback(t)
    }

    private val SOMETIMES = Regex("時々|一時|朝夕|朝晩|夕方|夜は|昼頃")

    private fun single(t: String): Wx? = when {
        t.contains("猛暑") -> Wx.HOT
        t.contains("大雨") || t.contains("嵐") || t.contains("豪雨") || t.contains("強雨") -> Wx.HEAVY_RAIN
        t.contains("大雪") || t.contains("吹雪") -> Wx.HEAVY_SNOW
        t.contains("みぞれ") || t.contains("雨か雪") || t.contains("雪か雨") || t.contains("雨または雪") -> Wx.SLEET
        else -> null
    }

    /** 1語（区切りの間の部分）を基本の天気にする */
    private fun word(w: String): Wx? {
        val s = w.trim()
        return when {
            s.isEmpty() -> null
            s.contains("雷") -> Wx.THUNDER
            s.contains("雪") -> Wx.SNOW
            s.contains("小雨") || s.contains("弱雨") || s.contains("弱い雨") || s.contains("霧雨") || s.contains("にわか雨") -> Wx.LIGHT_RAIN
            s.contains("雨") -> Wx.RAIN
            s.contains("霧") -> Wx.FOG
            s.contains("くもり") || s.contains("ぐもり") -> Wx.CLOUD
            s.contains("晴") || s.contains("日差し") -> Wx.SUN
            s.contains("止") -> Wx.CLOUD
            else -> null
        }
    }

    private fun fallback(t: String): WxIcon? = word(t)?.let { WxIcon(it) }
}
