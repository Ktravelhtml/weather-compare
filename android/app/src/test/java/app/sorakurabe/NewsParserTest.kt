package app.sorakurabe

import app.sorakurabe.data.NewsKind
import app.sorakurabe.data.NewsParser
import app.sorakurabe.data.dateText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class NewsParserTest {
    @Test fun parseWeathernewsCard() {
        val html = """
            <a href="/news/202612/100231/" class="card">
              <p data-text="title">12月11日(金) 各地の気温変化と最適な服装 NEW!</p>
              <p data-text="date">2026.12.10 16:31</p>
              <p data-tag="weather">気象</p>
            </a>
            <a href="/news/202612/100231/" class="dup">
              <p data-text="title">重複</p>
            </a>
        """.trimIndent()
        val items = NewsParser.weathernews(html)
        assertEquals(1, items.size)
        assertEquals("12月11日(金) 各地の気温変化と最適な服装", items[0].title)
        assertEquals("https://weathernews.jp/news/202612/100231/", items[0].url)
        assertEquals("2026-12-10T16:31:00+09:00", items[0].date)
        assertEquals("気象", items[0].category)
        assertEquals("12/10 16:31", items[0].dateText())
    }

    @Test fun parseTenkiColumnDateOnly() {
        val html = """
            <ul class="suppl-entries-list">
              <li>
                <a href="/mountain/column/123.html">
                  <p class="title">知っておきたい雲の種類 NEW</p>
                  <span class="date-time">2026/12/10</span>
                </a>
              </li>
            </ul>
        """.trimIndent()
        val items = NewsParser.tenkiList(html, "suppl-entries-list", NewsKind.COLUMN)
        assertEquals(1, items.size)
        assertEquals("知っておきたい雲の種類", items[0].title)
        assertEquals("https://tenki.jp/mountain/column/123.html", items[0].url)
        assertEquals("2026-12-10T00:00:00+09:00", items[0].date)
        assertNull(items[0].category)
        assertEquals("12/10", items[0].dateText())
    }

    @Test fun inferYearCrossBoundary() {
        val jst = ZoneId.of("Asia/Tokyo")
        val dec = ZonedDateTime.of(2026, 12, 20, 12, 0, 0, 0, jst)
        val jan = ZonedDateTime.of(2027, 1, 3, 12, 0, 0, 0, jst)
        assertEquals(2027, NewsParser.inferYear(1, dec))
        assertEquals(2026, NewsParser.inferYear(12, jan))
        assertEquals(2026, NewsParser.inferYear(12, dec))
    }
}
