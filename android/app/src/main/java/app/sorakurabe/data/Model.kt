package app.sorakurabe.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

val JST: ZoneId = ZoneId.of("Asia/Tokyo")

/** 比較する4ソース。並び順は固定（WN → Yahoo → tenki → ソラクラベAI） */
enum class Source(val label: String, val short: String, val color: Long) {
    WEATHERNEWS("ウェザーニュース", "WN", 0xFF00A0E9),
    YAHOO("Yahoo!天気", "Yahoo", 0xFFFF0033),
    TENKI("tenki.jp", "tenki", 0xFFF39800),
    SORAKURABE_AI("ソラクラベAI", "ソラクラベAI", 0xFF7C3AED),
}

/** 個人利用版(PRIVATE_AI_FORECAST_ENABLED=true)は4ソース、一般公開版は国内3サイトのみ */
val ACTIVE_SOURCES: List<Source>
    get() = if (app.sorakurabe.BuildConfig.PRIVATE_AI_FORECAST_ENABLED) {
        Source.entries
    } else {
        Source.entries.filter { it != Source.SORAKURABE_AI }
    }

data class City(
    val id: String,
    val name: String,
    /** tenki.jp の /forecast/{tenki}/ */
    val tenki: String,
    /** Yahoo!天気 の /weather/jp/{yahoo}.html */
    val yahoo: String,
    /** Yahoo!天気 の市区町村ページ /weather/jp/{yahoo}/{yahooCity}.html（3時間ごと） */
    val yahooCity: String,
    val lat: Double,
    val lon: Double,
) {
    fun overviewUrl(s: Source) = when (s) {
        Source.WEATHERNEWS -> "https://weathernews.jp/onebox/$lat/$lon/"
        Source.YAHOO -> "https://weather.yahoo.co.jp/weather/jp/$yahoo.html"
        Source.TENKI -> "https://tenki.jp/forecast/$tenki/"
        Source.SORAKURABE_AI -> "https://34-104-197-20.sslip.io/weather/"
    }

    fun hourlyUrl(s: Source) = when (s) {
        Source.WEATHERNEWS -> overviewUrl(s)
        Source.YAHOO -> "https://weather.yahoo.co.jp/weather/jp/$yahoo/$yahooCity.html"
        Source.TENKI -> overviewUrl(s) // 1時間天気の表は予報ページに含まれる
        Source.SORAKURABE_AI -> overviewUrl(s)
    }

    fun weeklyUrl(s: Source) = when (s) {
        Source.WEATHERNEWS -> overviewUrl(s)
        Source.YAHOO -> overviewUrl(s) // 週間天気は予報ページに含まれる
        Source.TENKI -> "https://tenki.jp/forecast/$tenki/10days.html"
        Source.SORAKURABE_AI -> overviewUrl(s)
    }
}

val CITIES = listOf(
    City("amagasaki", "尼崎", "6/31/6310/28202", "28/6310", "28202", 34.7336, 135.4064),
    City("sapporo", "札幌", "1/2/1400/1100", "1b/1400", "1101", 43.0618, 141.3545),
    City("sendai", "仙台", "2/7/3410/4100", "4/3410", "4101", 38.2682, 140.8694),
    City("tokyo", "東京", "3/16/4410/13101", "13/4410", "13101", 35.6895, 139.6917),
    City("yokohama", "横浜", "3/17/4610/14100", "14/4610", "14104", 35.4437, 139.6380),
    City("nagoya", "名古屋", "5/26/5110/23100", "23/5110", "23106", 35.1815, 136.9066),
    City("kyoto", "京都", "6/29/6110/26100", "26/6110", "26104", 35.0116, 135.7681),
    City("osaka", "大阪", "6/30/6200/27100", "27/6200", "27127", 34.6937, 135.5023),
    City("kobe", "神戸", "6/31/6310/28100", "28/6310", "28110", 34.6901, 135.1955),
    City("hiroshima", "広島", "7/37/6710/34100", "34/6710", "34101", 34.3853, 132.4553),
    City("fukuoka", "福岡", "9/43/8210/40130", "40/8210", "40133", 33.5904, 130.4017),
)

fun cityOf(id: String?): City = CITIES.firstOrNull { it.id == id } ?: CITIES.first { it.id == "tokyo" }

/* ---------------- 今日・明日 ---------------- */

data class Current(
    val temp: Double?,
    val humidity: Double?,
    val pressure: Double?,
    val wind: Double?,
    val weather: String?,
    /** 前日の同じ時刻との気温差（tenki.jp） */
    val tempDiff: Double? = null,
)

data class DayForecast(
    val label: String,
    val date: LocalDate?,
    val weather: String,
    val high: Int?,
    val low: Int?,
    /** null は「発表なし（---）」。0 とは区別する */
    val precip: List<Int?>,
    val precipLabels: List<String>,
    val wind: String? = null,
    val wave: String? = null,
    /** 前日との最高・最低気温の差（tenki.jp の [+1] など） */
    val highDiff: Int? = null,
    val lowDiff: Int? = null,
) {
    val emoji: String get() = emojiFor(weather)
}

data class Overview(
    val location: String?,
    val current: Current?,
    val days: List<DayForecast>,
)

/* ---------------- 1時間ごと ---------------- */

data class HourPoint(
    val time: LocalDateTime,
    val weather: String,
    val temp: Double?,
    /** 1時間降水量（mm）。Yahoo は3時間ごとの値 */
    val rainMm: Double?,
    /** 降水確率（%）。Yahoo・tenki.jp */
    val pop: Int? = null,
    /** 風速（m/s） */
    val wind: Double? = null,
    /** 風向き（「北北東」など16方位）。吹いてくる方向 */
    val windDir: String? = null,
    /** 湿度（%）。Yahoo・tenki.jp */
    val humidity: Int? = null,
) {
    val emoji: String get() = emojiFor(weather)
}

data class Hourly(val location: String?, val points: List<HourPoint>, val stepHours: Int)

/* ---------------- 週間 ---------------- */

data class WeekDay(
    val date: LocalDate,
    val weather: String,
    val high: Int?,
    val low: Int?,
    val pop: Int?,
) {
    val emoji: String get() = emojiFor(weather)
}

/* ---------------- 共通 ---------------- */

/** サイトごとの取得結果。1サイト失敗しても他は表示する */
sealed interface SourceResult<out T> {
    data class Ok<T>(val data: T) : SourceResult<T>
    data class Failed(val error: String) : SourceResult<Nothing>
}

data class Bundle<T>(
    val results: Map<Source, SourceResult<T>>,
    /** いちばん古いページの取得時刻（epoch ms） */
    val fetchedAt: Long,
    /** すべてキャッシュから返したか */
    val cached: Boolean,
)

fun emojiFor(text: String): String = when {
    text.contains("雷") -> "⛈️"
    text.contains("雪") -> "❄️"
    text.contains("雨") -> "🌧️"
    text.contains("曇") || text.contains("くもり") -> "☁️"
    text.contains("晴") -> "☀️"
    text.contains("霧") -> "🌫️"
    else -> "🌡️"
}

/** 16方位。北から時計回り（22.5° ずつ） */
val DIRS16 = listOf("北", "北北東", "北東", "東北東", "東", "東南東", "南東", "南南東", "南", "南南西", "南西", "西南西", "西", "西北西", "北西", "北北西")

/** 風向き（吹いてくる方向）の角度。北 = 0°。不明は null */
fun dirDegrees(dir: String?): Float? = DIRS16.indexOf(dir?.trim()).takeIf { it >= 0 }?.let { it * 22.5f }
