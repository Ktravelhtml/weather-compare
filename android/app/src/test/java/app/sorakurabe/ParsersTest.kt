package app.sorakurabe

import app.sorakurabe.data.TenkiParser
import app.sorakurabe.data.WeathernewsParser
import app.sorakurabe.data.YahooParser
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertTrue

/**
 * 保存した実ページで解析を確かめる（HTML_DIR を指定したときだけ動く）。
 *   HTML_DIR=... ./gradlew :app:testDebugUnitTest
 * HTML_DIR には wn.html / yahoo.html / yahoocity.html / tenki.html / tenki10d.html を置く。
 */
class ParsersTest {
    private val dir = System.getenv("HTML_DIR").orEmpty()
    private fun html(name: String): String {
        assumeTrue("HTML_DIR 未指定", dir.isNotEmpty())
        return File(dir, name).readText()
    }
    private val today: LocalDate = LocalDate.parse(System.getenv("TODAY") ?: LocalDate.now().toString())

    @Test fun weathernews() {
        val h = html("wn.html")
        val o = WeathernewsParser.overview(h, today); println("WN overview: $o")
        val hr = WeathernewsParser.hourly(h, today); println("WN hourly ${hr.points.size}: ${hr.points.take(3)} … ${hr.points.takeLast(2)}")
        assertTrue("WN hourly wind", hr.points.count { it.wind != null } >= hr.points.size / 2)
        assertTrue("WN hourly wind dir", hr.points.count { it.windDir != null } >= hr.points.size / 2)
        val w = WeathernewsParser.weekly(h, today); println("WN weekly ${w.size}: $w")
        assertTrue(o.days.isNotEmpty() && hr.points.size > 24 && w.size >= 10)
    }

    @Test fun yahoo() {
        val o = YahooParser.overview(html("yahoo.html"), today); println("Yahoo overview: $o")
        val w = YahooParser.weekly(html("yahoo.html"), today); println("Yahoo weekly ${w.size}: $w")
        val hr = YahooParser.hourly(html("yahoocity.html"), today); println("Yahoo hourly ${hr.points.size}: ${hr.points}")
        assertTrue("Yahoo hourly wind", hr.points.count { it.wind != null } >= hr.points.size / 2)
        assertTrue("Yahoo hourly dir/humidity", hr.points.count { it.windDir != null && it.humidity != null } >= hr.points.size / 2)
        assertTrue(o.days.size >= 2 && w.size >= 7 && hr.points.size >= 24 && hr.stepHours == 1)
    }

    @Test fun tenki() {
        val h = html("tenki.html")
        val o = TenkiParser.overview(h, today); println("tenki overview: $o")
        val hr = TenkiParser.hourly(h); println("tenki hourly ${hr.points.size}: ${hr.points.take(3)} … ${hr.points.takeLast(2)}")
        assertTrue("tenki hourly wind", hr.points.count { it.wind != null } >= hr.points.size / 2)
        assertTrue("tenki hourly dir/humidity", hr.points.count { it.windDir != null && it.humidity != null } >= hr.points.size / 2)
        assertTrue("tenki diff", o.days[0].highDiff != null && o.days[0].lowDiff != null && o.current?.tempDiff != null)
        val w = TenkiParser.weekly(html("tenki10d.html"), today); println("tenki weekly ${w.size}: $w")
        assertTrue(o.days.size == 2 && hr.points.size >= 48 && w.size >= 10)
    }

    @Test fun classify() {
        val cases = mapOf(
            "晴れ" to "SUN", "猛暑" to "HOT", "晴れ時々くもり" to "SUN+CLOUD~", "晴れ朝夕くもり" to "SUN+CLOUD~",
            "晴れ一時雨" to "SUN+RAIN~", "晴れのち時々くもり" to "SUN>CLOUD", "晴れのち一時雪" to "SUN>SNOW",
            "くもり" to "CLOUD", "霧" to "FOG", "曇時々晴" to "CLOUD+SUN~", "くもりのち雨" to "CLOUD>RAIN",
            "小雨" to "LIGHT_RAIN", "大雨・嵐" to "HEAVY_RAIN", "雨時々止む" to "RAIN+CLOUD~", "雨一時雪" to "RAIN+SNOW~",
            "雨のち晴れ" to "RAIN>SUN", "みぞれ" to "SLEET", "大雪・吹雪" to "HEAVY_SNOW", "雪のち雨" to "SNOW>RAIN",
            "曇り" to "CLOUD", "にわか雨" to "LIGHT_RAIN", "雷雨" to "THUNDER", "うすぐもり" to "CLOUD", "雨時々曇" to "RAIN+CLOUD~",
        )
        val bad = cases.mapNotNull { (text, want) ->
            val i = app.sorakurabe.data.WeatherClassifier.classify(text)
            val got = when {
                i == null -> "null"
                i.sub == null -> i.main.name
                i.join == app.sorakurabe.data.Join.LATER -> "${i.main}>${i.sub}"
                else -> "${i.main}+${i.sub}~"
            }
            if (got != want) "$text: $got (want $want)" else null
        }
        println("classify mismatches: $bad")
        assertTrue(bad.toString(), bad.isEmpty())
    }
}
