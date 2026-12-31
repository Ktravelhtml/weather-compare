package app.sorakurabe.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.sorakurabe.data.AiFullPayload
import app.sorakurabe.data.Bundle
import app.sorakurabe.data.City
import app.sorakurabe.data.Hourly
import app.sorakurabe.data.Nowcast
import app.sorakurabe.data.Extras
import app.sorakurabe.data.ExtrasRepository
import app.sorakurabe.data.ClothingAdvice
import app.sorakurabe.data.ComfortCalculator
import app.sorakurabe.data.ConsensusAnalyzer
import app.sorakurabe.data.ConsensusReport
import app.sorakurabe.data.DisasterBundle
import app.sorakurabe.data.DisasterRepository
import app.sorakurabe.data.EnvironmentBundle
import app.sorakurabe.data.EnvironmentRepository
import app.sorakurabe.data.NowcastRepository
import app.sorakurabe.data.NewsBundle
import app.sorakurabe.data.NewsRepository
import app.sorakurabe.data.Overview
import app.sorakurabe.data.PressureForecast
import app.sorakurabe.data.PressureRepository
import app.sorakurabe.data.SoraAIMessage
import app.sorakurabe.data.SoraAIService
import app.sorakurabe.data.SoraKurabeAIRepository
import app.sorakurabe.data.Source
import app.sorakurabe.data.SourceResult
import app.sorakurabe.data.WeekDay
import app.sorakurabe.data.WeatherRepository
import app.sorakurabe.data.cityOf
import app.sorakurabe.data.Geo
import app.sorakurabe.data.HERE_ID
import app.sorakurabe.data.CityPrefs
import app.sorakurabe.data.Municipalities
import app.sorakurabe.data.Municipality
import app.sorakurabe.data.PLACE_PREFIX
import app.sorakurabe.data.PlaceStore
import app.sorakurabe.data.Places
import app.sorakurabe.data.toCity
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import app.sorakurabe.widget.WidgetRenderer
import app.sorakurabe.notify.RainAlert
import kotlinx.coroutines.withTimeout
import java.net.UnknownHostException

/** 取得単位（ページのまとまり） */
enum class Feed(val staleMs: Long) {
    OVERVIEW(10 * 60_000L),
    HOURLY(10 * 60_000L),
    WEEKLY(10 * 60_000L),
    /** ナウキャストは5分ごとに更新される */
    RADAR(5 * 60_000L),
    /** 警報・天気概況・生活指数・日の出入り */
    EXTRAS(10 * 60_000L),
    /** 気圧・体感温度・UV (Open-Meteo) */
    PRESSURE(15 * 60_000L),
    /** 天気図・台風・大気質/黄砂・レーダー追加レイヤー */
    ENV(10 * 60_000L),
}

/** 画面下のタブ。先頭の feed がその画面の主データ */
enum class Tab(val label: String, val feeds: List<Feed>) {
    TODAY("天気", listOf(Feed.OVERVIEW, Feed.HOURLY, Feed.EXTRAS, Feed.PRESSURE, Feed.ENV)),
    RADAR("レーダー", listOf(Feed.RADAR, Feed.ENV)),
    DISASTER("防災", listOf(Feed.EXTRAS, Feed.ENV)),
    NEWS("ニュース", emptyList()),
    AI("ソラAI", emptyList()),
}

/** 天気画面のカード内の切り替え（ウェザーニュースのアプリと同じ並び） */
enum class Seg(val label: String, val feed: Feed) {
    FIVE("5分ごと", Feed.RADAR),
    HOURLY("1時間ごと", Feed.HOURLY),
    DAYS("今日明日", Feed.OVERVIEW),
    WEEK("週間", Feed.WEEKLY),
}

/** 取得状態。読み込み中も前のデータは残す（ちらつき防止） */
data class FeedState<D>(
    val data: D? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val loadedAt: Long = 0,
    val cityId: String? = null,
)

/** ニュース取得状態（都市に依存しない） */
data class NewsState(
    val data: NewsBundle? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val loadedAt: Long = 0,
)

data class UiState(
    val city: City,
    val tab: Tab = Tab.TODAY,
    val seg: Seg = Seg.HOURLY,
    val overview: FeedState<Bundle<Overview>> = FeedState(),
    val hourly: FeedState<Bundle<Hourly>> = FeedState(),
    val weekly: FeedState<Bundle<List<WeekDay>>> = FeedState(),
    val radar: FeedState<Nowcast> = FeedState(),
    val extras: FeedState<Extras> = FeedState(),
    val pressure: FeedState<PressureForecast> = FeedState(),
    val env: FeedState<EnvironmentBundle> = FeedState(),
    val news: NewsState = NewsState(),
    val disaster: FeedState<DisasterBundle> = FeedState(),
    val aiBriefing: String? = null,
    val aiBriefingCityId: String? = null,
    val aiBriefingLoading: Boolean = false,
    val aiBriefingError: String? = null,
    val aiChatMessages: List<SoraAIMessage> = emptyList(),
    val aiChatLoading: Boolean = false,
    /** 独自AI予報（SoraKurabe Blend）の根拠・重み・30日成績表 */
    val aiMeta: AiFullPayload? = null,
    /** 現在地を調べている */
    val locating: Boolean = false,
    /** 登録地点 */
    val places: List<City> = emptyList(),
    /** 地点を追加中 */
    val adding: Boolean = false,
    val locError: String? = null,
) {
    val isHere: Boolean get() = city.id == HERE_ID

    fun stateOf(f: Feed): FeedState<*> = when (f) {
        Feed.OVERVIEW -> overview
        Feed.HOURLY -> hourly
        Feed.WEEKLY -> weekly
        Feed.RADAR -> radar
        Feed.EXTRAS -> extras
        Feed.PRESSURE -> pressure
        Feed.ENV -> env
    }

    val consensusReport: ConsensusReport?
        get() = ConsensusAnalyzer.analyze(overview.data, hourly.data)

    val clothingAdvice: ClothingAdvice?
        get() {
            val ov = overview.data?.results.orEmpty()
            val ok = Source.entries.associateWith { (ov[it] as? SourceResult.Ok)?.data }
            val cur = ok[Source.TENKI]?.current?.takeIf { it.temp != null } ?: ok[Source.WEATHERNEWS]?.current
            val todays = ok.values.mapNotNull { it?.days?.firstOrNull() }
            val highs = todays.mapNotNull { it.high }
            val lows = todays.mapNotNull { it.low }
            val avgHigh = if (highs.isNotEmpty()) highs.sum() / highs.size else null
            val avgLow = if (lows.isNotEmpty()) lows.sum() / lows.size else null
            val hr = hourly.data?.results.orEmpty()
            val wind = cur?.wind
                ?: (hr[Source.WEATHERNEWS] as? SourceResult.Ok)?.data?.points?.firstOrNull()?.wind
                ?: (hr[Source.TENKI] as? SourceResult.Ok)?.data?.points?.firstOrNull()?.wind
            return ComfortCalculator.evaluate(
                temp = cur?.temp,
                humidity = cur?.humidity,
                windMs = wind,
                openMeteoApparent = pressure.data?.currentApparentTemp,
                dailyHigh = avgHigh,
                dailyLow = avgLow,
            )
        }

    /** 今のタブの主データ */
    val primary: FeedState<*>? get() = tab.feeds.firstOrNull()?.let { stateOf(it) }
    /** いま画面に出ているデータ */
    val activeFeeds: List<Feed> get() = if (tab == Tab.TODAY) (tab.feeds + seg.feed).distinct() else tab.feeds
    val anyLoading: Boolean get() =
        activeFeeds.any { stateOf(it).loading } ||
            (tab == Tab.NEWS && (news.loading || disaster.loading)) ||
            (tab == Tab.AI && aiBriefingLoading)
}

class WeatherViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("sorakurabe", Context.MODE_PRIVATE)
    private val store = PlaceStore(prefs)
    private val table by lazy { Municipalities.load(app) }

    private fun savedPlaces(): List<City> =
        store.all().mapNotNull { sv -> table[sv.code]?.toCity(sv.lat, sv.lon) }

    private val _state = MutableStateFlow(
        // 起動時はいつも「今日」から（地域だけ覚えておく）
        UiState(city = initialCity(), places = savedPlaces())
    )
    val state: StateFlow<UiState> = _state

    private val jobs = mutableMapOf<Feed, Job>()
    private var aiBriefingJob: Job? = null
    private var newsJob: Job? = null
    private var disasterJob: Job? = null

    private var locatedAt = 0L

    init {
        if (prefs.getString(KEY_CITY, null) == HERE_ID && hasLocationPermission()) {
            // 前回の現在地ですぐ表示し、裏で位置を確かめる
            if (_state.value.isHere) loadTab(force = true)
            refreshLocation()
        } else {
            loadTab(force = true)
        }
        loadNews(force = true)
        loadDisaster(force = true)
    }

    private fun initialCity(): City = CityPrefs.current(getApplication())

    fun hasLocationPermission() = ContextCompat.checkSelfPermission(
        getApplication(), Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

    /** 地域選択で「現在地」を選んだとき（権限は画面側で取ってから呼ぶ） */
    fun useLocation() {
        prefs.edit().putString(KEY_CITY, HERE_ID).apply()
        refreshLocation()
    }

    /** 位置を取り直し、市区町村が変わっていれば読み直す */
    fun refreshLocation() {
        if (_state.value.locating) return
        _state.update { it.copy(locating = true, locError = null) }
        viewModelScope.launch {
            try {
                val loc = Geo.currentLocation(getApplication()) ?: error("現在地を取得できませんでした（位置情報がオフかもしれません）")
                val c = withTimeout(20_000) { Geo.cityAt(getApplication(), loc.latitude, loc.longitude) }
                locatedAt = System.currentTimeMillis()
                prefs.edit()
                    .putString("here_name", c.name).putString("here_tenki", c.tenki).putString("here_yahoo", c.yahoo)
                    .putString("here_ycity", c.yahooCity).putString("here_lat", c.lat.toString()).putString("here_lon", c.lon.toString())
                    .apply()
                if (prefs.getString(KEY_CITY, null) != HERE_ID) return@launch // その間に別の地域が選ばれた
                val old = _state.value.city
                val same = old.id == HERE_ID && old.tenki == c.tenki && old.yahooCity == c.yahooCity
                _state.update { it.copy(city = c, locating = false) }
                if (!same) {
                    Feed.entries.forEach { jobs.remove(it)?.cancel() }
                    // 前の場所のデータを残さない
                    _state.update { it.copy(overview = FeedState(), hourly = FeedState(), weekly = FeedState(), radar = FeedState(), extras = FeedState()) }
                    loadTab(force = true)
                }
            } catch (e: CancellationException) {
                if (e is kotlinx.coroutines.TimeoutCancellationException) locFail("タイムアウト") else throw e
            } catch (e: UnknownHostException) {
                locFail("ネットワークに接続できません")
            } catch (e: Exception) {
                locFail(e.message ?: "現在地を取得できませんでした")
            }
        }
    }

    private fun locFail(msg: String) {
        _state.update { it.copy(locating = false, locError = msg) }
        // 現在地が一度も決まっていなければ、前の地域のまま読む
        if (!_state.value.isHere && _state.value.primary?.data == null) loadTab(force = true)
    }

    /** 検索した市区町村を登録して表示する */
    fun addPlace(m: Municipality) {
        if (_state.value.adding) return
        _state.update { it.copy(adding = true) }
        viewModelScope.launch {
            try {
                val (lat, lon) = withTimeout(15_000) { Places.locate(m) }
                store.add(PlaceStore.Saved(m.code, lat, lon))
                _state.update { it.copy(places = savedPlaces(), adding = false) }
                selectCity(PLACE_PREFIX + m.code)
            } catch (e: CancellationException) {
                if (e is kotlinx.coroutines.TimeoutCancellationException) addFail("タイムアウト") else throw e
            } catch (e: UnknownHostException) {
                addFail("ネットワークに接続できません")
            } catch (e: Exception) {
                addFail(e.message ?: "地点を追加できませんでした")
            }
        }
    }

    private fun addFail(msg: String) = _state.update { it.copy(adding = false, locError = msg) }

    fun removePlace(id: String) {
        store.remove(id.removePrefix(PLACE_PREFIX))
        _state.update { it.copy(places = savedPlaces()) }
    }

    fun municipalities(): Map<String, Municipality> = table

    private val _rainOn = MutableStateFlow(RainAlert.isOn(app))
    val rainOn: StateFlow<Boolean> = _rainOn
    fun setRainNotify(on: Boolean) {
        RainAlert.setOn(getApplication(), on)
        _rainOn.value = on
    }

    fun clearLocError() = _state.update { it.copy(locError = null) }
    fun showLocError(msg: String) = _state.update { it.copy(locError = msg) }

    fun selectCity(id: String) {
        if (id == HERE_ID) return useLocation()
        if (id == _state.value.city.id) return
        prefs.edit().putString(KEY_CITY, id).apply()
        val c = _state.value.places.firstOrNull { it.id == id } ?: cityOf(id)
        _state.update { it.copy(city = c, aiBriefing = null, aiBriefingCityId = null, aiChatMessages = emptyList(), aiMeta = SoraKurabeAIRepository.cachedFor(c)) }
        Feed.entries.forEach { jobs.remove(it)?.cancel() }
        aiBriefingJob?.cancel()
        loadTab(force = true)
    }

    fun selectTab(tab: Tab) {
        _state.update { it.copy(tab = tab) }
        when (tab) {
            Tab.DISASTER -> {
                loadDisaster(force = false)
                loadTab(force = false)
            }
            Tab.NEWS -> {
                loadNews(force = false)
                loadDisaster(force = false)
            }
            Tab.AI -> loadAIBriefing(force = false)
            else -> loadTab(force = false)
        }
    }

    fun selectSeg(seg: Seg) {
        _state.update { it.copy(seg = seg) }
        loadTab(force = false)
    }

    /** 手動更新。サイトへのアクセスは PageCache が5分に1回までに抑える */
    fun refresh() {
        when (_state.value.tab) {
            Tab.DISASTER -> {
                loadDisaster(force = true)
                loadTab(force = true)
                return
            }
            Tab.NEWS -> {
                loadNews(force = true)
                loadDisaster(force = true)
                return
            }
            Tab.AI -> {
                loadAIBriefing(force = true)
                return
            }
            else -> {}
        }
        // 現在地のときは位置も取り直す（市区町村が変われば、その先で読み直す）
        if (_state.value.isHere && hasLocationPermission()) refreshLocation()
        loadTab(force = true)
        loadDisaster(force = false)
    }

    /** 画面に戻ったとき・表示中の定期確認で、古くなっていれば更新 */
    fun refreshIfStale() {
        // 現在地は15分ごとに確かめ直す（移動していれば地域が変わる）
        if (_state.value.isHere && hasLocationPermission() && System.currentTimeMillis() - locatedAt >= 15 * 60_000L) refreshLocation()
        loadTab(force = false)
        loadNews(force = false)
        loadDisaster(force = false)
    }

    fun loadDisaster(force: Boolean = false) {
        if (disasterJob?.isActive == true) return
        val cur = _state.value.disaster
        if (!force && cur.data != null && System.currentTimeMillis() - cur.loadedAt < DisasterRepository.TTL_MS) return
        _state.update { it.copy(disaster = it.disaster.copy(loading = true, error = null)) }
        disasterJob = viewModelScope.launch {
            try {
                val bundle = withTimeout(20_000) { DisasterRepository.load(force = force) }
                _state.update { it.copy(disaster = FeedState(bundle, false, null, System.currentTimeMillis(), null)) }
            } catch (e: CancellationException) {
                if (e is kotlinx.coroutines.TimeoutCancellationException) {
                    _state.update { it.copy(disaster = it.disaster.copy(loading = false, error = "タイムアウト", loadedAt = System.currentTimeMillis())) }
                } else throw e
            } catch (e: Exception) {
                _state.update { it.copy(disaster = it.disaster.copy(loading = false, error = e.message ?: "取得に失敗しました", loadedAt = System.currentTimeMillis())) }
            }
        }
    }

    fun loadNews(force: Boolean = false) {
        if (newsJob?.isActive == true) return
        val cur = _state.value.news
        if (!force && cur.data != null && System.currentTimeMillis() - cur.loadedAt < NewsRepository.TTL_MS) return
        _state.update { it.copy(news = it.news.copy(loading = true, error = null)) }
        newsJob = viewModelScope.launch {
            try {
                val bundle = withTimeout(25_000) { NewsRepository.load(force = force) }
                _state.update { it.copy(news = NewsState(data = bundle, loading = false, error = null, loadedAt = System.currentTimeMillis())) }
            } catch (e: CancellationException) {
                if (e is kotlinx.coroutines.TimeoutCancellationException) {
                    _state.update { it.copy(news = it.news.copy(loading = false, error = "タイムアウト", loadedAt = System.currentTimeMillis())) }
                } else throw e
            } catch (e: UnknownHostException) {
                _state.update { it.copy(news = it.news.copy(loading = false, error = "ネットワークに接続できません", loadedAt = System.currentTimeMillis())) }
            } catch (e: Exception) {
                _state.update { it.copy(news = it.news.copy(loading = false, error = e.message ?: "取得に失敗しました", loadedAt = System.currentTimeMillis())) }
            }
        }
    }

    private fun needs(f: Feed): Boolean {
        val s = _state.value.stateOf(f)
        return s.cityId != _state.value.city.id || System.currentTimeMillis() - s.loadedAt >= f.staleMs
    }

    private fun loadTab(force: Boolean) {
        _state.value.activeFeeds.forEach { if (force || needs(it)) load(it) }
    }

    private fun load(f: Feed) {
        if (jobs[f]?.isActive == true) return // 連打防止
        val city = _state.value.city
        set(f) { it.copy(loading = true, error = null) }
        jobs[f] = viewModelScope.launch {
            try {
                val data: Any = when (f) {
                    Feed.OVERVIEW -> WeatherRepository.overview(city)
                    Feed.HOURLY -> WeatherRepository.hourly(city)
                    Feed.WEEKLY -> WeatherRepository.weekly(city)
                    Feed.RADAR -> withTimeout(25_000) { NowcastRepository.load(city) }
                    Feed.EXTRAS -> withTimeout(25_000) { ExtrasRepository.load(getApplication(), city) }
                    Feed.PRESSURE -> withTimeout(15_000) { PressureRepository.fetch(city) }
                    Feed.ENV -> withTimeout(15_000) { EnvironmentRepository.load(city) }
                }
                if (_state.value.city.id == city.id) {
                    set(f) { FeedState(data, false, null, System.currentTimeMillis(), city.id) }
                    if (f == Feed.OVERVIEW || f == Feed.HOURLY || f == Feed.WEEKLY) {
                        SoraKurabeAIRepository.cachedFor(city)?.let { meta ->
                            _state.update { it.copy(aiMeta = meta) }
                        }
                    }
                }
                // 地域を変えた・更新したら、ホーム画面のウィジェットも合わせる
                if (f == Feed.OVERVIEW) {
                    launch(Dispatchers.IO) { runCatching { WidgetRenderer.updateAll(getApplication()) } }
                    loadAIBriefing(force = false)
                }
            } catch (e: CancellationException) {
                if (e is kotlinx.coroutines.TimeoutCancellationException) fail(f, "タイムアウト") else throw e
            } catch (e: UnknownHostException) {
                fail(f, "ネットワークに接続できません")
            } catch (e: Exception) {
                fail(f, e.message ?: "取得に失敗しました")
            }
        }
    }

    private fun fail(f: Feed, msg: String) =
        set(f) { it.copy(loading = false, error = msg, loadedAt = System.currentTimeMillis()) }

    @Suppress("UNCHECKED_CAST")
    private fun set(f: Feed, fn: (FeedState<Any?>) -> FeedState<Any?>) = _state.update { s ->
        when (f) {
            Feed.OVERVIEW -> s.copy(overview = fn(s.overview as FeedState<Any?>) as FeedState<Bundle<Overview>>)
            Feed.HOURLY -> s.copy(hourly = fn(s.hourly as FeedState<Any?>) as FeedState<Bundle<Hourly>>)
            Feed.WEEKLY -> s.copy(weekly = fn(s.weekly as FeedState<Any?>) as FeedState<Bundle<List<WeekDay>>>)
            Feed.RADAR -> s.copy(radar = fn(s.radar as FeedState<Any?>) as FeedState<Nowcast>)
            Feed.EXTRAS -> s.copy(extras = fn(s.extras as FeedState<Any?>) as FeedState<Extras>)
            Feed.PRESSURE -> s.copy(pressure = fn(s.pressure as FeedState<Any?>) as FeedState<PressureForecast>)
            Feed.ENV -> s.copy(env = fn(s.env as FeedState<Any?>) as FeedState<EnvironmentBundle>)
        }
    }

    private fun buildAIContext(): String {
        val st = _state.value
        val lines = mutableListOf("地点: ${st.city.name}")
        st.overview.data?.results?.forEach { (s, res) ->
            val ov = (res as? SourceResult.Ok)?.data ?: return@forEach
            ov.current?.temp?.let { t ->
                lines += "${s.short}現在: ${ov.current.weather.orEmpty()} ${"%.1f".format(t)}℃ 湿度${ov.current.humidity?.toInt()?.let { "$it%" } ?: "不明"}"
            }
            ov.days.firstOrNull()?.let { d ->
                val maxPop = d.precip.filterNotNull().maxOrNull()
                lines += "${s.short}今日: ${d.weather} 最高${d.high?.let { "${it}℃" } ?: "—"} 最低${d.low?.let { "${it}℃" } ?: "—"} 最大降水確率${maxPop?.let { "$it%" } ?: "—"}"
            }
        }
        st.consensusReport?.let { c -> lines += "4社一致度: ${c.score}% (${c.headline}: ${c.detail})" }
        st.aiMeta?.let { m ->
            val top = m.scoreboard.ranking.firstOrNull()
            val aiRow = m.scoreboard.ranking.firstOrNull { it.sourceId == "ai_blend" }
            val errStr = if (m.predTmaxErr != null && m.predTminErr != null) {
                "予測誤差幅 最高±${"%.1f".format(m.predTmaxErr)}℃ / 最低±${"%.1f".format(m.predTminErr)}℃ "
            } else ""
            lines += "独自AI(ソラクラベAI ${m.stage}): ${errStr}信頼度:${m.confidence}"
            if (aiRow?.maeTmax != null) {
                val modeTag = if (m.scoreboard.rankingMode == "live") "実運用30日成績" else "過去30日検証参考"
                lines += "${modeTag}(${m.scoreboard.cityName}): ソラクラベAI 最高MAE ${"%.2f".format(aiRow.maeTmax)}℃ (1位:${top?.label ?: "—"})"
            }
        }
        st.clothingAdvice?.let { cl ->
            lines += "体感温度: ${"%.1f".format(cl.feelsLike)}℃ おすすめ服装: ${cl.title}"
            cl.heatstroke?.let { lines += "熱中症警戒: ${it.label}" }
        }
        st.pressure.data?.let { p ->
            lines += "気圧: 現在${p.currentHpa?.let { "%.1fhPa".format(it) } ?: "不明"} 6時間最大変化${"%.1fhPa".format(p.maxDrop6h)} リスク:${p.risk.label}"
        }
        st.extras.data?.alerts?.takeIf { it.isNotEmpty() }?.let { al ->
            lines += "気象庁警報注意報: ${al.joinToString("・") { it.name }}"
        }
        return lines.joinToString("\n")
    }

    fun loadAIBriefing(force: Boolean = false) {
        if (!SoraAIService.isConfigured) return
        val st = _state.value
        if (st.overview.data == null) return
        if (!force && st.aiBriefingCityId == st.city.id && st.aiBriefing != null) return
        aiBriefingJob?.cancel()
        val targetId = st.city.id
        val ctx = buildAIContext()
        _state.update { it.copy(aiBriefingLoading = true, aiBriefingError = null) }
        aiBriefingJob = viewModelScope.launch {
            try {
                val text = SoraAIService.generateBriefing(targetId, ctx, force)
                if (_state.value.city.id == targetId) {
                    _state.update { it.copy(aiBriefing = text, aiBriefingCityId = targetId, aiBriefingLoading = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(aiBriefingLoading = false, aiBriefingError = e.message) }
            }
        }
    }

    fun askSoraAI(question: String) {
        val q = question.trim()
        if (q.isEmpty() || _state.value.aiChatLoading) return
        val history = _state.value.aiChatMessages
        val ctx = buildAIContext()
        _state.update { it.copy(aiChatMessages = it.aiChatMessages + SoraAIMessage(true, q), aiChatLoading = true) }
        viewModelScope.launch {
            val reply = try {
                SoraAIService.ask(q, ctx, history)
            } catch (e: Exception) {
                "ごめんなさい、うまく取得できませんでした（${e.message}）"
            }
            _state.update { it.copy(aiChatMessages = it.aiChatMessages + SoraAIMessage(false, reply), aiChatLoading = false) }
        }
    }

    companion object {
        private const val KEY_CITY = "city"
    }
}
