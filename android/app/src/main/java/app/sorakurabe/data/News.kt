package app.sorakurabe.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.time.OffsetDateTime
import java.time.ZonedDateTime

enum class NewsKind(val label: String) {
    NEWS("ニュース"),
    FORECASTER("解説"),
    COLUMN("コラム"),
}

data class NewsItem(
    val source: String,        // "weathernews" / "tenki"
    val kind: NewsKind,
    val title: String,
    val url: String,
    val date: String?,         // +09:00 付き ISO。不明なら null
    val category: String?,
    val image: String? = null,
)

data class NewsSource(
    val key: String,
    val label: String,
    val ok: Boolean,
    val items: List<NewsItem> = emptyList(),
    val error: String? = null,
)

data class NewsBundle(
    val fetchedAt: Long,
    val cached: Boolean,
    val sources: List<NewsSource>,
)

fun NewsItem.dateText(): String? {
    val d = date?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() } ?: return null
    val md = "${d.monthValue}/${d.dayOfMonth}"
    return if (kind == NewsKind.COLUMN) md
    else "$md ${d.hour}:${d.minute.toString().padStart(2, '0')}"
}

object NewsParser {
    private val wnCard = Regex("""<a href="(/news/\d{6}/\d+/)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val wnTitle = Regex("""<p data-text="title">(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
    private val wnDate = Regex("""<p data-text="date">(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
    private val wnTag = Regex("""<p data-tag="[^"]*">(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)

    private val tenkiLink = Regex("""<a href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val tenkiTitle = Regex("""<p class="title">(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
    private val tenkiDate = Regex("""<span class="date-time">(.*?)</span>""", RegexOption.DOT_MATCHES_ALL)
    private val tenkiLabel = Regex("""<span class="label">(.*?)</span>""", RegexOption.DOT_MATCHES_ALL)
    private val tenkiType = Regex("""<span class="type">(.*?)</span>""", RegexOption.DOT_MATCHES_ALL)

    private val newSuffix = Regex("""\s*NEW!?\s*$""", RegexOption.IGNORE_CASE)
    private val imgSrcRx = Regex("""<img[^>]+(?:data-src|data-original|src)="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val imgSrcSingleRx = Regex("""<img[^>]+src='([^']+)'""", RegexOption.IGNORE_CASE)
    private val wnDateRx = Regex("""(\d{4})\.(\d{1,2})\.(\d{1,2})\s+(\d{1,2}):(\d{2})""")

    private fun extractImage(body: String, base: String): String? {
        val raw = imgSrcRx.find(body)?.groupValues?.get(1)
            ?: imgSrcSingleRx.find(body)?.groupValues?.get(1)
            ?: return null
        if (raw.isBlank() || raw.startsWith("data:")) return null
        return absolute(raw, base)
    }
    private val tenkiFullDateRx = Regex("""(\d{4})/(\d{1,2})/(\d{1,2})""")
    private val tenkiShortDateRx = Regex("""(\d{1,2})/(\d{1,2})(?:\([^)]*\))?\s*(\d{1,2}):(\d{2})""")

    private fun cleanTitle(raw: String?): String =
        Html.clean(raw).replace(newSuffix, "").trim()

    private fun absolute(href: String, base: String): String =
        runCatching { URI(base).resolve(href).toString() }.getOrDefault(href)

    internal fun inferYear(month: Int, now: ZonedDateTime = ZonedDateTime.now(JST)): Int {
        val y = now.year
        val m = now.monthValue
        if (m == 12 && month <= 2) return y + 1
        if (m == 1 && month >= 11) return y - 1
        return y
    }

    internal fun parseWnDate(text: String): String? {
        val m = wnDateRx.find(text) ?: return null
        val y = m.groupValues[1].toInt()
        val mo = m.groupValues[2].toInt()
        val d = m.groupValues[3].toInt()
        val h = m.groupValues[4].toInt()
        val min = m.groupValues[5].toInt()
        return runCatching {
            OffsetDateTime.of(y, mo, d, h, min, 0, 0, java.time.ZoneOffset.ofHours(9)).toString()
                .let { iso -> if (iso.length == 22) iso.substring(0, 16) + ":00+09:00" else iso }
        }.getOrNull()
    }

    internal fun parseTenkiDate(text: String, now: ZonedDateTime = ZonedDateTime.now(JST)): String? {
        tenkiFullDateRx.find(text)?.let { m ->
            val y = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt().toString().padStart(2, '0')
            val d = m.groupValues[3].toInt().toString().padStart(2, '0')
            return "$y-$mo-${d}T00:00:00+09:00"
        }
        val m = tenkiShortDateRx.find(text) ?: return null
        val mo = m.groupValues[1].toInt()
        val d = m.groupValues[2].toInt()
        val h = m.groupValues[3].toInt()
        val min = m.groupValues[4].toInt()
        val y = inferYear(mo, now)
        return "%04d-%02d-%02dT%02d:%02d:00+09:00".format(y, mo, d, h, min)
    }

    fun weathernews(html: String): List<NewsItem> {
        val items = mutableListOf<NewsItem>()
        val seen = HashSet<String>()
        for (m in wnCard.findAll(html)) {
            val href = m.groupValues[1]
            if (!seen.add(href)) continue
            val body = m.groupValues[2]
            val title = cleanTitle(wnTitle.find(body)?.groupValues?.get(1))
            if (title.isEmpty()) {
                seen.remove(href)
                continue
            }
            val dateRaw = Html.clean(wnDate.find(body)?.groupValues?.get(1))
            val cat = Html.clean(wnTag.find(body)?.groupValues?.get(1)).ifEmpty { null }
            items += NewsItem(
                source = "weathernews",
                kind = NewsKind.NEWS,
                title = title,
                url = absolute(href, "https://weathernews.jp"),
                date = parseWnDate(dateRaw),
                category = cat,
                image = extractImage(body, "https://weathernews.jp"),
            )
        }
        if (items.isEmpty()) error("ニュースを抽出できませんでした")
        return items
    }

    fun tenkiList(html: String, marker: String, kind: NewsKind): List<NewsItem> {
        val start = html.indexOf(marker)
        if (start < 0) error("一覧が見つかりませんでした")
        val end = html.indexOf("</ul>", start)
        val block = html.substring(start, if (end > 0) end else minOf(html.length, start + 20_000))

        val items = mutableListOf<NewsItem>()
        val seen = HashSet<String>()
        for (m in tenkiLink.findAll(block)) {
            val href = m.groupValues[1]
            val body = m.groupValues[2]
            val title = cleanTitle(tenkiTitle.find(body)?.groupValues?.get(1))
            if (title.isEmpty() || !seen.add(href)) continue
            val dateRaw = Html.clean(tenkiDate.find(body)?.groupValues?.get(1))
            val catRaw = tenkiLabel.find(body)?.groupValues?.get(1)
                ?: tenkiType.find(body)?.groupValues?.get(1)
            val cat = Html.clean(catRaw).ifEmpty { null }
            items += NewsItem(
                source = "tenki",
                kind = kind,
                title = title,
                url = absolute(href, "https://tenki.jp"),
                date = parseTenkiDate(dateRaw),
                category = cat,
                image = extractImage(body, "https://tenki.jp"),
            )
        }
        if (items.isEmpty()) error("記事を抽出できませんでした")
        return items
    }

    internal fun capAndSort(items: List<NewsItem>): List<NewsItem> {
        val sorted = items.sortedByDescending { it.date ?: "" }
        val byKind = LinkedHashMap<NewsKind, MutableList<NewsItem>>()
        for (it in sorted) {
            val list = byKind.getOrPut(it.kind) { mutableListOf() }
            if (list.size < 3) list += it
        }
        return byKind.values.flatten().sortedByDescending { it.date ?: "" }
    }
}

object NewsRepository {
    const val TTL_MS = 10 * 60 * 1000L

    private val mutex = Mutex()
    private var cachedBundle: NewsBundle? = null
    private var cachedAt: Long = 0L

    private data class FeedDef(
        val key: String,
        val sourceKey: String,
        val url: String,
        val parse: (String) -> List<NewsItem>,
    )

    private val feeds = listOf(
        FeedDef("weathernews", "weathernews", "https://weathernews.jp/news/") {
            NewsParser.weathernews(it)
        },
        FeedDef("tenki-news", "tenki", "https://tenki.jp/news/") {
            NewsParser.tenkiList(it, "news-entries-list", NewsKind.NEWS)
        },
        FeedDef("tenki-forecaster", "tenki", "https://tenki.jp/forecaster/") {
            NewsParser.tenkiList(it, "forecaster-diary-entries-list", NewsKind.FORECASTER)
        },
        FeedDef("tenki-suppl", "tenki", "https://tenki.jp/suppl/entries/") {
            NewsParser.tenkiList(it, "suppl-entries-list", NewsKind.COLUMN)
        },
    )

    suspend fun load(force: Boolean = false): NewsBundle = mutex.withLock {
        val now = System.currentTimeMillis()
        cachedBundle?.let { hit ->
            if (!force && now - cachedAt < TTL_MS) return@withLock hit.copy(cached = true)
        }

        val feedResults = coroutineScope {
            feeds.map { f ->
                async {
                    val res = runCatching {
                        val page = PageCache.get(f.url)
                        f.parse(page.html).take(5)
                    }
                    Triple(f, res.getOrNull(), res.exceptionOrNull()?.message)
                }
            }.map { it.await() }
        }

        val wnItems = mutableListOf<NewsItem>()
        val wnErrors = mutableListOf<String>()
        val tkItems = mutableListOf<NewsItem>()
        val tkErrors = mutableListOf<String>()

        for ((feed, items, err) in feedResults) {
            if (items != null) {
                if (feed.sourceKey == "weathernews") wnItems += items else tkItems += items
            } else if (err != null) {
                if (feed.sourceKey == "weathernews") wnErrors += err else tkErrors += err
            }
        }

        val wnFinal = NewsParser.capAndSort(wnItems)
        val tkFinal = NewsParser.capAndSort(tkItems)

        val sources = listOf(
            NewsSource(
                key = "weathernews",
                label = "ウェザーニュース",
                ok = wnFinal.isNotEmpty(),
                items = wnFinal,
                error = if (wnFinal.isEmpty()) wnErrors.firstOrNull() ?: "取得できませんでした" else null,
            ),
            NewsSource(
                key = "tenki",
                label = "tenki.jp",
                ok = tkFinal.isNotEmpty(),
                items = tkFinal,
                error = if (tkFinal.isEmpty()) tkErrors.firstOrNull() ?: "取得できませんでした" else null,
            ),
        )

        val bundle = NewsBundle(fetchedAt = System.currentTimeMillis(), cached = false, sources = sources)
        cachedBundle = bundle
        cachedAt = bundle.fetchedAt
        bundle
    }
}
