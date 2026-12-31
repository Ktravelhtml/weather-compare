package app.sorakurabe.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.TimeoutCancellationException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * 公開予報ページの取得。ページ（URL）ごとに5分キャッシュするので、
 * 何度更新しても各ページへのアクセスは5分に1回まで。
 */
object PageCache {
    const val TTL_MS = 5 * 60 * 1000L
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    /** Yahoo!天気の1時間ごとはスマホ版ページにだけある */
    private const val UA_MOBILE =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    data class Page(val html: String, val fetchedAt: Long, val cached: Boolean)

    private val pages = ConcurrentHashMap<String, Page>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun get(url: String, mobile: Boolean = false): Page {
        val dayKey = LocalDate.now(JST).toString()
        val key = if (mobile) "$dayKey|sp|$url" else "$dayKey|$url"
        return locks.getOrPut(key) { Mutex() }.withLock {
            pages[key]?.let { if (System.currentTimeMillis() - it.fetchedAt < TTL_MS) return@withLock it.copy(cached = true) }
            val html = download(url, mobile)
            Page(html, System.currentTimeMillis(), cached = false).also { pages[key] = it }
        }
    }

    private suspend fun download(url: String, mobile: Boolean): String = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", if (mobile) UA_MOBILE else UA)
            conn.setRequestProperty("Accept-Language", "ja,en;q=0.9")
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            val charset = conn.contentType?.substringAfter("charset=", "")?.substringBefore(';')?.trim()
                ?.ifEmpty { null } ?: "UTF-8"
            conn.inputStream.use { it.readBytes().toString(charset(charset)) }
        } finally {
            conn.disconnect()
        }
    }
}

object WeatherRepository {

    private fun today(): LocalDate = LocalDate.now(JST)

    suspend fun overview(city: City) = load(city, city::overviewUrl, aiExtract = { it.overview }) { s, html, today ->
        when (s) {
            Source.WEATHERNEWS -> WeathernewsParser.overview(html, today)
            Source.YAHOO -> YahooParser.overview(html, today)
            Source.TENKI -> TenkiParser.overview(html, today)
            Source.SORAKURABE_AI -> error("unreachable")
        }
    }

    suspend fun hourly(city: City) = load(city, city::hourlyUrl, mobile = { it == Source.YAHOO }, aiExtract = { it.hourly }) { s, html, today ->
        when (s) {
            Source.WEATHERNEWS -> WeathernewsParser.hourly(html, today)
            Source.YAHOO -> YahooParser.hourly(html, today)
            Source.TENKI -> TenkiParser.hourly(html)
            Source.SORAKURABE_AI -> error("unreachable")
        }
    }

    suspend fun weekly(city: City) = load(city, city::weeklyUrl, aiExtract = { it.weekly }) { s, html, today ->
        when (s) {
            Source.WEATHERNEWS -> WeathernewsParser.weekly(html, today)
            Source.YAHOO -> YahooParser.weekly(html, today)
            Source.TENKI -> TenkiParser.weekly(html, today)
            Source.SORAKURABE_AI -> error("unreachable")
        }
    }

    /** 4ソース（国内3サイト＋ソラクラベAI）を並列に取得・解析。失敗はソース単位で Failed にする */
    private suspend fun <T> load(
        city: City,
        urlOf: (Source) -> String,
        mobile: (Source) -> Boolean = { false },
        aiExtract: (AiFullPayload) -> T,
        parse: (Source, String, LocalDate) -> T,
    ): Bundle<T> = coroutineScope {
        val today = today()
        val jobs = ACTIVE_SOURCES.associateWith { s ->
            async {
                runCatching {
                    if (s == Source.SORAKURABE_AI) {
                        val payload = try {
                            withTimeout(18_000) { SoraKurabeAIRepository.load(city) }
                        } catch (e: TimeoutCancellationException) {
                            error("タイムアウト")
                        }
                        if (!payload.enabled) error("DISABLED")
                        val metaPage = PageCache.Page("", payload.fetchedAt, payload.cached)
                        metaPage to aiExtract(payload)
                    } else {
                        val page = try {
                            withTimeout(20_000) { PageCache.get(urlOf(s), mobile(s)) }
                        } catch (e: TimeoutCancellationException) {
                            error("タイムアウト")
                        }
                        val data = withContext(Dispatchers.Default) { parse(s, page.html, today) }
                        page to data
                    }
                }
            }
        }
        val done = jobs.mapValues { it.value.await() }
        val pages = done.values.mapNotNull { it.getOrNull()?.first }
        Bundle(
            results = done.mapValues { (_, r) ->
                r.fold(
                    onSuccess = { SourceResult.Ok(it.second) },
                    onFailure = { SourceResult.Failed(errorText(it)) },
                )
            },
            fetchedAt = pages.minOfOrNull { it.fetchedAt } ?: System.currentTimeMillis(),
            cached = pages.isNotEmpty() && pages.all { it.cached },
        )
    }

    private fun errorText(e: Throwable): String = when (e) {
        is UnknownHostException -> "ネットワークに接続できません"
        is SocketTimeoutException -> "タイムアウト"
        else -> e.message ?: e.javaClass.simpleName
    }
}
