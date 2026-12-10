package app.sorakurabe

import app.sorakurabe.data.AlertCodes
import app.sorakurabe.data.LifeIndexParser
import app.sorakurabe.data.Sun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

class ExtrasTest {
    @Test fun sunriseAmagasaki() {
        // ウェザーニュースの表示：12/7 尼崎 日の出 6:51 日の入り 16:47
        val t = Sun.times(LocalDate.of(2026, 12, 7), 34.733, 135.406)
        println(t)
        assertTrue(abs(t.rise!!.toSecondOfDay() - LocalTime.of(6, 51).toSecondOfDay()) < 180)
        assertTrue(abs(t.set!!.toSecondOfDay() - LocalTime.of(16, 47).toSecondOfDay()) < 180)
    }

    @Test fun alertCodes() {
        assertEquals("雷注意報", AlertCodes.of("14")!!.name)
        assertEquals(3, AlertCodes.of("03")!!.level)
        assertEquals("大雨危険警報", AlertCodes.of("43")!!.name)
        assertEquals("暴風警報", AlertCodes.of("5")!!.name)
    }

    @Test fun lifeIndexes() {
        val dir = System.getenv("HTML_DIR"); assumeTrue(!dir.isNullOrBlank() && File(dir, "tenki.html").exists())
        val list = LifeIndexParser.parse(File(dir, "tenki.html").readText())
        println(list)
        assertTrue(list.size >= 4)
        assertTrue(list.any { it.title == "洗濯" })
    }
}
