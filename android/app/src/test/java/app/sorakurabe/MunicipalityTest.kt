package app.sorakurabe

import app.sorakurabe.data.Municipalities
import app.sorakurabe.data.Municipality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class MunicipalityTest {
    private val table: Map<String, Municipality> =
        File("src/main/assets/municipalities.tsv").readLines().mapNotNull { l ->
            val c = l.split('\t'); if (c.size < 4) null else Municipality(c[0], c[1], c[2], c[3])
        }.associateBy { it.code }

    @Test fun exact() {
        val m = Municipalities.resolve(table, "28202")!!
        assertEquals("尼崎市", m.name); assertEquals("6/31/6310/28202", m.tenki); assertEquals("28/6310", m.yahoo)
        assertEquals("27/6200", Municipalities.resolve(table, "27127")!!.yahoo)
        // 先頭の0（北海道・茨城など）
        assertEquals("1b/1400", Municipalities.resolve(table, "01101")!!.yahoo)
        assertEquals("8", Municipalities.resolve(table, "08302")!!.yahoo.substringBefore('/'))
    }

    @Test fun wardFallsBackToCity() {
        val missing = (100..199).map { "28%03d".format(it) }.firstOrNull { it !in table && it > "28100" && it < "28112" }
        if (missing != null) assertEquals("28100", Municipalities.resolve(table, missing)!!.code)
        assertNull(Municipalities.resolve(table, "99999"))
    }

    @Test fun covers() = assert(table.size > 1800)
}

class PlacesSearchTest {
    private val table: Map<String, Municipality> =
        File("src/main/assets/municipalities.tsv").readLines().mapNotNull { l ->
            val c = l.split('\t'); if (c.size < 4) null else Municipality(c[0], c[1], c[2], c[3])
        }.associateBy { it.code }

    @Test fun search() {
        assertEquals("尼崎市", app.sorakurabe.data.Places.search(table, "尼崎").first().name)
        val sapporo = app.sorakurabe.data.Places.search(table, "札幌 中央").map { it.name }
        assertEquals(listOf("札幌市中央区"), sapporo)
        // 同じ名前は都道府県で絞れる
        assertEquals(2, app.sorakurabe.data.Places.search(table, "府中市").size)
        assertEquals("13206", app.sorakurabe.data.Places.search(table, "東京 府中").single().code)
    }
}
