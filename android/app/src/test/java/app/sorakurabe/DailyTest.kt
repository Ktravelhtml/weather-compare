package app.sorakurabe

import app.sorakurabe.data.DryResult
import app.sorakurabe.data.HourPoint
import app.sorakurabe.data.Laundry
import app.sorakurabe.data.SunTimes
import app.sorakurabe.data.Umbrella
import app.sorakurabe.data.UmbrellaLevel
import app.sorakurabe.data.WeathernewsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class DailyTest {
    private val day = LocalDate.of(2026, 7, 1)
    private val sun = { d: LocalDate -> SunTimes(d, LocalTime.of(4, 50), LocalTime.of(19, 10)) }
    private fun series(from: Int, n: Int, f: (Int) -> HourPoint) = (0 until n).map { f(from + it) }
    private fun pt(h: Int, weather: String = "晴れ", temp: Double = 25.0, hum: Int? = 50, wind: Double = 2.0, mm: Double? = 0.0, pop: Int? = 0) =
        HourPoint(day.atStartOfDay().plusHours(h.toLong()), weather, temp, mm, pop, wind, humidity = hum)

    @Test fun summerSunnyDriesInAboutThreeToFourHours() {
        // 25℃・50% は飽差 約16hPa → 普通で1時間あまり
        val r = Laundry.simulate(series(9, 12) { pt(it) }, day.atTime(9, 0), sun)
        assertTrue(r.toString(), r is DryResult.Dry)
        val h = java.time.Duration.between(day.atTime(9, 0), (r as DryResult.Dry).at).toMinutes() / 60.0
        println("summer sunny: $r ($h h)")
        assertTrue("$h", h in 1.0..3.0)
    }

    @Test fun winterCloudyDoesNotDry() {
        val r = Laundry.simulate(series(9, 12) { pt(it, "くもり", temp = 10.0, hum = 92) }, day.atTime(9, 0), sun)
        println("winter cloudy: $r")
        assertTrue(r.toString(), r is DryResult.NotDry)
    }

    @Test fun keepHangingUntilDry() {
        // 冬のくもりの日の午後に干す → 暗くなるまでは乾かないが、干したままなら翌日に乾く
        val pts = series(13, 30) { pt(it, "くもり", temp = 12.0, hum = 88) }
        val r = Laundry.simulate(pts, day.atTime(13, 0), sun)
        println("keep hanging: $r")
        assertTrue(r.toString(), r is DryResult.NotDry && r.laterDry != null && r.laterDry!!.isAfter(r.until))
        // 夜に雨が来るなら「干したままだと雨」
        val wet = Laundry.simulate(series(13, 30) { pt(it, "くもり", temp = 12.0, hum = 88, mm = if (it == 23) 1.0 else 0.0) }, day.atTime(13, 0), sun)
        assertTrue(wet.toString(), wet is DryResult.NotDry && wet.laterRain == day.atTime(23, 0))
    }

    @Test fun kindsAndOfficial() {
        val pts = series(9, 30) { pt(it, "くもり", temp = 15.0, hum = 75) }
        fun hours(k: app.sorakurabe.data.WashKind) = (Laundry.simulate(pts, day.atTime(9, 0), sun, k) as DryResult.Dry).at.let {
            java.time.Duration.between(day.atTime(9, 0), it).toMinutes() / 60.0
        }
        val (a, b) = hours(app.sorakurabe.data.WashKind.THIN) to hours(app.sorakurabe.data.WashKind.NORMAL)
        println("thin $a normal $b"); assertTrue(a < b)
        // 公式データの読み取り
        val dir = System.getenv("HTML_DIR").orEmpty()
        org.junit.Assume.assumeTrue(dir.isNotEmpty())
        val plan = app.sorakurabe.data.WashRepository.parse(java.io.File(dir, "wash_b.json").readText(), app.sorakurabe.data.WashKind.NORMAL)
        println("plan ${plan.slots.size} slots, humidity ${plan.humidity.size}")
        assertTrue(plan.slots.size > 100 && plan.humidity.size > 24)
        val s0 = plan.slots.keys.first { it.minute == 0 && it.hour == 12 }
        println("official 12時 → ${plan.resultAt(s0, s0.plusHours(5))}")
    }

    @Test fun rainStopsDrying() {
        val r = Laundry.simulate(series(9, 12) { pt(it, hum = 85, mm = if (it >= 11) 1.0 else 0.0) }, day.atTime(9, 0), sun)
        assertEquals(DryResult.Rain(day.atTime(11, 0), (r as DryResult.Rain).percent), r)
    }

    @Test fun wnHumidityFallback() {
        val pts = series(9, 12) { pt(it, hum = null) }
        assertEquals(null, Laundry.simulate(pts, day.atTime(9, 0), sun))
        assertTrue(Laundry.simulate(pts, day.atTime(9, 0), sun) { 50 } is DryResult.Dry)
    }

    @Test fun umbrella() {
        val now = day.atTime(8, 20)
        assertEquals(UmbrellaLevel.NONE, Umbrella.judge(series(8, 12) { pt(it) }, now)!!.level)
        val wet = Umbrella.judge(series(8, 12) { pt(it, mm = if (it == 15) 2.0 else 0.0) }, now)!!
        assertEquals(UmbrellaLevel.NEED, wet.level); assertEquals(day.atTime(15, 0), wet.from)
        assertEquals(UmbrellaLevel.FOLD, Umbrella.judge(series(8, 12) { pt(it, pop = if (it == 10) 30 else 0) }, now)!!.level)
        // 12時間より先の雨は数えない
        assertEquals(UmbrellaLevel.NONE, Umbrella.judge(series(8, 20) { pt(it, mm = if (it == 21) 5.0 else 0.0) }, now)!!.level)
        val v = listOf(UmbrellaLevel.NEED, UmbrellaLevel.NONE).map { app.sorakurabe.data.UmbrellaVerdict(it, null, null, null) }
        assertEquals(UmbrellaLevel.NEED, Umbrella.consensus(v)) // 同数は慎重な方
    }

    @Test fun wnWindIcon() {
        fun d(s: String) = WeathernewsParser.windDirOf(Regex("""wind_(\d+)_(\d+)""").find(s))
        assertEquals("北", d("wind_1_16")); assertEquals("北北東", d("wind_1_01")); assertEquals("西", d("wind_2_12")); assertEquals(null, d("wind_0_10"))
    }
}
