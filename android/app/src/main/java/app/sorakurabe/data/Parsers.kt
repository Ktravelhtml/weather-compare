package app.sorakurabe.data

import java.time.LocalDate
import java.time.LocalDateTime

/*
 * 3サイトの公開予報ページ（HTML）を共通の形に変換する。
 * 「今日・明日」は lib/scrapers.js と同じ規則で読む。
 * どこかが読めなくても例外は Repository でサイト単位に閉じ込める。
 */

private fun rx(p: String) = Regex(p, RegexOption.DOT_MATCHES_ALL)
private fun Regex.g1(s: CharSequence): String? = find(s)?.groupValues?.get(1)

internal object Html {
    private val script = rx("<script.*?</script>")
    private val style = rx("<style.*?</style>")
    private val tag = Regex("<[^>]*>")
    private val entity = Regex("&#(\\d+);")
    private val ws = Regex("\\s+")
    private val number = Regex("-?\\d+(?:\\.\\d+)?")

    fun clean(s: String?): String {
        if (s.isNullOrEmpty()) return ""
        return s.replace(script, " ").replace(style, " ").replace(tag, " ")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"")
            .replace(entity) { it.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: "" }
            .replace(ws, " ").trim()
    }

    fun num(s: String?): Double? = s?.let { number.find(it)?.value?.toDoubleOrNull() }
    fun int(s: String?): Int? = num(s)?.toInt()

    /** 「---」「--」や空欄は null（発表なし）。0% は 0 */
    fun percent(html: String?): Int? {
        val t = clean(html)
        if (t.isEmpty() || t.contains("--")) return null
        return int(t)
    }

    fun title(html: String) = clean(rx("<title>([^<]*)</title>").g1(html))

    val tableCell = rx("<td[^>]*>(.*?)</td>")
    val monthDay = Regex("(\\d{1,2})月(\\d{1,2})日")
}

/** 月日だけの日付を、今日に近い年で LocalDate にする */
internal fun resolveMonthDay(month: Int, day: Int, today: LocalDate): LocalDate? = runCatching {
    var d = LocalDate.of(today.year, month, day)
    if (d.isBefore(today.minusMonths(6))) d = d.plusYears(1)
    if (d.isAfter(today.plusMonths(6))) d = d.minusYears(1)
    d
}.getOrNull()

/** 日だけ（「7日」）の日付を、今日の前後から探す */
internal fun resolveDay(day: Int, today: LocalDate): LocalDate? =
    (-7L..20L).map { today.plusDays(it) }.firstOrNull { it.dayOfMonth == day }

private fun maxPop(p: List<Int?>): Int? = p.filterNotNull().maxOrNull()

/* ============================ tenki.jp ============================ */

object TenkiParser {
    private val TIME4 = listOf("00-06", "06-12", "12-18", "18-24")

    fun overview(html: String, today: LocalDate): Overview {
        fun pick(p: String) = Regex(p).g1(html)
        val current = Current(
            temp = Html.num(pick("amedas_temp\"?\\s*:\\s*\"(-?[\\d.]+)\"")),
            humidity = Html.num(pick("live_humidity\"?\\s*:\\s*\"(\\d+)\"")),
            pressure = Html.num(pick("live_pressure\"?\\s*:\\s*\"([\\d.]+)\"")),
            wind = Html.num(pick("amedas_wind_speed\"?\\s*:\\s*\"([\\d.]+)\"")),
            weather = pick("live_weather_telop\"?\\s*:\\s*\"([^\"]+)\""),
            tempDiff = Html.num(pick("<span class=\"diff\">\\(前日差:([+-]?[\\d.]+)℃")),
        )

        val days = mutableListOf<DayForecast>()
        for ((cls, label) in listOf("today-weather" to "今日", "tomorrow-weather" to "明日")) {
            val start = html.indexOf("<section class=\"$cls\"")
            if (start < 0) continue
            val end = html.indexOf("</section>", start)
            val sec = html.substring(start, if (end > 0) end else minOf(html.length, start + 9000))

            val dateText = Html.clean(rx("class=\"date-box\">(.*?)</div>").g1(sec))
            val dm = Html.monthDay.find(dateText)
            val weather = Html.clean(rx("class=\"weather-telop\">(.*?)</p>").g1(sec))
            val high = Html.int(Regex("class=\"high-temp temp\">\\s*<span class=\"value\">(-?\\d+)").g1(sec))
            val low = Html.int(Regex("class=\"low-temp temp\">\\s*<span class=\"value\">(-?\\d+)").g1(sec))
            val precip = rx("<tr class=\"rain-probability\">(.*?)</tr>").g1(sec)?.let { row ->
                rx("<td>(.*?)</td>").findAll(row).map { Html.percent(it.groupValues[1]) }.toList()
            } ?: emptyList()

            days += DayForecast(
                label = label,
                date = dm?.let { resolveMonthDay(it.groupValues[1].toInt(), it.groupValues[2].toInt(), today) },
                weather = weather, high = high, low = low,
                precip = precip, precipLabels = TIME4,
                highDiff = Html.int(rx("class=\"high-temp tempdiff\">\\s*\\[([+-]?\\d+)\\]").g1(sec)),
                lowDiff = Html.int(rx("class=\"low-temp tempdiff\">\\s*\\[([+-]?\\d+)\\]").g1(sec)),
            )
        }
        if (days.isEmpty()) error("予報データを抽出できませんでした")
        val location = Html.title(html).substringBefore("の今日明日の天気").ifEmpty { null }
        return Overview(location, current, days)
    }

    /** 予報ページ内の「1時間天気」表（今日・明日・明後日） */
    fun hourly(html: String): Hourly {
        val points = mutableListOf<HourPoint>()
        for (id in listOf("today", "tomorrow", "dayaftertomorrow")) {
            val i = html.indexOf("id=\"forecast-point-1h-$id\"")
            if (i < 0) continue
            val j = html.indexOf("</table>", i).let { if (it < 0) html.length else it }
            val t = html.substring(i, j)

            val dm = Regex("(\\d{4})年(\\d{1,2})月(\\d{1,2})日").find(Html.clean(rx("<tr class=\"head\"[^>]*>(.*?)</tr>").g1(t)))
                ?: continue
            val date = LocalDate.of(dm.groupValues[1].toInt(), dm.groupValues[2].toInt(), dm.groupValues[3].toInt())

            fun cells(cls: String): List<String> =
                rx("<tr class=\"$cls\"[^>]*>(.*?)</tr>").g1(t)?.let { row ->
                    Html.tableCell.findAll(row).map { it.groupValues[1] }.toList()
                } ?: emptyList()

            val hours = cells("hour").map { Html.int(Html.clean(it)) }
            val weather = cells("weather").map { c -> Html.clean(c).ifEmpty { Regex("alt=\"([^\"]*)\"").g1(c) ?: "" } }
            val temp = cells("temperature").map { Html.num(Html.clean(it)) }
            val pop = cells("prob-precip").map { Html.percent(it) }
            val rain = cells("precipitation").map { Html.num(Html.clean(it)) }
            val wind = cells("wind-speed").map { Html.num(Html.clean(it)) }
            val humidity = cells("humidity").map { Html.int(Html.clean(it)) }
            // 風向きは画像の alt（「北北東」）。表によって行の名前が違う
            val dir = cells("wind-blow").ifEmpty { cells("wind-direction") }.map { c ->
                (Regex("alt=\"([^\"]*)\"").g1(c) ?: Html.clean(c)).trim().takeIf { it in DIRS16 }
            }

            hours.forEachIndexed { k, h ->
                if (h == null) return@forEachIndexed
                points += HourPoint(
                    time = date.atStartOfDay().plusHours(h.toLong()), // 「24」は翌日0時
                    weather = weather.getOrElse(k) { "" },
                    temp = temp.getOrNull(k),
                    rainMm = rain.getOrNull(k),
                    pop = pop.getOrNull(k),
                    wind = wind.getOrNull(k),
                    windDir = dir.getOrNull(k),
                    humidity = humidity.getOrNull(k),
                )
            }
        }
        if (points.isEmpty()) error("1時間天気を抽出できませんでした")
        val location = Html.title(html).substringBefore("の今日明日の天気").ifEmpty { null }
        return Hourly(location, points.distinctBy { it.time }, stepHours = 1)
    }

    /** 10日間天気ページ */
    fun weekly(html: String, today: LocalDate): List<WeekDay> {
        val items = html.split("<dd class=\"forecast10days-actab\">").drop(1)
        val out = items.mapNotNull { item ->
            val dm = Html.monthDay.find(Html.clean(rx("<div class=\"days\">(.*?)</div>").g1(item))) ?: return@mapNotNull null
            val date = resolveMonthDay(dm.groupValues[1].toInt(), dm.groupValues[2].toInt(), today) ?: return@mapNotNull null
            WeekDay(
                date = date,
                weather = Html.clean(rx("<span class=\"forecast-telop\">(.*?)</span>").g1(item)),
                high = Html.int(Html.clean(rx("<span class=\"high-temp\">(.*?)</span>").g1(item))),
                low = Html.int(Html.clean(rx("<span class=\"low-temp\">(.*?)</span>").g1(item))),
                pop = Html.percent(rx("<div class=\"prob-precip\">(.*?)</div>").g1(item)),
            )
        }
        if (out.isEmpty()) error("10日間天気を抽出できませんでした")
        return out
    }
}

/* ============================ Yahoo!天気 ============================ */

object YahooParser {
    private val TIME4 = listOf("00-06", "06-12", "12-18", "18-24")

    fun overview(html: String, today: LocalDate): Overview {
        val location = Html.title(html).substringBefore("の天気").ifEmpty { null }
        val block = rx("<div class=\"forecastCity\">(.*?)<!--\\s*/forecastToday").g1(html) ?: html

        val anchors = rx("<p class=\"date\">(.*?)</p>").findAll(block).toList()
        if (anchors.isEmpty()) error("予報データを抽出できませんでした")

        val days = anchors.mapIndexed { i, a ->
            val chunk = block.substring(a.range.first, if (i + 1 < anchors.size) anchors[i + 1].range.first else block.length)
            val dm = Html.monthDay.find(Html.clean(a.groupValues[1]))
            val weather = rx("<p class=\"pict\">.*?alt=\"([^\"]*)\"").g1(chunk)
                ?: Html.clean(rx("<p class=\"pict\">(.*?)</p>").g1(chunk))
            val precip = rx("<tr class=\"precip\">(.*?)</tr>").g1(chunk)?.let { row ->
                rx("<td>(.*?)</td>").findAll(row).map { Html.percent(it.groupValues[1]) }.toList()
            } ?: emptyList()
            DayForecast(
                label = when (i) { 0 -> "今日"; 1 -> "明日"; else -> "明後日" },
                date = dm?.let { resolveMonthDay(it.groupValues[1].toInt(), it.groupValues[2].toInt(), today) },
                weather = weather,
                high = Html.int(Regex("class=\"high\"><em>(-?\\d+)</em>").g1(chunk)),
                low = Html.int(Regex("class=\"low\"><em>(-?\\d+)</em>").g1(chunk)),
                precip = precip,
                precipLabels = TIME4,
                wind = Html.clean(Regex("<dt>風：</dt>\\s*<dd>([^<]*)</dd>").g1(chunk)).ifEmpty { null },
                wave = Html.clean(Regex("<dt>波：</dt>\\s*<dd>([^<]*)</dd>").g1(chunk)).ifEmpty { null },
            )
        }
        // Yahoo の予報ページには現在の観測値がない
        return Overview(location, null, days)
    }

    /** 予報ページの「今日・明日」＋「週間天気」表（明後日から6日間）をつなげる */
    fun weekly(html: String, today: LocalDate): List<WeekDay> {
        val head = runCatching { overview(html, today) }.getOrNull()?.days.orEmpty().mapNotNull { d ->
            d.date?.let { WeekDay(it, d.weather, d.high, d.low, maxPop(d.precip)) }
        }

        val start = html.indexOf("class=\"yjw_table\"")
        val table = if (start < 0) "" else html.substring(start, html.indexOf("</table>", start).let { if (it < 0) html.length else it })
        val rows = rx("<tr[^>]*>(.*?)</tr>").findAll(table).map { r ->
            Html.tableCell.findAll(r.groupValues[1]).map { it.groupValues[1] }.toList().drop(1)
        }.toList()

        val week = if (rows.size >= 4) {
            val dates = rows[0].map { c -> Html.monthDay.find(Html.clean(c))?.let { resolveMonthDay(it.groupValues[1].toInt(), it.groupValues[2].toInt(), today) } }
            dates.mapIndexedNotNull { k, date ->
                date ?: return@mapIndexedNotNull null
                val wcell = rows[1].getOrElse(k) { "" }
                val tcell = rows[2].getOrElse(k) { "" }
                WeekDay(
                    date = date,
                    weather = Regex("alt=\"([^\"]*)\"").g1(wcell) ?: Html.clean(wcell),
                    high = Html.int(Regex("#ff3300\">(-?\\d+)").g1(tcell)),
                    low = Html.int(Regex("#0066ff\">(-?\\d+)").g1(tcell)),
                    pop = Html.percent(rows[3].getOrNull(k)),
                )
            }
        } else emptyList()

        val out = (head + week).distinctBy { it.date }.sortedBy { it.date }
        if (out.isEmpty()) error("週間天気を抽出できませんでした")
        return out
    }

    /**
     * 市区町村ページ（スマホ版）の1時間ごとの表。現在時刻から明日いっぱいまで。
     * 表が無いとき（PC 版が返ったとき）は3時間ごとの表を読む。
     */
    fun hourly(html: String, today: LocalDate): Hourly {
        val start = html.indexOf("<table class=\"pptWeather_hourList\">")
        if (start < 0) return hourly3h(html, today)
        val table = html.substring(start, html.indexOf("</table>", start).let { if (it < 0) html.length else it })
        val rows = rx("<tr class=\"([^\"]*)\">\\s*<th>([^<]*)</th>(.*?)</tr>").findAll(table).map { m ->
            Triple(m.groupValues[1], Html.clean(m.groupValues[2]), Html.tableCell.findAll(m.groupValues[3]).map { it.groupValues[1] }.toList())
        }.toList()
        val time = rows.firstOrNull { it.first == "time" }?.third ?: return hourly3h(html, today)

        // 時刻の行だけ「明日」の区切りセルがあるので、日付を進めながら時刻を並べる
        var date = today
        val times = mutableListOf<java.time.LocalDateTime>()
        for (c in time) {
            val t = Html.clean(c)
            if (t.contains("明日")) { date = today.plusDays(1); continue }
            val h = Html.int(t) ?: continue
            times += date.atStartOfDay().plusHours(h.toLong())
        }
        fun row(cls: String, pred: (List<String>) -> Boolean = { true }) =
            rows.firstOrNull { it.first == cls && pred(it.third) }?.third.orEmpty()
        val icon = row("icon").map { c -> Regex("alt=\"([^\"]*)\"").g1(c) ?: Html.clean(c) }
        val temp = row("temperature").map { Html.num(Html.clean(it)) }
        val precips = rows.filter { it.first == "precipitation" }.map { it.third }
        val pop = precips.firstOrNull { r -> r.any { Html.clean(it).endsWith("%") } }.orEmpty().map { Html.percent(it) }
        val mm = precips.firstOrNull { r -> r.any { Html.clean(it).endsWith("mm") } }.orEmpty().map { Html.num(Html.clean(it)) }

        // 「北北西 2 m/s」→ 北北西・2
        val windCells = row("wind").map { Html.clean(it) }
        val wind = windCells.map { Regex("([\\d.]+)\\s*m/s").find(it)?.groupValues?.get(1)?.toDoubleOrNull() }
        val dir = windCells.map { c -> c.substringBefore(' ').trim().takeIf { it in DIRS16 } }
        val humidity = row("humidity").map { Html.int(Html.clean(it)) }

        val points = times.mapIndexed { k, t ->
            HourPoint(
                t, icon.getOrElse(k) { "" }, temp.getOrNull(k), mm.getOrNull(k), pop.getOrNull(k), wind.getOrNull(k),
                windDir = dir.getOrNull(k), humidity = humidity.getOrNull(k),
            )
        }
        if (points.isEmpty()) error("1時間ごとの天気を抽出できませんでした")
        val location = Html.title(html).substringBefore("の天気").substringBefore("の1時間").ifEmpty { null }
        return Hourly(location, points, stepHours = 1)
    }

    /** 市区町村ページ（PC 版）の3時間ごとの表（今日・明日） */
    fun hourly3h(html: String, today: LocalDate): Hourly {
        val points = mutableListOf<HourPoint>()
        val starts = Regex("<table[^>]*class=\"yjw_table2\"").findAll(html).map { it.range.first }.toList()
        for (s in starts) {
            val before = html.substring(maxOf(0, s - 800), s)
            val dm = Html.monthDay.findAll(before).lastOrNull() ?: continue
            val date = resolveMonthDay(dm.groupValues[1].toInt(), dm.groupValues[2].toInt(), today) ?: continue
            val table = html.substring(s, html.indexOf("</table>", s).let { if (it < 0) html.length else it })

            val rows = rx("<tr[^>]*>(.*?)</tr>").findAll(table).associate { r ->
                val cells = Html.tableCell.findAll(r.groupValues[1]).map { it.groupValues[1] }.toList()
                Html.clean(cells.firstOrNull()) to cells.drop(1)
            }
            fun row(prefix: String) = rows.entries.firstOrNull { it.key.startsWith(prefix) }?.value.orEmpty()

            val hours = row("時刻").map { Html.int(Html.clean(it)) }
            val weather = row("天気").map { c -> Regex("alt=\"([^\"]*)\"").g1(c) ?: Html.clean(c) }
            val temp = row("気温").map { Html.num(Html.clean(it)) }
            val rain = row("降水量").map { Html.num(Html.clean(it)) }
            val humidity = row("湿度").map { Html.int(Html.clean(it)) }
            val windCells = row("風向").map { Html.clean(it) }

            hours.forEachIndexed { k, h ->
                if (h == null) return@forEachIndexed
                val w = windCells.getOrNull(k).orEmpty()
                points += HourPoint(
                    time = date.atStartOfDay().plusHours(h.toLong()),
                    weather = weather.getOrElse(k) { "" },
                    temp = temp.getOrNull(k),
                    rainMm = rain.getOrNull(k),
                    wind = Regex("(\\d+(?:\\.\\d+)?)").find(w)?.value?.toDoubleOrNull(),
                    windDir = w.substringBefore(' ').trim().takeIf { it in DIRS16 },
                    humidity = humidity.getOrNull(k),
                )
            }
        }
        if (points.isEmpty()) error("3時間ごとの天気を抽出できませんでした")
        val location = Html.title(html).substringBefore("の天気").ifEmpty { null }
        return Hourly(location, points.distinctBy { it.time }.sortedBy { it.time }, stepHours = 3)
    }
}

/* ============================ ウェザーニュース ============================ */

object WeathernewsParser {

    /** 天気アイコン番号（気象庁の天気コードに近い）を文言にする */
    fun weatherOf(code: Int?): String {
        code ?: return ""
        WN_CODES[code]?.let { return it }
        return when (code / 100) {
            1 -> "晴れ"; 2 -> "くもり"; 3 -> "雨"; 4 -> "雪"; 5 -> "晴れ"
            6 -> if (code >= 650) "小雨" else "くもり"
            8 -> "雷雨"
            else -> ""
        }
    }

    private val WN_CODES = mapOf(
        100 to "晴れ", 101 to "晴時々曇", 102 to "晴一時雨", 103 to "晴時々雨", 104 to "晴一時雪",
        110 to "晴後時々曇", 111 to "晴後曇", 112 to "晴後一時雨", 113 to "晴後時々雨", 114 to "晴後雨", 115 to "晴後雪",
        200 to "くもり", 201 to "曇時々晴", 202 to "曇一時雨", 203 to "曇時々雨", 204 to "曇一時雪",
        210 to "曇後時々晴", 211 to "曇後晴", 212 to "曇後一時雨", 213 to "曇後時々雨", 214 to "曇後雨", 215 to "曇後雪",
        300 to "雨", 301 to "雨時々晴", 302 to "雨時々止む", 303 to "雨時々雪", 311 to "雨後晴", 313 to "雨後曇", 314 to "雨後雪",
        400 to "雪", 401 to "雪時々晴", 402 to "雪時々止む", 403 to "雪時々雨", 411 to "雪後晴", 413 to "雪後曇", 414 to "雪後雨",
        550 to "猛暑", 600 to "うすぐもり", 650 to "小雨", 800 to "雷", 850 to "大雨",
    )

    private val iconCode = Regex("wxicon/(\\d+)")

    /**
     * 風の画像 wind_{強さ}_{向き}.png の向き。16 = 北、1 = 北北東 … 22.5° ずつ時計回り
     * （tenki.jp・Yahoo の同じ時刻の風向きと突き合わせて確認）。強さ 0 は静穏で向きなし
     */
    internal fun windDirOf(m: MatchResult?): String? {
        m ?: return null
        if (m.groupValues[1] == "0") return null
        val n = m.groupValues[2].toIntOrNull() ?: return null
        if (n !in 1..16) return null
        return DIRS16[n % 16]
    }

    fun overview(html: String, today: LocalDate): Overview {
        val location = Html.title(html).substringBefore("の天気予報").ifEmpty { null }

        val obs = rx("<li class=\"obs_block\">\\s*<p class=\"title\">([^<]+)</p>.*?<p class=\"value\">([^<]+)</p>")
            .findAll(html).associate { Html.clean(it.groupValues[1]) to Html.num(Html.clean(it.groupValues[2])) }

        val firstObs = html.indexOf("<li class=\"obs_block\">")
        var currentWeather = ""
        if (firstObs > 0) {
            val fig = html.lastIndexOf("<figcaption", firstObs)
            if (fig > 0) currentWeather = Html.clean(rx("<figcaption[^>]*>(.*?)</figcaption>").g1(html.substring(fig)))
        }
        val current = Current(obs["気温"], obs["湿度"], obs["気圧"], obs["風"], currentWeather.ifEmpty { null })

        val heads = rx("<h3[^>]*>(.*?)</h3>").findAll(html)
            .filter { Html.monthDay.containsMatchIn(it.groupValues[1]) }
            .map { it.range.first to Html.clean(it.groupValues[1]) }.toList()
        val startIdx = heads.indexOfFirst { it.second.contains("今日") }.coerceAtLeast(0)

        val days = mutableListOf<DayForecast>()
        var i = startIdx
        while (i < heads.size && days.size < 3) {
            val (pos, text) = heads[i]
            val chunk = html.substring(pos, if (i + 1 < heads.size) heads[i + 1].first else minOf(html.length, pos + 9000))
            i++
            val dm = Html.monthDay.find(text) ?: continue
            val weather = Html.clean(Regex("<p class=\"status pc\">([^<]*)</p>").g1(chunk))
                .ifEmpty { Html.clean(rx("<figcaption[^>]*>(.*?)</figcaption>").g1(chunk)) }
            val high = Html.int(Regex("<div class=\"high\">\\s*<dt>最高</dt>\\s*<dd>(-?\\d+)℃").g1(chunk)) ?: continue
            val low = Html.int(Regex("<div class=\"low\">\\s*<dt>最低</dt>\\s*<dd>(-?\\d+)℃").g1(chunk))
            val precip = rx("<table class=\"precipitation\">(.*?)</table>").g1(chunk)?.let { t ->
                Regex("<span>(\\d+)<span class=\"unit\">%</span></span>").findAll(t).map { it.groupValues[1].toInt() as Int? }.toList()
            } ?: emptyList()
            days += DayForecast(
                label = when (days.size) { 0 -> "今日"; 1 -> "明日"; else -> "明後日" },
                date = resolveMonthDay(dm.groupValues[1].toInt(), dm.groupValues[2].toInt(), today),
                weather = weather, high = high, low = low, precip = precip,
                precipLabels = if (precip.size == 2) listOf("午前", "午後") else listOf("00-06", "06-12", "12-18", "18-24"),
            )
        }
        if (days.isEmpty()) error("予報データを抽出できませんでした")
        return Overview(location, current, days)
    }

    /** 「1時間ごと」（過去の時間を含む。日付は「7日(月)」形式） */
    fun hourly(html: String, today: LocalDate): Hourly {
        val groups = rx("<div class=\"date\">\\s*<p>([^<]*)</p>\\s*</div>\\s*<div class=\"wx1h_content\">").findAll(html).toList()
        val points = mutableListOf<HourPoint>()
        groups.forEachIndexed { gi, g ->
            val day = Regex("(\\d{1,2})日").g1(g.groupValues[1])?.toIntOrNull() ?: return@forEachIndexed
            val date = resolveDay(day, today) ?: return@forEachIndexed
            val from = g.range.last
            val to = if (gi + 1 < groups.size) groups[gi + 1].range.first
            else html.indexOf("class=\"wx__table\"", from).let { if (it < 0) minOf(html.length, from + 80_000) else it }
            val chunk = html.substring(from, to)
            for (m in rx("<ul (?:id=\"[^\"]*\" )?class=\"list(?: past)?\">(.*?)</ul>").findAll(chunk)) {
                val it = m.groupValues[1]
                val h = Html.int(Regex("class=\"time\">\\s*<p>(\\d+)").g1(it)) ?: continue
                points += HourPoint(
                    time = date.atStartOfDay().plusHours(h.toLong()),
                    weather = weatherOf(iconCode.g1(it)?.toIntOrNull()),
                    temp = Html.num(Regex("class=\"temp\">\\s*<p>(-?[\\d.]+)").g1(it)),
                    rainMm = Html.num(Regex("class=\"rain\">\\s*<p>([\\d.]+)").g1(it)),
                    wind = Html.num(rx("class=\"wind\">.*?<p>([\\d.]+)<span>m/s").g1(it)),
                    windDir = windDirOf(Regex("wind/png/wind_(\\d+)_(\\d+)\\.png").find(it)),
                )
            }
        }
        if (points.isEmpty()) error("1時間ごとの天気を抽出できませんでした")
        val location = Html.title(html).substringBefore("の天気予報").ifEmpty { null }
        return Hourly(location, points.distinctBy { it.time }.sortedBy { it.time }, stepHours = 1)
    }

    /** 「週間」（過去の日は除く） */
    fun weekly(html: String, today: LocalDate): List<WeekDay> {
        val out = rx("<ul (?:id=\"[^\"]*\" )?class=\"wxweek_content( past)?\">(.*?)</ul>").findAll(html)
            .filter { it.groupValues[1].isEmpty() }
            .mapNotNull { m ->
                val it = m.groupValues[2]
                val day = Html.int(Regex("<p class=\"day\">(\\d+)").g1(it)) ?: return@mapNotNull null
                val date = resolveDay(day, today) ?: return@mapNotNull null
                WeekDay(
                    date = date,
                    weather = weatherOf(iconCode.g1(it)?.toIntOrNull()),
                    high = Html.int(Regex("class=\"high\">\\s*<p>(-?\\d+)").g1(it)),
                    low = Html.int(Regex("class=\"low\">\\s*<p>(-?\\d+)").g1(it)),
                    pop = Regex("class=\"rain\">\\s*<p>(\\d+)<span>%").g1(it)?.toIntOrNull(),
                )
            }.distinctBy { it.date }.toList()
        if (out.isEmpty()) error("週間天気を抽出できませんでした")
        return out
    }
}

