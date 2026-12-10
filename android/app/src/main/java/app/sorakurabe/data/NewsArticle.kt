package app.sorakurabe.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

data class NewsArticle(
    val title: String,
    val baseUrl: String,
    val html: String,
)

object NewsArticleRepository {
    private const val TTL_MS = 10 * 60 * 1000L
    private data class Entry(val article: NewsArticle, val fetchedAt: Long)

    private val cache = ConcurrentHashMap<String, Entry>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun load(item: NewsItem, force: Boolean = false): NewsArticle {
        return locks.getOrPut(item.url) { Mutex() }.withLock {
            if (!force) {
                cache[item.url]?.let { hit ->
                    if (System.currentTimeMillis() - hit.fetchedAt < TTL_MS) return@withLock hit.article
                }
            }
            val page = PageCache.get(item.url)
            val article = NewsArticleCleaner.clean(page.html, item)
            cache[item.url] = Entry(article, System.currentTimeMillis())
            article
        }
    }
}

object NewsArticleCleaner {
    private val bodyOpenRx = Regex("""<body[^>]*>""", setOf(RegexOption.IGNORE_CASE))
    private val h1Rx = Regex("""<h1[^>]*>(.*?)</h1>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val h2Rx = Regex("""<h2[^>]*>(.*?)</h2>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val ytArrayRx = Regex("""youtube_watch_id_entries\s*=\s*\[([^\]]*)\]""")
    private val ytQuoteRx = Regex("""['"]([^'"]*)['"]""")
    private val ytPlayerRx = Regex("""<div[^>]*\bid=["']player_(\d+)["'][^>]*>\s*</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ytIdValidRx = Regex("""^[A-Za-z0-9_-]{6,20}$""")

    private val commentRx = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val scriptRx = Regex("""<script.*?</script>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val styleRx = Regex("""<style.*?</style>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val noscriptRx = Regex("""<noscript.*?</noscript>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val linkRx = Regex("""<link\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val svgRx = Regex("""<svg.*?</svg>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val formRx = Regex("""<form.*?</form>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val buttonRx = Regex("""<button.*?</button>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val inputRx = Regex("""<(?:input|select|textarea)\b[^>]*>(?:.*?</(?:select|textarea)>)?""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    private val iframeRx = Regex("""<iframe\b([^>]*)>(.*?)</iframe>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val srcAttrRx = Regex("""\bsrc=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val adWordRx = Regex("""(^|[/?._-])ads?([/?._-]|$)""", RegexOption.IGNORE_CASE)
    private val videoRx = Regex("""<video\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val linkedImgRx = Regex("""<a\b[^>]*>\s*(<img\b[^>]*>)\s*</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val imgRx = Regex("""<img\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val dataSrcRx = Regex("""\b(?:data-src|data-original)=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val dataSrcsetRx = Regex("""\bdata-srcset=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val srcsetRx = Regex("""\bsrcset=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    private const val AD_HIDE_CSS = """
header, footer, nav, aside,
.globalHeader, .footer, .breadcrumb, .main-menu, .main-link,
.ads-atf, .ad, [class*="ad-"], [class*="ads"],
[id^="topics_"], [id^="taboola"],
[class*="share"], [class*="sns"], [class*="ranking"], [class*="recommend"],
[class*="related"], [class*="banner"], [class*="pickup"], [class*="profile"],
[class*="author-box"], [class*="link-entries"], [class*="sub-column"],
[class*="newslist"], [class*="previous-article"], [class*="next-article"],
[data-component="a-share"], [data-content="tag"],
.forecaster-author-box, .forecaster-preferred-source,
.forecaster-article-link-entries-wrap, .forecaster-article-profile-wrap,
.suppl-article-link-entries, .suppl-article-profile-wrap,
.suppl-author-article-list-wrap, .common-sub-column-entries-square,
.related-photos {
  display: none !important;
}"""

    private fun escapeAttr(s: String): String =
        s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    private fun resolveUrl(src: String, base: String): String =
        runCatching { URI(base).resolve(src).toString() }.getOrDefault(src)

    fun clean(rawHtml: String, item: NewsItem): NewsArticle {
        val ytIds = ytArrayRx.find(rawHtml)?.groupValues?.get(1)?.let { arr ->
            ytQuoteRx.findAll(arr).map { it.groupValues[1].trim() }.toList()
        }.orEmpty()

        val startMarkers = when {
            item.source == "weathernews" -> listOf("<h1")
            item.kind == NewsKind.FORECASTER -> listOf("""<h2 class="forecaster-article-h2"""")
            item.kind == NewsKind.COLUMN -> listOf("""<h2 class="suppl-article-h2"""")
            else -> listOf("""<div class="news-article-body"""")
        }
        val endMarkers = when {
            item.source == "weathernews" -> listOf("""<section class="newslist""")
            item.kind == NewsKind.FORECASTER -> listOf(
                """<section class="forecaster-article-link-entries-wrap"""",
                """<div class="forecaster-article-profile-wrap"""",
            )
            item.kind == NewsKind.COLUMN -> listOf(
                """<div class="previous-article""",
                """<section class="suppl-article-link-entries"""",
                """<div class="suppl-article-profile-wrap"""",
            )
            else -> listOf("""<div class="previous-article""", """<div class="news-profile""")
        }

        var start = -1
        for (m in startMarkers) {
            val idx = rawHtml.indexOf(m)
            if (idx >= 0) { start = idx; break }
        }
        if (start < 0) {
            start = bodyOpenRx.find(rawHtml)?.let { it.range.last + 1 } ?: 0
        }

        var end = -1
        for (m in endMarkers) {
            val idx = rawHtml.indexOf(m, start + 1)
            if (idx > start && (end < 0 || idx < end)) end = idx
        }
        if (end < 0) end = minOf(rawHtml.length, start + 60_000)

        var body = rawHtml.substring(start, end)

        val extractedTitle = when {
            item.source == "weathernews" -> h1Rx.find(body)?.groupValues?.get(1)
            else -> h2Rx.find(body)?.groupValues?.get(1) ?: h1Rx.find(rawHtml)?.groupValues?.get(1)
        }?.let { Html.clean(it) }.orEmpty()
        val title = extractedTitle.ifEmpty { item.title }

        if (item.source == "weathernews") {
            body = h1Rx.replaceFirst(body, "")
        } else if (item.kind == NewsKind.FORECASTER || item.kind == NewsKind.COLUMN) {
            body = h2Rx.replaceFirst(body, "")
        }

        if (ytIds.isNotEmpty()) {
            body = ytPlayerRx.replace(body) { m ->
                val idx = (m.groupValues[1].toIntOrNull() ?: 0) - 1
                val vid = ytIds.getOrNull(idx).orEmpty()
                if (vid.isEmpty() || !ytIdValidRx.matches(vid)) ""
                else """<iframe src="https://www.youtube-nocookie.com/embed/$vid" width="100%" height="220" frameborder="0" allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share" allowfullscreen></iframe>"""
            }
        }

        body = body
            .replace(commentRx, "")
            .replace(scriptRx, "")
            .replace(styleRx, "")
            .replace(noscriptRx, "")
            .replace(linkRx, "")
            .replace(svgRx, "")
            .replace(formRx, "")
            .replace(buttonRx, "")
            .replace(inputRx, "")

        body = iframeRx.replace(body) { m ->
            val attrs = m.groupValues[1]
            val inner = m.groupValues[2]
            val src = srcAttrRx.find(attrs)?.groupValues?.get(1).orEmpty()
            if (src.isEmpty()) return@replace ""
            val lower = src.lowercase()
            if ("googletagmanager" in lower || "doubleclick" in lower || adWordRx.containsMatchIn(lower)) return@replace ""
            val isMedia = "youtube.com" in lower || "youtube-nocookie.com" in lower || "vimeo.com" in lower || "twitter.com" in lower || "x.com" in lower
            if (!isMedia) return@replace ""
            var nextAttrs = attrs.replace("youtube.com/embed/", "youtube-nocookie.com/embed/", ignoreCase = true)
            if (!nextAttrs.contains("allowfullscreen", ignoreCase = true)) nextAttrs += " allowfullscreen"
            "<iframe$nextAttrs>$inner</iframe>"
        }

        body = videoRx.replace(body) { m ->
            var next = m.groupValues[1]
            if (!next.contains("controls", ignoreCase = true)) next += " controls"
            if (!next.contains("playsinline", ignoreCase = true)) next += " playsinline"
            "<video$next>"
        }

        body = linkedImgRx.replace(body) { it.groupValues[1] }

        body = imgRx.replace(body) { m ->
            var next = m.groupValues[1]
            dataSrcRx.find(next)?.groupValues?.get(1)?.let { ds ->
                val abs = escapeAttr(resolveUrl(ds, item.url))
                next = if (srcAttrRx.containsMatchIn(next)) srcAttrRx.replace(next, """src="$abs"""")
                else """$next src="$abs""""
            }
            dataSrcsetRx.find(next)?.groupValues?.get(1)?.let { dss ->
                if (!srcsetRx.containsMatchIn(next)) next += """ srcset="${escapeAttr(dss)}""""
            }
            val curSrc = srcAttrRx.find(next)?.groupValues?.get(1)
            if (curSrc.isNullOrEmpty() || curSrc.startsWith("data:")) {
                val ss = srcsetRx.find(next)?.groupValues?.get(1)
                val first = ss?.split(",")?.firstOrNull()?.trim()?.split(Regex("\\s+"))?.firstOrNull()
                if (!first.isNullOrEmpty()) {
                    val abs = escapeAttr(resolveUrl(first, item.url))
                    next = if (curSrc != null) srcAttrRx.replace(next, """src="$abs"""")
                    else """$next src="$abs""""
                }
            } else if (!curSrc.startsWith("http://") && !curSrc.startsWith("https://")) {
                val abs = escapeAttr(resolveUrl(curSrc, item.url))
                next = srcAttrRx.replace(next, """src="$abs"""")
            }
            if (!next.contains("loading=", ignoreCase = true)) next += """ loading="lazy""""
            if (!next.contains("decoding=", ignoreCase = true)) next += """ decoding="async""""
            "<img$next>"
        }

        val html = """<!doctype html>
<html lang="ja">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <base href="${escapeAttr(item.url)}">
  <style>
    :root { color-scheme: light dark; }
    body {
      margin: 0; padding: 16px 16px 40px;
      font-family: -apple-system, BlinkMacSystemFont, "Hiragino Sans",
                   "Noto Sans JP", "Yu Gothic", sans-serif;
      font-size: 16px; line-height: 1.9;
      color: #1a1a1a; background: #fff;
      word-break: break-word; overflow-wrap: anywhere;
    }
    h1 { font-size: 22px; line-height: 1.45; margin: 0 0 8px; }
    h2 { font-size: 19px; line-height: 1.5; margin: 28px 0 8px; }
    h3 { font-size: 17px; line-height: 1.5; margin: 22px 0 6px; }
    p { margin: 0 0 14px; }
    a { color: #0b74d1; }
    img { max-width: 100%; height: auto; border-radius: 8px; }
    figure { margin: 16px 0; }
    figcaption { font-size: 12px; opacity: .7; }
    video, iframe { max-width: 100%; }
    iframe { width: 100%; aspect-ratio: 16 / 9; height: auto; border: 0; }
    table { width: 100%; border-collapse: collapse; }
    th, td { border: 1px solid #ddd; padding: 6px; }
    blockquote { margin: 16px 0; padding: 8px 14px; border-left: 3px solid #ccc; }
    $AD_HIDE_CSS
    @media (prefers-color-scheme: dark) {
      body { color: #e8e8e8; background: #121212; }
      a { color: #6cb6ff; }
      th, td { border-color: #444; }
      blockquote { border-left-color: #555; }
    }
  </style>
</head>
<body>
$body
</body>
</html>"""

        return NewsArticle(title = title, baseUrl = item.url, html = html)
    }
}
