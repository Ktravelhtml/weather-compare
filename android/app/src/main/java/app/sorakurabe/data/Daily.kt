package app.sorakurabe.data

import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.exp
import kotlin.math.roundToInt

/* ======================== 傘がいるか（これから12時間） ======================== */

enum class UmbrellaLevel(val label: String) {
    NEED("傘が必要"),
    FOLD("折りたたみ傘"),
    NONE("傘なしでOK"),
}

data class UmbrellaVerdict(
    val level: UmbrellaLevel,
    /** 雨が降り出しそうな最初の時刻 */
    val from: LocalDateTime?,
    val maxMm: Double?,
    val maxPop: Int?,
)

object Umbrella {
    const val HOURS = 12

    /** 1サイトの1時間ごとの予報から判定。データが無ければ null */
    fun judge(points: List<HourPoint>, now: LocalDateTime, hours: Int = HOURS): UmbrellaVerdict? {
        val from = now.truncatedTo(ChronoUnit.HOURS)
        val window = points.filter { !it.time.isBefore(from) && it.time.isBefore(from.plusHours(hours.toLong())) }
        if (window.isEmpty()) return null

        fun need(p: HourPoint) = (p.rainMm ?: 0.0) >= 1.0 || (p.pop ?: 0) >= 50
        fun fold(p: HourPoint) = (p.rainMm ?: 0.0) >= 0.3 || (p.pop ?: 0) >= 30 ||
            (p.rainMm == null && (p.weather.contains("雨") || p.weather.contains("雪")))

        val level = when {
            window.any(::need) -> UmbrellaLevel.NEED
            window.any(::fold) -> UmbrellaLevel.FOLD
            else -> UmbrellaLevel.NONE
        }
        val start = window.firstOrNull { need(it) || fold(it) }?.time
        return UmbrellaVerdict(
            level = level,
            from = start,
            maxMm = window.mapNotNull { it.rainMm }.maxOrNull(),
            maxPop = window.mapNotNull { it.pop }.maxOrNull(),
        )
    }

    /** 4ソースのまとめ。いちばん多い判定（同数なら慎重な方: NEED > FOLD > NONE） */
    fun consensus(verdicts: Collection<UmbrellaVerdict>): UmbrellaLevel? {
        if (verdicts.isEmpty()) return null
        val counts = verdicts.groupingBy { it.level }.eachCount()
        return UmbrellaLevel.entries.maxWith(compareBy<UmbrellaLevel> { counts[it] ?: 0 }.thenByDescending { it.ordinal })
            .takeIf { (counts[it] ?: 0) > 0 }
    }
}

/* ======================== 洗濯物の乾き予想 ======================== */

/** 洗濯物の種類。[wnType] はウェザーニュースの wash_type、[demand] は乾かすのに要る量の比 */
enum class WashKind(val label: String, val wnType: String, val demand: Double) {
    THIN("薄手", "a", 0.25),
    NORMAL("普通", "b", 0.5),
    THICK("厚手", "c", 1.0),
}

sealed interface DryResult {
    /** 乾く時刻。[rainRisk] は乾くまでに雨の可能性あり（ウェザーニュース公式の rain_warn） */
    data class Dry(val at: LocalDateTime, val rainRisk: Boolean = false) : DryResult
    /** 乾く前に雨が降りそう。その時点での乾き具合 */
    data class Rain(val at: LocalDateTime, val percent: Int) : DryResult
    /**
     * 取り込む頃（日没の1時間後）までに乾ききらない。[percent] はそのときの乾き具合（100% = 乾く）。
     * 干したままにした場合の続き：[laterDry] に乾く／[laterRain] に雨に当たる／どちらも null なら予報の範囲（最長36時間）で乾かない
     */
    data class NotDry(
        val percent: Int,
        val until: LocalDateTime,
        val laterDry: LocalDateTime? = null,
        val laterRain: LocalDateTime? = null,
        val rainRisk: Boolean = false,
    ) : DryResult
}

/**
 * 1時間ごとの気温・湿度から外干しの乾き具合を積み上げるモデル。
 *
 *  乾く速さ（%/時）= 2.5 × 飽差(hPa) ÷ 種類の量（薄手 0.25 / 普通 0.5 / 厚手 1）
 *
 * 飽差は「空気があとどれだけ水を含めるか」で、気温が高く湿度が低いほど大きい。
 * 係数はウェザーニュース公式の乾き予想（全国10都市・薄手/普通/厚手）に合わせたもので、平均誤差は約0.5時間。
 * 夜は気温が下がり湿度が上がるので飽差が小さくなり、そのぶん乾きが遅くなる。
 * 日射や風の項は入れると公式とのずれが大きくなったので入れていない（公式も夜に乾き続ける計算になっている）。
 */
object Laundry {
    /** 干したままにした場合を何時間先まで計算するか */
    const val KEEP_HOURS = 36
    private const val K = 2.5

    fun vpd(temp: Double, humidity: Int): Double {
        val es = 6.112 * exp(17.67 * temp / (temp + 243.5))
        return (es * (1 - humidity.coerceIn(0, 100) / 100.0)).coerceAtLeast(0.0)
    }

    fun rateOf(p: HourPoint, humidity: Int, kind: WashKind = WashKind.NORMAL): Double {
        val t = p.temp ?: return 0.0
        return K * vpd(t, humidity) / kind.demand
    }

    fun isRain(p: HourPoint): Boolean {
        val mm = p.rainMm
        return if (mm != null) mm >= 0.5 else p.weather.contains("雨") || p.weather.contains("雪")
    }

    /** 取り込む頃の目安：日没前に干したら日没の1時間後、それ以外は12時間後 */
    fun limitOf(start: LocalDateTime, sunOf: (java.time.LocalDate) -> SunTimes): LocalDateTime {
        val s0 = start.truncatedTo(ChronoUnit.HOURS)
        val setAt = sunOf(s0.toLocalDate()).set?.let { s0.toLocalDate().atTime(it) }
        return listOfNotNull(s0.plusHours(12), setAt?.takeIf { it.isAfter(s0.plusHours(1)) }?.plusHours(1)).min()
    }

    /**
     * [start] に干したときの結果。
     * [humidityAt] はそのサイトに湿度が無いときに使う湿度。
     */
    fun simulate(
        points: List<HourPoint>,
        start: LocalDateTime,
        sunOf: (java.time.LocalDate) -> SunTimes,
        kind: WashKind = WashKind.NORMAL,
        humidityAt: (LocalDateTime) -> Int? = { null },
    ): DryResult? {
        val byTime = points.associateBy { it.time }
        val s0 = start.truncatedTo(ChronoUnit.HOURS)
        val limit = limitOf(s0, sunOf)

        var progress = 0.0
        var t = s0
        var used = 0
        // 取り込む頃までの乾き具合（乾かなかったとき）
        var atLimit: Pair<Int, LocalDateTime>? = null
        val hardEnd = s0.plusHours(KEEP_HOURS.toLong())
        while (t.isBefore(hardEnd)) {
            if (atLimit == null && !t.isBefore(limit)) atLimit = progress.roundToInt().coerceIn(0, 99) to t
            val p = byTime[t] ?: break
            if (isRain(p)) {
                return atLimit?.let { (pct, until) -> DryResult.NotDry(pct, until, laterRain = t) }
                    ?: DryResult.Rain(t, progress.roundToInt().coerceIn(0, 99))
            }
            val hum = p.humidity ?: humidityAt(t) ?: return null
            val r = rateOf(p, hum, kind)
            if (r > 0 && progress + r >= 100) {
                val minutes = ((100 - progress) / r * 60).roundToInt().coerceIn(0, 60)
                val at = t.plusMinutes(minutes.toLong())
                return atLimit?.let { (pct, until) -> DryResult.NotDry(pct, until, laterDry = at) } ?: DryResult.Dry(at)
            }
            progress += r
            used++
            t = t.plusHours(1)
        }
        if (used == 0) return null
        val (pct, until) = atLimit ?: (progress.roundToInt().coerceIn(0, 99) to t)
        return DryResult.NotDry(pct, until)
    }
}
